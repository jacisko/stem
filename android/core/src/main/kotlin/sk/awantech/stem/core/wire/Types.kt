package sk.awantech.stem.core.wire

import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

// Wire shapes from src/shared/types.ts. Only the fields the phone reads are
// declared; the decoder skips the rest.

// Chats

@Serializable
data class ChatListResult(
    val chats: List<ChatSummary>,
    /** Absent only from a server older than folders. */
    val folders: List<ChatFolder>? = null,
    val inbox: InboxState,
)

/** A user-made chat folder; a null [parentId] means top level. */
@Serializable
data class ChatFolder(
    val id: String,
    val name: String,
    val parentId: String? = null,
    /** Sort order among siblings. */
    val order: Double,
)

@Serializable
data class ChatSummary(
    val threadId: String,
    val title: String,
    val subject: String? = null,
    val preview: String? = null,
    val folderId: String? = null,
    val private: Boolean? = null,
    /** "md" when the chat runs as plain Markdown; null means MDX. */
    val format: String? = null,
    val createdAt: Double,
    /** Unix seconds, but milliseconds for rows created during the running session. */
    val updatedAt: Double,
) {
    /** Null for a chat that has none yet. */
    val displayTitle: String?
        get() = (subject?.takeIf { it.isNotEmpty() } ?: title).ifEmpty { null }
}

@Serializable
data class InboxEntry(
    val readAt: Double? = null,
    val forcedUnread: Boolean? = null,
    val archivedAt: Double? = null,
    val snoozedAt: Double? = null,
    val snoozedUntil: Double? = null,
)

@Serializable
data class InboxState(
    val baseline: Double = 0.0,
    val entries: Map<String, InboxEntry> = emptyMap(),
)

@Serializable
data class ChatHistory(
    val threadId: String,
    val title: String,
    val messages: List<ChatMessage>,
    /** False when the server could read the transcript only partially. */
    val complete: Boolean? = null,
)

@Serializable
data class MessageAttachment(
    val kind: String,
    val name: String? = null,
    val mime: String? = null,
    val dataUrl: String? = null,
    val imageId: String? = null,
    /** Mail with another person: the file kept on the server (GET /files/stem-mailfile:<id>). */
    val fileId: String? = null,
    val size: Double? = null,
)

@Serializable
data class GeneratedImageRef(
    val id: String,
    val threadId: String,
    val mime: String,
    val width: Double? = null,
    val height: Double? = null,
    val prompt: String? = null,
)

/** The answer to `chats:image`. */
@Serializable
data class ImageData(val dataUrl: String, val mime: String)

@Serializable
data class SourceRef(
    val url: String,
    val title: String? = null,
)

@Serializable
data class ActivityItem(
    val id: String,
    val kind: String,
    val type: String,
    val name: String? = null,
    val detail: String? = null,
    val status: String,
    val image: GeneratedImageRef? = null,
)

@Serializable
data class MessageMeta(
    val model: String? = null,
    val effort: String? = null,
)

@Serializable
data class ChatMessage(
    val id: String,
    val role: String,
    val content: String,
    val attachments: List<MessageAttachment>? = null,
    val turnAttachments: List<TurnAttachment>? = null,
    val meta: MessageMeta? = null,
    val turnId: String? = null,
    val runtimeTurnId: String? = null,
    val activity: List<ActivityItem>? = null,
    val sources: List<SourceRef>? = null,
    val images: List<GeneratedImageRef>? = null,
    val createdAt: String? = null,
    val sendFailed: Boolean? = null,
    /**
     * User messages only: sent while the reply ran and read by the model
     * mid-turn (a steer), so the reply around it is one run.
     */
    val steered: Boolean? = null,

    // Client-only.
    /**
     * Where this bubble's text starts inside the turn's accumulated reply,
     * for applying offset deltas.
     */
    @Transient val streamOffset: Int? = null,
    /** Loaded from saved history: deltas for it are ignored until the item completes. */
    @Transient val hydrated: Boolean = false,
    /** Sent from this phone and not yet seen in history. */
    @Transient val optimistic: Boolean = false,
    /** Exists only on this phone; the server has no copy of it. */
    @Transient val localOnly: Boolean = false,
    /** Set on a system message this phone made; its [content] is then empty. */
    @Transient val notice: TurnNotice? = null,
)

/** How a turn ended without finishing its reply. */
sealed interface TurnNotice {
    data object Interrupted : TurnNotice

    /** [error] is the server's words, if it gave any. */
    data class Failed(val error: String?) : TurnNotice
}

// Turns

@Serializable
data class TurnAttachment(
    val name: String,
    val path: String? = null,
    val dataBase64: String? = null,
    val mime: String? = null,
)

@Serializable
data class StartTurnInput(
    val input: String,
    val threadId: String? = null,
    val turnId: String? = null,
    val model: String? = null,
    val effort: String? = null,
    val serviceTier: String? = null,
    val format: String? = null,
    val private: Boolean? = null,
    val attachments: List<TurnAttachment>? = null,
    val personaId: String? = null,
)

@Serializable
data class StartTurnResult(
    val threadId: String? = null,
    val turnId: String? = null,
    val handled: Boolean? = null,
    val canceled: Boolean? = null,
    val assistantMessage: String? = null,
)

