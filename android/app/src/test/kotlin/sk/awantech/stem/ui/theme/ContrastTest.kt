package sk.awantech.stem.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import org.junit.Assert.assertTrue
import org.junit.Test

/** WCAG contrast of the foreground and background pairs the app draws, in light and dark. */
class ContrastTest {
    private class Mode(val name: String, val t: Tokens, val s: ColorScheme) {
        val ink = "ink" to t.ink
        val muted = "muted" to t.muted
        val accent = "accent" to t.accent
        val danger = "danger" to t.danger
        val fieldEdge = "fieldEdge" to t.fieldEdge
        val content = "content" to t.content
        val surface = "surface" to t.surface
        val inlineBg = "inlineBg" to t.inlineBg
        val primaryContainer = "primaryContainer" to s.primaryContainer
        val tertiaryContainer = "tertiaryContainer" to s.tertiaryContainer
        val errorContainer = "errorContainer" to s.errorContainer

        fun check(fg: Pair<String, Color>, bg: Pair<String, Color>, minimum: Double) {
            val first = fg.second.compositeOver(bg.second).luminance()
            val second = bg.second.luminance()
            val ratio = (max(first, second) + 0.05) / (min(first, second) + 0.05)
            assertTrue(
                "${fg.first} on ${bg.first} ($name): ${"%.2f".format(Locale.ROOT, ratio)} < $minimum",
                ratio >= minimum,
            )
        }
    }

    private fun both(checks: Mode.() -> Unit) {
        Mode("light", LightTokens, stemColorScheme(LightTokens, DarkTokens)).checks()
        Mode("dark", DarkTokens, stemColorScheme(DarkTokens, LightTokens)).checks()
    }

    @Test
    fun inkOnBackgrounds() = both {
        listOf(content, surface, inlineBg, primaryContainer, tertiaryContainer, errorContainer)
            .forEach { check(ink, it, 4.5) }
    }

    @Test
    fun mutedOnBackgrounds() = both {
        val behindCards = if (name == "light") "paper" to t.paper else "panel" to t.panel
        listOf(content, surface, inlineBg, behindCards).forEach { check(muted, it, 4.5) }
    }

    @Test
    fun textOnFills() = both {
        check("accentInk" to t.accentInk, accent, 4.5)
        check("dangerInk" to t.dangerInk, danger, 4.5)
        check("codeInk" to t.codeInk, "codeBg" to t.codeBg, 4.5)
    }

    @Test
    fun links() = both {
        listOf(content, primaryContainer).forEach { check(accent, it, 4.5) }
    }

    @Test
    fun errorText() = both {
        listOf(content, surface).forEach { check(danger, it, 4.5) }
    }

    @Test
    fun accentsOnContainers() = both {
        // Text on errorContainer uses onErrorContainer, never danger: dark danger on it is about 4.2:1.
        listOf(accent, muted).forEach { check(it, errorContainer, 4.5) }
        listOf(danger, accent, muted).forEach { check(it, tertiaryContainer, 4.5) }
    }

    @Test
    fun fieldEdges() = both {
        listOf(content, surface, inlineBg).forEach { check(fieldEdge, it, 3.0) }
    }

    @Test
    fun floatingBarIcons() = both { check(ink, surface, 3.0) }

    @Test
    fun approvalIcon() = both { check("warn" to t.warn, tertiaryContainer, 3.0) }
}
