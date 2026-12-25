package sk.awantech.stem.core.chat

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.compose.TurnSettings
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.QueueTaken
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StemJson

/**
 * The calls on a chat's server queue: messages sent while a reply runs wait
 * there for the next turn, or are steered into the running one. Holds no
 * state; every change to the queue rows and every error goes through [dispatch].
 */
internal class ChatQueueActions(
    private val client: StemClient,
    private val dispatch: (ChatInput) -> Unit,
    private val threadId: () -> String?,
    private val loadQueue: suspend () -> Unit,
    private val turnSettings: (newChat: Boolean) -> TurnSettings,
    @Suppress("unused") private val uploader: FileUploader?,
    @Suppress("unused") private val files: AttachmentFiles?,
    private val log: EventLog,
) {
    /**
     * Queues [draft] to go out with the next turn, or, with [steer], hands it to
     * the running turn. False when it did not go and the draft should stay.
     */
    suspend fun enqueue(draft: Draft, steer: Boolean): Boolean {
        val id = threadId() ?: return false
        // Queued files are not uploaded yet, so a draft with files stays in the composer.
        if (draft.files.isNotEmpty()) return false
        val s = turnSettings(false)
        val input = StartTurnInput(
            draft.text,
            id,
            model = s.model,
            effort = s.effort,
            serviceTier = s.serviceTier,
        )
        val queued = try {
            client.call(
                Channels.CHATS_ENQUEUE,
                listOf(StemJson.json.encodeToJsonElement(StartTurnInput.serializer(), input)),
                QueuedChatMessage.serializer(),
            )
        } catch (e: StemFailure) {
            dispatch(ChatInput.Failed(e.problem))
            return false
        }
        log.log("queue.enqueue", mapOf("queueId" to queued.id))
        // The pushed queue usually beats this answer; when the chat was idle
        // the server sent it at once and the row is already gone.
        loadQueue()
        if (steer) steer(queued.id)
        return true
    }

    /** Hands queued message [id] to the running turn; the model reads it at its next tool call. */
    suspend fun steer(id: String) {
        log.log("queue.steer", mapOf("queueId" to id))
        dispatch(ChatInput.QueueRowSteering(id))
        try {
            val answer = client.call(Channels.CHATS_QUEUE_STEER, listOf(JsonPrimitive(id)), JsonElement.serializer())
            if (answer is JsonNull) {
                loadQueue()
                dispatch(ChatInput.Failed(Problem.SteerRefused))
            }
        } catch (e: StemFailure) {
            loadQueue()
            dispatch(ChatInput.Failed(e.problem))
        }
    }

    suspend fun update(id: String, text: String) {
        log.log("queue.update", mapOf("queueId" to id))
        val clean = text.trim()
        dispatch(ChatInput.QueueRowEdited(id, clean))
        try {
            val answer = client.call(
                Channels.CHATS_QUEUE_UPDATE,
                listOf(JsonPrimitive(id), JsonPrimitive(clean)),
                JsonElement.serializer(),
            )
            // An empty text removes the message, and that answer is null too.
            if (answer is JsonNull && clean.isNotEmpty()) dispatch(ChatInput.Failed(Problem.QueuedAlreadySent))
        } catch (e: StemFailure) {
            dispatch(ChatInput.Failed(e.problem))
        }
        loadQueue()
    }

    suspend fun remove(id: String) {
        log.log("queue.remove", mapOf("queueId" to id))
        dispatch(ChatInput.QueueRowRemoved(id))
        try {
            client.run(Channels.CHATS_QUEUE_REMOVE, listOf(JsonPrimitive(id)))
        } catch (e: StemFailure) {
            dispatch(ChatInput.Failed(e.problem))
        }
        loadQueue()
    }

    /** Sends what is held; after a Stop the queue waits for this. */
    suspend fun sendNow() {
        val id = threadId() ?: return
        log.log("queue.send", mapOf("threadId" to id))
        try {
            client.run(Channels.CHATS_QUEUE_SEND, listOf(JsonPrimitive(id)))
        } catch (e: StemFailure) {
            dispatch(ChatInput.Failed(e.problem))
        }
    }

    /**
     * Takes the queued, not steering, messages back off the server, joined
     * with blank lines. Null when none came back with text, or the call failed.
     */
    suspend fun take(): String? {
        val id = threadId() ?: return null
        val taken = try {
            client.call(Channels.CHATS_QUEUE_TAKE, listOf(JsonPrimitive(id)), ListSerializer(QueueTaken.serializer()))
        } catch (_: StemFailure) {
            return null
        }
        if (taken.isEmpty()) return null
        log.log("queue.take", mapOf("threadId" to id), mapOf("count" to taken.size.toLong()))
        dispatch(ChatInput.QueueRowsTaken)
        val text = taken.map { it.text }.filter { it.isNotEmpty() }.joinToString("\n\n")
        if (taken.any { !it.attachments.isNullOrEmpty() }) dispatch(ChatInput.Failed(Problem.QueuedFilesNotReturned))
        return text.ifEmpty { null }
    }
}
