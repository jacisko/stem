package sk.awantech.stem.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InlineTextTest {
    @Test
    fun boldItalicCodeStrike() {
        assertEquals(
            listOf(
                InlineRun("b", bold = true),
                InlineRun(" "),
                InlineRun("i", italic = true),
                InlineRun(" "),
                InlineRun("c", code = true),
                InlineRun(" "),
                InlineRun("s", strike = true),
            ),
            InlineText.parse("**b** _i_ `c` ~~s~~"),
        )
    }

    @Test
    fun linkKeepsUrl() {
        assertEquals(
            listOf(InlineRun("see "), InlineRun("here", link = "https://a.sk/x?y=1&z=2")),
            InlineText.parse("see [here](https://a.sk/x?y=1&z=2)"),
        )
    }

    @Test
    fun refusedLinkIsPlainText() {
        assertEquals(listOf(InlineRun("a go b")), InlineText.parse("a [go](javascript:x) b"))
        assertEquals(listOf(InlineRun("file:///x")), InlineText.parse("<file:///x>"))
    }

    @Test
    fun unclosedBoldWhileStreamingIsPlain() {
        assertEquals(listOf(InlineRun("**half")), InlineText.parse("**half"))
    }

    @Test
    fun blockSyntaxStaysAsWritten() {
        for (text in listOf("# not a heading", "- not a list", "> not a quote", "1. not a list")) {
            assertEquals(text, listOf(InlineRun(text)), InlineText.parse(text))
        }
        assertEquals(listOf(InlineRun("a\nb")), InlineText.parse("a\nb"))
        assertEquals(emptyList<InlineRun>(), InlineText.parse(""))
    }

    @Test
    fun aLineShapedLikeALinkDefinitionIsNotSwallowed() {
        assertEquals("[1]: https://a.sk", InlineText.parse("[1]: https://a.sk").joinToString("") { it.text })
    }

    @Test
    fun componentTagsGoOutsideCodeSpans() {
        assertEquals(
            listOf(InlineRun("Press Cmd or "), InlineRun("<Kbd>", code = true)),
            InlineText.parse("Press <Kbd>Cmd</Kbd> or `<Kbd>`"),
        )
    }

    @Test
    fun otherHtmlIsShownAsText() {
        assertEquals(listOf(InlineRun("a<br>b")), InlineText.parse("a<br>b"))
    }

    @Test
    fun linkSchemesIgnoreCaseAndKeepTheWrittenUrl() {
        for (url in listOf("HTTPS://x", "Http://x", "Mailto:a@b", "TEL:1", "Stem://chat/abcd")) {
            assertEquals(url, listOf(InlineRun("go", link = url)), InlineText.parse("[go]($url)"))
        }
        assertEquals(listOf(InlineRun("go")), InlineText.parse("[go](JavaScript:alert(1))"))
    }

    @Test
    fun linkAllowedRules() {
        for (url in listOf("https://a", "http://a", "mailto:a@b.sk", "tel:1", "stem://chat/abcd")) {
            assertTrue(url, linkAllowed(url))
        }
        for (url in listOf("javascript:x", "file:///x", "stem://pair?url=x", "intent://x", "/relative", "")) {
            assertFalse(url, linkAllowed(url))
        }
    }
}
