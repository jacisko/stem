package sk.awantech.stem.core.markdown

import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.node.Code
import org.commonmark.node.Emphasis
import org.commonmark.node.HardLineBreak
import org.commonmark.node.HtmlInline
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.Text
import org.commonmark.parser.Parser
import sk.awantech.stem.core.mdx.TAG_ATTRS

data class InlineRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val code: Boolean = false,
    val strike: Boolean = false,
    val link: String? = null,
)

private val linkPrefixes = listOf("https:", "http:", "mailto:", "tel:", "stem://chat/")

/** Whether a link written in a reply may be opened. Reply text is untrusted. */
fun linkAllowed(url: String): Boolean = linkPrefixes.any { url.startsWith(it, ignoreCase = true) }

/** One run of inline Markdown: bold, italics, strikethrough, code spans, links, phone numbers. */
object InlineText {
    private val parser = Parser.builder()
        .extensions(listOf(StrikethroughExtension.create()))
        // Headings, lists and the like are the block parser's job: here they stay as written.
        .enabledBlockTypes(emptySet())
        .build()

    // Keeps a text such as "[1]: https://…" from being read as a link definition, which shows
    // nothing. Punctuation, so emphasis right after it opens as it would at the start.
    private const val GUARD = "."

    private val componentTag = Regex("""</?[A-Z][A-Za-z0-9]*(?:\s$TAG_ATTRS)?/?>""")

    fun parse(text: String): List<InlineRun> {
        val runs = mutableListOf<InlineRun>()
        walk(parser.parse(GUARD + dropComponentTags(text)), InlineRun(""), runs)
        runs[0] = runs[0].copy(text = runs[0].text.removePrefix(GUARD))
        return merge(runs.filter { it.text.isNotEmpty() }).flatMap(::linkPhones)
    }

    /** Component tags written mid-sentence (`<Kbd>Cmd</Kbd>`): the tag goes, its text stays. */
    private fun dropComponentTags(s: String): String {
        if ('<' !in s) return s
        return s.split("`")
            .mapIndexed { i, part -> if (i % 2 == 1) part else part.replace(componentTag, "") }
            .joinToString("`")
    }

    private fun walk(node: Node, style: InlineRun, out: MutableList<InlineRun>) {
        var inner = style
        when (node) {
            is Text -> out += style.copy(text = node.literal)
            is Code -> out += style.copy(text = node.literal, code = true)
            is HtmlInline -> out += style.copy(text = node.literal)
            is SoftLineBreak, is HardLineBreak -> out += style.copy(text = "\n")
            is Paragraph -> if (node.previous != null) out += style.copy(text = "\n\n")
            is StrongEmphasis -> inner = style.copy(bold = true)
            is Emphasis -> inner = style.copy(italic = true)
            is Strikethrough -> inner = style.copy(strike = true)
            is Link -> inner = style.copy(link = node.destination.takeIf(::linkAllowed))
        }
        var child = node.firstChild
        while (child != null) {
            walk(child, inner, out)
            child = child.next
        }
    }

    /** Joins neighbours of one style: the parser splits text at characters that could be markup. */
    private fun merge(runs: List<InlineRun>): List<InlineRun> {
        val out = mutableListOf<InlineRun>()
        for (run in runs) {
            val last = out.lastOrNull()
            if (last != null && last.copy(text = run.text) == run) {
                out[out.lastIndex] = last.copy(text = last.text + run.text)
            } else {
                out += run
            }
        }
        return out
    }

    private fun linkPhones(run: InlineRun): List<InlineRun> {
        if (run.link != null || run.code) return listOf(run)
        val out = mutableListOf<InlineRun>()
        var at = 0
        for ((range, url) in PhoneLinks.find(run.text)) {
            if (range.first > at) out += run.copy(text = run.text.substring(at, range.first))
            out += run.copy(text = run.text.substring(range), link = url)
            at = range.last + 1
        }
        if (at < run.text.length) out += run.copy(text = run.text.substring(at))
        return out
    }
}
