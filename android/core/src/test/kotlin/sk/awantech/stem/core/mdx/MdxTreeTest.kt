package sk.awantech.stem.core.mdx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.wire.StemJson

class MdxTreeTest {
    @Test
    fun fixtureSetIsExact() {
        assertEquals(
            listOf(
                "callout", "chart-line", "code-and-unknown", "collapsible", "compare", "datatable-diagram",
                "form-choice", "form", "nested", "quiz", "replies", "stats", "steps-block", "steps", "tabs",
            ).sorted(),
            Fixtures.load().keys.toList(),
        )
    }

    @Test
    fun everyFixtureMatchesTheDesktopTree() {
        for ((name, fixture) in Fixtures.load()) {
            val tree = MdxTreeParser.parse(fixture.mdx)
            assertEquals(name, StemJson.json.parseToJsonElement(fixture.treeJson), StemJson.json.encodeToJsonElement(MdxTree.serializer(), tree))
            // The JSON leaves `closed` out; every sample is a finished reply.
            assertTrue(name, allClosed(tree.blocks))
            assertEquals(name, tree, StemJson.json.decodeFromString(MdxTree.serializer(), fixture.treeJson))
        }
    }

    @Test
    fun testUnclosedComponentIsMarkedOpen() {
        val tree = MdxTreeParser.parse("Hi\n\n<Chart type=\"bar\">\n```json\n[{\"a\":")
        val c = tree.blocks.last() as MdxComponent
        assertEquals("Chart", c.name)
        assertFalse(c.closed)
        assertEquals("[{\"a\":", c.data?.value)
    }

    @Test
    fun testDataComponentLeftOpenClosesAfterItsFence() {
        val src = "<DataTable caption=\"U\">\n```json\n[{\"a\":\"1\"}]\n```\nProse after.\n\n<Callout type=\"warn\">\nCareful.\n</Callout>\n\n</DataTable>"
        val tree = MdxTreeParser.parse(src)
        assertEquals(3, tree.blocks.size)
        val table = tree.blocks[0] as MdxComponent
        assertEquals("DataTable", table.name)
        assertTrue(table.closed)
        assertEquals("[{\"a\":\"1\"}]", table.data?.value)
        assertEquals(MdxBlock.Md("Prose after."), tree.blocks[1])
        assertEquals("Callout", (tree.blocks[2] as MdxComponent).name)
    }

    @Test
    fun testDataComponentWaitsForAClosingTagStillStreaming() {
        val c = MdxTreeParser.parse("<DataTable>\n```json\n[]\n```\n</Data").blocks.first() as MdxComponent
        assertFalse(c.closed)
    }

    @Test
    fun testCodeInsideProseComponentStaysContent() {
        val c = MdxTreeParser.parse("<Callout>\n```bash\nls\n```\n</Callout>").blocks.first() as MdxComponent
        assertNull(c.data)
        assertEquals(listOf<MdxBlock>(MdxBlock.Md("```bash\nls\n```")), c.children)
    }

    @Test
    fun testCompleteRowsClosesAfterLastCompleteRow() {
        assertEquals("""[{"a":1},{"a":2}]""", MdxDataParse.completeRows("""[{"a":1},{"a":2},{"a""""))
        assertEquals(
            """[{"s":"}]\"{"},{"t":[1,{"u":2}]}]""",
            MdxDataParse.completeRows("""[{"s":"}]\"{"},{"t":[1,{"u":2}]},{"v":"x"""),
        )
        assertEquals("""[{"a":1}]""", MdxDataParse.completeRows("""[{"a":1}]"""))
        assertNull(MdxDataParse.completeRows("""[{"a":"""))
        assertNull(MdxDataParse.completeRows("""{"columns":["a"],"rows":[[1]"""))
    }

    @Test
    fun testDeepComponentNestingIsCapped() {
        val deep = "<Callout>\n".repeat(5_000) + "bottom" + "\n</Callout>".repeat(5_000)
        var blocks = MdxTreeParser.parse(deep).blocks
        var depth = 0
        while (true) {
            blocks = blocks.filterIsInstance<MdxComponent>().firstOrNull()?.children ?: break
            depth += 1
        }
        assertTrue(depth <= 17)
    }

    // The tag patterns must not recurse once per character of a long line.
    @Test
    fun longTagLinesParse() {
        val words = "a ".repeat(50_000)
        val c = MdxTreeParser.parse("<Callout $words type=\"warn\"/>").blocks.single() as MdxComponent
        assertEquals("warn", c.attrs["type"])
        assertEquals("x  y", MdxCopy.markdown("x <Kbd $words> y"))
    }

    private fun allClosed(blocks: List<MdxBlock>): Boolean =
        blocks.all { it !is MdxComponent || (it.closed && allClosed(it.children)) }
}
