package sk.awantech.stem.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.ChatQueueChanged
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.StemJson

class ChatQueueTest {
    // Decoding

    @Test
    fun queueChangedDecodes() {
        val text = """
        {"threadId":"t1","items":[
          {"id":"q1","threadId":"t1","text":"also this","createdAt":1764150000000,"state":"queued","canSteer":true,"deviceId":"d"},
          {"id":"q2","threadId":"t1","text":"","attachments":[{"kind":"image","name":"a.png"}],"createdAt":1764150000001,"state":"steering","canSteer":false}
        ]}
        """
        val c = StemJson.json.decodeFromString(ChatQueueChanged.serializer(), text)
        assertEquals(listOf("q1", "q2"), c.items.map { it.id })
        assertFalse(c.items[0].steering)
        assertTrue(c.items[1].steering)
        assertEquals("a.png", c.items[1].attachments?.first()?.name)
        assertNull(c.sent)
    }

    @Test
    fun queueChangedWithSent() {
        val text = """{"threadId":"t1","items":[],"sent":{"turnId":"turn-9","text":"a\n\nb","ids":["q1","q2"]}}"""
        val c = StemJson.json.decodeFromString(ChatQueueChanged.serializer(), text)
        assertEquals("turn-9", c.sent?.turnId)
        assertEquals(listOf("q1", "q2"), c.sent?.ids)
    }

    @Test
    fun steeredHistoryMessage() {
        val m = StemJson.json.decodeFromString(
            ChatMessage.serializer(),
            """{"id":"u2","role":"user","content":"stop that","steered":true}""",
        )
        assertEquals(true, m.steered)
    }

    // State

    private fun reply(text: String, turn: String = "t") =
        ChatMessage(id = "assistant-$turn", role = "assistant", content = text, turnId = turn, runtimeTurnId = turn)

    @Test
    fun steerSplitsTheReply() {
        val before = listOf(ChatMessage(id = "u1", role = "user", content = "hi"), reply("Working on"))
        val (messages, splitAt) = ChatReducer.steer(before, "t", "s1", "use metric")
        assertEquals(10, splitAt)
        assertEquals(listOf("u1", "assistant-t~s1", "steer-s1"), messages.map { it.id })
        assertEquals(true, messages.last().steered)
        assertEquals("use metric", messages.last().content)
        // The rest of the turn streams into a fresh assistant-t under it.
        assertFalse(messages.any { it.id == "assistant-t" })
    }

    @Test
    fun steerReplayIsIgnored() {
        val once = ChatReducer.steer(listOf(reply("x")), "t", "s1", "y").first
        val twice = ChatReducer.steer(once, "t", "s1", "y")
        assertEquals(once, twice.first)
        assertNull(twice.second)
    }

    @Test
    fun steerBeforeAnyReplyText() {
        val (messages, splitAt) =
            ChatReducer.steer(listOf(ChatMessage(id = "u1", role = "user", content = "hi")), "t", "s1", "y")
        assertNull(splitAt)
        assertEquals(listOf("u1", "steer-s1"), messages.map { it.id })
    }

    @Test
    fun completedTextAfterSplit() {
        assertEquals("Done, in metric.", ChatReducer.afterSplit("Working on\n\nDone, in metric.", 10))
        assertEquals("whole", ChatReducer.afterSplit("whole", null))
        assertEquals("", ChatReducer.afterSplit("short", 10))
    }

    @Test
    fun queueSentAddsOneBubble() {
        val sent = ChatQueueChanged.Sent(turnId = "turn-9", text = "a\n\nb", ids = listOf("q1"), attachments = null)
        val once = ChatReducer.queueSent(listOf(reply("done")), sent)
        assertEquals("local-turn-9", once.last().id)
        assertTrue(once.last().optimistic)
        assertEquals(once.size, ChatReducer.queueSent(once, sent).size)
    }

    // Through the reducer

    private fun queueChanged(payload: String) =
        ChatInput.Event(StreamEvent.Push(Channels.CHATS_QUEUE_CHANGED, json(payload)))

    private val item = """{"id":"q1","threadId":"t1","text":"also this","createdAt":1,"state":"queued","canSteer":true}"""

    @Test
    fun queueChangedReplacesTheQueue() {
        val s = ChatState(threadId = "t1").after(queueChanged("""{"threadId":"t1","items":[$item]}"""))
        assertEquals(listOf("q1"), s.queue.map { it.id })
        val other = ChatState(threadId = "t1").after(queueChanged("""{"threadId":"t2","items":[$item]}"""))
        assertTrue(other.queue.isEmpty())
    }

    @Test
    fun failedQueueStartRemovesBubble() {
        val sent = ChatState(threadId = "t1").after(
            queueChanged("""{"threadId":"t1","items":[],"sent":{"turnId":"turn-9","text":"also this","ids":["q1"]}}"""),
        )
        assertEquals(listOf("local-turn-9"), sent.messages.map { it.id })
        assertEquals(setOf("turn-9"), sent.foreignTurns)
        assertEquals(mapOf("q1" to "turn-9"), sent.queueSentTurn)

        val back = sent.after(queueChanged("""{"threadId":"t1","items":[$item]}"""))
        assertTrue(back.messages.isEmpty())
        assertEquals(listOf("q1"), back.queue.map { it.id })
        assertTrue(back.queueSentTurn.isEmpty())
    }
}
