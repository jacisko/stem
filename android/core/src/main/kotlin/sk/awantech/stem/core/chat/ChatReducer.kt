package sk.awantech.stem.core.chat

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.ChatQueueChanged
import sk.awantech.stem.core.wire.GeneratedImageRef
import sk.awantech.stem.core.wire.MessageAttachment
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.SourceRef
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.TurnNotice
import sk.awantech.stem.core.wire.obj
import sk.awantech.stem.core.wire.str

/**
 * The state of one open chat as a pure function: state plus one input gives
 * the next state plus the work to do. No I/O and no clock.
 */
object ChatReducer {
    /**
     * [liveTurns] (thread ID to turn ID) and [live] are the connection's view:
     * after a history load, a turn the server no longer runs settles here,
     * but only while the stream is live.
     */
    fun reduce(
        state: ChatState,
        input: ChatInput,
        liveTurns: Map<String, String>,
        live: Boolean,
    ): Pair<ChatState, List<ChatEffect>> {
        val r = Run(state)
        when (input) {
            is ChatInput.Event -> r.on(input.e)
            is ChatInput.HistoryLoaded -> {
                if (input.generation < state.appliedHistory) return state to emptyList()
                r.s = r.s.copy(
                    messages = HistoryMerge.merge(r.s, input.history.messages.withoutTurns(state.retracted)),
                    appliedHistory = input.generation,
                    error = null,
                    loading = false,
                )
                r.settleIfGone(liveTurns, live)
            }
            is ChatInput.HistoryFailed -> {
                if (input.generation < state.appliedHistory) return state to emptyList()
                r.s = r.s.copy(error = input.problem, loading = false)
                r.settleIfGone(liveTurns, live)
            }
            is ChatInput.QueueLoaded -> r.s = r.s.copy(queue = input.items)
            is ChatInput.QueueRowSteering -> r.updateRow(input.id) { it.copy(state = "steering") }
            is ChatInput.QueueRowEdited -> r.updateRow(input.id) { it.copy(text = input.text) }
            is ChatInput.QueueRowRemoved -> r.s = r.s.copy(queue = r.s.queue.filterNot { it.id == input.id })
            ChatInput.QueueRowsTaken -> r.s = r.s.copy(queue = r.s.queue.filter { it.steering })
            is ChatInput.Failed -> r.s = r.s.copy(error = input.problem)
            is ChatInput.LocalSend -> r.localSend(input.turnId, input.text, input.files)
            // A late start answer must not settle or restart the chat for a turn that is gone.
            is ChatInput.SendAccepted -> if (input.turnId !in state.retracted) r.accepted(input)
            is ChatInput.SendRemoved -> r.removed(input.turnId)
            is ChatInput.TurnRetracted -> r.retract(input.runtimeTurnId)
        }
        return r.s to r.effects
    }

    /** One reduction: the state as it changes, and the effects it asked for. */
    private class Run(var s: ChatState) {
        val effects = mutableListOf<ChatEffect>()

        private var messages: List<ChatMessage>
            get() = s.messages
            set(value) {
                s = s.copy(messages = value)
            }

        private fun updateMessage(id: String, change: (ChatMessage) -> ChatMessage): Boolean {
            val i = messages.indexOfFirst { it.id == id }
            if (i < 0) return false
            messages = messages.toMutableList().also { it[i] = change(it[i]) }
            return true
        }

        fun updateRow(id: String, change: (QueuedChatMessage) -> QueuedChatMessage) {
            s = s.copy(queue = s.queue.map { if (it.id == id) change(it) else it })
        }

        private fun reload() {
            if (s.threadId != null) effects += ChatEffect.ReloadHistory
        }

        private fun reloadWithQueue() {
            if (s.threadId == null) return
            effects += ChatEffect.ReloadHistory
            effects += ChatEffect.LoadQueue
        }

        fun settleIfGone(liveTurns: Map<String, String>, live: Boolean) {
            // A turn the snapshot says isn't running can't be running here either.
            val id = s.threadId ?: return
            if (s.running && s.pendingTurnId == null && live && liveTurns[id] == null) settleLocally()
        }

