package sk.awantech.stem.core.send

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.Upload
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.fake.StartMode
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendRecord.State
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.str
import java.util.concurrent.atomic.AtomicReference

class SendAttachmentsTest : SendTestBed() {

    private fun attached(id: String, name: String = "$id.jpg"): AttachedFile {
        val bytes = "bytes of $id".toByteArray()
        files.put(id, bytes)
        return AttachedFile(id, name, "image/jpeg", bytes.size.toLong())
    }

    /** A PDF in page mode: its pages are uploaded in its place. */
    private fun pdf(id: String, pages: Int): AttachedFile {
        files.put(id, "pdf $id".toByteArray())
        val images = (1..pages).map { attached("$id-p$it", "$id-$it.jpg") }
        return AttachedFile(id, "$id.pdf", "application/pdf", 100, images)
    }

    private fun send(vararg entries: AttachedFile, threadId: String? = null): String {
        val key = threadId ?: NEW
        val draft = Draft("d1", TEXT, files = entries.toList())
        drafts.save(key, draft)
        return manager.send(key, draft, threadId, null, if (threadId == null) emptyList() else null)
    }

    /** A send with files the last run left behind. */
    private fun stored(
        vararg entries: AttachedFile,
        uploads: Map<String, Upload> = emptyMap(),
        state: State = State.Sending,
        reason: AskReason? = null,
    ) = SendRecord(
        turnId = OLD,
        input = StartTurnInput(TEXT, turnId = OLD, format = "md"),
        draftKey = NEW,
        draftId = "d1",
        firstAttemptMs = FIRST,
        knownThreadIds = emptyList(),
        state = state,
        reason = reason,
        entries = entries.toList(),
        uploads = uploads,
    ).also { records.save(it) }

    private fun historyReads() = rpcs(Channels.CHATS_HISTORY).size + rpcs(Channels.CHATS_LIST).size

    private fun asked(reason: String) = log.entries.filter { it.event == "send.ask" && it.ids["reason"] == reason }

    /** Stopped while its start request hangs on a server that ignores the stop. */
    private suspend fun stoppedAfterPost(vararg entries: AttachedFile): String {
        server.startMode = StartMode.Hang
        val id = send(*entries, threadId = "chat-a")
        awaitRpc(Channels.BACKEND_START_TURN)
        manager.stop(id)
        awaitStatus<SendStatus.AskUser>(id)
        server.startMode = StartMode.Normal
        server.releaseHang()
        return id
    }

    @Test fun sendWithFilesStartsWithHandles() = test {
        val id = send(attached("a"), attached("b"))
        awaitStatus<SendStatus.Accepted>(id)
        val handles = server.handlesStarted(id)
        assertEquals(2, handles.size)
        assertTrue(handles.all { it.second })
        assertEquals(listOf("a.jpg", "b.jpg"), startTurns().single().attachments!!.map { it.name })
        assertTrue(records.all().isEmpty())
        assertEquals(1, settled)
    }

    @Test fun postedAtSetBeforeStart() = test {
        val atStart = AtomicReference<SendRecord>()
        server.handle(Channels.BACKEND_START_TURN) { args ->
            atStart.set(records.all().single())
            buildJsonObject {
                put("threadId", "chat-a")
                put("turnId", args.first().str("turnId"))
            }
        }
        // One retry moves the clock on, so the post is later than the send.
        server.failNextUploads(1)
        val id = send(attached("a"), threadId = "chat-a")
        awaitStatus<SendStatus.Accepted>(id)
        val posted = FIRST + 2_000
        assertEquals(posted, atStart.get().postedAtMs)
        assertEquals(posted, atStart.get().firstAttemptMs)
    }

    @Test fun restartBeforePostAsksWithoutCheck() = test {
        stored(attached("a"), uploads = mapOf("a" to Upload("stem-upload:old", FIRST)))
        manager.start()
        assertEquals(AskReason.UploadFailed, awaitStatus<SendStatus.AskUser>(OLD).reason)
        server.closeStreams()
        settle()
        assertEquals(0, historyReads())
        assertTrue(startTurns().isEmpty())
        assertEquals(0, server.uploadCount())
        assertEquals(State.AskUser, records.all().single().state)
    }

    @Test fun uploadFailureAsks() = test {
        server.failNextUploads(3)
        val id = send(attached("a"))
        assertEquals(AskReason.UploadFailed, awaitStatus<SendStatus.AskUser>(id).reason)
        assertEquals(3, server.uploadCount())
        assertEquals(listOf(2_000L, 10_000L), pauses)
        assertTrue(startTurns().isEmpty())
        assertEquals(AskReason.UploadFailed, records.all().single().reason)
    }

