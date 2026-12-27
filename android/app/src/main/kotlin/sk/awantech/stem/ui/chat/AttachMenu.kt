package sk.awantech.stem.ui.chat

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import sk.awantech.stem.R
import sk.awantech.stem.ui.chats.MenuIcon
import sk.awantech.stem.ui.components.RoundIconButton

/** Where an attachment comes from. */
enum class AttachKind(@StringRes val label: Int, @DrawableRes val icon: Int) {
    Photos(R.string.attach_photos, R.drawable.ic_image),
    Camera(R.string.attach_camera, R.drawable.ic_camera),
    Pdf(R.string.attach_pdf, R.drawable.ic_file),
}

/**
 * The "+" button and its menu of sources, then the composer's commands: [onToggleNote] switches
 * [noteMode], and [onLearn] starts a `/learn`. A command that is null has no entry. Without
 * [enabled] the menu cannot be opened.
 */
@Composable
fun AttachMenu(
    onAttach: (AttachKind) -> Unit,
    noteMode: Boolean,
    onToggleNote: (() -> Unit)?,
    onLearn: (() -> Unit)?,
    enabled: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        RoundIconButton(R.drawable.ic_plus, stringResource(R.string.attach), onClick = { open = true }, enabled = enabled)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            AttachKind.entries.forEach { kind ->
                DropdownMenuItem(
                    text = { Text(stringResource(kind.label)) },
                    leadingIcon = { MenuIcon(kind.icon) },
                    onClick = {
                        open = false
                        onAttach(kind)
                    },
                )
            }
            @Composable
            fun command(label: Int, action: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(label)) },
                onClick = {
                    open = false
                    action()
                },
            )
            if (onToggleNote != null || onLearn != null) HorizontalDivider()
            onToggleNote?.let { command(if (noteMode) R.string.back_to_message else R.string.note_to_memory, it) }
            onLearn?.let { command(R.string.learn_from_last_turn, it) }
        }
    }
}
