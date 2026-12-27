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
import sk.awantech.stem.core.send.ATTACHMENTS_UNAVAILABLE
import sk.awantech.stem.core.send.FILE_NOT_ON_PHONE
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.send.Prepared
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.QueueTaken
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StemJson
import java.util.UUID

/**
 * The calls on a chat's server queue: messages sent while a reply runs wait
 * there for the next turn, or are steered into the running one. Holds no
 * state; every change to the queue rows and every error goes through [dispatch].
 */
class ChatQueueActions internal constructor(
    private val client: StemClient,
    private val dispatch: (ChatInput) -> Unit,
    private val threadId: () -> String?,
    private val loadQueue: suspend () -> Unit,
    private val turnSettings: (newChat: Boolean) -> TurnSettings,
    private val uploader: FileUploader?,
    private val files: AttachmentFiles?,
    private val log: EventLog,
) {
    /**
     * Queues [draft] to go out with the next turn, or, with [steer], hands it to
     * the running turn. False when it did not go and the draft should stay.
     */
    suspend fun enqueue(draft: Draft, steer: Boolean): Boolean {
        val id = threadId() ?: return false
        val s = turnSettings(false)
        var input = StartTurnInput(
            draft.text,
            id,
            model = s.model,
            effort = s.effort,
            serviceTier = s.serviceTier,
        )
        if (draft.files.isNotEmpty()) input = upload(draft, input) ?: return false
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
        // The server has the files now. A PDF in page mode has its own copy and those of its pages.
        draft.files.flatMap { listOf(it) + it.pages.orEmpty() }.forEach { files?.delete(it.id) }
        // The pushed queue usually beats this answer; when the chat was idle
        // the server sent it at once and the row is already gone.
        loadQueue()
        if (steer) steer(queued.id)
        return true
    }

    /**
     * [input] naming the uploaded files of [draft], or null when they did not
     * all get to the server. It tries once, so that the user hears at once.
     */
    private suspend fun upload(draft: Draft, input: StartTurnInput): StartTurnInput? {
        val uploader = uploader ?: run {
            dispatch(ChatInput.Failed(ATTACHMENTS_UNAVAILABLE))
            return null
        }
        // Only carries the files through the upload; it is never stored.
        val record = SendRecord(
            turnId = "queue-${UUID.randomUUID()}",
            input = input,
            draftKey = "",
            draftId = draft.id,
            firstAttemptMs = System.currentTimeMillis(),
            entries = draft.files,
        )
        val prepared = uploader.prepare(record, System::currentTimeMillis, save = {}, waitForLive = false)
        val problem = when (prepared) {
            is Prepared.Ready -> return prepared.record.input
            is Prepared.Missing -> FILE_NOT_ON_PHONE
            is Prepared.Refused -> prepared.problem
            Prepared.Failed -> Problem.Unreachable("upload")
        }
        dispatch(ChatInput.Failed(problem))
        return null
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
