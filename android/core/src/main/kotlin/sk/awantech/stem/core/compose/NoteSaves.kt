package sk.awantech.stem.core.compose

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import java.io.IOException

/**
 * Note saves, run on [scope] so that leaving a screen does not cancel one: a
 * note the server kept always takes its draft out of [drafts]. [scope] must run
 * on a single thread, and the functions here are called on it.
 */
class NoteSaves(
    private val scope: CoroutineScope,
    private val drafts: DraftStore,
    private val add: suspend (String, List<AttachedFile>) -> NoteResult,
) {
    private val saves = mutableMapOf<String, Deferred<NoteResult>>()

    /** The save of the draft [draftId] that is under way, if any. */
    fun running(draftId: String): Deferred<NoteResult>? = saves[draftId]

    /**
     * Saves [draft] as a note, or joins the save of it already under way. [key]
     * answers where the draft is stored, which changes when a new chat gets its thread.
     */
    fun save(draft: Draft, key: () -> String): Deferred<NoteResult> {
        saves[draft.id]?.let { return it }
        val sentKey = key()
        val save = scope.async(start = CoroutineStart.LAZY) {
            try {
                val result = add(draft.text.trim(), draft.files)
                if (result == NoteResult.Saved) {
                    forget(sentKey, draft.id)
                    forget(key(), draft.id)
                }
                result
            } finally {
                saves.remove(draft.id)
            }
        }
        saves[draft.id] = save
        save.start()
        return save
    }

    private fun forget(key: String, draftId: String) {
        try {
            drafts.delete(key, draftId)
        } catch (_: IOException) {
            // The screen's own clear reports a store that cannot be written.
        }
    }
}
