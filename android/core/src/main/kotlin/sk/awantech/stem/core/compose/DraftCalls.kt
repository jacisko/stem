package sk.awantech.stem.core.compose

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import sk.awantech.stem.core.AttachmentFiles
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import java.io.IOException

/**
 * Calls that use up a draft, run on [scope] so that leaving a screen does not
 * cancel one: a call whose result [spends] the draft always takes it out of
 * [drafts], and the draft's copies out of [copies]. [scope] must run on a single
 * thread, and the functions here are called on it.
 */
class DraftCalls<R>(
    private val scope: CoroutineScope,
    private val drafts: DraftStore,
    private val copies: AttachmentFiles? = null,
    private val spends: (R) -> Boolean,
) {
    private val calls = mutableMapOf<String, Deferred<R>>()

    /** The call for the draft [draftId] that is under way, if any. */
    fun running(draftId: String): Deferred<R>? = calls[draftId]

    /**
     * Runs [call] for [draft], or joins the call for it already under way. [key]
     * answers where the draft is stored, which changes when a new chat gets its thread.
     */
    fun run(draft: Draft, key: () -> String, call: suspend () -> R): Deferred<R> {
        calls[draft.id]?.let { return it }
        val sentKey = key()
        val started = scope.async(start = CoroutineStart.LAZY) {
            try {
                val result = call()
                if (spends(result)) {
                    // Before the draft goes, which names what was attached to it during the call.
                    deleteCopies(draft, listOf(sentKey, key()))
                    forget(sentKey, draft.id)
                    forget(key(), draft.id)
                }
                result
            } finally {
                calls.remove(draft.id)
            }
        }
        calls[draft.id] = started
        started.start()
        return started
    }

    /**
     * The draft goes as a whole, with what was attached to it while the call was under way. A copy
     * that another draft stored under [keys] still names stays: a failed send's restore merges the
     * draft's files into the draft it puts back.
     */
    private fun deleteCopies(sent: Draft, keys: List<String>) {
        if (copies == null) return
        val stored = keys.mapNotNull { drafts.load(it) }
        val (spent, others) = stored.partition { it.id == sent.id }
        val kept = others.flatMap { it.files }.copyIds().toSet()
        (sent.files + spent.flatMap { it.files })
            .copyIds()
            .distinct()
            .filterNot { it in kept }
            .forEach(copies::delete)
    }

    // A PDF sent as pages has a copy of its own besides theirs.
    private fun List<AttachedFile>.copyIds() = flatMap { listOf(it) + it.pages.orEmpty() }.map { it.id }

    private fun forget(key: String, draftId: String) {
        try {
            drafts.delete(key, draftId)
        } catch (_: IOException) {
            // The screen's own clear reports a store that cannot be written.
        }
    }
}
