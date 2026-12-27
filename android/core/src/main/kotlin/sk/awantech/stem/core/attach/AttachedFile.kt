package sk.awantech.stem.core.attach

import kotlinx.serialization.Serializable

/**
 * One attachment of a message, naming the copy the app keeps of it. A PDF sent
 * as page images has them in [pages]; they are then uploaded in its place.
 */
@Serializable
data class AttachedFile(
    val id: String,
    val name: String,
    val mime: String,
    val bytes: Long,
    val pages: List<AttachedFile>? = null,
)

/** What the server returned for one uploaded file, and when. */
@Serializable
data class Upload(val handle: String, val uploadedAtMs: Long)

/** The files that go to the server for this attachment. */
fun AttachedFile.uploadFiles(): List<AttachedFile> = pages ?: listOf(this)

fun List<AttachedFile>.uploadFiles(): List<AttachedFile> = flatMap { it.uploadFiles() }

/** The names of the upload files, in the order they are sent. */
fun List<AttachedFile>.names(): List<String> = uploadFiles().map { it.name }