        fun on(e: StreamEvent) {
            when (e) {
                is StreamEvent.Snapshot -> {
                    val id = s.threadId
                    if (id != null) {
                        val t = e.liveTurns.firstOrNull { it.threadId == id && it.turnId !in s.retracted }
                        if (t != null) {
                            val turn = t.turnId
                            if (!turn.isNullOrEmpty()) s = s.copy(activeTurnId = turn)
                            s = s.copy(running = true)
                        } else if (s.running && s.pendingTurnId == null) {
                            settleLocally()
                        }
                    }
                    reloadWithQueue()
                }
                StreamEvent.Resync -> reloadWithQueue()
                is StreamEvent.Push -> when (e.channel) {
                    Channels.CHATS_QUEUE_CHANGED -> queueChanged(e.payload)
                    Channels.BACKEND_EVENT -> {
                        val method = e.payload.str("method") ?: return
                        apply(method, e.payload.obj("params") ?: JsonNull)
                    }
                }
            }
        }

        private fun queueChanged(payload: JsonElement) {
            val id = s.threadId ?: return
            val c = decode(ChatQueueChanged.serializer(), payload) ?: return
            if (c.threadId != id) return
            s = s.copy(queue = c.items)
            c.sent?.takeUnless { it.turnId in s.retracted }?.let { sent ->
                s = s.copy(
                    messages = queueSent(s.messages, sent),
                    foreignTurns = s.foreignTurns + sent.turnId,
                    queueSentTurn = s.queueSentTurn + sent.ids.associateWith { sent.turnId },
                )
            }
            // The start failed and the messages came back: so does their bubble.
            for (q in c.items) {
                val turn = s.queueSentTurn[q.id] ?: continue
                s = s.copy(
                    queueSentTurn = s.queueSentTurn - q.id,
                    messages = s.messages.filterNot { it.id == "local-$turn" && it.optimistic },
                )
            }
        }

