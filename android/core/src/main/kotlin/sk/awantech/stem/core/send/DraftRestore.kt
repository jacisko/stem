package sk.awantech.stem.core.send

import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.mergeInFront
import sk.awantech.stem.core.chat.Draft
import java.util.UUID

/**
 * Puts the text and files of [record] back in front of what its field holds now, marked
 * with the turn it came from. The record is then the only copy of them, so
 * this runs before the record is deleted.
 */
fun DraftStore.restore(record: SendRecord) {
    val merged = mergeInFront(record.input.input, record.entries, load(record.draftKey))
    save(
        record.draftKey,
        Draft(UUID.randomUUID().toString(), merged.text, restoredFromTurnId = record.turnId, files = merged.files),
    )
}
