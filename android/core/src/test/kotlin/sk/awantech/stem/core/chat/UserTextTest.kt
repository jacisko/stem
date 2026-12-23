package sk.awantech.stem.core.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class UserTextTest {
    @Test
    fun pdfTailHidden() {
        assertEquals(UserText("Summarize", false, listOf("a.pdf")), UserText.split("Summarize\n\nAttached file: a.pdf\n…text…"))
    }

    @Test
    fun skipNoteReported() {
        assertEquals(UserText("Hi", true, listOf("scan.pdf")), UserText.split("Hi\n\n(Skipped unsupported attachment: scan.pdf)"))
    }

    @Test
    fun skipAfterPdfTextReported() {
        val content = "Hi\n\nAttached file: a.pdf\ntext\n\n(Skipped unsupported attachment: scan.pdf)"
        assertEquals(UserText("Hi", true, listOf("a.pdf", "scan.pdf")), UserText.split(content))
    }

    @Test
    fun tailOnlyMessage() {
        assertEquals(UserText("", false, listOf("a.pdf")), UserText.split("Attached file: a.pdf\n…"))
    }

    @Test
    fun plainTextUnchanged() {
        assertEquals(UserText("Just a question\n\nwith two paragraphs", false), UserText.split("Just a question\n\nwith two paragraphs"))
    }

    @Test
    fun textMentioningAttachedFileInsideParagraphIsKept() {
        assertEquals(UserText("See the Attached file: note above", false), UserText.split("See the Attached file: note above"))
    }

    @Test
    fun onePdfIsNamed() {
        val content = "Summarize\n\nAttached file: report.pdf\n```\nPage one.\n\nPage two.\n```"
        assertEquals(UserText("Summarize", false, listOf("report.pdf")), UserText.split(content))
    }

    @Test
    fun twoPdfsWithTextAreNamedInOrder() {
        val content = "Compare\n\n" +
            "Attached file: a.pdf\n```\nFirst.\n\nAttached file: quoted.pdf in the text\n```\n\n" +
            "Attached file: b report.pdf\n```\nSecond.\n… (truncated)\n```"
        assertEquals(UserText("Compare", false, listOf("a.pdf", "b report.pdf")), UserText.split(content))
    }

    @Test
    fun skippedFilesAreNamed() {
        val content = "Hi\n\nAttached file: a.pdf\n```\ntext\n```\n\n" +
            "(Skipped unsupported attachment: scan.pdf, photo.heic (could not decode HEIC))"
        assertEquals(UserText("Hi", true, listOf("a.pdf", "scan.pdf", "photo.heic")), UserText.split(content))
    }

    @Test
    fun pdfOnlyMessageNamesTheFile() {
        val content = "Attached file: a.pdf\n```\ntext\n```\n\nAttached file: b.pdf\n```\n\n```"
        assertEquals(UserText("", false, listOf("a.pdf", "b.pdf")), UserText.split(content))
    }
}
