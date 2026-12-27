package sk.awantech.stem.core.attach

object AttachmentLimits {
    const val MAX_ATTACHMENTS = 10
    const val MAX_UPLOAD_FILES = 20
    const val MAX_FILE_BYTES = 100 * 1024 * 1024

    /** Above this many bytes to upload, a metered network is asked about first. */
    const val METERED_ASK_BYTES = 20 * 1024 * 1024
    const val LONG_EDGE_PX = 2000
    const val JPEG_QUALITY = 90

    /** How long an upload is used before the file is uploaded again. */
    const val HANDLE_FRESH_MS = 45 * 60_000

    /** The age at which a copy that nothing names is removed. */
    const val SWEEP_AGE_MS = 24 * 3_600_000
}

/** What can still be added to a message. */
data class Room(val attachments: Int, val uploadFiles: Int)

fun room(entries: List<AttachedFile>): Room = Room(
    attachments = maxOf(0, AttachmentLimits.MAX_ATTACHMENTS - entries.size),
    uploadFiles = maxOf(0, AttachmentLimits.MAX_UPLOAD_FILES - entries.uploadFiles().size),
)

fun fits(entries: List<AttachedFile>): Boolean =
    entries.size <= AttachmentLimits.MAX_ATTACHMENTS &&
        entries.uploadFiles().size <= AttachmentLimits.MAX_UPLOAD_FILES

/** An upload time in the future means the clock was set back, so the age is unknown. */
fun isFresh(u: Upload, nowMs: Long): Boolean =
    u.uploadedAtMs <= nowMs && nowMs < u.uploadedAtMs + AttachmentLimits.HANDLE_FRESH_MS

/** The size of the upload files that have no fresh upload, with [uploads] keyed by file id. */
fun bytesToUpload(entries: List<AttachedFile>, uploads: Map<String, Upload>, nowMs: Long): Long =
    entries.uploadFiles()
        .filterNot { file -> uploads[file.id]?.let { isFresh(it, nowMs) } == true }
        .sumOf { it.bytes }
