package sk.awantech.stem.core.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import sk.awantech.stem.core.Session
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.compose.TurnSettings
import sk.awantech.stem.core.fake.FakeClock
import sk.awantech.stem.core.fake.FakeStemServer
import sk.awantech.stem.core.fake.MemoryAttachmentFiles
import sk.awantech.stem.core.fake.MemoryChatListCache
import sk.awantech.stem.core.fake.MemoryDraftStore
import sk.awantech.stem.core.fake.MemoryEventLog
import sk.awantech.stem.core.fake.MemorySendRecordStore
import sk.awantech.stem.core.net.Connection
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.net.StemClient
import sk.awantech.stem.core.net.StreamEvent
import sk.awantech.stem.core.send.FileUploader
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.ChatQueueChanged
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.QueueTaken
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.StemJson
import sk.awantech.stem.core.wire.TurnAttachment

class ChatQueueTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var files: MemoryAttachmentFiles

    @Before fun makeFiles() {
        files = MemoryAttachmentFiles(folder.newFolder())
    }

    // Decoding

    @Test
    fun queueChangedDecodes() {
        val text = """
        {"threadId":"t1","items":[
          {"id":"q1","threadId":"t1","text":"also this","createdAt":1764150000000,"state":"queued","canSteer":true,"deviceId":"d"},
          {"id":"q2","threadId":"t1","text":"","attachments":[{"kind":"image","name":"a.png"}],"createdAt":1764150000001,"state":"steering","canSteer":false}
        ]}
        """
        val c = StemJson.json.decodeFromString(ChatQueueChanged.serializer(), text)
        assertEquals(listOf("q1", "q2"), c.items.map { it.id })
        assertFalse(c.items[0].steering)
        assertTrue(c.items[1].steering)
        assertEquals("a.png", c.items[1].attachments?.first()?.name)
        assertNull(c.sent)
    }

    @Test
    fun queueChangedWithSent() {
        val text = """{"threadId":"t1","items":[],"sent":{"turnId":"turn-9","text":"a\n\nb","ids":["q1","q2"]}}"""
        val c = StemJson.json.decodeFromString(ChatQueueChanged.serializer(), text)
        assertEquals("turn-9", c.sent?.turnId)
        assertEquals(listOf("q1", "q2"), c.sent?.ids)
    }

    @Test
    fun steeredHistoryMessage() {
        val m = StemJson.json.decodeFromString(
            ChatMessage.serializer(),
            """{"id":"u2","role":"user","content":"stop that","steered":true}""",
        )
        assertEquals(true, m.steered)
    }

    // State

    private fun reply(text: String, turn: String = "t") =
        ChatMessage(id = "assistant-$turn", role = "assistant", content = text, turnId = turn, runtimeTurnId = turn)

    @Test
    fun steerSplitsTheReply() {
        val before = listOf(ChatMessage(id = "u1", role = "user", content = "hi"), reply("Working on"))
        val (messages, splitAt) = ChatReducer.steer(before, "t", "s1", "use metric")
        assertEquals(10, splitAt)
        assertEquals(listOf("u1", "assistant-t~s1", "steer-s1"), messages.map { it.id })
        assertEquals(true, messages.last().steered)
        assertEquals("use metric", messages.last().content)
        // The rest of the turn streams into a fresh assistant-t under it.
        assertFalse(messages.any { it.id == "assistant-t" })
    }

    @Test
    fun steerReplayIsIgnored() {
        val once = ChatReducer.steer(listOf(reply("x")), "t", "s1", "y").first
        val twice = ChatReducer.steer(once, "t", "s1", "y")
        assertEquals(once, twice.first)
        assertNull(twice.second)
    }

    @Test
    fun steerBeforeAnyReplyText() {
        val (messages, splitAt) =
            ChatReducer.steer(listOf(ChatMessage(id = "u1", role = "user", content = "hi")), "t", "s1", "y")
        assertNull(splitAt)
        assertEquals(listOf("u1", "steer-s1"), messages.map { it.id })
    }

    @Test
    fun completedTextAfterSplit() {
        assertEquals("Done, in metric.", ChatReducer.afterSplit("Working on\n\nDone, in metric.", 10))
        assertEquals("whole", ChatReducer.afterSplit("whole", null))
        assertEquals("", ChatReducer.afterSplit("short", 10))
    }

    @Test
    fun queueSentAddsOneBubble() {
        val sent = ChatQueueChanged.Sent(turnId = "turn-9", text = "a\n\nb", ids = listOf("q1"), attachments = null)
        val once = ChatReducer.queueSent(listOf(reply("done")), sent)
        assertEquals("local-turn-9", once.last().id)
        assertTrue(once.last().optimistic)
        assertEquals(once.size, ChatReducer.queueSent(once, sent).size)
    }

    // Through the reducer

    private fun queueChanged(payload: String) =
        ChatInput.Event(StreamEvent.Push(Channels.CHATS_QUEUE_CHANGED, json(payload)))

    private val item = """{"id":"q1","threadId":"t1","text":"also this","createdAt":1,"state":"queued","canSteer":true}"""

    @Test
    fun queueChangedReplacesTheQueue() {
        val s = ChatState(threadId = "t1").after(queueChanged("""{"threadId":"t1","items":[$item]}"""))
        assertEquals(listOf("q1"), s.queue.map { it.id })
        val other = ChatState(threadId = "t1").after(queueChanged("""{"threadId":"t2","items":[$item]}"""))
        assertTrue(other.queue.isEmpty())
    }

    @Test
    fun failedQueueStartRemovesBubble() {
        val sent = ChatState(threadId = "t1").after(
            queueChanged("""{"threadId":"t1","items":[],"sent":{"turnId":"turn-9","text":"also this","ids":["q1"]}}"""),
        )
        assertEquals(listOf("local-turn-9"), sent.messages.map { it.id })
        assertEquals(setOf("turn-9"), sent.foreignTurns)
        assertEquals(mapOf("q1" to "turn-9"), sent.queueSentTurn)

        val back = sent.after(queueChanged("""{"threadId":"t1","items":[$item]}"""))
        assertTrue(back.messages.isEmpty())
        assertEquals(listOf("q1"), back.queue.map { it.id })
        assertTrue(back.queueSentTurn.isEmpty())
    }

    // Server actions

    private val server = FakeStemServer()
    private val client = StemClient(server.creds)
    private val log = MemoryEventLog()
    private val settingsAsked = mutableListOf<Boolean>()

    /** Written on the test's thread, read also by the fake server's handlers. */
    @Volatile private var chat = ChatState(threadId = THREAD)

    @After fun closeServer() = server.close()

    private fun apply(input: ChatInput) {
        chat = ChatReducer.reduce(chat, input, emptyMap(), true).first
    }

    private fun actions() = ChatQueueActions(
        client,
        dispatch = ::apply,
        threadId = { chat.threadId },
        loadQueue = {
            val items = client.call(
                Channels.CHATS_QUEUE_LIST,
                listOf(JsonPrimitive(THREAD)),
                ListSerializer(QueuedChatMessage.serializer()),
            )
            apply(ChatInput.QueueLoaded(items))
        },
        turnSettings = {
            settingsAsked.add(it)
            TurnSettings("model-x", "high", "priority", format = "md")
        },
        uploader = FileUploader(client, files, Connection(server.creds, CoroutineScope(Job())), log) {
            error("A queued upload must not pause")
        },
        files = files,
        log = log,
    )

    private fun attached(id: String, name: String = "$id.png", mime: String = "image/png"): AttachedFile {
        files.put(id, "bytes of $id".toByteArray())
        return AttachedFile(id, name, mime, "bytes of $id".length.toLong())
    }

    private fun withPicture() = Draft("d1", "look", files = listOf(attached("a")))

    private fun takeEnqueues() {
        server.handle(Channels.CHATS_ENQUEUE) { StemJson.json.encodeToJsonElement(QueuedChatMessage.serializer(), row("q1")) }
        server.handle(Channels.CHATS_QUEUE_LIST) { rows(row("q1")) }
    }

    private fun row(id: String, text: String = "text $id", state: String = "queued") =
        QueuedChatMessage(id, THREAD, text, createdAt = 1.0, state = state, canSteer = true)

    private fun rows(vararg items: QueuedChatMessage) =
        StemJson.json.encodeToJsonElement(ListSerializer(QueuedChatMessage.serializer()), items.toList())

    private fun taken(vararg items: QueueTaken) =
        StemJson.json.encodeToJsonElement(ListSerializer(QueueTaken.serializer()), items.toList())

    private fun channels() = server.rpcs.map { it.channel }

    private fun args(channel: String) = server.rpcs.single { it.channel == channel }.args

    private fun queueWith(vararg items: QueuedChatMessage) {
        chat = chat.copy(queue = items.toList())
    }

    @Test
    fun enqueueSendsNoTurnIdThenLoadsQueue() = runBlocking {
        server.handle(Channels.CHATS_ENQUEUE) { StemJson.json.encodeToJsonElement(QueuedChatMessage.serializer(), row("q1", "hello")) }
        server.handle(Channels.CHATS_QUEUE_LIST) { rows(row("q1", "hello")) }

        assertTrue(actions().enqueue(Draft("d1", "hello", personaId = "p1", isPrivate = true), steer = false))

        assertEquals(listOf(Channels.CHATS_ENQUEUE, Channels.CHATS_QUEUE_LIST), channels())
        val input = args(Channels.CHATS_ENQUEUE).single() as JsonObject
        assertEquals(JsonPrimitive("hello"), input["input"])
        assertEquals(JsonPrimitive(THREAD), input["threadId"])
        assertEquals(JsonPrimitive("model-x"), input["model"])
        assertEquals(JsonPrimitive("high"), input["effort"])
        assertEquals(JsonPrimitive("priority"), input["serviceTier"])
        assertEquals(setOf("input", "threadId", "model", "effort", "serviceTier"), input.keys)
        assertEquals(listOf(false), settingsAsked)
        assertEquals(listOf("q1"), chat.queue.map { it.id })
        assertEquals(listOf("queue.enqueue"), log.entries.map { it.event })
        assertEquals("q1", log.entries.single().ids["queueId"])
        assertTrue(log.entries.none { e -> e.ids.values.any { "hello" in it } })
    }

    @Test
    fun enqueueWithSteerSteersReturnedId() = runBlocking {
        server.handle(Channels.CHATS_ENQUEUE) { StemJson.json.encodeToJsonElement(QueuedChatMessage.serializer(), row("q1")) }
        server.handle(Channels.CHATS_QUEUE_LIST) { rows(row("q1")) }
        server.handle(Channels.CHATS_QUEUE_STEER) { rows(row("q1", state = "steering")) }

        assertTrue(actions().enqueue(Draft("d1", "now"), steer = true))

        assertEquals(listOf(Channels.CHATS_ENQUEUE, Channels.CHATS_QUEUE_LIST, Channels.CHATS_QUEUE_STEER), channels())
        assertEquals(JsonArray(listOf(JsonPrimitive("q1"))), args(Channels.CHATS_QUEUE_STEER))
        assertNull(chat.error)
    }

    @Test
    fun enqueueErrorReturnsFalseAndSetsError() = runBlocking {
        // Without a handler the fake server refuses the call.
        assertFalse(actions().enqueue(Draft("d1", "hello"), steer = true))

        assertEquals(listOf(Channels.CHATS_ENQUEUE), channels())
        assertEquals(Problem.Server("Rejected local call: ${Channels.CHATS_ENQUEUE}"), chat.error)
    }

    @Test
    fun steerNullAnswerReloadsAndSetsSteerRefused() = runBlocking {
        queueWith(row("q1"))
        var seen: String? = null
        server.handle(Channels.CHATS_QUEUE_STEER) {
            seen = chat.queue.single().state
            JsonNull
        }
        server.handle(Channels.CHATS_QUEUE_LIST) { rows(row("q1")) }

        actions().steer("q1")

        assertEquals("steering", seen)
        assertEquals(listOf(Channels.CHATS_QUEUE_STEER, Channels.CHATS_QUEUE_LIST), channels())
        assertEquals(Problem.SteerRefused, chat.error)
        assertEquals("queued", chat.queue.single().state)
        assertEquals("q1", log.entries.single { it.event == "queue.steer" }.ids["queueId"])
    }

    @Test
    fun steerErrorReloadsAndSetsError() = runBlocking {
        queueWith(row("q1"))
        server.handle(Channels.CHATS_QUEUE_LIST) { rows(row("q1")) }

        actions().steer("q1")

        assertEquals(listOf(Channels.CHATS_QUEUE_STEER, Channels.CHATS_QUEUE_LIST), channels())
        assertEquals(Problem.Server("Rejected local call: ${Channels.CHATS_QUEUE_STEER}"), chat.error)
        assertEquals("queued", chat.queue.single().state)
    }

    @Test
    fun updateNullAnswerWithTextSetsAlreadySent() = runBlocking {
        queueWith(row("q1", "old"))
        var seen: String? = null
        server.handle(Channels.CHATS_QUEUE_UPDATE) {
            seen = chat.queue.single().text
            JsonNull
        }
        server.handle(Channels.CHATS_QUEUE_LIST) { rows() }

        actions().update("q1", "  new text \n")

        assertEquals("new text", seen)
        assertEquals(JsonArray(listOf(JsonPrimitive("q1"), JsonPrimitive("new text"))), args(Channels.CHATS_QUEUE_UPDATE))
        assertEquals(listOf(Channels.CHATS_QUEUE_UPDATE, Channels.CHATS_QUEUE_LIST), channels())
        assertEquals(Problem.QueuedAlreadySent, chat.error)
        assertTrue(chat.queue.isEmpty())
    }

    @Test
    fun updateToEmptyShowsNoError() = runBlocking {
        queueWith(row("q1", "old"))
        server.handle(Channels.CHATS_QUEUE_UPDATE) { JsonNull }
        server.handle(Channels.CHATS_QUEUE_LIST) { rows() }

        actions().update("q1", "   ")

        assertEquals(JsonArray(listOf(JsonPrimitive("q1"), JsonPrimitive(""))), args(Channels.CHATS_QUEUE_UPDATE))
        assertEquals(listOf(Channels.CHATS_QUEUE_UPDATE, Channels.CHATS_QUEUE_LIST), channels())
        assertNull(chat.error)
    }

    @Test
    fun removeDropsRowThenReloads() = runBlocking {
        queueWith(row("q1"), row("q2"))
        var seen: List<String>? = null
        server.handle(Channels.CHATS_QUEUE_REMOVE) {
            seen = chat.queue.map { it.id }
            JsonNull
        }
        server.handle(Channels.CHATS_QUEUE_LIST) { rows(row("q2")) }

        actions().remove("q1")

        assertEquals(listOf("q2"), seen)
        assertEquals(JsonArray(listOf(JsonPrimitive("q1"))), args(Channels.CHATS_QUEUE_REMOVE))
        assertEquals(listOf(Channels.CHATS_QUEUE_REMOVE, Channels.CHATS_QUEUE_LIST), channels())
        assertNull(chat.error)
        assertEquals("q1", log.entries.single { it.event == "queue.remove" }.ids["queueId"])
    }

    @Test
    fun removeErrorStillReloads() = runBlocking {
        queueWith(row("q1"))
        server.handle(Channels.CHATS_QUEUE_LIST) { rows(row("q1")) }

        actions().remove("q1")

        assertEquals(listOf(Channels.CHATS_QUEUE_REMOVE, Channels.CHATS_QUEUE_LIST), channels())
        assertEquals(Problem.Server("Rejected local call: ${Channels.CHATS_QUEUE_REMOVE}"), chat.error)
        assertEquals(listOf("q1"), chat.queue.map { it.id })
    }

    @Test
    fun sendNowCallsQueueSend() = runBlocking {
        server.handle(Channels.CHATS_QUEUE_SEND) { JsonNull }

        actions().sendNow()

        assertEquals(JsonArray(listOf(JsonPrimitive(THREAD))), args(Channels.CHATS_QUEUE_SEND))
        assertNull(chat.error)
        assertEquals(listOf("queue.send"), log.entries.map { it.event })
    }

    @Test
    fun takeRemovesNonSteeringAndJoinsWithBlankLines() = runBlocking {
        queueWith(row("q1", "a"), row("q2", "s", state = "steering"), row("q3", "b"))
        server.handle(Channels.CHATS_QUEUE_TAKE) { taken(QueueTaken("a"), QueueTaken("b")) }

        assertEquals("a\n\nb", actions().take())

        assertEquals(JsonArray(listOf(JsonPrimitive(THREAD))), args(Channels.CHATS_QUEUE_TAKE))
        assertEquals(listOf("q2"), chat.queue.map { it.id })
        assertNull(chat.error)
        assertEquals(2L, log.entries.single { it.event == "queue.take" }.numbers["count"])
    }

    @Test
    fun takeSkipsEmptyTexts() = runBlocking {
        queueWith(row("q1", "a"), row("q2", ""), row("q3", "b"))
        server.handle(Channels.CHATS_QUEUE_TAKE) { taken(QueueTaken("a"), QueueTaken(""), QueueTaken("b")) }
        assertEquals("a\n\nb", actions().take())

        queueWith(row("q4", ""), row("q5", ""))
        server.handle(Channels.CHATS_QUEUE_TAKE) { taken(QueueTaken(""), QueueTaken("")) }
        assertNull(actions().take())
        assertTrue(chat.queue.isEmpty())
    }

    @Test
    fun takeErrorReturnsNull() = runBlocking {
        queueWith(row("q1", "a"))

        assertNull(actions().take())

        assertEquals(listOf(Channels.CHATS_QUEUE_TAKE), channels())
        assertEquals(listOf("q1"), chat.queue.map { it.id })
        assertNull(chat.error)
    }

    @Test
    fun takeWithAttachmentSetsFilesNotReturned() = runBlocking {
        queueWith(row("q1", "a"))
        server.handle(Channels.CHATS_QUEUE_TAKE) {
            taken(QueueTaken("a", listOf(TurnAttachment("photo.jpg", path = "stem-upload:x"))))
        }

        assertEquals("a", actions().take())

        assertEquals(Problem.QueuedFilesNotReturned, chat.error)
        assertTrue(chat.queue.isEmpty())
    }

    @Test
    fun enqueueWithPictureUploadsThenEnqueuesHandle() = runBlocking {
        takeEnqueues()

        assertTrue(actions().enqueue(withPicture(), steer = false))

        assertEquals(1, server.uploadCount())
        val input = args(Channels.CHATS_ENQUEUE).single() as JsonObject
        assertEquals(setOf("input", "threadId", "model", "effort", "serviceTier", "attachments"), input.keys)
        val sent = StemJson.json.decodeFromJsonElement(StartTurnInput.serializer(), input).attachments!!.single()
        assertEquals("a.png", sent.name)
        assertEquals("image/png", sent.mime)
        assertArrayEquals("bytes of a".toByteArray(), server.uploadedBytes(sent.path!!))
        assertTrue(log.entries.single { it.event == "upload.ok" }.ids.getValue("turnId").startsWith("queue-"))
        assertNull(chat.error)
    }

    @Test
    fun failedUploadMakesNoEnqueueAndSetsError() = runBlocking {
        takeEnqueues()
        server.failNextUploads(1)

        assertFalse(actions().enqueue(withPicture(), steer = false))

        assertEquals(1, server.uploadCount())
        assertTrue(server.rpcs.isEmpty())
        assertEquals(Problem.Unreachable("upload"), chat.error)
        assertTrue(files.file("a") != null)
    }

    @Test
    fun refusedUploadMakesNoEnqueueAndSetsItsProblem() = runBlocking {
        takeEnqueues()
        server.refuseNextUpload()

        assertFalse(actions().enqueue(withPicture(), steer = false))

        assertTrue(server.rpcs.isEmpty())
        assertEquals(Problem.Server("This file is larger than 100 MB"), chat.error)
    }

    @Test
    fun missingFileSetsNoLongerOnPhone() = runBlocking {
        takeEnqueues()
        val draft = withPicture()
        files.delete("a")

        assertFalse(actions().enqueue(draft, steer = false))

        assertEquals(0, server.uploadCount())
        assertTrue(server.rpcs.isEmpty())
        assertEquals(Problem.Server("A file is no longer on this phone"), chat.error)
    }

    @Test
    fun enqueueWritesNoRecord() = runBlocking {
        takeEnqueues()
        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val records = MemorySendRecordStore()
        val session = Session(
            server.creds, MemoryDraftStore(), records, MemoryChatListCache(), FakeClock(1_000_000), log, scope,
            attachments = files,
        )
        try {
            assertTrue(session.chat(THREAD, null).enqueue(withPicture(), steer = false))
        } finally {
            session.close()
            scope.cancel()
        }

        assertEquals(1, server.uploadCount())
        assertTrue(records.all().isEmpty())
    }

    @Test
    fun copiesDeletedAfterSuccess() = runBlocking {
        takeEnqueues()
        val pages = listOf(attached("p1", "scan-1.jpg", "image/jpeg"), attached("p2", "scan-2.jpg", "image/jpeg"))
        val pdf = attached("doc", "scan.pdf", "application/pdf").copy(pages = pages)
        val picture = attached("a")
        attached("other")

        assertTrue(actions().enqueue(Draft("d1", "look", files = listOf(pdf, picture)), steer = false))

        assertEquals(setOf("other"), files.ids().keys)
    }

    @Test
    fun copiesKeptWhenTheEnqueueFails() = runBlocking {
        // Without a handler the fake server refuses the call.
        assertFalse(actions().enqueue(withPicture(), steer = false))

        assertEquals(setOf("a"), files.ids().keys)
    }

    private companion object {
        const val THREAD = "t1"
    }
}
