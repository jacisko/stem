package sk.awantech.stem.storage

import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.wire.StemJson
import java.io.File

/** One file per draft key in [dir]. */
class FileDraftStore(private val dir: File, private val log: EventLog? = null) : DraftStore {
    override fun load(key: String): Draft? = read(file(key))

    override fun all(): List<Draft> =
        dir.listFiles().orEmpty().filter { it.name.endsWith(".json") }.mapNotNull(::read)

    /** A draft with nothing in it leaves no file. */
    override fun save(key: String, draft: Draft) {
        if (draft.isEmpty) {
            AtomicFiles.delete(file(key))
            return
        }
        AtomicFiles.write(file(key), StemJson.json.encodeToString(Draft.serializer(), draft).encodeToByteArray())
    }

    override fun delete(key: String, draftId: String): Boolean {
        if (load(key)?.id != draftId) return false
        AtomicFiles.delete(file(key))
        return true
    }

    override fun clearAll() {
        dir.deleteRecursively()
    }

    private fun read(file: File): Draft? = AtomicFiles.read(
        file,
        { StemJson.json.decodeFromString(Draft.serializer(), it.decodeToString()) },
        log,
    )

    private fun file(key: String) = File(dir, key.replace(':', '_') + ".json")
}
