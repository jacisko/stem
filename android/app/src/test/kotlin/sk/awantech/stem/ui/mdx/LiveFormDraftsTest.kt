package sk.awantech.stem.ui.mdx

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.mdx.FormDraft

class LiveFormDraftsTest {
    /** Counts the writes, each of which reaches the disk in the real store. */
    private class CountingStore : FormDraftStore {
        val saved = mutableMapOf<String, FormDraft>()
        var writes = 0
        override var generation = 0

        override fun load(key: String) = saved[key]

        override fun save(key: String, draft: FormDraft) {
            writes++
            saved[key] = draft
        }

        override fun clear() {
            saved.clear()
            generation++
        }
    }

    private fun typed(text: String) = FormDraft(values = mapOf("f" to listOf(text)))

    @Test fun typingIsWrittenOnceItPauses() = runBlocking {
        val store = CountingStore()
        val drafts = LiveFormDrafts(store, this, typingDelayMs = 50)
        listOf("h", "hi", "hi!").forEach { drafts.type("k", typed(it)) }

        assertEquals(typed("hi!"), drafts.load("k"))
        assertNull(store.load("k"))
        delay(150)
        assertEquals(1, store.writes)
        assertEquals(typed("hi!"), store.load("k"))
    }

    @Test fun picksAreWrittenAtOnceAndFlushWritesWhatIsTyped() = runBlocking {
        val store = CountingStore()
        val drafts = LiveFormDrafts(store, this, typingDelayMs = 10_000)
        drafts.save("pick", FormDraft(values = mapOf("f" to listOf("May"))))
        assertEquals(1, store.writes)

        drafts.type("k", typed("half"))
        drafts.flush()
        assertEquals(typed("half"), store.load("k"))
        assertEquals(2, store.writes)
        // Nothing is left to write after the flush.
        drafts.flush()
        assertEquals(2, store.writes)
    }

    @Test fun typingHeldWhenTheStoreIsClearedIsNotFlushedIntoIt() = runBlocking {
        val store = CountingStore()
        val drafts = LiveFormDrafts(store, this, typingDelayMs = 10_000)
        drafts.type("k", typed("half"))

        // An unpair clears the store under a screen that is still open.
        store.clear()
        drafts.flush()
        assertNull(store.load("k"))
        assertEquals(0, store.writes)

        // Nor anything that screen picks after it.
        drafts.save("pick", typed("late"))
        assertNull(store.load("pick"))

        // A screen opened after the clear writes as before.
        val next = LiveFormDrafts(store, this, typingDelayMs = 10_000)
        next.type("k2", typed("new"))
        next.flush()
        assertEquals(typed("new"), store.load("k2"))
    }

    @Test fun typingHeldWhenTheStoreIsClearedIsNotWrittenOnceItPauses() = runBlocking {
        val store = CountingStore()
        val drafts = LiveFormDrafts(store, this, typingDelayMs = 50)
        drafts.type("k", typed("half"))

        store.clear()
        delay(150)
        assertNull(store.load("k"))
        assertEquals(0, store.writes)
    }
}
