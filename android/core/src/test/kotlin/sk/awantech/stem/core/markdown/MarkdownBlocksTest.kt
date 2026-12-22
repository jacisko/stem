package sk.awantech.stem.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownBlocksTest {
    @Test
    fun testBlocks() {
        val source = """
            # Title

            Some **bold** text.

            - one
            - two
              - nested

            ```swift
            let x = 1
            ```

            | a | b |
            |---|---|
            | 1 | 2 |

            <Chart title="Sales" data={[1,2]} />
        """.trimIndent()
        val blocks = MarkdownParser.parse(source)
        assertEquals(MdBlock.Heading(1, "Title"), blocks.first())
        assertTrue(MdBlock.Code("swift", "let x = 1") in blocks)
        assertTrue(MdBlock.Table(listOf("a", "b"), listOf(listOf("1", "2"))) in blocks)
        // Components are read by the MDX parser; to this one a tag is ordinary text.
        assertEquals(MdBlock.Paragraph("""<Chart title="Sales" data={[1,2]} />"""), blocks.last())
        val list = blocks.filterIsInstance<MdBlock.ListBlock>().single()
        assertEquals(false, list.ordered)
        assertEquals(2, list.items.size)
        assertTrue(list.items[1].any { it is MdBlock.ListBlock })
    }

    @Test
    fun testImageOnlyLinesBecomeImageBlocks() {
        val blocks = MarkdownParser.parse(
            "Here:\n\n![Deck-Man](https://is1-ssl.mzstatic.com/a.jpg)\n\n![a](https://x.com/1.png) ![b](https://x.com/2.png \"t\")",
        )
        assertEquals(
            listOf(
                MdBlock.Paragraph("Here:"),
                MdBlock.Image("Deck-Man", "https://is1-ssl.mzstatic.com/a.jpg"),
                MdBlock.Image("a", "https://x.com/1.png"),
                MdBlock.Image("b", "https://x.com/2.png"),
            ),
            blocks,
        )
    }

    @Test
    fun testImageInsideTextStaysInline() {
        assertEquals(
            listOf(MdBlock.Paragraph("see ![a](https://x.com/1.png) here")),
            MarkdownParser.parse("see ![a](https://x.com/1.png) here"),
        )
        assertNull(MarkdownParser.imageLine("![a](https://x.com/1.png) and text"))
    }

    @Test
    fun quoteRuleOrderedListAndLongFence() {
        assertEquals(
            listOf(
                MdBlock.Quote(listOf(MdBlock.Paragraph("a\nb"))),
                MdBlock.Rule,
                MdBlock.ListBlock(true, 3, listOf(listOf(MdBlock.Paragraph("c")), listOf(MdBlock.Paragraph("d")))),
                MdBlock.Code("mdx", "```\nx\n```"),
            ),
            MarkdownParser.parse("> a\r\n> b\r\n\r\n* * *\n3. c\n\n4. d\n\n````mdx\n```\nx\n```\n````"),
        )
    }
}
