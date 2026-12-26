package sk.awantech.stem.core.mdx

import sk.awantech.stem.core.markdown.MarkdownParser
import sk.awantech.stem.core.markdown.MdBlock

/**
 * What "Copy" puts on the clipboard for a reply: plain Markdown with every MDX component turned
 * into the Markdown a person would have written for it (a Callout a quote, Steps a numbered list,
 * a Chart a table of its numbers).
 */
object MdxCopy {
    private val calloutLabels = mapOf("info" to "Note", "warn" to "Warning", "success" to "Done", "danger" to "Caution")

    /** The reply as Markdown with no component tags left in it. */
    fun markdown(text: String): String = tidy(blocks(MdxTreeParser.parse(text).blocks))

    /** One component as the blocks of its readable text. */
    fun blocks(c: MdxComponent): List<MdBlock> = MarkdownParser.parse(tidy(block(c)))

    private fun blocks(list: List<MdxBlock>): String =
        list.map(::block).filter { it.trimBlank().isNotEmpty() }.joinToString("\n\n")

    private val blockStart = Regex("""^([$REGEX_SPACE]*([-*+]|\p{Nd}+[.)])[$REGEX_SPACE]|#|>|```|~~~|\|)""")

    private fun block(b: MdxBlock): String {
        val c = when (b) {
            is MdxBlock.Md -> return stripTags(b.text)
            is MdxComponent -> b
        }
        val a = c.attrs
        return when (c.name) {
            "Callout" -> {
                val label = calloutLabels[a["type"] ?: ""] ?: "Note"
                val body = blocks(c.children)
                val opensWithProse = !blockStart.containsMatchIn(body)
                val text = if (body.isNotEmpty() && opensWithProse) "**$label:** $body" else "**$label**\n\n$body"
                quote(text.trimBlank())
            }
            "Steps" -> numbered(named(c, "Step").map { blocks(it.children) })
            "Collapsible", "Tab" -> titled(a["title"] ?: a["label"], blocks(c.children))
            "Tabs" -> blocks(c.children)
            "DataTable" -> titled(a["caption"], dataTable(c))
            "Chart" -> {
                var title = a["title"]
                val unit = a["unit"]
                if (!title.isNullOrEmpty() && !unit.isNullOrEmpty()) title = "$title ($unit)"
                titled(title, dataTable(c))
            }
            "Stats" -> stats(c.data?.value)
            "Compare" -> compare(c.data?.value, a["recommend"])
            "Diagram" -> {
                val source = c.data?.value?.trimBlank() ?: ""
                val lang = c.data?.lang?.ifEmpty { null } ?: "mermaid"
                titled(a["title"], if (source.isEmpty()) "" else "```$lang\n$source\n```")
            }
            "Quiz" -> titled(a["topic"], numbered(named(c, "Question").map(::question)))
            "Question" -> question(c)
            "Form" -> titled(a["prompt"], named(c, "Field").joinToString("\n", transform = ::field))
            "Field" -> field(c)
            "FactChange" -> factChange(a)
            "Replies", "Reply" -> ""
            // Step, Choice, Option and unknown tags: their content, without the tag.
            else -> blocks(c.children)
        }
    }

    private fun dataTable(c: MdxComponent): String = MdxDataParse.table(c.data?.value)?.let(::table) ?: ""

    private fun named(c: MdxComponent, name: String): List<MdxComponent> =
        c.children.filterIsInstance<MdxComponent>().filter { it.name == name }

    private fun factChange(a: Map<String, String>): String {
        val custom = a["label"]?.takeUnless { it.endsWith("?") }
        val label = custom ?: if (a["kind"] == "save") "Saved" else "Retired"
        val line = "- **$label:** ${a["text"] ?: ""}".trimEnd(::isBlankChar)
        val reason = a["reason"]
        return if (reason.isNullOrEmpty()) line else "$line ($reason)"
    }

    private fun question(q: MdxComponent): String {
        val lines = mutableListOf(q.attrs["prompt"] ?: "")
        lines += named(q, "Choice").map { "- " + blocks(it.children) }
        val answer = q.attrs["answer"]
        if (!answer.isNullOrEmpty()) lines += listOf("", "Answer: $answer")
        return lines.filterIndexed { i, line -> line.isNotEmpty() || i > 0 }.joinToString("\n")
    }

    private fun field(f: MdxComponent): String {
        val label = f.attrs["label"] ?: f.attrs["name"] ?: ""
        val options = named(f, "Option").map { "  - " + blocks(it.children) }
        return (listOf("- $label") + options).joinToString("\n")
    }

    private fun stats(raw: String?): String {
        val t = MdxDataParse.table(raw) ?: return ""
        return t.rows.joinToString("\n") { r ->
            val unit = r["unit"]?.string
            val v = r["value"]
            val value = if (v is OJSON.Num) MdxFormat.compact(v.value, unit) else cell(v)
            val delta = present(r["delta"])?.let { cell(it).trimBlank() } ?: ""
            val previous = MdxDataParse.number(r["previous"])
            val change = when {
                delta.isNotEmpty() -> " ($delta)"
                previous != null -> " (was ${MdxFormat.compact(previous, unit)})"
                else -> ""
            }
            "- **${cell(r["label"])}:** $value$change"
        }
    }

