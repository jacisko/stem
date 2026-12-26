package sk.awantech.stem.core.attach

import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.SendRecordStore
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.StartTurnInput

class AttachmentSweepTest {
    @get:Rule val folder = TemporaryFolder()

    private val drafts = MemoryDraftStore()
    private val records = MemorySendRecordStore()
    private lateinit var files: MemoryAttachmentFiles

    @Before fun makeFiles() {
        files = MemoryAttachmentFiles(folder.newFolder())
    }

    private fun copy(id: String, ageHours: Int = 25) = files.put(id, id.toByteArray(), ageHours * HOUR_MS)

    private fun attached(id: String, pages: List<AttachedFile>? = null) =
        AttachedFile(id, "$id.jpg", "image/jpeg", 1, pages)

    private fun record(vararg entries: AttachedFile) = SendRecord(
        turnId = "turn-1",
        input = StartTurnInput("hello", turnId = "turn-1"),
        draftKey = "chat-a",
        draftId = "d1",
        firstAttemptMs = 0,
        entries = entries.toList(),
    )

    private fun sweepNow(records: SendRecordStore = this.records) =
        sweep(files, drafts, records, System.currentTimeMillis())

    private fun left() = files.ids().keys

    @Test fun keepsNamedByDraft() {
        copy("a")
        drafts.save("chat-a", Draft("d1", files = listOf(attached("a"))))

        sweepNow()

        assertEquals(setOf("a"), left())
    }

    @Test fun keepsNamedPage() {
        listOf("pdf", "p1", "p2").forEach { copy(it) }
        val pdf = attached("pdf", pages = listOf(attached("p1"), attached("p2")))
        drafts.save("chat-a", Draft("d1", files = listOf(pdf)))

        sweepNow()

        assertEquals(setOf("pdf", "p1", "p2"), left())
    }

    @Test fun keepsNamedByRecord() {
        listOf("a", "pdf", "p1").forEach { copy(it) }
        records.save(record(attached("a"), attached("pdf", pages = listOf(attached("p1")))))

        sweepNow()

        assertEquals(setOf("a", "pdf", "p1"), left())
    }

    @Test fun keepsFreshOrphan() {
        copy("a", ageHours = 23)

        sweepNow()

        assertEquals(setOf("a"), left())
    }

    @Test fun deletesOldOrphan() {
        copy("a", ageHours = 25)

        sweepNow()

        assertEquals(emptySet<String>(), left())
    }

    /** A send refused while the sweep reads: its files go from the record back to the draft. */
    @Test fun keepsFileThatGoesBackToDraftDuringSweep() {
        copy("a")
        records.save(record(attached("a")))
        val refusedMeanwhile = object : SendRecordStore by records {
            override fun all(): List<SendRecord> {
                drafts.save("chat-a", Draft("d1", files = listOf(attached("a"))))
                records.delete("turn-1")
                return records.all()
            }
        }

        sweepNow(refusedMeanwhile)

        assertEquals(setOf("a"), left())
    }

    /** A send moving to a new turn id can be in neither file of one listing of the records. */
    @Test fun keepsFileWhoseRecordOneReadMisses() {
        copy("a")
        records.save(record(attached("a")))
        var reads = 0
        val renaming = object : SendRecordStore by records {
            override fun all(): List<SendRecord> = if (reads++ == 0) emptyList() else records.all()
        }

        sweepNow(renaming)

        assertEquals(setOf("a"), left())
    }

    private companion object {
        const val HOUR_MS = 3_600_000L
    }
}
