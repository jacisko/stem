package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.InboxEntry
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.StemJson
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class ChatListStoreTest {
    private val fake = FakeStemServer()
    private val cache = MemoryChatListCache()

    @After fun stop() = fake.close()

    private class Harness(val connection: Connection, val store: ChatListStore)

    private fun test(block: suspend CoroutineScope.(() -> Harness) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            withTimeout(20_000) {
                scope.block {
                    val connection = Connection(fake.creds, scope)
                    val client = StemClient(fake.creds)
                    Harness(connection, ChatListStore(client, connection, cache, fake.creds.deviceId, scope))
                }
            }
        } finally {
            scope.cancel()
        }
    }

    private fun json(text: String): JsonElement = StemJson.json.parseToJsonElement(text)

    private fun chat(id: String, updatedAt: Double = 100.0, folderId: String? = null) =
        ChatSummary(id, id, folderId = folderId, createdAt = 1.0, updatedAt = updatedAt)

    private fun list(vararg chats: ChatSummary, folders: List<ChatFolder>? = null, inbox: InboxState = InboxState()) =
        ChatListResult(chats.toList(), folders, inbox)

    private fun answer(channel: String, result: () -> ChatListResult) = fake.handle(channel) {
        StemJson.json.encodeToJsonElement(ChatListResult.serializer(), result())
    }

    private fun serve(result: ChatListResult) = answer(Channels.CHATS_LIST) { result }

    /** Like [answer], but the server keeps the answer back until the latch is opened. */
    private fun hold(channel: String, result: () -> ChatListResult): CountDownLatch {
        val release = CountDownLatch(1)
        answer(channel) {
            release.await(10, TimeUnit.SECONDS)
            result()
        }
        return release
    }

    private suspend fun awaitRpc(channel: String) {
        while (fake.rpcs.none { it.channel == channel }) delay(10)
    }

    private fun titles(store: ChatListStore) = store.chats.value.map { it.title }

    private fun titled(title: String) = list(chat("a").copy(title = title))

    private fun refused(channel: String) = Problem.Server("Rejected local call: $channel")

    private fun ids(store: ChatListStore) = store.chats.value.map { it.threadId }

    private fun listCalls() = fake.rpcs.count { it.channel == Channels.CHATS_LIST }

    @Test fun loadsCacheFirstThenServer() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("old")))
        serve(list(chat("new")))
        val store = open().store
        assertTrue(store.loaded.value)
        assertEquals(listOf("old"), ids(store))
        store.reload()
        assertEquals(listOf("new"), ids(store))
        assertEquals(listOf("new"), cache.load(fake.creds.deviceId)?.chats?.map { it.threadId })
    }

    @Test fun sortsNewestFirst() = test { open ->
        // Seconds and milliseconds are mixed, as the server sends them.
        serve(list(chat("a", 1_700_000_000.0), chat("c", 1_700_000_002_000.0), chat("b", 1_700_000_001.0)))
        val store = open().store
        assertFalse(store.loaded.value)
        store.reload()
        assertTrue(store.loaded.value)
        assertEquals(listOf("c", "b", "a"), ids(store))
    }

    @Test fun reloadsAfterTurnCompleted() = test { open ->
        serve(list(chat("a")))
        val harness = open()
        harness.connection.start()
        harness.store.loaded.first { it }
        assertEquals(1, listCalls())

        serve(list(chat("b")))
        val sent = System.nanoTime()
        fake.emit(Channels.BACKEND_EVENT, json("""{"method":"turn/completed","params":{"threadId":"a"}}"""))
        harness.store.chats.first { chats -> chats.map { it.threadId } == listOf("b") }
        assertTrue((System.nanoTime() - sent) / 1_000_000 >= 300)
        delay(600)
        assertEquals(2, listCalls())
    }

    @Test fun reloadsAfterResync() = test { open ->
        serve(list(chat("a")))
        val harness = open()
        harness.connection.start()
        harness.store.loaded.first { it }
        serve(list(chat("b")))
        fake.emitResync()
        harness.store.chats.first { chats -> chats.map { it.threadId } == listOf("b") }
    }

    @Test fun unreadCountCoversSubfolders() = test { open ->
        val folders = listOf(
            ChatFolder("top", "Top", order = 1.0),
            ChatFolder("second", "Second", parentId = "top", order = 2.0),
            ChatFolder("first", "First", parentId = "top", order = 1.0),
            ChatFolder("deep", "Deep", parentId = "first", order = 1.0),
            ChatFolder("other", "Other", order = 0.0),
        )
        val inbox = InboxState(
            entries = mapOf(
                "read" to InboxEntry(readAt = 200_000.0),
                "archived" to InboxEntry(archivedAt = 200_000.0),
            ),
        )
        serve(
            list(
                chat("x", folderId = "top"),
                chat("y", folderId = "deep"),
                chat("z", folderId = "other"),
                chat("read", folderId = "first"),
                chat("archived", folderId = "second"),
                folders = folders,
                inbox = inbox,
            ),
        )
        val store = open().store
        store.reload()
        assertEquals(2, store.unreadCount("top"))
        assertEquals(1, store.unreadCount("first"))
        assertEquals(0, store.unreadCount("second"))
        assertEquals(listOf("other", "top"), store.childFolders(null).map { it.id })
        assertEquals(listOf("first", "second"), store.childFolders("top").map { it.id })
        val byId = store.chats.value.associateBy { it.threadId }
        assertTrue(store.isArchived(byId.getValue("archived")))
        assertFalse(store.isArchived(byId.getValue("x")))
        assertFalse(store.isUnread(byId.getValue("read")))
    }

    @Test fun runningChatIsNotUnread() = test { open ->
        fake.liveTurns = mapOf("a" to "t1")
        serve(list(chat("a"), chat("b")))
        val harness = open()
        harness.connection.start()
        harness.store.loaded.first { it }
        val (a, b) = harness.store.chats.value
        assertFalse(harness.store.isUnread(a))
        assertTrue(harness.store.isUnread(b))
    }

    @Test fun failedReloadKeepsList() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("old")))
        val store = open().store
        // No handler is registered, so the server refuses the call.
        store.reload()
        assertEquals(1, listCalls())
        assertTrue(store.loaded.value)
        assertEquals(listOf("old"), ids(store))
    }

    @Test fun inboxChangesApplyTheAnsweredList() = test { open ->
        answer("inbox:setRead") { list(chat("read")) }
        answer("inbox:setArchived") { list(chat("archived")) }
        val store = open().store
        store.setRead(listOf("a", "b"), true)
        assertEquals(listOf("read"), ids(store))
        store.setArchived(listOf("a"), false)
        assertEquals(listOf("archived"), ids(store))
        assertEquals(listOf("archived"), cache.load(fake.creds.deviceId)?.chats?.map { it.threadId })
        assertEquals(
            listOf(json("""[["a","b"],true]"""), json("""[["a"],false]""")),
            fake.rpcs.map { it.args },
        )
    }

    @Test fun deleteRemovesTheChatAndReloads() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a"), chat("b")))
        fake.handle(Channels.CHATS_DELETE) { json("null") }
        serve(list(chat("b"), chat("c")))
        val store = open().store
        store.delete("a")
        assertEquals(listOf("chats:delete", "chats:list"), fake.rpcs.map { it.channel })
        assertEquals(json("""["a"]"""), fake.rpcs.first().args)
        assertEquals(listOf("b", "c"), ids(store))
    }

    @Test fun failedArchiveReturnsProblemAndKeepsList() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        val store = open().store
        assertEquals(refused("inbox:setArchived"), store.setArchived(listOf("a"), true))
        assertEquals(listOf(chat("a")), store.chats.value)
    }

    @Test fun failedDeleteReturnsProblem() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        serve(list(chat("a")))
        val store = open().store
        assertEquals(refused("chats:delete"), store.delete("a"))
        assertEquals(listOf("a"), ids(store))
    }

    @Test fun deleteReturnsNullOnSuccess() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        fake.handle(Channels.CHATS_DELETE) { json("null") }
        serve(list())
        val store = open().store
        assertNull(store.delete("a"))
    }

    @Test fun listReadSentBeforeChangeIsDropped() = test { open ->
        val release = hold(Channels.CHATS_LIST) { titled("before") }
        answer(Channels.INBOX_SET_ARCHIVED) { titled("after") }
        val store = open().store
        val read = launch { store.reload() }
        awaitRpc(Channels.CHATS_LIST)
        store.setArchived(listOf("a"), true)
        release.countDown()
        read.join()
        assertEquals(listOf("after"), titles(store))
        assertEquals(listOf("after"), cache.load(fake.creds.deviceId)?.chats?.map { it.title })
    }

    @Test fun listReadSentBeforeDeleteIsDropped() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        val release = hold(Channels.CHATS_LIST) { list(chat("a")) }
        fake.handle(Channels.CHATS_DELETE) { json("null") }
        val store = open().store
        val read = launch { store.reload() }
        awaitRpc(Channels.CHATS_LIST)
        serve(list())
        store.delete("a")
        release.countDown()
        read.join()
        assertEquals(emptyList<String>(), ids(store))
    }

    @Test fun changeAnsweredAfterLaterReadStillApplies() = test { open ->
        val release = hold(Channels.INBOX_SET_READ) { titled("change") }
        serve(titled("read"))
        val store = open().store
        val change = launch { store.setRead(listOf("a"), true) }
        awaitRpc(Channels.INBOX_SET_READ)
        store.reload()
        assertEquals(listOf("read"), titles(store))
        release.countDown()
        change.join()
        assertEquals(listOf("change"), titles(store))
    }

    private fun folder(id: String, name: String, parentId: String? = null) =
        ChatFolder(id, name, parentId = parentId, order = 1.0)

    private fun calls() = fake.rpcs.map { it.channel to it.args }

    private fun folderIds(store: ChatListStore) = store.folders.value.map { it.id }

    private fun serveCreate(vararg folders: ChatFolder) =
        answer("folders:create") { list(chat("a"), folders = folders.toList()) }

    @Test fun createSendsNameParentAndReturnsId() = test { open ->
        serveCreate(folder("f1", "Travel"))
        val store = open().store
        assertEquals(FolderResult.Created("f1"), store.createFolder(" Travel ", null))
        assertEquals(listOf("folders:create" to json("""["Travel",null]""")), calls())
        assertEquals(listOf("f1"), folderIds(store))
    }

    @Test fun createPicksMatchingFolderAmongNew() = test { open ->
        serveCreate(folder("f1", "Other"), folder("f2", "Travel"))
        val store = open().store
        assertEquals(FolderResult.Created("f2"), store.createFolder("Travel", null))
    }

    @Test fun createPicksSameNameUnderRightParent() = test { open ->
        serveCreate(folder("f1", "Trips"), folder("f2", "Trips", "f9"))
        val store = open().store
        assertEquals(FolderResult.Created("f2"), store.createFolder("Trips", "f9"))
    }

    @Test fun createIgnoresExistingFolderWithSameName() = test { open ->
        cache.save(fake.creds.deviceId, list(folders = listOf(folder("f1", "Travel"))))
        serveCreate(folder("f1", "Travel"), folder("f2", "Travel"))
        val store = open().store
        assertEquals(FolderResult.Created("f2"), store.createFolder("Travel", null))
    }

    @Test fun createWithNoMatchFails() = test { open ->
        serveCreate(folder("f1", "Other"))
        val store = open().store
        assertEquals(FolderResult.Failed(Problem.FolderNotFound), store.createFolder("Travel", null))
    }

    @Test fun blankNameSendsNothing() = test { open ->
        val store = open().store
        assertEquals(FolderResult.Failed(Problem.FolderNotFound), store.createFolder("  ", null))
        assertNull(store.renameFolder("f1", " "))
        assertEquals(emptyList<String>(), fake.rpcs.map { it.channel })
    }

    @Test fun renameSendsTrimmedName() = test { open ->
        answer("folders:rename") { list(folders = listOf(folder("f1", "Trips"))) }
        val store = open().store
        assertNull(store.renameFolder("f1", "  Trips "))
        assertEquals(listOf("folders:rename" to json("""["f1","Trips"]""")), calls())
    }

    @Test fun deleteFolderSendsId() = test { open ->
        answer("folders:delete") { list() }
        val store = open().store
        assertNull(store.deleteFolder("f1"))
        assertEquals(listOf("folders:delete" to json("""["f1"]""")), calls())
    }

    @Test fun setFolderSendsMove() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        answer("chats:setFolder") { list(chat("a", folderId = "f1")) }
        val store = open().store
        assertNull(store.setFolder("a", "f1"))
        assertEquals(listOf("chats:setFolder" to json("""["a","f1"]""")), calls())
    }

    @Test fun moveToCurrentFolderSendsNothing() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a", folderId = "f1")))
        val store = open().store
        assertNull(store.setFolder("a", "f1"))
        assertEquals(emptyList<String>(), fake.rpcs.map { it.channel })
    }

    @Test fun createAndMoveCreatesAtTopThenMoves() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        serveCreate(folder("f1", "Travel"))
        answer("chats:setFolder") { list(chat("a", folderId = "f1"), folders = listOf(folder("f1", "Travel"))) }
        val store = open().store
        var sentWhenCreated = emptyList<String>()
        assertNull(store.createFolderAndMove("a", "Travel") { sentWhenCreated = fake.rpcs.map { it.channel } })
        // Told between the two calls, so that a sheet can close before the move is answered.
        assertEquals(listOf("folders:create"), sentWhenCreated)
        assertEquals(
            listOf(
                "folders:create" to json("""["Travel",null]"""),
                "chats:setFolder" to json("""["a","f1"]"""),
            ),
            calls(),
        )
    }

    @Test fun createAndMoveFailedCreateMovesNothing() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        val store = open().store
        var created = false
        assertEquals(refused("folders:create"), store.createFolderAndMove("a", "Travel") { created = true })
        assertFalse(created)
        assertEquals(listOf("folders:create"), fake.rpcs.map { it.channel })
    }

    @Test fun createAndMoveFailedMoveKeepsFolder() = test { open ->
        cache.save(fake.creds.deviceId, list(chat("a")))
        serveCreate(folder("f1", "Travel"))
        val store = open().store
        var created = false
        assertEquals(refused("chats:setFolder"), store.createFolderAndMove("a", "Travel") { created = true })
        assertTrue(created)
        assertEquals(listOf("f1"), folderIds(store))
    }

    @Test fun failedRenameReturnsProblemAndKeepsList() = test { open ->
        cache.save(fake.creds.deviceId, list(folders = listOf(folder("f1", "Travel"))))
        val store = open().store
        assertEquals(refused("folders:rename"), store.renameFolder("f1", "Trips"))
        assertEquals(listOf(folder("f1", "Travel")), store.folders.value)
    }
}
