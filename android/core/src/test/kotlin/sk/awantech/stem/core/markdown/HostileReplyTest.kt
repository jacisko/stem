package sk.awantech.stem.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.mdx.MdxDataParse
import sk.awantech.stem.core.mdx.OJSON
import sk.awantech.stem.core.mdx.ReadableReply

/** Reply text is untrusted: no shape of it may overflow the stack or keep a parser busy. */
class HostileReplyTest {
    private fun words(blocks: List<MdBlock>): String = blocks.toString()

    private fun <T> quickly(what: String, work: () -> T): T {
        val start = System.nanoTime()
        val result = work()
        val ms = (System.nanoTime() - start) / 1_000_000
        assertTrue("$what took $ms ms", ms < 2_000)
        return result
    }

    @Test fun deeplyNestedQuotesKeepTheirText() {
        for (format in listOf("md", "mdx")) {
            val blocks = ReadableReply.blocks(">".repeat(5_000) + " deepest", format)
            assertTrue("deepest" in words(blocks))
        }
    }

    @Test fun deeplyNestedListsKeepTheirText() {
        assertTrue("deepest" in words(ReadableReply.blocks("- ".repeat(5_000) + "deepest", "md")))
    }

    @Test fun deeplyNestedComponentsKeepTheirText() {
        val text = "<Callout>\n".repeat(2_000) + "deepest\n" + "</Callout>\n".repeat(2_000)
        assertTrue("deepest" in words(ReadableReply.blocks(text, "mdx")))
    }

    @Test fun deeplyNestedEmphasisKeepsItsText() {
        for ((open, close) in listOf("*" to "*", "*a **a " to " a** a*", "~~a *a " to " a* a~~")) {
            val runs = InlineText.parse(open.repeat(20_000) + "deepest" + close.repeat(20_000))
            assertTrue(runs.any { "deepest" in it.text })
        }
    }

    @Test fun aLongRunOfAttributeCharactersIsQuick() {
        val text = "<Callout " + "a".repeat(40_000) + ">\nbody\n</Callout>"
        val blocks = quickly("attributes") { ReadableReply.blocks(text, "mdx") }
        assertTrue("body" in words(blocks))
    }

    @Test fun manyTagsThatNeverCloseAreQuick() {
        val open = "<Kbd ".repeat(20_000)
        quickly("tag line") { ReadableReply.blocks(open, "mdx") }
        quickly("tags in prose") { ReadableReply.blocks("see $open", "mdx") }
        quickly("tags before a backtick") { ReadableReply.blocks("see $open`", "mdx") }
        quickly("inline") { InlineText.parse("see $open") }
        quickly("preview") { ReadableReply.preview("see $open") }
    }

    @Test fun aLongDigitStringThatIsNoNumberIsQuick() {
        val cell = OJSON.Str("1".repeat(40_000) + "x")
        assertEquals(null, quickly("number") { MdxDataParse.number(cell) })
    }
}
