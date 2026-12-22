package sk.awantech.stem.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

/** A 40 dp circle with a 48 dp touch target; [filled] gives it a background, and then [tint] does not apply. */
@Composable
fun RoundIconButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    filled: Color? = null,
    tint: Color = LocalContentColor.current,
    enabled: Boolean = true,
) {
    // The minimum goes outside the size, or the fixed 40 dp would cap the layout space at 40 dp too.
    val sized = modifier.minimumInteractiveComponentSize().size(40.dp)
    val content: @Composable () -> Unit = {
        Icon(painterResource(icon), contentDescription, Modifier.size(20.dp))
    }
    if (filled == null) {
        IconButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            colors = IconButtonDefaults.iconButtonColors(contentColor = tint),
            content = content,
        )
    } else {
        FilledIconButton(
            onClick = onClick,
            modifier = sized,
            enabled = enabled,
            colors = IconButtonDefaults.filledIconButtonColors(
                containerColor = filled,
                contentColor = MaterialTheme.colorScheme.contentColorFor(filled),
            ),
            content = content,
        )
    }
}
