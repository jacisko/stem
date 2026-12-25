package sk.awantech.stem.storage

import kotlinx.serialization.builtins.ListSerializer
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.mdx.SavedFormDraft
import sk.awantech.stem.core.wire.StemJson
import java.io.File
import java.io.IOException

/** Form drafts, the newest [MAX_DRAFTS] of them, in [file]. */
class FileFormDrafts(private val file: File, private val log: EventLog? = null) : FormDraftStore {
    /** Newest first. Read once, because forms are looked up each time they are drawn. */
    private val drafts by lazy {
        AtomicFiles.read(file, { StemJson.json.decodeFromString(LIST, it.decodeToString()) }, log)
            .orEmpty()
            .toMutableList()
    }

    override fun load(key: String): FormDraft? = drafts.firstOrNull { it.key == key }?.draft

    /** Called straight from a tap, so a failed write is only noted: the draft still holds until the app ends. */
    override fun save(key: String, draft: FormDraft) {
        if (key.isEmpty()) return
        drafts.removeAll { it.key == key }
        drafts.add(0, SavedFormDraft(key, draft))
        while (drafts.size > MAX_DRAFTS) drafts.removeAt(drafts.lastIndex)
        try {
            AtomicFiles.write(file, StemJson.json.encodeToString(LIST, drafts).encodeToByteArray())
        } catch (_: IOException) {
            log?.log("storage.write_failed", ids = mapOf("file" to file.name))
        }
    }

    override var generation = 0
        private set

    override fun clear() {
        generation++
        drafts.clear()
        AtomicFiles.delete(file)
        // A copy set aside as unreadable still holds typed answers.
        file.parentFile?.listFiles { f -> f.name.startsWith("${file.name}.broken-") }?.forEach { it.delete() }
    }

    private companion object {
        const val MAX_DRAFTS = 200
        val LIST = ListSerializer(SavedFormDraft.serializer())
    }
}
