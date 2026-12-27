package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.mergeInFront
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.send.Lookup
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.send.TurnLookup
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ChatHistory
import java.io.IOException
import java.util.UUID

/** What a chat's screen knows about the turn to pull back. */
data class RetractRequest(
    /** Null for a new chat whose first send has not been answered. */
    val threadId: String?,
    val runtimeTurnId: String,
    val messageText: String,
    val isPrivate: Boolean,
    val folderId: String?,
    val chatDraftKey: String,
    val newChatDraftKey: String,
    /**
     * The chats that existed before, so that a new chat's turn is looked for among the others.
     * Null when that is not known, and the newest chats are read instead.
     */
    val knownThreadIds: Set<String>?,
    val queue: ChatQueueActions,
    val dispatch: (ChatInput) -> Unit,
) {
    /** What the chat is locked under while it is retracted. */
    val key: String get() = threadId ?: runtimeTurnId
}

sealed interface RetractOutcome {
    /** The [RetractRequest.key] of the request. */
    val key: String

    /** Nothing changed on the server. */
    data class Kept(override val key: String) : RetractOutcome

    data class RolledBack(override val key: String) : RetractOutcome

    /** The turn was the chat's only one, so the chat is gone. */
    data class Deleted(override val key: String, val folderId: String?) : RetractOutcome

    data class Failed(override val key: String, val problem: Problem) : RetractOutcome
}

/**
 * Stop and edit: stops a turn, takes it out of its chat and gives its text
 * back to a draft. The text is stored before the server is asked to stop the
 * reply or to remove anything, so that it outlasts the app being ended.
 *
 * [scope] must run on a single thread, and the functions here are called on it.
 */
