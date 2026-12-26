package sk.awantech.stem.ui.mdx

import androidx.compose.runtime.mutableStateMapOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.mdx.FormDraft

/**
 * The form drafts a screen shows, over [store]: what is read here is observed, so a form and the
 * answer bar change together. The store writes to disk on the caller's thread, so typing is kept
 * here and written [typingDelayMs] after the last key, or by [flush]. [scope] runs on the main thread.
 *
 * Once [store] is cleared by anyone else, an unpair under a screen still open, nothing more is
 * written from here: what the screen holds belongs to the pairing that is gone.
 */
class LiveFormDrafts(
    private val store: FormDraftStore,
    private val scope: CoroutineScope,
    private val typingDelayMs: Long = 600,
) : FormDraftStore {
    private val live = mutableStateMapOf<String, FormDraft>()

    /** Typed drafts not yet written, by key. */
    private val pending = mutableMapOf<String, Job>()

    /** The store's generation this screen writes into. */
    private var writesInto = store.generation

    override val generation: Int get() = store.generation

    override fun load(key: String): FormDraft? = live[key] ?: store.load(key)

    /** Writes at once: for picks and a send, which must survive the app ending right after. */
    override fun save(key: String, draft: FormDraft) {
        pending.remove(key)?.cancel()
        live[key] = draft
        write(key, draft)
    }

    /** Holds a typed change and writes it once typing pauses. */
    fun type(key: String, draft: FormDraft) {
        live[key] = draft
        pending.remove(key)?.cancel()
        pending[key] = scope.launch {
            delay(typingDelayMs)
            pending.remove(key)
            write(key, draft)
        }
    }

    /** Writes every typed change still held. */
    fun flush() {
        val keys = pending.keys.toList()
        keys.forEach { key ->
            pending.remove(key)?.cancel()
            live[key]?.let { write(key, it) }
        }
    }

    override fun clear() {
        pending.values.forEach { it.cancel() }
        pending.clear()
        live.clear()
        store.clear()
        writesInto = store.generation
    }

    private fun write(key: String, draft: FormDraft) {
        if (store.generation == writesInto) store.save(key, draft)
    }
}
