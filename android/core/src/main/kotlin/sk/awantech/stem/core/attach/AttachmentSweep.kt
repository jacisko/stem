package sk.awantech.stem.core.attach

import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.SendRecordStore

/** Removes the copies that no draft and no send names and that are older than the sweep age. */
fun sweep(files: AttachmentFiles, drafts: DraftStore, records: SendRecordStore, nowMs: Long) {
    // Sends and drafts change while this reads. An attachment moving between a draft
    // and a record is written to its new place before the old one goes, so reading the
    // drafts on both sides of a read of the records sees it whichever way it moves. A
    // record moving to a new turn id can be missing from one listing of the records,
    // having been written after the listing and the old one removed before it was
    // read; the second listing has it.
    val draftsBefore = drafts.all().flatMap { it.files }
    val sending = records.all().flatMap { it.entries }
    val draftsAfter = drafts.all().flatMap { it.files }
    val sendingAfter = records.all().flatMap { it.entries }
    // A PDF in page mode names its own copy and those of its pages.
    val named = (draftsBefore + sending + draftsAfter + sendingAfter)
        .flatMap { listOf(it) + it.pages.orEmpty() }
        .mapTo(HashSet()) { it.id }
    files.ids().forEach { (id, writtenMs) ->
        if (id !in named && writtenMs < nowMs - AttachmentLimits.SWEEP_AGE_MS) files.delete(id)
    }
}
