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
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.sweep
import sk.awantech.stem.core.attach.uploadFiles
import sk.awantech.stem.core.chat.ApprovalStore
import sk.awantech.stem.core.chat.ChatController
import sk.awantech.stem.core.chat.ChatListStore
import sk.awantech.stem.core.chat.ChatRetract
import sk.awantech.stem.core.chat.LearnResult
import sk.awantech.stem.core.compose.ComposerSettings
import sk.awantech.stem.core.compose.DraftCalls
import sk.awantech.stem.core.compose.NoteResult
import sk.awantech.stem.core.compose.NoteSaves
import sk.awantech.stem.core.image.ImageLoader
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.ImageData
import sk.awantech.stem.core.wire.MemoryNoteResult
import sk.awantech.stem.core.wire.Persona
import sk.awantech.stem.core.wire.ServerSettings
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.TurnAttachment
import java.io.File
import java.io.IOException
import java.util.Base64

/** The largest RPC body the server reads. */
private const val MAX_RPC_BODY_BYTES = 25L * 1024 * 1024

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

    val canShowGenerated: StateFlow<Boolean> = lists(Channels.CHATS_IMAGE)
    val canShowRemote: StateFlow<Boolean> = lists(Channels.CHATS_REMOTE_IMAGE)

    val images = ImageLoader(
        own,
        fetchGenerated = { threadId, imageId ->
            client.call(Channels.CHATS_IMAGE, strings(threadId, imageId), ImageData.serializer().nullable)
        },
        fetchRemote = { threadId, url ->
            client.call(Channels.CHATS_REMOTE_IMAGE, strings(threadId, url), String.serializer().nullable)
        },
    )

    private val _settings = MutableStateFlow<ServerSettings?>(null)
    val settings: StateFlow<ServerSettings?> = _settings.asStateFlow()

    private val _personas = MutableStateFlow(emptyList<Persona>())
    val personas: StateFlow<List<Persona>> = _personas.asStateFlow()

    private val _chatPersonas = MutableStateFlow(emptyList<Persona>())

    /** The personas a phone may start a chat as; the server refuses the others. */
    val chatPersonas: StateFlow<List<Persona>> = _chatPersonas.asStateFlow()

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

    /** Stop and edit; it outlives the screen that asked for it. */
    val retract = ChatRetract(client, sends, chats, drafts, log, own, ::draftReturned)

    val notes = NoteSaves(own, drafts, attachments, ::addNote)

    /** `/learn` calls under way. The draft is used up whatever the answer. */
    val learns = DraftCalls<LearnResult>(own, drafts, attachments) { true }

    private var started = false

    fun start() {
        if (started || !job.isActive) return
        started = true
        own.launch(start = CoroutineStart.UNDISPATCHED) {
            connection.events.collect {
                if (it is StreamEvent.Snapshot || it == StreamEvent.Resync) own.launch { refreshShared() }
                if (it is StreamEvent.Push && it.channel == Channels.PERSONAS_CHANGED) own.launch { loadPersonas() }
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
        threadId, folderId, client, connection, sends, chats, own, retract,
        channels = channels,
        uploader = uploader,
        files = attachments,
        log = log,
        turnSettings = { composer.turn(it) },
    )

    /**
     * Saves [text] to memory without a chat turn, with the pictures of [images] in the
     * request itself. A picture whose copy cannot be read is left out.
     */
    suspend fun addNote(text: String, images: List<AttachedFile>): NoteResult {
        val files = images.uploadFiles()
        if (files.any { !it.mime.startsWith("image/") }) return NoteResult.NotPictures
        val args = withContext(Dispatchers.IO) { noteArgs(text, files) } ?: return NoteResult.TooLarge
        log.log("note.add", numbers = mapOf("pictures" to args.pictures.toLong()))
        return try {
            // The body with its pictures is turned into JSON where the call is made.
            val answer = withContext(Dispatchers.IO) {
                client.call(Channels.MEMORY_ADD_NOTE, args.values, MemoryNoteResult.serializer())
            }
            if (answer.saved) NoteResult.Saved else NoteResult.NotSaved(answer.reason)
        } catch (e: StemFailure) {
            NoteResult.Failed(e.problem)
        }
    }

    private class NoteArgs(val values: List<JsonElement>, val pictures: Int)

    /**
     * What `memory:addNote` is called with, or null if the request would be over the
     * server's limit. The size is worked out before any copy is read, so that files
     * too large to send are never held in memory.
     */
    private fun noteArgs(text: String, files: List<AttachedFile>): NoteArgs? {
        val found = files.mapNotNull { file -> attachments?.file(file.id)?.let { file to it } }
        fun args(data: (File) -> String?): NoteArgs {
            val inline = found.mapNotNull { (file, copy) ->
                data(copy)?.let { TurnAttachment(file.name, dataBase64 = it, mime = file.mime) }
            }
            val note = JsonPrimitive(text)
            if (files.isEmpty()) return NoteArgs(listOf(note), 0)
            val pictures = StemJson.json.encodeToJsonElement(ListSerializer(TurnAttachment.serializer()), inline)
            return NoteArgs(listOf(note, pictures), inline.size)
        }
        // Base64 needs no escaping in JSON, so its length adds to that of the body around it.
        val around = StemClient.rpcBody(Channels.MEMORY_ADD_NOTE, args { "" }.values).toString().encodeToByteArray().size
        val data = found.sumOf { (_, copy) -> (copy.length() + 2) / 3 * 4 }
        if (around + data > MAX_RPC_BODY_BYTES) return null
        return args { copy ->
            try {
                Base64.getEncoder().encodeToString(copy.readBytes())
            } catch (_: IOException) {
                null
            }
        }
    }

    private fun lists(channel: String): StateFlow<Boolean> =
        channels.map { channel in it }.stateIn(own, SharingStarted.Eagerly, false)

    private fun strings(vararg values: String): List<JsonElement> = values.map(::JsonPrimitive)

    private suspend fun refreshShared() {
        try {
            _channels.value = client.channels().toSet()
        } catch (_: StemFailure) {
            // The last list stays.
        }
        loadPersonas()
        try {
            _settings.value = client.call(Channels.SETTINGS_GET, emptyList(), ServerSettings.serializer())
        } catch (_: StemFailure) {
            // The last settings stay.
            return
        }
        composer.refreshModels()
    }

    private suspend fun loadPersonas() {
        val loaded = try {
            client.call(Channels.PERSONAS_LIST, emptyList(), ListSerializer(Persona.serializer()))
        } catch (_: StemFailure) {
            // The last list stays.
            return
        }
        _personas.value = loaded
        _chatPersonas.value = loaded.filter { it.clients == true }
    }
}
