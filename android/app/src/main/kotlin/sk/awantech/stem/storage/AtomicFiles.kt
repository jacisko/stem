package sk.awantech.stem.storage

import sk.awantech.stem.core.EventLog
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** Files that are replaced in one step, so that a reader sees the old content or the new. */
object AtomicFiles {
    fun write(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = tmp(file)
        FileOutputStream(tmp).use {
            it.write(bytes)
            // On disk before the rename, or a power cut could leave an empty file under the real name.
            it.fd.sync()
        }
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    /**
     * Null when there is no file, or when it cannot be read or decoded. Such a
     * file is renamed, so that it is kept but not tried again.
     */
    fun <T> read(file: File, decode: (ByteArray) -> T, log: EventLog?): T? {
        if (!file.exists()) return null
        return try {
            decode(file.readBytes())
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
