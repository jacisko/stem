package sk.awantech.stem.ui.chats

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.Inbox
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.ui.components.StatusDot
import sk.awantech.stem.ui.components.dotState
import sk.awantech.stem.ui.theme.LocalStemColors
import java.time.ZoneId

/** The line under a row, starting below its text. */
@Composable
internal fun RowSeparator(start: Dp = 34.dp) {
    HorizontalDivider(Modifier.padding(start = start), thickness = 0.5.dp, color = LocalStemColors.current.hair)
}

@Composable
internal fun MenuIcon(@DrawableRes icon: Int, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), contentDescription = null, tint = tint)
}

/** A line of a long-press or overflow menu; [danger] marks one that removes something. */
@Composable
internal fun ActionItem(label: String, @DrawableRes icon: Int, danger: Boolean = false, onClick: () -> Unit) {
    val tint = if (danger) MaterialTheme.colorScheme.error else Color.Unspecified
    DropdownMenuItem(
        text = { Text(label, color = tint) },
        leadingIcon = { MenuIcon(icon, if (danger) tint else LocalContentColor.current) },
        onClick = onClick,
    )
}

@Composable
internal fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp),
    )
}

@Composable
internal fun UnsentRow(send: SendStatus, onOpen: (() -> Unit)?) {
    Column {
        Column(
            Modifier
                .fillMaxWidth()
                .then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier)
                .padding(16.dp),
        ) {
            Text(send.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(
                    when (send) {
                        is SendStatus.Checking -> R.string.send_checking
                        is SendStatus.AskUser -> R.string.send_asking
                        else -> R.string.send_sending
                    },
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        RowSeparator()
    }
}

/** What holding a folder row offers; a null action is left out. */
class FolderActions(val onRename: (() -> Unit)?, val onNewInside: (() -> Unit)?, val onDelete: (() -> Unit)?)

private class FolderAction(val label: String, @DrawableRes val icon: Int, val danger: Boolean, val run: () -> Unit)

/** [actions] is null when the folder can only be opened. */
@Composable
internal fun FolderRow(folder: ChatFolder, unread: Int, onOpen: () -> Unit, actions: FolderActions?) {
    var menu by remember { mutableStateOf(false) }
    val rename = stringResource(R.string.rename)
    val newInside = stringResource(R.string.new_folder_inside)
    val delete = stringResource(R.string.delete)
    val offered = listOfNotNull(
        actions?.onRename?.let { FolderAction(rename, R.drawable.ic_square_pen, false, it) },
        actions?.onNewInside?.let { FolderAction(newInside, R.drawable.ic_folder, false, it) },
        actions?.onDelete?.let { FolderAction(delete, R.drawable.ic_trash, true, it) },
    )
    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .semantics {
                    if (offered.isNotEmpty()) {
                        customActions = offered.map { CustomAccessibilityAction(it.label) { it.run(); true } }
                    }
                }
                .combinedClickable(onClick = onOpen, onLongClick = if (offered.isEmpty()) null else ({ menu = true }))
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                painterResource(R.drawable.ic_folder),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(folder.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (unread > 0) {
                val description = pluralStringResource(R.plurals.unread_count, unread, unread)
                Text(
                    unread.toString(),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { contentDescription = description },
                )
            }
        }
        // Past the row's padding, the icon and the gap, where the name starts.
        RowSeparator(start = 46.dp)
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            offered.forEach { action ->
                ActionItem(action.label, action.icon, action.danger) {
                    menu = false
                    action.run()
                }
            }
        }
    }
}

/** Swipe one way to mark read or unread, the other to archive; hold for those and delete. */
@Composable
internal fun ChatRow(
    chat: ChatSummary,
    unread: Boolean,
    archived: Boolean,
    running: Boolean,
    folderName: String?,
    onOpen: () -> Unit,
    onToggleRead: () -> Unit,
    onToggleArchived: () -> Unit,
    onDelete: () -> Unit,
    onMove: (() -> Unit)? = null,
) {
    // Not saved: the archive view is this same list, keyed by chat, and a row
    // that left before it slid back would return dismissed and act again.
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    val swipe = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    fun choose(action: () -> Unit) {
        menu = false
        action()
    }
    val readLabel = stringResource(if (unread) R.string.swipe_read else R.string.swipe_unread)
    val archiveLabel = stringResource(if (archived) R.string.unarchive else R.string.archive)
    // The box runs onDismiss again whenever it gets a new one while the row is
    // still sliding back, and the actions change each time the row's state does.
    // One handler for the row's life, reading the latest actions, acts once a swipe.
    val toggleRead by rememberUpdatedState(onToggleRead)
    val toggleArchived by rememberUpdatedState(onToggleArchived)
    val onDismiss: (SwipeToDismissBoxValue) -> Unit = remember(swipe, scope) {
        { direction ->
            if (direction == SwipeToDismissBoxValue.StartToEnd) toggleRead() else toggleArchived()
            // The row leaves only once the server's new list says so.
            scope.launch { swipe.reset() }
        }
    }

    SwipeToDismissBox(
        state = swipe,
        onDismiss = onDismiss,
        backgroundContent = {
            val toEnd = swipe.dismissDirection == SwipeToDismissBoxValue.StartToEnd
            Row(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer).padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, if (toEnd) Alignment.Start else Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(if (toEnd) R.drawable.ic_mail_open else R.drawable.ic_archive),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(if (toEnd) readLabel else archiveLabel, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        },
    ) {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    StatusDot(dotState(running, unread), Modifier.padding(top = 8.dp))
                    Column(Modifier.weight(1f)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                chat.displayTitle ?: stringResource(R.string.new_chat_title),
                                fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Normal,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                rowTime(chat.updatedAt),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        chat.preview?.takeIf { it.isNotEmpty() }?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (chat.private == true || folderName != null) {
                            Notes(private = chat.private == true, folderName = folderName)
                        }
                    }
                }
                RowSeparator()
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                if (onMove != null) {
                    ActionItem(stringResource(R.string.move_to_folder), R.drawable.ic_folder) { choose(onMove) }
                }
                DropdownMenuItem(
                    text = { Text(stringResource(if (unread) R.string.mark_read else R.string.mark_unread)) },
                    leadingIcon = { MenuIcon(R.drawable.ic_mail_open) },
                    onClick = { choose(onToggleRead) },
                )
                DropdownMenuItem(
                    text = { Text(archiveLabel) },
                    leadingIcon = { MenuIcon(R.drawable.ic_archive) },
                    onClick = { choose(onToggleArchived) },
                )
                ActionItem(stringResource(R.string.delete), R.drawable.ic_trash, danger = true) { choose(onDelete) }
            }
        }
    }
}

/** The last line of a chat row: whether it is private, and the folder it is in. */
@Composable
private fun Notes(private: Boolean, folderName: String?) {
    val style = MaterialTheme.typography.bodySmall
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (private) {
            Text(stringResource(R.string.private_chat), style = style, color = color)
            if (folderName != null) Text("·", style = style, color = color)
        }
        if (folderName != null) {
            Icon(painterResource(R.drawable.ic_folder), contentDescription = null, Modifier.size(14.dp), tint = color)
            Text(folderName, style = style, color = color)
        }
    }
}

@Composable
internal fun rowTime(updatedAt: Double): String = relativeTime(
    Inbox.toMs(updatedAt),
    System.currentTimeMillis(),
    ZoneId.systemDefault(),
    LocalConfiguration.current.locales[0],
    stringResource(R.string.yesterday),
)
