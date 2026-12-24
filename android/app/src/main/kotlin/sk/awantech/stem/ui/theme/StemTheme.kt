package sk.awantech.stem.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * The Material roles filled from [tokens]; [other] is the opposite mode's set. Every role is passed, so
 * none keeps the light baseline that the builder would otherwise supply.
 */
fun stemColorScheme(tokens: Tokens, other: Tokens): ColorScheme {
    val primaryContainer = mix(tokens.accent, tokens.surface, 0.13f)
    val tertiaryContainer = mix(tokens.warn, tokens.surface, 0.06f)
    val errorContainer = mix(tokens.danger, tokens.surface, 0.12f)
    return lightColorScheme(
        primary = tokens.accent,
        onPrimary = tokens.accentInk,
        primaryContainer = primaryContainer,
        onPrimaryContainer = tokens.ink,
        inversePrimary = other.accent,
        secondary = tokens.muted,
        onSecondary = tokens.content,
        secondaryContainer = tokens.inlineBg,
        onSecondaryContainer = tokens.ink,
        tertiary = tokens.warn,
        onTertiary = tokens.warnInk,
        tertiaryContainer = tertiaryContainer,
        onTertiaryContainer = tokens.ink,
        background = tokens.content,
        onBackground = tokens.ink,
        surface = tokens.content,
        onSurface = tokens.ink,
        surfaceVariant = tokens.inlineBg,
        onSurfaceVariant = tokens.muted,
        surfaceTint = tokens.content,
        inverseSurface = tokens.ink,
        inverseOnSurface = tokens.content,
        error = tokens.danger,
        onError = tokens.dangerInk,
        errorContainer = errorContainer,
        onErrorContainer = tokens.ink,
        outline = tokens.fieldEdge,
        outlineVariant = tokens.line,
        scrim = Color.Black.copy(alpha = 0.32f),
        surfaceBright = tokens.surface,
        surfaceDim = if (tokens == DarkTokens) tokens.panel else tokens.paper,
        surfaceContainer = tokens.surface,
        surfaceContainerHigh = tokens.surface,
        surfaceContainerHighest = tokens.surface,
        surfaceContainerLow = tokens.surface,
        surfaceContainerLowest = tokens.surface,
        primaryFixed = tokens.accent,
        primaryFixedDim = tokens.accent,
        onPrimaryFixed = tokens.accentInk,
        onPrimaryFixedVariant = tokens.accentInk,
        secondaryFixed = tokens.muted,
        secondaryFixedDim = tokens.muted,
        onSecondaryFixed = tokens.content,
        onSecondaryFixedVariant = tokens.content,
        tertiaryFixed = tokens.warn,
        tertiaryFixedDim = tokens.warn,
        onTertiaryFixed = tokens.warnInk,
        onTertiaryFixedVariant = tokens.warnInk,
    )
}

val StemShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** A chart's bar corners. */
val ChartBarShape = RoundedCornerShape(3.dp)

/** The colour square beside a series or slice name. */
val SwatchShape = RoundedCornerShape(2.dp)

val StemTypography = Typography()

@Composable
fun StemTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val tokens = if (dark) DarkTokens else LightTokens
    CompositionLocalProvider(LocalStemColors provides stemColors(tokens)) {
        MaterialTheme(
            colorScheme = stemColorScheme(tokens, if (dark) LightTokens else DarkTokens),
            shapes = StemShapes,
            typography = StemTypography,
            content = content,
        )
    }
}
