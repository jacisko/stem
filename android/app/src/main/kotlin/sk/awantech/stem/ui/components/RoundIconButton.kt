package sk.awantech.stem.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

/**
 * A 40 dp circle with a 48 dp touch target; [filled] gives it a background, and then [tint] does not apply.
 * [onLongClick] adds a hold action, which [onLongClickLabel] names for accessibility services.
 */
@Composable
fun RoundIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Color? = null,
    tint: Color = LocalContentColor.current,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
) {
    // The minimum goes outside the size, or the fixed 40 dp would cap the layout space at 40 dp too.
    val sized = modifier.minimumInteractiveComponentSize().size(40.dp)
    val content: @Composable () -> Unit = {
        Icon(painterResource(icon), contentDescription, Modifier.size(20.dp))
    }
    val colors = if (filled == null) {
        IconButtonDefaults.iconButtonColors(contentColor = tint)
    } else {
        IconButtonDefaults.filledIconButtonColors(
            containerColor = filled,
            contentColor = MaterialTheme.colorScheme.contentColorFor(filled),
        )
    }
    when {
        // The Material buttons take no long click.
        onLongClick != null -> Surface(
            // The click sits on the same node as the caller's semantics, so both are read as one.
            modifier = sized.clip(CircleShape).combinedClickable(
                enabled = enabled,
                role = Role.Button,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
            ),
            shape = CircleShape,
            color = if (enabled) colors.containerColor else colors.disabledContainerColor,
            contentColor = if (enabled) colors.contentColor else colors.disabledContentColor,
        ) {
            Box(contentAlignment = Alignment.Center) { content() }
        }
        filled == null -> IconButton(onClick, sized, enabled, colors, content = content)
        else -> FilledIconButton(onClick, sized, enabled, colors = colors, content = content)
    }
}
