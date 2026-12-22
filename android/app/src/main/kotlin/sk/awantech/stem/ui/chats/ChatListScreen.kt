package sk.awantech.stem.ui.chats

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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.chat.Inbox
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.chat.ApprovalCard
import java.time.ZoneId

/**
 * The chat list at one level of the folder tree (null is the top level):
 * folders first, then the chats filed right there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatListScreen(session: Session, folderId: String?, open: (Route) -> Unit) {
    val store = session.chats
    val chats by store.chats.collectAsStateWithLifecycle()
    val folders by store.folders.collectAsStateWithLifecycle()
    // The store's unread and archive rules read these, so they key what is worked out below.
    val inbox by store.inbox.collectAsStateWithLifecycle()
    val liveTurns by session.connection.liveTurns.collectAsStateWithLifecycle()
    val loaded by store.loaded.collectAsStateWithLifecycle()
    val status by session.connection.status.collectAsStateWithLifecycle()
    val approvals by session.approvals.queue.collectAsStateWithLifecycle()
    val sends by session.sends.sends.collectAsStateWithLifecycle()

    val untitled = stringResource(R.string.new_chat_title)
    var query by rememberSaveable { mutableStateOf("") }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<ChatSummary?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(store) { if (!store.loaded.value) store.reload() }

    val folder = folders.find { it.id == folderId }
    // Searching or browsing the archive lists chats flat, folders out of the way.
    val flat = query.isNotEmpty() || showArchived
    val subtree = remember(folders, folderId) { folderId?.let(store::subtree).orEmpty() }
    val rows = remember(chats, subtree, inbox, liveTurns, query, showArchived) {
        chatRows(chats, folderId, subtree, query, showArchived, untitled, store::isArchived)
    }
    val subfolders = remember(folders, folderId) { store.childFolders(folderId) }
    // Worked out here, not inside the list: the list redraws only for values it holds.
    val unreadIds = remember(chats, inbox, liveTurns) {
        chats.filter(store::isUnread).mapTo(mutableSetOf()) { it.threadId }
    }
    val folderUnread = remember(chats, folders, inbox, liveTurns, subfolders) {
        subfolders.associate { it.id to store.unreadCount(it.id) }
    }
    val waiting = if (folderId == null) approvals else emptyList()
    val unsent = if (folderId == null) notSentYet(sends) else emptyList()

    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Header(
            title = when {
                showArchived -> stringResource(R.string.archive_title)
                folderId != null -> folder?.name.orEmpty()
                else -> stringResource(R.string.chats_title)
            },
            status = status,
            atTop = folderId == null,
            showArchived = showArchived,
            onShowArchived = { showArchived = it },
            onMarkAllRead = {
                val ids = chats.filter { folderId == null || it.folderId in subtree }.map { it.threadId }
                session.launch { store.setRead(ids, true) }
            },
            onNewChat = { open(Route.NewChat(folderId)) },
            onSettings = { open(Route.Settings) },
        )
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = {
                Text(
                    folder?.let { stringResource(R.string.search_folder, it.name) }
                        ?: stringResource(R.string.search_chats),
                )
            },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        )
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch {
                    store.reload()
                    refreshing = false
                }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            // Scrollable even when empty, so that it can still be pulled.
            LazyColumn(Modifier.fillMaxSize()) {
                if (waiting.isNotEmpty()) {
                    item(key = "waiting") { SectionTitle(stringResource(R.string.waiting_for_you)) }
                    items(waiting, key = { "approval:${it.key}" }) { approval ->
                        ApprovalCard(approval, session.approvals, showOpen = true, open, session::launch)
                    }
                }
                if (unsent.isNotEmpty()) {
                    item(key = "unsent") { SectionTitle(stringResource(R.string.not_sent_yet)) }
                    items(unsent, key = { "send:${it.turnId}" }) { send ->
                        UnsentRow(send, onOpen = send.threadId?.let { { open(Route.Chat(it)) } })
                    }
                }
                if (!flat && subfolders.isNotEmpty()) {
                    items(subfolders, key = { "folder:${it.id}" }) { child ->
                        FolderRow(child, folderUnread[child.id] ?: 0, onOpen = { open(Route.Folder(child.id)) })
                    }
                    item(key = "foldersEnd") { HorizontalDivider() }
                }
                items(rows, key = { "chat:${it.threadId}" }) { chat ->
                    val unread = chat.threadId in unreadIds
                    // The rows are either all archived or none.
                    val archived = showArchived
                    ChatRow(
                        chat = chat,
                        unread = unread,
                        archived = archived,
                        running = chat.threadId in liveTurns,
                        folderName = folders.find { flat && it.id == chat.folderId && it.id != folderId }?.name,
                        onOpen = { open(Route.Chat(chat.threadId)) },
                        onToggleRead = { session.launch { store.setRead(listOf(chat.threadId), unread) } },
                        onToggleArchived = {
                            session.launch { store.setArchived(listOf(chat.threadId), !archived) }
                        },
                        onDelete = { deleting = chat },
                    )
                }
                val empty = when {
                    !loaded -> null
                    folderId != null && folder == null -> R.string.folder_deleted
                    rows.isNotEmpty() || (!flat && subfolders.isNotEmpty()) -> null
                    query.isNotEmpty() -> R.string.no_results
                    folderId != null -> R.string.no_chats_in_folder
                    else -> R.string.no_chats
                }
                if (empty != null) {
                    item(key = "empty") {
                        Text(
                            stringResource(empty),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp),
                        )
                    }
                }
            }
            if (!loaded) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }

    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_chat_title, chat.displayTitle ?: untitled)) },
            text = { Text(stringResource(R.string.delete_chat_message)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    session.launch { store.delete(chat.threadId) }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
}

@Composable
private fun Header(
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onNewChat) { Text(stringResource(R.string.new_chat_title)) }
            Box {
                val more = stringResource(R.string.menu)
                TextButton(onClick = { menu = true }, Modifier.semantics { contentDescription = more }) {
                    Text("⋮", style = MaterialTheme.typography.titleLarge)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    // The archive is one list for all folders, reached from the top.
                    if (atTop) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.show_archive)) },
                            trailingIcon = if (showArchived) ({ Text("✓") }) else null,
                            onClick = { choose { onShowArchived(!showArchived) } },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.mark_all_read)) },
                        onClick = { choose(onMarkAllRead) },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.settings_title)) },
                        onClick = { choose(onSettings) },
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ConnectionDot(status)
            Text(
                stringResource(
                    when (status) {
                        ConnectionStatus.Live -> R.string.status_live
                        ConnectionStatus.Connecting -> R.string.status_connecting
                        ConnectionStatus.Offline -> R.string.status_offline
                        ConnectionStatus.Unauthorized -> R.string.status_unpaired
                    },
                ),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, top = 12.dp, end = 16.dp),
    )
}

@Composable
private fun UnsentRow(send: SendStatus, onOpen: (() -> Unit)?) {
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
}

@Composable
private fun FolderRow(folder: ChatFolder, unread: Int, onOpen: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("📁")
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
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.secondaryContainer).padding(16.dp),
                contentAlignment = if (toEnd) Alignment.CenterStart else Alignment.CenterEnd,
            ) {
                Text(if (toEnd) readLabel else archiveLabel, color = MaterialTheme.colorScheme.onSecondaryContainer)
            }
        },
    ) {
        Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                    .padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val dot = when {
                    running -> RunningColor
                    unread -> MaterialTheme.colorScheme.primary
                    else -> Color.Transparent
                }
                Box(Modifier.padding(top = 8.dp).size(8.dp).background(dot, CircleShape))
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
                    val notes = listOfNotNull(
                        stringResource(R.string.private_chat).takeIf { chat.private == true },
                        folderName?.let { "📁 $it" },
                    )
                    if (notes.isNotEmpty()) {
                        Text(
                            notes.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(if (unread) R.string.mark_read else R.string.mark_unread)) },
                    onClick = { choose(onToggleRead) },
                )
                DropdownMenuItem(text = { Text(archiveLabel) }, onClick = { choose(onToggleArchived) })
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) },
                    onClick = { choose(onDelete) },
                )
            }
        }
    }
}

@Composable
private fun rowTime(updatedAt: Double): String = relativeTime(
    Inbox.toMs(updatedAt),
    System.currentTimeMillis(),
    ZoneId.systemDefault(),
    LocalConfiguration.current.locales[0],
    stringResource(R.string.yesterday),
)
