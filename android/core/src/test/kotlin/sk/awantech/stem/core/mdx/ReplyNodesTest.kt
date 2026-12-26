package sk.awantech.stem.core.mdx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.markdown.MarkdownParser
import sk.awantech.stem.core.markdown.MdBlock

class ReplyNodesTest {
    private fun md(text: String) = ReplyNode.Markdown(MarkdownParser.parse(text))

    private fun specs(text: String): List<ComponentSpec> =
        ReplyNodes.of(text).filterIsInstance<ReplyNode.Component>().map { it.spec }

    private inline fun <reified T : ComponentSpec> only(text: String): T = specs(text).filterIsInstance<T>().single()

    /** The spec class each tag becomes when it has the content it needs. */
    private val expected = mapOf(
        "Callout" to ComponentSpec.Callout::class, "Steps" to ComponentSpec.Steps::class,
        "Tabs" to ComponentSpec.Tabs::class, "Collapsible" to ComponentSpec.Collapsible::class,
        "Chart" to ComponentSpec.Chart::class, "DataTable" to ComponentSpec.DataTable::class,
        "Stats" to ComponentSpec.Stats::class, "Compare" to ComponentSpec.Compare::class,
        "Diagram" to ComponentSpec.Diagram::class, "Quiz" to ComponentSpec.Quiz::class,
        "Form" to ComponentSpec.Form::class, "Replies" to ComponentSpec.Replies::class,
        "FactChange" to ComponentSpec.FactChange::class,
    )

    /** Walks tree and nodes side by side: every Markdown run and component lands where it was. */
    private fun assertMatches(name: String, blocks: List<MdxBlock>, nodes: List<ReplyNode>, path: List<Int>) {
        assertEquals(name, blocks.size, nodes.size)
        for ((i, pair) in blocks.zip(nodes).withIndex()) {
            val (block, node) = pair
            when (block) {
                is MdxBlock.Md -> assertEquals(name, md(block.text), node)
                is MdxComponent -> {
                    val spec = (node as ReplyNode.Component).spec
                    assertEquals("$name ${block.name}", path + i, spec.path)
                    assertEquals("$name ${block.name}", expected[block.name] ?: ComponentSpec.Children::class, spec::class)
                    when (spec) {
                        is ComponentSpec.Callout -> assertMatches(name, block.children, spec.children, path + i)
                        is ComponentSpec.Steps -> assertMatches(name, block.children, spec.children, path + i)
                        is ComponentSpec.Collapsible -> assertMatches(name, block.children, spec.children, path + i)
                        is ComponentSpec.Children -> {
                            assertEquals(name, block.name, spec.name)
                            assertMatches(name, block.children, spec.children, path + i)
                        }
                        is ComponentSpec.Tabs -> for ((t, tab) in spec.tabs.withIndex()) {
                            val c = block.children[t] as MdxComponent
                            assertEquals(name, c.attrs["label"], tab.label)
                            assertMatches(name, c.children, tab.children, path + i + t)
                        }
                        else -> {}
                    }
                }
            }
        }
    }

