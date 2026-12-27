package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.compose.TurnSettings
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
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
import sk.awantech.stem.core.wire.StemJson
import java.io.IOException

class ChatRetractTest {
    private val server = FakeStemServer()
    private val memory = MemoryDraftStore()
    private var drafts: DraftStore = memory
    private val records = MemorySendRecordStore()
    private val log = MemoryEventLog()
    private val inputs = mutableListOf<ChatInput>()
    private var returns = 0

    /** What each `chats:queueTake` answers, in order; then nothing. */
    private val queued = ArrayDeque<String>()

    private lateinit var scope: CoroutineScope
    private lateinit var client: StemClient
    private lateinit var sends: SendManager
    private lateinit var retract: ChatRetract

    @After fun close() = server.close()

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        scope = CoroutineScope(coroutineContext + SupervisorJob())
        client = StemClient(server.creds)
        val connection = Connection(server.creds, scope)
        sends = SendManager(client, connection, records, drafts, FakeClock(1_000_000), log, scope)
        val chats = ChatListStore(client, connection, MemoryChatListCache(), "fake-device", scope)
        retract = ChatRetract(client, sends, chats, drafts, log, scope) { returns++ }
        try {
            withTimeout(20_000) { block() }
        } finally {
            scope.cancel()
        }
    }

    // The server

    private fun user(turn: String, entry: String?, text: String = "msg", steered: Boolean? = null, id: String = "u-$turn") =
        ChatMessage(id, "user", text, turnId = entry, runtimeTurnId = turn, steered = steered)

    private fun answer(turn: String, entry: String?) =
        ChatMessage("a-$turn", "assistant", "reply", turnId = entry, runtimeTurnId = turn)

    private val first = user("t1", "entry-1")
    private val second = user("t2", "entry-2")

    private fun history(vararg messages: ChatMessage, complete: Boolean? = null) =
        server.handle(Channels.CHATS_HISTORY) {
            val id = it.first().jsonPrimitive.content
            StemJson.json.encodeToJsonElement(ChatHistory.serializer(), ChatHistory(id, "Chat", messages.toList(), complete))
        }

    private fun ok(vararg channels: String) = channels.forEach { server.handle(it) { JsonNull } }

    private fun serveQueue() = server.handle(Channels.CHATS_QUEUE_TAKE) {
        val taken = listOfNotNull(queued.removeFirstOrNull()).map { QueueTaken(it) }
        StemJson.json.encodeToJsonElement(ListSerializer(QueueTaken.serializer()), taken)
    }

    private fun everythingWorks() {
        serveQueue()
        ok(Channels.BACKEND_INTERRUPT_TURN, Channels.CHATS_ROLLBACK_TO_TURN, Channels.CHATS_DELETE)
    }

    private fun calls() = server.rpcs.map { it.channel }.filter { it != Channels.CHATS_LIST }

    private fun args(channel: String) =
        server.rpcs.filter { it.channel == channel }.map { rpc -> rpc.args.map { it.jsonPrimitive.content } }

    // The request

    private fun request(
        turn: String = "t2",
        threadId: String? = "a",
        text: String = "msg",
        isPrivate: Boolean = false,
        folderId: String? = null,
        chatKey: String = threadId?.let { "chat:$it" } ?: NEW,
        queueThread: String? = threadId,
        knownThreadIds: Set<String>? = emptySet(),
    ) = RetractRequest(
        threadId, turn, text, isPrivate, folderId, chatKey, NEW, knownThreadIds,
        ChatQueueActions(
            client, inputs::add, threadId = { queueThread }, loadQueue = {},
            turnSettings = { TurnSettings.NONE }, uploader = null, files = null, log = log,
        ),
        inputs::add,
    )

    private suspend fun CoroutineScope.run(request: RetractRequest): RetractOutcome {
        val outcome = async(start = CoroutineStart.UNDISPATCHED) { retract.outcomes.first() }
        retract.retract(request)
        return outcome.await()
    }

    private fun text(key: String) = memory.load(key)?.text

    private fun type(key: String, text: String, isPrivate: Boolean = false, personaId: String? = null) =
        memory.save(key, Draft("d-$key", text, isPrivate = isPrivate, personaId = personaId))

    private fun failures() = inputs.filterIsInstance<ChatInput.Failed>()

    private fun retractions() = inputs.filterIsInstance<ChatInput.TurnRetracted>().map { it.runtimeTurnId }

    private fun open(turn: String, threadId: String?, draftKey: String) = records.save(
        SendRecord(
            turnId = turn,
            input = StartTurnInput("msg", threadId, turn),
            draftKey = draftKey,
            draftId = "sent",
            firstAttemptMs = 1_000_000,
            knownThreadIds = emptyList<String>().takeIf { threadId == null },
            serverUrl = server.url,
        ),
    )

    private fun listChats(vararg ids: String) = server.handle(Channels.CHATS_LIST) {
        val chats = ids.map { ChatSummary(it, "Chat", createdAt = 1.0, updatedAt = 1.0) }
        StemJson.json.encodeToJsonElement(ChatListResult.serializer(), ChatListResult(chats, null, InboxState()))
    }

    // Tests

    @Test
    fun secondTurnRollsBack() = test {
        everythingWorks()
        history(first, second)
        type("chat:a", "typed")
        queued.add("queued")

        val outcome = run(request())

        assertEquals(RetractOutcome.RolledBack("a"), outcome)
        assertEquals(
            listOf(
                Channels.CHATS_QUEUE_TAKE,
                Channels.BACKEND_INTERRUPT_TURN,
                Channels.CHATS_HISTORY,
                Channels.CHATS_ROLLBACK_TO_TURN,
                Channels.CHATS_HISTORY,
                Channels.CHATS_QUEUE_TAKE,
            ),
            calls(),
        )
        assertEquals(listOf(listOf("t2")), args(Channels.BACKEND_INTERRUPT_TURN))
        assertEquals(listOf(listOf("a", "entry-2")), args(Channels.CHATS_ROLLBACK_TO_TURN))
        assertEquals("msg\ntyped\n\nqueued", text("chat:a"))
        assertNull(text(NEW))
        assertEquals("t2", memory.load("chat:a")?.restoredFromTurnId)
        assertEquals(listOf("t2"), retractions())
        assertTrue(returns > 0)
    }

    @Test
    fun onlyTurnDeletesIntoNewChatDraft() = test {
        everythingWorks()
        history(first, answer("t1", "entry-1"))
        type(NEW, "old", personaId = "p1")

        val outcome = run(request(turn = "t1", isPrivate = true, folderId = "f1"))

        assertEquals(RetractOutcome.Deleted("a", "f1"), outcome)
        assertEquals(listOf(listOf("a")), args(Channels.CHATS_DELETE))
        assertTrue(args(Channels.CHATS_ROLLBACK_TO_TURN).isEmpty())
        val draft = memory.load(NEW)!!
        assertEquals("msg\nold", draft.text)
        assertTrue(draft.isPrivate)
        assertEquals("p1", draft.personaId)
        assertEquals("t1", draft.restoredFromTurnId)
        assertNull(memory.load("chat:a"))
        assertEquals(listOf("t1"), retractions())
    }

    @Test
    fun noRowKeepsServerAndRestoresText() = test {
        everythingWorks()
        history(user("t0", "entry-0", "earlier"))

        val outcome = run(request())

        assertEquals(RetractOutcome.Kept("a"), outcome)
        assertTrue(args(Channels.CHATS_DELETE).isEmpty())
        assertTrue(args(Channels.CHATS_ROLLBACK_TO_TURN).isEmpty())
        assertEquals("msg", text("chat:a"))
    }

    @Test
    fun keptRaisesNoError() = test {
        everythingWorks()
        history(user("t0", "entry-0", "earlier"))

        run(request())

        assertTrue(failures().isEmpty())
    }

    @Test
    fun steeredIsNotATurn() = test {
        everythingWorks()
        history(first, user("t1", "entry-9", "also", steered = true, id = "s"))

        assertEquals(RetractOutcome.Deleted("a", null), run(request(turn = "t1")))
    }

    @Test
    fun incompleteSavedTurnRollsBack() = test {
        everythingWorks()
        history(first, complete = false)

        assertEquals(RetractOutcome.RolledBack("a"), run(request(turn = "t1")))
        assertTrue(args(Channels.CHATS_DELETE).isEmpty())
    }

    @Test
    fun incompleteLiveFirstTurnDeletes() = test {
        everythingWorks()
        history(user("t1", null), complete = false)

        assertEquals(RetractOutcome.Deleted("a", null), run(request(turn = "t1")))
        assertTrue(args(Channels.CHATS_ROLLBACK_TO_TURN).isEmpty())
    }

    @Test
    fun rollbackUsesRuntimeIdWhenNoDurable() = test {
        everythingWorks()
        history(first, user("t2", null), complete = true)

        run(request())

        assertEquals(listOf(listOf("a", "t2")), args(Channels.CHATS_ROLLBACK_TO_TURN))
    }

    @Test
    fun failedInterruptStops() = test {
        serveQueue()
        history(first, second)
        queued.add("queued")

        val outcome = run(request())

        assertTrue(outcome is RetractOutcome.Failed)
        assertTrue(args(Channels.CHATS_HISTORY).isEmpty())
        assertEquals("msg\n\nqueued", text("chat:a"))
        assertEquals(1, failures().size)
    }

    @Test
    fun failedHistoryStops() = test {
        everythingWorks()
        // The server answers history by itself; this answer cannot be read.
        ok(Channels.CHATS_HISTORY)

        val outcome = run(request())

        assertTrue(outcome is RetractOutcome.Failed)
        assertTrue(args(Channels.CHATS_ROLLBACK_TO_TURN).isEmpty())
        assertTrue(args(Channels.CHATS_DELETE).isEmpty())
        assertEquals("msg", text("chat:a"))
    }

    @Test
    fun failedRollbackKeepsText() = test {
        serveQueue()
        ok(Channels.BACKEND_INTERRUPT_TURN)
        history(first, second)

        val outcome = run(request())

        assertTrue(outcome is RetractOutcome.Failed)
        assertEquals("msg", text("chat:a"))
        assertTrue(retractions().isEmpty())
    }

    @Test
    fun failedDeleteKeepsText() = test {
        serveQueue()
        ok(Channels.BACKEND_INTERRUPT_TURN)
        history(first)

        val outcome = run(request(turn = "t1"))

        assertTrue(outcome is RetractOutcome.Failed)
        assertEquals("msg", text(NEW))
        assertTrue(retractions().isEmpty())
    }

    @Test
    fun textIsStoredBeforeTheReplyIsStopped() = test {
        everythingWorks()
        history(first, second)
        queued.add("queued")
        var atInterrupt: String? = null
        server.handle(Channels.BACKEND_INTERRUPT_TURN) {
            atInterrupt = text("chat:a")
            JsonNull
        }

        run(request())

        assertEquals("msg\n\nqueued", atInterrupt)
    }

    @Test
    fun refusedDraftWriteLeavesTheReplyRunning() {
        drafts = object : DraftStore by memory {
            override fun save(key: String, draft: Draft) = throw IOException("full")
        }
        test {
            everythingWorks()
            history(first, second)

            val outcome = run(request())

            assertEquals(RetractOutcome.Failed("a", Problem.NotSavedOnPhone), outcome)
            assertTrue(args(Channels.BACKEND_INTERRUPT_TURN).isEmpty())
        }
    }

    @Test
    fun refusedDraftWriteStopsBeforeServerChange() {
        drafts = object : DraftStore by memory {
            override fun save(key: String, draft: Draft) = throw IOException("full")
        }
        test {
            everythingWorks()
            history(first, second)

            val outcome = run(request())

            assertEquals(RetractOutcome.Failed("a", Problem.NotSavedOnPhone), outcome)
            assertTrue(args(Channels.CHATS_ROLLBACK_TO_TURN).isEmpty())
            assertTrue(args(Channels.CHATS_DELETE).isEmpty())
        }
    }

    /** Ends an open send and checks that a restart does not send it again. */
    private suspend fun CoroutineScope.assertNotSentAgain() {
        val connection = Connection(server.creds, scope)
        val again = SendManager(client, connection, records, drafts, FakeClock(1_000_000), log, scope)
        connection.start()
        connection.status.first { it == ConnectionStatus.Live }
        again.start()
        delay(300)
        assertTrue(args(Channels.BACKEND_START_TURN).isEmpty())
        assertTrue(again.sends.value.isEmpty())
    }

    @Test
    fun unconfirmedSendGoesThroughEdit() = test {
        everythingWorks()
        history(first, second)
        open("t2", "a", "chat:a")
        sends.start()

        run(request())

        assertTrue(sends.sends.value.none { it.turnId == "t2" })
        assertTrue(records.all().isEmpty())
        assertEquals("msg", text("chat:a"))
        assertNotSentAgain()
    }

    @Test
    fun unconfirmedNewChatFoundDeletesKeepsTextOnce() = test {
        everythingWorks()
        history(first)
        listChats("a")
        open("t1", null, NEW)
        type(NEW, "typed")
        queued.add("queued")

        val outcome = run(request(turn = "t1", threadId = null, queueThread = "a"))

        assertEquals(RetractOutcome.Deleted("t1", null), outcome)
        assertEquals(listOf(listOf("a")), args(Channels.CHATS_DELETE))
        assertEquals("msg\ntyped\n\nqueued", text(NEW))
    }

    @Test
    fun unconfirmedFirstTurnWithThreadKeepsOrder() = test {
        everythingWorks()
        history(first)
        open("t1", null, NEW)
        type("chat:a", "typed")
        queued.add("queued")

        val outcome = run(request(turn = "t1"))

        assertEquals(RetractOutcome.Deleted("a", null), outcome)
        assertEquals("msg\ntyped\n\nqueued", text(NEW))
        assertNull(memory.load("chat:a"))
    }

    @Test
    fun rollbackLeavesTheOtherNewChatDraftAsItWas() = test {
        everythingWorks()
        history(first, second)
        open("t1", null, NEW)
        type(NEW, "another chat")
        val other = memory.load(NEW)

        val outcome = run(request(turn = "t1"))

        assertEquals(RetractOutcome.RolledBack("a"), outcome)
        assertEquals("msg", text("chat:a"))
        assertEquals(other, memory.load(NEW))
    }

    @Test
    fun deletePutsTheMessageOnceBeforeTheOtherNewChatDraft() = test {
        everythingWorks()
        history(first)
        open("t1", null, NEW)
        type(NEW, "another chat")
        type("chat:a", "typed")

        val outcome = run(request(turn = "t1"))

        assertEquals(RetractOutcome.Deleted("a", null), outcome)
        assertEquals("msg\ntyped\nanother chat", text(NEW))
        assertNull(memory.load("chat:a"))
    }

    @Test
    fun secondTakeTextIsAdded() = test {
        everythingWorks()
        history(first, second)
        queued.add("queued")
        queued.add("late")

        run(request())

        assertEquals("msg\n\nqueued\n\nlate", text("chat:a"))
    }

    @Test
    fun lookupFailureKeepsText() = test {
        everythingWorks()

        val outcome = run(request(turn = "t1", threadId = null))

        assertTrue(outcome is RetractOutcome.Failed)
        assertEquals("msg", text(NEW))
        assertTrue(args(Channels.CHATS_DELETE).isEmpty())
        assertTrue(args(Channels.CHATS_ROLLBACK_TO_TURN).isEmpty())
    }

    @Test
    fun unconfirmedNewChatWithNoThreadKeeps() = test {
        everythingWorks()
        listChats()

        val outcome = run(request(turn = "t1", threadId = null))

        assertEquals(RetractOutcome.Kept("t1"), outcome)
        assertEquals("msg", text(NEW))
    }

    @Test
    fun newChatWithoutAKnownListReadsTheNewestFive() = test {
        everythingWorks()
        history()
        server.handle(Channels.CHATS_LIST) {
            val chats = (1..7).map { ChatSummary("c$it", "Chat", createdAt = 1.0, updatedAt = it.toDouble()) }
            StemJson.json.encodeToJsonElement(ChatListResult.serializer(), ChatListResult(chats, null, InboxState()))
        }

        run(request(turn = "t1", threadId = null, knownThreadIds = null))

        assertEquals(listOf("c7", "c6", "c5", "c4", "c3"), args(Channels.CHATS_HISTORY).map { it.single() })
    }

    @Test
    fun appendedFileTextIsRemoved() = test {
        everythingWorks()
        history(first, second)

        run(request(text = "hello\n\nAttached file: a.txt\n```\nsecret\n```"))

        assertEquals("hello", text("chat:a"))
    }

    @Test
    fun secondRequestWhileRunningIsIgnored() = test {
        everythingWorks()
        history(first, second)
        val outcome = async(start = CoroutineStart.UNDISPATCHED) { retract.outcomes.first() }

        retract.retract(request())
        retract.retract(request())
        assertEquals(setOf("a"), retract.retracting.value)
        outcome.await()
        delay(300)

        assertEquals(1, args(Channels.BACKEND_INTERRUPT_TURN).size)
        assertEquals(1, args(Channels.CHATS_ROLLBACK_TO_TURN).size)
        assertTrue(retract.retracting.value.isEmpty())
    }

    @Test
    fun twoChatsRetractIndependently() = test {
        everythingWorks()
        history(first, second)
        val outcomes = async(start = CoroutineStart.UNDISPATCHED) { retract.outcomes.take(2).toList() }

        retract.retract(request())
        retract.retract(request(threadId = "b"))
        assertEquals(setOf("a", "b"), retract.retracting.value)

        assertEquals(
            setOf(RetractOutcome.RolledBack("a"), RetractOutcome.RolledBack("b")),
            outcomes.await().toSet(),
        )
        assertTrue(retract.retracting.value.isEmpty())
        assertEquals("msg", text("chat:a"))
        assertEquals("msg", text("chat:b"))
    }

    @Test
    fun replyEndedBeforeInterruptStillRollsBack() = test {
        everythingWorks()
        history(first, second, answer("t2", "entry-2"), complete = true)

        assertEquals(RetractOutcome.RolledBack("a"), run(request()))
        assertEquals("msg", text("chat:a"))
    }

    @Test
    fun logCarriesNoText() = test {
        everythingWorks()
        history(first, second)
        type("chat:a", "private words")
        queued.add("queued words")

        run(request(text = "the message"))

        val end = log.entries.single { it.event == "retract.end" }
        assertEquals(setOf("threadId", "turnId", "branch", "result"), end.ids.keys)
        val values = log.entries.flatMap { it.ids.values }
        assertFalse(values.any { "the message" in it || "words" in it })
    }

    private companion object {
        const val NEW = "chat:new"
    }
}
