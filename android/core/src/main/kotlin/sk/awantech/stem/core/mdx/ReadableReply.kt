package sk.awantech.stem.core.mdx

import sk.awantech.stem.core.markdown.InlineText
import sk.awantech.stem.core.markdown.MarkdownParser
import sk.awantech.stem.core.markdown.MdBlock

/** A reply as something a person can read: blocks for a chat, one line for a preview. */
object ReadableReply {
    // Component tags (<FactChange … />, <Form …>) are markup, not words.
    private val componentTag = Regex(
        """</?[A-Z][\p{L}\p{M}\p{Nd}\p{Pc}.]*+(?:[$REGEX_SPACE]$TAG_ATTRS)?/?>""",
    )
    // A tag still being written: no `>` yet. The opening form must not follow a letter or digit,
    // so that "List<String" stays.
    private val unfinishedTag = Regex(
        """(?:</|(?<![\p{L}\p{Nd}])<)[A-Z][A-Za-z0-9]*+""" +
            """(?:[$REGEX_SPACE](?:[^<>"'`]++|"[^"]*+"|'[^']*+')*+(?:"[^"]*+|'[^']*+)?)?$""",
    )
    private val lineBreak = Regex("[\n\u000B\u000C\r\u0085\u2028\u2029]")
    private val tableRule = Regex("""^\|?[$REGEX_SPACE]*:?-{3,}""")

    // Possessive, so that a long line cannot overflow the regex engine's stack.
    private val rule = Regex("""^(?:[-*_][$REGEX_SPACE]*+){3,}+$""")
    private val blockMarker = Regex(
        """^(?:>[$REGEX_SPACE]*+)*+""" +
            """(?:#{1,6}[$REGEX_SPACE]+|[-*+][$REGEX_SPACE]+(?:\[[ xX]\][$REGEX_SPACE]+)?|\p{Nd}+[.)][$REGEX_SPACE]+)?""",
    )
    private val spaces = Regex("[$REGEX_SPACE]+")

    fun blocks(text: String, format: String?): List<MdBlock> =
        MarkdownParser.parse(if (format == "md") text else MdxCopy.markdown(dropUnfinishedTag(text)))

    /** A streaming reply can end inside a tag, which would show as text until its `>` arrives. */
    private fun dropUnfinishedTag(text: String): String {
        var fence: MdxTreeParser.Fence? = null
        for (line in text.split("\n")) {
            val open = fence
            if (open == null) {
                fence = MdxTreeParser.fenceOpen(line)
            } else if (MdxTreeParser.isFenceClose(line, open)) {
                fence = null
            }
        }
        if (fence != null) return text
        val start = text.lastIndexOf('\n') + 1
        return text.substring(0, start) + text.substring(start).replace(unfinishedTag, "")
    }

    /**
     * A message body as one line of plain text: block markers (headings, quotes, bullets, fences,
     * table rules) and inline markup go, and lines join with spaces so emphasis that wraps still
     * parses.
     */
    fun preview(text: String): String {
        val lines = MdxTreeParser.stripCiteMarkers(text).split(lineBreak).mapNotNull { raw ->
            var t = raw.replace(componentTag, " ").trimSpaces()
            if (t.startsWith("```") || t.startsWith("~~~")) return@mapNotNull null
            if (tableRule.containsMatchIn(t) || rule.containsMatchIn(t)) return@mapNotNull null
            t = t.replaceFirst(blockMarker, "")
            if (t.startsWith("|")) t = t.replace("|", " ")
            t.ifEmpty { null }
        }
        val plain = InlineText.parse(lines.joinToString(" ")).joinToString("") { it.text }
        return plain.replace(spaces, " ").trimSpaces()
    }
}
