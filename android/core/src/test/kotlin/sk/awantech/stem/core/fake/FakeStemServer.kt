package sk.awantech.stem.core.fake

import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockResponseBody
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okio.BufferedSink
import sk.awantech.stem.core.net.PairLink
import sk.awantech.stem.core.wire.ChatHistory
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.core.wire.LiveTurnInfo
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StartTurnResult
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.str
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue

class RecordedRpc(val channel: String, val args: JsonArray)

/** What the server does with the next `backend:startTurn` requests. */
sealed interface StartMode {
    data object Normal : StartMode

    /** The turn starts, then the connection closes without an answer. */
    data object DropAnswer : StartMode

    /** A gateway answers in the server's place; no turn starts. */
    data class Status(val code: Int, val body: String) : StartMode

    /** The turn starts, and the answer is held until [FakeStemServer.releaseHang]. */
    data object Hang : StartMode
}

/** A Stem server on localhost: `/rpc`, `/events`, `/upload` and `/pair`, with the failures a phone meets. */
class FakeStemServer : AutoCloseable {
    val token = "fake-token"

    @Volatile var startMode: StartMode = StartMode.Normal
    @Volatile var unauthorized = false

    /** threadId to turnId, as the next snapshot reports them. */
    @Volatile var liveTurns: Map<String, String> = emptyMap()

    /** Turns the server is still preparing: in neither the snapshot nor the history. */
    @Volatile var hiddenTurns: Set<String> = emptySet()

    /** The command approvals the next snapshot reports. */
    @Volatile var execApprovals: List<ExecApprovalRequest> = emptyList()

    /** What `GET /channels` lists. */
    @Volatile var channels: List<String> = emptyList()

    private val lock = Any()
    private val server = MockWebServer()

    private val recorded = mutableListOf<RecordedRpc>()
    private val handlers = mutableMapOf<String, (JsonArray) -> JsonElement>()
    private val pairCodes = mutableSetOf<String>()

    private val threads = mutableMapOf<String, MutableList<ChatMessage>>()
    private val startResults = mutableMapOf<String, StartTurnResult>()
    private val startCounts = mutableMapOf<String, Int>()

    /** Turns added since the last restart: the ones a restart can lose. */
    private val unsaved = mutableSetOf<String>()
    /** Every body stored, by handle; [knownHandles] are the ones that have not expired. */
    private val uploads = mutableMapOf<String, ByteArray>()
    private val knownHandles = mutableSetOf<String>()
    private val startedHandles = mutableMapOf<String, List<Pair<String, Boolean>>>()
    private var uploadRequests = 0
    private var uploadFailures = 0
    private var refuseUpload = false

    private var threadCount = 0
    private var entryCount = 0
    private var hang = CountDownLatch(1)

