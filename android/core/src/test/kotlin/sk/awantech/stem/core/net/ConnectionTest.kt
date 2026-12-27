package sk.awantech.stem.core.net

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.StemJson
import java.io.IOException
import java.time.Duration
import java.util.concurrent.TimeUnit

class ConnectionTest {
    /** Scripted answers, for exact statuses and bookmarks. */
    private val scripted = MockWebServer().apply { start() }
    private val fake = FakeStemServer()

    @After fun stop() {
        fake.close()
        scripted.close()
    }

    private class Pause(val millis: Long, val status: ConnectionStatus)

    /** A connection whose every wait between attempts holds until the test takes it from [pauses]. */
    private class Harness(scope: CoroutineScope, creds: Credentials, http: OkHttpClient) {
        val pauses = Channel<Pause>()
        val connection: Connection = Connection(creds, scope, http) { millis ->
            pauses.send(Pause(millis, status()))
        }

        private fun status(): ConnectionStatus = connection.status.value
    }

    private fun test(block: suspend CoroutineScope.() -> Unit) = runBlocking {
        val connections = CoroutineScope(coroutineContext + SupervisorJob())
        try {
            withTimeout(20_000) { connections.block() }
        } finally {
            connections.cancel()
        }
    }

    private fun CoroutineScope.scripted(http: OkHttpClient = HttpClients.events()) =
        Harness(this, Credentials(scripted.url("/").toString().trimEnd('/'), "dev", "test-token"), http)

    private fun CoroutineScope.faked(http: OkHttpClient = HttpClients.events()) = Harness(this, fake.creds, http)

    private fun answer(code: Int, body: String = "") = scripted.enqueue(MockResponse(code = code, body = body))

    private fun stream(vararg blocks: String) = answer(200, blocks.joinToString("") { "$it\n\n" })

    // Off the test thread, which is also the one the connection runs on.
    private suspend fun request() = withContext(Dispatchers.IO) {
        checkNotNull(scripted.takeRequest(5, TimeUnit.SECONDS))
    }

    private val snapshot = "event: snapshot\ndata: {\"liveTurns\":[],\"execApprovals\":[]}"

    private fun push(id: String, channel: String = "chats:changed", payload: String = "null") =
        "id: $id\ndata: {\"channel\":\"$channel\",\"payload\":$payload}"

    private fun backend(method: String, params: String) =
        push("e1.1", Channels.BACKEND_EVENT, """{"method":"$method","params":$params}""")

    private fun json(text: String): JsonElement = StemJson.json.parseToJsonElement(text)

    private fun CoroutineScope.record(connection: Connection): Channel<StreamEvent> {
        val seen = Channel<StreamEvent>(Channel.UNLIMITED)
        launch(start = CoroutineStart.UNDISPATCHED) { connection.events.collect { seen.send(it) } }
        return seen
    }

    @Test fun theLogNamesWhatHappensToTheStreamAndNothingItCarries() = test {
        stream(snapshot, "id: e1.1\ndata: {secret words")
        answer(401)
        val log = MemoryEventLog()
        val connection = Connection(
            Credentials(scripted.url("/").toString().trimEnd('/'), "dev", "test-token"),
            this,
            log = log,
            pause = {},
        )
        connection.start()
        connection.status.first { it == ConnectionStatus.Unauthorized }

        assertEquals(
            listOf("stream.live", "stream.unreadable", "stream.ended", "stream.unauthorized"),
            log.entries.map { it.event },
        )
        assertTrue(log.entries.all { it.ids.isEmpty() })
        assertEquals(mapOf("chars" to "{secret words".length.toLong()), log.entries[1].numbers)
    }

    @Test fun snapshotMakesItLive() = test {
        fake.liveTurns = mapOf("a" to "t1")
        val harness = faked()
        val events = record(harness.connection)
        assertEquals(ConnectionStatus.Connecting, harness.connection.status.value)
        harness.connection.start()
        val first = events.receive() as StreamEvent.Snapshot
        assertEquals("a", first.liveTurns.single().threadId)
        assertEquals(ConnectionStatus.Live, harness.connection.status.value)
        assertEquals(mapOf("a" to "t1"), harness.connection.liveTurns.value)
    }

