package sk.awantech.stem.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sk.awantech.stem.core.attach.sweep
import sk.awantech.stem.core.chat.ApprovalStore
import sk.awantech.stem.core.chat.ChatController
import sk.awantech.stem.core.chat.ChatListStore
import sk.awantech.stem.core.compose.ComposerSettings
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.ServerSettings

/**
 * Everything that lives as long as one pairing: the client, the stream, the
 * shared lists and the sends, so that a send does not depend on a screen.
 *
 * [scope] must run on a single thread, and the functions here are called on it.
 */
class Session(
    val creds: Credentials,
    drafts: DraftStore,
    records: SendRecordStore,
    cache: ChatListCache,
    clock: Clock,
    private val log: EventLog,
    scope: CoroutineScope,
    /** The copies of attached files; without them a send with files is refused. */
    private val attachments: AttachmentFiles? = null,
    composerPrefs: ComposerPrefsStore = NoComposerPrefs,
) {
    // Every part runs under this job, so that closing the session stops all of them.
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val own = CoroutineScope(scope.coroutineContext + job)

    val client = StemClient(creds)
    val connection = Connection(creds, own, log = log)
    val chats = ChatListStore(client, connection, cache, creds.deviceId, own)
    val approvals = ApprovalStore(client, connection, own)

    /** Removes unnamed copies, off the session's thread since it reads every draft and record. */
    private val sweepCopies: () -> Unit = {
        if (attachments != null) own.launch(Dispatchers.IO) { sweep(attachments, drafts, records, clock.nowMs()) }
    }
    private val uploader = attachments?.let { FileUploader(client, it, connection, log, pause = { ms -> delay(ms) }) }

    val sends = SendManager(
        client, connection, records, drafts, clock, log, own,
        // A healthy stream sends no new snapshot by itself; a reconnect does.
        requestFreshSnapshot = { connection.refresh() },
        uploader = uploader,
        afterSettle = sweepCopies,
    )

    private val _channels = MutableStateFlow(emptySet<String>())

    /** The server's channels, for features an older server lacks. */
    val channels: StateFlow<Set<String>> = _channels.asStateFlow()

    private val _settings = MutableStateFlow<ServerSettings?>(null)
    val settings: StateFlow<ServerSettings?> = _settings.asStateFlow()

    val composer = ComposerSettings(client, composerPrefs, settings, own)

    private val _draftReturns = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /**
     * Emits when a call that outlives its screen gave text back into a stored draft, so that a
     * composer opened meanwhile shows it.
     */
    val draftReturns: SharedFlow<Unit> = _draftReturns.asSharedFlow()

    fun draftReturned() {
        _draftReturns.tryEmit(Unit)
    }

    private var started = false

    fun start() {
        if (started || !job.isActive) return
        started = true
        own.launch(start = CoroutineStart.UNDISPATCHED) {
            connection.events.collect {
                if (it is StreamEvent.Snapshot || it == StreamEvent.Resync) own.launch { refreshShared() }
            }
        }
        connection.start()
        sends.start()
        sweepCopies()
    }

    /** Runs on the session's scope, so that leaving a screen does not cancel what the user asked for. */
    fun launch(action: suspend () -> Unit) {
        own.launch { action() }
    }

    /** Stops the stream and all work; open sends stay recorded for the next session. */
    fun close() {
        connection.stop()
        job.cancel()
    }

    fun chat(threadId: String?, folderId: String?): ChatController = ChatController(
        threadId, folderId, client, connection, sends, chats, own,
        channels = channels,
        uploader = uploader,
        files = attachments,
        log = log,
        turnSettings = { composer.turn(it) },
    )

    private suspend fun refreshShared() {
        try {
            _channels.value = client.channels().toSet()
        } catch (_: StemFailure) {
            // The last list stays.
        }
        try {
            _settings.value = client.call(Channels.SETTINGS_GET, emptyList(), ServerSettings.serializer())
        } catch (_: StemFailure) {
            // The last settings stay.
            return
        }
        composer.refreshModels()
    }
}
