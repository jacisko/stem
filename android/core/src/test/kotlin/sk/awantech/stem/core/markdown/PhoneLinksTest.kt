package sk.awantech.stem.core.markdown

import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneLinksTest {
    private fun urls(text: String) = PhoneLinks.find(text).map { it.second }

    @Test
    fun testFindsNumbers() {
        assertEquals(listOf("tel:+421905123456"), urls("Call +421 905 123 456 today"))
        assertEquals(listOf("tel:0905123456"), urls("Mobil: 0905 123 456."))
        assertEquals(listOf("tel:0212345678"), urls("Office (02) 1234 5678"))
        assertEquals(
            listOf("tel:+14155552671", "tel:4155552671", "tel:4155552671"),
            urls("+1 (415) 555-2671 or 415-555-2671 or (415) 555-2671"),
        )
    }

    @Test
    fun testLeavesOtherDigitsAlone() {
        val texts = listOf(
            "2026-10-09", "version 0.6.0 and 1.2.3.4", "order 1234567890", "192.168.1.10",
            "costs 1 250 000 €", "10:30-11:45", "ISBN 978-3-16-148410-0",
            "https://example.com/+421905123456", "commit 0a48815 and 0905", "id=+421905123456", "+12 3",
        )
        for (text in texts) assertEquals(text, emptyList<String>(), urls(text))
    }

    @Test
    fun rangeCoversTheNumber() {
        val text = "☎️ 0905 123 456!"
        assertEquals("0905 123 456", text.substring(PhoneLinks.find(text).single().first))
    }

    @Test
    fun testLinksOnlyPlainRuns() {
        val links = InlineText.parse("Call **+421 905 123 456** or `0905 123 456` or [0905 123 456](https://x.sk)")
            .filter { it.link != null }
        assertEquals(
            listOf(
                InlineRun("+421 905 123 456", bold = true, link = "tel:+421905123456"),
                InlineRun("0905 123 456", link = "https://x.sk"),
            ),
            links,
        )
    }
}