    @Test fun eventsRequestCarriesTheToken() = test {
        stream(snapshot)
        scripted().connection.start()
        val request = request()
        assertEquals("/events", request.url.encodedPath)
        assertEquals("Bearer test-token", request.headers["Authorization"])
        assertEquals("text/event-stream", request.headers["Accept"])
        assertNull(request.headers["Last-Event-ID"])
    }

    @Test fun pushIsPublished() = test {
        val harness = faked()
        val events = record(harness.connection)
        harness.connection.start()
        events.receive()
        fake.emit("chats:changed", json("""{"n":1}"""))
        assertEquals(StreamEvent.Push("chats:changed", json("""{"n":1}""")), events.receive())
    }

    @Test fun bookmarkSentOnReconnect() = test {
        stream(snapshot, push("e1.3"))
        stream(snapshot)
        val harness = scripted()
        harness.connection.start()
        request()
        harness.pauses.receive()
        assertEquals("e1.3", request().headers["Last-Event-ID"])
    }

    @Test fun bookmarkOnlyAfterHandled() = test {
        stream(snapshot, push("e1.1"), push("e1.2"))
        stream(snapshot)
        val harness = scripted()
        val taken = Channel<StreamEvent>(Channel.UNLIMITED)
        // Takes the first push and never comes back for the second.
        launch(start = CoroutineStart.UNDISPATCHED) {
            harness.connection.events.collect {
                taken.send(it)
                if (it is StreamEvent.Push) awaitCancellation()
            }
        }
        harness.connection.start()
        request()
        taken.receive()
        taken.receive()
        delay(200)
        harness.connection.foreground()
        assertEquals("e1.1", request().headers["Last-Event-ID"])
    }

    @Test fun resyncSetsHeadAsBookmark() = test {
        stream(snapshot, "event: resync\ndata: {\"head\":\"e2.9\"}")
        stream(snapshot)
        val harness = scripted()
        val events = record(harness.connection)
        harness.connection.start()
        request()
        harness.pauses.receive()
        assertEquals("e2.9", request().headers["Last-Event-ID"])
        events.receive()
        assertEquals(StreamEvent.Resync, events.receive())
    }

    @Test fun unauthorizedStopsLoop() = test {
        answer(401)
        stream(snapshot)
        val harness = scripted()
        harness.connection.start()
        harness.connection.status.first { it == ConnectionStatus.Unauthorized }
        delay(300)
        assertEquals(1, scripted.requestCount)
        assertNull(harness.pauses.tryReceive().getOrNull())
    }

    @Test fun offlineFromThirdFailure() = test {
        repeat(3) { answer(500) }
        val harness = scripted()
        harness.connection.start()
        assertEquals(ConnectionStatus.Connecting, harness.pauses.receive().status)
        assertEquals(ConnectionStatus.Connecting, harness.pauses.receive().status)
        assertEquals(ConnectionStatus.Offline, harness.pauses.receive().status)
    }

    @Test fun noteReachableReconnectsOnlyWhenOffline() = test {
        repeat(3) { answer(500) }
        stream(snapshot)
        val harness = scripted()
        harness.connection.start()
        harness.pauses.receive()
        harness.connection.noteReachable()
        harness.pauses.receive()
        delay(200)
        assertEquals(ConnectionStatus.Offline, harness.connection.status.value)
        assertEquals(3, scripted.requestCount)
        // The wait is never taken, so only the reconnect can make the fourth request.
        harness.connection.noteReachable()
        harness.connection.snapshots.first { it == 1L }
    }

    @Test fun inBackgroundNothingOpensTheStream() = test {
        stream(snapshot)
        val harness = scripted()
        harness.connection.background()
        harness.connection.start()
        harness.connection.refresh()
        harness.connection.noteReachable()
        delay(300)
        assertEquals(0, scripted.requestCount)
        harness.connection.foreground()
        harness.connection.snapshots.first { it == 1L }
    }

    @Test fun refreshAfterForegroundReconnects() = test {
        val harness = faked()
        harness.connection.start()
        harness.connection.snapshots.first { it == 1L }
        harness.connection.background()
        // Nothing is live any more, so nothing may be resent on the strength of the old snapshot.
        assertEquals(ConnectionStatus.Connecting, harness.connection.status.value)
        harness.connection.refresh()
        delay(300)
        assertEquals(1L, harness.connection.snapshots.value)
        harness.connection.foreground()
        harness.connection.snapshots.first { it == 2L }
        harness.connection.refresh()
        harness.connection.snapshots.first { it == 3L }
    }

