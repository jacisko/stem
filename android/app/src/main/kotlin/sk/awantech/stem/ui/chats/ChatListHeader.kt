package sk.awantech.stem.ui.chats

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.ui.components.FloatingBar
import sk.awantech.stem.ui.components.RoundIconButton
import sk.awantech.stem.ui.components.StatusDot
import sk.awantech.stem.ui.components.connectionDot

@Composable
internal fun Header(
    title: String,
    status: ConnectionStatus,
    atTop: Boolean,
    showArchived: Boolean,
    onShowArchived: (Boolean) -> Unit,
    onMarkAllRead: () -> Unit,
    onNewChat: () -> Unit,
    onSettings: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    fun choose(action: () -> Unit) {
        menu = false
        action()
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            // A live connection is the normal case: the dot alone says so.
            val word = when (status) {
                ConnectionStatus.Live -> null
                ConnectionStatus.Connecting -> R.string.status_connecting
                ConnectionStatus.Offline -> R.string.status_offline
                ConnectionStatus.Unauthorized -> R.string.status_unpaired
            }
            StatusDot(connectionDot(status), decorative = word != null)
            if (word != null) {
                Text(
                    stringResource(word),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        FloatingBar {
            Box {
                RoundIconButton(R.drawable.ic_more, stringResource(R.string.menu), onClick = { menu = true })
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    // The archive is one list for all folders, reached from the top.
                    if (atTop) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.show_archive)) },
                            modifier = if (showArchived) Modifier.semantics { selected = true } else Modifier,
                            leadingIcon = { MenuIcon(R.drawable.ic_archive) },
                            trailingIcon = if (showArchived) ({ MenuIcon(R.drawable.ic_check) }) else null,
                            onClick = { choose { onShowArchived(!showArchived) } },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.mark_all_read)) },
                        leadingIcon = { MenuIcon(R.drawable.ic_check_check) },
                        onClick = { choose(onMarkAllRead) },
                    )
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