class ChatRetract(
    private val client: StemClient,
    private val sends: SendManager,
    private val chats: ChatListStore,
    private val drafts: DraftStore,
    private val log: EventLog,
    private val scope: CoroutineScope,
    /** Runs after text was stored into a draft, so that an open field takes it up. */
    private val draftReturned: () -> Unit,
) {
    private val lookup = TurnLookup(client)

    private val _retracting = MutableStateFlow(emptySet<String>())

    /** The keys of the chats being retracted. */
    val retracting: StateFlow<Set<String>> = _retracting.asStateFlow()

    private val _outcomes = MutableSharedFlow<RetractOutcome>(extraBufferCapacity = 1)
    val outcomes: SharedFlow<RetractOutcome> = _outcomes.asSharedFlow()

    /** Does nothing while the same chat is being retracted. */
    fun retract(request: RetractRequest) {
        if (request.key in _retracting.value) return
        _retracting.update { it + request.key }
        scope.launch {
            val attempt = Attempt(request)
            val outcome = try {
                try {
                    attempt.run()
                } catch (_: IOException) {
                    RetractOutcome.Failed(request.key, Problem.NotSavedOnPhone)
                }.also {
                    if (it is RetractOutcome.Failed) request.dispatch(ChatInput.Failed(it.problem))
                    attempt.note(it)
                }
            } finally {
                _retracting.update { it - request.key }
            }
            _outcomes.emit(outcome)
        }
    }

    /**
     * One retraction. The message and the queued text are stored in the chat's
     * draft before the reply is stopped; later writes add only what arrived since.
     * Draft writes throw [IOException] when the phone refuses them.
     */
    private inner class Attempt(private val request: RetractRequest) {
        private val turnId = request.runtimeTurnId
        private var threadId = request.threadId
        private var branch = "none"

        /** The message still to be written into a draft; empty once a draft holds it. */
        private var message = UserText.split(request.messageText).text

        /** The queued text still to be written. */
        private var queued: String? = null

        suspend fun run(): RetractOutcome {
            endOpenSend()
            queued = request.queue.take()
            write(request.chatDraftKey)
            try {
                client.run(Channels.BACKEND_INTERRUPT_TURN, listOf(JsonPrimitive(turnId)))
            } catch (e: StemFailure) {
                // The reply may still be running, so nothing is removed.
                return failed(e.problem)
            }
            val thread = try {
                threadId ?: findThread()
            } catch (e: StemFailure) {
                return failed(e.problem)
            } ?: return kept(request.newChatDraftKey)
            threadId = thread
            val history = try {
                history(thread)
            } catch (e: StemFailure) {
                return failed(e.problem)
            }
            val asked = history.messages.filter { it.role == "user" && it.steered != true }
            val row = asked.firstOrNull { it.runtimeTurnId == turnId } ?: return kept(request.chatDraftKey)
            // A saved transcript that was read only in part may hold more turns than it shows.
            val onlyTurn = asked.size == 1 && !(history.complete == false && row.turnId != null)
            return if (onlyTurn) delete(thread) else rollBack(thread, row.turnId ?: turnId)
        }

        /**
         * A send not yet confirmed is ended first, so that it is never sent
         * again. It gives its message and files back to the draft it came from;
         * they are moved on to the chat's draft if that is another one.
         */
        private fun endOpenSend() {
            val record = sends.openRecord(turnId) ?: return
            val before = drafts.load(record.draftKey)
            sends.edit(turnId)
            if (!record.restoreOnRefuse) return
            message = ""
            if (record.draftKey == request.chatDraftKey) return
            // Without the mark, a field on screen has already taken it over.
            val restored = drafts.load(record.draftKey)?.takeIf { it.restoredFromTurnId == turnId } ?: return
            val chat = drafts.load(request.chatDraftKey)
            val merged = mergeInFront(record.input.input, record.entries, chat)
            save(
                request.chatDraftKey,
                merged.text,
                merged.files,
                chat?.personaId ?: restored.personaId,
                chat?.isPrivate == true || restored.isPrivate,
            )
            if (before != null) {
                drafts.save(record.draftKey, before)
            } else {
                drafts.delete(record.draftKey, restored.id)
            }
        }

        private suspend fun findThread(): String? {
            val found = lookup.find(turnId, null, request.knownThreadIds?.toList(), emptyMap(), readHistory = true)
            return when (found) {
                is Lookup.Running -> found.threadId
                is Lookup.Replied -> found.threadId
                is Lookup.ReceivedNoReply -> found.threadId
                Lookup.NotFound -> null
            }
        }

        private suspend fun history(thread: String): ChatHistory =
            client.call(Channels.CHATS_HISTORY, listOf(JsonPrimitive(thread)), ChatHistory.serializer())

        private suspend fun delete(thread: String): RetractOutcome {
            branch = "delete"
            write(request.newChatDraftKey)
            chats.delete(thread)?.let { return RetractOutcome.Failed(request.key, it) }
            request.dispatch(ChatInput.TurnRetracted(turnId))
            return RetractOutcome.Deleted(request.key, request.folderId)
        }

        private suspend fun rollBack(thread: String, entry: String): RetractOutcome {
            branch = "rollback"
            write(request.chatDraftKey)
            try {
                client.run(Channels.CHATS_ROLLBACK_TO_TURN, listOf(JsonPrimitive(thread), JsonPrimitive(entry)))
            } catch (e: StemFailure) {
                return RetractOutcome.Failed(request.key, e.problem)
            }
            request.dispatch(ChatInput.TurnRetracted(turnId))
            // Steered messages the model had not read go back to the queue as the turn ends.
            try {
                history(thread)
            } catch (_: StemFailure) {
                // Only the queue is wanted now.
            }
            request.queue.take()?.let {
                queued = it
                write(request.chatDraftKey)
            }
            return RetractOutcome.RolledBack(request.key)
        }

        private fun kept(key: String): RetractOutcome {
            branch = "kept"
            write(key)
            return RetractOutcome.Kept(request.key)
        }

        private fun failed(problem: Problem): RetractOutcome {
            write(request.chatDraftKey)
            return RetractOutcome.Failed(request.key, problem)
        }

        /**
         * Puts the message in front of the chat's draft and the queued text after
         * it. For another [key], all of that goes in front of what is stored there,
         * and the chat's draft is removed.
         */
        private fun write(key: String) {
            val chat = drafts.load(request.chatDraftKey)
            val own = mergeInFront(message, emptyList(), chat)
            val text = listOfNotNull(own.text, queued).filter { it.isNotEmpty() }.joinToString("\n\n")
            val moved = key != request.chatDraftKey
            val there = if (moved) drafts.load(key) else null
            val merged = mergeInFront(text, own.files, there)
            // A draft already under the key keeps its persona.
            val persona = there?.personaId ?: chat?.personaId
            val private = there?.isPrivate == true ||
                (!moved && chat?.isPrivate == true) ||
                (key == request.newChatDraftKey && request.isPrivate)
            save(key, merged.text, merged.files, persona, private)
            if (moved && chat != null) drafts.delete(request.chatDraftKey, chat.id)
            message = ""
            queued = null
            draftReturned()
        }

        /** Under a new id and marked with the turn, which is how an open field takes it up. */
        private fun save(key: String, text: String, files: List<AttachedFile>, personaId: String?, isPrivate: Boolean) {
            drafts.save(
                key,
                Draft(
                    UUID.randomUUID().toString(),
                    text,
                    restoredFromTurnId = turnId,
                    files = files,
                    personaId = personaId,
                    isPrivate = isPrivate,
                ),
            )
        }

        /** Ids only: the text never reaches the log. */
        fun note(outcome: RetractOutcome) {
            val ids = buildMap {
                threadId?.let { put("threadId", it) }
                put("turnId", turnId)
                put("branch", branch)
                put("result", if (outcome is RetractOutcome.Failed) "failed" else "ok")
            }
            log.log("retract.end", ids)
        }
    }
}
