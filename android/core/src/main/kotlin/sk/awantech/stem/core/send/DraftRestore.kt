package sk.awantech.stem.core.send

import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.mergeInFront
import sk.awantech.stem.core.chat.Draft
import java.util.UUID

/**
 * Puts the text and files of [record] back in front of what its field holds now, marked
 * with the turn it came from. The record is then the only copy of them, so
 * this runs before the record is deleted. A stored draft keeps its own persona
 * and privacy; without one they come from the record.
 */
fun DraftStore.restore(record: SendRecord) {
    val stored = load(record.draftKey)
    val merged = mergeInFront(record.input.input, record.entries, stored)
    save(
        record.draftKey,
        Draft(
            UUID.randomUUID().toString(),
            merged.text,
            restoredFromTurnId = record.turnId,
            files = merged.files,
            personaId = if (stored != null) stored.personaId else record.input.personaId,
            isPrivate = stored?.isPrivate ?: (record.input.private == true),
        ),
    )
}
