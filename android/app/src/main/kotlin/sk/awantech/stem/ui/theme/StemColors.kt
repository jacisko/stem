package sk.awantech.stem.ui.theme

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** A callout's edge and the fill behind its text. */
data class CalloutTint(val edge: Color, val fill: Color)

/** The colours Material's scheme has no role for. */
data class StemColors(
    val success: Color,
    val warnEdge: Color,
    val codeBg: Color,
    val codeInk: Color,
    val hair: Color,
    /** Chart series in their fixed order; a chart with more series repeats them. */
    val series: List<Color>,
    /** A donut's folded "Other" slice. */
    val seriesOther: Color,
    val calloutInfo: CalloutTint,
    val calloutWarn: CalloutTint,
    val calloutSuccess: CalloutTint,
    val calloutDanger: CalloutTint,
) {
    /** The colour of chart slot [slot]; a negative slot is "Other". */
    fun series(slot: Int): Color = if (slot < 0) seriesOther else series[slot % series.size]

    /** The tint of a callout's `type`; an unknown or missing type is info. */
    fun callout(type: String?): CalloutTint = when (type) {
        "warn" -> calloutWarn
        "success" -> calloutSuccess
        "danger" -> calloutDanger
        else -> calloutInfo
    }
}

// The fills are the desktop's `.callout-*` backgrounds.
fun stemColors(tokens: Tokens) = StemColors(
    success = tokens.success,
    warnEdge = mix(tokens.warn, tokens.line, 0.45f),
    codeBg = tokens.codeBg,
    codeInk = tokens.codeInk,
    hair = tokens.hair,
    series = tokens.series,
    seriesOther = tokens.seriesOther,
    calloutInfo = CalloutTint(tokens.info, mix(tokens.info, tokens.surface, 0.09f)),
    calloutWarn = CalloutTint(tokens.warn, mix(tokens.warn, tokens.surface, 0.12f)),
    calloutSuccess = CalloutTint(tokens.success, mix(tokens.success, tokens.surface, 0.12f)),
    calloutDanger = CalloutTint(tokens.danger, mix(tokens.danger, tokens.surface, 0.10f)),
)

internal val DefaultStemColors: StemColors = stemColors(LightTokens)

/** The default lets a composable drawn without [StemTheme] still find its colours. */
val LocalStemColors = staticCompositionLocalOf { DefaultStemColors }
