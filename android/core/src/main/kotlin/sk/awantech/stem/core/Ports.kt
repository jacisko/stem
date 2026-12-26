package sk.awantech.stem.core

import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.ComposerChoices
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.Credentials
import java.io.File

// What this module needs from the device it runs on. The app implements these.

/** The pairing with a server. */
interface CredentialStore {
    fun load(): Credentials?
    fun save(c: Credentials)
    fun clear()
}

/** What the composer's controls are set to. */
interface ComposerPrefsStore {
    fun load(): ComposerChoices?
    fun save(c: ComposerChoices)
    fun clear()
}

/** Keeps nothing, for a caller with nowhere to save the choices. */
object NoComposerPrefs : ComposerPrefsStore {
    override fun load(): ComposerChoices? = null
    override fun save(c: ComposerChoices) = Unit
    override fun clear() = Unit
}

/** What has been picked and typed into the forms of replies, one draft per form. */
interface FormDraftStore {
    fun load(key: String): FormDraft?

    /** Nothing is kept for an empty key. */
    fun save(key: String, draft: FormDraft)

    fun clear()

    /** Counted up by each [clear], so that a writer can tell the store was cleared under it. */
    val generation: Int
}

/** Unsent messages, one per key. */
interface DraftStore {
    fun load(key: String): Draft?

    /** Every stored draft, under whatever key. */
    fun all(): List<Draft>

    fun save(key: String, draft: Draft)

    /** Removes the draft only if the stored one still has [draftId], so a newer one survives. */
    fun delete(key: String, draftId: String): Boolean

    fun clearAll()
}

/** Sends the server has not yet been seen to take or refuse, keyed by turn id. */
interface SendRecordStore {
    fun all(): List<SendRecord>
    fun save(r: SendRecord)
    fun delete(turnId: String)
    fun clearAll()
}

/** The copies the app keeps of attached files, each named by an id. */
interface AttachmentFiles {
    /** The copy, or null if it is no longer there. */
    fun file(id: String): File?

    /** Every copy's id and the time it was last written. */
    fun ids(): Map<String, Long>

    fun delete(id: String)
    fun clearAll()
}

/** The last chat list each pairing saw. */
interface ChatListCache {
    fun load(deviceId: String): ChatListResult?
    fun save(deviceId: String, r: ChatListResult)
    fun clear()
}

interface Clock {
    /** Wall time; the user or the network can set it back or forward. */
    fun nowMs(): Long

    /** Time that has passed, from any origin; it never goes back while the process lives. */
    fun elapsedMs(): Long
}

/** Takes only names, ids and numbers, so that no message text can reach a log. */
interface EventLog {
    fun log(event: String, ids: Map<String, String> = emptyMap(), numbers: Map<String, Long> = emptyMap())
}

internal object NoEventLog : EventLog {
    override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) = Unit
}
