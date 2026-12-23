package sk.awantech.stem.ui.chat

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft

@RunWith(AndroidJUnit4::class)
class ComposerAttachTest {
    @get:Rule val rule = createComposeRule()

    private val store = MemoryDrafts()
    private var sent: Draft? = null
    private var askedPages: AttachedFile? = null
    private var askedPdf: AttachedFile? = null

    private fun photo(id: String) = AttachedFile(id, "$id.jpg", "image/jpeg", 10)

    private val pdf = AttachedFile("doc", "doc.pdf", "application/pdf", 100)

    private fun field(text: String = "", files: List<AttachedFile> = emptyList()): DraftField {
        store.save(KEY, Draft("d1", text, files = files))
        return DraftField(KEY, store)
    }

    private fun show(field: DraftField, busy: Boolean = false) {
        rule.setContent {
            Composer(
                field = field,
                busy = busy,
                onSend = { sent = it },
                onStop = {},
                onAttach = {},
                confirmSend = { _, proceed -> proceed() },
            )
        }
    }

    @Test fun sendEnabledWithFileAndNoText() {
        show(field(files = listOf(photo("p0"))))
        rule.onNodeWithContentDescription("Send").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf(photo("p0")), sent?.files) }
    }

    @Test fun removeChip() {
        show(field(files = listOf(photo("p0"), photo("p1"))))
        rule.onNodeWithContentDescription("Remove p0.jpg").performClick()
        rule.onNodeWithContentDescription("Remove p0.jpg").assertDoesNotExist()
        rule.onNodeWithContentDescription("Remove p1.jpg").assertExists()
        rule.runOnIdle { assertEquals(listOf("p1"), store.load(KEY)?.files?.map { it.id }) }
    }

    @Test fun pdfChipSwitchesToPagesAndBack() {
        val field = field(files = listOf(pdf))
        rule.setContent {
            AttachmentChips(field, onPages = { askedPages = it }, onPdf = { askedPdf = it })
        }
        rule.onNodeWithText("doc.pdf").performClick()
        rule.onNodeWithText("Send pages as images").performClick()
        rule.runOnIdle {
            assertEquals(pdf, askedPages)
            field.setPages("doc", (1..3).map { photo("doc p$it") })
        }
        rule.onNodeWithText("· 3 pages as images").performClick()
        rule.onNodeWithText("Send as PDF").performClick()
        rule.runOnIdle { assertEquals("doc", askedPdf?.id) }
    }

    @Test fun pdfChipShowsItHasAMenu() {
        val field = field(files = listOf(pdf))
        rule.setContent { AttachmentChips(field, onPages = { askedPages = it }, onPdf = {}) }
        rule.onNodeWithContentDescription("PDF options").assertIsDisplayed().performClick()
        rule.onNodeWithText("Send pages as images").performClick()
        rule.runOnIdle { assertEquals(pdf, askedPages) }
    }

    @Test fun pageModeShowsBesideALongName() {
        val long = AttachedFile("long", "A very long name for a quarterly report that goes on and on.pdf", "application/pdf", 100)
        val field = field(files = listOf(long))
        field.setPages("long", (1..3).map { photo("long p$it") })
        rule.setContent { AttachmentChips(field, onPages = {}, onPdf = {}) }
        rule.onNodeWithText("· 3 pages as images").assertIsDisplayed()
    }

    @Test fun overLimitDisablesSendAndShowsNote() {
        show(field(text = "eleven", files = (0..10).map { photo("p$it") }))
        rule.onNodeWithContentDescription("Send").assertIsNotEnabled()
        rule.onNodeWithText("At most 10 attachments and 20 files per message; remove some").assertExists()
    }

    @Test fun sendDisabledWhileImporting() {
        val field = field(text = "hello")
        field.importing = 1
        show(field)
        rule.onNodeWithContentDescription("Send").assertIsNotEnabled()
    }

    @Test fun plusDisabledWhenBusy() {
        show(field(text = "hello"), busy = true)
        rule.onNodeWithContentDescription("Attach").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Stop").assertExists()
    }

    class MemoryDrafts : DraftStore {
        private val drafts = mutableMapOf<String, Draft>()

        override fun load(key: String): Draft? = drafts[key]

        override fun all(): List<Draft> = drafts.values.toList()

        override fun save(key: String, draft: Draft) {
            drafts[key] = draft
        }

        override fun delete(key: String, draftId: String): Boolean =
            if (drafts[key]?.id == draftId) drafts.remove(key) != null else false

        override fun clearAll() = drafts.clear()
    }

    private companion object {
        const val KEY = "chat:t1"
    }
}
