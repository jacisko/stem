package sk.awantech.stem.core.fake

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StartTurnResult
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.TurnAttachment
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

class FakeStemServerTest {
    private val server = FakeStemServer()
    private val client = StemClient(server.creds)

    @After fun stop() = server.close()

    private suspend fun start(turnId: String = "t1", threadId: String? = null): StartTurnResult {
        val input = StartTurnInput("hello", threadId = threadId, turnId = turnId)
        val args = listOf(StemJson.json.encodeToJsonElement(StartTurnInput.serializer(), input))
        return client.call(Channels.BACKEND_START_TURN, args, StartTurnResult.serializer())
    }

    private suspend fun history(threadId: String): ChatHistory =
        client.call(Channels.CHATS_HISTORY, listOf(JsonPrimitive(threadId)), ChatHistory.serializer())

    @Test fun repeatedStartRunsOnce() = runBlocking {
        val first = start()
        assertEquals("thread-1", first.threadId)
        assertEquals(first, start())
        assertEquals(1, server.turnsStarted("t1"))
        val asked = history("thread-1").messages.single()
        assertEquals("entry-1", asked.turnId)
        assertEquals("t1", asked.runtimeTurnId)
        assertEquals(mapOf("thread-1" to "t1"), server.liveTurns)
    }

    @Test fun droppedAnswerStillStartsTheTurn() = runBlocking {
        server.startMode = StartMode.DropAnswer
        assertThrows(StemFailure.Unknown::class.java) { runBlocking { start() } }
        assertEquals(1, server.turnsStarted("t1"))
    }

    @Test fun gatewayStatusStartsNothing() = runBlocking {
        server.startMode = StartMode.Status(502, "bad gateway")
        assertThrows(StemFailure.Unknown::class.java) { runBlocking { start() } }
        assertEquals(0, server.turnsStarted("t1"))
    }

    @Test fun hangingStartAnswersWhenReleased() = runBlocking {
        server.startMode = StartMode.Hang
        val answer = async(Dispatchers.IO) { start() }
        withTimeout(5_000) { while (server.turnsStarted("t1") == 0) kotlinx.coroutines.delay(10) }
        assertFalse(answer.isCompleted)
        server.releaseHang()
        assertEquals("t1", answer.await().turnId)
    }

    @Test fun finishedTurnKeepsItsReply() = runBlocking {
        start()
        server.finishTurn("t1", "hi")
        assertEquals(listOf("hello", "hi"), history("thread-1").messages.map { it.content })
        assertEquals(emptyMap<String, String>(), server.liveTurns)
    }

    @Test fun restartForgetsTheTurnId() = runBlocking {
        start()
        server.restart(keepTurns = true)
        assertEquals(emptyMap<String, String>(), server.liveTurns)
        assertEquals(1, history("thread-1").messages.size)
        start(threadId = "thread-1")
        assertEquals(2, server.turnsStarted("t1"))
    }

    @Test fun restartWithoutTurnsLosesOnlyThoseSinceTheLastOne() = runBlocking {
        start("old")
        server.restart(keepTurns = true)
        start("new", threadId = "thread-1")
        server.restart(keepTurns = false)
        assertEquals(listOf("old"), history("thread-1").messages.map { it.runtimeTurnId })
    }

    @Test fun startRecordsWhetherEachHandleWasKnown() = runBlocking {
        val file = File.createTempFile("upload", ".txt").apply {
            deleteOnExit()
            writeText("words")
        }
        val old = client.upload(file, "old.txt", "text/plain").handle
        server.expireHandles()
        val fresh = client.upload(file, "new.txt", "text/plain").handle
        val input = StartTurnInput(
            "hello",
            turnId = "t1",
            attachments = listOf(TurnAttachment("old.txt", path = old), TurnAttachment("new.txt", path = fresh)),
        )
        val args = listOf(StemJson.json.encodeToJsonElement(StartTurnInput.serializer(), input))
        client.run(Channels.BACKEND_START_TURN, args)
        assertEquals(listOf(old to false, fresh to true), server.handlesStarted("t1"))
        assertArrayEquals("words".toByteArray(), server.uploadedBytes(fresh))
        assertEquals(2, server.uploadCount())
    }

    @Test fun pairingCodeWorksOnce() = runBlocking {
        server.allowPairCode("ABCD-EFGH")
        assertEquals(server.creds, StemClient.pair(server.url, "abcd-efgh"))
        assertThrows(StemFailure.Refused::class.java) { runBlocking { StemClient.pair(server.url, "abcd-efgh") } }
        Unit
    }
}
