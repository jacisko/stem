package sk.awantech.stem.core.chat

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.compose.TurnSettings
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.fake.StartMode
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.QueueTaken
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StartTurnResult
import sk.awantech.stem.core.wire.StemJson

/** Records kept in memory, whose writes can be made to fail as a full disk would. */
private class FlakyRecords(private val inner: MemorySendRecordStore = MemorySendRecordStore()) :
    SendRecordStore by inner {
    var failSaves = false

    override fun save(r: SendRecord) {
        if (failSaves) throw IOException("disk full")
        inner.save(r)
    }
}

class ChatControllerTest {
    @get:Rule val folder = TemporaryFolder()

    private val server = FakeStemServer().apply {
        handle(Channels.CHATS_LIST) { chatList() }
        handle(Channels.INBOX_SET_READ) { chatList() }
        handle(Channels.CHATS_QUEUE_LIST) { JsonArray(emptyList()) }
        handle(Channels.BACKEND_INTERRUPT_TURN) { JsonNull }
        handle(Channels.SETTINGS_GET) { StemJson.json.parseToJsonElement("""{"webSearch":{"main":true}}""") }
    }
    private val records = FlakyRecords()
    private val drafts = MemoryDraftStore()
    private val log = MemoryEventLog()
    private lateinit var session: Session
    private lateinit var scope: CoroutineScope

