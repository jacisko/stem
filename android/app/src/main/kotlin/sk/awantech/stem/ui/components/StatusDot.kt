package sk.awantech.stem.ui.components

import androidx.annotation.StringRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.ui.theme.LocalStemColors

enum class DotState { None, Running, Unread, Live, Connecting, Offline, Unpaired }

fun dotState(running: Boolean, unread: Boolean): DotState = when {
    running -> DotState.Running
    unread -> DotState.Unread
    else -> DotState.None
}

fun connectionDot(status: ConnectionStatus): DotState = when (status) {
    ConnectionStatus.Live -> DotState.Live
    ConnectionStatus.Connecting -> DotState.Connecting
    ConnectionStatus.Offline -> DotState.Offline
    ConnectionStatus.Unauthorized -> DotState.Unpaired
}

@StringRes
fun dotDescription(state: DotState): Int? = when (state) {
    DotState.None -> null
    DotState.Running -> R.string.state_running
    DotState.Unread -> R.string.state_unread
    DotState.Live -> R.string.status_connected
    DotState.Connecting -> R.string.status_connecting
    DotState.Offline -> R.string.status_offline
    DotState.Unpaired -> R.string.status_unpaired
}

/**
 * An 8 dp slot, left empty for [DotState.None] so rows stay aligned. The running
 * ring draws outside the slot. Pass [decorative] when the status word is beside
 * the dot, so TalkBack does not say it twice.
 */
@Composable
fun StatusDot(state: DotState, modifier: Modifier = Modifier, decorative: Boolean = false) {
    val color = when (state) {
        DotState.None -> Color.Transparent
        DotState.Running, DotState.Live -> LocalStemColors.current.success
        DotState.Unread -> MaterialTheme.colorScheme.primary
        DotState.Connecting -> MaterialTheme.colorScheme.tertiary
        DotState.Offline -> MaterialTheme.colorScheme.onSurfaceVariant
        DotState.Unpaired -> MaterialTheme.colorScheme.error
    }
    val description = dotDescription(state)?.takeUnless { decorative }?.let { stringResource(it) }
    val ringAlpha = if (state == DotState.Running) ringAlpha() else null
    Box(
        modifier
            .size(8.dp)
            .then(if (description != null) Modifier.semantics { stateDescription = description } else Modifier)
            .drawBehind {
                if (state == DotState.None) return@drawBehind
                drawCircle(color)
                if (ringAlpha != null) {
                    val stroke = 1.5.dp.toPx()
                    drawCircle(
                        color,
                        radius = (14.dp.toPx() - stroke) / 2,
                        alpha = ringAlpha.value,
                        style = Stroke(stroke),
                    )
                }
            },
    )
}

/** Returned as state so that the pulse only redraws the dot, without recomposing it. */
@Composable
private fun ringAlpha(): State<Float> {
    if (!animationsEnabled()) return remember { mutableFloatStateOf(0.6f) }
    return rememberInfiniteTransition(label = "running").animateFloat(
        initialValue = 0.3f,
        targetValue = 0.8f,
        animationSpec = infiniteRepeatable(tween(800), RepeatMode.Reverse),
        label = "ring",
    )
}
