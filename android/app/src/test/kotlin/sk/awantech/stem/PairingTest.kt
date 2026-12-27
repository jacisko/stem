package sk.awantech.stem

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.Clock
import sk.awantech.stem.core.CredentialStore
import sk.awantech.stem.core.EventLog
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.AttachmentLimits
import sk.awantech.stem.core.attach.sweep
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.ComposerChoices
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.ChatListResult
import sk.awantech.stem.core.wire.Credentials
import sk.awantech.stem.core.wire.InboxState
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.storage.FileAttachmentStore
import sk.awantech.stem.storage.FileChatListCache
import sk.awantech.stem.storage.FileComposerPrefs
import sk.awantech.stem.storage.FileFormDrafts
import sk.awantech.stem.storage.FileDraftStore
import sk.awantech.stem.storage.FileSendRecordStore
import sk.awantech.stem.ui.mdx.DiagramOutcome
import sk.awantech.stem.ui.chat.shownReplies
import sk.awantech.stem.ui.mdx.DiagramOutcomes
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** A server that accepts one pairing code and notes what it is asked. */
private class PairServer(private val name: String) : AutoCloseable {
    /** When set, `/events` is served and every turn started is left without an answer. */
    @Volatile var dropsTurns = false

    val requests = mutableListOf<String>()
    private val server = MockWebServer()

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                val body = request.body?.utf8().orEmpty()
                synchronized(requests) { requests.add("$path $body") }
                return when {
                    path == "/pair" && "GOODCODE" in body ->
                        MockResponse(body = """{"ok":true,"result":{"deviceId":"device-$name","token":"token-$name"}}""")
                    path == "/pair" -> MockResponse(code = 401, body = """{"ok":false,"error":"that code has expired"}""")
                    dropsTurns && path == "/events" -> openStream()
                    dropsTurns && "backend:startTurn" in body -> MockResponse(code = 502)
                    path == "/rpc" -> MockResponse(body = """{"ok":true,"result":null}""")
                    else -> MockResponse(code = 404, body = """{"ok":false,"error":"not found"}""")
                }
            }
        }
        server.start()
    }

    /** One snapshot, then a stream that stays open. */
    private fun openStream(): MockResponse {
        val snapshot = "event: snapshot\ndata: {\"liveTurns\":[],\"execApprovals\":[]}\n\n"
        return MockResponse.Builder()
            .body(snapshot + ": later\n")
            .throttleBody(snapshot.length.toLong(), 30, TimeUnit.SECONDS)
            .build()
    }

    val url = server.url("/").toString().trimEnd('/')
    fun seen(text: String) = synchronized(requests) { requests.any { text in it } }
    fun count(text: String) = synchronized(requests) { requests.count { text in it } }
    override fun close() = server.close()
}

private class MemoryCredentials : CredentialStore {
    var stored: Credentials? = null
    var failSave = false
    override fun load() = stored
    override fun save(c: Credentials) {
        if (failSave) throw IOException("disk full")
        stored = c
    }
    override fun clear() {
        stored = null
    }
}

private object NoLog : EventLog {
    override fun log(event: String, ids: Map<String, String>, numbers: Map<String, Long>) = Unit
}

private object TestClock : Clock {
    override fun nowMs() = System.currentTimeMillis()
    override fun elapsedMs() = System.nanoTime() / 1_000_000
}

class PairingTest {
    @get:Rule val folder = TemporaryFolder()

    private val a = PairServer("a")
    private val b = PairServer("b")
    private val thread: ExecutorCoroutineDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    private val credentials = MemoryCredentials()
    private lateinit var drafts: FileDraftStore
    private lateinit var records: FileSendRecordStore
    private lateinit var cache: FileChatListCache
    private lateinit var attachments: FileAttachmentStore
    private lateinit var cameraShot: File
    private lateinit var sharedPictures: File
    private lateinit var composerPrefs: FileComposerPrefs
    private lateinit var formDrafts: FileFormDrafts
    private var forgotten = 0