    @Test
    fun everyComponentMapsToItsSpec() {
        for ((name, fixture) in Fixtures.load()) {
            assertMatches(name, MdxTreeParser.parse(fixture.mdx).blocks, ReplyNodes.of(fixture.mdx), emptyList())
        }

        val charts = specs(Fixtures.load().getValue("chart-line").mdx).map { it as ComponentSpec.Chart }
        assertEquals(listOf(MdxChartKind.LINE, MdxChartKind.DONUT, MdxChartKind.BAR), charts.map { it.kind })
        assertEquals("Monthly bills", charts[0].title)
        assertEquals("€", charts[0].unit)
        assertEquals(listOf("power", "water"), charts[0].data!!.series.map { it.name })
        assertEquals(listOf("2025", "2026"), charts[2].data!!.series.map { it.name })
        assertTrue(charts.all { it.closed })

        val nested = ReplyNodes.of(Fixtures.load().getValue("nested").mdx)
        val tabs = (nested[1] as ReplyNode.Component).spec as ComponentSpec.Tabs
        val collapsible = (tabs.tabs[1].children[0] as ReplyNode.Component).spec as ComponentSpec.Collapsible
        val scatter = (collapsible.children[0] as ReplyNode.Component).spec as ComponentSpec.Chart
        assertEquals(listOf(1, 1, 0, 0), scatter.path)
        assertEquals(MdxChartKind.SCATTER, scatter.kind)

        val table = only<ComponentSpec.DataTable>(Fixtures.load().getValue("datatable-diagram").mdx)
        assertEquals("Largest countries", table.caption)
        assertEquals(listOf("Country", "Area (km²)"), table.table!!.columns)
        val diagram = only<ComponentSpec.Diagram>(Fixtures.load().getValue("datatable-diagram").mdx)
        assertEquals("Order flow", diagram.title)
        assertEquals("flowchart LR\n  App --> Gateway --> Orders --> DB[(Postgres)]", diagram.source)

        val stats = only<ComponentSpec.Stats>(Fixtures.load().getValue("stats").mdx)
        assertEquals(listOf("Revenue", "Churn", "Uptime", "Tickets"), stats.stats!!.map { it.label })
        val compare = only<ComponentSpec.Compare>(Fixtures.load().getValue("compare").mdx)
        assertEquals(
            listOf(
                ComponentSpec.CompareOption("SQLite", "A file, zero ops", listOf("Nothing to run", "Fast reads"), listOf("One writer"), true),
                ComponentSpec.CompareOption("Postgres", "A real server", listOf("Many writers"), listOf("Something to run", "Backups"), false),
            ),
            compare.options,
        )

        val quiz = only<ComponentSpec.Quiz>(Fixtures.load().getValue("quiz").mdx)
        assertEquals("Capitals", quiz.topic)
        assertEquals(
            listOf(
                ComponentSpec.Question("Capital of Peru?", listOf("Lima", "Quito", "Bogotá"), "Lima"),
                ComponentSpec.Question("Capital of Slovakia?", listOf("Košice", "Bratislava"), "Bratislava"),
            ),
            quiz.questions,
        )

        val replies = only<ComponentSpec.Replies>(Fixtures.load().getValue("replies").mdx)
        assertEquals(listOf("Compare with last year", "Where can I cut back?", "Show it by week"), replies.texts)
        assertTrue(replies.closed)

        val callouts = specs(Fixtures.load().getValue("callout").mdx).map { (it as ComponentSpec.Callout).type }
        assertEquals(listOf("warn", "success", "danger", null), callouts)
    }

    @Test
    fun partsWithoutContentFallBackToChildren() {
        val quiz = only<ComponentSpec.Children>("<Quiz topic=\"x\">\nJust text\n</Quiz>")
        assertEquals("Quiz", quiz.name)
        assertEquals(listOf(md("Just text")), quiz.children)
        assertEquals("Form", only<ComponentSpec.Children>("<Form prompt=\"p\">\nNo fields\n</Form>").name)
        assertEquals("Tabs", only<ComponentSpec.Children>("<Tabs>\nNo tabs\n</Tabs>").name)
        // A Reply or Field on its own draws nothing.
        assertEquals(listOf(md("Hi")), ReplyNodes.of("Hi\n\n<Reply>Lost</Reply>\n<Field name=\"f\" />"))
    }

    @Test
    fun streamingSpecsNotClosed() {
        val chart = only<ComponentSpec.Chart>(
            "Hi\n\n<Chart type=\"bar\" title=\"T\">\n```json\n[{\"m\":\"Jan\",\"v\":1},{\"m\":\"Feb\",\"v\":2},{\"m\":\"Mar\",\"v\"",
        )
        assertFalse(chart.closed)
        assertEquals(listOf("Jan", "Feb"), chart.data!!.labels)
        assertEquals(MdxChartKind.BAR, chart.kind)

        val early = only<ComponentSpec.Chart>("<Chart type=\"donut\">\n```json\n[{\"m\":")
        assertFalse(early.closed)
        assertNull(early.data)
        assertEquals(MdxChartKind.DONUT, early.kind)

        val table = only<ComponentSpec.DataTable>("<DataTable>\n```json\n[{\"a\":1},{\"a\":")
        assertFalse(table.closed)
        assertEquals(1, table.table!!.rows.size)
        assertFalse(only<ComponentSpec.Stats>("<Stats>\n```json\n[{\"label\":\"x\",\"value\":1},").closed)
        assertFalse(only<ComponentSpec.Compare>("<Compare>\n```json\n[{\"name\":\"a\"},").closed)
        assertFalse(only<ComponentSpec.Diagram>("<Diagram>\n```mermaid\nflowchart LR\n  A --> B").closed)

        val replies = only<ComponentSpec.Replies>("<Replies>\n<Reply>One</Reply>\n<Reply>Tw")
        assertFalse(replies.closed)
        assertEquals(listOf("One", "Tw"), replies.texts)

        // A tag still being written is not shown as text.
        assertEquals(listOf(md("Hi")), ReplyNodes.of("Hi\n\n<Callout ty"))
    }

