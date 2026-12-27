package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.NoEventLog
import sk.awantech.stem.core.attach.names
import sk.awantech.stem.core.compose.DEFAULT_CHAT_FORMAT
import sk.awantech.stem.core.compose.TurnSettings
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.SkillLearnResult
import java.io.IOException
import java.util.UUID

/**
 * One open chat: feeds the stream, history loads and this chat's sends into
 * [ChatReducer] and runs the work it asks for.
 *
 * [scope] must be the one [connection] runs on, and the functions here are called on its thread.
 */
class ChatController(
    threadId: String?,
    private val folderId: String?,
    private val client: StemClient,
    private val connection: Connection,
    private val sends: SendManager,
    private val chatList: ChatListStore,
    private val scope: CoroutineScope,
    private val retraction: ChatRetract,
    /** The server's channels; empty until they are known. An older server has no chat queue. */
    private val channels: StateFlow<Set<String>> = MutableStateFlow(emptySet()),
    uploader: FileUploader? = null,
    files: AttachmentFiles? = null,
    private val log: EventLog = NoEventLog,
    /** The composer's settings, asked for at each send. */
    private val turnSettings: (newChat: Boolean) -> TurnSettings = { TurnSettings.NONE },
) {
    private val _state = MutableStateFlow(initialState(threadId))
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private val _busy = MutableStateFlow(false)

    /** Running here or anywhere, or being retracted: another device's turn also blocks sending. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

    /**
     * Whether a message sent while the reply runs can wait on the server. False
     * while the channels are unknown, on an older server, and for a new chat
     * until its first turn has made it a chat.
     */
    val canQueue: StateFlow<Boolean> = combine(channels, _state.map { it.threadId }, ::queueable)
        .stateIn(scope, SharingStarted.WhileSubscribed(), queueable(channels.value, _state.value.threadId))

    private val queue = ChatQueueActions(
        client,
        ::dispatch,
        threadId = { _state.value.threadId },
        loadQueue = ::loadQueue,
        turnSettings = turnSettings,
        uploader = uploader,
        files = files,
        log = log,
    )

    /** The stream and send subscriptions while the chat is on screen. */
    private var subscription: Job? = null

    /** Numbers each history request; the reducer drops an answer older than one it applied. */
    private var generation = 0L

    /** A send this chat started, until it is accepted, refused or dropped. */
    private class Followed(
        /** Its turn id now; a send started again goes out under a new one. */
        var turnId: String,
        /** Its bubble is in the transcript. */
        var shown: Boolean,
        /** The format it asks a new chat to have. */
        val format: String,
        /** Whether it asks a new chat to be private. */
        val isPrivate: Boolean = false,
        /** [SendManager.sends] has listed it at least once. */
        var seen: Boolean = false,
    )

    private val followed = mutableMapOf<String, Followed>()

    /** The format of the latest send on its way, which is the one a chat it makes will have. */
    private var sentFormat = DEFAULT_CHAT_FORMAT

    /** The privacy of that same send. */
    private var sentPrivate = false

    private val _retracting = MutableStateFlow(false)

    /**
     * A turn of this chat is being pulled back. An existing chat's screen stays locked when it
     * is left and opened again; a new chat's, opened again, only while the open send is listed.
     */
    val retracting: StateFlow<Boolean> = _retracting.asStateFlow()

    private val _canRetract = MutableStateFlow(false)

    /** Whether [retract] would pull a turn back now. */
    val canRetract: StateFlow<Boolean> = _canRetract.asStateFlow()

    /**
     * What the latest [retract] of this chat is locked under: a new chat's turn id, which
     * no send names any more once the retraction has ended it.
     */
    private var retractKey: String? = null

    /** How the retractions of this chat ended. */
    val retractOutcomes: Flow<RetractOutcome> =
        retraction.outcomes.filter { it.key == retractKey || it.key == _state.value.threadId }

    init {
        refresh()
    }

    private fun initialState(threadId: String?): ChatState {
        val row = threadId?.let { id -> chatList.chats.value.firstOrNull { it.threadId == id } }
            ?: return ChatState(threadId)
        // A row without a format is an MDX chat.
        return ChatState(threadId, format = row.format ?: "mdx", isPrivate = row.private == true)
    }

    fun open() {
        if (subscription != null) return
        subscription = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            launch(start = CoroutineStart.UNDISPATCHED) {
                connection.events.collect { dispatch(ChatInput.Event(it)) }
            }
            launch(start = CoroutineStart.UNDISPATCHED) { connection.liveTurns.collect { refresh() } }
            launch(start = CoroutineStart.UNDISPATCHED) { retraction.retracting.collect { refresh() } }
            launch(start = CoroutineStart.UNDISPATCHED) { channels.collect { refresh() } }
            launch(start = CoroutineStart.UNDISPATCHED) { sends.sends.collect { onSends(it) } }
        }
        val id = _state.value.threadId ?: return
        scope.launch {
            if (_state.value.messages.isEmpty()) _state.value = _state.value.copy(loading = true)
            load(Channels.CHATS_OPEN)
            loadQueue()
            chatList.setRead(listOf(id), true)
        }
    }

    fun close() {
        subscription?.cancel()
        subscription = null
    }

    fun reload() {
        scope.launch { load(Channels.CHATS_HISTORY) }
    }

    /** The user has seen the error; the next failure sets it again. */
    fun dismissError() {
        _state.value = _state.value.copy(error = null)
    }

    /**
     * Switches this chat between "mdx" and "md". Shown at once, and taken back
     * with the chat's error if the server does not get it.
     */
    fun setFormat(format: String) {
        val id = _state.value.threadId ?: return
        val previous = _state.value.format
        _state.value = _state.value.copy(format = format)
        scope.launch {
            try {
                client.run(Channels.CHATS_SET_FORMAT, listOf(JsonPrimitive(id), JsonPrimitive(format)))
            } catch (e: StemFailure) {
                _state.value = _state.value.copy(format = previous, error = e.problem)
            }
        }
    }

    /** Returns the turn id, or null when the chat is busy or the draft is empty. */
    fun send(draftKey: String, draft: Draft): String? = start(draftKey, draft, restoreOnRefuse = true)

    /**
     * Sends [text] from a component of a reply in this chat, under a draft of its
     * own, so that the typed draft and its files stay as they are. A refusal drops
     * the text. Returns the turn id, or null when the chat is busy, has no thread
     * yet, or the send could not be recorded.
     */
    fun sendComponent(text: String): String? {
        val s = _state.value
        val threadId = s.threadId ?: return null
        if (busy(s)) return null
        return try {
            // The same tap again, on a send that waits for the user, sends that one again
            // under its turn id, so that the turn cannot run twice.
            val waiting = sends.sends.value.firstOrNull {
                it is SendStatus.AskUser && it.threadId == threadId && it.text == text && it.files.isEmpty()
            }
            if (waiting != null) {
                // Followed by its first id, as [onSends] looks it up; its bubble comes back once it is on its way.
                val first = waiting.replaces ?: waiting.turnId
                // Only a chat that exists has components, so no chat is made by this send.
                if (first !in followed) followed[first] = Followed(waiting.turnId, shown = false, DEFAULT_CHAT_FORMAT, isPrivate = false)
                sends.sendAgain(waiting.turnId)
                waiting.turnId
            } else {
                start("component:$threadId", Draft(UUID.randomUUID().toString(), text), restoreOnRefuse = false)
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun start(draftKey: String, draft: Draft, restoreOnRefuse: Boolean): String? {
        val s = _state.value
        if (busy(s) || draft.isEmpty) return null
        val known = knownThreadIds(s)
        val settings = turnSettings(s.threadId == null)
        val turnId = sends.send(draftKey, draft, s.threadId, folderId, known, settings, restoreOnRefuse)
        sentFormat = settings.format ?: DEFAULT_CHAT_FORMAT
        sentPrivate = draft.isPrivate
        followed[turnId] = Followed(turnId, shown = true, sentFormat, sentPrivate)
        dispatch(ChatInput.LocalSend(turnId, draft.text, draft.files.names()))
        return turnId
    }

    /**
     * The chats a new chat's turn is not looked for among when an answer is lost. Null without
     * the server's own list, which makes the lookup read the newest chats instead.
     */
    private fun knownThreadIds(s: ChatState): List<String>? =
        if (s.threadId == null && chatList.listedByServer) chatList.chats.value.map { it.threadId } else null

    /**
     * Saves a skill from the chat's last turn. The request runs in [scope], so it
     * goes on when the caller is cancelled, and is never repeated.
     */
    suspend fun learn(focus: String?): LearnResult {
        val id = _state.value.threadId
            ?: return LearnResult.Message("Send a message first — /learn saves a skill from the last turn.")
        log.log("learn", mapOf("threadId" to id))
        val args = listOf(JsonPrimitive(id), focus?.takeUnless { it.isBlank() }?.let(::JsonPrimitive) ?: JsonNull)
        return scope.async {
            try {
                LearnResult.Message(client.call(Channels.SKILLS_LEARN, args, SkillLearnResult.serializer()).message)
            } catch (e: StemFailure) {
                LearnResult.Failed(e.problem)
            }
        }.await()
    }

    /**
     * Sends [draft] while the reply runs: it waits on the server and goes out
     * with the next turn, or ([steer]) is handed to the running turn. False
     * when it did not go and the draft should stay.
     */
    suspend fun enqueue(draft: Draft, steer: Boolean): Boolean = queue.enqueue(draft, steer)

    suspend fun steerQueued(id: String) = queue.steer(id)

    suspend fun updateQueued(id: String, text: String) = queue.update(id, text)

    suspend fun removeQueued(id: String) = queue.remove(id)

    /** Sends what the queue holds; after a Stop it waits for this. */
    suspend fun sendQueued() = queue.sendNow()

    /**
     * Stops the reply: first takes back the messages still queued behind it,
     * then stops a send still on its way, or else interrupts the turn running
     * in this chat. Returns the taken text, for the composer. Failures go to
     * the chat's error.
     */
    suspend fun stop(): String? {
        // Taken first, so that the reply is less likely to end in between and the queue go out as a new turn.
        val taken = if (queueable(channels.value, _state.value.threadId)) queue.take() else null
        val open = sentTurn(_state.value)
        if (open != null) {
            try {
                sends.stop(open)
            } catch (_: IOException) {
                dispatch(ChatInput.Failed(Problem.NotSavedOnPhone))
            }
            return taken
        }
        val turn = stoppableTurn() ?: return taken
        try {
            client.run(Channels.BACKEND_INTERRUPT_TURN, listOf(JsonPrimitive(turn)))
        } catch (e: StemFailure) {
            dispatch(ChatInput.Failed(e.problem))
        }
        return taken
    }

    /**
     * Stops the turn [stop] would stop and takes it out of the chat: its message goes back
     * into the draft under [chatDraftKey], or under [newChatDraftKey] when the chat goes
     * with it. Does nothing unless [canRetract]. The end arrives on [retractOutcomes].
     */
    fun retract(chatDraftKey: String, newChatDraftKey: String) {
        val request = retractRequest(chatDraftKey, newChatDraftKey) ?: return
        retractKey = request.key
        retraction.retract(request)
        refresh()
    }

    /** What [retract] asks for now, or null when there is nothing to pull back. */
    internal fun retractRequest(chatDraftKey: String, newChatDraftKey: String): RetractRequest? {
        val s = _state.value
        val (turn, text) = retractable(s) ?: return null
        val row = s.threadId?.let { id -> chatList.chats.value.firstOrNull { it.threadId == id } }
        val record = sends.openRecord(turn)
        // Those known when the message was sent, as its own lookup has them: the list may name
        // the chat it made by now.
        val known = if (record != null) record.knownThreadIds else knownThreadIds(s)
        return RetractRequest(
            s.threadId,
            turn,
            text,
            // A new chat does not say it is private until the send has named it.
            s.isPrivate || record?.input?.private == true,
            if (row != null) row.folderId else folderId,
            chatDraftKey,
            newChatDraftKey,
            known?.toSet(),
            queue,
            ::dispatch,
        )
    }

    /** The turn to pull back and its message, or null when there is none to offer. */
    private fun retractable(s: ChatState): Pair<String, String>? {
        if (Channels.CHATS_ROLLBACK_TO_TURN !in channels.value || beingRetracted(s)) return null
        val turn = sentTurn(s) ?: stoppableTurn() ?: return null
        val message = s.messages.lastOrNull {
            it.role == "user" && it.steered != true && (it.runtimeTurnId == turn || it.turnId == turn)
        } ?: return null
        return turn to message.content
    }

    private fun beingRetracted(s: ChatState): Boolean {
        val locked = retraction.retracting.value
        if (locked.isEmpty()) return false
        return retractKey in locked || s.threadId in locked ||
            followed.values.any { it.turnId in locked } || onTheWay(s.threadId).any { it in locked }
    }

    private fun refresh() {
        val s = _state.value
        _retracting.value = beingRetracted(s)
        _busy.value = busy(s)
        _canRetract.value = retractable(s) != null
    }

    private fun queueable(channels: Set<String>, threadId: String?): Boolean =
        Channels.CHATS_ENQUEUE in channels && threadId != null

    /** Live events first, then the server's snapshot, then what this phone just sent. */
    private fun stoppableTurn(): String? {
        val s = _state.value
        s.activeTurnId?.let { return it }
        s.threadId?.let { id -> connection.liveTurns.value[id]?.takeIf { it.isNotEmpty() }?.let { return it } }
        s.pendingTurnId?.let { return it }
        if (!busy(s)) return null
        return s.messages.lastOrNull { it.role == "user" }?.let { it.runtimeTurnId ?: it.turnId }
    }

    private fun busy(s: ChatState): Boolean =
        beingRetracted(s) || s.running || s.pendingTurnId != null || openSend(s.threadId) != null ||
            (s.threadId?.let { connection.liveTurns.value.containsKey(it) } ?: false)

    /** The turn of a send from this chat that is still on its way. */
    private fun sentTurn(s: ChatState): String? =
        followed.values.firstOrNull { it.shown }?.turnId ?: openSend(s.threadId)

    /**
     * A send of this chat still on its way, also one this controller does not
     * follow: the chat was left and opened again, or the app restarted.
     */
    private fun openSend(threadId: String?): String? = threadId?.let { onTheWay(it).firstOrNull() }

    /** The turn ids of the sends on their way to [threadId]; null is those that make a new chat. */
    private fun onTheWay(threadId: String?): List<String> = sends.sends.value
        .filter { it.threadId == threadId && (it is SendStatus.Sending || it is SendStatus.Checking) }
        .map { it.turnId }

    private fun dispatch(input: ChatInput) {
        val before = _state.value
        var (next, effects) = ChatReducer.reduce(
            before,
            input,
            connection.liveTurns.value,
            connection.status.value == ConnectionStatus.Live,
        )
        // The first turn made the chat, in the format and privacy it was sent with.
        if (before.threadId == null && next.threadId != null) next = next.copy(format = sentFormat, isPrivate = sentPrivate)
        _state.value = next
        refresh()
        effects.forEach(::run)
    }

    private fun run(effect: ChatEffect) {
        when (effect) {
            ChatEffect.ReloadHistory -> reload()
            ChatEffect.LoadQueue -> scope.launch { loadQueue() }
            is ChatEffect.MarkRead -> {
                // Only a chat on screen has been read.
                if (subscription == null || effect.threadId != _state.value.threadId) return
                scope.launch { chatList.setRead(listOf(effect.threadId), true) }
            }
        }
    }

    private suspend fun load(channel: String) {
        val id = _state.value.threadId ?: return
        val g = ++generation
        val input = try {
            val h = client.call(channel, listOf(JsonPrimitive(id)), ChatHistory.serializer())
            ChatInput.HistoryLoaded(g, h)
        } catch (e: StemFailure) {
            ChatInput.HistoryFailed(g, e.problem)
        }
        dispatch(input)
    }

    private suspend fun loadQueue() {
        val id = _state.value.threadId ?: return
        // Until the channels are known the queue is asked for anyway.
        if (channels.value.isNotEmpty() && Channels.CHATS_ENQUEUE !in channels.value) return
        val items = try {
            client.call(Channels.CHATS_QUEUE_LIST, listOf(JsonPrimitive(id)), ListSerializer(QueuedChatMessage.serializer()))
        } catch (_: StemFailure) {
            return
        }
        dispatch(ChatInput.QueueLoaded(items))
    }

    /**
     * A send's bubble shows while it is on its way and goes while it waits
     * for the user, whose choice is drawn from [SendManager.sends].
     */
    private fun onSends(list: List<SendStatus>) {
        // Followed by the id the send first went out with, which [SendStatus.replaces] keeps.
        for ((first, f) in followed.toList()) {
            val status = list.firstOrNull { it.turnId == first || it.replaces == first }
            if (status == null) {
                // Not listed yet, or edited or discarded since.
                if (f.seen) {
                    followed.remove(first)
                    if (f.shown) dispatch(ChatInput.SendRemoved(f.turnId))
                }
                continue
            }
            f.seen = true
            // An older send, sent again after a newer one, brings its own format and privacy back.
            if (status !is SendStatus.AskUser && status !is SendStatus.Refused) {
                sentFormat = f.format
                sentPrivate = f.isPrivate
            }
            val turnId = status.turnId
            if (turnId != f.turnId) {
                val old = f.turnId
                f.turnId = turnId
                // The new bubble first, so the chat never looks idle between the two ids.
                if (f.shown) {
                    dispatch(ChatInput.LocalSend(turnId, status.text, status.files))
                    dispatch(ChatInput.SendRemoved(old))
                }
            }
            when (status) {
                is SendStatus.Sending, is SendStatus.Checking -> if (!f.shown) {
                    f.shown = true
                    dispatch(ChatInput.LocalSend(turnId, status.text, status.files))
                }
                is SendStatus.AskUser -> if (f.shown) {
                    f.shown = false
                    dispatch(ChatInput.SendRemoved(turnId))
                }
                is SendStatus.Accepted -> {
                    followed.remove(first)
                    dispatch(ChatInput.SendAccepted(turnId, status.result))
                }
                is SendStatus.Refused -> {
                    followed.remove(first)
                    dispatch(ChatInput.SendRemoved(turnId))
                    _state.value = _state.value.copy(error = status.problem)
                }
            }
        }
        refresh()
    }
}
