package sk.awantech.stem.core.compose

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft

/**
 * Note saves, run on [scope] so that leaving a screen does not cancel one: a
 * note the server kept always takes its draft out of [drafts], and the draft's
 * copies out of [copies]. [scope] must run on a single thread, and the functions
 * here are called on it.
 */
class NoteSaves(
    scope: CoroutineScope,
    private val drafts: DraftStore,
    private val copies: AttachmentFiles? = null,
    private val add: suspend (String, List<AttachedFile>) -> NoteResult,
) {
    private val saves = DraftCalls<NoteResult>(scope, drafts) { it == NoteResult.Saved }

    /** The save of the draft [draftId] that is under way, if any. */
    fun running(draftId: String): Deferred<NoteResult>? = saves.running(draftId)

    /** Saves [draft] as a note, or joins the save of it already under way; [key] is as in [DraftCalls.run]. */
    fun save(draft: Draft, key: () -> String): Deferred<NoteResult> {
        val sentKey = key()
        return saves.run(draft, key) {
            add(draft.text.trim(), draft.files).also {
                if (it == NoteResult.Saved) deleteCopies(draft, listOf(sentKey, key()))
            }
        }
    }

    /** The draft goes as a whole, with what was attached to it while the save was under way. */
    private fun deleteCopies(sent: Draft, keys: List<String>) {
        if (copies == null) return
        val stored = keys.mapNotNull { drafts.load(it) }.filter { it.id == sent.id }
        (sent.files + stored.flatMap { it.files })
            // A PDF sent as pages has a copy of its own besides theirs.
            .flatMap { listOf(it) + it.pages.orEmpty() }
            .map { it.id }
            .distinct()
            .forEach(copies::delete)
    }
}
