package sk.awantech.stem.core.fake

import sk.awantech.stem.core.ChatListCache
import sk.awantech.stem.core.Clock
import sk.awantech.stem.core.CredentialStore
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.Credentials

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

class MemoryDraftStore : DraftStore {
    private val drafts = mutableMapOf<String, Draft>()

    override fun load(key: String): Draft? = drafts[key]

    override fun save(key: String, draft: Draft) {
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
