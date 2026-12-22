package sk.awantech.stem.core.markdown

import sk.awantech.stem.core.mdx.REGEX_SPACE
import sk.awantech.stem.core.mdx.trimBlank
import sk.awantech.stem.core.mdx.trimSpaces

/** Block-level structure of a reply. Inline styling is left to [InlineText], one text run at a time. */
sealed interface MdBlock {
    data class Heading(val level: Int, val text: String) : MdBlock
    data class Paragraph(val text: String) : MdBlock
    data class Code(val lang: String, val text: String) : MdBlock
    data class Quote(val blocks: List<MdBlock>) : MdBlock
    data class ListBlock(val ordered: Boolean, val start: Int, val items: List<List<MdBlock>>) : MdBlock
    data class Table(val header: List<String>, val rows: List<List<String>>) : MdBlock
    data object Rule : MdBlock

    /** A line holding only a picture (`![alt](url)`). */
    data class Image(val alt: String, val url: String) : MdBlock

    /** An MDX component shown as its text. [MarkdownParser] never makes one. */
    data class Component(val name: String, val text: String) : MdBlock
}

object MarkdownParser {
    private val image = Regex(
        """!\[([^\]]*)\]\([$REGEX_SPACE]*([^$REGEX_SPACE]+?)(?:[$REGEX_SPACE]+"[^"]*")?[$REGEX_SPACE]*\)""",
    )

    // Quotes and lists are parsed, and drawn, by recursion, and a reply is model output that
    // can nest them without limit. Real replies stay far below this.
    private const val MAX_DEPTH = 16

    fun parse(source: String): List<MdBlock> = parseBlocks(source.replace("\r\n", "\n").split("\n"), depth = 0)

    private fun parseBlocks(lines: List<String>, depth: Int): List<MdBlock> {
        // Deeper than this the markup stays as written.
        if (depth > MAX_DEPTH) {
            val text = lines.joinToString("\n") { it.trimSpaces() }.trimBlank()
            return if (text.isEmpty()) emptyList() else listOf(MdBlock.Paragraph(text))
        }
        val out = mutableListOf<MdBlock>()
        val para = mutableListOf<String>()
        var i = 0
        fun flush() {
            if (para.isNotEmpty()) out += MdBlock.Paragraph(para.joinToString("\n"))
            para.clear()
        }
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trimSpaces()

            if (trimmed.isEmpty()) {
                flush()
                i++
                continue
            }

            // Fenced code.
            if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
                flush()
                // A fence closes on a line of the same character, at least as long, and nothing
                // else: ````mdx can quote a ``` block.
                val char = trimmed.first()
                val run = trimmed.takeWhile { it == char }.length
                val lang = trimmed.drop(run).trimSpaces()
                val body = mutableListOf<String>()
                i++
                while (i < lines.size) {
                    val t = lines[i].trimSpaces()
                    if (t.length >= run && t.all { it == char }) break
                    body += lines[i]
                    i++
                }
                i++
                out += MdBlock.Code(lang, body.joinToString("\n"))
                continue
            }

            // MDX import/export lines are build-time noise.
            if (trimmed.startsWith("import ") || trimmed.startsWith("export ")) {
                flush()
                i++
                continue
            }

            val heading = heading(trimmed)
            if (heading != null) {
                flush()
                out += heading
                i++
                continue
            }

            if (isRule(trimmed)) {
                flush()
                out += MdBlock.Rule
                i++
                continue
            }

            val images = imageLine(trimmed)
            if (images != null) {
                flush()
                images.forEach { (alt, url) -> out += MdBlock.Image(alt, url) }
                i++
                continue
            }

            if (trimmed.startsWith(">")) {
                flush()
                val inner = mutableListOf<String>()
                while (i < lines.size) {
                    val t = lines[i].trimSpaces()
                    if (!t.startsWith(">")) break
                    inner += t.substring(1).removePrefix(" ")
                    i++
                }
                out += MdBlock.Quote(parseBlocks(inner, depth + 1))
                continue
            }

            if (trimmed.startsWith("|") && i + 1 < lines.size && isTableSeparator(lines[i + 1])) {
                flush()
                val header = cells(trimmed)
                i += 2
                val rows = mutableListOf<List<String>>()
                while (i < lines.size) {
                    val t = lines[i].trimSpaces()
                    if (!t.startsWith("|")) break
                    rows += cells(t)
                    i++
                }
                out += MdBlock.Table(header, rows)
                continue
            }

