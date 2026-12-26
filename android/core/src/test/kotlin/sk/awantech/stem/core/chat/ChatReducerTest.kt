package sk.awantech.stem.core.chat

import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.wire.TurnNotice
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.LiveTurnInfo
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.SourceRef
import sk.awantech.stem.core.wire.StartTurnResult
import sk.awantech.stem.core.wire.StemJson

/** Builders shared by the chat tests. */
internal fun json(text: String): JsonElement = StemJson.json.parseToJsonElement(text)

internal fun backend(method: String, params: String): ChatInput =
    ChatInput.Event(StreamEvent.Push(Channels.BACKEND_EVENT, json("""{"method":"$method","params":$params}""")))

internal fun ChatState.feed(input: ChatInput, liveTurns: Map<String, String> = emptyMap(), live: Boolean = true) =
    ChatReducer.reduce(this, input, liveTurns, live)

internal fun ChatState.after(vararg inputs: ChatInput): ChatState =
    inputs.fold(this) { s, i -> s.feed(i).first }

class ChatReducerTest {
    private fun msg(content: String, offset: Int = 0) =
        ChatMessage(id = "assistant-t", role = "assistant", content = content, streamOffset = offset)

    private fun delta(text: String, turn: String = "turn1", offset: Int? = null, thread: String = "t1") =
        backend(
            "item/agentMessage/delta",
            """{"threadId":"$thread","turnId":"$turn","itemId":"$turn","delta":${json("\"$text\"")}""" +
                (offset?.let { ""","offset":$it""" } ?: "") + "}",
        )

    private val open = ChatState(threadId = "t1")

    private fun row(id: String, state: String = "queued") =
        QueuedChatMessage(id = id, threadId = "t1", text = "text $id", createdAt = 0.0, state = state, canSteer = true)

    private val queued = open.copy(queue = listOf(row("q1"), row("q2")))

    @Test
    fun queueRowSteeringMarksRow() {
        val s = queued.after(ChatInput.QueueRowSteering("q2"))
        assertEquals(listOf("queued", "steering"), s.queue.map { it.state })
        assertEquals(queued.queue, queued.after(ChatInput.QueueRowSteering("gone")).queue)
    }

    @Test
    fun queueRowEditedReplacesText() {
        val s = queued.after(ChatInput.QueueRowEdited("q1", "new words"))
        assertEquals(listOf("new words", "text q2"), s.queue.map { it.text })
        assertEquals(queued.queue, queued.after(ChatInput.QueueRowEdited("gone", "new words")).queue)
    }

    @Test
    fun queueRowRemovedDropsRow() {
        val s = queued.after(ChatInput.QueueRowRemoved("q1"))
        assertEquals(listOf("q2"), s.queue.map { it.id })
        assertEquals(queued.queue, queued.after(ChatInput.QueueRowRemoved("gone")).queue)
    }

    @Test
    fun queueRowsTakenKeepsSteeringRows() {
        val s = open.copy(queue = listOf(row("q1"), row("q2", "steering"), row("q3")))
            .after(ChatInput.QueueRowsTaken)
        assertEquals(listOf("q2"), s.queue.map { it.id })
    }

    @Test
    fun failedSetsError() {
        val s = queued.after(ChatInput.Failed(Problem.SteerRefused))
        assertEquals(Problem.SteerRefused, s.error)
        assertEquals(queued.queue, s.queue)
    }

    @Test
    fun localSendWithFilesSetsAttachments() {
        val s = open.after(ChatInput.LocalSend("p1", "", listOf("b.pdf", "a.jpg")))
        val attachments = s.messages.single().attachments.orEmpty()
        assertEquals(listOf("file", "file"), attachments.map { it.kind })
        assertEquals(listOf("b.pdf", "a.jpg"), attachments.map { it.name })
    }

    // Text offsets

    @Test
    fun appendsInOrder() {
        assertEquals("Hello", ChatReducer.fold(msg("Hel"), "lo", 3))
    }

    @Test
    fun replayedDeltaIsIgnored() {
        assertEquals("Hello", ChatReducer.fold(msg("Hello"), "lo", 3))
    }

    @Test
    fun utf16Offsets() {
        // The emoji is two UTF-16 units; the server counts in those.
        assertEquals("🙂ab", ChatReducer.fold(msg("🙂a"), "b", 3))
    }

