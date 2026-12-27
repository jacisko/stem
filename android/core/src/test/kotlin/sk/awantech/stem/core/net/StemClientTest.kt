package sk.awantech.stem.core.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.SocketEffect
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.StartTurnResult
import java.util.concurrent.TimeUnit

class StemClientTest {
    private val server = MockWebServer()
    private lateinit var url: String
    private val http = HttpClients.rpc()

    @get:Rule val folder = TemporaryFolder()

    @Before fun start() {
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun stop() = server.close()

    private fun client() = StemClient(Credentials(url, "dev", "test-token"), http)

    private fun answer(code: Int, body: String) = server.enqueue(MockResponse(code = code, body = body))

    private fun closeSocket() =
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())

    private fun text() = runBlocking {
        client().call("chats:list", listOf(JsonPrimitive("a")), String.serializer())
    }

    private inline fun <reified T : StemFailure> failure(block: () -> Unit): T {
        try {
            block()
        } catch (e: StemFailure) {
            assertTrue("got $e", e is T)
            return e as T
        }
        fail("no failure")
        throw AssertionError()
    }

    @Test fun noAnswerIsUnknown() {
        closeSocket()
        failure<StemFailure.Unknown> { text() }
    }

    @Test fun gateway502IsUnknown() = gatewayIsUnknown(502)

    @Test fun gateway503IsUnknown() = gatewayIsUnknown(503)

    @Test fun gateway504IsUnknown() = gatewayIsUnknown(504)

    private fun gatewayIsUnknown(code: Int) {
        // Even a well-formed Stem answer says nothing when a gateway status carries it.
        answer(code, """{"ok":false,"error":"bad"}""")
        failure<StemFailure.Unknown> { text() }
    }

    @Test fun htmlPageIsUnknown() {
        answer(200, "<html>")
        failure<StemFailure.Unknown> { text() }
    }

    @Test fun quotedOkIsUnknown() {
        answer(200, """{"ok":"true","result":"x"}""")
        failure<StemFailure.Unknown> { text() }
    }

    @Test fun unauthorizedIs401() {
        answer(401, """{"ok":false,"error":"unauthorized"}""")
        failure<StemFailure.Unauthorized> { text() }
    }

    @Test fun stemErrorIsRefused() {
        answer(400, """{"ok":false,"error":"bad"}""")
        assertEquals("bad", failure<StemFailure.Refused> { text() }.message)
    }

    @Test fun okWithErrorStatusIsUnknown() {
        answer(500, """{"ok":true,"result":"x"}""")
        failure<StemFailure.Unknown> { text() }
    }

    @Test fun undecodableResultIsUnknownWithoutTheBody() {
        answer(200, """{"ok":true,"result":{"secret":"words"}}""")
        assertEquals("chats:list: unexpected answer", failure<StemFailure.Unknown> { text() }.message)
    }

    @Test fun okDecodesResult() {
        answer(200, """{"ok":true,"result":"hello"}""")
        assertEquals("hello", text())
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/rpc", request.url.encodedPath)
        assertEquals("application/json", request.headers["Content-Type"])
        assertEquals("""{"channel":"chats:list","args":["a"]}""", request.body!!.utf8())
        assertNull(request.headers["X-Stem-Result"])
    }

    @Test fun unknownFieldsAreIgnored() {
        answer(200, """{"ok":true,"result":{"threadId":"t","later":1},"extra":true}""")
        val result = runBlocking { client().call("backend:startTurn", emptyList(), StartTurnResult.serializer()) }
        assertEquals("t", result.threadId)
    }

    @Test fun postIsNotRepeated() {
        closeSocket()
        answer(200, """{"ok":true,"result":"again"}""")
        failure<StemFailure.Unknown> { text() }
        assertEquals(1, server.requestCount)
    }

    @Test fun postOnAPooledConnectionIsNotRepeated() {
        // The second request goes out on the pooled connection, where a retry is most tempting.
        answer(200, """{"ok":true,"result":"one"}""")
        closeSocket()
        answer(200, """{"ok":true,"result":"again"}""")
        text()
        failure<StemFailure.Unknown> { text() }
        assertEquals(2, server.requestCount)
    }

    @Test fun retryAfterDoesNotRepeatThePost() {
        server.enqueue(MockResponse.Builder().code(503).addHeader("Retry-After", "0").build())
        answer(200, """{"ok":true,"result":"again"}""")
        failure<StemFailure.Unknown> { text() }
        assertEquals(1, server.requestCount)
    }