    @Test
    fun mdReplyWithTagBecomesComponent() {
        val nodes = ReplyNodes.of("Intro\n\n<Callout type=\"warn\">\nCareful **now**.\n</Callout>\n\nAfter")
        assertEquals(
            listOf(
                md("Intro"),
                ReplyNode.Component(
                    ComponentSpec.Callout("warn", listOf(md("Careful **now**.")), listOf(1)),
                    MarkdownParser.parse("> **Warning:** Careful **now**."),
                ),
                md("After"),
            ),
            nodes,
        )
        // Lower-case tags are not components.
        assertEquals(listOf(md("<div>x</div>")), ReplyNodes.of("<div>x</div>"))
    }

    @Test
    fun factChangeStaysReadable() {
        val fact = only<ComponentSpec.FactChange>(Fixtures.load().getValue("form-choice").mdx)
        assertEquals(
            MarkdownParser.parse("- **Retired:** The user works as a cloud engineer for VPC. (From a course intro in your Documents folder.)"),
            fact.readable,
        )
        assertEquals(listOf(1), fact.path)
    }

    @Test
    fun copyBlocksOfOneComponent() {
        val c = MdxTreeParser.parse("<Callout type=\"warn\">\nHot\n</Callout>").blocks.single() as MdxComponent
        assertEquals(MarkdownParser.parse("> **Warning:** Hot"), MdxCopy.blocks(c))
    }

    @Test
    fun repliesCappedAtFour() {
        val text = "<Replies>\n" + listOf("A", "", "B", "**C**", "D", "E").joinToString("\n") { "<Reply>$it</Reply>" } + "\n</Replies>"
        assertEquals(listOf("A", "B", "C", "D"), only<ComponentSpec.Replies>(text).texts)
    }

    @Test
    fun formFieldKindsInferred() {
        val form = only<ComponentSpec.Form>(Fixtures.load().getValue("form").mdx)
        assertEquals("A few details first", form.prompt)
        assertEquals("Plan my trip", form.submitLabel)
        assertEquals("A few details first|dates,budget,notes", form.key)
        assertEquals(
            listOf(
                ComponentSpec.FormField("dates", "Travel dates", ComponentSpec.FieldKind.TEXT, emptyList(), placeholder = "e.g. 3–10 May"),
                ComponentSpec.FormField("budget", "Budget (€)", ComponentSpec.FieldKind.NUMBER, emptyList()),
                ComponentSpec.FormField("notes", "Anything else?", ComponentSpec.FieldKind.TEXTAREA, emptyList()),
            ),
            form.fields,
        )

        val choice = only<ComponentSpec.Form>(Fixtures.load().getValue("form-choice").mdx).fields
        assertEquals(ComponentSpec.FieldKind.CHOICE, choice[0].kind)
        assertEquals(listOf("Ivka's parents' flat", "I live there"), choice[0].options)
        assertEquals("From a chat you pasted.", choice[0].hint)
        assertTrue(choice[0].other)
        assertFalse(choice[0].multiple)
        assertTrue(choice[1].multiple)
        assertFalse(choice[1].other)

        val inferred = only<ComponentSpec.Form>(
            "<Form>\n" +
                "<Field label=\"Pick\">\n<Option>A</Option>\n<Option> </Option>\n</Field>\n" +
                "<Field type=\"choice\" name=\"bare\" />\n" +
                "<Field type=\"email\" />\n" +
                "<Field type=\"textarea\" label=\"Long\">\n<Option>X</Option>\n</Field>\n" +
                "</Form>",
        )
        assertNull(inferred.prompt)
        assertEquals("|Pick,bare,field-2,Long", inferred.key)
        assertEquals(
            listOf(
                ComponentSpec.FormField("Pick", "Pick", ComponentSpec.FieldKind.CHOICE, listOf("A")),
                ComponentSpec.FormField("bare", "bare", ComponentSpec.FieldKind.CHOICE, emptyList()),
                ComponentSpec.FormField("field-2", "field-2", ComponentSpec.FieldKind.TEXT, emptyList()),
                ComponentSpec.FormField("Long", "Long", ComponentSpec.FieldKind.TEXTAREA, listOf("X")),
            ),
            inferred.fields,
        )
    }

