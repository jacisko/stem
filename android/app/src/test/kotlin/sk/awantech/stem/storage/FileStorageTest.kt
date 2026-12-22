package sk.awantech.stem.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.ChatSummary
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.StartTurnInput
import java.io.File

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
    fun missingFileIsNotReportedAsBroken() {
        assertNull(AtomicFiles.read(File(temp.root, "a.json"), { it }, log))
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