    private var epochCount = 1
    private val frames = mutableListOf<String>()
    private val streams = mutableListOf<LinkedBlockingQueue<String>>()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = route(request)
        }
        server.start()
    }

    val url: String = server.url("/").toString().trimEnd('/')
    val creds = Credentials(url, "fake-device", token)
    val rpcs: List<RecordedRpc> get() = synchronized(lock) { recorded.toList() }

    fun allowPairCode(code: String) {
        synchronized(lock) { pairCodes.add(PairLink.normalizeCode(code)) }
    }

    fun handle(channel: String, answer: (JsonArray) -> JsonElement) {
        synchronized(lock) { handlers[channel] = answer }
    }

    fun turnsStarted(turnId: String): Int = synchronized(lock) { startCounts[turnId] ?: 0 }

    /** Upload requests received, the failed and refused ones included. */
    fun uploadCount(): Int = synchronized(lock) { uploadRequests }

    fun failNextUploads(n: Int) = synchronized(lock) { uploadFailures = n }

    fun refuseNextUpload() = synchronized(lock) { refuseUpload = true }

    fun expireHandles() = synchronized(lock) { knownHandles.clear() }

    /** The handles the turn started with, each with whether it was still known then. */
    fun handlesStarted(turnId: String): List<Pair<String, Boolean>> =
        synchronized(lock) { startedHandles[turnId].orEmpty() }

    fun uploadedBytes(handle: String): ByteArray? = synchronized(lock) { uploads[handle] }

    fun releaseHang() = synchronized(lock) {
        hang.countDown()
        hang = CountDownLatch(1)
    }

    fun emit(channel: String, payload: JsonElement) = synchronized(lock) {
        val data = buildJsonObject {
            put("channel", channel)
            put("payload", payload)
        }
        val frame = "id: ${epoch()}.${frames.size + 1}\ndata: $data\n\n"
        frames.add(frame)
        streams.forEach { it.put(frame) }
    }

    fun emitResync() = synchronized(lock) {
        val frame = resyncFrame()
        streams.forEach { it.put(frame) }
    }

    fun closeStreams() = synchronized(lock) {
        streams.forEach { it.put(END) }
        streams.clear()
    }

    fun restart(keepTurns: Boolean) = synchronized(lock) {
        if (!keepTurns) threads.values.forEach { messages -> messages.removeAll { it.runtimeTurnId in unsaved } }
        unsaved.clear()
        startResults.clear()
        liveTurns = emptyMap()
        epochCount++
        frames.clear()
        closeStreams()
    }

    /** Ends a running turn, saving [reply] to the thread's history when there is one. */
    fun finishTurn(turnId: String, reply: String?) = synchronized(lock) {
        val (threadId, messages) = threads.entries.first { entry -> entry.value.any { it.runtimeTurnId == turnId } }
        val asked = messages.first { it.runtimeTurnId == turnId }
        if (reply != null) {
            messages.add(ChatMessage("reply-$turnId", "assistant", reply, turnId = asked.turnId, runtimeTurnId = turnId))
        }
        liveTurns = liveTurns.filterValues { it != turnId }
        emit(
            Channels.BACKEND_EVENT,
            buildJsonObject {
                put("method", "turn/completed")
                put(
                    "params",
                    buildJsonObject {
                        put("threadId", threadId)
                        put("turnId", turnId)
                    },
                )
            },
        )
    }

    override fun close() {
        closeStreams()
        releaseHang()
        server.close()
    }

    private fun route(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        if (path == "/pair") return pair(request)
        if (unauthorized || request.headers["Authorization"] != "Bearer $token") return refusal(401, "unauthorized")
        return when (path) {
            "/events" -> events(request.headers["Last-Event-ID"])
            "/rpc" -> rpc(request)
            "/upload" -> upload(request)
            "/channels" -> result(encode(ListSerializer(String.serializer()), channels))
            else -> refusal(404, "not found")
        }
    }

    private fun body(request: RecordedRequest): JsonElement =
        StemJson.json.parseToJsonElement(request.body!!.utf8())

    private fun pair(request: RecordedRequest): MockResponse {
        val code = body(request).str("code")
        val known = synchronized(lock) { pairCodes.remove(code) }
        if (!known) return refusal(401, "that pairing code is not valid")
        return result(
            buildJsonObject {
                put("deviceId", creds.deviceId)
                put("token", token)
            },
        )
    }

    private fun upload(request: RecordedRequest): MockResponse = synchronized(lock) {
        uploadRequests++
        if (refuseUpload) {
            refuseUpload = false
            return refusal(413, "that file is too large to upload")
        }
        if (uploadFailures > 0) {
            uploadFailures--
            return refusal(500, "boom")
        }
        val bytes = request.body!!.toByteArray()
        val handle = "stem-upload:${UUID.randomUUID()}"
        uploads[handle] = bytes
        knownHandles.add(handle)
        result(
            buildJsonObject {
                put("handle", handle)
                put("name", request.url.queryParameter("name") ?: "upload")
                put("size", bytes.size)
            },
        )
    }

    private fun rpc(request: RecordedRequest): MockResponse {
        val body = body(request) as JsonObject
        val channel = body.str("channel")!!
        val args = body["args"] as JsonArray
        val mode = startMode
        val held: CountDownLatch
        val handler: ((JsonArray) -> JsonElement)?
        synchronized(lock) {
            recorded.add(RecordedRpc(channel, args))
            held = hang
            handler = handlers[channel]
        }
        if (channel == Channels.BACKEND_START_TURN && mode is StartMode.Status) {
            return MockResponse(code = mode.code, body = mode.body)
        }
        val answer = when {
            handler != null -> handler(args)
            channel == Channels.BACKEND_START_TURN -> encode(StartTurnResult.serializer(), startTurn(args))
            channel == Channels.CHATS_HISTORY || channel == Channels.CHATS_OPEN -> history(args)
            else -> return refusal(400, "Rejected local call: $channel")
        }
        if (channel == Channels.BACKEND_START_TURN) {
            if (mode == StartMode.DropAnswer) {
                return MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
            }
            if (mode == StartMode.Hang) held.await()
        }
        return result(answer)
    }

    private fun startTurn(args: JsonArray): StartTurnResult = synchronized(lock) {
        val input = StemJson.json.decodeFromJsonElement(StartTurnInput.serializer(), args.first())
        startResults[input.turnId]?.let { return it }
        val entry = ++entryCount
        val turnId = input.turnId ?: "turn-$entry"
        val threadId = input.threadId ?: "thread-${++threadCount}"
        threads.getOrPut(threadId) { mutableListOf() }.add(
            ChatMessage("user-$entry", "user", input.input, turnId = "entry-$entry", runtimeTurnId = turnId),
        )
        unsaved.add(turnId)
        startedHandles[turnId] = input.attachments.orEmpty().mapNotNull { it.path }.map { it to (it in knownHandles) }
        startCounts[turnId] = (startCounts[turnId] ?: 0) + 1
        liveTurns = liveTurns + (threadId to turnId)
        StartTurnResult(threadId, turnId).also { startResults[turnId] = it }
    }

    private fun history(args: JsonArray): JsonElement = synchronized(lock) {
        val threadId = StemJson.json.decodeFromJsonElement(String.serializer(), args.first())
        val messages = threads[threadId].orEmpty().filter { it.runtimeTurnId !in hiddenTurns }
        encode(ChatHistory.serializer(), ChatHistory(threadId, "Chat", messages))
    }

    /**
     * Every chat that has a turn, the last one made being the newest. Not served
     * by itself: a test that wants it passes it to [handle].
     */
    fun chatList(): JsonElement = synchronized(lock) {
        val chats = threads.keys.mapIndexed { i, id -> ChatSummary(id, "Chat", createdAt = 1.0 + i, updatedAt = 1.0 + i) }
        encode(ChatListResult.serializer(), ChatListResult(chats, null, InboxState()))
    }

    private fun events(lastEventId: String?): MockResponse {
        val queue = LinkedBlockingQueue<String>()
        // One lock for the whole handshake, so no frame is both replayed and sent live, or neither.
        synchronized(lock) {
            val live = liveTurns.filterValues { it !in hiddenTurns }.map { LiveTurnInfo(it.key, it.value) }
            val turns = StemJson.json.encodeToJsonElement(ListSerializer(LiveTurnInfo.serializer()), live)
            val approvals = StemJson.json.encodeToJsonElement(
                ListSerializer(ExecApprovalRequest.serializer()),
                execApprovals,
            )
            queue.put("event: snapshot\ndata: {\"liveTurns\":$turns,\"execApprovals\":$approvals}\n\n")
            if (lastEventId != null) {
                if (lastEventId.substringBefore('.') == epoch()) {
                    frames.drop(lastEventId.substringAfter('.').toInt()).forEach { queue.put(it) }
                } else {
                    queue.put(resyncFrame())
                }
            }
            streams.add(queue)
        }
        return MockResponse.Builder()
            .body(OpenStream(queue))
            .removeHeader("Content-Length")
            .addHeader("Content-Type", "text/event-stream")
            .addHeader("Transfer-Encoding", "chunked")
            .build()
    }

    /** Writes whatever is queued, as it arrives, until the stream is closed. */
    private class OpenStream(private val queue: LinkedBlockingQueue<String>) : MockResponseBody {
        override val contentLength: Long = -1

        override fun writeTo(sink: BufferedSink) {
            while (true) {
                val text = queue.take()
                if (text == END) break
                val bytes = text.encodeToByteArray()
                sink.writeUtf8("${bytes.size.toString(16)}\r\n").write(bytes).writeUtf8("\r\n").flush()
            }
            // The server adds the blank line that ends a chunked body.
            sink.writeUtf8("0\r\n").flush()
        }
    }

    private fun epoch() = "e$epochCount"

    private fun resyncFrame() = "event: resync\ndata: {\"head\":\"${epoch()}.${frames.size}\"}\n\n"

    private fun <T> encode(serializer: KSerializer<T>, value: T): JsonElement =
        StemJson.json.encodeToJsonElement(serializer, value)

    private fun result(value: JsonElement): MockResponse {
        val envelope = buildJsonObject {
            put("ok", true)
            put("result", value)
        }
        return MockResponse(code = 200, body = envelope.toString())
    }

    private fun refusal(code: Int, error: String): MockResponse {
        val envelope = buildJsonObject {
            put("ok", false)
            put("error", error)
        }
        return MockResponse(code = code, body = envelope.toString())
    }

    private companion object {
        const val END = ""
    }
}
