package sk.awantech.stem.storage

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.ComposerChoices
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.StartTurnInput
import java.io.File
import java.util.UUID

class FileStorageTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val events = mutableListOf<String>()
    private val log = object : EventLog {
        override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) {
            events.add(event)
        }
    }

    private fun names(dir: File) = dir.list().orEmpty().sorted()

    private fun record(turnId: String, at: Long = 1) = SendRecord(
        turnId = turnId,
        input = StartTurnInput("add dentist", turnId = turnId, format = "md"),
        draftKey = "new",
        draftId = "d1",
        firstAttemptMs = at,
        knownThreadIds = listOf("t1"),
        lastSeenMs = at + 1,
    )

    @Test
    fun writeReplacesTheFileAndLeavesNoTmp() {
        val file = File(temp.root, "sub/a.json")
        AtomicFiles.write(file, "one".toByteArray())
        AtomicFiles.write(file, "two".toByteArray())
        assertEquals("two", file.readText())
        assertEquals(listOf("a.json"), names(file.parentFile!!))
    }

    @Test
    fun streamWriteIsAtomic() {
        val file = File(temp.root, "sub/a.bin")
        val bytes = ByteArray(100_000) { it.toByte() }
        assertEquals(bytes.size.toLong(), AtomicFiles.write(file, bytes.inputStream(), limit = bytes.size.toLong()))
        assertArrayEquals(bytes, file.readBytes())
        assertEquals(listOf("a.bin"), names(file.parentFile!!))
    }

    @Test
    fun streamWriteStopsAtLimit() {
        val dir = temp.newFolder("copies")
        assertThrows(TooLargeException::class.java) {
            AtomicFiles.write(File(dir, "a.bin"), ByteArray(100_000).inputStream(), limit = 99_999)
        }
        assertEquals(emptyList<String>(), names(dir))
    }

    @Test
    fun fileFindsCopyByIdWithAnyExtension() {
        val store = FileAttachmentStore(File(temp.root, "attachments"))
        assertNull(store.file("a"))
        AtomicFiles.write(store.target("a", "jpg"), byteArrayOf(1))
        AtomicFiles.write(store.target("b", "pdf"), byteArrayOf(2))
        File(temp.root, "attachments/c.pdf.tmp").writeText("half")
        assertEquals(store.target("a", "jpg"), store.file("a"))
        assertEquals(store.target("b", "pdf"), store.file("b"))
        assertNull(store.file("c"))
        val id = store.newId()
        assertEquals(id, UUID.fromString(id).toString())
        assertNotEquals(id, store.newId())
    }

    @Test
    fun idsStripExtensionsAndSkipTmp() {
        val dir = File(temp.root, "attachments")
        val store = FileAttachmentStore(dir)
        assertEquals(emptyMap<String, Long>(), store.ids())
        AtomicFiles.write(store.target("a", "jpg"), byteArrayOf(1))
        AtomicFiles.write(store.target("b", "pdf"), byteArrayOf(2))
        store.target("a", "jpg").setLastModified(1_000_000)
        store.target("b", "pdf").setLastModified(2_000_000)
        File(dir, "c.pdf.tmp").writeText("half")
        assertEquals(mapOf("a" to 1_000_000L, "b" to 2_000_000L), store.ids())
    }

    @Test
    fun deleteRemovesTheCopyAndItsLeftover() {
        val dir = File(temp.root, "attachments")
        val store = FileAttachmentStore(dir)
        AtomicFiles.write(store.target("a", "jpg"), byteArrayOf(1))
        AtomicFiles.write(store.target("ab", "jpg"), byteArrayOf(2))
        File(dir, "a.pdf.tmp").writeText("half")
        store.delete("a")
        assertEquals(listOf("ab.jpg"), names(dir))
    }

    @Test
    fun clearAllEmptiesFolder() {
        val dir = File(temp.root, "attachments")
        val store = FileAttachmentStore(dir)
        store.clearAll()
        AtomicFiles.write(store.target("a", "jpg"), byteArrayOf(1))
        File(dir, "b.pdf.tmp").writeText("half")
        store.clearAll()
        assertEquals(emptyList<String>(), names(dir))
    }

    @Test
    fun missingFileIsNotReportedAsBroken() {
        assertNull(AtomicFiles.read(File(temp.root, "a.json"), { it }, log))
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun fileGoneBetweenCheckAndReadIsNotReportedAsBroken() {
        // Seen as there, then gone when read, as when another write removes it in between.
        val vanished = object : File(temp.root, "a.json") {
            override fun exists() = true
        }
        assertNull(AtomicFiles.read(vanished, { it }, log))
        assertEquals(emptyList<String>(), names(temp.root))
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun unreadableFileIsRenamedAndLogged() {
        val file = File(temp.root, "a.json").apply { writeText("{half") }
        assertNull(AtomicFiles.read<String>(file, { throw IllegalArgumentException() }, log))
        assertFalse(file.exists())
        val kept = names(temp.root).single()
        assertTrue(kept, Regex("a\\.json\\.broken-\\d+").matches(kept))
        assertEquals("{half", File(temp.root, kept).readText())
        assertEquals(listOf("storage.broken"), events)
    }

    @Test
    fun draftsAreKeptPerKeyAndDeletedOnlyById() {
        val dir = temp.newFolder("drafts")
        val store = FileDraftStore(dir, log)
        store.save("chat:t1", Draft("d1", "hello", restoredFromTurnId = "turn"))
        assertEquals(listOf("chat_t1.json"), names(dir))
        assertEquals(Draft("d1", "hello", "turn"), FileDraftStore(dir).load("chat:t1"))
        assertFalse(store.delete("chat:t1", "older"))
        assertEquals("hello", store.load("chat:t1")?.text)
        assertTrue(store.delete("chat:t1", "d1"))
        assertNull(store.load("chat:t1"))
        assertFalse(store.delete("chat:t1", "d1"))
    }

    @Test
    fun emptiedDraftLeavesNoFile() {
        val dir = temp.newFolder("drafts")
        val store = FileDraftStore(dir, log)
        store.save("new", Draft("d1", "hello"))
        store.save("new", Draft("d1", " \n"))
        assertNull(store.load("new"))
        assertEquals(emptyList<String>(), names(dir))
    }

    private val photo = AttachedFile("f1", "a.jpg", "image/jpeg", 10)

    @Test
    fun draftWithOnlyAPhotoIsSaved() {
        val dir = temp.newFolder("drafts")
        val draft = Draft("d1", files = listOf(photo))
        FileDraftStore(dir, log).save("new", draft)
        assertEquals(listOf("new.json"), names(dir))
        assertEquals(draft, FileDraftStore(dir, log).load("new"))
    }

    @Test
    fun emptyDraftLeavesNoFile() {
        val dir = temp.newFolder("drafts")
        val store = FileDraftStore(dir, log)
        store.save("new", Draft("d1", files = listOf(photo)))
        store.save("new", Draft("d1"))
        assertNull(store.load("new"))
        assertEquals(emptyList<String>(), names(dir))
    }

    @Test
    fun todayDraftWithoutFilesLoads() {
        val dir = temp.newFolder("drafts")
        File(dir, "new.json").writeText("""{"id":"d1","text":"hello"}""")
        val loaded = FileDraftStore(dir, log).load("new")
        assertEquals(Draft("d1", "hello"), loaded)
        assertNull(loaded?.personaId)
        assertEquals(false, loaded?.isPrivate)
        assertEquals(emptyList<String>(), events)
    }

    @Test
    fun allListsEverySavedDraft() {
        val dir = temp.newFolder("drafts")
        val store = FileDraftStore(dir, log)
        assertEquals(emptyList<Draft>(), FileDraftStore(File(temp.root, "none"), log).all())
        store.save("new", Draft("d1", "hello"))
        store.save("chat:t1", Draft("d2", files = listOf(photo)))
        File(dir, "c.json.tmp").writeText("{half")
        File(dir, "d.json").writeText("{half")
        assertEquals(listOf("d1", "d2"), store.all().map { it.id }.sorted())
        assertEquals(listOf("storage.broken"), events)
    }

    @Test
    fun recordsComeBackOldestFirstAndSkipLeftovers() {
        val dir = temp.newFolder("sends")
        val store = FileSendRecordStore(dir, log)
        store.save(record("b", at = 1))
        store.save(record("a", at = 2))
        File(dir, "c.json.tmp").writeText("{half")
        File(dir, "d.json").writeText("{half")
        assertEquals(listOf(record("b", at = 1), record("a", at = 2)), FileSendRecordStore(dir, log).all())
        assertEquals(listOf("storage.broken"), events)
        store.delete("b")
        assertEquals(listOf(record("a", at = 2)), store.all())
    }

    @Test
    fun chatListIsKeptPerDevice() {
        val cache = FileChatListCache(File(temp.root, "chat-list"), log)
        val list = ChatListResult(
            chats = listOf(ChatSummary("t1", "Dentist", createdAt = 1.0, updatedAt = 2.0)),
            inbox = InboxState(baseline = 3.0),
        )
        assertNull(cache.load("phone"))
        cache.save("phone", list)
        assertEquals(list, cache.load("phone"))
        assertNull(cache.load("other"))
        cache.clear()
        assertNull(cache.load("phone"))
    }

    @Test
    fun composerPrefsRoundTrip() {
        val file = File(temp.root, "composer.json")
        val prefs = FileComposerPrefs(file, log)
        assertNull(prefs.load())
        val choices = ComposerChoices(model = "gpt-5", effort = "high", fast = true)
        prefs.save(choices)
        assertEquals(choices, FileComposerPrefs(file, log).load())
        prefs.save(ComposerChoices())
        assertEquals(ComposerChoices(), prefs.load())
        prefs.clear()
        assertNull(prefs.load())
        assertEquals(emptyList<String>(), names(temp.root))
    }

    @Test
    fun composerPrefsThatCannotBeWrittenAreNotedNotThrown() {
        // A file where the folder should be.
        val blocked = temp.newFile("blocked")
        FileComposerPrefs(File(blocked, "composer.json"), log).save(ComposerChoices(model = "gpt-5"))
        assertEquals(listOf("storage.write_failed"), events)
    }

    private fun answers(text: String) = FormDraft(values = mapOf("name" to listOf(text)))

    @Test
    fun formDraftRoundTrip() {
        val file = File(temp.root, "form-drafts.json")
        val store = FileFormDrafts(file, log)
        assertNull(store.load("k"))
        val draft = FormDraft(
            values = mapOf("colors" to listOf("red", FormDraft.OTHER), "name" to listOf("Ann")),
            others = mapOf("colors" to "teal"),
            sent = true,
        )
        store.save("k", draft)
        assertEquals(draft, store.load("k"))
        assertEquals(draft, FileFormDrafts(file, log).load("k"))
        store.clear()
        assertNull(store.load("k"))
        assertNull(FileFormDrafts(file, log).load("k"))
        assertEquals(emptyList<String>(), names(temp.root))
    }

    @Test
    fun formDraftsKeepNewest200() {
        val file = File(temp.root, "form-drafts.json")
        val store = FileFormDrafts(file, log)
        repeat(200) { store.save("k$it", answers("$it")) }
        // Saved again, the oldest becomes the newest, so the next oldest makes room.
        store.save("k0", answers("again"))
        store.save("k200", answers("200"))
        for (read in listOf(store, FileFormDrafts(file, log))) {
            assertNull(read.load("k1"))
            assertEquals(answers("again"), read.load("k0"))
            assertEquals(answers("2"), read.load("k2"))
            assertEquals(answers("200"), read.load("k200"))
        }
    }

    @Test
    fun emptyKeyNotSaved() {
        val file = File(temp.root, "form-drafts.json")
        val store = FileFormDrafts(file, log)
        store.save("", answers("Ann"))
        assertNull(store.load(""))
        assertFalse(file.exists())
    }

    @Test
    fun formDraftsThatCannotBeWrittenAreNotedNotThrown() {
        // A file where the folder should be.
        val blocked = temp.newFile("blocked")
        val store = FileFormDrafts(File(blocked, "form-drafts.json"), log)
        store.save("k", answers("Ann"))
        assertEquals(listOf("storage.write_failed"), events)
        assertEquals(answers("Ann"), store.load("k"))
    }

    @Test
    fun clearingFormDraftsRemovesBrokenCopies() {
        val file = File(temp.root, "form-drafts.json")
        file.writeText("not json")
        val store = FileFormDrafts(file, log)
        assertNull(store.load("k"))
        val other = temp.newFile("composer.json")
        store.clear()
        assertEquals(listOf(other.name), names(temp.root))
    }

    @Test
    fun clearAllAlsoRemovesLeftoverAndBrokenFiles() {
        val dir = temp.newFolder("sends")
        val store = FileSendRecordStore(dir, log)
        store.save(record("a"))
        File(dir, "b.json.tmp").writeText("text")
        File(dir, "c.json.broken-1").writeText("text")
        store.clearAll()
        assertEquals(emptyList<String>(), names(dir))
    }

    @Test
    fun logWritesOneLinePerEventAndMasksAnythingButIds() {
        val file = File(temp.root, "events.log")
        FileEventLog(file).log(
            "send.start",
            ids = mapOf("turnId" to "add dentist", "threadId" to "t-1", "long" to "a".repeat(81), "lines" to "a\nb"),
            numbers = mapOf("attempt" to 2L),
        )
        val line = file.readLines().single()
        assertTrue(line, Regex("\\d{4}-\\d\\d-\\d\\dT\\S+Z send\\.start turnId=\\? threadId=t-1 long=\\? lines=\\? attempt=2").matches(line))
    }

    @Test
    fun logDropsItsOlderHalfAboveTheLimit() {
        val file = File(temp.root, "events.log")
        val log = FileEventLog(file, maxBytes = 1_000)
        repeat(100) {
            log.log("tick", numbers = mapOf("n" to it.toLong()))
            assertTrue(file.length() <= 1_000)
        }
        val lines = file.readLines()
        assertTrue(lines.last().endsWith(" tick n=99"))
        // Whole lines only, and the newest ones.
        assertTrue(lines.all { it.matches(Regex("\\S+Z tick n=\\d+")) })
        val kept = lines.map { it.substringAfter("n=").toInt() }
        assertEquals((100 - kept.size..99).toList(), kept)
    }

    @Test
    fun exportGivesAFileEvenBeforeTheFirstEvent() {
        val file = File(temp.root, "logs/events.log")
        assertEquals(file, FileEventLog(file).export())
        assertTrue(file.isFile)
    }
}
