package sk.awantech.stem.core.net

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.source
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.str
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** [problem] is what a screen shows; the exception's message is for a developer. */
sealed class StemFailure(val problem: Problem, message: String) : Exception(message) {
    /** The server answered and said no. */
    class Refused(message: String, problem: Problem = Problem.Server(message)) : StemFailure(problem, message)

    /** The server no longer accepts this device's token. */
    class Unauthorized : StemFailure(Problem.Unauthorized, "unauthorized")

    /** No answer that can be trusted: the request may or may not have taken effect. */
    class Unknown(problem: Problem, message: String) : StemFailure(problem, message)
}

/** A file the server holds for a later turn, named by [handle]. */
@Serializable
data class Uploaded(val handle: String, val name: String, val size: Long)

/** HTTP side of the server transport: `/rpc`, `/channels`, `/upload`, `/pair`. */
class StemClient(
    val creds: Credentials,
    private val http: OkHttpClient = HttpClients.rpc(),
    private val upload: OkHttpClient = HttpClients.upload(),
) {

    /** Calls a server channel. Args are positional, like the desktop preload. */
    suspend fun <T> call(channel: String, args: List<JsonElement>, result: KSerializer<T>): T =
        decode(channel, rpc(channel, args, discardResult = false), result)

    /** For channels whose answer the caller ignores. */
    suspend fun run(channel: String, args: List<JsonElement>) {
        rpc(channel, args, discardResult = true)
    }

    /** Every channel this server registered, so a feature can check the server has it. */
    suspend fun channels(): List<String> {
        val request = authorized("channels").build()
        return decode("channels", accept("channels", http.answer(request)), ListSerializer(String.serializer()))
    }

    /** Sends the bytes of [file] for a later turn to attach. */
    suspend fun upload(file: File, name: String, mime: String): Uploaded {
        val url = endpoint(creds.serverUrl, "upload").newBuilder().addQueryParameter("name", name).build()
        val request = authorized(url).post(OneShotFile(file, mime)).build()
        val answer = upload.answer(request)
        return when (answer.status) {
            200 -> decode("upload", accept("upload", answer), Uploaded.serializer())
            401 -> throw StemFailure.Unauthorized()
            413 -> throw StemFailure.Refused("This file is larger than 100 MB")
            else -> throw StemFailure.Unknown(
                Problem.Status("upload", answer.status),
                "upload failed (HTTP ${answer.status})",
            )
        }
    }

    private suspend fun rpc(channel: String, args: List<JsonElement>, discardResult: Boolean): JsonElement {
        val request = authorized("rpc").post(OneShotJson(rpcBody(channel, args)))
        // The server leaves the answer out (older servers send it anyway).
        if (discardResult) request.header("X-Stem-Result", "none")
        return accept(channel, http.answer(request.build()))
    }

    private fun authorized(path: String): Request.Builder = authorized(endpoint(creds.serverUrl, path))

    private fun authorized(url: HttpUrl): Request.Builder = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer ${creds.token}")

    @Serializable
    private class PairResult(val deviceId: String, val token: String)

    companion object {
        suspend fun pair(serverUrl: String, code: String, http: OkHttpClient = HttpClients.pair()): Credentials {
            val body = buildJsonObject {
                put("code", PairLink.normalizeCode(code))
                put("kind", "mobile")
            }
            val request = Request.Builder().url(endpoint(serverUrl, "pair")).post(OneShotJson(body)).build()
            val answer = http.answer(request)
            // Here 401 means a wrong code, not a revoked device, so the server's words are kept.
            val result = accept("pair", answer, unauthorizedIsRefusal = true)
            val paired = decode("pair", result, PairResult.serializer())
            return Credentials(serverUrl, paired.deviceId, paired.token)
        }

        /** What `/rpc` is sent for a call. */
        internal fun rpcBody(channel: String, args: List<JsonElement>): JsonObject = buildJsonObject {
            put("channel", channel)
            put("args", JsonArray(args))
        }

        internal fun endpoint(serverUrl: String, path: String): HttpUrl =
            "${serverUrl.trimEnd('/')}/$path".toHttpUrlOrNull()
                ?: throw StemFailure.Refused("not a URL: the server address", Problem.NotUrl)

        /** The `result` of a successful answer; every other answer is thrown as its kind of failure. */
        private fun accept(
            what: String,
            answer: Answer,
            unauthorizedIsRefusal: Boolean = false,
        ): JsonElement {
            val status = answer.status
            // A gateway speaks for itself, not for the server behind it.
            val failed = "$what failed (HTTP $status)"
            if (status in 502..504) throw StemFailure.Unknown(Problem.Status(what, status), failed)
            val envelope = try {
                StemJson.json.parseToJsonElement(answer.body) as? JsonObject
            } catch (_: SerializationException) {
                null
            }
            val ok = (envelope?.get("ok") as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull
                ?: throw StemFailure.Unknown(Problem.Status(what, status), failed)
            if (status == 401 && !unauthorizedIsRefusal) throw StemFailure.Unauthorized()
            if (!ok) {
                val error = envelope.str("error")
                throw if (error != null) {
                    StemFailure.Refused(error)
                } else {
                    StemFailure.Refused(failed, Problem.Status(what, status))
                }
            }
            if (status !in 200..299) throw StemFailure.Unknown(Problem.Status(what, status), failed)
            return envelope["result"] ?: JsonNull
        }

        private fun <T> decode(what: String, value: JsonElement, serializer: KSerializer<T>): T =
            try {
                StemJson.json.decodeFromJsonElement(serializer, value)
            } catch (_: RuntimeException) {
                // A wrong shape can surface as more than SerializationException, and the
                // decoder's own message quotes the answer, which may hold chat text.
                throw StemFailure.Unknown(Problem.BadAnswer(what), "$what: unexpected answer")
            }
    }
}

private class Answer(val status: Int, val body: String)

/** Sends [request] and reads the whole answer; cancelling the coroutine cancels the call. */
private suspend fun OkHttpClient.answer(request: Request): Answer = suspendCancellableCoroutine { waiting ->
    val call = newCall(request)
    waiting.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            val detail = e.message.orEmpty()
            waiting.resumeWithException(StemFailure.Unknown(Problem.Unreachable(detail), "no answer: $detail"))
        }

        override fun onResponse(call: Call, response: Response) {
            // The body is read here so that cancelling also stops a half-arrived answer.
            val answer = try {
                response.use { Answer(it.code, it.body.string()) }
            } catch (e: IOException) {
                onFailure(call, e)
                return
            }
            waiting.resume(answer)
        }
    })
}

/**
 * A JSON body OkHttp may send only once. Without this it repeats a request by
 * itself on some answers (503 with `Retry-After: 0`, 307, 308).
 */
private class OneShotJson(value: JsonElement) : RequestBody() {
    private val bytes = value.toString().encodeToByteArray()

    override fun contentType(): MediaType = "application/json".toMediaType()
    override fun contentLength(): Long = bytes.size.toLong()
    override fun isOneShot(): Boolean = true
    override fun writeTo(sink: BufferedSink) {
        sink.write(bytes)
    }
}

/** A file's bytes, streamed from disk and, like [OneShotJson], sent only once. */
private class OneShotFile(private val file: File, private val mime: String) : RequestBody() {
    override fun contentType(): MediaType? = mime.toMediaTypeOrNull()
    override fun contentLength(): Long = file.length()
    override fun isOneShot(): Boolean = true
    override fun writeTo(sink: BufferedSink) {
        file.source().use { sink.writeAll(it) }
    }
}
