package sk.awantech.stem.core.net

/** One server-sent-events block. */
data class SseBlock(val event: String?, val id: String?, val data: String?)

/**
 * Incremental SSE framing: feed it lines, it hands back each block at the
 * blank line that ends it. Tolerates CRLF and a missing space after the colon.
 */
class SseParser {
    private var event: String? = null
    private var id: String? = null
    private val data = mutableListOf<String>()

    /**
     * Returns a finished block when [line] is the blank separator.
     * Comment-only blocks come back as an empty block (proof of life).
     */
    fun feed(line: String): SseBlock? {
        val text = line.removeSuffix("\r")
        if (text.isEmpty()) {
            val block = SseBlock(event, id, data.takeIf { it.isNotEmpty() }?.joinToString("\n"))
            event = null
            id = null
            data.clear()
            return block
        }
        if (text.startsWith(":")) return null
        val field = text.substringBefore(':')
        val value = text.substringAfter(':', "").removePrefix(" ")
        when (field) {
            "event" -> event = value
            "id" -> id = value
            "data" -> data.add(value)
        }
        return null
    }
}