    @Test
    fun noOffsetAppends() {
        assertEquals("ab", ChatReducer.fold(msg("a"), "b", null))
    }

    @Test
    fun hydratedIgnoresDeltas() {
        assertEquals("saved", ChatReducer.fold(msg("saved").copy(hydrated = true), "x", 5))
    }

    @Test
    fun emojiOffsetsCountUtf16Units() {
        val s = open.after(
            delta("a😀", offset = 0),
            // A replay that starts inside the surrogate pair.
            delta("😀b", offset = 1),
            delta("b", offset = 3),
        )
        assertEquals(listOf("a😀b"), s.messages.map { it.content })
    }

    // Stream events

    @Test
    fun createsAndAppendsStreamedDeltas() {
        val s = open.after(delta("Hel"), delta("lo"))
        assertEquals(1, s.messages.size)
        val m = s.messages[0]
        assertEquals("assistant-turn1", m.id)
        assertEquals("assistant", m.role)
        assertEquals("Hello", m.content)
        assertTrue(s.running)
        assertEquals("turn1", s.activeTurnId)
    }

    @Test
    fun completedAgentTextIsAuthoritative() {
        val s = open.after(
            delta("draft"),
            backend("item/completed", """{"threadId":"t1","turnId":"turn1","item":{"type":"agentMessage","id":"turn1","text":"final"}}"""),
        )
        assertEquals("final", s.messages.single().content)
        assertFalse(s.messages.single().hydrated)
    }

    @Test
    fun activityLabelBeforeText() {
        val thinking = open.after(
            backend("item/started", """{"threadId":"t1","turnId":"turn1","item":{"type":"reasoning","id":"r1"}}"""),
        )
        assertEquals(ActivityLabel.Thinking, thinking.activityLabel)
        val searching = open.after(
            backend("item/started", """{"threadId":"t1","turnId":"turn1","item":{"type":"webSearch","id":"tool1"}}"""),
        )
        assertEquals(ActivityLabel.Step(searching.activities.single()), searching.activityLabel)
        assertTrue(searching.running)
        assertEquals("turn1", searching.activeTurnId)
    }

    @Test
    fun reasoningStartMarksRunning() {
        val s = open.after(
            backend("item/started", """{"threadId":"t1","turnId":"turn1","item":{"type":"reasoning","id":"r1"}}"""),
        )
        assertTrue(s.running)
        assertEquals("turn1", s.activeTurnId)
        assertTrue(s.messages.isEmpty())
    }

    @Test
    fun completedFailedAbortedSettle() {
        val running = open.copy(
            running = true,
            activeTurnId = "turn1",
            activityLabel = ActivityLabel.Thinking,
            activities = listOf(ActivityItem(id = "c1", kind = "tool", type = "commandExecution", status = "running")),
        )
        for (method in listOf("turn/completed", "turn/failed", "turn/aborted")) {
            val s = running.after(backend(method, """{"threadId":"t1","turn":{"id":"turn1","status":"x"}}"""))
            assertFalse(method, s.running)
            assertNull(method, s.activityLabel)
            assertTrue(method, s.activities.isEmpty())
            assertNull(method, s.activeTurnId)
        }
    }

    @Test
    fun failedTurnAddsSystemBubble() {
        val running = open.copy(running = true, activeTurnId = "turn1")
        val failed = running.after(backend("turn/failed", """{"threadId":"t1","turn":{"id":"turn1"},"error":"boom"}"""))
        val bubble = failed.messages.last()
        assertEquals("system-turn1", bubble.id)
        assertEquals("system", bubble.role)
        assertEquals(TurnNotice.Failed("boom"), bubble.notice)

        val generic = running.after(backend("turn/failed", """{"threadId":"t1","turn":{"id":"turn1"}}"""))
        assertEquals(TurnNotice.Failed(null), generic.messages.last().notice)

        val completed = running.after(backend("turn/completed", """{"threadId":"t1","turn":{"id":"turn1"}}"""))
        assertTrue(completed.messages.isEmpty())
    }

