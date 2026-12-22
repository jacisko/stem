package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.ChatFolder
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.InboxEntry
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.StemJson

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
}