        private fun apply(method: String, p: JsonElement) {
            val eventThread = p.str("threadId")
            val eventTurn = p.str("turnId") ?: p.obj("turn").str("id")
            if (eventTurn != null && eventTurn in s.retracted) return
            if (method == "process/exit") {
                if (p is JsonObject && "threadId" in p && eventThread != s.threadId) return
                if (s.running) settleLocally()
                return
            }
            // A new chat learns its thread ID from the first event of the turn it started.
            if (s.threadId == null && s.pendingTurnId != null && eventTurn == s.pendingTurnId && eventThread != null) {
                s = s.copy(threadId = eventThread)
            }
            if (eventThread == null || eventThread != s.threadId) return

            // A turn started elsewhere (another device, or this chat's queued
            // messages going out as the next turn) never sends its user message
            // as an event: fetch it from history the first time the turn shows up.
            if ((method == "item/started" || method == "item/agentMessage/delta") && eventTurn != null &&
                eventTurn != s.pendingTurnId && eventTurn !in s.foreignTurns &&
                messages.none { it.role == "user" && (it.runtimeTurnId == eventTurn || it.turnId == eventTurn) }
            ) {
                s = s.copy(foreignTurns = s.foreignTurns + eventTurn)
                reload()
            }

            when (method) {
                "item/agentMessage/delta" -> {
                    val turn = eventTurn ?: return
                    val delta = p.str("delta") ?: return
                    val offset = (p.obj("offset") as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.toInt()
                    val id = "assistant-$turn"
                    if (!updateMessage(id) { it.copy(content = fold(it, delta, offset)) }) {
                        messages = messages + ChatMessage(
                            id = id, role = "assistant", content = delta, turnId = turn, runtimeTurnId = turn,
                            streamOffset = offset ?: s.splitAt[turn] ?: 0,
                        )
                    }
                    stamp(turn)
                    markRunning(turn)
                    s = s.copy(activityLabel = null)
                }

                "item/started" -> {
                    val turn = eventTurn ?: return
                    val item = p.obj("item") ?: return
                    val type = item.str("type") ?: return
                    markRunning(turn)
                    if (type == "agentMessage") return
                    if (type == "reasoning") {
                        s = s.copy(activityLabel = ActivityLabel.Thinking)
                        return
                    }
                    // An item without an ID can't be matched later anyway; the
                    // index keeps the row's ID unique without a random source.
                    val itemId = item.str("id") ?: "item-$turn-${s.activities.size}"
                    if (s.activities.none { it.id == itemId }) {
                        val kind = when (type) {
                            "webSearch" -> "webSearch"
                            "skill" -> "skill"
                            else -> "tool"
                        }
                        s = s.copy(
                            activities = s.activities + ActivityItem(
                                id = itemId, kind = kind, type = type,
                                name = item.str("name"), detail = item.str("detail"), status = "running",
                            ),
                        )
                    }
                    s = s.copy(activityLabel = runningLabel())
                    stamp(turn)
                }

                "item/completed" -> completed(eventTurn ?: return, p.obj("item") ?: return)

                "harness/progress" -> {
                    val detail = p.str("detail") ?: return
                    val itemId = p.str("itemId")
                    val i = s.activities.indexOfFirst {
                        if (itemId != null) it.id == itemId else it.type == "codingAgent" && it.status == "running"
                    }
                    if (i >= 0) {
                        s = s.copy(activities = s.activities.toMutableList().also { it[i] = it[i].copy(detail = detail) })
                        s = s.copy(activityLabel = runningLabel() ?: s.activityLabel)
                    }
                }

                "turn/steered" -> {
                    // The model read a message sent while it worked: it shows where
                    // the model read it, and the rest of the reply continues under it.
                    val turn = eventTurn ?: return
                    val steerId = p.str("steerId") ?: return
                    val text = p.str("text") ?: return
                    val (next, at) = steer(messages, turn, steerId, text)
                    messages = next
                    if (at != null) s = s.copy(splitAt = s.splitAt + (turn to at))
                }

                "turn/sources" -> {
                    val turn = eventTurn ?: return
                    val sources = p.obj("sources")?.let { decode(ListSerializer(SourceRef.serializer()), it) }
                    if (sources.isNullOrEmpty()) return
                    updateMessage("assistant-$turn") { it.copy(sources = sources) }
                }

                "turn/completed", "turn/failed", "turn/aborted" -> {
                    val turn = eventTurn ?: return
                    stamp(turn)
                    if (method != "turn/completed") {
                        val notice = if (method == "turn/aborted") {
                            TurnNotice.Interrupted
                        } else {
                            TurnNotice.Failed(p.str("error"))
                        }
                        messages = messages.filterNot { it.id == "system-$turn" } +
                            ChatMessage(id = "system-$turn", role = "system", content = "", turnId = turn, notice = notice)
                    }
                    settleLocally()
                    s = s.copy(splitAt = s.splitAt - turn)
                    // The reply arrived on screen: it's read.
                    effects += ChatEffect.MarkRead(eventThread)
                    // Another device's turn: its user message never arrives as an event.
                    val ours = messages.any { it.role == "user" && (it.runtimeTurnId == turn || it.turnId == turn) }
                    if (!ours || messages.any { it.optimistic }) reload()
                }
            }
        }

        private fun completed(turn: String, item: JsonElement) {
            val type = item.str("type") ?: return
            val id = "assistant-$turn"
            if (type == "agentMessage") {
                // The item carries the whole turn's reply; after a steer this
                // bubble holds only the part under the steered message.
                val split = s.splitAt[turn]
                val text = afterSplit(agentText(item), split)
                val found = updateMessage(id) { m ->
                    val next = if (m.hydrated && text.isNotEmpty() && m.content.startsWith(text)) {
                        m.copy(hydrated = m.content != text)
                    } else {
                        m.copy(content = text.ifEmpty { m.content }, hydrated = false)
                    }
                    next.copy(streamOffset = split ?: 0)
                }
                if (!found && (split == null || text.isNotEmpty())) {
                    messages = messages + ChatMessage(
                        id = id, role = "assistant", content = text, turnId = turn, runtimeTurnId = turn,
                        streamOffset = split ?: 0,
                    )
                }
                stamp(turn)
                return
            }
            val itemId = item.str("id")
            val image = item.obj("image")?.let { decode(GeneratedImageRef.serializer(), it) }
            val status = item.str("status") ?: "ok"
            val a = s.activities.indexOfFirst { it.id == itemId }
            if (a >= 0) {
                val activities = s.activities.toMutableList()
                var row = activities[a].copy(status = status)
                item.str("detail")?.let { row = row.copy(detail = it) }
                if (image != null) row = row.copy(image = image)
                activities[a] = row
                s = s.copy(activities = activities)
                s = s.copy(activityLabel = runningLabel() ?: s.activityLabel)
            } else {
                if (type == "compaction" && itemId != null) {
                    updateMessage(id) { m ->
                        if (m.activity.orEmpty().any { it.id == itemId }) {
                            m
                        } else {
                            m.copy(activity = m.activity.orEmpty() + ActivityItem(id = itemId, kind = "tool", type = "compaction", status = status))
                        }
                    }
                }
                return
            }
            if (image != null) {
                if (messages.none { it.id == id }) {
                    messages = messages + ChatMessage(id = id, role = "assistant", content = "", turnId = turn, runtimeTurnId = turn)
                }
                updateMessage(id) { m ->
                    if (m.images.orEmpty().any { it.id == image.id }) m else m.copy(images = m.images.orEmpty() + image)
                }
            }
            stamp(turn)
        }

        fun localSend(turnId: String, text: String, files: List<String>) {
            messages = messages + ChatMessage(
                id = "local-$turnId", role = "user", content = text,
                turnId = turnId, runtimeTurnId = turnId, optimistic = true,
                attachments = files.map { MessageAttachment(kind = "file", name = it) }.ifEmpty { null },
            )
            s = s.copy(pendingTurnId = turnId, activeTurnId = turnId, running = true, activityLabel = ActivityLabel.Sending)
        }

        fun accepted(input: ChatInput.SendAccepted) {
            val r = input.result
            val turnId = input.turnId
            if (s.threadId == null && r.threadId != null) s = s.copy(threadId = r.threadId)
            s = s.copy(pendingTurnId = null)
            if (s.activityLabel == ActivityLabel.Sending) s = s.copy(activityLabel = null)
            when {
                r.canceled == true -> {
                    updateMessage("local-$turnId") { it.copy(sendFailed = true) }
                    settleLocally()
                }
                r.turnId == null && r.handled == true -> {
                    // Answered by the server itself (such as a remember request):
                    // no turn ran, so history never has this reply.
                    val reply = r.assistantMessage
                    if (!reply.isNullOrEmpty()) {
                        messages = messages + ChatMessage(
                            id = "assistant-$turnId", role = "assistant", content = reply,
                            turnId = turnId, runtimeTurnId = turnId, localOnly = true,
                        )
                    }
                    settleLocally()
                }
                r.turnId != null && r.turnId != turnId -> s = s.copy(activeTurnId = r.turnId)
            }
            reload()
        }

        fun removed(turnId: String) {
            messages = messages.filterNot { it.id == "local-$turnId" }
            // Only the send still waiting settles the chat; another turn may run by now.
            if (s.pendingTurnId == turnId) settleLocally()
        }

        fun retract(turn: String) {
            s = s.copy(
                retracted = s.retracted + turn,
                messages = messages.withoutTurns(setOf(turn)),
                splitAt = s.splitAt - turn,
            )
            // The events that would end this turn are ignored from here on.
            if (s.activeTurnId == turn || s.pendingTurnId == turn) settleLocally()
        }

        private fun markRunning(turn: String) {
            s = s.copy(running = true, activeTurnId = turn)
        }

        private fun settleLocally() {
            s = s.copy(running = false, activityLabel = null, activities = emptyList(), activeTurnId = null, pendingTurnId = null)
        }

        /** Copies the live activity rows onto the turn's bubble. */
        private fun stamp(turn: String) {
            if (s.activities.isEmpty()) return
            val activities = s.activities
            updateMessage("assistant-$turn") { it.copy(activity = activities) }
        }

        private fun runningLabel(): ActivityLabel? =
            s.activities.lastOrNull { it.status == "running" }?.let(ActivityLabel::Step)
    }

