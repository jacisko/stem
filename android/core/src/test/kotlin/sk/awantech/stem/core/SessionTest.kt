package sk.awantech.stem.core

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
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
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.chat.LearnResult
import sk.awantech.stem.core.compose.NoteResult
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.fake.StartMode
import sk.awantech.stem.core.image.ImageResult
import sk.awantech.stem.core.net.ConnectionStatus
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.send.SendRecord
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.GeneratedImageRef
import sk.awantech.stem.core.wire.ModelSummary
import sk.awantech.stem.core.wire.Persona
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.StartTurnInput

class SessionTest {
    @get:Rule val folder = TemporaryFolder()

    private val server = FakeStemServer()
    private val drafts = MemoryDraftStore()
    private val records = MemorySendRecordStore()
    private val clock = FakeClock(1_000_000)
    private val log = MemoryEventLog()

    @After fun closeServer() = server.close()

    private fun test(attachments: AttachmentFiles? = null, block: suspend (Session) -> Unit) = runBlocking {
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = Session(
            server.creds, drafts, records, MemoryChatListCache(), clock, log, scope, attachments,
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

    @Test fun picturesAreAskedForByThreadFirst() {
        server.handle(Channels.CHATS_IMAGE) { JsonNull }
        server.handle(Channels.CHATS_REMOTE_IMAGE) { JsonPrimitive("data:image/png;base64,AQID") }
        test { session ->
            assertEquals(ImageResult.Gone, session.images.generated(GeneratedImageRef("img_1", "t1", "image/png")))
            session.images.remote("t2", "https://example.test/a.png") as ImageResult.Bytes
            assertEquals(
                listOf(listOf("t1", "img_1"), listOf("t2", "https://example.test/a.png")),
                server.rpcs.map { rpc -> rpc.args.map { (it as JsonPrimitive).content } },
            )
        }
    }

    @Test fun picturesShowOnlyWhereTheServerListsTheChannel() {
        server.channels = listOf(Channels.CHATS_IMAGE)
        test { session ->
            assertEquals(false, session.canShowGenerated.value)
            session.start()
            session.canShowGenerated.first { it }
            assertEquals(false, session.canShowRemote.value)
        }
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

    @Test fun draftReturnsEmitsToCollector() = test { session ->
        val got = CompletableDeferred<Unit>()
        coroutineScope {
            launch(start = CoroutineStart.UNDISPATCHED) {
                session.draftReturns.first()
                got.complete(Unit)
            }
            session.draftReturned()
            got.await()
        }
    }

    private fun serveModels() = server.handle(Channels.BACKEND_LIST_MODELS) {
        StemJson.json.encodeToJsonElement(
            ListSerializer(ModelSummary.serializer()),
            listOf(ModelSummary("a"), ModelSummary("b")),
        )
    }

    private fun rpcs(channel: String) = server.rpcs.count { it.channel == channel }

    private fun servePersonas(json: String) = server.handle(Channels.PERSONAS_LIST) {
        StemJson.json.parseToJsonElement(json)
    }

    private fun emitPersonasChanged() = server.emit(Channels.PERSONAS_CHANGED, JsonPrimitive(0))

    @Test fun personasLoadOnStart() {
        servePersonas("""[{"id":"a","name":"Ada","clients":true,"prompt":"p","builtin":false}]""")
        test { session ->
            session.start()
            assertEquals(listOf(Persona("a", "Ada", true)), session.personas.first { it.isNotEmpty() })
        }
    }

    @Test fun personasLoadWhenSettingsFails() {
        // With no handler for the settings the fake server refuses the call.
        servePersonas("""[{"id":"a","name":"Ada"}]""")
        test { session ->
            session.start()
            assertEquals(listOf(Persona("a", "Ada")), session.personas.first { it.isNotEmpty() })
        }
    }

    @Test fun personasReloadOnPush() {
        servePersonas("""[{"id":"a","name":"Ada"}]""")
        test { session ->
            session.start()
            session.personas.first { it.isNotEmpty() }
            servePersonas("""[{"id":"b","name":"Bo","clients":true}]""")
            emitPersonasChanged()
            session.personas.first { it == listOf(Persona("b", "Bo", true)) }
            session.chatPersonas.first { it == listOf(Persona("b", "Bo", true)) }
        }
    }

    @Test fun failedLoadKeepsLastList() {
        servePersonas("""[{"id":"a","name":"Ada","clients":true}]""")
        test { session ->
            session.start()
            session.personas.first { it.isNotEmpty() }
            val before = rpcs(Channels.PERSONAS_LIST)
            servePersonas(""""not a list"""")
            emitPersonasChanged()
            while (rpcs(Channels.PERSONAS_LIST) == before) delay(10)
            delay(300)
            assertEquals(listOf(Persona("a", "Ada", true)), session.personas.value)
            assertEquals(listOf(Persona("a", "Ada", true)), session.chatPersonas.value)
        }
    }

    @Test fun chatPersonasOnlyClients() {
        servePersonas("""[{"id":"a","name":"Ada","clients":true},{"id":"b","name":"Bo","clients":false},{"id":"c","name":"Cy"}]""")
        test { session ->
            session.start()
            assertEquals(listOf("a"), session.chatPersonas.first { it.isNotEmpty() }.map { it.id })
            assertEquals(listOf("a", "b", "c"), session.personas.value.map { it.id })
        }
    }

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

    @Test fun chatControllerGetsSessionChannels() = test { session ->
        server.channels = listOf(Channels.CHATS_ENQUEUE)
        session.start()
        session.channels.first { Channels.CHATS_ENQUEUE in it }
        assertEquals(true, session.chat("thread-a", null).canQueue.first())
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

    private fun picture(id: String, name: String, mime: String = "image/jpeg") = AttachedFile(id, name, mime, 3)

    private fun noteArgs() = server.rpcs.single { it.channel == Channels.MEMORY_ADD_NOTE }.args

    private fun json(text: String) = StemJson.json.parseToJsonElement(text)

    @Test fun addNoteSendsPictureInlineWithMime() {
        answerNotes("""{"saved":true}""")
        val files = copies().apply { put("f1", "cat".toByteArray()) }
        test(files) { session ->
            assertEquals(NoteResult.Saved, session.addNote("my cat", listOf(picture("f1", "cat.png", "image/png"))))
            assertEquals(
                json("""["my cat",[{"name":"cat.png","dataBase64":"Y2F0","mime":"image/png"}]]"""),
                noteArgs(),
            )
            assertEquals(mapOf("pictures" to 1L), log.entries.single { it.event == "note.add" }.numbers)
        }
    }

    @Test fun addNotePdfPagesSentAsImages() {
        answerNotes("""{"saved":true}""")
        val files = copies().apply {
            put("pdf", "doc".toByteArray())
            put("p1", "one".toByteArray())
            put("p2", "two".toByteArray())
        }
        val pdf = AttachedFile(
            "pdf", "a.pdf", "application/pdf", 3,
            pages = listOf(picture("p1", "a p1.jpg"), picture("p2", "a p2.jpg")),
        )
        test(files) { session ->
            session.addNote("", listOf(pdf))
            assertEquals(
                json(
                    """[{"name":"a p1.jpg","dataBase64":"b25l","mime":"image/jpeg"},
                        {"name":"a p2.jpg","dataBase64":"dHdv","mime":"image/jpeg"}]""",
                ),
                noteArgs()[1].jsonArray,
            )
            assertEquals(mapOf("pictures" to 2L), log.entries.single { it.event == "note.add" }.numbers)
        }
    }

    @Test fun addNotePdfAsFileGivesNotPicturesWithoutCall() {
        val files = copies().apply { put("pdf", "doc".toByteArray()) }
        test(files) { session ->
            val sent = listOf(picture("pdf", "a.pdf", "application/pdf"))
            assertEquals(NoteResult.NotPictures, session.addNote("buy milk", sent))
            assertEquals(0, rpcs(Channels.MEMORY_ADD_NOTE))
            assertEquals(0, log.entries.count { it.event == "note.add" })
        }
    }

    // Under 25 MB on disk, over it once base64 has added a third.
    @Test fun addNoteOverLimitGivesTooLargeWithoutCall() {
        answerNotes("""{"saved":true}""")
        val files = copies().apply { put("f1", ByteArray(20 * 1024 * 1024)) }
        test(files) { session ->
            assertEquals(NoteResult.TooLarge, session.addNote("big", listOf(picture("f1", "big.jpg"))))
            assertEquals(0, rpcs(Channels.MEMORY_ADD_NOTE))
            assertEquals(0, log.entries.count { it.event == "note.add" })
        }
    }

    @Test fun learnRemovesTheCopiesOfItsDraft() {
        val files = copies().apply {
            put("pdf", "doc".toByteArray())
            put("p1", "one".toByteArray())
            put("late", "dog".toByteArray())
            put("other", "owl".toByteArray())
        }
        val pdf = AttachedFile("pdf", "a.pdf", "application/pdf", 3, pages = listOf(picture("p1", "a p1.jpg")))
        val draft = Draft("d1", "/learn tests", files = listOf(pdf))
        drafts.save("chat:t1", draft)
        test(files) { session ->
            val answer = CompletableDeferred<LearnResult>()
            val call = session.learns.run(draft, { "chat:t1" }) { answer.await() }
            drafts.save("chat:t1", draft.copy(files = draft.files + picture("late", "b.jpg")))
            answer.complete(LearnResult.Message("Learned"))
            call.await()
            assertEquals(null, drafts.load("chat:t1"))
            assertEquals(setOf("other"), files.ids().keys)
        }
    }

    @Test fun savedPictureNoteRemovesTheCopies() {
        val files = copies().apply {
            put("f1", "cat".toByteArray())
            put("late", "dog".toByteArray())
            put("other", "owl".toByteArray())
        }
        val draft = Draft("d1", "my cat", files = listOf(picture("f1", "cat.jpg")))
        drafts.save("chat:t1", draft)
        // A picture attached while the save is under way goes with the draft.
        server.handle(Channels.MEMORY_ADD_NOTE) {
            drafts.save("chat:t1", draft.copy(files = draft.files + picture("late", "dog.jpg")))
            json("""{"saved":true}""")
        }
        test(files) { session ->
            assertEquals(NoteResult.Saved, session.notes.save(draft) { "chat:t1" }.await())
            assertEquals(setOf("other"), files.ids().keys)
            assertEquals(null, drafts.load("chat:t1"))
        }
    }

    @Test fun unsavedPictureNoteKeepsTheCopies() {
        answerNotes("""{"saved":false,"reason":"image"}""")
        val files = copies().apply { put("f1", "cat".toByteArray()) }
        val draft = Draft("d1", "my cat", files = listOf(picture("f1", "cat.jpg")))
        drafts.save("chat:t1", draft)
        test(files) { session ->
            assertEquals(NoteResult.NotSaved("image"), session.notes.save(draft) { "chat:t1" }.await())
            assertEquals(setOf("f1"), files.ids().keys)
            assertEquals(draft, drafts.load("chat:t1"))
        }
    }
}
