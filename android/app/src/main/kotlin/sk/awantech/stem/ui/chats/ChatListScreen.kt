package sk.awantech.stem.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.chat.ApprovalCard
import sk.awantech.stem.ui.components.EmptyState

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

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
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
            shape = MaterialTheme.shapes.extraLarge,
            colors = OutlinedTextFieldDefaults.colors(
                focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                unfocusedBorderColor = MaterialTheme.colorScheme.outline,
            ),
            leadingIcon = { Icon(painterResource(R.drawable.ic_search), contentDescription = null) },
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
                        Column {
                            ApprovalCard(approval, session.approvals, showOpen = true, open, session::launch)
                            RowSeparator()
                        }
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
                        if (empty == R.string.no_chats) {
                            EmptyState(stringResource(empty), Modifier.fillParentMaxSize())
                        } else {
                            Text(
                                stringResource(empty),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(16.dp),
                            )
                        }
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
