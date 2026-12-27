package sk.awantech.stem.ui.chats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.chat.FolderResult
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.chat.ApprovalCard
import sk.awantech.stem.ui.chat.rememberToast
import sk.awantech.stem.ui.components.EmptyState
import sk.awantech.stem.ui.components.KeepAtTop
import sk.awantech.stem.ui.problemWords

/**
 * The chat list at one level of the folder tree (null is the top level):
 * folders first, then the chats filed right there.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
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
    var prompt by remember { mutableStateOf<FolderPrompt?>(null) }
    val channels by session.channels.collectAsStateWithLifecycle()
    val canCreate = Channels.FOLDERS_CREATE in channels
    val canRename = Channels.FOLDERS_RENAME in channels
    val canDelete = Channels.FOLDERS_DELETE in channels
    val canMove = Channels.CHATS_SET_FOLDER in channels
    val toast = rememberToast()
    val resources = LocalResources.current
    // The call outlives the screen, and so does the toast that says why it failed.
    fun change(call: suspend () -> Problem?) = session.launch {
        call()?.let { toast(problemWords(it).text(resources)) }
    }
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
    // While searching, the sections that ignore the search step aside so the matches stay near the field.
    val showsSections = folderId == null && query.isEmpty()
    val waiting = if (showsSections) approvals else emptyList()
    val unsent = if (showsSections) notSentYet(sends) else emptyList()
    val listState = rememberLazyListState()
    KeepAtTop(listState)
    // A new search starts from the top. The first run is skipped, so coming back
    // to the screen keeps the position the list had.
    var queryShown by remember { mutableStateOf(false) }
    LaunchedEffect(query) {
        if (queryShown) listState.scrollToItem(0)
        queryShown = true
    }
    // Back clears a search before it leaves the screen, and leaves the archive before the list.
    // While the keyboard is up these stay off, so the first Back closes the keyboard.
    val keyboardUp = WindowInsets.isImeVisible
    BackHandler(enabled = !keyboardUp && query.isNotEmpty()) { query = "" }
    BackHandler(enabled = !keyboardUp && query.isEmpty() && showArchived) { showArchived = false }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).safeDrawingPadding()) {
        Header(
            title = when {
                showArchived -> stringResource(R.string.archive_title)
                folderId != null -> folder?.name.orEmpty()
                else -> stringResource(R.string.chats_title)
            },
            status = status,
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
            // TalkBack reads the title and the bottom controls before the list.
            modifier = Modifier.weight(1f).fillMaxWidth().semantics {
                isTraversalGroup = true
                traversalIndex = 1f
            },
        ) {
            // Scrollable even when empty, so that it can still be pulled.
            // A few results sit just above the search field instead of at the far end of the screen.
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = if (query.isNotEmpty()) Arrangement.Bottom else Arrangement.Top,
            ) {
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
                        val actions = FolderActions(
                            onRename = { prompt = FolderPrompt.Rename(child) }.takeIf { canRename },
                            onNewInside = { prompt = FolderPrompt.Create(child) }.takeIf { canCreate },
                            onDelete = { prompt = FolderPrompt.Delete(child) }.takeIf { canDelete },
                        )
                        FolderRow(
                            child,
                            folderUnread[child.id] ?: 0,
                            onOpen = { open(Route.Folder(child.id)) },
                            actions = actions,
                        )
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
                        onToggleRead = { change { store.setRead(listOf(chat.threadId), unread) } },
                        onToggleArchived = { change { store.setArchived(listOf(chat.threadId), !archived) } },
                        onDelete = { deleting = chat },
                        onMove = { prompt = FolderPrompt.Move(chat.threadId) }.takeIf { canMove },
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
        ChatListBottomBar(
            query = query,
            onQueryChange = { query = it },
            placeholder = folder?.let { stringResource(R.string.search_folder, it.name) }
                ?: stringResource(R.string.search_chats),
            atTopLevel = folderId == null,
            showArchived = showArchived,
            onShowArchived = { showArchived = it },
            onMarkAllRead = {
                val ids = chats.filter { folderId == null || it.folderId in subtree }.map { it.threadId }
                change { store.setRead(ids, true) }
            },
            onNewChat = { open(Route.NewChat(folderId)) },
            onSettings = { open(Route.Settings) },
            folderActions = BarFolderActions(
                // Nothing can be made inside a folder that is gone.
                onNewFolder = { prompt = FolderPrompt.Create(folder) }
                    .takeIf { canCreate && (folderId == null || folder != null) },
                onRename = folder?.takeIf { canRename }?.let { { prompt = FolderPrompt.Rename(it) } },
                onDelete = folder?.takeIf { canDelete }?.let { { prompt = FolderPrompt.Delete(it) } },
            ),
        )
    }

    deleting?.let { chat ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_title, chat.displayTitle ?: untitled)) },
            text = { Text(stringResource(R.string.delete_chat_message)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    change { store.delete(chat.threadId) }
                }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }

    val close = { prompt = null }
    when (val shown = prompt) {
        null -> Unit
        is FolderPrompt.Create -> FolderNameDialog(
            kind = if (shown.parent == null) FolderNameKind.New else FolderNameKind.NewInside,
            parentName = shown.parent?.name,
            initial = "",
            onDismiss = close,
        ) { name ->
            close()
            change { (store.createFolder(name, shown.parent?.id) as? FolderResult.Failed)?.problem }
        }
        is FolderPrompt.Rename -> FolderNameDialog(
            kind = FolderNameKind.Rename,
            parentName = null,
            initial = shown.folder.name,
            onDismiss = close,
        ) { name ->
            close()
            if (name.trim() != shown.folder.name) change { store.renameFolder(shown.folder.id, name) }
        }
        is FolderPrompt.Delete -> DeleteFolderDialog(shown.folder.name, onDismiss = close) {
            close()
            change { store.deleteFolder(shown.folder.id) }
        }
        is FolderPrompt.Move -> {
            MoveSheet(
                folders = folders,
                currentFolderId = chats.find { it.threadId == shown.threadId }?.folderId,
                onMove = { to -> change { store.setFolder(shown.threadId, to) } },
                onNewFolder = { prompt = shown.copy(naming = true) }.takeIf { canCreate },
                onDismiss = close,
            )
            // Over the sheet, so that cancelling the name goes back to it.
            if (shown.naming) {
                FolderNameDialog(
                    kind = FolderNameKind.CreateAndMove,
                    parentName = null,
                    initial = "",
                    onDismiss = { prompt = shown.copy(naming = false) },
                ) { name ->
                    prompt = shown.copy(naming = false)
                    change {
                        store.createFolderAndMove(shown.threadId, name) {
                            // Unless the sheet was left meanwhile and something else is open.
                            if ((prompt as? FolderPrompt.Move)?.threadId == shown.threadId) close()
                        }
                    }
                }
            }
        }
    }
}

/** The folder dialog or sheet that is open. */
private sealed interface FolderPrompt {
    /** A null [parent] is the top level. */
    data class Create(val parent: ChatFolder?) : FolderPrompt

    data class Rename(val folder: ChatFolder) : FolderPrompt

    data class Delete(val folder: ChatFolder) : FolderPrompt

    /** [naming] is the new folder's name being asked for over the sheet. */
    data class Move(val threadId: String, val naming: Boolean = false) : FolderPrompt
}