    private fun compare(raw: String?, recommend: String?): String {
        val t = MdxDataParse.table(raw) ?: return ""
        val pick = recommend?.trimBlank()?.lowercase()
        fun list(v: OJSON?): List<String> = when {
            v is OJSON.Arr -> v.items.map(::cell).filter { it.isNotEmpty() }
            v is OJSON.Str && v.value.isNotEmpty() -> listOf(v.value)
            else -> emptyList()
        }
        return t.rows.take(4).joinToString("\n\n") { r ->
            val name = cell(present(r["name"]) ?: r["option"])
            val summary = cell(present(r["summary"]) ?: present(r["bestFor"]) ?: r["best_for"])
            val picked = !pick.isNullOrEmpty() && name.trimBlank().lowercase() == pick
            val head = "**$name**" + (if (picked) " (recommended)" else "") + (if (summary.isEmpty()) "" else ": $summary")
            val items = list(r["pros"]).map { "- Pro: $it" } + list(r["cons"]).map { "- Con: $it" }
            (listOf(head) + items).joinToString("\n")
        }
    }

    /** JS `??`: a missing key and a JSON null both fall through. */
    private fun present(v: OJSON?): OJSON? = v?.takeUnless { it == OJSON.Null }

    private fun cell(v: OJSON?): String = when (v) {
        null -> ""
        is OJSON.Arr -> v.items.joinToString(", ", transform = ::cell)
        else -> v.text
    }

    private fun table(t: MdxTable): String {
        if (t.columns.isEmpty()) return ""
        fun escape(s: String) = s.replace("|", "\\|").replace("\n", " ")
        fun line(cells: List<String>) = "| " + cells.joinToString(" | ", transform = ::escape) + " |"
        val rows = t.rows.map { r -> line(t.columns.map { cell(r[it]) }) }
        return (listOf(line(t.columns), line(t.columns.map { "---" })) + rows).joinToString("\n")
    }

    private fun titled(title: String?, body: String): String {
        val t = title?.trimBlank() ?: ""
        return listOf(if (t.isEmpty()) "" else "**$t**", body).filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    private fun numbered(items: List<String>): String =
        items.filter { it.trimBlank().isNotEmpty() }.mapIndexed { i, s ->
            val marker = "${i + 1}. "
            val pad = " ".repeat(marker.length)
            marker + s.split("\n").mapIndexed { j, l -> if (j > 0 && l.isNotEmpty()) pad + l else l }.joinToString("\n")
        }.joinToString("\n")

    private fun quote(body: String): String =
        body.split("\n").joinToString("\n") { if (it.isEmpty()) ">" else "> $it" }

    private val fenceRegex = Regex("""^[$REGEX_SPACE]{0,3}(`{3,}|~{3,})""")
    private val lonelyTag = Regex(
        """^[$REGEX_SPACE]*</?[A-Z][\p{L}\p{M}\p{Nd}\p{Pc}.]*(?:[$REGEX_SPACE][^>]*)?/?>[$REGEX_SPACE]*$""",
    )
    private val codeSpan = Regex("`+[^`]*`+")

    private val inlineTag = Regex("""</?[A-Z][\p{L}\p{M}\p{Nd}\p{Pc}.]*+(?:[$REGEX_SPACE]$TAG_ATTRS)?/?>""")

    /**
     * Component tags left in a Markdown run (an inline <Kbd>, a reply that is not valid MDX): the
     * tags go, their words stay. Code is left as written.
     */
    private fun stripTags(md: String): String {
        val out = mutableListOf<String>()
        var fence: String? = null
        for (line in md.split("\n")) {
            val marker = fenceRegex.find(line)?.groupValues?.get(1)
            val open = fence
            if (open != null) {
                if (marker != null && marker.first() == open.first() && marker.length >= open.length &&
                    line.trimSpaces().drop(marker.length).trimSpaces().isEmpty()
                ) {
                    fence = null
                }
                out += line
            } else if (marker != null) {
                fence = marker
                out += line
            } else if (!lonelyTag.containsMatchIn(line)) {
                out += stripInline(line)
            }
        }
        return out.joinToString("\n")
    }

    /** Tags removed outside `code spans`. */
    private fun stripInline(line: String): String {
        val result = StringBuilder()
        var at = 0
        for (m in codeSpan.findAll(line)) {
            result.append(line.substring(at, m.range.first).replace(inlineTag, ""))
            result.append(m.value)
            at = m.range.last + 1
        }
        return result.append(line.substring(at).replace(inlineTag, "")).toString()
    }

    private val blankRuns = Regex("\n{3,}")

    private fun tidy(md: String): String = md.replace(blankRuns, "\n\n").trimBlank()
}
