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
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.str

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
        fetch(Channels.CHATS_LIST, emptyList())
        _loaded.value = true
    }

    private fun apply(result: ChatListResult) {
        _chats.value = result.chats.sortedByDescending { Inbox.toMs(it.updatedAt) }
        _folders.value = result.folders.orEmpty()
        _inbox.value = result.inbox
    }

    fun childFolders(parentId: String?): List<ChatFolder> =
        folders.value.filter { it.parentId == parentId }.sortedBy { it.order }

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

    suspend fun setRead(ids: List<String>, read: Boolean) {
        fetch(Channels.INBOX_SET_READ, listOf(array(ids), JsonPrimitive(read)))
    }

    suspend fun setArchived(ids: List<String>, archived: Boolean) {
        fetch(Channels.INBOX_SET_ARCHIVED, listOf(array(ids), JsonPrimitive(archived)))
    }

    suspend fun delete(threadId: String) {
        _chats.value = chats.value.filterNot { it.threadId == threadId }
        try {
            client.run(Channels.CHATS_DELETE, listOf(JsonPrimitive(threadId)))
        } catch (_: StemFailure) {
            // The reload brings back a chat the server still has.
        }
        reload()
    }

    /** Calls a channel that answers with the whole list, and takes that list over. */
    private suspend fun fetch(channel: String, args: List<JsonElement>) {
        val result = try {
            client.call(channel, args, ChatListResult.serializer())
        } catch (_: StemFailure) {
            return
        }
        apply(result)
        listedByServer = true
        cache.save(deviceId, result)
    }

    private fun array(ids: List<String>) = JsonArray(ids.map { JsonPrimitive(it) })

    private companion object {
        const val RELOAD_DELAY_MS = 300L
        val TURN_ENDS = setOf("turn/completed", "turn/failed", "turn/aborted")
    }
}
