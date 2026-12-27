package sk.awantech.stem.ui.chat

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.storage.FileDraftStore
import java.io.IOException

class DraftFieldTest {
    @get:Rule val folder = TemporaryFolder()

    private val store by lazy { FileDraftStore(folder.newFolder("drafts")) }
    private var ids = 0

    private fun field(key: String = "chat:t1", drafts: DraftStore = store) = DraftField(key, drafts) { "id${++ids}" }

    private fun failingSaves() = object : DraftStore by store {
        override fun save(key: String, draft: Draft) = throw IOException("disk full")
    }

    private fun file(id: String) = AttachedFile(id, "$id.jpg", "image/jpeg", 10)

    private val pdf = AttachedFile("p", "p.pdf", "application/pdf", 100)

    @Test fun startsFromTheStoredDraft() {
        store.save("chat:t1", Draft("a", "half typed"))
        assertEquals(Draft("a", "half typed"), field().draft)
    }

    @Test fun everyChangeIsSavedUnderOneId() {
        val field = field()
        val id = field.draft.id
        assertTrue(field.edit("he"))
        assertTrue(field.edit("hello"))
        assertEquals(Draft(id, "hello"), store.load("chat:t1"))
    }

    @Test fun aChangeThatCannotBeSavedStaysInTheField() {
        val field = field(drafts = failingSaves())
        assertFalse(field.edit("hello"))
        assertEquals("hello", field.draft.text)
    }

    @Test fun aSendThatTookTheDraftEmptiesTheField() {
        val field = field()
        field.edit("  hello \n")
        val before = field.draft.id
        var sent: Draft? = null
        assertTrue(
            field.send {
                sent = it
                store.delete("chat:t1", it.id)
            },
        )
        assertEquals(Draft(before, "hello"), sent)
        assertEquals("", field.draft.text)
        assertNotEquals(before, field.draft.id)
    }

    @Test fun aSendThatDidNotStartKeepsTheDraft() {
        val field = field()
        field.edit("hello ")
        assertTrue(field.send { })
        assertEquals("hello ", field.draft.text)
        assertEquals("hello ", store.load("chat:t1")?.text)
    }

    @Test fun aSendThatCannotBeRecordedKeepsTheDraft() {
        val field = field()
        field.edit("hello")
        assertFalse(field.send { throw IOException("disk full") })
        assertEquals("hello", field.draft.text)
        assertEquals("hello", store.load("chat:t1")?.text)
    }

    @Test fun nothingIsSentWhenTheDraftCannotBeSaved() {
        val field = field(drafts = failingSaves())
        field.edit("hello")
        var calls = 0
        assertFalse(field.send { calls++ })
        assertEquals(0, calls)
        assertEquals("hello", field.draft.text)
    }

    @Test fun sendKeepsPersonaAndPrivateInFreshDraft() {
        val field = field("chat:new")
        field.edit("hello")
        assertTrue(field.setPersona("p1"))
        assertTrue(field.setPrivate(true))
        val before = field.draft.id
        assertTrue(field.send { store.delete("chat:new", it.id) })
        assertNotEquals(before, field.draft.id)
        assertEquals("", field.draft.text)
        assertEquals("p1", field.draft.personaId)
        assertTrue(field.draft.isPrivate)
    }

    @Test fun setPrivateSurvivesReloadWithText() {
        val field = field("chat:new")
        field.edit("hello")
        assertTrue(field.setPrivate(true))
        assertTrue(field("chat:new").draft.isPrivate)
    }

    @Test fun clearKeepMetaKeepsPersonaAndPrivate() {
        val field = field("chat:new")
        field.edit("buy milk")
        field.add(listOf(file("a")))
        field.setPersona("p1")
        field.setPrivate(true)
        val before = field.draft.id
        assertTrue(field.clear(keepMeta = true))
        assertNotEquals(before, field.draft.id)
        assertEquals(Draft(field.draft.id, personaId = "p1", isPrivate = true), field.draft)
        // An empty draft leaves nothing in the store.
        assertNull(store.load("chat:new"))
    }

    @Test fun takesBackTextASendReturned() {
        val field = field()
        field.edit("next")
        store.save("chat:t1", Draft("r", "first\nnext", restoredFromTurnId = "turn-1"))
        field.adoptRestored(emptySet())
        assertEquals("first\nnext", field.draft.text)
        assertEquals("r", field.draft.id)
    }