    @Test
    fun abortedTurnAddsSystemBubble() {
        val user = ChatMessage(id = "u1", role = "user", content = "Question", turnId = "turn1")
        val partial = ChatMessage(id = "assistant-turn1", role = "assistant", content = "Partial", turnId = "turn1")
        val running = open.copy(running = true, activeTurnId = "turn1", messages = listOf(user, partial))
        val aborted = backend("turn/aborted", """{"threadId":"t1","turn":{"id":"turn1"}}""")
        val s = running.after(aborted)
        assertEquals(
            ChatMessage(
                id = "system-turn1",
                role = "system",
                content = "",
                turnId = "turn1",
                notice = TurnNotice.Interrupted,
            ),
            s.messages.last(),
        )
        assertEquals(listOf(user, partial), s.messages.dropLast(1))
        // A repeated event replaces the bubble instead of adding another.
        assertEquals(s.messages, s.after(aborted).messages)
    }

    @Test
    fun turnEndMarksReadAndReloadsForeignTurns() {
        val user = ChatMessage(id = "u1", role = "user", content = "Q", runtimeTurnId = "turn1")
        val ours = open.copy(running = true, activeTurnId = "turn1", messages = listOf(user))
        val end = backend("turn/completed", """{"threadId":"t1","turnId":"turn1"}""")
        assertEquals(listOf(ChatEffect.MarkRead("t1")), ours.feed(end).second)
        val foreign = open.copy(running = true, activeTurnId = "turn1")
        assertEquals(listOf(ChatEffect.MarkRead("t1"), ChatEffect.ReloadHistory), foreign.feed(end).second)
    }

    @Test
    fun processExitSettles() {
        val running = open.copy(running = true, activeTurnId = "turn1", activityLabel = ActivityLabel.Thinking)
        val s = running.after(ChatInput.Event(StreamEvent.Push(Channels.BACKEND_EVENT, json("""{"method":"process/exit","params":{}}"""))))
        assertFalse(s.running)
        assertNull(s.activityLabel)
        assertNull(s.activeTurnId)
        val named = running.after(backend("process/exit", """{"threadId":"t1"}"""))
        assertFalse(named.running)
    }

    @Test
    fun processExitForOtherThreadIgnored() {
        val running = open.copy(running = true, activeTurnId = "turn1")
        assertEquals(running, running.after(backend("process/exit", """{"threadId":"other"}""")))
    }

    @Test
    fun repeatedItemStartedDedupes() {
        val started = backend(
            "item/started",
            """{"threadId":"t1","turnId":"turn1","item":{"type":"webSearch","id":"ws1","name":"web_search","detail":"weather"}}""",
        )
        val s = open.after(started, started)
        assertEquals(1, s.activities.size)
        assertEquals("webSearch", s.activities[0].kind)
        assertEquals(ActivityLabel.Step(s.activities[0]), s.activityLabel)
    }

    @Test
    fun sourcesAttachToReply() {
        val s = open.after(
            delta("Hi"),
            backend("turn/sources", """{"threadId":"t1","turnId":"turn1","sources":[{"url":"https://example.com","title":"Example"}]}"""),
        )
        assertEquals(listOf(SourceRef("https://example.com", "Example")), s.messages[0].sources)
    }

    @Test
    fun harnessProgressUpdatesByIdThenType() {
        val started = open.after(
            backend(
                "item/started",
                """{"threadId":"t1","turnId":"turn1","item":{"type":"codingAgent","id":"call-1","name":"coding_agent","detail":"claude"}}""",
            ),
        )
        val byId = started.after(
            backend("harness/progress", """{"threadId":"t1","itemId":"call-1","detail":"claude: editing src/foo.ts · 3 tool calls"}"""),
        )
        assertEquals("claude: editing src/foo.ts · 3 tool calls", byId.activities[0].detail)
        assertEquals(ActivityLabel.Step(byId.activities[0]), byId.activityLabel)
        // Without an itemId the update lands on the running codingAgent row.
        val byType = byId.after(backend("harness/progress", """{"threadId":"t1","detail":"claude: working · $0.10"}"""))
        assertEquals("claude: working · $0.10", byType.activities[0].detail)
        // An update for a row that is gone changes nothing.
        assertEquals(open, open.after(backend("harness/progress", """{"threadId":"t1","itemId":"call-1","detail":"late"}""")))
    }

    @Test
    fun foreignTurnTriggersOneReload() {
        val (first, effects) = open.feed(delta("Hi", turn = "remote"))
        assertEquals(listOf(ChatEffect.ReloadHistory), effects)
        assertEquals(setOf("remote"), first.foreignTurns)
        assertEquals(emptyList<ChatEffect>(), first.feed(delta(" there", turn = "remote")).second)
    }

