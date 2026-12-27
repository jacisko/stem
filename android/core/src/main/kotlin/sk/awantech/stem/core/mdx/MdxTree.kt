@file:OptIn(ExperimentalSerializationApi::class)

package sk.awantech.stem.core.mdx

import kotlinx.serialization.EncodeDefault
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient
import kotlinx.serialization.json.JsonClassDiscriminator

// The component tree of an MDX reply: runs of plain Markdown (their raw source) and the components
// between them, nested. The desktop, iOS and this parser must produce the same tree for every
// sample in tests/fixtures/mdx.

@Serializable
data class MdxData(val lang: String, val value: String)

@Serializable
@JsonClassDiscriminator("kind")
sealed interface MdxBlock {
    @Serializable
    @SerialName("md")
    data class Md(val text: String) : MdxBlock
}

@Serializable
@SerialName("component")
data class MdxComponent(
    val name: String,
    @EncodeDefault val attrs: Map<String, String> = emptyMap(),
    val data: MdxData? = null,
    @EncodeDefault val children: List<MdxBlock> = emptyList(),
    /** False while a streaming reply hasn't written the closing tag yet. */
    @Transient val closed: Boolean = true,
) : MdxBlock

@Serializable
data class MdxTree(val blocks: List<MdxBlock>)

// The Java and Android regex engines disagree on what `\s` covers and Android rejects the flag
// that would align them, so the classes are spelled out.
internal const val REGEX_SPACE = """\t\n\f\r\p{Z}"""

// The attributes of a tag, up to its `>` or `/>`. A `<` outside quotes ends the attempt, so that
// a text full of tags that never close is scanned once, not once for every one of them. Possessive,
// so that a long tag cannot overflow the regex engine's stack.
internal const val TAG_ATTRS = """(?:[^<>"'/]++|"[^"]*+"|'[^']*+'|/(?!>))*+"""

private fun isSpaceChar(c: Char): Boolean = c == '\t' || Character.getType(c) == Character.SPACE_SEPARATOR.toInt()

internal fun isBlankChar(c: Char): Boolean =
    c in '\t'..'\r' || c == '\u0085' || c == '\u2028' || c == '\u2029' || isSpaceChar(c)

/** Trims spaces and tabs, leaving line breaks. */
internal fun String.trimSpaces(): String = trim(::isSpaceChar)

/** Trims all whitespace, line breaks and no-break spaces included. */
internal fun String.trimBlank(): String = trim(::isBlankChar)

object MdxTreeParser {
    /** Components whose first fenced code child is their data, not prose. */
    private val dataComponents = setOf("Chart", "DataTable", "Stats", "Compare", "Diagram")

    // Components nest a few levels deep at most (Tabs > Tab > Steps). Past this a tag is dropped
    // (its content stays) so model output can't build a tree deep enough to overflow the stack.
    private const val MAX_DEPTH = 16

    // A complete opening, closing or self-closing tag: attribute values are plain strings.
    private val tagRegex = Regex("""<(/?)([A-Z][A-Za-z0-9]*)(?![\p{L}\p{M}\p{Nd}\p{Pc}])($TAG_ATTRS)(/?)>""")

    // A whole run of name characters, with its value if one follows: each run is read once,
    // however long it is.
    private val attrRegex = Regex(
        """([-A-Za-z0-9_:.]++)(?:[$REGEX_SPACE]*+=[$REGEX_SPACE]*+(?:"([^"]*+)"|'([^']*+)'))?""",
    )

    private class Frame(val name: String, val attrs: Map<String, String>) {
        val children = mutableListOf<MdxBlock>()
        val md = mutableListOf<String>()
        var data: MdxData? = null
        var dataTaken = false

        fun flush() {
            val text = md.joinToString("\n").trimBlank()
            if (text.isNotEmpty()) children += MdxBlock.Md(text)
            md.clear()
        }
    }

    internal class Fence(val char: Char, val count: Int, val lang: String)

    private sealed interface Token {
        class Text(val text: String) : Token
        class Open(val name: String, val attrs: Map<String, String>) : Token
        class Close(val name: String) : Token
        class SelfClosing(val name: String, val attrs: Map<String, String>) : Token
    }