    @Test fun otherStoredDraftsDoNotReplaceTheField() {
        val field = field()
        field.edit("mine")
        store.save("chat:t1", Draft("other", "theirs"))
        field.adoptRestored(emptySet())
        assertEquals("mine", field.draft.text)
    }

    @Test fun aNewChatDraftMovesToItsChat() {
        val field = field("chat:new")
        field.edit("and then")
        val id = field.draft.id
        field.moveTo("chat:t9")
        assertNull(store.load("chat:new"))
        assertEquals(Draft(id, "and then"), store.load("chat:t9"))
        assertEquals("and then", field.draft.text)
    }

    @Test fun movingKeepsWhatTheChatAlreadyHolds() {
        store.save("chat:t9", Draft("x", "already here"))
        val field = field("chat:new")
        field.moveTo("chat:t9")
        assertEquals(Draft("x", "already here"), field.draft)
    }

    /** A send from a new chat returns its text to that key, also after the chat has its own. */
    @Test fun takesBackANewChatSendOfThisScreen() {
        val field = field("chat:t9")
        field.edit("more")
        store.save("chat:new", Draft("r", "first", restoredFromTurnId = "turn-1"))
        field.adoptRestored(setOf("turn-1"))
        assertEquals("first\nmore", field.draft.text)
        assertEquals("first\nmore", store.load("chat:t9")?.text)
        assertNull(store.load("chat:new"))
    }

    @Test fun leavesAnotherNewChatsReturnedTextAlone() {
        val field = field("chat:t9")
        store.save("chat:new", Draft("r", "theirs", restoredFromTurnId = "turn-2"))
        field.adoptRestored(setOf("turn-1"))
        assertEquals("", field.draft.text)
        assertEquals("theirs", store.load("chat:new")?.text)
    }

    @Test fun queuePutBackContinuesTheDraftButARestoredSendDoesNot() {
        store.save("chat:t1", Draft("d1", "/learn"))
        val field = field()
        assertTrue(field.appendAfter("queued"))
        assertTrue(field.continues("d1"))
        assertEquals(listOf(field.draft.id, "d1"), field.ownIds())
        store.save("chat:t1", Draft("r1", "returned", restoredFromTurnId = "turn-9"))
        field.adoptRestored(emptySet())
        assertFalse(field.continues("d1"))
        assertEquals(listOf("r1"), field.ownIds())
    }

    @Test fun addSavesFiles() {
        val field = field()
        assertTrue(field.add(listOf(file("a"))))
        assertTrue(field.add(listOf(file("b"))))
        assertEquals(listOf(file("a"), file("b")), field.draft.files)
        assertEquals(field.draft, store.load("chat:t1"))
    }

    @Test fun removeDropsOne() {
        val field = field()
        field.add(listOf(file("a"), file("b")))
        assertTrue(field.remove("a"))
        assertEquals(listOf(file("b")), field.draft.files)
        assertEquals(listOf(file("b")), store.load("chat:t1")?.files)
    }

    @Test fun setPagesAndBack() {
        val field = field()
        field.add(listOf(file("a"), pdf))
        val pages = listOf(file("p1"), file("p2"))
        assertTrue(field.setPages("p", pages))
        assertEquals(listOf(file("a"), pdf.copy(pages = pages)), store.load("chat:t1")?.files)
        assertTrue(field.setPages("p", null))
        assertEquals(listOf(file("a"), pdf), field.draft.files)
        assertEquals(listOf(file("a"), pdf), store.load("chat:t1")?.files)
    }

    @Test fun sendHandsOverFilesOnlyDraft() {
        val field = field()
        field.add(listOf(file("a")))
        val id = field.draft.id
        var sent: Draft? = null
        assertTrue(
            field.send {
                sent = it
                store.delete("chat:t1", it.id)
            },
        )
        assertEquals(Draft(id, files = listOf(file("a"))), sent)
        assertEquals(emptyList<AttachedFile>(), field.draft.files)
    }

    @Test fun sendRefusesOverLimit() {
        val field = field()
        val files = (1..11).map { file("f$it") }
        field.add(files)
        field.edit("look")
        var calls = 0
        assertFalse(field.send { calls++ })
        assertEquals(0, calls)
        assertEquals(files, field.draft.files)
    }

