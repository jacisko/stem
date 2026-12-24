package sk.awantech.stem.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import java.io.File
import java.lang.reflect.Modifier
import kotlin.math.floor
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Test

class PaletteParityTest {
    private val css = File(System.getProperty("stem.stylesCss")!!).readText()
    private val light = block(css, ":root {")
    private val dark = block(css, ":root[data-theme='dark'] {")

    @Test
    fun lightTokensMatchCss() = assertTokens(LightTokens, light)

    @Test
    fun darkTokensMatchCss() = assertTokens(DarkTokens, light + dark)

    @Test
    fun darkCodeInkFallsBackToRoot() = assertEquals(resolve("code-ink", light), DarkTokens.codeInk)

    @Test
    fun darkFieldEdgeUsesDarkTokens() =
        assertEquals(mix(DarkTokens.muted, DarkTokens.surface, 0.75f), DarkTokens.fieldEdge)

    // Both channels land on exactly 6.5, which Float arithmetic puts just below the half.
    @Test
    fun mixRoundsHalfUp() =
        assertEquals(Color(7, 7, 7), mix(Color(12, 12, 12), Color(2, 2, 2), 0.45f))

    @Test
    fun hairKeepsItsAlpha() = assertEquals(26, (LightTokens.hair.alpha * 255).roundToInt())

    @Test
    fun startupColoursMatchContent() {
        assertStartupColour("LightTokens", LightTokens, "values/colors.xml")
        assertStartupColour("DarkTokens", DarkTokens, "values-night/colors.xml")
    }

    private fun assertStartupColour(tokensName: String, t: Tokens, path: String) {
        val xml = xmlColour(path, "stem_content")
        assertEquals(
            "content: ${hex(t.content)} in $tokensName vs ${hex(xml)} stem_content in res/$path",
            t.content.toArgb(),
            xml.toArgb(),
        )
    }

    private fun assertTokens(t: Tokens, vars: Map<String, String>) {
        val tokens = listOf(
            "paper" to t.paper,
            "content" to t.content,
            "panel" to t.panel,
            "surface" to t.surface,
            "ink" to t.ink,
            "muted" to t.muted,
            "line" to t.line,
            "hair" to t.hair,
            "accent" to t.accent,
            "accent-ink" to t.accentInk,
            "inline-bg" to t.inlineBg,
            "warn" to t.warn,
            "warn-ink" to t.warnInk,
            "success" to t.success,
            "danger" to t.danger,
            "danger-ink" to t.dangerInk,
            "code-bg" to t.codeBg,
            "code-ink" to t.codeInk,
            "field-edge" to t.fieldEdge,
            "info" to t.info,
            "series-1" to t.series1,
            "series-2" to t.series2,
            "series-3" to t.series3,
            "series-4" to t.series4,
            "series-5" to t.series5,
            "series-6" to t.series6,
            "series-7" to t.series7,
            "series-8" to t.series8,
            "series-other" to t.seriesOther,
        )
        // The compiler adds static and synthetic fields; the others are the properties.
        val properties = Tokens::class.java.declaredFields.count { !it.isSynthetic && !Modifier.isStatic(it.modifiers) }
        assertEquals("a Tokens property is missing from this list", properties, tokens.size)
        for ((name, actual) in tokens) {
            val expected = resolve(name, vars)
            assertEquals(
                "$name: CSS ${hex(expected)} vs Kotlin ${hex(actual)} in ui/theme/Palette.kt",
                expected.toArgb(),
                actual.toArgb(),
            )
        }
    }

    private fun block(css: String, opener: String): Map<String, String> {
        val start = css.indexOf(opener)
        check(start >= 0) { "no \"$opener\" block in styles.css" }
        val from = start + opener.length
        return Regex("--([a-z0-9-]+):\\s*([^;]+);")
            .findAll(css.substring(from, css.indexOf("\n}", from)))
            .associate { it.groupValues[1] to it.groupValues[2].trim() }
    }

    // var() is looked up in the map passed in, so a derived token takes the dark values in dark.
    private fun resolve(name: String, vars: Map<String, String>): Color =
        colour(name, checkNotNull(vars[name]) { "--$name is not in styles.css" }, vars)

    private fun colour(name: String, value: String, vars: Map<String, String>): Color {
        Regex("#([0-9a-fA-F]{6})").matchEntire(value)?.let {
            return Color(0xFF000000 or it.groupValues[1].toLong(16))
        }
        Regex("var\\(--([a-z0-9-]+)\\)").matchEntire(value)?.let {
            return resolve(it.groupValues[1], vars)
        }
        Regex("rgba\\((\\d+),\\s*(\\d+),\\s*(\\d+),\\s*([\\d.]+)\\)").matchEntire(value)?.let {
            val (r, g, b, a) = it.destructured
            return Color(r.toInt(), g.toInt(), b.toInt(), floor(a.toDouble() * 255 + 0.5).toInt())
        }
        Regex("color-mix\\(in srgb,\\s*(\\S+)\\s+([\\d.]+)%,\\s*(\\S+)\\)").matchEntire(value)?.let {
            val (first, percent, second) = it.destructured
            val a = colour(name, first, vars).toArgb()
            val b = colour(name, second, vars).toArgb()
            val p = percent.toDouble()
            fun channel(shift: Int) =
                floor((((a shr shift) and 0xFF) * p + ((b shr shift) and 0xFF) * (100 - p)) / 100 + 0.5).toInt()
            return Color(channel(16), channel(8), channel(0))
        }
        error("$name: unsupported colour format: $value")
    }

    private fun xmlColour(path: String, name: String): Color {
        val xml = File(System.getProperty("stem.resDir")!!, path).readText()
        val match = checkNotNull(Regex("<color name=\"$name\">([^<]+)</color>").find(xml)) { "no $name in $path" }
        return colour(name, match.groupValues[1].trim(), emptyMap())
    }

    private fun hex(c: Color) = "#%08X".format(c.toArgb())
}