/**
 * A chat message sent while the chat's reply was still running
 * (`chats:enqueue`). The server holds it and sends every queued message of
 * the chat as one next turn when the reply ends, unless it is steered into
 * the running turn first (`chats:queueSteer`).
 */
@Serializable
data class QueuedChatMessage(
    val id: String,
    val threadId: String,
    val text: String,
    val attachments: List<Attachment>? = null,
    /** Epoch milliseconds. */
    val createdAt: Double,
    /**
     * "queued" waits for the reply to end; "steering" was handed to the
     * running turn and waits for the model to read it at its next tool call.
     */
    val state: String,
    /** False when it can't be steered (it has attachments). */
    val canSteer: Boolean,
    val deviceId: String? = null,
) {
    @Serializable
    data class Attachment(val kind: String, val name: String? = null)

    val steering: Boolean get() = state == "steering"
}

/** `chats:queueChanged`: the thread's whole queue, oldest first. */
@Serializable
data class ChatQueueChanged(
    val threadId: String,
    val items: List<QueuedChatMessage>,
    val sent: Sent? = null,
) {
    /**
     * The queue went out as the chat's next turn (newer servers): its id and
     * the joined text, so the user bubble shows before history has it.
     */
    @Serializable
    data class Sent(
        val turnId: String,
        val text: String,
        val ids: List<String>,
        val attachments: List<QueuedChatMessage.Attachment>? = null,
    )
}

/** One message `chats:queueTake` handed back (Stop puts it in the composer). */
@Serializable
data class QueueTaken(
    val text: String,
    val attachments: List<TurnAttachment>? = null,
)

@Serializable
data class LiveTurnInfo(
    val threadId: String,
    val turnId: String? = null,
)

// Approvals

@Serializable
data class ExecApprovalRequest(
    val id: String,
    val threadId: String,
    val command: String,
    val cwd: String,
    val prefixes: List<String>,
    val judgeVerdict: String? = null,
    val judgeReason: String? = null,
    val deviceLabel: String? = null,
)

// A proposal's id may be a number or a string. It stays a JsonElement so that
// the answer can send it back with the type it arrived with.

@Serializable
data class McpAdminProposal(
    val id: JsonElement,
    val threadId: String,
    val action: String,
    val name: String? = null,
    val input: JsonElement? = null,
)

@Serializable
data class InstructionsProposal(
    val id: JsonElement,
    val threadId: String,
    val action: String,
    val incomingText: String,
    val suggestedSurface: String? = null,
)

@Serializable
data class SkillProposal(
    val id: JsonElement,
    val threadId: String,
    val name: String,
    val description: String,
    val body: String,
    val isPatch: Boolean,
)

/** An id as text; empty for anything that is neither a string nor a number. */
fun JsonElement.idText(): String {
    if (this !is JsonPrimitive || this is JsonNull) return ""
    if (isString) return content
    val number = doubleOrNull ?: return ""
    return if (number % 1.0 == 0.0) number.toLong().toString() else number.toString()
}

// Models

@Serializable
data class ModelServiceTier(val id: String, val name: String = id)

@Serializable
data class ModelSummary(
    val id: String,
    val displayName: String = id,
    val description: String? = null,
    val provider: String? = null,
    val providerName: String? = null,
    val supportedEfforts: List<String> = emptyList(),
    val defaultEffort: String? = null,
    val serviceTiers: List<ModelServiceTier> = emptyList(),
    val isDefault: Boolean = false,
    val contextWindow: Long? = null,
    val input: List<String> = emptyList(),
) {
    val hasFast get() = serviceTiers.any { it.id == "priority" }
}

// Settings

/** The slice of server settings the phone reads. */
@Serializable
data class ServerSettings(
    val webSearch: WebSearch,
    val defaults: Defaults? = null,
    val customInstructions: Instructions? = null,
    /** Absent on an older server, which has no voice chat. */
    val chatFeatures: ChatFeatures? = null,
) {
    @Serializable
    data class WebSearch(val main: Boolean)

    @Serializable
    data class Defaults(val model: String? = null)

    @Serializable
    data class Instructions(val main: String, val quickChat: String)

    @Serializable
    data class ChatFeatures(val voice: Allow? = null) {
        @Serializable
        data class Allow(val allow: Boolean)
    }
}

// Personas

@Serializable
data class Persona(
    val id: String,
    val name: String,
    /** True when a phone may start a chat as this persona. */
    val clients: Boolean? = null,
)

// Pairing

@Serializable
data class Credentials(
    val serverUrl: String,
    val deviceId: String,
    val token: String,
) {
    // The default data class text would put the token into any log or crash report.
    override fun toString(): String = "Credentials(serverUrl=$serverUrl, deviceId=$deviceId)"
}

/** The answer to `memory:addNote`; [reason] says why a note was not saved. */
@Serializable
data class MemoryNoteResult(val saved: Boolean, val reason: String? = null)

/** The answer to `skills:learn`; [message] says what happened, whether or not [ok]. */
@Serializable
data class SkillLearnResult(val ok: Boolean, val message: String)