    @Test fun noteReachableWaitsForForegroundWhenLeftOffline() = test {
        repeat(3) { answer(500) }
        stream(snapshot)
        val harness = scripted()
        harness.connection.start()
        harness.pauses.receive()
        harness.pauses.receive()
        // The third wait is left untaken, so the loop is held in it.
        harness.connection.status.first { it == ConnectionStatus.Offline }
        harness.connection.background()
        harness.connection.noteReachable()
        delay(300)
        assertEquals(3, scripted.requestCount)
        harness.connection.foreground()
        harness.connection.snapshots.first { it == 1L }
    }

    @Test fun reconnectDelaysDouble() = test {
        repeat(8) { answer(500) }
        val harness = scripted()
        harness.connection.start()
        val waits = List(8) { harness.pauses.receive().millis }
        assertEquals(listOf(250L, 500L, 1000L, 2000L, 4000L, 8000L, 10000L, 10000L), waits)
    }

    @Test fun snapshotResetsDelay() = test {
        answer(500)
        answer(500)
        stream(snapshot)
        val harness = scripted()
        harness.connection.start()
        assertEquals(250L, harness.pauses.receive().millis)
        assertEquals(500L, harness.pauses.receive().millis)
        assertEquals(250L, harness.pauses.receive().millis)
    }

    @Test fun silenceReconnects() = test {
        val harness = faked(HttpClients.events(silenceMs = 200))
        harness.connection.start()
        harness.pauses.receive()
        harness.connection.snapshots.first { it == 2L }
    }

    @Test fun snapshotsCountUp() = test {
        val harness = faked()
        assertEquals(0L, harness.connection.snapshots.value)
        harness.connection.start()
        harness.connection.snapshots.first { it == 1L }
        fake.closeStreams()
        harness.pauses.receive()
        harness.connection.snapshots.first { it == 2L }
    }

    @Test fun stopClosesTheStream() = test {
        val ended = CompletableDeferred<Unit>()
        // No read timeout: only cancelling the call can end a read on a silent stream.
        val http = OkHttpClient.Builder()
            .readTimeout(Duration.ZERO)
            // Reports the end of the body; the dispatcher forgets a synchronous call at its headers.
            .eventListener(object : EventListener() {
                override fun callEnd(call: Call) {
                    ended.complete(Unit)
                }

                override fun callFailed(call: Call, ioe: IOException) {
                    ended.complete(Unit)
                }
            })
            .build()
        val harness = faked(http)
        harness.connection.start()
        harness.connection.snapshots.first { it == 1L }
        harness.connection.stop()
        withTimeout(2_000) { ended.await() }
        assertNull(harness.pauses.tryReceive().getOrNull())
    }

    @Test fun processExitWithoutThreadClearsAll() = liveTurnsAfter(
        backend("process/exit", "{}"),
        emptyMap(),
    )

    @Test fun attributedExitClearsOnlyThatThread() = liveTurnsAfter(
        backend("process/exit", """{"threadId":"b"}"""),
        mapOf("a" to "t1"),
    )

    @Test fun newestTurnOfAThreadWins() = liveTurnsAfter(
        backend("item/agentMessage/delta", """{"threadId":"a","turnId":"t9"}"""),
        mapOf("a" to "t9", "b" to "t2"),
    )

    @Test fun endedTurnLeavesItsThread() = liveTurnsAfter(
        backend("turn/completed", """{"threadId":"a"}"""),
        mapOf("b" to "t2"),
    )

    @Test fun otherMethodsChangeNothing() = liveTurnsAfter(
        listOf("item/completed", "turn/started", "process/stderr")
            .joinToString("\n\n") { backend(it, """{"threadId":"c","turnId":"t3"}""") },
        mapOf("a" to "t1", "b" to "t2"),
    )

    private fun liveTurnsAfter(frames: String, expected: Map<String, String>) = test {
        stream(
            """event: snapshot
data: {"liveTurns":[{"threadId":"a","turnId":"t1"},{"threadId":"b","turnId":"t2"}]}""",
            frames,
        )
        val harness = scripted()
        harness.connection.start()
        harness.pauses.receive()
        assertEquals(expected, harness.connection.liveTurns.value)
    }
}
