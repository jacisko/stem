package sk.awantech.stem.core.send

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.Upload
import sk.awantech.stem.core.wire.StartTurnInput

/** One send that is not settled yet, as it is kept on the device. */
@Serializable
data class SendRecord(
    // Written even at its default, so that a file always says which format it has.
    @OptIn(ExperimentalSerializationApi::class)
    @EncodeDefault
    val version: Int = 2,
    val turnId: String,
    val input: StartTurnInput,
    val draftKey: String,
    val draftId: String,
    val folderId: String? = null,
    val firstAttemptMs: Long,
    val knownThreadIds: List<String>? = null,
    val state: State = State.Sending,
    val reason: AskReason? = null,
    /**
     * The latest wall time a check read for this send. A clock that shows less
     * later was set back, so the send's age can no longer be trusted.
     */
    val lastSeenMs: Long? = null,
    /** The server this send was for; it may reach no other on its own. */
    val serverUrl: String? = null,
    /** The attachments of the message. */
    val entries: List<AttachedFile> = emptyList(),
    /** The handle each upload file got, by the file's id. */
    val uploads: Map<String, Upload> = emptyMap(),
    /** When the start request of a send with files went out; null before that. */
    val postedAtMs: Long? = null,
    /**
     * Whether a refusal, Edit or a lost pairing puts the text back into its field.
     * False for a send from a component of a reply, whose text is dropped instead.
     */
    val restoreOnRefuse: Boolean = true,
) {
    enum class State { Sending, AskUser }

    enum class AskReason { Interrupted, TooOld, Stopped, NotFound, UploadFailed }
}
