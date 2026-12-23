package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.fake.StartMode
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StartTurnResult
import sk.awantech.stem.core.wire.StemJson
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class ChatControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private val server = FakeStemServer().apply {
        handle(Channels.CHATS_LIST) { chatList() }
        handle(Channels.INBOX_SET_READ) { chatList() }
        handle(Channels.CHATS_QUEUE_LIST) { JsonArray(emptyList()) }
        handle(Channels.BACKEND_INTERRUPT_TURN) { JsonNull }
        handle(Channels.SETTINGS_GET) { StemJson.json.parseToJsonElement("""{"webSearch":{"main":true}}""") }
    }
    private val records = MemorySendRecordStore()
    private lateinit var session: Session
    private lateinit var scope: CoroutineScope

    @After fun closeServer() = server.close()

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        scope = CoroutineScope(coroutineContext + SupervisorJob())
        session = Session(
            server.creds,
            MemoryDraftStore(),
            records,
            MemoryChatListCache(),
            FakeClock(1_000_000),
            MemoryEventLog(),
            scope,
        )
        try {
            withTimeout(20_000) {
                session.start()
                session.connection.status.first { it == ConnectionStatus.Live }
                scope.block()
            }
        } finally {
            session.close()
            scope.cancel()
        }
    }

    /** Opens an existing chat and waits until its first load is done. */
    private suspend fun opened(threadId: String = THREAD): ChatController {
        val chat = session.chat(threadId, null)
        chat.open()
        awaitRpc(Channels.INBOX_SET_READ)
        return chat
    }

    private suspend fun awaitRpc(channel: String, count: Int = 1) {
        while (rpcs(channel) < count) delay(5)
    }

    private fun rpcs(channel: String) = server.rpcs.count { it.channel == channel }

    /** The count once it has held still for 300 ms. */
    private suspend fun settledRpcs(channel: String): Int {
        var count = rpcs(channel)
        while (true) {
            delay(300)
            val now = rpcs(channel)
            if (now == count) return count
            count = now
        }
    }

    private fun startTurns(): List<StartTurnInput> = server.rpcs
        .filter { it.channel == Channels.BACKEND_START_TURN }
        .map { StemJson.json.decodeFromJsonElement(StartTurnInput.serializer(), it.args.first()) }

    private fun event(method: String, params: JsonElement) = server.emit(
        Channels.BACKEND_EVENT,
        buildJsonObject {
            put("method", method)
            put("params", params)
        },
    )

    private fun delta(turn: String, text: String, offset: Int, thread: String = THREAD) = event(
        "item/agentMessage/delta",
        buildJsonObject {
            put("threadId", thread)
            put("turnId", turn)
            put("delta", text)
            put("offset", offset)
        },
    )

    private fun history(vararg texts: String): JsonElement = StemJson.json.encodeToJsonElement(
        ChatHistory.serializer(),
        ChatHistory(THREAD, "Chat", texts.mapIndexed { i, t -> ChatMessage("m$i", "user", t) }),
    )

    @Test fun openLoadsHistoryQueueAndMarksRead() = test {
        server.channels = listOf(Channels.CHATS_ENQUEUE)
        session.connection.foreground()
        session.channels.first { Channels.CHATS_ENQUEUE in it }
        val chat = opened()
        val wanted = setOf(Channels.CHATS_OPEN, Channels.CHATS_QUEUE_LIST, Channels.INBOX_SET_READ)
        assertEquals(
            listOf(Channels.CHATS_OPEN, Channels.CHATS_QUEUE_LIST, Channels.INBOX_SET_READ),
            server.rpcs.map { it.channel }.filter { it in wanted },
        )
        val read = server.rpcs.first { it.channel == Channels.INBOX_SET_READ }.args
        assertEquals(JsonArray(listOf(JsonPrimitive(THREAD))), read[0])
        assertEquals(JsonPrimitive(true), read[1])
        assertFalse(chat.state.value.loading)
    }

    @Test fun queueIsNotLoadedFromAServerWithoutIt() = test {
        server.channels = listOf(Channels.CHATS_LIST)
        session.connection.foreground()
        session.channels.first { it.isNotEmpty() }
        opened()
        assertEquals(0, rpcs(Channels.CHATS_QUEUE_LIST))
    }

    @Test fun streamedReplyAppears() = test {
        val chat = opened()
        delta("turn-1", "Hel", 0)
        delta("turn-1", "lo", 3)
        val reply = chat.state.map { s -> s.messages.firstOrNull { it.id == "assistant-turn-1" } }
            .first { it?.content == "Hello" }
        assertEquals("assistant", reply?.role)
        assertTrue(chat.state.value.running)
        assertTrue(chat.busy.value)
    }

    @Test fun newChatAdoptsThreadAndSendsMd() = test {
        val chat = session.chat(null, null)
        chat.open()
        val turn = chat.send(NEW, Draft("d1", "hello"))
        assertNotNull(turn)
        val state = chat.state.first { it.threadId != null && it.pendingTurnId == null }
        assertEquals("thread-1", state.threadId)
        assertEquals("md", state.format)
        assertFalse(state.isPrivate)
        val input = startTurns().single()
        assertEquals("md", input.format)
        assertNull(input.threadId)
        assertEquals(turn, input.turnId)
    }

    @Test fun existingChatSendsNoFormat() = test {
        val chat = opened()
        val turn = chat.send("chat:$THREAD", Draft("d1", "hello"))
        chat.state.first { it.pendingTurnId == null && it.messages.any { m -> m.id == "local-$turn" } }
        val input = startTurns().single()
        assertNull(input.format)
        assertEquals(THREAD, input.threadId)
    }

    @Test fun sendWhileBusyReturnsNull() = test {
        val chat = opened()
        assertNull(chat.send("chat:$THREAD", Draft("d0", "   ")))
        delta("turn-x", "Working", 0)
        chat.busy.first { it }
        assertNull(chat.send("chat:$THREAD", Draft("d1", "hello")))
        delay(200)
        assertEquals(0, rpcs(Channels.BACKEND_START_TURN))
    }

    @Test fun filesOnlyDraftIsSent() = test {
        val chat = opened()
        val file = AttachedFile("f1", "a.pdf", "application/pdf", 10)
        assertNotNull(chat.send("chat:$THREAD", Draft("d1", files = listOf(file))))
    }

    @Test fun emptyDraftIsRefused() = test {
        val chat = opened()
        assertNull(chat.send("chat:$THREAD", Draft("d1", "  ")))
    }

    @Test fun optimisticMessageShowsFileNames() = test {
        server.startMode = StartMode.Hang
        val chat = opened()
        val pages = listOf(
            AttachedFile("p1", "scan-1.jpg", "image/jpeg", 10),
            AttachedFile("p2", "scan-2.jpg", "image/jpeg", 10),
        )
        val draft = Draft(
            "d1",
            "look",
            files = listOf(
                AttachedFile("f1", "scan.pdf", "application/pdf", 20, pages),
                AttachedFile("f2", "photo.jpg", "image/jpeg", 10),
            ),
        )
        val turn = chat.send("chat:$THREAD", draft)
        val message = chat.state.value.messages.single { it.id == "local-$turn" }
        assertEquals(listOf("scan-1.jpg", "scan-2.jpg", "photo.jpg"), message.attachments?.map { it.name })
    }

    @Test fun reshownBubbleKeepsFileRows() = test {
        // A send manager that can upload, which the session gets only with an attachment store.
        val files = MemoryAttachmentFiles(folder.newFolder()).apply { put("f1", "photo".toByteArray()) }
        val log = MemoryEventLog()
        val sends = SendManager(
            session.client, session.connection, records, MemoryDraftStore(), FakeClock(1_000_000), log, scope,
            pause = {},
            uploader = FileUploader(session.client, files, session.connection, log) {},
        )
        val chat = ChatController(THREAD, null, session.client, session.connection, sends, session.chats, scope)
        chat.open()
        awaitRpc(Channels.INBOX_SET_READ)
        server.failNextUploads(3)
        val file = AttachedFile("f1", "photo.jpg", "image/jpeg", 5)
        val turn = chat.send("chat:$THREAD", Draft("d1", "look", files = listOf(file)))!!
        sends.sends.map { l -> l.firstOrNull { it.turnId == turn } }.filterIsInstance<SendStatus.AskUser>().first()
        chat.state.first { s -> s.messages.none { it.id == "local-$turn" } }
        // The start request hangs, so the bubble stays while the test looks at it.
        server.startMode = StartMode.Hang
        sends.sendAgain(turn)
        val message = chat.state.map { s -> s.messages.firstOrNull { it.id == "local-$turn" } }.filterNotNull().first()
        assertEquals(listOf("photo.jpg"), message.attachments?.map { it.name })
    }

    @Test fun aDismissedErrorIsGone() = test {
        server.startMode = StartMode.Status(400, """{"ok":false,"error":"Not allowed"}""")
        val chat = opened()
        chat.send("chat:$THREAD", Draft("d1", "hello"))
        chat.state.first { it.error != null }
        chat.dismissError()
        assertNull(chat.state.value.error)
    }

    @Test fun stopInterruptsActiveTurn() = test {
        val chat = opened()
        delta("turn-9", "Working", 0)
        chat.state.first { it.activeTurnId == "turn-9" }
        chat.stop()
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        val args = server.rpcs.first { it.channel == Channels.BACKEND_INTERRUPT_TURN }.args
        assertEquals(JsonPrimitive("turn-9"), args[0])
    }

    @Test fun stopEndsAnOpenSend() = test {
        server.startMode = StartMode.Hang
        val chat = opened()
        val turn = chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        chat.stop()
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        val asked = session.sends.sends.map { l -> l.firstOrNull { it.turnId == turn } }
            .filterIsInstance<SendStatus.AskUser>().first()
        assertEquals(SendRecord.AskReason.Stopped, asked.reason)
        val state = chat.state.first { s -> s.messages.none { it.id == "local-$turn" } }
        assertFalse(state.running)
        assertEquals(JsonPrimitive(turn), server.rpcs.first { it.channel == Channels.BACKEND_INTERRUPT_TURN }.args[0])
    }

    @Test fun slowOlderHistoryIsIgnored() = test {
        val calls = AtomicInteger()
        val gate = CountDownLatch(1)
        val answeredOld = CountDownLatch(1)
        server.handle(Channels.CHATS_HISTORY) {
            if (calls.incrementAndGet() == 1) {
                gate.await()
                answeredOld.countDown()
                history("old")
            } else {
                history("new")
            }
        }
        val chat = opened()
        chat.reload()
        awaitRpc(Channels.CHATS_HISTORY)
        chat.reload()
        chat.state.first { s -> s.messages.any { it.content == "new" } }
        gate.countDown()
        while (answeredOld.count > 0) delay(5)
        delay(500)
        assertEquals(listOf("new"), chat.state.value.messages.map { it.content })
    }

    @Test fun foreignTurnReloadsOnce() = test {
        val chat = opened()
        // The connection's first snapshot reaches the chat at its own time and
        // reloads it too; count from after that reload, not from the open.
        val before = settledRpcs(Channels.CHATS_HISTORY)
        delta("turn-f", "One", 0)
        delta("turn-f", " two", 3)
        chat.state.first { s -> s.messages.any { it.content == "One two" } }
        awaitRpc(Channels.CHATS_HISTORY, before + 1)
        // Room for a second reload, which must not come.
        delay(300)
        assertEquals(before + 1, rpcs(Channels.CHATS_HISTORY))
    }

    @Test fun rememberReplyStaysAfterReload() = test {
        server.handle(Channels.BACKEND_START_TURN) {
            StemJson.json.encodeToJsonElement(
                StartTurnResult.serializer(),
                StartTurnResult(threadId = THREAD, handled = true, assistantMessage = "Saved."),
            )
        }
        val chat = opened()
        val turn = chat.send("chat:$THREAD", Draft("d1", "remember my dentist is on friday"))
        chat.state.first { s -> s.appliedHistory >= 2 && s.messages.any { it.id == "assistant-$turn" } }
        chat.reload()
        val state = chat.state.first { it.appliedHistory >= 3 }
        assertEquals("Saved.", state.messages.single { it.id == "assistant-$turn" }.content)
        assertFalse(state.running)
    }

    /**
     * Stopped while its request hangs, then the turn ends with no reply: Send
     * again finds the prompt without a reply and restarts under a new turn id.
     */
    private suspend fun resentUnderNewId(chat: ChatController, key: String): Pair<String, String> {
        server.startMode = StartMode.Hang
        val first = chat.send(key, Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        chat.stop()
        awaitSend<SendStatus.AskUser>(first)
        server.startMode = StartMode.Normal
        server.releaseHang()
        server.finishTurn(first, null)
        session.connection.liveTurns.first { first !in it.values }
        session.sends.sendAgain(first)
        val accepted = awaitSend<SendStatus.Accepted>(first)
        assertEquals(first, accepted.replaces)
        return first to accepted.turnId
    }

    private suspend inline fun <reified T : SendStatus> awaitSend(first: String): T =
        session.sends.sends.map { l -> l.firstOrNull { it.turnId == first || it.replaces == first } }
            .filterIsInstance<T>().first()

    @Test fun existingChatFollowsASendRestartedUnderNewId() = test {
        val chat = opened()
        val (first, again) = resentUnderNewId(chat, "chat:$THREAD")
        assertTrue(first != again)
        val state = withTimeout(5_000) {
            chat.state.first { s -> s.pendingTurnId == null && s.messages.any { it.id == "local-$again" } }
        }
        assertTrue(state.messages.none { it.id == "local-$first" })
        assertTrue(chat.busy.value)
        server.finishTurn(again, "Hi there")
        withTimeout(5_000) { chat.state.first { s -> s.messages.any { it.content == "Hi there" } } }
    }

    @Test fun newChatFollowsASendRestartedUnderNewId() = test {
        val chat = session.chat(null, null)
        chat.open()
        val (_, again) = resentUnderNewId(chat, NEW)
        val state = withTimeout(5_000) { chat.state.first { it.threadId != null } }
        assertEquals("thread-1", state.threadId)
        assertEquals("md", state.format)
        assertTrue(state.messages.any { it.id == "local-$again" })
        server.finishTurn(again, "Hi there")
        withTimeout(5_000) { chat.state.first { s -> s.messages.any { it.content == "Hi there" } } }
    }

    @Test fun aNewChatSentBeforeTheServerGaveItsListRecordsNoKnownChats() = test {
        // An answer that is no list: nothing has been listed.
        server.handle(Channels.CHATS_LIST) { JsonNull }
        server.startMode = StartMode.Hang
        session.chats.reload()
        val chat = session.chat(null, null)
        chat.open()

        chat.send(NEW, Draft("d1", "hello"))

        assertNull(records.all().single().knownThreadIds)
    }

    @Test fun aNewChatRemembersTheChatsTheServerListed() = test {
        server.startMode = StartMode.Hang
        session.chats.reload()
        val chat = session.chat(null, null)
        chat.open()

        chat.send(NEW, Draft("d1", "hello"))

        assertEquals(emptyList<String>(), records.all().single().knownThreadIds)
    }

    @Test fun aReopenedChatIsBusyWithASendStillOnItsWayAndCanStopIt() = test {
        server.startMode = StartMode.Hang
        val first = opened()
        val turn = first.send("chat:$THREAD", Draft("d1", "hello"))!!
        first.close()

        val again = session.chat(THREAD, null)
        again.open()

        withTimeout(5_000) { again.busy.first { it } }
        assertNull(again.send("chat:$THREAD", Draft("d2", "more")))
        again.stop()
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        assertEquals(SendRecord.State.AskUser, records.all().single { it.turnId == turn }.state)
        withTimeout(5_000) { again.busy.first { !it } }
    }

    @Test fun lostAnswerReconnectsAndSettles() = test {
        server.startMode = StartMode.DropAnswer
        val chat = opened()
        val turn = chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        session.sends.sends.map { l -> l.firstOrNull { it.turnId == turn } }
            .filterIsInstance<SendStatus.Accepted>().first()
        assertEquals(1, server.turnsStarted(turn))
        assertTrue(session.connection.snapshots.value >= 2)
    }

    @Test fun sessionLoadsChannelsOnSnapshot() = test {
        session.settings.first { it != null }
        assertTrue(session.settings.value!!.webSearch.main)
        assertFalse(session.chatQueue)

        server.channels = listOf(Channels.CHATS_ENQUEUE)
        server.closeStreams()
        session.channels.first { Channels.CHATS_ENQUEUE in it }
        assertTrue(session.chatQueue)

        server.channels = listOf(Channels.CHATS_LIST)
        server.emitResync()
        session.channels.first { it == setOf(Channels.CHATS_LIST) }
        assertFalse(session.chatQueue)
    }

    @Test fun sessionCloseStopsEverything() = test {
        opened()
        session.close()
        while (scope.coroutineContext.job.children.any()) delay(5)
        val calls = server.rpcs.size
        val snapshots = session.connection.snapshots.value
        server.emit(Channels.CHATS_CHANGED, JsonNull)
        server.closeStreams()
        delay(800)
        assertEquals(calls, server.rpcs.size)
        assertEquals(snapshots, session.connection.snapshots.value)
    }

    private companion object {
        const val THREAD = "thread-a"
        const val NEW = "chat:new"
    }
}