    fun parse(source: String): MdxTree {
        val text = stripCiteMarkers(source).replace("\r\n", "\n")
        val root = Frame("", emptyMap())
        val stack = mutableListOf(root)
        val ignored = mutableMapOf<String, Int>()
        var fence: Fence? = null
        var dataLines: MutableList<String>? = null
        var dataLang = ""
        // A data component whose fence just ended: its closing tag is due. Models sometimes skip
        // it and carry on with prose, so any other non-blank line closes it here. A later stray
        // closer matches nothing on the stack and is skipped.
        var closerDue = false

        fun closeTop(closed: Boolean) {
            val frame = stack.removeAt(stack.lastIndex)
            val parent = stack.last()
            parent.flush()
            frame.flush()
            parent.children += MdxComponent(frame.name, frame.attrs, frame.data, frame.children, closed)
        }

        for (line in text.split("\n")) {
            if (closerDue && fence == null) {
                val trimmed = line.trimSpaces()
                val name = stack.last().name
                if (trimmed.isEmpty()) continue
                closerDue = false
                if (!"</$name>".startsWith(trimmed) && !trimmed.startsWith("</$name")) closeTop(true)
            }
            var top = stack.last()
            val open = fence
            if (open != null) {
                val data = dataLines
                if (isFenceClose(line, open)) {
                    fence = null
                    if (data != null) {
                        top.data = MdxData(dataLang, data.joinToString("\n"))
                        dataLines = null
                        closerDue = true
                    } else {
                        top.md += line
                    }
                } else if (data != null) {
                    data += line
                } else {
                    top.md += line
                }
                continue
            }
            val opening = fenceOpen(line)
            if (opening != null) {
                fence = opening
                if (stack.size > 1 && top.name in dataComponents && !top.dataTaken) {
                    top.flush()
                    top.dataTaken = true
                    dataLines = mutableListOf()
                    dataLang = opening.lang
                } else {
                    top.md += line
                }
                continue
            }
            val tokens = tagTokens(line)
            if (tokens == null) {
                top.md += line
                continue
            }
            for (token in tokens) {
                top = stack.last()
                when (token) {
                    is Token.Text -> if (token.text.trimSpaces().isNotEmpty()) top.md += token.text
                    is Token.Open -> if (stack.size > MAX_DEPTH) {
                        ignored.merge(token.name, 1, Int::plus)
                    } else {
                        top.flush()
                        stack += Frame(token.name, token.attrs)
                    }
                    is Token.SelfClosing -> {
                        top.flush()
                        top.children += MdxComponent(token.name, token.attrs)
                    }
                    is Token.Close -> {
                        val skipped = ignored[token.name] ?: 0
                        if (skipped > 0) {
                            ignored[token.name] = skipped - 1
                            continue
                        }
                        val at = stack.indexOfLast { it.name == token.name }
                        if (at > 0) while (stack.size > at) closeTop(true)
                    }
                }
            }
        }
        // An unfinished fence inside a data component is still its data so far.
        dataLines?.let { stack.last().data = MdxData(dataLang, it.joinToString("\n")) }
        while (stack.size > 1) closeTop(false)
        root.flush()
        return MdxTree(root.children)
    }

    /** The line as tags and the text between them, when it starts with a tag. */
    private fun tagTokens(line: String): List<Token>? {
        val trimmed = line.trimSpaces()
        if (!trimmed.startsWith("<")) return null
        val matches = tagRegex.findAll(trimmed).toList()
        if (matches.firstOrNull()?.range?.first != 0) return null
        val tokens = mutableListOf<Token>()
        var cursor = 0
        for (m in matches) {
            if (m.range.first > cursor) tokens += Token.Text(trimmed.substring(cursor, m.range.first))
            val (closing, name, rawAttrs, selfClosing) = m.destructured
            val attrs = parseAttrs(rawAttrs)
            tokens += when {
                closing.isNotEmpty() -> Token.Close(name)
                selfClosing.isNotEmpty() -> Token.SelfClosing(name, attrs)
                else -> Token.Open(name, attrs)
            }
            cursor = m.range.last + 1
        }
        if (cursor < trimmed.length) tokens += Token.Text(trimmed.substring(cursor))
        return tokens
    }

    private fun parseAttrs(s: String): Map<String, String> =
        attrRegex.findAll(s).mapNotNull { m ->
            val value = m.groups[2] ?: m.groups[3] ?: return@mapNotNull null
            // A name starts with a letter, `_` or `:`.
            val name = m.groupValues[1].dropWhile { it in "-." || it in '0'..'9' }
            if (name.isEmpty()) null else name to value.value
        }.toMap()

    internal fun fenceOpen(line: String): Fence? {
        val indent = line.takeWhile { it == ' ' }.length
        if (indent > 3) return null
        val rest = line.substring(indent)
        val c = rest.firstOrNull()
        if (c != '`' && c != '~') return null
        val run = rest.takeWhile { it == c }.length
        if (run < 3) return null
        val info = rest.substring(run).trimSpaces()
        if (c == '`' && '`' in info) return null
        return Fence(c, run, info.substringBefore(' '))
    }

    internal fun isFenceClose(line: String, fence: Fence): Boolean {
        val indent = line.takeWhile { it == ' ' }.length
        if (indent > 3) return false
        val rest = line.substring(indent)
        val run = rest.takeWhile { it == fence.char }.length
        return run >= fence.count && rest.substring(run).all { it == ' ' || it == '\t' }
    }

    private val citeSpan = Regex("\uE200[^\uE200\uE201]*\uE201")
    private val citeTail = Regex("\uE200[^\uE200\uE201]*$")
    private val citeMarker = Regex("[\uE200-\uE202]")

    /** Removes OpenAI web-search citation markers. */
    fun stripCiteMarkers(s: String): String {
        if (s.none { it in '\uE200'..'\uE202' }) return s
        return s.replace(citeSpan, "").replace(citeTail, "").replace(citeMarker, "")
    }
}
