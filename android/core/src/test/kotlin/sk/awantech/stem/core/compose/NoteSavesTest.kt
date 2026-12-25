package sk.awantech.stem.core.compose

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.fake.MemoryDraftStore

class NoteSavesTest {
    private val drafts = MemoryDraftStore()
    private val answer = CompletableDeferred<NoteResult>()
    private val sent = mutableListOf<String>()
    private val draft = Draft("d1", " buy milk ")

    private fun test(block: suspend CoroutineScope.(NoteSaves) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        drafts.save("chat:t1", draft)
        try {
            block(
                NoteSaves(scope, drafts) { text, _ ->
                    sent += text
                    answer.await()
                },
            )
        } finally {
            scope.cancel()
        }
    }

    @Test fun savedNoteClearsTheDraftAfterTheScreenIsGone() = test { notes ->
        val save = notes.save(draft) { "chat:t1" }
        val screen = launch(start = CoroutineStart.UNDISPATCHED) { save.await() }
        screen.cancel()
        answer.complete(NoteResult.Saved)
        save.join()
        assertNull(drafts.load("chat:t1"))
        assertEquals(listOf("buy milk"), sent)
    }

    @Test fun aSaveUnderWayIsNotStartedAgain() = test { notes ->
        val save = notes.save(draft) { "chat:t1" }
        assertSame(save, notes.running("d1"))
        assertSame(save, notes.save(draft) { "chat:t1" })
        answer.complete(NoteResult.Saved)
        save.join()
        assertNull(notes.running("d1"))
        assertEquals(1, sent.size)
    }

    @Test fun noteThatWasNotSavedKeepsTheDraft() = test { notes ->
        answer.complete(NoteResult.NotSaved("secret"))
        assertEquals(NoteResult.NotSaved("secret"), notes.save(draft) { "chat:t1" }.await())
        assertEquals(draft, drafts.load("chat:t1"))
    }

    @Test fun savedNoteClearsADraftThatMovedMeanwhile() = test { notes ->
        var key = "chat:t1"
        val save = notes.save(draft) { key }
        key = "chat:t2"
        drafts.save(key, draft)
        drafts.delete("chat:t1", "d1")
        answer.complete(NoteResult.Saved)
        save.join()
        assertNull(drafts.load("chat:t2"))
    }

    @Test fun savedNoteLeavesAnotherDraftAlone() = test { notes ->
        val save = notes.save(draft) { "chat:t1" }
        drafts.save("chat:t1", Draft("d2", "came back from a send"))
        answer.complete(NoteResult.Saved)
        save.join()
        assertEquals("d2", drafts.load("chat:t1")?.id)
    }
}