    @Before
    fun setUp() {
        drafts = FileDraftStore(folder.newFolder("drafts"))
        records = FileSendRecordStore(folder.newFolder("sends"))
        cache = FileChatListCache(folder.newFolder("cache"))
        attachments = FileAttachmentStore(folder.newFolder("attachments"))
        cameraShot = File(folder.newFolder("camera"), "pending.jpg")
        sharedPictures = folder.newFolder("pictures")
        composerPrefs = FileComposerPrefs(File(folder.newFolder("composer"), "composer.json"))
        formDrafts = FileFormDrafts(File(folder.newFolder("forms"), "form-drafts.json"))
    }

    @After
    fun tearDown() {
        scope.cancel()
        thread.close()
        a.close()
        b.close()
    }

    private fun pairing() = Pairing(
        credentials, drafts, records, cache, attachments, cameraShot, sharedPictures, composerPrefs, formDrafts, scope,
        allowLoopbackHttp = true,
        openSession = {
            Session(it, drafts, records, cache, TestClock, NoLog, scope, composerPrefs = composerPrefs).apply { start() }
        },
        onForgotten = { forgotten++ },
    )

    private fun onThread(block: suspend () -> Unit) = runBlocking { withContext(thread) { block() } }

    private fun record(state: SendRecord.State = SendRecord.State.Sending, serverUrl: String? = null) = SendRecord(
        turnId = "turn-1",
        input = StartTurnInput("hello", "thread-1", "turn-1"),
        draftKey = "thread-1",
        draftId = "draft-1",
        firstAttemptMs = System.currentTimeMillis(),
        state = state,
        serverUrl = serverUrl,
    )

    private fun leaveData() {
        drafts.save("new", Draft("draft-2", "unsent"))
        cache.save("device-a", ChatListResult(emptyList(), null, InboxState()))
    }

    /** A copy old enough for a sweep to remove it, if nothing names it. */
    private fun keepCopy(id: String): AttachedFile {
        attachments.target(id, "jpg").apply {
            writeText("jpeg")
            assertTrue(setLastModified(System.currentTimeMillis() - 2 * AttachmentLimits.SWEEP_AGE_MS))
        }
        return AttachedFile(id, "$id.jpg", "image/jpeg", 4)
    }

    private suspend fun await(condition: () -> Boolean) = withTimeout(5_000) { while (!condition()) delay(10) }

    @Test
    fun pairingSavesCredentialsAndOpensASession() = onThread {
        val pairing = pairing()
        assertNull(pairing.session.value)
        assertNull(pairing.connect(a.url, "good-code"))
        assertEquals("device-a", credentials.stored?.deviceId)
        assertEquals("device-a", pairing.session.value?.creds?.deviceId)
    }

    @Test
    fun storedCredentialsOpenASessionAtStart() = onThread {
        credentials.stored = Credentials(a.url, "device-a", "token-a")
        assertNotNull(pairing().session.value)
    }

    @Test
    fun aRefusedCodeChangesNothing() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        leaveData()
        val session = pairing.session.value

        assertEquals(Problem.Server("that code has expired"), pairing.connect(b.url, "BADCODE2"))

