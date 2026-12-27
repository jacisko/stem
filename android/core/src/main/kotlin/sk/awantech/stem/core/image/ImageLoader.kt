package sk.awantech.stem.core.image

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.wire.GeneratedImageRef
import sk.awantech.stem.core.wire.ImageData
import java.util.Base64

private const val MAX_REQUESTS = 2

sealed interface ImageResult {
    class Bytes(val bytes: ByteArray, val mime: String) : ImageResult

    /** The server has no such picture, or will not fetch it. */
    data object Gone : ImageResult

    data class Failed(val problem: Problem) : ImageResult
}

/**
 * Pictures fetched on demand: one request per picture however many ask for it, a few
 * requests at a time, and the answers kept up to [cacheBytes].
 *
 * The requests run in [scope], so that a caller that goes away does not cancel one for
 * the others.
 */
class ImageLoader(
    private val scope: CoroutineScope,
    private val fetchGenerated: suspend (threadId: String, imageId: String) -> ImageData?,
    private val fetchRemote: suspend (threadId: String, url: String) -> String?,
    private val maxBytes: Int = 12 * 1024 * 1024,
    private val cacheBytes: Int = 32 * 1024 * 1024,
) {
    private val requests = Semaphore(MAX_REQUESTS)

    /** Guards [inFlight], [cache] and [cached]. */
    private val lock = Mutex()
    private val inFlight = HashMap<String, Deferred<ImageResult>>()

    /** Least recently read first. */
    private val cache = LinkedHashMap<String, ImageResult>(16, 0.75f, true)
    private var cached = 0L

    // A made picture that is gone stays gone; the server may fetch a web picture it refused before.
    suspend fun generated(ref: GeneratedImageRef): ImageResult =
        load("${ref.threadId}/${ref.id}", keepGone = true) { fetchGenerated(ref.threadId, ref.id)?.dataUrl }

    suspend fun remote(threadId: String, url: String): ImageResult =
        load("$threadId\n$url", keepGone = false) { fetchRemote(threadId, url) }

    private suspend fun load(key: String, keepGone: Boolean, fetch: suspend () -> String?): ImageResult {
        val request = lock.withLock {
            cache[key]?.let { return it }
            inFlight.getOrPut(key) {
                scope.async {
                    var result: ImageResult? = null
                    try {
                        requests.withPermit { withContext(Dispatchers.IO) { read(fetch) } }.also { result = it }
                    } finally {
                        // A cancelled request must still leave the map, also when the lock is taken.
                        withContext(NonCancellable) {
                            lock.withLock {
                                inFlight.remove(key)
                                result?.let { if (it is ImageResult.Bytes || it == ImageResult.Gone && keepGone) keep(key, it) }
                            }
                        }
                    }
                }
            }
        }
        return request.await()
    }

    private suspend fun read(fetch: suspend () -> String?): ImageResult {
        val dataUrl = try {
            fetch() ?: return ImageResult.Gone
        } catch (e: StemFailure) {
            return ImageResult.Failed(e.problem)
        }
        return decode(dataUrl)
    }

    private fun decode(dataUrl: String): ImageResult {
        val comma = dataUrl.indexOf(',')
        val header = dataUrl.take(comma.coerceAtLeast(0))
        if (!header.startsWith("data:image/") || !header.endsWith(";base64")) {
            return ImageResult.Failed(Problem.NotAnImage)
        }
        // Worked out from the text's length, so that an oversized picture is never decoded.
        var length = dataUrl.length - comma - 1
        while (length > 0 && dataUrl[comma + length] == '=') length--
        if (length * 3L / 4 > maxBytes) return ImageResult.Failed(Problem.ImageTooLarge)
        val bytes = try {
            Base64.getDecoder().decode(dataUrl.substring(comma + 1))
        } catch (_: IllegalArgumentException) {
            return ImageResult.Failed(Problem.NotAnImage)
        }
        if (bytes.isEmpty()) return ImageResult.Failed(Problem.NotAnImage)
        return ImageResult.Bytes(bytes, header.removePrefix("data:").substringBefore(';'))
    }

    private fun keep(key: String, result: ImageResult) {
        cache.put(key, result)?.let { cached -= size(it) }
        cached += size(result)
        val eldest = cache.values.iterator()
        while (cached > cacheBytes && eldest.hasNext()) {
            cached -= size(eldest.next())
            eldest.remove()
        }
    }

    private fun size(result: ImageResult): Int = (result as? ImageResult.Bytes)?.bytes?.size ?: 0
}