    @Test
    fun plainTextAsIos() {
        val quiz = only<ComponentSpec.Quiz>(
            "<Quiz>\n<Question prompt=\"P\" answer=\"a\">\n" +
                "<Choice>**Bold** and `code`</Choice>\n" +
                "<Choice>\n  First line\n<Kbd>K</Kbd>\n</Choice>\n" +
                "<Choice>[link](https://x.y) and <Kbd>Cmd</Kbd></Choice>\n" +
                "</Question>\n</Quiz>",
        )
        assertEquals(listOf("Bold and code", "First line\nK", "link and\nCmd"), quiz.questions.single().choices)
        assertNull(quiz.topic)

        val noAttrs = only<ComponentSpec.Quiz>("<Quiz>\n<Question>\n<Choice>x</Choice>\n</Question>\n</Quiz>")
        assertEquals(ComponentSpec.Question(null, listOf("x"), null), noAttrs.questions.single())
    }

    @Test
    fun componentsCarryTheirReadableText() {
        val nodes = ReplyNodes.of("<Unknown>\n<Collapsible title=\"More\">\nhidden\n</Collapsible>\n</Unknown>")
        val unknown = nodes.single() as ReplyNode.Component
        // A tag drawn as its content needs no text of its own.
        assertEquals(emptyList<MdBlock>(), unknown.readable)
        val inner = (unknown.spec as ComponentSpec.Children).children.single() as ReplyNode.Component
        assertEquals(MarkdownParser.parse("**More**\n\nhidden"), inner.readable)
    }

    @Test
    fun markdownRunsAreParsedOnce() {
        val nodes = ReplyNodes.of("# Title\n\n- a\n- b")
        assertEquals(listOf(md("# Title\n\n- a\n- b")), nodes)
        assertEquals(MdBlock.Heading(1, "Title"), (nodes.single() as ReplyNode.Markdown).blocks.first())
        assertEquals(emptyList<ReplyNode>(), ReplyNodes.of(""))
        assertEquals(emptyList<ReplyNode>(), ReplyNodes.of("   \n"))
    }

    @Test
    fun compareOptionsReadAsTheIphoneReadsThem() {
        val rows = (1..5).joinToString(",") { "{\"option\":\" Opt$it \",\"bestFor\":\"b$it\",\"pros\":\"one pro\",\"cons\":[\"\",\"c\",3]}" }
        val compare = only<ComponentSpec.Compare>("<Compare recommend=\" opt2 \">\n```json\n[$rows]\n```\n</Compare>")
        val options = compare.options!!
        // At most four; "option" and "bestFor" stand in for "name" and "summary".
        assertEquals(4, options.size)
        assertEquals(ComponentSpec.CompareOption(" Opt2 ", "b2", listOf("one pro"), listOf("c", "3"), true), options[1])
        assertEquals(listOf(false, true, false, false), options.map { it.recommended })

        val other = only<ComponentSpec.Compare>("<Compare>\n```json\n[{\"name\":\"a\",\"summary\":\"s\",\"best_for\":\"x\"}]\n```\n</Compare>")
        assertEquals(ComponentSpec.CompareOption("a", "s", emptyList(), emptyList(), false), other.options!!.single())
        // A blank recommendation picks nothing, even an option without a name.
        val blank = only<ComponentSpec.Compare>("<Compare recommend=\" \">\n```json\n[{\"summary\":\"s\"}]\n```\n</Compare>")
        assertEquals(false, blank.options!!.single().recommended)
        assertNull(only<ComponentSpec.Compare>("<Compare>\n```json\n[]\n```\n</Compare>").options)
    }
}
