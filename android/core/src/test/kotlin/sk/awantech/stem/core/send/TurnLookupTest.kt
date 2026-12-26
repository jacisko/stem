package sk.awantech.stem.core.send

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.idText

class TurnLookupTest {
    private val fake = FakeStemServer()
    private val lookup = TurnLookup(StemClient(fake.creds))

    @After fun stop() = fake.close()

    /** Serves [threads] as the history of each chat. */
    private fun serve(threads: Map<String, List<ChatMessage>>) {
        fake.handle(Channels.CHATS_HISTORY) { args ->
            val id = args.first().idText()
            encode(ChatHistory(id, id, threads[id].orEmpty()))
        }
        fake.handle(Channels.CHATS_LIST) {
            // Listed oldest first, so that the lookup has to sort.
            val chats = threads.keys.mapIndexed { i, id -> ChatSummary(id, id, createdAt = 1.0, updatedAt = 100.0 + i) }
            StemJson.json.encodeToJsonElement(ChatListResult.serializer(), ChatListResult(chats, null, InboxState()))
        }
    }

    private fun encode(h: ChatHistory): JsonElement = StemJson.json.encodeToJsonElement(ChatHistory.serializer(), h)

    private fun user(runtimeTurnId: String) =
        ChatMessage("u-$runtimeTurnId", "user", "hello", turnId = "entry-$runtimeTurnId", runtimeTurnId = runtimeTurnId)

    private fun reply(runtimeTurnId: String, content: String) =
        ChatMessage("a-$runtimeTurnId", "assistant", content, turnId = "entry-$runtimeTurnId", runtimeTurnId = runtimeTurnId)

    private fun historyReads(): List<String> =
        fake.rpcs.filter { it.channel == Channels.CHATS_HISTORY }.map { it.args.first().idText() }

    private fun find(
        turnId: String,
        threadId: String?,
        knownThreadIds: List<String>? = null,
        liveTurns: Map<String, String> = emptyMap(),
        readHistory: Boolean = true,
    ) = runBlocking { lookup.find(turnId, threadId, knownThreadIds, liveTurns, readHistory) }

    @Test fun matchesRuntimeTurnIdNotTurnId() {
        serve(
            mapOf(
                "a" to listOf(
                    ChatMessage("u1", "user", "hello", turnId = "t1", runtimeTurnId = "other"),
                    ChatMessage("r1", "assistant", "hi", turnId = "t1", runtimeTurnId = "other"),
                ),
            ),
        )
        assertEquals(Lookup.NotFound, find("t1", "a"))
    }

    @Test fun runningFromLiveTurns() {
        assertEquals(Lookup.Running("a"), find("t1", "a", liveTurns = mapOf("a" to "t1")))
        assertEquals(Lookup.Running("b"), find("t1", null, liveTurns = mapOf("a" to "t0", "b" to "t1")))
        assertTrue(fake.rpcs.isEmpty())
    }

    @Test fun repliedNeedsNonBlankAnswer() {
        serve(mapOf("a" to listOf(user("t1"), reply("t1", "Done."))))
        assertEquals(Lookup.Replied("a"), find("t1", "a"))
        serve(mapOf("a" to listOf(user("t1"), reply("t1", "  \n"))))
        assertEquals(Lookup.ReceivedNoReply("a"), find("t1", "a"))
    }

    @Test fun receivedNoReply() {
        serve(mapOf("a" to listOf(user("t0"), reply("t0", "Earlier."), user("t1"))))
        assertEquals(Lookup.ReceivedNoReply("a"), find("t1", "a"))
    }

    @Test fun newChatReadsOnlyUnknownThreads() {
        serve(mapOf("a" to listOf(user("t1")), "b" to emptyList(), "c" to emptyList()))
        assertEquals(Lookup.NotFound, find("t1", null, knownThreadIds = listOf("a")))
        assertEquals(listOf("c", "b"), historyReads())
    }

    @Test fun newChatWithoutKnownListReadsFiveNewest() {
        val threads = (1..7).associate { "c$it" to emptyList<ChatMessage>() } + ("c8" to listOf(user("t1")))
        serve(threads)
        assertEquals(Lookup.ReceivedNoReply("c8"), find("t1", null, knownThreadIds = null))
        assertEquals(listOf("c8"), historyReads())

        // c0 is the oldest of nine, so it is past the five newest and never read.
        serve(mapOf("c0" to listOf(user("t1"))) + (1..8).associate { "c$it" to emptyList() })
        assertEquals(Lookup.NotFound, find("t1", null, knownThreadIds = null))
        assertEquals(listOf("c8", "c8", "c7", "c6", "c5", "c4"), historyReads())
    }

    @Test fun liveOnlyMakesNoRpc() {
        serve(mapOf("a" to listOf(user("t1"), reply("t1", "Done."))))
        assertEquals(Lookup.NotFound, find("t1", "a", readHistory = false))
        assertEquals(Lookup.NotFound, find("t1", null, readHistory = false))
        assertTrue(fake.rpcs.isEmpty())
    }
}
