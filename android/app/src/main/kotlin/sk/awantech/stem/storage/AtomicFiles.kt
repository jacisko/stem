package sk.awantech.stem.storage

import sk.awantech.stem.core.EventLog
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

class TooLargeException : IOException("The file is over the size limit")

/** Files that are replaced in one step, so that a reader sees the old content or the new. */
object AtomicFiles {
    fun write(file: File, bytes: ByteArray) = replace(file) { it.write(bytes) }

    /**
     * Copies [source], which the caller closes, and returns the number of bytes.
     * Past [limit] bytes it throws [TooLargeException] and writes no file.
     */
    fun write(file: File, source: InputStream, limit: Long): Long {
        var written = 0L
        replace(file) { out ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                written += read
                if (written > limit) throw TooLargeException()
                out.write(buffer, 0, read)
            }
        }
        return written
    }

    private fun replace(file: File, fill: (FileOutputStream) -> Unit) {
        file.parentFile?.mkdirs()
        val tmp = tmp(file)
        try {
            FileOutputStream(tmp).use {
                fill(it)
                // On disk before the rename, or a power cut could leave an empty file under the real name.
                it.fd.sync()
            }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            // Gone already after a successful move.
            tmp.delete()
        }
    }

    /**
     * Null when there is no file, or when it cannot be read or decoded. Such a
     * file is renamed, so that it is kept but not tried again.
     */
    fun <T> read(file: File, decode: (ByteArray) -> T, log: EventLog?): T? {
        if (!file.exists()) return null
        return try {
            decode(file.readBytes())
        } catch (_: FileNotFoundException) {
            // Removed since the check: nothing is broken, and there is nothing to keep.
            null
        } catch (_: Exception) {
            // The exception is not logged: its message can quote the file's content.
            file.renameTo(File(file.path + ".broken-" + System.currentTimeMillis()))
            log?.log("storage.broken", ids = mapOf("file" to file.name))
            null
        }
    }

    /** Removes the file and what an interrupted write of it may have left. */
    fun delete(file: File) {
        file.delete()
        tmp(file).delete()
    }

    private fun tmp(file: File) = File(file.path + ".tmp")
}