        assertSame(session, pairing.session.value)
        assertEquals("device-a", credentials.stored?.deviceId)
        assertNotNull(drafts.load("new"))
        assertNotNull(cache.load("device-a"))
    }

    @Test
    fun plainHttpToAnotherHostIsRefusedBeforeAnyRequest() = onThread {
        val pairing = pairing()
        assertEquals(Problem.NotHttps, pairing.connect("http://stem.example", "good-code"))
        assertNull(pairing.session.value)
    }

    @Test
    fun switchingDeletesOpenSendsAndRevokesTheOldDevice() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        leaveData()
        records.save(record())

        assertNull(pairing.connect(b.url, "good-code"))

        assertEquals("device-b", pairing.session.value?.creds?.deviceId)
        assertTrue(records.all().isEmpty())
        assertNull(drafts.load("new"))
        assertNull(cache.load("device-a"))
        await { a.seen("devices:revoke") }
        assertTrue(!b.seen("backend:startTurn"))
    }

    @Test
    fun aSendBeingCheckedWhenTheServerIsSwitchedIsDroppedForGood() = onThread {
        a.dropsTurns = true
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        val old = pairing.session.value!!
        old.sends.send("thread-1", Draft("draft-1", "hello"), "thread-1", null, null)
        // Sent, resent on the fresh snapshot, and now waiting out the time between resends.
        await { a.count("backend:startTurn") == 2 && old.sends.sends.value.any { it is SendStatus.Checking } }

        assertNull(pairing.connect(b.url, "good-code"))
        // Longer than the wait between two resends.
        delay(5_500)

        assertTrue(records.all().isEmpty())
        assertEquals(2, a.count("backend:startTurn"))
        assertTrue(!b.seen("backend:startTurn"))
    }

    @Test
    fun aSwitchThatCannotBeSavedKeepsTheOldPairingAndItsSends() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        leaveData()
        records.save(record(SendRecord.State.AskUser))
        val session = pairing.session.value
        credentials.failSave = true

        assertEquals(Problem.PairingNotSaved, pairing.connect(b.url, "good-code"))

        assertSame(session, pairing.session.value)
        assertEquals(1, records.all().size)
        assertNotNull(drafts.load("new"))
    }

    @Test
    fun sendsLeftByAPairingThatIsGoneAreNotResentOnTheirOwn() = onThread {
        records.save(record(serverUrl = b.url))
        val pairing = pairing()

        assertNull(pairing.connect(b.url, "good-code"))

        assertEquals(listOf(SendRecord.State.AskUser), records.all().map { it.state })
        delay(200)
        assertTrue(!b.seen("backend:startTurn"))
        assertTrue(!b.seen("chats:history"))
    }

    @Test
    fun sendsLeftForAnotherServerAreNotOfferedToThisOne() = onThread {
        records.save(record(serverUrl = a.url))
        records.save(record(SendRecord.State.AskUser, serverUrl = a.url).copy(turnId = "turn-2"))
        records.save(record().copy(turnId = "turn-3"))
        val pairing = pairing()

        assertNull(pairing.connect(b.url, "good-code"))

        assertTrue(records.all().isEmpty())
        assertTrue(pairing.session.value!!.sends.sends.value.isEmpty())
    }

    @Test
    fun sendsLeftForAnotherServerGoBackToTheirDrafts() = onThread {
        // The same server paired under another address looks like another
        // server, and the record is the only copy of the text.
        records.save(record(serverUrl = a.url).copy(input = StartTurnInput("first", "thread-1", "turn-1")))
        records.save(
            record(SendRecord.State.AskUser, serverUrl = a.url)
                .copy(turnId = "turn-2", input = StartTurnInput("second", null, "turn-2"), draftKey = "new", draftId = "draft-3"),
        )
        drafts.save("new", Draft("draft-2", "typed later"))
        val pairing = pairing()

        assertNull(pairing.connect(b.url, "good-code"))

        assertEquals("first", drafts.load("thread-1")?.text)
        assertEquals("turn-1", drafts.load("thread-1")?.restoredFromTurnId)
        assertEquals("second\ntyped later", drafts.load("new")?.text)
        assertTrue(records.all().isEmpty())
        delay(200)
        assertTrue(!b.seen("backend:startTurn"))
    }

    @Test
    fun lostPairingDropsComponentText() = onThread {
        records.save(
            record(serverUrl = a.url).copy(
                input = StartTurnInput("Yes", "thread-1", "turn-1"),
                draftKey = "component:thread-1",
                restoreOnRefuse = false,
            ),
        )
        drafts.save("thread-1", Draft("draft-2", "typed later"))
        val pairing = pairing()

        assertNull(pairing.connect(b.url, "good-code"))

        assertNull(drafts.load("component:thread-1"))
        assertEquals(Draft("draft-2", "typed later"), drafts.load("thread-1"))
        assertTrue(records.all().isEmpty())
        delay(200)
        assertTrue(!b.seen("backend:startTurn"))
    }

    @Test
    fun aServerThatCannotBeReachedIsReportedAsSuch() = onThread {
        val gone = PairServer("gone")
        val url = gone.url
        gone.close()

        assertTrue(pairing().connect(url, "good-code") is Problem.Unreachable)
    }

    @Test
    fun unpairingDeletesEverythingAndRevokes() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        leaveData()
        records.save(record())

        pairing.unpair()

        assertNull(pairing.session.value)
        assertNull(credentials.stored)
        assertTrue(records.all().isEmpty())
        assertNull(drafts.load("new"))
        assertNull(cache.load("device-a"))
        assertEquals(1, forgotten)
        await { a.seen("devices:revoke") }
    }

    @Test
    fun unpairClearsAttachments() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        keepCopy("photo")

        pairing.unpair()

        assertTrue(attachments.ids().isEmpty())
    }

    @Test
    fun unpairDeletesAPendingCameraShot() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        cameraShot.writeText("jpeg")

        pairing.unpair()

        assertTrue(!cameraShot.exists())
    }

    @Test
    fun leaveEmptiesSharedPictures() = onThread {
        val shared = File(sharedPictures, "Stem-20260101-000000.png")
        shared.writeText("png")
        val pairing = pairing()
        pairing.connect(a.url, "good-code")

        pairing.unpair()

        assertTrue(!shared.exists())
    }

    @Test
    fun unpairClearsComposerPrefs() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        composerPrefs.save(ComposerChoices(model = "model-a", fast = true))

        pairing.unpair()

        assertNull(composerPrefs.load())
    }

    @Test
    fun serverSwitchClearsComposerPrefs() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        val choices = ComposerChoices(model = "model-a", fast = true)
        composerPrefs.save(choices)
        credentials.failSave = true

        assertEquals(Problem.PairingNotSaved, pairing.connect(b.url, "good-code"))

        assertEquals(choices, composerPrefs.load())

        credentials.failSave = false
        assertNull(pairing.connect(b.url, "good-code"))

        assertNull(composerPrefs.load())
    }

    @Test
    fun formDraftsClearedOnUnpairAndSwitch() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        val draft = FormDraft(values = mapOf("name" to listOf("Ann")), sent = true)
        formDrafts.save("k", draft)
        credentials.failSave = true

        assertEquals(Problem.PairingNotSaved, pairing.connect(b.url, "good-code"))

        assertEquals(draft, formDrafts.load("k"))

        credentials.failSave = false
        assertNull(pairing.connect(b.url, "good-code"))

        assertNull(formDrafts.load("k"))

        formDrafts.save("k", draft)
        pairing.unpair()

        assertNull(formDrafts.load("k"))
    }

    @Test
    fun diagramOutcomesClearedOnUnpairAndSwitch() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        val key = DiagramOutcomes.Key("graph TD\nA-->B", 300, dark = false)
        DiagramOutcomes[key] = DiagramOutcome.Drawn(120)

        assertNull(pairing.connect(b.url, "good-code"))
        assertNull(DiagramOutcomes[key])

        DiagramOutcomes[key] = DiagramOutcome.Failed
        pairing.unpair()
        assertNull(DiagramOutcomes[key])
    }

    @Test
    fun parsedRepliesClearedOnUnpairAndSwitch() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        shownReplies["a reply"] = emptyList()

        assertNull(pairing.connect(b.url, "good-code"))
        assertNull(shownReplies["a reply"])

        shownReplies["another reply"] = emptyList()
        pairing.unpair()
        assertNull(shownReplies["another reply"])
    }

    @Test
    fun serverSwitchClearsAttachmentsAfterCredentialsSaved() = onThread {
        val pairing = pairing()
        pairing.connect(a.url, "good-code")
        keepCopy("photo")
        credentials.failSave = true

        assertEquals(Problem.PairingNotSaved, pairing.connect(b.url, "good-code"))

        assertNotNull(attachments.file("photo"))

        credentials.failSave = false
        assertNull(pairing.connect(b.url, "good-code"))

        assertTrue(attachments.ids().isEmpty())
    }

    @Test
    fun lostPairingGivesFilesBackToDrafts() = onThread {
        val entry = keepCopy("photo")
        keepCopy("orphan")
        records.save(record(serverUrl = a.url).copy(entries = listOf(entry)))
        val pairing = pairing()

        assertNull(pairing.connect(b.url, "good-code"))

        assertEquals(listOf(entry), drafts.load("thread-1")?.files)
        assertTrue(records.all().isEmpty())
        assertNull(attachments.file("orphan"))
        sweep(attachments, drafts, records, System.currentTimeMillis())
        assertNotNull(attachments.file("photo"))
    }

    @Test
    fun pairingGoesOnWhenTheCallerStopsWaiting() = onThread {
        val pairing = pairing()
        val caller = scope.launch { pairing.connect(a.url, "good-code") }
        await { a.seen("/pair") || caller.isCompleted }
        caller.cancel()
        await { pairing.session.value != null }
    }
}
