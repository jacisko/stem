package sk.awantech.stem.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** The colours Material's scheme has no role for. */
data class StemColors(
    val success: Color,
    val warnEdge: Color,
    val codeBg: Color,
    val codeInk: Color,
    val hair: Color,
)

fun stemColors(tokens: Tokens) = StemColors(
    success = tokens.success,
    warnEdge = mix(tokens.warn, tokens.line, 0.45f),
    codeBg = tokens.codeBg,
    codeInk = tokens.codeInk,
    hair = tokens.hair,
)

internal val DefaultStemColors: StemColors = stemColors(LightTokens)

/** The default lets a composable drawn without [StemTheme] still find its colours. */
val LocalStemColors = staticCompositionLocalOf { DefaultStemColors }
