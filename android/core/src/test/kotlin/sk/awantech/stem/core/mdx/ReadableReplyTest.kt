package sk.awantech.stem.core.mdx

import org.junit.Assert.assertEquals
import org.junit.Test
import sk.awantech.stem.core.markdown.InlineText
import sk.awantech.stem.core.markdown.MarkdownParser
import sk.awantech.stem.core.markdown.MdBlock

class ReadableReplyTest {
    private val tag = Regex("</?[A-Z][A-Za-z]*")

    /** Everything a block list shows, code blocks and code spans left out. */
    private fun texts(blocks: List<MdBlock>): List<String> = blocks.flatMap { block ->
        when (block) {
            is MdBlock.Heading -> listOf(block.text)
            is MdBlock.Paragraph -> listOf(block.text)
            is MdBlock.Code -> emptyList()
            is MdBlock.Quote -> texts(block.blocks)
            is MdBlock.ListBlock -> block.items.flatMap(::texts)
            is MdBlock.Table -> block.header + block.rows.flatten()
            is MdBlock.Image -> listOf(block.alt)
            MdBlock.Rule -> emptyList()
        }
    }.map { text -> InlineText.parse(text).filterNot { it.code }.joinToString("") { it.text } }

    /** The blocks with their inline text as it is drawn, where a tag written mid-sentence is dropped. */
    private fun drawn(blocks: List<MdBlock>): List<Any> = blocks.map { block ->
        when (block) {
            is MdBlock.Heading -> block.level to InlineText.parse(block.text)
            is MdBlock.Paragraph -> InlineText.parse(block.text)
            is MdBlock.Quote -> drawn(block.blocks)
            is MdBlock.ListBlock -> Triple(block.ordered, block.start, block.items.map(::drawn))
            is MdBlock.Table -> (listOf(block.header) + block.rows).map { row -> row.map(InlineText::parse) }
            else -> block
        }
    }

    private fun assertNoTags(message: String, blocks: List<MdBlock>) =
        assertEquals(message, emptyList<String>(), texts(blocks).filter(tag::containsMatchIn))

    @Test
    fun everyFixtureReadsLikeItsCopy() {
        for ((name, fixture) in Fixtures.load()) {
            assertEquals(name, drawn(MarkdownParser.parse(fixture.copyMd)), drawn(readableBlocks(fixture.mdx)))
        }
    }

    @Test
    fun noComponentTagSurvives() {
        for ((name, fixture) in Fixtures.load()) assertNoTags(name, readableBlocks(fixture.mdx))
    }

    @Test
    fun cutAnywhereNeverThrowsOrShowsTags() {
        for ((name, fixture) in Fixtures.load()) {
            for (end in 0..fixture.mdx.length step 37) {
                assertNoTags("$name cut at $end", readableBlocks(fixture.mdx.substring(0, end)))
            }
        }
    }

    @Test
    fun halfWrittenTagIsHidden() {
        for (cut in listOf("<Cal", "</Callout", "<Chart title=\"a > b\" unit=\"")) {
            assertEquals(cut, listOf(MdBlock.Paragraph("Hi")), readableBlocks("Hi\n\n$cut"))
        }
        assertEquals(listOf(MdBlock.Paragraph("Press")), readableBlocks("Press <Kb"))
        assertEquals(listOf(MdBlock.Paragraph("a < b")), readableBlocks("a < b"))
        assertEquals(listOf(MdBlock.Paragraph("a List<String")), readableBlocks("a List<String"))
        assertEquals(listOf(MdBlock.Code("", "<Cal")), readableBlocks("```\n<Cal"))
    }

    @Test
    fun everyReplyUsesTree() {
        val text = "<Callout>\n\nhi\n\n</Callout>"
        assertEquals(MarkdownParser.parse("> **Note:** hi"), readableBlocks(text))
    }

    @Test
    fun previewIsOneLineOfPlainText() {
        assertEquals("Completed on your Mac. Both ran fine.", ReadableReply.preview("**Completed on your Mac.\nBoth ran** fine."))
        assertEquals("Summary one x two quoted here", ReadableReply.preview("## Summary\n\n- one `x`\n- two\n\n> quoted _here_"))
        assertEquals("a b 1 2", ReadableReply.preview("| a | b |\n|---|---|\n| 1 | 2 |"))
        assertEquals("let x after", ReadableReply.preview("```js\nlet x\n```\nafter"))
    }

    @Test
    fun previewDropsComponentTags() {
        val body = "I read all 672 facts.\n\n### Fixed\n<FactChange check=\"k\" change=\"c1\" fact=\"2833\" " +
            "text=\"The user is a cloud engineer.\" />\n<Option>Raycast</Option>"
        assertEquals("I read all 672 facts. Fixed Raycast", ReadableReply.preview(body))
    }
}