    @Test fun sendAgainAfterUploadFailureSkipsCheck() = test {
        server.failNextUploads(3)
        val id = send(attached("a"))
        awaitStatus<SendStatus.AskUser>(id)
        manager.sendAgain(id)
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(0, historyReads())
        assertEquals(4, server.uploadCount())
        assertTrue(server.handlesStarted(id).single().second)
        assertTrue(records.all().isEmpty())
    }

    @Test fun tooLargeRefusesAndRestores() = test {
        server.refuseNextUpload()
        val a = attached("a")
        val id = send(a)
        assertEquals(Problem.Server("This file is larger than 100 MB"), awaitStatus<SendStatus.Refused>(id).problem)
        val draft = drafts.load(NEW)!!
        assertEquals(TEXT, draft.text)
        assertEquals(listOf(a), draft.files)
        assertEquals(id, draft.restoredFromTurnId)
        assertTrue(records.all().isEmpty())
        assertTrue(startTurns().isEmpty())
        assertEquals(1, settled)
    }

    @Test fun missingCopyRefusesAndRestoresRest() = test {
        val a = attached("a")
        val scan = pdf("c", 2)
        val b = attached("b")
        // One page of the PDF is gone, so the whole PDF is.
        files.delete("c-p2")
        val id = send(a, scan, b)
        assertEquals(Problem.Server("A file is no longer on this phone"), awaitStatus<SendStatus.Refused>(id).problem)
        val draft = drafts.load(NEW)!!
        assertEquals(TEXT, draft.text)
        assertEquals(listOf(a, b), draft.files)
        assertEquals(0, server.uploadCount())
        assertTrue(records.all().isEmpty())
    }

    @Test fun notFoundTwiceAsks() = test {
        server.startMode = StartMode.Hang
        // The turn starts but shows neither among the running turns nor in history.
        server.hiddenTurns = setOf("t1")
        onFreshSnapshotRequest = { server.closeStreams() }
        val id = send(attached("a"), threadId = "chat-a")
        awaitRpc(Channels.BACKEND_START_TURN)
        server.closeStreams()
        assertEquals(AskReason.NotFound, awaitStatus<SendStatus.AskUser>(id).reason)
        // The hang drop, then 5 s between the two checks, each on its own snapshot.
        assertEquals(listOf(10_000L, 5_000L), pauses)
        assertEquals(2, rpcs(Channels.CHATS_HISTORY).size)
        assertEquals(1, freshSnapshotRequests)
        assertEquals(1, server.turnsStarted(id))
        assertEquals(1, startTurns().size)
        assertEquals(State.AskUser, records.all().single().state)
    }

    @Test fun notFoundOnceThenRunningSettles() = test {
        server.startMode = StartMode.Hang
        server.hiddenTurns = setOf("t1")
        onFreshSnapshotRequest = {
            server.hiddenTurns = emptySet()
            server.closeStreams()
        }
        val id = send(attached("a"), threadId = "chat-a")
        awaitRpc(Channels.BACKEND_START_TURN)
        server.closeStreams()
        assertEquals("chat-a", awaitStatus<SendStatus.Accepted>(id).threadId)
        assertTrue(log.entries.none { it.event == "send.ask" })
        assertEquals(1, startTurns().size)
        assertEquals(1, settled)
    }