    @Test
    fun ownTurnDoesNotReload() {
        val user = ChatMessage(id = "u1", role = "user", content = "Q", runtimeTurnId = "turn1")
        assertEquals(emptyList<ChatEffect>(), open.copy(messages = listOf(user)).feed(delta("Hi")).second)
    }

    @Test
    fun snapshotWithoutOurThreadSettles() {
        val running = open.copy(running = true, activeTurnId = "turn1", activityLabel = ActivityLabel.Thinking)
        val (s, effects) = running.feed(ChatInput.Event(StreamEvent.Snapshot(listOf(LiveTurnInfo("other", "x")), emptyList())))
        assertFalse(s.running)
        assertNull(s.activeTurnId)
        assertEquals(listOf(ChatEffect.ReloadHistory, ChatEffect.LoadQueue), effects)
    }

    @Test
    fun snapshotWithOurThreadMarksRunning() {
        val s = open.after(ChatInput.Event(StreamEvent.Snapshot(listOf(LiveTurnInfo("t1", "turn7")), emptyList())))
        assertTrue(s.running)
        assertEquals("turn7", s.activeTurnId)
    }

    @Test
    fun snapshotKeepsAPendingSend() {
        val sending = ChatState(threadId = "t1").after(ChatInput.LocalSend("p1", "hi"))
        val s = sending.after(ChatInput.Event(StreamEvent.Snapshot(emptyList(), emptyList())))
        assertTrue(s.running)
        assertEquals("p1", s.pendingTurnId)
    }

    @Test
    fun newChatLearnsThreadFromFirstEvent() {
        val sending = ChatState(threadId = null).after(ChatInput.LocalSend("p1", "hi"))
        assertEquals("p1", sending.pendingTurnId)
        assertEquals(ActivityLabel.Sending, sending.activityLabel)
        // An event for some other turn does not name this chat.
        assertNull(sending.after(delta("x", turn = "other", thread = "t9")).threadId)
        val s = sending.after(delta("Hello", turn = "p1", thread = "t9"))
        assertEquals("t9", s.threadId)
        assertEquals(listOf("local-p1", "assistant-p1"), s.messages.map { it.id })
    }

    @Test
    fun newChatLearnsThreadFromSendAccepted() {
        val sending = ChatState(threadId = null).after(ChatInput.LocalSend("p1", "hi"))
        val (s, effects) = sending.feed(ChatInput.SendAccepted("p1", StartTurnResult(threadId = "t9", turnId = "p1")))
        assertEquals("t9", s.threadId)
        assertNull(s.pendingTurnId)
        assertNull(s.activityLabel)
        assertTrue(s.running)
        assertEquals(listOf(ChatEffect.ReloadHistory), effects)
    }

    @Test
    fun sendAcceptedFollowsTheServersTurn() {
        val sending = open.after(ChatInput.LocalSend("p1", "hi"))
        val s = sending.after(ChatInput.SendAccepted("p1", StartTurnResult(threadId = "t1", turnId = "real")))
        assertEquals("real", s.activeTurnId)
    }

    @Test
    fun rememberAnswerStaysLocal() {
        val sending = open.after(ChatInput.LocalSend("p1", "remember I like tea"))
        val s = sending.after(
            ChatInput.SendAccepted("p1", StartTurnResult(handled = true, assistantMessage = "I'll remember that.")),
        )
        val replies = s.messages.filter { it.role == "assistant" }
        assertEquals(1, replies.size)
        assertEquals("assistant-p1", replies[0].id)
        assertEquals("I'll remember that.", replies[0].content)
        assertTrue(replies[0].localOnly)
        assertFalse(s.running)
        assertNull(s.pendingTurnId)
    }

    @Test
    fun canceledMarksSendFailed() {
        val sending = open.after(ChatInput.LocalSend("p1", "hi"))
        val s = sending.after(ChatInput.SendAccepted("p1", StartTurnResult(threadId = "t1", canceled = true)))
        assertEquals(true, s.messages.single { it.id == "local-p1" }.sendFailed)
        assertFalse(s.running)
        assertNull(s.activeTurnId)
    }

    @Test
    fun sendRemovedTakesTheBubbleBack() {
        val sending = open.after(ChatInput.LocalSend("p1", "hi"))
        val s = sending.after(ChatInput.SendRemoved("p1"))
        assertTrue(s.messages.isEmpty())
        assertFalse(s.running)
        assertNull(s.pendingTurnId)
    }
}
