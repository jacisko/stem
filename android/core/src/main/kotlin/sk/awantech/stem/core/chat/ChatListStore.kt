package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.ChatListCache
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.str

sealed interface FolderResult {
    data class Created(val id: String) : FolderResult

    data class Failed(val problem: Problem) : FolderResult
}

/** The folders right in [parentId] (null is the top level), in their order. */
fun List<ChatFolder>.childrenOf(parentId: String?): List<ChatFolder> =
    filter { it.parentId == parentId }.sortedBy { it.order }

/**
 * The chats, their folders and what is read or archived.
 *
 * [scope] must be the one [connection] runs on, and the functions here are called on its thread.
 */
class ChatListStore(
    private val client: StemClient,
    private val connection: Connection,
    private val cache: ChatListCache,
    private val deviceId: String,
    private val scope: CoroutineScope,
) {
    private val _chats = MutableStateFlow(emptyList<ChatSummary>())

    /** Newest first. */
    val chats: StateFlow<List<ChatSummary>> = _chats.asStateFlow()

    private val _folders = MutableStateFlow(emptyList<ChatFolder>())
    val folders: StateFlow<List<ChatFolder>> = _folders.asStateFlow()

    private val _inbox = MutableStateFlow(InboxState())
    val inbox: StateFlow<InboxState> = _inbox.asStateFlow()

    private val _loaded = MutableStateFlow(false)

    /** True once there is something to show, or the server failed to give it. */
    val loaded: StateFlow<Boolean> = _loaded.asStateFlow()

    /** True once the server has given its list; a list from the cache may be old. */
    var listedByServer = false
        private set

    private var debounce: Job? = null

    /** Requests are numbered as they are sent, so a list read can tell it is older than a change. */
    private var sentRequests = 0
    private var lastChangeSent = 0

    init {
        // The last list this pairing saw, so a cold start shows chats at once.
        cache.load(deviceId)?.let {
            apply(it)
            _loaded.value = true
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) { connection.events.collect { on(it) } }
    }

    private fun on(event: StreamEvent) {
        when (event) {
            is StreamEvent.Snapshot, StreamEvent.Resync -> scheduleReload()
            is StreamEvent.Push -> when (event.channel) {
                Channels.CHATS_CHANGED -> scheduleReload()
                Channels.BACKEND_EVENT -> if (event.payload.str("method") in TURN_ENDS) scheduleReload()
            }
        }
    }

    /** One reload for a burst of events. */
    private fun scheduleReload() {
        debounce?.cancel()
        debounce = scope.launch {
            delay(RELOAD_DELAY_MS)
            reload()
        }
    }

    /** On failure the list on screen stays. */
    suspend fun reload() {
        fetch(Channels.CHATS_LIST, emptyList(), change = false)
        _loaded.value = true
    }

    private fun apply(result: ChatListResult) {
        _chats.value = result.chats.sortedByDescending { Inbox.toMs(it.updatedAt) }
        _folders.value = result.folders.orEmpty()
        _inbox.value = result.inbox
    }

    fun childFolders(parentId: String?): List<ChatFolder> = folders.value.childrenOf(parentId)

    /** The folder and every folder under it. */
    fun subtree(folderId: String): Set<String> {
        val found = mutableSetOf(folderId)
        val frontier = mutableListOf(folderId)
        while (frontier.isNotEmpty()) {
            val parent = frontier.removeAt(frontier.lastIndex)
            for (folder in folders.value) {
                if (folder.parentId == parent && found.add(folder.id)) frontier.add(folder.id)
            }
        }
        return found
    }

    /** Unread chats anywhere under the folder, so a bold row can't hide inside it. */
    fun unreadCount(folderId: String): Int {
        val ids = subtree(folderId)
        return chats.value.count { it.folderId in ids && !isArchived(it) && isUnread(it) }
    }

    fun isUnread(c: ChatSummary): Boolean = Inbox.isUnread(
        c.threadId,
        c.updatedAt,
        inbox.value,
        turnRunning = c.threadId in connection.liveTurns.value,
    )

    /** Snoozed chats count too: neither is in the inbox. */
    fun isArchived(c: ChatSummary): Boolean =
        Inbox.placement(c.threadId, c.updatedAt, inbox.value, System.currentTimeMillis().toDouble()) !=
            Inbox.Placement.Inbox

    /** Returns what went wrong, or null. */
    suspend fun setRead(ids: List<String>, read: Boolean): Problem? =
        fetch(Channels.INBOX_SET_READ, listOf(array(ids), JsonPrimitive(read)), change = true)

    /** Returns what went wrong, or null. */
    suspend fun setArchived(ids: List<String>, archived: Boolean): Problem? =
        fetch(Channels.INBOX_SET_ARCHIVED, listOf(array(ids), JsonPrimitive(archived)), change = true)

    /** Returns what went wrong, or null. */
    suspend fun delete(threadId: String): Problem? {
        _chats.value = chats.value.filterNot { it.threadId == threadId }
        lastChangeSent = ++sentRequests
        val problem = try {
            client.run(Channels.CHATS_DELETE, listOf(JsonPrimitive(threadId)))
            null
        } catch (e: StemFailure) {
            e.problem
        }
        // Also brings back a chat the server still has.
        reload()
        return problem
    }

    /** A blank [name] sends nothing. */
    suspend fun createFolder(name: String, parentId: String?): FolderResult {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return FolderResult.Failed(Problem.FolderNotFound)
        val before = folders.value.map { it.id }.toSet()
        val args = listOf(JsonPrimitive(trimmed), JsonPrimitive(parentId))
        fetch(Channels.FOLDERS_CREATE, args, change = true)?.let { return FolderResult.Failed(it) }
        // The answer is the whole list, so the new folder is told apart from those there before.
        val created = folders.value.firstOrNull {
            it.id !in before && it.name.trim() == trimmed && it.parentId == parentId
        }
        return created?.let { FolderResult.Created(it.id) } ?: FolderResult.Failed(Problem.FolderNotFound)
    }

    /** Returns what went wrong, or null. A blank [name] sends nothing. */
    suspend fun renameFolder(id: String, name: String): Problem? {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return null
        return fetch(Channels.FOLDERS_RENAME, listOf(JsonPrimitive(id), JsonPrimitive(trimmed)), change = true)
    }

    /** Its chats and folders move up a level. Returns what went wrong, or null. */
    suspend fun deleteFolder(id: String): Problem? =
        fetch(Channels.FOLDERS_DELETE, listOf(JsonPrimitive(id)), change = true)

    /** A null [folderId] is the top level. Returns what went wrong, or null. */
    suspend fun setFolder(threadId: String, folderId: String?): Problem? {
        if (chats.value.any { it.threadId == threadId && it.folderId == folderId }) return null
        val args = listOf(JsonPrimitive(threadId), JsonPrimitive(folderId))
        return fetch(Channels.CHATS_SET_FOLDER, args, change = true)
    }

    /**
     * Creates a top-level folder and moves the chat into it. [onCreated] runs once the folder
     * exists, before the move. Returns what went wrong, or null.
     */
    suspend fun createFolderAndMove(threadId: String, name: String, onCreated: () -> Unit = {}): Problem? =
        when (val created = createFolder(name, parentId = null)) {
            is FolderResult.Created -> {
                onCreated()
                setFolder(threadId, created.id)
            }
            is FolderResult.Failed -> created.problem
        }

    /**
     * Calls a channel that answers with the whole list, and takes that list over. The answer to
     * a [change] is always taken; a plain read is dropped if a change was sent after it, because
     * it may show the state from before.
     */
    private suspend fun fetch(channel: String, args: List<JsonElement>, change: Boolean): Problem? {
        val number = ++sentRequests
        if (change) lastChangeSent = number
        val result = try {
            client.call(channel, args, ChatListResult.serializer())
        } catch (e: StemFailure) {
            return e.problem
        }
        if (change || number > lastChangeSent) {
            apply(result)
            listedByServer = true
            cache.save(deviceId, result)
        }
        return null
    }

    private fun array(ids: List<String>) = JsonArray(ids.map { JsonPrimitive(it) })

    private companion object {
        const val RELOAD_DELAY_MS = 300L
        val TURN_ENDS = setOf("turn/completed", "turn/failed", "turn/aborted")
    }
}
