package sk.awantech.stem.storage

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.StartTurnInput
import java.io.File
import java.security.KeyStore

@RunWith(AndroidJUnit4::class)
class StorageTest {
    private val target = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(target.cacheDir, "storage-test")

    // A folder and a key of their own, so that a run never touches the pairing of the installed app.
    private val context: Context = object : ContextWrapper(target) {
        override fun getFilesDir(): File = File(root, "files").apply { mkdirs() }
    }
    private val alias = "stem.credentials.test"
    private val credentials = Credentials("https://stem.example", "device-1", "not-a-real-token")

    private fun credentialStore() = KeystoreCredentialStore(context, alias = alias)

    private fun record() = SendRecord(
        turnId = "turn-1",
        input = StartTurnInput("add dentist", turnId = "turn-1"),
        draftKey = "new",
        draftId = "d1",
        firstAttemptMs = 1,
    )

    @Before
    @After
    fun clean() {
        root.deleteRecursively()
        credentialStore().clear()
    }

    @Test
    fun credentialsRoundTripAndAreEncrypted() {
        credentialStore().save(credentials)
        assertEquals(credentials, credentialStore().load())
        val stored = File(context.filesDir, "credentials.bin").readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(stored.contains(credentials.token))
        assertFalse(stored.contains(credentials.serverUrl))
    }

    @Test
    fun missingKeyReturnsNull() {
        credentialStore().save(credentials)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
        assertNull(credentialStore().load())
    }

    @Test
    fun draftDeleteRespectsId() {
        val store = FileDraftStore(File(root, "drafts"))
        store.save("new", Draft("d2", "newer"))
        assertFalse(store.delete("new", "d1"))
        assertEquals("newer", store.load("new")?.text)
        assertTrue(store.delete("new", "d2"))
        assertNull(store.load("new"))
    }

    @Test
    fun recordsRoundTrip() {
        val store = FileSendRecordStore(File(root, "sends"))
        store.save(record())
        assertEquals(listOf(record()), FileSendRecordStore(File(root, "sends")).all())
        store.delete("turn-1")
        assertEquals(emptyList<SendRecord>(), store.all())
    }

    @Test
    fun brokenFileIsRenamed() {
        val dir = File(root, "drafts").apply { mkdirs() }
        File(dir, "new.json").writeText("{half")
        assertNull(FileDraftStore(dir).load("new"))
        assertTrue(dir.list()!!.single().startsWith("new.json.broken-"))
    }

    @Test
    fun copiesSurviveStoreRecreation() {
        val dir = File(context.filesDir, "attachments")
        val first = FileAttachmentStore(dir)
        val id = first.newId()
        AtomicFiles.write(first.target(id, "jpg"), "photo".byteInputStream(), limit = 100)
        val second = FileAttachmentStore(dir)
        assertEquals("photo", second.file(id)?.readText())
        assertEquals(setOf(id), second.ids().keys)
    }

    @Test
    fun atomicWriteLeavesNoTmp() {
        // A folder of its own: clean() leaves root/files behind, because clearing the credentials creates it.
        val dir = File(root, "atomic").apply { mkdirs() }
        val file = File(dir, "a.json")
        AtomicFiles.write(file, "one".toByteArray())
        AtomicFiles.write(file, "two".toByteArray())
        assertEquals("two", file.readText())
        assertEquals(listOf("a.json"), dir.list()!!.toList())
    }

    @Test
    fun logRejectsTextInIds() {
        val file = File(root, "events.log")
        FileEventLog(file).log("x", ids = mapOf("turnId" to "add dentist"))
        assertTrue(file.readText().trimEnd().endsWith(" x turnId=?"))
    }

    @Test
    fun logStaysUnderLimit() {
        val file = File(root, "events.log")
        val log = FileEventLog(file, maxBytes = 1_000)
        repeat(100) { log.log("tick", numbers = mapOf("n" to it.toLong())) }
        assertTrue(file.length() <= 1_000)
        assertTrue(file.readText().trimEnd().endsWith(" tick n=99"))
    }

    @Test
    fun clearAllEmptiesStores() {
        val drafts = FileDraftStore(File(root, "drafts")).apply { save("new", Draft("d1", "text")) }
        val records = FileSendRecordStore(File(root, "sends")).apply { save(record()) }
        val cache = FileChatListCache(File(root, "chat-list")).apply {
            save("device-1", ChatListResult(chats = emptyList(), inbox = InboxState()))
        }
        val pairing = credentialStore().apply { save(credentials) }

        drafts.clearAll()
        records.clearAll()
        cache.clear()
        pairing.clear()

        assertNull(drafts.load("new"))
        assertEquals(emptyList<SendRecord>(), records.all())
        assertNull(cache.load("device-1"))
        assertNull(pairing.load())
        assertEquals(emptyList<File>(), root.walk().filter { it.isFile }.toList())
    }
}
