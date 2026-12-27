package sk.awantech.stem

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.ChatListCache
import sk.awantech.stem.core.ComposerPrefsStore
import sk.awantech.stem.core.CredentialStore
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.attach.sweep
import sk.awantech.stem.core.net.PairLink
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StemFailure
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.restore
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.ui.chat.shownReplies
import sk.awantech.stem.ui.mdx.DiagramOutcomes
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * Which server this phone is paired with: pairing, switching and unpairing,
 * and what each leaves on the phone.
 *
 * [scope] must run on a single thread, and the functions here are called on it.
 */
class Pairing(
    private val credentials: CredentialStore,
    private val drafts: DraftStore,
    private val records: SendRecordStore,
    private val cache: ChatListCache,
    private val attachments: AttachmentFiles,
    /** Where a photo from the camera waits until it is imported. */
    private val cameraShot: File,
    /** Where pictures handed to other apps are copied. */
    private val sharedPictures: File,
    private val composerPrefs: ComposerPrefsStore,
    private val formDrafts: FormDraftStore,
    private val scope: CoroutineScope,
    private val allowLoopbackHttp: Boolean,
    /** Makes and starts the session of a pairing. */
    private val openSession: (Credentials) -> Session,
    /** The pairing the open screens belonged to is gone. */
    private val onForgotten: () -> Unit,
) {
    private val _session = MutableStateFlow(credentials.load()?.let(openSession))
    val session: StateFlow<Session?> = _session.asStateFlow()

    /** One attempt at a time, so that two cannot both replace the same pairing. */
    private val connecting = Mutex()

    /**
     * Pairs with the server, leaving the one paired now, if any, only once the
     * new one has accepted the code. Returns why it failed, or null.
     */
    suspend fun connect(serverUrl: String, code: String): Problem? =
        // In the app's scope: the code is used up once sent, so a screen that
        // goes away must not lose the answer.
        scope.async { connecting.withLock { replace(PairLink.normalizeUrl(serverUrl), code) } }.await()

    private suspend fun replace(url: String, code: String): Problem? {
        PairLink.validate(url, allowLoopbackHttp)?.let { return it }
        val paired = try {
            StemClient.pair(url, code)
        } catch (e: StemFailure) {
            return e.problem
        }
        val old = _session.value
        // Sends must be out of the way before the new credentials are on disk:
        // whatever is recorded then goes to the new server at the next start.
        val left = records.all()
        if (old != null) {
            records.clearAll()
        } else {
            // Left by a pairing that was lost rather than removed. Those for this
            // server wait for the user; no other server may get them. Another
            // address may still be the same server, so their text goes back to
            // its draft instead of being lost, unless it came from a component
            // of a reply, whose text is never put into a field.
            val server = paired.serverUrl.toHttpUrlOrNull()
            val (same, other) = left.partition { it.serverUrl?.toHttpUrlOrNull() == server }
            other.forEach {
                if (it.restoreOnRefuse) drafts.restore(it)
                records.delete(it.turnId)
            }
            // The drafts now name the files of those sends, so their copies stay.
            sweep(attachments, drafts, records, System.currentTimeMillis())
            same.filter { it.state == SendRecord.State.Sending }.forEach {
                records.save(it.copy(state = SendRecord.State.AskUser, reason = SendRecord.AskReason.TooOld))
            }
        }
        try {
            credentials.save(paired)
        } catch (e: Exception) {
            if (e !is IOException && e !is GeneralSecurityException) throw e
            left.forEach(records::save)
            return Problem.PairingNotSaved
        }
        if (old != null) {
            leave(old)
            onForgotten()
        }
        _session.value = openSession(paired)
        return null
    }

    fun unpair() {
        val old = _session.value ?: return
        leave(old)
        records.clearAll()
        credentials.clear()
        _session.value = null
        onForgotten()
    }

    /** Ends [old] and removes what was stored for it, apart from the credentials and the sends. */
    private fun leave(old: Session) {
        // Not waited for, and not in the session's scope, which closes now.
        scope.launch {
            try {
                old.client.run(Channels.DEVICES_REVOKE, listOf(JsonPrimitive(old.creds.deviceId)))
            } catch (_: StemFailure) {
                // The server keeps the device; it can be removed there.
            }
        }
        old.close()
        drafts.clearAll()
        attachments.clearAll()
        cameraShot.delete()
        sharedPictures.deleteRecursively()
        cache.clear()
        composerPrefs.clear()
        formDrafts.clear()
        DiagramOutcomes.clear()
        shownReplies.clear()
    }
}