    @After fun closeServer() = server.close()

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        scope = CoroutineScope(coroutineContext + SupervisorJob())
        session = Session(
            server.creds,
            drafts,
            records,
            MemoryChatListCache(),
            FakeClock(1_000_000),
            log,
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

    @Test fun newChatAdoptsThreadAndSendsMdx() = test {
        val chat = session.chat(null, null)
        chat.open()
        val turn = chat.send(NEW, Draft("d1", "hello"))
        assertNotNull(turn)
        val state = chat.state.first { it.threadId != null && it.pendingTurnId == null }
        assertEquals("thread-1", state.threadId)
        assertEquals("mdx", state.format)
        assertFalse(state.isPrivate)
        val input = startTurns().single()
        assertEquals("mdx", input.format)
        assertNull(input.threadId)
        assertEquals(turn, input.turnId)
    }

    @Test fun chatTakesFormatOfItsFirstSend() = test {
        val chat = ChatController(
            null, null, session.client, session.connection, session.sends, session.chats, scope, session.retract,
        ) { TurnSettings(model = null, effort = null, serviceTier = null, format = "md") }
        chat.open()
        chat.send(NEW, Draft("d1", "hello"))
        val state = chat.state.first { it.threadId != null && it.pendingTurnId == null }
        assertEquals("md", state.format)
        assertEquals("md", startTurns().single().format)
    }

    @Test fun privateFirstSendMakesPrivateChat() = test {
        val chat = session.chat(null, null)
        chat.open()
        chat.send(NEW, Draft("d1", "hello", isPrivate = true))
        val state = chat.state.first { it.threadId != null && it.pendingTurnId == null }
        assertTrue(state.isPrivate)
    }

    @Test fun olderSendResentAfterNewerKeepsItsPrivacy() = test {
        // Neither send reaches a server, and each is stopped: both wait for the user.
        server.startMode = StartMode.Status(502, "Bad gateway")
        val chat = session.chat(null, null)
        chat.open()
        suspend fun unsent(draft: Draft, count: Int): String {
            val turn = chat.send(NEW, draft)!!
            awaitRpc(Channels.BACKEND_START_TURN, count)
            chat.stop()
            session.sends.sends.map { l -> l.firstOrNull { it.turnId == turn } }.filterIsInstance<SendStatus.AskUser>().first()
            chat.busy.first { !it }
            return turn
        }
        val older = unsent(Draft("d1", "secret", isPrivate = true), 1)
        unsent(Draft("d2", "plain"), 2)
        server.startMode = StartMode.Normal
        session.sends.sendAgain(older)
        val state = chat.state.first { it.threadId != null && it.pendingTurnId == null }
        assertTrue(state.isPrivate)
    }

    @Test fun setFormatShownThenRolledBackOnFailure() = test {
        val chat = session.chat(null, null)
        chat.open()
        chat.send(NEW, Draft("d1", "hello"))
        chat.state.first { it.threadId != null && it.pendingTurnId == null }
        // The server has no handler for the call yet, so it fails.
        chat.setFormat("md")
        assertEquals("md", chat.state.value.format)
        val failed = chat.state.first { it.error != null }
        assertEquals("mdx", failed.format)

        chat.dismissError()
        server.handle(Channels.CHATS_SET_FORMAT) { server.chatList() }
        chat.setFormat("md")
        awaitRpc(Channels.CHATS_SET_FORMAT, 2)
        assertEquals(
            JsonArray(listOf(JsonPrimitive("thread-1"), JsonPrimitive("md"))),
            server.rpcs.last { it.channel == Channels.CHATS_SET_FORMAT }.args,
        )
        settledRpcs(Channels.CHATS_SET_FORMAT)
        assertEquals("md", chat.state.value.format)
        assertNull(chat.state.value.error)
    }

    @Test fun sendPassesTurnSettings() = test {
        val askedForNewChat = mutableListOf<Boolean>()
        fun controller(threadId: String?) = ChatController(
            threadId, null, session.client, session.connection, session.sends, session.chats, scope, session.retract,
        ) {
            askedForNewChat.add(it)
            TurnSettings("model-x", "high", "priority")
        }
        controller(null).send(NEW, Draft("d1", "hello"))
        controller(THREAD).send("chat:$THREAD", Draft("d2", "again"))
        awaitRpc(Channels.BACKEND_START_TURN, 2)
        assertEquals(listOf(true, false), askedForNewChat)
        startTurns().forEach {
            assertEquals(listOf("model-x", "high", "priority"), listOf(it.model, it.effort, it.serviceTier))
        }
    }

    @Test fun sessionChatSendsTheComposerChoices() = test {
        session.composer.setEffort("high")
        val chat = opened()
        chat.send("chat:$THREAD", Draft("d1", "hello"))
        awaitRpc(Channels.BACKEND_START_TURN)
        assertEquals("high", startTurns().single().effort)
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

    @Test fun sendComponentLeavesTypedDraft() = test {
        val chat = opened()
        val file = AttachedFile("f1", "a.pdf", "application/pdf", 10)
        val typed = Draft("typed", "half a thought", files = listOf(file))
        drafts.save("chat:$THREAD", typed)
        val turn = chat.sendComponent("Yes")
        assertNotNull(turn)
        assertEquals("Yes", chat.state.value.messages.single { it.id == "local-$turn" }.content)
        session.sends.sends.map { l -> l.firstOrNull { it.turnId == turn } }.filterIsInstance<SendStatus.Accepted>().first()
        assertEquals(typed, drafts.load("chat:$THREAD"))
        assertNull(drafts.load("component:$THREAD"))
        val input = startTurns().single()
        assertEquals("Yes", input.input)
        assertEquals(THREAD, input.threadId)
        assertEquals(turn, input.turnId)
    }

    @Test fun sendComponentNullWhileBusy() = test {
        val chat = opened()
        delta("turn-x", "Working", 0)
        chat.busy.first { it }
        assertNull(chat.sendComponent("Yes"))
        delay(200)
        assertEquals(0, rpcs(Channels.BACKEND_START_TURN))
    }

    @Test fun sendComponentNullOnRecordWriteFailure() = test {
        val chat = opened()
        records.failSaves = true
        assertNull(chat.sendComponent("Yes"))
        delay(200)
        assertEquals(0, rpcs(Channels.BACKEND_START_TURN))
        assertTrue(session.sends.sends.value.isEmpty())
        assertFalse(chat.busy.value)
        assertTrue(chat.state.value.messages.none { it.content == "Yes" })
    }

    @Test fun secondReplyTapResendsWaitingSend() = test {
        // No server answers the first tap, and it is stopped: it waits for the user.
        server.startMode = StartMode.Status(502, "Bad gateway")
        val chat = opened()
        val first = chat.sendComponent("Yes")!!
        awaitRpc(Channels.BACKEND_START_TURN)
        chat.stop()
        session.sends.sends.map { l -> l.firstOrNull { it.turnId == first } }.filterIsInstance<SendStatus.AskUser>().first()
        chat.busy.first { !it }
        server.startMode = StartMode.Normal
        val again = chat.sendComponent("Yes")
        assertEquals(first, again)
        session.sends.sends.map { l -> l.firstOrNull { it.turnId == first } }.filterIsInstance<SendStatus.Accepted>().first()
        assertEquals(listOf(first), startTurns().map { it.turnId }.distinct())
        assertEquals(1, server.turnsStarted(first))
        assertTrue(session.sends.sends.value.none { it is SendStatus.AskUser })
    }

    @Test fun componentSendCarriesTurnSettings() = test {
        val askedForNewChat = mutableListOf<Boolean>()
        val chat = ChatController(
            THREAD, null, session.client, session.connection, session.sends, session.chats, scope, session.retract,
        ) {
            askedForNewChat.add(it)
            TurnSettings("model-x", "high", "priority")
        }
        chat.sendComponent("Yes")
        awaitRpc(Channels.BACKEND_START_TURN)
        assertEquals(listOf(false), askedForNewChat)
        val input = startTurns().single()
        assertEquals(listOf("model-x", "high", "priority"), listOf(input.model, input.effort, input.serviceTier))
        assertNull(input.format)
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
        val chat = ChatController(THREAD, null, session.client, session.connection, sends, session.chats, scope, session.retract)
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
        assertEquals("mdx", state.format)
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

    private fun answerLearn(answer: String) =
        server.handle(Channels.SKILLS_LEARN) { StemJson.json.parseToJsonElement(answer) }

    private fun learnArgs() = server.rpcs.single { it.channel == Channels.SKILLS_LEARN }.args

    @Test fun learnPassesThreadAndFocus() = test {
        answerLearn("""{"ok":true,"slug":"deploys","saved":true,"message":"Saved"}""")
        opened().learn("deploys")
        assertEquals(JsonArray(listOf(JsonPrimitive(THREAD), JsonPrimitive("deploys"))), learnArgs())
        val entry = log.entries.single { it.event == "learn" }
        assertEquals(mapOf("threadId" to THREAD), entry.ids)
        assertTrue(entry.numbers.isEmpty())
    }

    @Test fun learnBlankFocusSendsNull() = test {
        answerLearn("""{"ok":true,"slug":"s","saved":true,"message":"Saved"}""")
        opened().learn("  ")
        assertEquals(JsonArray(listOf(JsonPrimitive(THREAD), JsonNull)), learnArgs())
    }

    @Test fun learnReturnsServerMessage() = test {
        answerLearn("""{"ok":false,"message":"Nothing worth saving"}""")
        assertEquals(LearnResult.Message("Nothing worth saving"), opened().learn(null))
    }

    // With no handler for the channel the fake server refuses the call.
    @Test fun learnErrorGivesFailed() = test {
        assertEquals(
            LearnResult.Failed(Problem.Server("Rejected local call: skills:learn")),
            opened().learn(null),
        )
        assertEquals(1, rpcs(Channels.SKILLS_LEARN))
    }

    @Test fun sessionLoadsChannelsOnSnapshot() = test {
        session.settings.first { it != null }
        assertTrue(session.settings.value!!.webSearch.main)
        assertFalse(Channels.CHATS_ENQUEUE in session.channels.value)

        server.channels = listOf(Channels.CHATS_ENQUEUE)
        server.closeStreams()
        session.channels.first { Channels.CHATS_ENQUEUE in it }
        assertTrue(Channels.CHATS_ENQUEUE in session.channels.value)

        server.channels = listOf(Channels.CHATS_LIST)
        server.emitResync()
        session.channels.first { it == setOf(Channels.CHATS_LIST) }
        assertFalse(Channels.CHATS_ENQUEUE in session.channels.value)
    }

    /** The server lists the queue's channels and the session has read them. */
    private suspend fun queueing() {
        server.channels = listOf(Channels.CHATS_ENQUEUE)
        session.connection.foreground()
        session.channels.first { Channels.CHATS_ENQUEUE in it }
    }

    private fun taken(vararg texts: String): JsonElement = StemJson.json.encodeToJsonElement(
        ListSerializer(QueueTaken.serializer()),
        texts.map { QueueTaken(it) },
    )

    private fun order(vararg channels: String): List<String> =
        server.rpcs.map { it.channel }.filter { it in channels }

    @Test fun canQueueFalseWhileChannelsUnknown() = test {
        val chat = opened()
        assertTrue(session.channels.value.isEmpty())
        assertFalse(chat.canQueue.first())
    }

    @Test fun canQueueNeedsThreadAndChannel() = test {
        assertFalse(session.chat(THREAD, null).canQueue.first())
        queueing()
        assertFalse(session.chat(null, null).canQueue.first())
        assertTrue(session.chat(THREAD, null).canQueue.first())
    }

    @Test fun queueLoadedWhileChannelsUnknown() = test {
        opened()
        assertTrue(session.channels.value.isEmpty())
        // The connection's snapshot may load it a second time.
        assertTrue(rpcs(Channels.CHATS_QUEUE_LIST) >= 1)
    }

    @Test fun stopTakesBeforeInterrupt() = test {
        server.handle(Channels.CHATS_QUEUE_TAKE) { taken() }
        queueing()
        val chat = opened()
        delta("turn-9", "Working", 0)
        chat.state.first { it.activeTurnId == "turn-9" }
        assertNull(chat.stop())
        assertEquals(
            listOf(Channels.CHATS_QUEUE_TAKE, Channels.BACKEND_INTERRUPT_TURN),
            order(Channels.CHATS_QUEUE_TAKE, Channels.BACKEND_INTERRUPT_TURN),
        )
        assertEquals(JsonArray(listOf(JsonPrimitive(THREAD))), server.rpcs.single { it.channel == Channels.CHATS_QUEUE_TAKE }.args)
    }

    @Test fun stopDuringUnconfirmedSendTakesFirst() = test {
        server.handle(Channels.CHATS_QUEUE_TAKE) { taken() }
        server.startMode = StartMode.Hang
        queueing()
        val chat = opened()
        val turn = chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        chat.stop()
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        assertEquals(
            listOf(Channels.CHATS_QUEUE_TAKE, Channels.BACKEND_INTERRUPT_TURN),
            order(Channels.CHATS_QUEUE_TAKE, Channels.BACKEND_INTERRUPT_TURN),
        )
        assertEquals(JsonPrimitive(turn), server.rpcs.single { it.channel == Channels.BACKEND_INTERRUPT_TURN }.args[0])
    }

    @Test fun stopReturnsTakenText() = test {
        server.handle(Channels.CHATS_QUEUE_TAKE) { taken("first", "second") }
        queueing()
        val chat = opened()
        delta("turn-9", "Working", 0)
        chat.state.first { it.activeTurnId == "turn-9" }
        assertEquals("first\n\nsecond", chat.stop())
    }

    @Test fun stopWithoutCanQueueMakesNoTake() = test {
        server.handle(Channels.CHATS_QUEUE_TAKE) { taken("first") }
        val chat = opened()
        delta("turn-9", "Working", 0)
        chat.state.first { it.activeTurnId == "turn-9" }
        assertNull(chat.stop())
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        assertEquals(0, rpcs(Channels.CHATS_QUEUE_TAKE))
    }

    @Test fun stopRecordWriteFailureSetsError() = test {
        server.startMode = StartMode.Hang
        val chat = opened()
        chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        records.failSaves = true
        chat.stop()
        assertEquals(Problem.NotSavedOnPhone, chat.state.value.error)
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

    /** The server lists the call that takes a turn out of a chat, and the session has read that. */
    private suspend fun retracting() {
        server.handle(Channels.CHATS_ROLLBACK_TO_TURN) { JsonNull }
        server.handle(Channels.CHATS_DELETE) { server.chatList() }
        server.channels = listOf(Channels.CHATS_ROLLBACK_TO_TURN)
        session.connection.foreground()
        session.channels.first { Channels.CHATS_ROLLBACK_TO_TURN in it }
    }

    /** Holds the answer to the interrupt, so that a retraction stays under way until released. */
    private fun holdInterrupt(): CountDownLatch {
        val latch = CountDownLatch(1)
        server.handle(Channels.BACKEND_INTERRUPT_TURN) {
            latch.await()
            JsonNull
        }
        return latch
    }

    @Test fun canRetractNeedsChannelAndLocalMessage() = test {
        server.startMode = StartMode.Hang
        val chat = opened()
        chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        assertFalse(chat.canRetract.value)
        retracting()
        chat.canRetract.first { it }

        // A turn started on another device: its message is not on this phone.
        val other = opened("thread-b")
        delta("turn-x", "Working", 0, thread = "thread-b")
        other.busy.first { it }
        assertFalse(other.canRetract.value)
    }

    @Test fun retractingMakesBusy() = test {
        server.startMode = StartMode.Hang
        retracting()
        val release = holdInterrupt()
        val chat = opened()
        chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        assertTrue(chat.canRetract.value)

        chat.retract("chat:$THREAD", NEW)

        // Before the send has been ended, and after it, while the server is asked.
        assertTrue(chat.busy.value)
        assertTrue(chat.retracting.value)
        assertFalse(chat.canRetract.value)
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        assertTrue(chat.busy.value)
        assertTrue(chat.retracting.value)
        assertFalse(chat.canRetract.value)
        val returned = session.chat(THREAD, null)
        assertTrue(returned.busy.value)
        assertTrue(returned.retracting.value)

        release.countDown()
        chat.retracting.first { !it }
        chat.busy.first { !it }
    }

    @Test fun retractingNewChatStaysBusyOnceItsSendIsEnded() = test {
        server.startMode = StartMode.Hang
        retracting()
        val release = holdInterrupt()
        val chat = session.chat(null, null)
        chat.open()
        chat.send(NEW, Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)

        chat.retract(NEW, NEW)
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)

        assertTrue(session.sends.sends.value.isEmpty())
        assertTrue(chat.busy.value)
        assertTrue(chat.retracting.value)
        release.countDown()
        chat.retracting.first { !it }
    }

    // The second controller is built before the retraction has ended the open send.
    @Test fun newChatLockMatchesAnOpenSendsTurnId() = test {
        server.startMode = StartMode.Hang
        retracting()
        val chat = session.chat(null, null)
        chat.open()
        chat.send(NEW, Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)

        chat.retract(NEW, NEW)
        val returned = session.chat(null, null)

        assertTrue(returned.retracting.value)
        assertTrue(returned.busy.value)
    }

    @Test fun canRetractWhileSendIsChecked() = test {
        server.startMode = StartMode.Status(502, "Bad gateway")
        retracting()
        val chat = opened()
        val turn = chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        session.sends.sends.first { l -> l.any { it.turnId == turn && it is SendStatus.Checking } }
        assertTrue(chat.canRetract.value)
    }

    @Test fun retractTargetsTheSameTurnAsStop() = test {
        server.startMode = StartMode.Hang
        retracting()
        val chat = opened()
        val turn = chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        delta("turn-9", "Working", 0)
        chat.state.first { it.activeTurnId == "turn-9" }

        chat.retract("chat:$THREAD", NEW)

        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        assertEquals(JsonPrimitive(turn), server.rpcs.single { it.channel == Channels.BACKEND_INTERRUPT_TURN }.args[0])
    }

    @Test fun retractLooksForANewChatAmongThoseMadeSinceTheSend() = test {
        var listed = listOf("old")
        server.handle(Channels.CHATS_LIST) {
            val chats = listed.map { ChatSummary(it, "Chat", createdAt = 1.0, updatedAt = 1.0) }
            StemJson.json.encodeToJsonElement(ChatListResult.serializer(), ChatListResult(chats, null, InboxState()))
        }
        server.startMode = StartMode.Hang
        retracting()
        session.chats.reload()
        val chat = session.chat(null, null)
        chat.open()
        chat.send(NEW, Draft("d1", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        // The list now names the chat the send made, which the chats listed now would rule out.
        listed = listOf("old", "thread-1")
        session.chats.reload()

        val outcome = async(start = CoroutineStart.UNDISPATCHED) { chat.retractOutcomes.first() }
        chat.retract(NEW, NEW)

        assertTrue(outcome.await() is RetractOutcome.Deleted)
        assertEquals(JsonPrimitive("thread-1"), server.rpcs.single { it.channel == Channels.CHATS_DELETE }.args[0])
        assertEquals("hello", drafts.load(NEW)?.text)
    }

    /** A new chat whose first send is not answered. */
    private suspend fun unanswered(folderId: String? = null, isPrivate: Boolean = false): ChatController {
        server.startMode = StartMode.Hang
        retracting()
        val chat = session.chat(null, folderId)
        chat.open()
        chat.send(NEW, Draft("d1", "hello", isPrivate = isPrivate))!!
        awaitRpc(Channels.BACKEND_START_TURN)
        return chat
    }

    @Test fun retractRequestKeepsAnUnknownListOfTheSendUnknown() = test {
        val chat = unanswered()
        records.save(records.all().single().copy(knownThreadIds = null))
        // Loaded since the send, and naming the chat the send made.
        session.chats.reload()
        assertTrue(session.chats.listedByServer)

        assertNull(chat.retractRequest(NEW, NEW)!!.knownThreadIds)
    }

    @Test fun retractRequestOfAPrivateNewChatIsPrivate() = test {
        val chat = unanswered(isPrivate = true)
        assertTrue(chat.retractRequest(NEW, NEW)!!.isPrivate)
    }

    @Test fun retractRequestOfANewChatNamesItsFolder() = test {
        val chat = unanswered(folderId = "f1")
        assertEquals("f1", chat.retractRequest(NEW, NEW)!!.folderId)
    }

    @Test fun retractRequestNamesTheFolderTheListHasForTheChat() = test {
        server.handle(Channels.CHATS_LIST) {
            val chats = listOf(
                ChatSummary(THREAD, "Chat", folderId = "f2", createdAt = 1.0, updatedAt = 1.0),
                ChatSummary("thread-b", "Chat", createdAt = 1.0, updatedAt = 1.0),
            )
            StemJson.json.encodeToJsonElement(ChatListResult.serializer(), ChatListResult(chats, null, InboxState()))
        }
        server.startMode = StartMode.Hang
        retracting()
        session.chats.reload()
        // Opened from folder "f1": the list says where each chat is now, the top level included.
        for ((thread, folder) in listOf(THREAD to "f2", "thread-b" to null)) {
            val chat = session.chat(thread, "f1")
            chat.open()
            chat.send("chat:$thread", Draft("d-$thread", "hello"))!!
            assertEquals(folder, chat.retractRequest("chat:$thread", NEW)!!.folderId)
        }
    }

    @Test fun retractOutcomesLeavesOutOtherChats() = test {
        server.startMode = StartMode.Hang
        retracting()
        val chat = opened()
        val other = opened("thread-b")
        chat.send("chat:$THREAD", Draft("d1", "hello"))!!
        other.send("chat:thread-b", Draft("d2", "hello"))!!
        awaitRpc(Channels.BACKEND_START_TURN, 2)
        val seen = mutableListOf<RetractOutcome>()
        val collecting = launch(start = CoroutineStart.UNDISPATCHED) { chat.retractOutcomes.collect { seen.add(it) } }

        val others = async(start = CoroutineStart.UNDISPATCHED) { other.retractOutcomes.first() }
        other.retract("chat:thread-b", NEW)
        assertEquals("thread-b", others.await().key)
        chat.retract("chat:$THREAD", NEW)
        while (seen.none { it.key == THREAD }) delay(5)

        assertEquals(listOf(THREAD), seen.map { it.key })
        collecting.cancel()
    }

    private companion object {
        const val THREAD = "thread-a"
        const val NEW = "chat:new"
    }
}
