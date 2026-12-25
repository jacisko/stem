package sk.awantech.stem.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.NoteResult
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.fake.StartMode
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.ModelSummary
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.StartTurnInput

class SessionTest {
    @get:Rule val folder = TemporaryFolder()

    private val server = FakeStemServer()
    private val records = MemorySendRecordStore()
    private val clock = FakeClock(1_000_000)
    private val log = MemoryEventLog()

    @After fun closeServer() = server.close()

    private fun test(attachments: AttachmentFiles? = null, block: suspend (Session) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = Session(
            server.creds, MemoryDraftStore(), records, MemoryChatListCache(), clock, log, scope, attachments,
        )
        try {
            withTimeout(20_000) { block(session) }
        } finally {
            session.close()
            scope.cancel()
        }
    }

    private fun starts() = server.rpcs.count { it.channel == Channels.BACKEND_START_TURN }

    /** A store on the wall clock, which the copies' times come from. */
    private fun copies(): MemoryAttachmentFiles {
        clock.now = System.currentTimeMillis()
        return MemoryAttachmentFiles(folder.newFolder())
    }

    private fun MemoryAttachmentFiles.putOrphan(id: String) = put(id, id.toByteArray(), ageMs = 25 * 3_600_000L)

    /** The sweep runs off the session's thread, so its effect is waited for. */
    private suspend fun MemoryAttachmentFiles.awaitGone(id: String) = withTimeout(5_000) {
        while (id in ids()) delay(20)
    }

    @Test fun sweepRunsAfterStart() {
        val files = copies()
        files.putOrphan("old")
        test(files) { session ->
            session.start()
            files.awaitGone("old")
        }
    }

    @Test fun sweepRunsAfterSettle() {
        val files = copies()
        files.putOrphan("atStart")
        test(files) { session ->
            session.start()
            files.awaitGone("atStart")
            files.putOrphan("later")

            session.sends.send("thread-9", Draft("d1", "hello"), "thread-9", null, null)
            session.sends.sends.first { it.singleOrNull() is SendStatus.Accepted }

            files.awaitGone("later")
        }
    }

    @Test fun anActionOutlivesItsCallerAndEndsWithTheSession() = test { session ->
        val finish = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        coroutineScope {
            launch { session.launch { finish.await(); done.complete(Unit) } }
        }
        finish.complete(Unit)
        done.await()

        session.close()
        var ran = false
        session.launch { ran = true }
        delay(100)
        assertEquals(false, ran)
    }

    private fun serveModels() = server.handle(Channels.BACKEND_LIST_MODELS) {
        StemJson.json.encodeToJsonElement(
            ListSerializer(ModelSummary.serializer()),
            listOf(ModelSummary("a"), ModelSummary("b")),
        )
    }

    private fun rpcs(channel: String) = server.rpcs.count { it.channel == channel }

    @Test fun modelsRefreshedOnSnapshot() {
        serveModels()
        server.handle(Channels.SETTINGS_GET) {
            StemJson.json.parseToJsonElement("""{"webSearch":{"main":true},"defaults":{"model":"b"}}""")
        }
        test { session ->
            session.start()
            session.composer.models.first { it.isNotEmpty() }
            // The server's default is adopted only if its settings were already in place.
            session.composer.choices.first { it.model == "b" }
            val before = rpcs(Channels.BACKEND_LIST_MODELS)
            session.connection.refresh()
            while (rpcs(Channels.BACKEND_LIST_MODELS) == before) delay(10)
        }
    }

    @Test fun modelsNotRefreshedWhenSettingsFail() {
        // With no handler for the settings the fake server refuses the call.
        serveModels()
        test { session ->
            session.start()
            while (rpcs(Channels.SETTINGS_GET) == 0) delay(10)
            delay(300)
            assertEquals(0, rpcs(Channels.BACKEND_LIST_MODELS))
        }
    }

    @Test fun aLostAnswerInBackgroundWaitsForTheForeground() = test { session ->
        session.start()
        session.connection.status.first { it == ConnectionStatus.Live }
        session.connection.background()
        server.startMode = StartMode.DropAnswer

        session.sends.send("thread-9", Draft("d1", "hello"), "thread-9", null, null)
        session.sends.sends.first { it.singleOrNull() is SendStatus.Checking }
        delay(300)
        assertEquals(1L, session.connection.snapshots.value)
        assertEquals(1, starts())

        session.connection.foreground()
        session.sends.sends.first { it.singleOrNull() is SendStatus.Accepted }
        assertEquals(1, starts())
    }

    @Test fun aSessionStartedInBackgroundSettlesItsSendsInTheForeground() = test { session ->
        records.save(
            SendRecord(
                turnId = "turn-1",
                input = StartTurnInput("hello", "thread-9", "turn-1"),
                draftKey = "thread-9",
                draftId = "d1",
                firstAttemptMs = clock.now,
            ),
        )
        session.connection.background()
        session.start()
        delay(300)
        assertEquals(0L, session.connection.snapshots.value)
        assertEquals(0, server.rpcs.size)

        session.connection.foreground()
        session.sends.sends.first { it.singleOrNull() is SendStatus.Accepted }
        assertEquals(1, server.turnsStarted("turn-1"))
    }

    private fun answerNotes(json: String) =
        server.handle(Channels.MEMORY_ADD_NOTE) { StemJson.json.parseToJsonElement(json) }

    @Test fun addNoteSendsText() {
        answerNotes("""{"saved":true,"factId":7}""")
        test { session ->
            session.addNote("buy milk", emptyList())
            val call = server.rpcs.single { it.channel == Channels.MEMORY_ADD_NOTE }
            assertEquals(JsonArray(listOf(JsonPrimitive("buy milk"))), call.args)
            val entry = log.entries.single { it.event == "note.add" }
            assertEquals(emptyMap<String, String>(), entry.ids)
            assertEquals(mapOf("pictures" to 0L), entry.numbers)
        }
    }

    @Test fun addNoteReasonsMapToResults() = test { session ->
        answerNotes("""{"saved":true}""")
        assertEquals(NoteResult.Saved, session.addNote("buy milk", emptyList()))
        answerNotes("""{"saved":false,"reason":"secret"}""")
        assertEquals(NoteResult.NotSaved("secret"), session.addNote("buy milk", emptyList()))
    }

    // With no handler for the channel the fake server refuses the call.
    @Test fun addNoteServerErrorGivesFailed() = test { session ->
        assertEquals(
            NoteResult.Failed(Problem.Server("Rejected local call: memory:addNote")),
            session.addNote("buy milk", emptyList()),
        )
    }

    @Test fun addNoteWithFileGivesNotPicturesWithoutCall() = test { session ->
        val file = AttachedFile("f1", "a.txt", "text/plain", 3)
        assertEquals(NoteResult.NotPictures, session.addNote("buy milk", listOf(file)))
        assertEquals(0, rpcs(Channels.MEMORY_ADD_NOTE))
    }
}