    @Test fun cancellingTheCoroutineCancelsTheRequest() = runBlocking {
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.Stall).build())
        val job = launch(Dispatchers.IO) { client().run("backend:startTurn", emptyList()) }
        assertTrue(server.takeRequest(5, TimeUnit.SECONDS) != null)
        job.cancelAndJoin()
        withTimeout(5_000) {
            while (http.dispatcher.runningCallsCount() > 0) kotlinx.coroutines.delay(10)
        }
    }

    @Test fun runSendsResultNone() {
        answer(200, """{"ok":true,"result":null}""")
        runBlocking { client().run("chats:delete", listOf(JsonPrimitive("t"))) }
        assertEquals("none", server.takeRequest().headers["X-Stem-Result"])
    }

    @Test fun channelsListsTheServersChannels() {
        answer(200, """{"ok":true,"result":["chats:list"],"features":["x"]}""")
        assertEquals(listOf("chats:list"), runBlocking { client().channels() })
        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("/channels", request.url.encodedPath)
        assertEquals("Bearer test-token", request.headers["Authorization"])
    }

    @Test fun pairSendsMobileKind() {
        answer(200, """{"ok":true,"result":{"deviceId":"d1","token":"t1"}}""")
        val creds = runBlocking { StemClient.pair(url, "abcd-efgh") }
        assertEquals(Credentials(url, "d1", "t1"), creds)
        val request = server.takeRequest()
        assertEquals("/pair", request.url.encodedPath)
        assertNull(request.headers["Authorization"])
        assertEquals("""{"code":"ABCDEFGH","kind":"mobile"}""", request.body!!.utf8())
    }

    @Test fun refusedPairingCodeKeepsTheServersWords() {
        answer(401, """{"ok":false,"error":"that pairing code is not valid"}""")
        val refused = failure<StemFailure.Refused> { runBlocking { StemClient.pair(url, "abcd-efgh") } }
        assertEquals("that pairing code is not valid", refused.message)
    }

    @Test fun tokenOnlyInHeader() {
        answer(200, """{"ok":true,"result":"x"}""")
        text()
        val request = server.takeRequest()
        assertTrue("token" !in request.url.toString())
        assertEquals("Bearer test-token", request.headers["Authorization"])
    }

    @Test fun redirectIsNotFollowed() {
        server.enqueue(MockResponse.Builder().code(307).addHeader("Location", "/rpc").build())
        answer(200, """{"ok":true,"result":"elsewhere"}""")
        failure<StemFailure.Unknown> { text() }
        assertEquals(1, server.requestCount)
        for (client in listOf(HttpClients.rpc(), HttpClients.pair(), HttpClients.events())) {
            assertEquals(false, client.followRedirects)
            assertEquals(false, client.followSslRedirects)
        }
    }

    @Test fun oneServerGetsRoomBesideTheEventStream() {
        assertEquals(16, HttpClients.events().dispatcher.maxRequestsPerHost)
        assertTrue(HttpClients.events().dispatcher === HttpClients.rpc().dispatcher)
    }

    @Test fun clientsUseTheAgreedTimeouts() {
        assertEquals(600_000, HttpClients.rpc().callTimeoutMillis)
        assertEquals(30_000, HttpClients.pair().callTimeoutMillis)
        val events = HttpClients.events()
        assertEquals(15_000, events.connectTimeoutMillis)
        assertEquals(60_000, events.readTimeoutMillis)
        assertEquals(0, events.callTimeoutMillis)
        for (client in listOf(HttpClients.rpc(), HttpClients.pair(), events)) {
            assertEquals(false, client.retryOnConnectionFailure)
        }
    }

    private val bytes = ByteArray(100_000) { it.toByte() }

    private fun upload(name: String = "a.png") = runBlocking {
        val file = folder.newFile().apply { writeBytes(bytes) }
        client().upload(file, name, "image/png")
    }

    private fun answerUploaded() =
        answer(200, """{"ok":true,"result":{"handle":"stem-upload:1","name":"a.png","size":100000}}""")

    @Test fun uploadSendsRawBytesWithTokenAndLength() {
        answerUploaded()
        upload()
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/upload", request.url.encodedPath)
        assertEquals("Bearer test-token", request.headers["Authorization"])
        assertEquals("image/png", request.headers["Content-Type"])
        assertEquals("100000", request.headers["Content-Length"])
        assertArrayEquals(bytes, request.body!!.toByteArray())
    }

    @Test fun uploadNameIsEncoded() {
        answerUploaded()
        upload("a&b#c.png")
        assertEquals("a&b#c.png", server.takeRequest().url.queryParameter("name"))
    }

    @Test fun uploadReturnsHandle() {
        answerUploaded()
        assertEquals(Uploaded("stem-upload:1", "a.png", 100_000), upload())
    }

    @Test fun uploadTooLargeIsRefusedReadably() {
        answer(413, """{"ok":false,"error":"that file is too large to upload"}""")
        assertEquals("This file is larger than 100 MB", failure<StemFailure.Refused> { upload() }.message)
    }

    @Test fun uploadUnauthorizedIs401() {
        answer(401, """{"ok":false,"error":"unauthorized"}""")
        failure<StemFailure.Unauthorized> { upload() }
    }

    @Test fun uploadServerErrorIsUnknown() {
        answer(500, """{"ok":false,"error":"boom"}""")
        assertEquals(Problem.Status("upload", 500), failure<StemFailure.Unknown> { upload() }.problem)
    }

    @Test fun uploadBodyIsOneShot() {
        server.enqueue(MockResponse.Builder().code(503).addHeader("Retry-After", "0").build())
        answerUploaded()
        failure<StemFailure.Unknown> { upload() }
        assertEquals(1, server.requestCount)
    }
}
