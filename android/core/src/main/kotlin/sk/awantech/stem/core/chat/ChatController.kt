package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.attach.names
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.send.NEW_CHAT_FORMAT
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.QueuedChatMessage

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
    /** Whether the server may have a chat queue; an older one refuses the call. */
    private val queueAvailable: () -> Boolean = { true },
) {
    private val _state = MutableStateFlow(initialState(threadId))
    val state: StateFlow<ChatState> = _state.asStateFlow()

    private val _busy = MutableStateFlow(busy(_state.value))

    /** Running here or anywhere: another device's turn also blocks sending. */
    val busy: StateFlow<Boolean> = _busy.asStateFlow()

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
        /** [SendManager.sends] has listed it at least once. */
        var seen: Boolean = false,
    )

    private val followed = mutableMapOf<String, Followed>()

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
            launch(start = CoroutineStart.UNDISPATCHED) {
                connection.liveTurns.collect { _busy.value = busy(_state.value) }
            }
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

    /** Returns the turn id, or null when the chat is busy or the draft is empty. */
    fun send(draftKey: String, draft: Draft): String? {
        val s = _state.value
        if (busy(s) || draft.isEmpty) return null
        // A lost answer for a new chat is looked for among the chats that are not these.
        // Without the server's own list, the lookup reads the newest chats instead.
        val known = if (s.threadId == null && chatList.listedByServer) chatList.chats.value.map { it.threadId } else null
        val turnId = sends.send(draftKey, draft, s.threadId, folderId, known)
        followed[turnId] = Followed(turnId, shown = true)
        dispatch(ChatInput.LocalSend(turnId, draft.text, draft.files.names()))
        return turnId
    }

    /** Stops a send still on its way; otherwise interrupts the turn running in this chat. */
    fun stop() {
        val open = followed.values.firstOrNull { it.shown }?.turnId ?: openSend(_state.value.threadId)
        if (open != null) {
            sends.stop(open)
            return
        }
        val turn = stoppableTurn() ?: return
        scope.launch {
            try {
                client.run(Channels.BACKEND_INTERRUPT_TURN, listOf(JsonPrimitive(turn)))
            } catch (e: StemFailure) {
                _state.value = _state.value.copy(error = e.problem)
            }
        }
    }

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
        s.running || s.pendingTurnId != null || openSend(s.threadId) != null ||
            (s.threadId?.let { connection.liveTurns.value.containsKey(it) } ?: false)

    /**
     * A send of this chat still on its way, also one this controller does not
     * follow: the chat was left and opened again, or the app restarted.
     */
    private fun openSend(threadId: String?): String? {
        if (threadId == null) return null
        return sends.sends.value.firstOrNull {
            it.threadId == threadId && (it is SendStatus.Sending || it is SendStatus.Checking)
        }?.turnId
    }

    private fun dispatch(input: ChatInput) {
        val before = _state.value
        var (next, effects) = ChatReducer.reduce(
            before,
            input,
            connection.liveTurns.value,
            connection.status.value == ConnectionStatus.Live,
        )
        // The first turn made the chat, in the format and privacy it was sent with.
        if (before.threadId == null && next.threadId != null) next = next.copy(format = NEW_CHAT_FORMAT, isPrivate = false)
        _state.value = next
        _busy.value = busy(next)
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
        if (!queueAvailable()) return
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
        _busy.value = busy(_state.value)
    }
}
