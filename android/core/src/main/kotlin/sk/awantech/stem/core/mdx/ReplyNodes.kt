package sk.awantech.stem.core.mdx

import sk.awantech.stem.core.markdown.InlineText
import sk.awantech.stem.core.markdown.MarkdownParser
import sk.awantech.stem.core.markdown.MdBlock

/** A piece of a reply as it is drawn: a run of Markdown, or one component. */
sealed interface ReplyNode {
    data class Markdown(val blocks: List<MdBlock>) : ReplyNode

    /**
     * [readable] is the component as plain Markdown blocks, for a view that shows it as text. Empty
     * for [ComponentSpec.Children], whose content is drawn from its nodes.
     */
    data class Component(val spec: ComponentSpec, val readable: List<MdBlock>) : ReplyNode
}

/** A reply's text as nodes, every component parsed into its [ComponentSpec]. */
object ReplyNodes {
    private const val MAX_REPLIES = 4
    private const val MAX_OPTIONS = 4

    fun of(text: String): List<ReplyNode> =
        nodes(MdxTreeParser.parse(ReadableReply.dropUnfinishedTag(text)).blocks, emptyList())

    private fun nodes(blocks: List<MdxBlock>, path: List<Int>): List<ReplyNode> =
        blocks.mapIndexedNotNull { i, b -> node(b, path + i) }

    private fun node(b: MdxBlock, path: List<Int>): ReplyNode? = when (b) {
        is MdxBlock.Md -> MarkdownParser.parse(b.text).takeIf { it.isNotEmpty() }?.let(ReplyNode::Markdown)
        is MdxComponent -> spec(b, path)?.let { ReplyNode.Component(it, readable(b, it)) }
    }

    private fun readable(c: MdxComponent, spec: ComponentSpec): List<MdBlock> = when (spec) {
        is ComponentSpec.Children -> emptyList()
        is ComponentSpec.FactChange -> spec.readable
        else -> MdxCopy.blocks(c)
    }

    private fun spec(c: MdxComponent, path: List<Int>): ComponentSpec? {
        val a = c.attrs
        // While the component streams, the data's rows complete so far.
        val rows = if (c.closed) c.data?.value else MdxDataParse.completeRows(c.data?.value)
        fun children() = nodes(c.children, path)
        fun fallback() = ComponentSpec.Children(c.name, children(), path)
        return when (c.name) {
            "Callout" -> ComponentSpec.Callout(a["type"], children(), path)
            "Steps" -> ComponentSpec.Steps(children(), path)
            "Tabs" -> {
                val tabs = c.children.withIndex().mapNotNull { (i, b) ->
                    (b as? MdxComponent)?.takeIf { it.name == "Tab" }
                        ?.let { ComponentSpec.Tab(it.attrs["label"], nodes(it.children, path + i)) }
                }
                if (tabs.isEmpty()) fallback() else ComponentSpec.Tabs(tabs, path)
            }
            "Collapsible" -> ComponentSpec.Collapsible(a["title"], children(), path)
            "Chart" -> {
                val data = MdxChartData.from(rows)
                ComponentSpec.Chart(MdxChartKind.of(a["type"], data), a["title"], a["unit"], data, c.closed, path)
            }
            "DataTable" -> ComponentSpec.DataTable(
                a["caption"], MdxDataParse.table(rows)?.takeIf { it.columns.isNotEmpty() }, c.closed, path,
            )
            "Stats" -> ComponentSpec.Stats(MdxStat.list(rows), c.closed, path)
            "Compare" -> ComponentSpec.Compare(a["recommend"], compareOptions(rows, a["recommend"]), c.closed, path)
            "Diagram" -> ComponentSpec.Diagram(a["title"], c.data?.value ?: "", c.closed, path)
            "Quiz" -> {
                val questions = named(c.children, "Question").map { q ->
                    ComponentSpec.Question(q.attrs["prompt"], named(q.children, "Choice").map { plain(it.children) }, q.attrs["answer"])
                }
                if (questions.isEmpty()) fallback() else ComponentSpec.Quiz(a["topic"], questions, path)
            }
            "Form" -> {
                val fields = fields(c.children)
                val prompt = a["prompt"]
                val key = (prompt ?: "") + "|" + fields.joinToString(",") { it.key }
                if (fields.isEmpty()) fallback() else ComponentSpec.Form(prompt, a["submitLabel"], fields, key, path)
            }
            "Replies" -> ComponentSpec.Replies(
                named(c.children, "Reply").map { plain(it.children) }.filter { it.isNotEmpty() }.take(MAX_REPLIES),
                c.closed,
                path,
            )
            "FactChange" -> ComponentSpec.FactChange(MdxCopy.blocks(c), path)
            // Parts that draw nothing outside their parent.
            "Reply", "Field" -> null
            else -> fallback()
        }
    }

    private fun compareOptions(rows: String?, recommend: String?): List<ComponentSpec.CompareOption>? {
        val table = MdxDataParse.table(rows)?.takeIf { it.rows.isNotEmpty() } ?: return null
        val pick = recommend?.trimSpaces()?.lowercase()
        fun list(v: OJSON?): List<String> = when (v) {
            is OJSON.Arr -> v.items.map { it.text }.filter { it.isNotEmpty() }
            is OJSON.Str -> if (v.value.isNotEmpty()) listOf(v.value) else emptyList()
            else -> emptyList()
        }
        return table.rows.take(MAX_OPTIONS).map { r ->
            val name = (r["name"] ?: r["option"])?.text ?: ""
            ComponentSpec.CompareOption(
                name = name,
                summary = (r["summary"] ?: r["bestFor"] ?: r["best_for"])?.text ?: "",
                pros = list(r["pros"]),
                cons = list(r["cons"]),
                recommended = !pick.isNullOrEmpty() && name.trimSpaces().lowercase() == pick,
            )
        }
    }

    private fun fields(children: List<MdxBlock>): List<ComponentSpec.FormField> =
        named(children, "Field").mapIndexed { i, f ->
            val a = f.attrs
            val key = a["name"] ?: a["label"] ?: "field-$i"
            val options = named(f.children, "Option").map { plain(it.children) }.filter { it.isNotEmpty() }
            val kind = when (a["type"]) {
                "textarea" -> ComponentSpec.FieldKind.TEXTAREA
                "number" -> ComponentSpec.FieldKind.NUMBER
                "choice" -> ComponentSpec.FieldKind.CHOICE
                else -> if (options.isNotEmpty()) ComponentSpec.FieldKind.CHOICE else ComponentSpec.FieldKind.TEXT
            }
            ComponentSpec.FormField(
                key = key,
                label = a["label"] ?: a["name"] ?: key,
                kind = kind,
                options = options,
                placeholder = a["placeholder"],
                hint = a["hint"],
                multiple = a["multiple"] == "true",
                other = a["other"] == "true",
            )
        }

    private fun named(blocks: List<MdxBlock>, name: String): List<MdxComponent> =
        blocks.filterIsInstance<MdxComponent>().filter { it.name == name }

    /** What a run of blocks reads as, without Markdown markup: a choice's label, a reply's text. */
    internal fun plain(blocks: List<MdxBlock>): String =
        blocks.joinToString("\n") { b ->
            when (b) {
                is MdxBlock.Md -> InlineText.parse(b.text).joinToString("") { it.text }
                is MdxComponent -> plain(b.children)
            }
        }.trimBlank()
}
