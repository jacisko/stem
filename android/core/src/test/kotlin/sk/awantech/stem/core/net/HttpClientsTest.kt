package sk.awantech.stem.core.net

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class HttpClientsTest {
    private val server = MockWebServer()

    @Before fun setUp() = server.start()

    @After fun tearDown() = server.close()

    @Test fun uploadHasNoCallTimeout() {
        val upload = HttpClients.upload()
        assertEquals(0, upload.callTimeoutMillis)
        assertEquals(60_000, upload.readTimeoutMillis)
        assertEquals(60_000, upload.writeTimeoutMillis)
        assertEquals(15_000, upload.connectTimeoutMillis)
        assertEquals(false, upload.retryOnConnectionFailure)
    }

    @Test fun idleConnectionIsDroppedBeforeTheServerClosesIt() {
        server.enqueue(MockResponse.Builder().body("ok").build())
        val client = HttpClients.rpc()
        // Every client shares one pool; start without other tests' idle connections.
        client.connectionPool.evictAll()
        client.newCall(Request.Builder().url(server.url("/")).build()).execute().use { it.body.string() }
        assertEquals(1, client.connectionPool.connectionCount())

        // Stem's server, like any Node HTTP server, closes a keep-alive connection
        // after 5 s idle; a call sent on it then fails and is never retried.
        Thread.sleep(4_000)
        assertEquals(0, client.connectionPool.connectionCount())
    }
}
