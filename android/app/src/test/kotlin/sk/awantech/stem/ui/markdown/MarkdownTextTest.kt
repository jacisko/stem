package sk.awantech.stem.ui.markdown

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Test
import sk.awantech.stem.ui.Route

class MarkdownTextTest {
    @Test fun linksOpenOnlyWhenAllowed() {
        assertEquals(LinkTarget.External, linkTarget("https://example.com"))
        assertEquals(LinkTarget.External, linkTarget("tel:+421900000000"))
        assertEquals(LinkTarget.InApp(Route.Chat("abcd-1234")), linkTarget("stem://chat/abcd-1234"))
        assertEquals(LinkTarget.Refused, linkTarget("stem://chat/x"))
        assertEquals(LinkTarget.Refused, linkTarget("stem://pair?code=1"))
        assertEquals(LinkTarget.Refused, linkTarget("intent://evil"))
        assertEquals(LinkTarget.Refused, linkTarget("file:///etc/passwd"))
    }

    @Test fun inlineMarkdownCarriesItsLinksAndStyles() {
        val text = annotate("**bold** [site](https://example.com) [bad](file:///x) `code`", linkColour = Color.Red)
        assertEquals("bold site bad code", text.text)
        val links = text.getLinkAnnotations(0, text.length).map { (it.item as LinkAnnotation.Url).url }
        assertEquals(listOf("https://example.com"), links)
        assertEquals(2, text.spanStyles.size)
    }

    @Test fun annotateUsesPassedLinkColour() {
        val text = annotate("[site](https://example.com)", linkColour = Color.Red)
        val link = text.getLinkAnnotations(0, text.length).single().item as LinkAnnotation.Url
        assertEquals(Color.Red, link.styles?.style?.color)
    }
}
