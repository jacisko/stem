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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.restore
import sk.awantech.stem.core.wire.StartTurnInput

class NoteSavesTest {
    @get:Rule val folder = TemporaryFolder()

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

    @Test fun savedNoteKeepsTheCopiesARestoredSendTookIn() = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val copies = MemoryAttachmentFiles(folder.newFolder("copies"))
        copies.put("f1", "cat".toByteArray())
        copies.put("f2", "dog".toByteArray())
        copies.put("s1", "sent".toByteArray())
        val cat = AttachedFile("f1", "cat.jpg", "image/jpeg", 3)
        val dog = AttachedFile("f2", "dog.jpg", "image/jpeg", 3)
        val picture = Draft("d1", "my cat", files = listOf(cat))
        drafts.save("chat:t1", picture)
        try {
            val notes = NoteSaves(scope, drafts, copies) { _, _ -> answer.await() }
            val save = notes.save(picture) { "chat:t1" }
            // A picture attached while the save runs goes with the draft into the restore.
            drafts.save("chat:t1", picture.copy(files = listOf(cat, dog)))
            drafts.restore(
                SendRecord(
                    turnId = "turn-9",
                    input = StartTurnInput("returned", "t1", "turn-9"),
                    draftKey = "chat:t1",
                    draftId = "s",
                    firstAttemptMs = 0,
                    entries = listOf(AttachedFile("s1", "sent.jpg", "image/jpeg", 4)),
                ),
            )
            answer.complete(NoteResult.Saved)
            save.join()
            val kept = drafts.load("chat:t1")
            assertEquals("returned\nmy cat", kept?.text)
            assertEquals(listOf("s1", "f1", "f2"), kept?.files?.map { it.id })
            assertEquals(setOf("s1", "f1", "f2"), copies.ids().keys)
        } finally {
            scope.cancel()
        }
    }
}
