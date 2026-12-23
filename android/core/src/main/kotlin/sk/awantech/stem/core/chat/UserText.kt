package sk.awantech.stem.core.chat

/**
 * A user message without what the server appends to it: the text of attached
 * files and notes about files it left out, each starting its own paragraph.
 * [skipped] is true when a file was left out. [names] are the files named
 * there, read or left out, in order: history keeps only a message's images
 * as attachments, so this is the one place the others are named.
 */
data class UserText(val text: String, val skipped: Boolean, val names: List<String> = emptyList()) {
    companion object {
        private const val FILE = "Attached file: "
        private const val SKIPPED = "(Skipped unsupported attachment: "
        private const val HEIC = " (could not decode HEIC)"
        private const val NEXT = "(?=Attached file: |\\(Skipped unsupported attachment: )"
        private val APPENDED = Regex("(^|\\n\\n)(Attached file: |\\(Skipped unsupported attachment: )[\\s\\S]*$")

        /** The end of a file's fenced text: the closing fence, before the next entry or the end. */
        private val FENCE_END = Regex("\\n```(\\n\\n$NEXT|\\z)")
        private val PARAGRAPH_END = Regex("\\n\\n$NEXT")

        fun split(content: String): UserText {
            val match = APPENDED.find(content) ?: return UserText(content, false)
            val tail = content.substring(match.groups[2]!!.range.first)
            return UserText(content.substring(0, match.range.first).trim(), SKIPPED in match.value, names(tail))
        }

        /**
         * Each file's text is `Attached file: <name>`, then its text in a fence;
         * entries are a blank line apart, and the one skip note, naming the files
         * apart by commas, comes last.
         */
        private fun names(tail: String): List<String> {
            val names = mutableListOf<String>()
            var at = 0
            while (at < tail.length) {
                if (tail.startsWith(SKIPPED, at)) {
                    tail.substring(at + SKIPPED.length).removeSuffix(")").split(", ")
                        .mapTo(names) { it.removeSuffix(HEIC) }
                    break
                }
                if (!tail.startsWith(FILE, at)) break
                val header = tail.indexOf('\n', at).let { if (it < 0) tail.length else it }
                names += tail.substring(at + FILE.length, header)
                // The closing fence first, so that a blank line inside the text does not end it.
                val end = FENCE_END.find(tail, minOf(header + 1, tail.length))
                    ?: PARAGRAPH_END.find(tail, header)
                    ?: break
                at = end.range.last + 1
            }
            return names
        }
    }
}
