package sk.awantech.stem.core.fake

import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.ChatListCache
import sk.awantech.stem.core.Clock
import sk.awantech.stem.core.ComposerPrefsStore
import sk.awantech.stem.core.CredentialStore
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.ComposerChoices
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.Credentials
import java.io.File
import java.io.IOException

class MemoryCredentialStore : CredentialStore {
    private var stored: Credentials? = null

    override fun load(): Credentials? = stored

    override fun save(c: Credentials) {
        stored = c
    }

    override fun clear() {
        stored = null
    }
}

class MemoryComposerPrefs : ComposerPrefsStore {
    private var stored: ComposerChoices? = null

    override fun load(): ComposerChoices? = stored

    override fun save(c: ComposerChoices) {
        stored = c
    }

    override fun clear() {
        stored = null
    }
}

class MemoryFormDrafts : FormDraftStore {
    private val drafts = mutableMapOf<String, FormDraft>()
    override var generation = 0
        private set

    override fun load(key: String): FormDraft? = drafts[key]

    override fun save(key: String, draft: FormDraft) {
        if (key.isNotEmpty()) drafts[key] = draft
    }

    override fun clear() {
        drafts.clear()
        generation++
    }
}

class MemoryDraftStore : DraftStore {
    private val drafts = mutableMapOf<String, Draft>()

    override fun load(key: String): Draft? = drafts[key]

    override fun all(): List<Draft> = drafts.values.toList()

    /** Makes [save] fail as a full phone does. */
    var refuseSaves = false

    override fun save(key: String, draft: Draft) {
        if (refuseSaves) throw IOException("full")
        drafts[key] = draft
    }

    override fun delete(key: String, draftId: String): Boolean {
        if (drafts[key]?.id != draftId) return false
        drafts.remove(key)
        return true
    }

    override fun clearAll() = drafts.clear()
}

class MemorySendRecordStore : SendRecordStore {
    private val records = linkedMapOf<String, SendRecord>()

    override fun all(): List<SendRecord> = records.values.toList()

    override fun save(r: SendRecord) {
        records[r.turnId] = r
    }

    override fun delete(turnId: String) {
        records.remove(turnId)
    }

    override fun clearAll() = records.clear()
}

/** Copies kept as real files in [dir], each named by its id, so that they can be uploaded. */
class MemoryAttachmentFiles(private val dir: File) : AttachmentFiles {
    fun put(id: String, bytes: ByteArray, ageMs: Long = 0) {
        val file = File(dir, id)
        file.writeBytes(bytes)
        file.setLastModified(System.currentTimeMillis() - ageMs)
    }

    override fun file(id: String): File? = File(dir, id).takeIf { it.isFile }

    override fun ids(): Map<String, Long> = dir.listFiles().orEmpty().associate { it.name to it.lastModified() }

    override fun delete(id: String) {
        File(dir, id).delete()
    }

    override fun clearAll() {
        dir.listFiles().orEmpty().forEach { it.delete() }
    }
}

class MemoryChatListCache : ChatListCache {
    private val lists = mutableMapOf<String, ChatListResult>()

    override fun load(deviceId: String): ChatListResult? = lists[deviceId]

    override fun save(deviceId: String, r: ChatListResult) {
        lists[deviceId] = r
    }

    override fun clear() = lists.clear()
}

class MemoryEventLog : EventLog {
    data class Entry(val event: String, val ids: Map<String, String>, val numbers: Map<String, Long>)

    val entries = mutableListOf<Entry>()

    override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) {
        entries.add(Entry(event, ids, numbers))
    }
}

/** Setting [now] alone changes the wall clock; [advance] lets time pass. */
class FakeClock(var now: Long) : Clock {
    var elapsed = 0L

    override fun nowMs(): Long = now

    override fun elapsedMs(): Long = elapsed

    fun advance(ms: Long) {
        now += ms
        elapsed += ms
    }
}
