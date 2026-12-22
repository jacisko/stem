package sk.awantech.stem.ui.theme

import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

/** The desktop's colour tokens; each property is the CSS variable of the same name in kebab case. */
data class Tokens(
    val paper: Color,
    val content: Color,
    val panel: Color,
    val surface: Color,
    val ink: Color,
    val muted: Color,
    val line: Color,
    val hair: Color,
    val accent: Color,
    val accentInk: Color,
    val inlineBg: Color,
    val warn: Color,
    val warnInk: Color,
    val success: Color,
    val danger: Color,
    val dangerInk: Color,
    val codeBg: Color,
    val codeInk: Color,
    val fieldEdge: Color,
)

val LightTokens = Tokens(
    paper = Color(0xFFF6F4EF),
    content = Color(0xFFFAF8F3),
    panel = Color(0xFFEFECE5),
    surface = Color(0xFFFFFDF9),
    ink = Color(0xFF23211D),
    muted = Color(0xFF575148),
    line = Color(0xFFE0DCCF),
    hair = Color(0x1A23211D),
    accent = Color(0xFF8D5828),
    accentInk = Color(0xFFFFFFFF),
    inlineBg = Color(0xFFEFEAE0),
    warn = Color(0xFF8A570B),
    warnInk = Color(0xFFFFFFFF),
    success = Color(0xFF2E6A41),
    danger = Color(0xFFB42A2A),
    dangerInk = Color(0xFFFFFFFF),
    codeBg = Color(0xFF2B2723),
    codeInk = Color(0xFFF4EFE7),
    fieldEdge = Color(0xFF817C74),
)

val DarkTokens = Tokens(
    paper = Color(0xFF1C1A17),
    content = Color(0xFF242119),
    panel = Color(0xFF161411),
    surface = Color(0xFF2E2A23),
    ink = Color(0xFFF0ECE4),
    muted = Color(0xFFB4ADA2),
    line = Color(0xFF3D382F),
    hair = Color(0x29F0ECE4),
    accent = Color(0xFFD09C62),
    accentInk = Color(0xFF22150A),
    inlineBg = Color(0xFF2F2B25),
    warn = Color(0xFFD9A04A),
    warnInk = Color(0xFF241605),
    success = Color(0xFF5FAE74),
    danger = Color(0xFFEF7470),
    dangerInk = Color(0xFF2A0E0D),
    codeBg = Color(0xFF161310),
    codeInk = Color(0xFFF4EFE7),
    fieldEdge = Color(0xFF938C82),
)

/**
 * CSS `color-mix(in srgb, a fraction, b)` for opaque colours, with `fraction` taken to 0.1 %. Compose's
 * `lerp` mixes in Oklab and gives a different colour. The sum is done in integers so that exact halves
 * round up, which Float arithmetic misses for fractions such as 0.45.
 */
fun mix(a: Color, b: Color, fraction: Float): Color {
    val weight = (fraction * 1000).roundToInt()
    fun channel(x: Float, y: Float) =
        ((x * 255).roundToInt() * weight + (y * 255).roundToInt() * (1000 - weight) + 500) / 1000
    return Color(channel(a.red, b.red), channel(a.green, b.green), channel(a.blue, b.blue))
}
