package sk.awantech.stem.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.StartTurnResult

class HistoryMergeTest {
    private val old = ChatMessage(id = "old", role = "user", content = "Earlier question")
    private val phone = ChatMessage(id = "phone", role = "user", content = "Sent from the phone", turnId = "remote")
    private val loaded = ChatState(threadId = "t", messages = listOf(old))

    private fun history(vararg messages: ChatMessage) = ChatHistory(threadId = "t", title = "Chat", messages = messages.toList())

    private fun loaded(generation: Long, vararg messages: ChatMessage) =
        ChatInput.HistoryLoaded(generation, history(*messages))

    @Test
    fun historyMarksRepliesHydrated() {
        val answer = ChatMessage(id = "a", role = "assistant", content = "Saved")
        val s = loaded.after(loaded(1, old, answer))
        assertEquals(listOf(false, true), s.messages.map { it.hydrated })
        assertEquals(1L, s.appliedHistory)
    }

    @Test
    fun keepsLocalSendAndStreamingAnswerDuringRead() {
        val local = ChatMessage(
            id = "local-lt", role = "user", content = "A new local question",
            turnId = "lt", runtimeTurnId = "lt", optimistic = true,
        )
        val answer = ChatMessage(id = "assistant-lt", role = "assistant", content = "Streaming", turnId = "lt", runtimeTurnId = "lt")
        val state = loaded.copy(messages = listOf(old, local, answer), running = true, activeTurnId = "lt")
        val (s, _) = state.feed(loaded(1, old, phone), liveTurns = mapOf("t" to "lt"))
        // What history lacks goes back after the message it followed.
        assertEquals(listOf(old, local, answer, phone), s.messages)
        assertTrue(s.running)
        assertEquals("lt", s.activeTurnId)
    }

    @Test
    fun olderResponseAfterNewerIsIgnored() {
        val newer = loaded.after(loaded(2, old, phone))
        val (s, effects) = newer.feed(loaded(1, old))
        assertEquals(newer, s)
        assertEquals(emptyList<ChatEffect>(), effects)
        assertEquals(listOf(old, phone), s.messages)
    }

    @Test
    fun olderFailureAfterNewerIsIgnored() {
        val newer = loaded.after(loaded(2, old, phone))
        assertEquals(newer, newer.after(ChatInput.HistoryFailed(1, Problem.Unreachable("offline"))))
    }

    @Test
    fun keepsRejectedLocalSends() {
        val failed = ChatMessage(id = "failed", role = "user", content = "Unsent", sendFailed = true)
        val s = loaded.copy(messages = listOf(old, failed)).after(loaded(1, old, phone))
        assertEquals(listOf(old, failed, phone), s.messages)
        assertEquals(true, s.messages[1].sendFailed)
    }

    @Test
    fun networkFailureKeepsMessages() {
        val shown = loaded.copy(messages = listOf(old, phone))
        val s = shown.after(ChatInput.HistoryFailed(1, Problem.Unreachable("offline")))
        assertEquals(listOf(old, phone), s.messages)
        assertEquals(Problem.Unreachable("offline"), s.error)
        // The next good load clears it.
        assertNull(s.after(loaded(2, old, phone)).error)
    }

    @Test
    fun longerLiveReplyBeatsHistory() {
        val user = ChatMessage(id = "u", role = "user", content = "Q", runtimeTurnId = "t1")
        val live = ChatMessage(id = "assistant-t1", role = "assistant", content = "Hello world so far", runtimeTurnId = "t1")
        val state = loaded.copy(messages = listOf(user, live), running = true, activeTurnId = "t1")
        val saved = ChatMessage(id = "assistant-t1", role = "assistant", content = "Hello", runtimeTurnId = "t1")
        val longer = state.feed(loaded(1, user, saved), liveTurns = mapOf("t" to "t1")).first
        assertEquals(listOf(user, live), longer.messages)

        val savedMore = saved.copy(content = "Hello world so far, and more")
        val shorter = state.feed(loaded(1, user, savedMore), liveTurns = mapOf("t" to "t1")).first
        assertEquals("Hello world so far, and more", shorter.messages[1].content)
        assertTrue(shorter.messages[1].hydrated)
    }

    @Test
    fun localOnlyMessageSurvivesReload() {
        val sent = loaded.after(
            ChatInput.LocalSend("p1", "remember I like tea"),
            ChatInput.SendAccepted("p1", StartTurnResult(handled = true, assistantMessage = "I'll remember that.")),
        )
        val saved = ChatMessage(id = "entry-2", role = "user", content = "remember I like tea", runtimeTurnId = "p1")
        val once = sent.after(loaded(1, old, saved))
        assertEquals(listOf("old", "entry-2", "assistant-p1"), once.messages.map { it.id })
        assertTrue(once.messages.last().localOnly)
        // Still there on the next reload, where history has a newer message after it.
        val later = ChatMessage(id = "entry-3", role = "user", content = "next")
        val twice = once.after(loaded(2, old, saved, later))
        assertEquals(listOf("old", "entry-2", "assistant-p1", "entry-3"), twice.messages.map { it.id })
    }

    @Test
    fun optimisticMatchedByRuntimeTurnId() {
        val sending = loaded.after(ChatInput.LocalSend("t1", "hi"))
        val saved = ChatMessage(id = "u4", role = "user", content = "hi (edited by server)", turnId = "entry-4", runtimeTurnId = "t1")
        val s = sending.after(loaded(1, old, saved))
        assertEquals(listOf(old, saved), s.messages)
        assertFalse(s.messages.any { it.id == "local-t1" })
    }

    @Test
    fun emptyTextOptimisticWithFilesMatchesOnlyByTurnId() {
        val sending = loaded.after(ChatInput.LocalSend("t1", "", listOf("a.pdf")))
        val local = sending.messages.last()
        val other = ChatMessage(id = "e1", role = "user", content = "", runtimeTurnId = "other")
        assertEquals(listOf(old, local, other), sending.after(loaded(1, old, other)).messages)

        val saved = ChatMessage(id = "e2", role = "user", content = "", runtimeTurnId = "t1")
        assertEquals(listOf(old, other, saved), sending.after(loaded(1, old, other, saved)).messages)
    }

    @Test
    fun loadSettlesATurnTheServerNoLongerRuns() {
        val stale = loaded.copy(running = true, activeTurnId = "gone")
        assertFalse(stale.feed(loaded(1, old), liveTurns = emptyMap(), live = true).first.running)
        // Offline, the list of live turns can't be trusted.
        assertTrue(stale.feed(loaded(1, old), liveTurns = emptyMap(), live = false).first.running)
        assertTrue(stale.feed(loaded(1, old), liveTurns = mapOf("t" to "gone"), live = true).first.running)
    }
}
