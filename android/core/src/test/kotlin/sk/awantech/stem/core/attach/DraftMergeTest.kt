package sk.awantech.stem.core.attach

import org.junit.Assert.assertEquals
import org.junit.Test
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.restore
import sk.awantech.stem.core.wire.StartTurnInput

class DraftMergeTest {
    private val x = file("x")
    private val y = file("y")

    private fun file(id: String) = AttachedFile(id, "$id.jpg", "image/jpeg", 10)

    private fun pdf(pages: Int) =
        AttachedFile("p", "p.pdf", "application/pdf", 100, pages = (1..pages).map { file("p$it") })

    @Test fun returnedGoesInFront() {
        assertEquals(Merged("a\nb", listOf(x, y)), mergeInFront("a", listOf(x), Draft("d", "b", files = listOf(y))))
    }

    @Test fun emptyCurrentKeepsReturned() {
        assertEquals(Merged("a", listOf(x)), mergeInFront("a", listOf(x), null))
    }

    @Test fun emptyReturnedTextAddsNoSeparator() {
        assertEquals(Merged("b", listOf(x)), mergeInFront("", listOf(x), Draft("d", "b")))
    }

    @Test fun duplicatesByIdDropped() {
        val current = Draft("d", files = listOf(x, y))
        assertEquals(listOf(x, y), mergeInFront("", listOf(x), current).files)
    }

    @Test fun pageModePdfKeptWhole() {
        assertEquals(listOf(pdf(3), x), mergeInFront("", listOf(pdf(3)), Draft("d", files = listOf(x))).files)
    }

    @Test fun neverCuts() {
        val returned = (1..11).map { file("r$it") }
        val current = Draft("d", files = listOf(x, y))
        assertEquals(13, mergeInFront("", returned, current).files.size)
    }

    @Test fun restoreBringsFilesBack() {
        val drafts = MemoryDraftStore()
        drafts.save("new", Draft("d2", "now"))
        drafts.restore(
            SendRecord(
                turnId = "t1",
                input = StartTurnInput("sent", turnId = "t1"),
                draftKey = "new",
                draftId = "d1",
                firstAttemptMs = 1,
                entries = listOf(pdf(3)),
            ),
        )
        val draft = drafts.load("new")!!
        assertEquals("sent\nnow", draft.text)
        assertEquals(listOf(pdf(3)), draft.files)
        assertEquals("t1", draft.restoredFromTurnId)
    }
}
