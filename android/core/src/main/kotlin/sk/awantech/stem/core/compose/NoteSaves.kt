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
    drafts: DraftStore,
    copies: AttachmentFiles? = null,
    private val add: suspend (String, List<AttachedFile>) -> NoteResult,
) {
    private val saves = DraftCalls<NoteResult>(scope, drafts, copies) { it == NoteResult.Saved }

    /** The save of the draft [draftId] that is under way, if any. */
    fun running(draftId: String): Deferred<NoteResult>? = saves.running(draftId)

    /** Saves [draft] as a note, or joins the save of it already under way; [key] is as in [DraftCalls.run]. */
    fun save(draft: Draft, key: () -> String): Deferred<NoteResult> =
        saves.run(draft, key) { add(draft.text.trim(), draft.files) }
}