    @Test fun failedHistoryReadWaitsUntilTooOld() = test {
        // An answer that is no chat list: every history read of the new chat fails.
        server.handle(Channels.CHATS_LIST) { JsonNull }
        server.startMode = StartMode.Hang
        server.hiddenTurns = setOf("t1")
        onFreshSnapshotRequest = { connection.foreground() }
        val id = send(attached("a"))
        awaitRpc(Channels.BACKEND_START_TURN)
        server.closeStreams()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(id).reason)
        assertEquals(1, asked("TooOld").size)
        assertTrue(asked("NotFound").isEmpty())
        assertTrue(clock.now - FIRST >= 540_000)
        assertTrue(freshSnapshotRequests > 2)
        assertEquals(1, startTurns().size)
        assertTrue(log.entries.any { it.event == "send.lookup" && it.ids["result"] == "failed" })
        assertTrue(log.entries.none { it.event == "send.lookup" && it.ids["result"] == "notFound" })
    }

    @Test fun sendAgainAfter50MinutesUploadsAgainSameId() = test {
        val id = stoppedAfterPost(attached("a"))
        val first = server.handlesStarted(id).single().first
        // The server lost the turn and has dropped the upload.
        server.restart(keepTurns = false)
        server.expireHandles()
        clock.advance(50 * 60_000L)
        manager.sendAgain(id)
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(2, server.turnsStarted(id))
        val handle = server.handlesStarted(id).single()
        assertTrue(handle.second)
        assertNotEquals(first, handle.first)
        assertEquals(2, server.uploadCount())
        assertTrue(startTurns().all { it.turnId == id })
    }

    @Test fun sendAgainNewIdAlsoUploadsAgain() = test {
        val id = stoppedAfterPost(attached("a"))
        server.finishTurn(id, null)
        connection.liveTurns.first { id !in it.values }
        server.expireHandles()
        clock.advance(50 * 60_000L)
        manager.sendAgain(id)
        val again = awaitStatus<SendStatus.Accepted>("t2")
        assertEquals(id, again.replaces)
        assertTrue(server.handlesStarted("t2").single().second)
        assertEquals(2, server.uploadCount())
        assertEquals(1, server.turnsStarted(id))
        assertTrue(records.all().isEmpty())
    }

    @Test fun clockSetBackUploadsAgain() = test {
        // Uploaded at a time the clock no longer reaches.
        stored(
            attached("a"),
            uploads = mapOf("a" to Upload("stem-upload:old", FIRST + 60_000)),
            state = State.AskUser,
            reason = AskReason.UploadFailed,
        )
        manager.start()
        awaitStatus<SendStatus.AskUser>(OLD)
        manager.sendAgain(OLD)
        awaitStatus<SendStatus.Accepted>(OLD)
        assertEquals(1, server.uploadCount())
        val handle = server.handlesStarted(OLD).single()
        assertNotEquals("stem-upload:old", handle.first)
        assertTrue(handle.second)
    }

    @Test fun stopDuringUploadAsksWithoutInterrupt() = test(live = false) {
        // The retry waits for a live stream, which never comes.
        server.failNextUploads(1)
        val id = send(attached("a"))
        while (log.entries.none { it.event == "upload.retry" }) delay(5)
        manager.stop(id)
        assertEquals(AskReason.Stopped, awaitStatus<SendStatus.AskUser>(id).reason)
        delay(300)
        assertTrue(rpcs(Channels.BACKEND_INTERRUPT_TURN).isEmpty())
        assertEquals(1, server.uploadCount())
        assertEquals(AskReason.Stopped, records.all().single().reason)
    }

    @Test fun editGivesBackPageModePdf() = test {
        val scan = pdf("c", 2)
        server.failNextUploads(3)
        val id = send(scan)
        awaitStatus<SendStatus.AskUser>(id)
        manager.edit(id)
        val draft = drafts.load(NEW)!!
        assertEquals(listOf(scan), draft.files)
        assertEquals(2, draft.files.single().pages!!.size)
        assertTrue(records.all().isEmpty())
        assertEquals(1, settled)
    }

    @Test fun textOnlySendStillResendsItself() = test {
        server.startMode = StartMode.Hang
        server.hiddenTurns = setOf("t1")
        onPause = { if (it == 10_000L) server.startMode = StartMode.Normal }
        val draft = Draft("d1", TEXT)
        drafts.save("chat:chat-a", draft)
        val id = manager.send("chat:chat-a", draft, "chat-a", null, null)
        awaitRpc(Channels.BACKEND_START_TURN)
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(listOf(id, id), startTurns().map { it.turnId })
        assertEquals(1, server.turnsStarted(id))
        assertTrue(log.entries.any { it.event == "send.resend" })
        assertEquals(0, server.uploadCount())
    }

    @Test fun statusCarriesFileNames() = test {
        server.failNextUploads(3)
        val id = send(pdf("c", 2), attached("a"))
        val names = listOf("c-1.jpg", "c-2.jpg", "a.jpg")
        assertEquals(names, awaitStatus<SendStatus.Sending>(id).files)
        assertEquals(names, awaitStatus<SendStatus.AskUser>(id).files)
    }

    @Test fun pendingBytesCountsStaleOnly() = test(live = false) {
        val a = attached("a")
        val b = attached("bb")
        stored(
            a,
            b,
            uploads = mapOf("a" to Upload("stem-upload:a", FIRST)),
            state = State.AskUser,
            reason = AskReason.UploadFailed,
        )
        assertEquals(b.bytes, manager.pendingBytes(OLD))
        // The upload of a is no longer fresh.
        clock.advance(45 * 60_000L)
        assertEquals(a.bytes + b.bytes, manager.pendingBytes(OLD))
        assertEquals(0L, manager.pendingBytes("unknown"))
    }

    private companion object {
        const val OLD = "t-old"
    }
}
