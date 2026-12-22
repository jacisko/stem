package sk.awantech.stem.core.net

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.core.wire.LiveTurnInfo
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.obj
import sk.awantech.stem.core.wire.str
import java.io.IOException

private object NoLog : EventLog {
    override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) = Unit
}

/** What arrives on `/events`, after framing. */
sealed interface StreamEvent {
    /** Sent first on every connect: the turns running now and pending approvals. */
    data class Snapshot(
        val liveTurns: List<LiveTurnInfo>,
        val execApprovals: List<ExecApprovalRequest>,
    ) : StreamEvent

    /** The server could not replay what was missed: every screen refetches. */
    data object Resync : StreamEvent

    /** A broadcast frame. */
    data class Push(val channel: String, val payload: JsonElement) : StreamEvent
}

enum class ConnectionStatus { Connecting, Live, Offline, Unauthorized }

/**
 * The event stream plus the state every screen shares: whether the server is
 * reachable and which threads have a turn running.
 *
 * [scope] must run on a single thread, and the functions here are called on it.
 */
class Connection(
    private val creds: Credentials,
    private val scope: CoroutineScope,
    private val http: OkHttpClient = HttpClients.events(),
    /** Names and counts only: nothing a frame says reaches the log. */
    private val log: EventLog = NoLog,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val _status = MutableStateFlow(ConnectionStatus.Connecting)
    val status: StateFlow<ConnectionStatus> = _status.asStateFlow()

    /** threadId to turnId of every turn running on the server; "" when the id is unknown. */
    private val _liveTurns = MutableStateFlow(emptyMap<String, String>())
    val liveTurns: StateFlow<Map<String, String>> = _liveTurns.asStateFlow()

    private val _snapshots = MutableStateFlow(0L)

    /** How many snapshots have arrived, so a caller can tell a fresh one from the last. */
    val snapshots: StateFlow<Long> = _snapshots.asStateFlow()

    // No buffer: an event counts as handled only once every subscriber has taken it.
    private val _events = MutableSharedFlow<StreamEvent>()
    val events: SharedFlow<StreamEvent> = _events.asSharedFlow()

    private var lastEventId: String? = null
    private var job: Job? = null
    private var attempt = 0
    private var inBackground = false

    /** Opens the stream, unless the app is in the background. */
    fun start() {
        if (job == null && !inBackground) job = scope.launch { loop() }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    /** Closes the stream; only [foreground] opens one again. */
    fun background() {
        inBackground = true
        stop()
        // The running turns are no longer up to date, so nothing may act as if they were.
        if (_status.value != ConnectionStatus.Unauthorized) _status.value = ConnectionStatus.Connecting
    }

    /** A new stream, and with it a new snapshot; nothing in the background. */
    fun refresh() {
        if (inBackground) return
        stop()
        attempt = 0
        start()
    }

    /**
     * A suspended app can be left with a socket that looks open and is dead:
     * drop it and reconnect from the bookmark.
     */
    fun foreground() {
        inBackground = false
        refresh()
    }

    /** Any RPC answer proves the server is up, so a stream in backoff reconnects right away. */
    fun noteReachable() {
        if (_status.value == ConnectionStatus.Offline) refresh()
    }

    private suspend fun loop() = coroutineScope {
        while (true) {
            ensureActive()
            if (_status.value != ConnectionStatus.Unauthorized) _status.value = ConnectionStatus.Connecting
            val outcome = connectOnce()
            ensureActive()
            when (outcome) {
                Outcome.Unauthorized -> {
                    _status.value = ConnectionStatus.Unauthorized
                    log.log("stream.unauthorized")
                    break
                }
                // A quick reconnect after a resume is not an outage.
                Outcome.Failed -> if (attempt >= 2) {
                    _status.value = ConnectionStatus.Offline
                    // Once an outage, however many retries it takes.
                    if (attempt == 2) log.log("stream.offline")
                }
                Outcome.Ended -> log.log("stream.ended")
            }
            val wait = minOf(10_000L, 250L shl minOf(attempt, 6))
            attempt++
            pause(wait)
        }
    }

    private enum class Outcome { Unauthorized, Failed, Ended }

    /** Reads one connection to its end, handling each block before the next is read. */
    private suspend fun connectOnce(): Outcome = coroutineScope {
        val request = try {
            Request.Builder()
                .url(StemClient.endpoint(creds.serverUrl, "events"))
                .header("Authorization", "Bearer ${creds.token}")
                .header("Accept", "text/event-stream")
                .apply { lastEventId?.let { header("Last-Event-ID", it) } }
                .build()
        } catch (_: StemFailure) {
            return@coroutineScope Outcome.Failed
        }
        val call = http.newCall(request)
        // A blocked read does not notice cancellation; closing the socket ends it.
        val closer = launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                awaitCancellation()
            } finally {
                call.cancel()
            }
        }
        var outcome = Outcome.Failed
        blocks(call) { outcome = it }.collect { handle(it) }
        closer.cancel()
        outcome
    }

    private fun blocks(call: Call, finished: (Outcome) -> Unit) = flow {
        var delivered = false
        try {
            call.execute().use { response ->
                when (response.code) {
                    200 -> {
                        val source = response.body.source()
                        val parser = SseParser()
                        while (true) {
                            val line = source.readUtf8Line() ?: break
                            val block = parser.feed(line) ?: continue
                            delivered = true
                            emit(block)
                        }
                        finished(Outcome.Ended)
                    }
                    401 -> finished(Outcome.Unauthorized)
                    else -> finished(Outcome.Failed)
                }
            }
        } catch (_: IOException) {
            finished(if (delivered) Outcome.Ended else Outcome.Failed)
        }
    }.flowOn(Dispatchers.IO).buffer(Channel.RENDEZVOUS)

    @Serializable
    private class Snapshot(
        val liveTurns: List<LiveTurnInfo>? = null,
        val execApprovals: List<ExecApprovalRequest>? = null,
    )

    private suspend fun handle(block: SseBlock) {
        val data = block.data ?: return
        val json = parse(data)
        when (block.event) {
            null -> {
                val channel = json.str("channel") ?: return skipped(data)
                val payload = json.obj("payload") ?: JsonNull
                if (channel == Channels.BACKEND_EVENT) trackLiveTurn(payload)
                _events.emit(StreamEvent.Push(channel, payload))
                // Bookmark only after the frame was delivered.
                block.id?.let { lastEventId = it }
            }
            "snapshot" -> {
                val snapshot = try {
                    StemJson.json.decodeFromString(Snapshot.serializer(), data)
                } catch (_: IllegalArgumentException) {
                    skipped(data)
                    Snapshot()
                }
                val turns = snapshot.liveTurns.orEmpty()
                _status.value = ConnectionStatus.Live
                log.log("stream.live")
                attempt = 0
                _liveTurns.value = turns.associate { it.threadId to it.turnId.orEmpty() }
                _snapshots.value++
                _events.emit(StreamEvent.Snapshot(turns, snapshot.execApprovals.orEmpty()))
            }
            "resync" -> {
                json.str("head")?.let { lastEventId = it }
                _events.emit(StreamEvent.Resync)
            }
            // Other control frames are requests for desktop devices.
        }
    }

    private fun skipped(data: String) = log.log("stream.unreadable", numbers = mapOf("chars" to data.length.toLong()))

    private fun parse(text: String): JsonElement? = try {
        StemJson.json.parseToJsonElement(text)
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun trackLiveTurn(envelope: JsonElement) {
        val method = envelope.str("method") ?: return
        val params = envelope.obj("params")
        val thread = params.str("threadId")
        when (method) {
            "item/started", "item/agentMessage/delta" -> {
                val turn = params.str("turnId")
                if (thread != null && turn != null) _liveTurns.value += thread to turn
            }
            "turn/completed", "turn/failed", "turn/aborted" ->
                if (thread != null) _liveTurns.value -= thread
            "process/exit" ->
                // An exit that names no thread took every turn with it.
                if (params is JsonObject && "threadId" in params) {
                    if (thread != null) _liveTurns.value -= thread
                } else {
                    _liveTurns.value = emptyMap()
                }
        }
    }
}
