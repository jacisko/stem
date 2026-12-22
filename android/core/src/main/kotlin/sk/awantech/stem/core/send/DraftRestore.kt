package sk.awantech.stem.core.send

import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.chat.Draft
import java.util.UUID

/**
 * Puts the text of [record] back in front of what its field holds now, marked
 * with the turn it came from. The record is then the only copy of the text, so
 * this runs before the record is deleted.
 */
fun DraftStore.restore(record: SendRecord) {
    val current = load(record.draftKey)?.text.orEmpty()
    val sent = record.input.input
    val text = if (current.isEmpty()) sent else "$sent\n$current"
    save(record.draftKey, Draft(UUID.randomUUID().toString(), text, restoredFromTurnId = record.turnId))
}
