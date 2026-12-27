package sk.awantech.stem.core.image

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.wire.GeneratedImageRef
import sk.awantech.stem.core.wire.ImageData
import java.util.Base64
import java.util.Collections

class ImageLoaderTest {
    private val generatedCalls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    private val remoteCalls: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private fun url(vararg bytes: Int, header: String = "image/png") =
        "data:$header;base64," + Base64.getEncoder().encodeToString(ByteArray(bytes.size) { bytes[it].toByte() })

    private fun picture(dataUrl: String) = ImageData(dataUrl, "image/png")

    private fun ref(id: String) = GeneratedImageRef(id, "t", "image/png")

    private fun test(
        generated: suspend (String) -> ImageData? = { picture(url(1, 2)) },
        remote: suspend (String) -> String? = { url(1, 2) },
        maxBytes: Int = 1000,
        cacheBytes: Int = 1000,
        block: suspend CoroutineScope.(ImageLoader) -> Unit,
    ) = runBlocking {
        val own = CoroutineScope(coroutineContext + SupervisorJob())
        val loader = ImageLoader(
            own,
            fetchGenerated = { threadId, imageId ->
                generatedCalls += "$threadId/$imageId"
                generated(imageId)
            },
            fetchRemote = { threadId, link ->
                remoteCalls += "$threadId $link"
                remote(link)
            },
            maxBytes = maxBytes,
            cacheBytes = cacheBytes,
        )
        try {
            withTimeout(20_000) { block(loader) }
        } finally {
            own.cancel()
        }
    }

    private suspend fun awaitCalls(count: Int) {
        while (generatedCalls.size < count) delay(5)
    }

    private fun assertBytes(result: ImageResult, vararg bytes: Int) {
        assertTrue(result.toString(), result is ImageResult.Bytes)
        assertArrayEquals(ByteArray(bytes.size) { bytes[it].toByte() }, (result as ImageResult.Bytes).bytes)
    }

    @Test fun sameKeyMakesOneRequest() {
        val gate = CompletableDeferred<Unit>()
        test(generated = { gate.await(); picture(url(1, 2)) }) { loader ->
            val first = async { loader.generated(ref("a")) }
            val second = async { loader.generated(ref("a")) }
            awaitCalls(1)
            delay(50)
            gate.complete(Unit)
            awaitAll(first, second).forEach { assertBytes(it, 1, 2) }
            assertEquals(listOf("t/a"), generatedCalls)
        }
    }

    @Test fun thirdWaitsWhileTwoInFlight() {
        val gates = listOf("a", "b", "c").associateWith { CompletableDeferred<Unit>() }
        test(generated = { gates.getValue(it).await(); picture(url(1, 2)) }) { loader ->
            val calls = gates.keys.map { id -> async { loader.generated(ref(id)) } }
            awaitCalls(2)
            delay(100)
            assertEquals(2, generatedCalls.size)
            gates.getValue(generatedCalls[0].substringAfter('/')).complete(Unit)
            awaitCalls(3)
            gates.values.forEach { it.complete(Unit) }
            calls.awaitAll()
        }
    }

    @Test fun cancelledCallerDoesNotCancelOthers() {
        val gate = CompletableDeferred<Unit>()
        test(generated = { gate.await(); picture(url(1, 2)) }) { loader ->
            val first = async { loader.generated(ref("a")) }
            awaitCalls(1)
            val second = async { loader.generated(ref("a")) }
            delay(50)
            first.cancelAndJoin()
            gate.complete(Unit)
            assertBytes(second.await(), 1, 2)
            assertEquals(1, generatedCalls.size)
        }
    }

    @Test fun tooLargeIsRefusedBeforeDecoding() {
        // Not valid base64, so decoding it first would answer NotAnImage.
        test(generated = { picture("data:image/png;base64," + "!".repeat(40)) }, maxBytes = 10) { loader ->
            assertEquals(ImageResult.Failed(Problem.ImageTooLarge), loader.generated(ref("a")))
        }
    }

    @Test fun pictureAtTheLimitIsKept() {
        test(generated = { picture(url(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)) }, maxBytes = 10) { loader ->
            assertBytes(loader.generated(ref("a")), 1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
        }
    }

    @Test fun notImageUrlFails() {
        test(remote = { url(1, 2, header = "text/plain") }) { loader ->
            assertEquals(ImageResult.Failed(Problem.NotAnImage), loader.remote("t", "https://example.test/a"))
        }
    }

    @Test fun brokenBase64Fails() {
        test(generated = { picture("data:image/png;base64,@@@@") }) { loader ->
            assertEquals(ImageResult.Failed(Problem.NotAnImage), loader.generated(ref("a")))
        }
    }

    private fun assertNotAnImage(dataUrl: String) = test(generated = { picture(dataUrl) }) { loader ->
        assertEquals(ImageResult.Failed(Problem.NotAnImage), loader.generated(ref("a")))
    }

    @Test fun emptyPayloadFails() {
        assertNotAnImage("data:image/png;base64,")
    }

    @Test fun missingCommaFails() {
        assertNotAnImage("data:image/png;base64")
    }

    @Test fun emptyDataUrlFails() {
        assertNotAnImage("")
    }

    @Test fun dataUrlWithParametersDecodes() {
        test(generated = { picture(url(1, 2, 3, header = "image/png;charset=utf-8")) }) { loader ->
            val result = loader.generated(ref("a"))
            assertBytes(result, 1, 2, 3)
            assertEquals("image/png", (result as ImageResult.Bytes).mime)
        }
    }

    @Test fun nullIsGone() {
        test(generated = { null }, remote = { null }) { loader ->
            assertEquals(ImageResult.Gone, loader.generated(ref("a")))
            assertEquals(ImageResult.Gone, loader.remote("t", "https://example.test/a"))
        }
    }

    @Test fun failureIsFailedWithItsProblem() {
        test(generated = { throw StemFailure.Refused("no") }) { loader ->
            assertEquals(ImageResult.Failed(Problem.Server("no")), loader.generated(ref("a")))
        }
    }

    @Test fun generatedGoneIsCachedRemoteGoneIsNot() {
        test(generated = { null }, remote = { null }) { loader ->
            repeat(2) {
                loader.generated(ref("a"))
                loader.remote("t", "https://example.test/a")
            }
            assertEquals(1, generatedCalls.size)
            assertEquals(2, remoteCalls.size)
        }
    }

    @Test fun failedIsAskedAgain() {
        var fail = true
        test(generated = { if (fail) throw StemFailure.Refused("no") else picture(url(1, 2)) }) { loader ->
            loader.generated(ref("a"))
            fail = false
            assertBytes(loader.generated(ref("a")), 1, 2)
            assertEquals(2, generatedCalls.size)
        }
    }

    @Test fun leastRecentlyUsedIsDropped() {
        test(cacheBytes = 5) { loader ->
            loader.generated(ref("a"))
            loader.generated(ref("b"))
            loader.generated(ref("a"))
            loader.generated(ref("c"))
            loader.generated(ref("a"))
            loader.generated(ref("b"))
            assertEquals(listOf("t/a", "t/b", "t/c", "t/b"), generatedCalls)
        }
    }

    @Test fun loaderTakesNoLog() {
        assertTrue(
            ImageLoader::class.java.constructors.all { c ->
                c.parameterTypes.none { EventLog::class.java.isAssignableFrom(it) }
            },
        )
    }
}
