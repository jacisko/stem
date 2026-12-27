package sk.awantech.stem.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StemThemeTest {
    @Test
    fun everyLightRoleIsAPaletteColour() =
        assertAllRolesAllowed(stemColorScheme(LightTokens, DarkTokens), allowed(LightTokens, DarkTokens))

    @Test
    fun everyDarkRoleIsAPaletteColour() =
        assertAllRolesAllowed(stemColorScheme(DarkTokens, LightTokens), allowed(DarkTokens, LightTokens))

    @Test
    fun bubbleIsAccentOverSurface() = assertEquals(
        mix(LightTokens.accent, LightTokens.surface, 0.13f),
        stemColorScheme(LightTokens, DarkTokens).primaryContainer,
    )

    @Test
    fun defaultStemColorsAreLight() = assertEquals(stemColors(LightTokens), DefaultStemColors)

    private fun allowed(t: Tokens, other: Tokens) = setOf(
        t.paper, t.content, t.panel, t.surface, t.ink, t.muted, t.line, t.hair, t.accent, t.accentInk,
        t.inlineBg, t.warn, t.warnInk, t.success, t.danger, t.dangerInk, t.codeBg, t.codeInk, t.fieldEdge,
        mix(t.accent, t.surface, 0.13f),
        mix(t.warn, t.surface, 0.06f),
        mix(t.danger, t.surface, 0.12f),
        Color.Black.copy(alpha = 0.32f),
        other.accent,
    )

    // The role getters return Color, a value class, so their JVM names carry a "-hash" suffix.
    private fun assertAllRolesAllowed(scheme: ColorScheme, allowed: Set<Color>) {
        val getters = ColorScheme::class.java.methods.filter {
            it.parameterCount == 0 && it.returnType == Long::class.javaPrimitiveType && it.name.startsWith("get")
        }
        assertTrue("found only ${getters.size} colour roles", getters.size >= 45)
        for (getter in getters) {
            val role = getter.name.removePrefix("get").substringBefore('-').replaceFirstChar { it.lowercase() }
            val value = Color((getter.invoke(scheme) as Long).toULong())
            assertTrue("$role = #${"%08X".format(value.toArgb())} is not a palette colour", value in allowed)
        }
    }
}