    /**
     * The rows without those of [turns]. A message steered into a turn, and the
     * reply under it, need not name that turn, so everything after a turn's row
     * goes too, up to the next message that started a turn of its own.
     */
    private fun List<ChatMessage>.withoutTurns(turns: Set<String>): List<ChatMessage> {
        var dropping = false
        return filter { m ->
            val named = turns.any { m.runtimeTurnId == it || m.turnId == it || m.id == "local-$it" || m.id == "system-$it" }
            dropping = named || (dropping && !(m.role == "user" && m.steered != true))
            !dropping
        }
    }

    private fun <T> decode(serializer: KSerializer<T>, value: JsonElement): T? = try {
        StemJson.json.decodeFromJsonElement(serializer, value)
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /**
     * `turn/steered`: the reply so far becomes its own bubble, the steered
     * message follows it, and the turn's next text opens a new bubble under
     * it. Returns the split offset (UTF-16, in the turn's accumulated reply)
     * when there was reply text to split. A replayed event changes nothing.
     */
    fun steer(messages: List<ChatMessage>, turn: String, steerId: String, text: String): Pair<List<ChatMessage>, Int?> {
        val userId = "steer-$steerId"
        if (messages.any { it.id == userId }) return messages to null
        val out = messages.toMutableList()
        var split: Int? = null
        val i = out.indexOfFirst { it.id == "assistant-$turn" }
        if (i >= 0) {
            split = (out[i].streamOffset ?: 0) + out[i].content.length
            out[i] = out[i].copy(id = "assistant-$turn~$steerId")
        }
        // Optimistic: history replaces it once it has it (matched by text).
        out += ChatMessage(id = userId, role = "user", content = text, turnId = steerId, steered = true, optimistic = true)
        return out to split
    }

    /**
     * The queue went out as the next turn: its user bubble, at once
     * (optimistic, so history replaces it once it has the message).
     */
    fun queueSent(messages: List<ChatMessage>, sent: ChatQueueChanged.Sent): List<ChatMessage> {
        if (messages.any { it.role == "user" && (it.runtimeTurnId == sent.turnId || it.turnId == sent.turnId) }) {
            return messages
        }
        val files = sent.attachments.orEmpty().map { MessageAttachment(kind = it.kind, name = it.name) }
        return messages + ChatMessage(
            id = "local-${sent.turnId}", role = "user", content = sent.text,
            attachments = files.ifEmpty { null },
            turnId = sent.turnId, runtimeTurnId = sent.turnId, optimistic = true,
        )
    }

    /** The part of a turn's whole reply after a steer split it. */
    fun afterSplit(text: String, at: Int?): String {
        if (at == null) return text
        if (at >= text.length) return ""
        return text.substring(at).trim()
    }

    fun agentText(item: JsonElement): String {
        item.str("text")?.let { return it }
        val parts = item.obj("content") as? JsonArray ?: return ""
        return parts.mapNotNull { it.str("text") }.joinToString("")
    }

    /**
     * Applies a delta at its UTF-16 offset in the turn's accumulated reply,
     * so a replayed delta never doubles text. Kotlin strings count UTF-16
     * units, as the server does.
     */
    fun fold(m: ChatMessage, delta: String, offset: Int?): String {
        if (m.hydrated) return m.content
        val content = m.content
        if (offset == null) return content + delta
        val o = offset - (m.streamOffset ?: 0)
        if (o < 0 || o > content.length) return content + delta
        if (o + delta.length <= content.length && content.regionMatches(o, delta, 0, delta.length)) return content
        return content.substring(0, o) + delta
    }
}
