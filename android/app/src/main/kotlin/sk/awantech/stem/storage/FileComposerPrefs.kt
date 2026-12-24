package sk.awantech.stem.storage

import sk.awantech.stem.core.ComposerPrefsStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.compose.ComposerChoices
import sk.awantech.stem.core.wire.StemJson
import java.io.File
import java.io.IOException

/** The composer's choices, in [file]. */
class FileComposerPrefs(private val file: File, private val log: EventLog? = null) : ComposerPrefsStore {
    override fun load(): ComposerChoices? = AtomicFiles.read(
        file,
        { StemJson.json.decodeFromString(ComposerChoices.serializer(), it.decodeToString()) },
        log,
    )

    /** Called straight from a tap, so a failed write is only noted: the choice still holds until the app ends. */
    override fun save(c: ComposerChoices) {
        try {
            AtomicFiles.write(file, StemJson.json.encodeToString(ComposerChoices.serializer(), c).encodeToByteArray())
        } catch (_: IOException) {
            log?.log("storage.write_failed", ids = mapOf("file" to file.name))
        }
    }

    override fun clear() = AtomicFiles.delete(file)
}
