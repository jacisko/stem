package sk.awantech.stem.ui.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.ui.components.FloatingBar
import sk.awantech.stem.ui.components.RoundIconButton

/** The folder lines of the menu; a null action is left out. */
class BarFolderActions(
    /** At the top level, or inside the open folder. */
    val onNewFolder: (() -> Unit)?,
    val onRename: (() -> Unit)?,
    val onDelete: (() -> Unit)?,
)

/** The chat list's controls, kept at the bottom of the screen within reach of the thumb. */
@Composable
internal fun ChatListBottomBar(
    query: String,
    onQueryChange: (String) -> Unit,
    placeholder: String,
    atTopLevel: Boolean,
    showArchived: Boolean,
    onShowArchived: (Boolean) -> Unit,
    onMarkAllRead: () -> Unit,
    onNewChat: () -> Unit,
    onSettings: () -> Unit,
    folderActions: BarFolderActions?,
    modifier: Modifier = Modifier,
) {
    var menu by remember { mutableStateOf(false) }
    val focusManager = LocalFocusManager.current
    fun choose(action: () -> Unit) {
        menu = false
        action()
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            singleLine = true,
            shape = MaterialTheme.shapes.extraLarge,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            ),
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
            trailingIcon = if (query.isEmpty()) {
                null
            } else {
                {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(painterResource(R.drawable.ic_x), stringResource(R.string.clear_search))
                    }
                }
            },
            modifier = Modifier.weight(1f),
        )
        FloatingBar {
            Box {
                // The keyboard goes first, so the row does not move away from the open menu.
                RoundIconButton(
                    R.drawable.ic_more,
                    stringResource(R.string.menu),
                    onClick = {
                        focusManager.clearFocus()
                        menu = true
                    },
                )
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    // The archive is one list for all folders, reached from the top.
                    if (atTopLevel) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.show_archive)) },
                            modifier = if (showArchived) Modifier.semantics { selected = true } else Modifier,
                            leadingIcon = { MenuIcon(R.drawable.ic_archive) },
                            trailingIcon = if (showArchived) ({ MenuIcon(R.drawable.ic_check) }) else null,
                            onClick = { choose { onShowArchived(!showArchived) } },
                        )
                    }
                    folderActions?.onNewFolder?.let {
                        val label = if (atTopLevel) R.string.new_folder else R.string.new_folder_inside
                        ActionItem(stringResource(label), R.drawable.ic_folder) { choose(it) }
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.mark_all_read)) },
                        leadingIcon = { MenuIcon(R.drawable.ic_check_check) },
                        onClick = { choose(onMarkAllRead) },
                    )
                    folderActions?.onRename?.let {
                        ActionItem(stringResource(R.string.rename_folder), R.drawable.ic_square_pen) { choose(it) }
                    }
                    folderActions?.onDelete?.let {
                        ActionItem(stringResource(R.string.delete_folder), R.drawable.ic_trash, danger = true) {
                            choose(it)
                        }
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.settings_title)) },
                        leadingIcon = { MenuIcon(R.drawable.ic_settings) },
                        onClick = { choose(onSettings) },
                    )
                }
            }
            RoundIconButton(R.drawable.ic_square_pen, stringResource(R.string.new_chat_title), onClick = onNewChat)
        }
    }
}
