package sk.awantech.stem.storage

import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.StemJson
import java.io.File

/** One file per unsettled send in [dir], named by its turn id. */
class FileSendRecordStore(private val dir: File, private val log: EventLog? = null) : SendRecordStore {
    /** Oldest first. */
    override fun all(): List<SendRecord> = dir.listFiles { file -> file.name.endsWith(".json") }
        .orEmpty()
        .mapNotNull { file ->
            AtomicFiles.read(
                file,
                { StemJson.json.decodeFromString(SendRecord.serializer(), it.decodeToString()) },
                log,
            )
        }
        .sortedBy { it.firstAttemptMs }

    override fun save(r: SendRecord) {
        AtomicFiles.write(file(r.turnId), StemJson.json.encodeToString(SendRecord.serializer(), r).encodeToByteArray())
    }

    override fun delete(turnId: String) = AtomicFiles.delete(file(turnId))

    override fun clearAll() {
        dir.deleteRecursively()
    }

    private fun file(turnId: String) = File(dir, "$turnId.json")
}
