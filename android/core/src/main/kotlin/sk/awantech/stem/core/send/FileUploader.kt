package sk.awantech.stem.core.send

import kotlinx.coroutines.flow.first
import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.Upload
import sk.awantech.stem.core.attach.isFresh
import sk.awantech.stem.core.attach.uploadFiles
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.wire.TurnAttachment
import java.io.File

/** Whether a send's files are on the server, so that its start request may go out. */
sealed interface Prepared {
    /** Every upload is fresh, and [record] names them in its input. */
    data class Ready(val record: SendRecord) : Prepared

    /** The copies of the upload files [ids] are no longer on the device. */
    data class Missing(val ids: Set<String>) : Prepared

    /** The uploads did not get through; trying again later may work. */
    data object Failed : Prepared

    /** The server said no, so trying again is of no use. */
    data class Refused(val problem: Problem) : Prepared
}

/** What the user is told when the files of a message can't be uploaded at all. */
internal val ATTACHMENTS_UNAVAILABLE = Problem.Server("Attachments are not available")

/** What the user is told when the copy of an attached file is gone. */
internal val FILE_NOT_ON_PHONE = Problem.Server("A file is no longer on this phone")

/** Gets the files of a send onto the server. */
class FileUploader(
    private val client: StemClient,
    private val files: AttachmentFiles,
    private val connection: Connection,
    private val log: EventLog,
    private val pause: suspend (Long) -> Unit,
) {
    /**
     * Uploads what has no fresh upload, in order. [save] gets the record after
     * each file, so that a restart uploads only what is left. Without
     * [waitForLive], a file that does not get through is not tried again.
     */
    suspend fun prepare(
        record: SendRecord,
        nowMs: () -> Long,
        save: (SendRecord) -> Unit,
        waitForLive: Boolean = true,
    ): Prepared {
        val wanted = record.entries.uploadFiles()
        if (wanted.isEmpty()) return Prepared.Ready(record)
        val found = wanted.map { files.file(it.id) }
        val missing = wanted.filterIndexed { i, _ -> found[i] == null }.map { it.id }.toSet()
        if (missing.isNotEmpty()) return Prepared.Missing(missing)
        val copies = found.requireNoNulls()
        var current = record

        fun isStale(file: AttachedFile): Boolean =
            current.uploads[file.id]?.let { isFresh(it, nowMs()) } != true

        try {
            // The second pass is for handles that aged while later files went up.
            repeat(2) {
                wanted.forEachIndexed { index, file ->
                    if (isStale(file)) {
                        val handle = upload(record.turnId, index, file, copies[index], waitForLive)
                        current = current.copy(uploads = current.uploads + (file.id to Upload(handle, nowMs())))
                        save(current)
                    }
                }
            }
        } catch (_: StemFailure.Unknown) {
            return Prepared.Failed
        } catch (e: StemFailure) {
            return Prepared.Refused(e.problem)
        }
        val stale = wanted.indexOfFirst(::isStale)
        if (stale >= 0) {
            note("upload.failed", record.turnId, stale, wanted[stale], status = 200)
            return Prepared.Failed
        }
        val attachments = wanted.map {
            TurnAttachment(it.name, path = current.uploads.getValue(it.id).handle, mime = it.mime)
        }
        return Prepared.Ready(current.copy(input = current.input.copy(attachments = attachments)))
    }

    /** The file's handle; throws the last failure once no further try is due. */
    private suspend fun upload(turnId: String, index: Int, file: AttachedFile, copy: File, retry: Boolean): String {
        var failures = 0
        while (true) {
            try {
                val handle = client.upload(copy, file.name, file.mime).handle
                note("upload.ok", turnId, index, file, status = 200)
                return handle
            } catch (e: StemFailure) {
                val wait = RETRY_PAUSES_MS.getOrNull(failures++).takeIf { retry && e is StemFailure.Unknown }
                note(if (wait == null) "upload.failed" else "upload.retry", turnId, index, file, httpStatus(e))
                if (wait == null) throw e
                connection.status.first { it == ConnectionStatus.Live }
                pause(wait)
            }
        }
    }

    /** The HTTP status behind [failure] of an upload, 0 when there was no answer. */
    private fun httpStatus(failure: StemFailure): Int = when (failure) {
        is StemFailure.Unauthorized -> 401
        // Too large is the one refusal the server has for an upload.
        is StemFailure.Refused -> if (failure.problem is Problem.Server) 413 else 0
        is StemFailure.Unknown -> when (val problem = failure.problem) {
            is Problem.Status -> problem.status
            is Problem.BadAnswer -> 200
            else -> 0
        }
    }

    private fun note(event: String, turnId: String, index: Int, file: AttachedFile, status: Int) = log.log(
        event,
        ids = mapOf("turnId" to turnId),
        numbers = mapOf("index" to index.toLong(), "bytes" to file.bytes, "status" to status.toLong()),
    )

    private companion object {
        /** The waits before the second and the third try of one file. */
        val RETRY_PAUSES_MS = listOf(2_000L, 10_000L)
    }
}
