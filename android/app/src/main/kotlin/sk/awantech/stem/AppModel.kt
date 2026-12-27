package sk.awantech.stem

import android.app.Application
import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import sk.awantech.stem.attach.Importer
import sk.awantech.stem.core.Clock
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.net.PairLink
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.storage.FileAttachmentStore
import sk.awantech.stem.storage.FileChatListCache
import sk.awantech.stem.storage.FileComposerPrefs
import sk.awantech.stem.storage.FileDraftStore
import sk.awantech.stem.storage.FileEventLog
import sk.awantech.stem.storage.FileFormDrafts
import sk.awantech.stem.storage.FileSendRecordStore
import sk.awantech.stem.storage.KeystoreCredentialStore
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.chat.SHARED_PICTURES
import java.io.File
import java.io.IOException

/**
 * A write that fails in the background, such as on a full disk while a send is
 * being delivered, is noted and the app goes on. The exception's message is left
 * out, since it can quote a file. Anything else is a bug and still ends the app.
 */
internal fun storageFailureHandler(log: EventLog) = CoroutineExceptionHandler { _, e ->
    if (e !is IOException) throw e
    log.log("storage.write_failed")
}

/** Root state: the pairing and the open screens. Lives as long as the process. */
class AppModel(app: Application) {
    private val log = FileEventLog(File(app.filesDir, "events.log"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + storageFailureHandler(log))
    private val exports = File(app.cacheDir, "logs")
    private val preferences = app.getSharedPreferences("stem", Context.MODE_PRIVATE)

    /** The open screens, the chat list first; never empty. */
    val backStack: SnapshotStateList<Route> = mutableStateListOf(Route.Chats)

    private val _pendingPairLink = MutableStateFlow<Pair<String, String>?>(null)

    /** Server address and code from a `stem://pair` link that no screen has taken yet. */
    val pendingPairLink: StateFlow<Pair<String, String>?> = _pendingPairLink.asStateFlow()

    private val _pendingShare = MutableStateFlow<List<Uri>>(emptyList())

    /** What another app shared that the new chat's screen has not taken yet. */
    val pendingShare: StateFlow<List<Uri>> = _pendingShare.asStateFlow()

    private val pairing: Pairing

    /** Unsent messages, shared by the composers and the sends. */
    val drafts: DraftStore

    /** Picks and typed answers of the forms in replies. */
    val formDrafts: FormDraftStore

    /** Copies what the composer attaches into the app's own files. */
    val importer: Importer

    val session: StateFlow<Session?>

    private var foreground = false

    init {
        drafts = FileDraftStore(File(app.filesDir, "drafts"), log)
        val records = FileSendRecordStore(File(app.filesDir, "sends"), log)
        val cache = FileChatListCache(File(app.cacheDir, "chat-list"), log)
        val attachments = FileAttachmentStore(File(app.filesDir, "attachments"))
        importer = Importer(app, attachments)
        val composerPrefs = FileComposerPrefs(File(app.filesDir, "composer.json"), log)
        formDrafts = FileFormDrafts(File(app.filesDir, "form-drafts.json"), log)
        // Copies made for sharing have served their purpose once the app starts again.
        val sharedPictures = File(app.cacheDir, SHARED_PICTURES).apply { deleteRecursively() }
        val clock = DeviceClock()
        pairing = Pairing(
            credentials = KeystoreCredentialStore(app, log),
            drafts = drafts,
            records = records,
            cache = cache,
            attachments = attachments,
            cameraShot = importer.cameraShot,
            sharedPictures = sharedPictures,
            composerPrefs = composerPrefs,
            formDrafts = formDrafts,
            scope = scope,
            allowLoopbackHttp = BuildConfig.DEBUG,
            openSession = {
                Session(it, drafts, records, cache, clock, log, scope, attachments, composerPrefs).apply {
                    // The process can start, and a code be accepted, with no screen showing.
                    if (!foreground) connection.background()
                    start()
                }
            },
            onForgotten = {
                _pendingShare.value = emptyList()
                showScreens(emptyList())
            },
        )
        session = pairing.session
        if (session.value != null) restoreScreens()
        scope.launch {
            snapshotFlow { backStack.toList() }.collect { screens ->
                preferences.edit().putString(SCREENS, screens.joinToString("\n") { it.saved() }).apply()
            }
        }
        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                foreground = true
                session.value?.connection?.foreground()
            }

            override fun onStop(owner: LifecycleOwner) {
                foreground = false
                session.value?.connection?.background()
            }
        })
    }

    /** Returns why pairing failed, or null. */
    suspend fun pair(serverUrl: String, code: String): Problem? = pairing.connect(serverUrl, code)

    /** Moves to another server; a code it does not accept leaves the pairing as it is. */
    suspend fun switchServer(serverUrl: String, code: String): Problem? = pairing.connect(serverUrl, code)

    fun unpair() = pairing.unpair()

    /**
     * A copy of the log, in the one folder that is shared with other apps.
     * Throws [IOException] when it cannot be written.
     */
    fun exportLog(): File = log.export().copyTo(File(exports, "stem-log.txt"), overwrite = true)

    /**
     * A `stem://pair` link never pairs by itself: anything can open one, and
     * pairing to a stranger's server would send them every message. It only
     * fills in the pair screen, or asks first.
     */
    fun handleLink(uri: String) {
        val link = PairLink.parse(uri)
        if (link != null) {
            _pendingPairLink.value = link
            return
        }
        val route = Route.fromLink(uri) ?: return
        if (session.value != null) showScreens(listOf(route))
    }

    fun takePairLink() {
        _pendingPairLink.value = null
    }

    /**
     * Opens the new chat for the files another app shared; its screen adds them
     * to the draft. Without a pairing the pair screen shows and they are dropped.
     */
    fun handleShare(uris: List<Uri>) {
        if (uris.isEmpty() || session.value == null) return
        // Added to what is still waiting, which an import under way takes off one by one.
        _pendingShare.value += uris
        showScreens(listOf(Route.NewChat(folderId = null)))
    }

    /** The new chat's screen is done with [uri]. */
    fun takeShare(uri: Uri) {
        _pendingShare.value -= uri
    }

    /** Replaces the screens above the chat list. */
    private fun showScreens(above: List<Route>) = Snapshot.withMutableSnapshot {
        backStack.clear()
        backStack.add(Route.Chats)
        backStack.addAll(above)
    }

    /** Android ends a backgrounded app whenever it wants memory; the open screens come back. */
    private fun restoreScreens() {
        val saved = preferences.getString(SCREENS, null) ?: return
        showScreens(saved.split('\n').mapNotNull(Route::fromSaved).filter { it != Route.Chats })
    }

    private companion object {
        const val SCREENS = "openScreens"
    }
}