    @Test fun nothingIsSentFromAnEmptyField() {
        val field = field()
        field.edit(" \n")
        var calls = 0
        assertFalse(field.send { calls++ })
        assertEquals(0, calls)
    }

    @Test fun adoptRestoredMergesFiles() {
        val field = field("chat:t9")
        field.add(listOf(file("mine")))
        store.save("chat:new", Draft("r", "first", restoredFromTurnId = "turn-1", files = listOf(file("sent"))))
        field.adoptRestored(setOf("turn-1"))
        assertEquals("first", field.draft.text)
        assertEquals(listOf(file("sent"), file("mine")), field.draft.files)
        assertEquals(field.draft, store.load("chat:t9"))
        assertNull(store.load("chat:new"))
    }

    @Test fun blankTextIsNotJoinedToReturnedText() {
        val field = field("chat:t9")
        field.edit("  ")
        store.save("chat:new", Draft("r", "first", restoredFromTurnId = "turn-1"))
        field.adoptRestored(setOf("turn-1"))
        assertEquals("first", field.draft.text)
    }

    @Test fun moveToCarriesFiles() {
        val field = field("chat:new")
        field.add(listOf(file("a")))
        field.moveTo("chat:t9")
        assertNull(store.load("chat:new"))
        assertEquals(listOf(file("a")), store.load("chat:t9")?.files)
        assertEquals(listOf(file("a")), field.draft.files)
    }

    @Test fun prefixAddsOnceCaretAtEnd() {
        val field = field()
        field.edit("is it far?")
        val caret = field.caretToEnd
        assertTrue(field.prefix("About “Where”: "))
        assertEquals("About “Where”: is it far?", field.draft.text)
        assertEquals("About “Where”: is it far?", store.load("chat:t1")?.text)
        // Asked again, the text keeps one prefix, and the caret still goes to the end.
        assertTrue(field.prefix("About “Where”: "))
        assertEquals("About “Where”: is it far?", field.draft.text)
        assertEquals(caret + 2, field.caretToEnd)
    }

    @Test fun sendAsyncClearsFieldKeepingChoices() = runBlocking {
        val field = field("chat:new")
        field.add(listOf(file("a")))
        field.edit(" hello \n")
        field.setPersona("p1")
        field.setPrivate(true)
        val before = field.draft.id
        var sent: Draft? = null
        var during: Draft? = null
        assertTrue(
            field.sendAsync {
                sent = it
                during = field.draft
                true
            },
        )
        assertEquals(Draft(before, "hello", files = listOf(file("a")), personaId = "p1", isPrivate = true), sent)
        assertNotEquals(before, during?.id)
        assertEquals(Draft(field.draft.id, personaId = "p1", isPrivate = true), field.draft)
        assertEquals(during, field.draft)
        assertNull(store.load("chat:new"))
    }

    @Test fun sendAsyncFalseRestoresInFrontOfTypedMeanwhile() = runBlocking {
        val field = field()
        field.add(listOf(file("sent")))
        field.edit("a")
        assertTrue(
            !field.sendAsync {
                field.add(listOf(file("new")))
                field.edit("b")
                false
            },
        )
        assertEquals("a\nb", field.draft.text)
        assertEquals(listOf(file("sent"), file("new")), field.draft.files)
        assertEquals(field.draft, store.load("chat:t1"))
    }

    @Test fun sendAsyncFailureWithNothingTypedRestoresTheDraftAsTyped() = runBlocking {
        val field = field("chat:new")
        field.edit("a\n")
        field.setPersona("p1")
        field.setPrivate(true)
        val taken = field.draft.id
        assertFalse(field.sendAsync { false })
        assertEquals(
            Draft(field.draft.id, "a\n", "queue:$taken", personaId = "p1", isPrivate = true),
            field.draft,
        )
        assertEquals(field.draft, store.load("chat:new"))
    }

    @Test fun sendAsyncFailureRestoresIntoStoreAfterFieldGone() = runBlocking {
        val gone = field()
        gone.edit("a")
        assertFalse(
            gone.sendAsync {
                field().edit("b")
                false
            },
        )
        assertEquals("a\nb", store.load("chat:t1")?.text)
    }