            val marker = listMarker(line)
            if (marker != null) {
                flush()
                val (list, next) = parseList(lines, i, marker, depth)
                out += list
                i = next
                continue
            }

            para += trimmed
            i++
        }
        flush()
        return out
    }

    /**
     * `![alt](url)` one or more times, and nothing else on the line, as (alt, url) pairs. An
     * optional `"title"` after the URL is dropped.
     */
    fun imageLine(t: String): List<Pair<String, String>>? {
        if (!t.startsWith("![")) return null
        val out = mutableListOf<Pair<String, String>>()
        var at = 0
        for (m in image.findAll(t)) {
            if (t.substring(at, m.range.first).trimSpaces().isNotEmpty()) return null
            out += m.groupValues[1] to m.groupValues[2]
            at = m.range.last + 1
        }
        if (out.isEmpty() || t.substring(at).trimSpaces().isNotEmpty()) return null
        return out
    }

    private class Marker(val indent: Int, val ordered: Boolean, val number: Int, val contentStart: Int)

    private fun listMarker(line: String): Marker? {
        var indent = 0
        var at = 0
        while (at < line.length && (line[at] == ' ' || line[at] == '\t')) {
            indent += if (line[at] == '\t') 4 else 1
            at++
            if (indent > 40) break
        }
        val rest = line.trimStart(' ', '\t')
        val first = rest.firstOrNull() ?: return null
        if (first in "-*+" && rest.getOrNull(1) == ' ') return Marker(indent, false, 1, 2)
        val digits = rest.takeWhile { it.isDigit() }
        if (digits.isNotEmpty() && digits.length < 10) {
            val d = rest.getOrNull(digits.length)
            if ((d == '.' || d == ')') && rest.getOrNull(digits.length + 1) == ' ') {
                return Marker(indent, true, digits.toIntOrNull() ?: 1, digits.length + 2)
            }
        }
        return null
    }

    /** The list starting at [from], and the index of the first line after it. */
    private fun parseList(lines: List<String>, from: Int, first: Marker, depth: Int): Pair<MdBlock, Int> {
        val indent = first.indent
        fun sibling(line: String) = listMarker(line)?.takeIf { it.indent == indent && it.ordered == first.ordered }
        val items = mutableListOf<List<MdBlock>>()
        var i = from
        while (i < lines.size) {
            val m = sibling(lines[i]) ?: break
            val body = mutableListOf(lines[i].trimStart(' ', '\t').drop(m.contentStart))
            i++
            // Continuation: deeper-indented lines, and blank lines followed by them.
            while (i < lines.size) {
                val l = lines[i]
                if (l.trimSpaces().isEmpty()) {
                    val next = lines.getOrNull(i + 1)
                    if (next != null && leadingSpaces(next) > indent && next.trimSpaces().isNotEmpty()) {
                        body += ""
                        i++
                        continue
                    }
                    break
                }
                if (leadingSpaces(l) > indent) {
                    body += l.drop(minOf(leadingSpaces(l), indent + m.contentStart))
                    i++
                    continue
                }
                if (listMarker(l) != null) break
                // Lazy continuation of the item's paragraph.
                body += l.trimSpaces()
                i++
            }
            items += parseBlocks(body, depth + 1)
            // Skip one blank line between items of a loose list.
            if (i + 1 < lines.size && lines[i].trimSpaces().isEmpty() && sibling(lines[i + 1]) != null) i++
        }
        return MdBlock.ListBlock(first.ordered, first.number, items) to i
    }

    private fun leadingSpaces(s: String): Int {
        var n = 0
        for (c in s) {
            n += when (c) {
                ' ' -> 1
                '\t' -> 4
                else -> break
            }
        }
        return n
    }

    private fun heading(t: String): MdBlock? {
        val level = t.takeWhile { it == '#' }.length
        if (level !in 1..6 || t.getOrNull(level) != ' ') return null
        val text = t.drop(level + 1).trimSpaces().trimEnd('#').trimSpaces()
        return MdBlock.Heading(level, text)
    }

    private fun isRule(t: String): Boolean {
        val s = t.replace(" ", "")
        if (s.length < 3 || s.first() !in "-*_") return false
        return s.all { it == s.first() }
    }

    private fun isTableSeparator(line: String): Boolean {
        val t = line.trimSpaces()
        if ('-' !in t || '|' !in t) return false
        return t.all { it in "|-: " }
    }

    private fun cells(row: String): List<String> =
        row.removePrefix("|").removeSuffix("|").split("|").map { it.trimSpaces() }
}
