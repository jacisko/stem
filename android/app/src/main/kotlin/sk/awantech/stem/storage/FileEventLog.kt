package sk.awantech.stem.storage

import sk.awantech.stem.core.EventLog
import java.io.File
import java.io.IOException
import java.time.Instant

/** One line per event: the time, the event name, then `k=v` pairs. */
class FileEventLog(private val file: File, private val maxBytes: Long = 262_144) : EventLog {
    @Synchronized
    override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) {
        val line = buildString {
            append(Instant.now()).append(' ').append(event)
            // Anything that does not look like an id could be text someone typed.
            ids.forEach { (k, v) -> append(' ').append(k).append('=').append(if (ID.matches(v)) v else "?") }
            numbers.forEach { (k, v) -> append(' ').append(k).append('=').append(v) }
            append('\n')
        }
        try {
            file.parentFile?.mkdirs()
            file.appendText(line)
            if (file.length() > maxBytes) dropOlderHalf()
        } catch (_: IOException) {
            // A log that cannot be written must not stop what was being logged.
        }
    }

    /** The log as a file to hand out, empty if nothing was logged yet. */
    @Synchronized
    fun export(): File {
        file.parentFile?.mkdirs()
        file.createNewFile()
        return file
    }

    private fun dropOlderHalf() {
        val bytes = file.readBytes()
        var from = bytes.size / 2
        // On to the next line start, so that no line is cut.
        while (from < bytes.size && bytes[from - 1] != '\n'.code.toByte()) from++
        AtomicFiles.write(file, bytes.copyOfRange(from, bytes.size))
    }

    private companion object {
        val ID = Regex("[A-Za-z0-9._:-]{1,80}")
    }
}