    @Test fun reopenedFieldAdoptsFailedEnqueue() = runBlocking {
        val gone = field()
        gone.edit("a")
        val taken = gone.draft.id
        var reopened: DraftField? = null
        assertFalse(
            gone.sendAsync {
                reopened = field().apply { edit("b") }
                false
            },
        )
        val field = reopened!!
        field.adoptRestored(emptySet())
        assertEquals("a\nb", field.draft.text)
        assertEquals("queue:$taken", field.draft.restoredFromTurnId)
        field.edit("a\nbc")
        assertEquals("a\nbc", store.load("chat:t1")?.text)
    }

    @Test fun sendAsyncFailureLeavesAFieldThatMovedOn() = runBlocking {
        val field = field("chat:new")
        field.edit("a")
        assertFalse(
            field.sendAsync {
                field.moveTo("chat:t9")
                false
            },
        )
        assertEquals("a", store.load("chat:new")?.text)
        assertEquals("", field.draft.text)
    }

    @Test fun sendAsyncFailureDoesNotDoubleTextThatCouldNotBeTakenOut() = runBlocking {
        store.save("chat:t1", Draft("a", "once"))
        val field = field(drafts = failingSaves())
        assertFalse(field.sendAsync { false })
        assertEquals("once", field.draft.text)
    }

    @Test fun sendAsyncSkipsEmptyAndOverLimit() = runBlocking {
        val field = field()
        var calls = 0
        field.edit(" \n")
        assertFalse(field.sendAsync { calls++ >= 0 })
        val files = (1..11).map { file("f$it") }
        field.add(files)
        assertFalse(field.sendAsync { calls++ >= 0 })
        assertEquals(0, calls)
        assertEquals(files, field.draft.files)
    }

    @Test fun appendAfterOnEmptyGivesTakenText() {
        val field = field()
        field.edit("  ")
        val caret = field.caretToEnd
        assertTrue(field.appendAfter("q"))
        assertEquals("q", field.draft.text)
        assertEquals("q", store.load("chat:t1")?.text)
        assertEquals(caret + 1, field.caretToEnd)
    }

    @Test fun reopenedFieldAdoptsStopText() {
        val gone = field()
        gone.edit("a")
        val reopened = field()
        reopened.edit("b")
        assertTrue(gone.appendAfter("q"))
        assertEquals("b\n\nq", gone.draft.text)
        reopened.adoptRestored(emptySet())
        assertEquals("b\n\nq", reopened.draft.text)
        reopened.edit("b\n\nqc")
        assertEquals("b\n\nqc", store.load("chat:t1")?.text)
    }

    @Test fun stoppedTextThatCannotBeSavedIsNoted() {
        val field = field(drafts = failingSaves())
        field.appendStopped("q", "not saved")
        assertEquals("q", field.draft.text)
        assertEquals("not saved", field.note)
    }

    @Test fun stoppedTextThatIsSavedHasNoNote() {
        val field = field()
        field.appendStopped("q", "not saved")
        assertEquals("q", store.load("chat:t1")?.text)
        assertNull(field.note)
    }

    @Test fun aRetiredFieldLeavesTheStoreAlone() {
        val field = field()
        field.edit("mine")
        store.delete("chat:t1", field.draft.id)
        store.save(NEW_CHAT_DRAFT, Draft("back", "mine", restoredFromTurnId = "turn1"))
        field.retire()
        field.adoptRestored(setOf("turn1"))
        field.edit("late")
        field.moveTo("chat:t2")
        assertFalse(field.send { error("must not send") })
        assertNull(store.load("chat:t1"))
        assertNull(store.load("chat:t2"))
        assertEquals(Draft("back", "mine", restoredFromTurnId = "turn1"), store.load(NEW_CHAT_DRAFT))
    }

    @Test fun aRetiredFieldDoesNotStoreAMessageThatCouldNotBeQueued() = runBlocking {
        val field = field()
        field.edit("mine")
        assertFalse(
            field.sendAsync {
                field.retire()
                false
            },
        )
        assertNull(store.load("chat:t1"))
    }

    @Test fun appendAfterAddsBlankLine() {
        val field = field()
        field.edit("d\n")
        assertTrue(field.appendAfter("q"))
        assertEquals("d\n\nq", field.draft.text)
        assertEquals("d\n\nq", store.load("chat:t1")?.text)
    }
}
