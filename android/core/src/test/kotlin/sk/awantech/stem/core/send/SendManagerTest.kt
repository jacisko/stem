package sk.awantech.stem.core.send

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.TurnSettings
import sk.awantech.stem.core.fake.StartMode
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendRecord.State
import sk.awantech.stem.core.wire.Channels
import sk.awantech.stem.core.wire.StartTurnInput
import sk.awantech.stem.core.wire.idText
import sk.awantech.stem.core.wire.str
import java.io.IOException

class SendManagerTest : SendTestBed() {

    private fun send(
        text: String = TEXT,
        threadId: String? = null,
        key: String = threadId ?: NEW,
        draftId: String = "d1",
        folderId: String? = null,
        settings: TurnSettings = TurnSettings.NONE,
        restoreOnRefuse: Boolean = true,
    ): String {
        val draft = Draft(draftId, text)
        drafts.save(key, draft)
        val known = if (threadId == null) emptyList<String>() else null
        return manager.send(key, draft, threadId, folderId, known, settings, restoreOnRefuse)
    }

    /** A send from a component of a reply: its text never goes back to a field. */
    private fun component(text: String = TEXT): String {
        val draft = Draft("c1", text)
        return manager.send(COMPONENT, draft, "chat-a", null, null, restoreOnRefuse = false)
    }

    private val chosen = TurnSettings("model-x", "high", "priority")

    private fun StartTurnInput.settings() = TurnSettings(model, effort, serviceTier)

    private val refusal = StartMode.Status(400, """{"ok":false,"error":"Not allowed"}""")
    private val gateway = StartMode.Status(502, "Bad gateway")

    /** A send whose answer was lost, now waiting for a fresh snapshot. */
    private suspend fun dropped(threadId: String? = null): String {
        server.startMode = StartMode.DropAnswer
        val id = send(threadId = threadId)
        awaitStatus<SendStatus.Checking>(id)
        server.startMode = StartMode.Normal
        return id
    }

    /** A send that reached no server, now waiting for a fresh snapshot. */
    private suspend fun unanswered(text: String = TEXT, threadId: String? = null): String {
        server.startMode = gateway
        val id = send(text, threadId)
        awaitStatus<SendStatus.Checking>(id)
        return id
    }

    private suspend fun asked(text: String = TEXT, restoreOnRefuse: Boolean = true): String {
        server.startMode = gateway
        val id = send(text, restoreOnRefuse = restoreOnRefuse)
        awaitStatus<SendStatus.Checking>(id)
        manager.stop(id)
        awaitStatus<SendStatus.AskUser>(id)
        return id
    }

    @Test fun acceptedDeletesRecord() = test {
        val id = send()
        // Written before the request, and the draft is gone.
        assertEquals(listOf(id), records.all().map { it.turnId })
        assertNull(drafts.load(NEW))
        val accepted = awaitStatus<SendStatus.Accepted>(id)
        assertEquals("thread-1", accepted.threadId)
        assertEquals(TEXT, accepted.text)
        assertTrue(records.all().isEmpty())
        val input = startTurns().single()
        assertEquals(id, input.turnId)
        assertEquals(TEXT, input.input)
        assertEquals("mdx", input.format)
        assertNull(input.threadId)
        assertNull(input.model)
        assertNull(input.effort)
        assertNull(input.serviceTier)
    }

    @Test fun settingsGoInStartRequest() = test {
        val id = send(settings = chosen)
        awaitStatus<SendStatus.Accepted>(id)
        val input = startTurns().single()
        assertEquals(chosen, input.settings())
        assertEquals("mdx", input.format)
    }

    @Test fun resendKeepsSettings() = test {
        server.startMode = gateway
        val id = send(settings = chosen)
        awaitStatus<SendStatus.Checking>(id)
        server.startMode = StartMode.Normal
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(listOf(chosen, chosen), startTurns().map { it.settings() })
    }

    @Test fun existingChatSendsNoFormat() = test {
        val id = send(threadId = "chat-a")
        assertEquals("chat-a", awaitStatus<SendStatus.Accepted>(id).threadId)
        val input = startTurns().single()
        assertEquals("chat-a", input.threadId)
        assertNull(input.format)
    }

    private fun sendChoices(threadId: String? = null): String {
        val key = threadId ?: NEW
        val draft = Draft("d1", TEXT, personaId = "p1", isPrivate = true)
        drafts.save(key, draft)
        return manager.send(key, draft, threadId, null, null)
    }

    private fun startTurnArgs() = rpcs(Channels.BACKEND_START_TURN).map { it.args.first() as JsonObject }

    @Test fun newChatRecordCarriesPersonaAndPrivate() = test {
        val id = sendChoices()
        val recorded = records.all().single().input
        assertEquals("p1", recorded.personaId)
        assertEquals(true, recorded.private)
        awaitStatus<SendStatus.Accepted>(id)
        val args = startTurnArgs().single()
        assertEquals(JsonPrimitive("p1"), args["personaId"])
        assertEquals(JsonPrimitive(true), args["private"])
    }

    @Test fun existingChatLeavesPersonaAndPrivateOut() = test {
        awaitStatus<SendStatus.Accepted>(sendChoices(threadId = "chat-a"))
        val args = startTurnArgs().single()
        assertFalse("personaId" in args)
        assertFalse("private" in args)
    }

    @Test fun resendAfterRestartKeepsPersonaAndPrivate() {
        var id = ""
        test {
            server.startMode = gateway
            id = sendChoices()
            awaitStatus<SendStatus.Checking>(id)
        }
        // A second manager over the same stores, as after the app has ended.
        test {
            server.startMode = StartMode.Normal
            manager.start()
            awaitStatus<SendStatus.Accepted>(id)
        }
        assertEquals(
            listOf("p1" to true, "p1" to true),
            startTurns().map { it.personaId to it.private },
        )
    }

    @Test fun againToFoundThreadClearsPersonaAndPrivate() = test {
        server.startMode = StartMode.DropAnswer
        val id = sendChoices()
        awaitStatus<SendStatus.Checking>(id)
        server.startMode = StartMode.Normal
        server.finishTurn(id, null)
        server.closeStreams()
        awaitStatus<SendStatus.AskUser>(id)
        manager.sendAgain(id)
        awaitStatus<SendStatus.Accepted>("t2")
        val input = startTurns().last()
        assertEquals("thread-1", input.threadId)
        assertNull(input.format)
        assertNull(input.personaId)
        assertNull(input.private)
    }

    @Test fun refusedRestoresDraftAndDeletesRecord() = test {
        server.startMode = refusal
        val id = send()
        val refused = awaitStatus<SendStatus.Refused>(id)
        assertEquals(Problem.Server("Not allowed"), refused.problem)
        assertEquals(TEXT, drafts.load(NEW)?.text)
        assertEquals(id, drafts.load(NEW)?.restoredFromTurnId)
        assertTrue(records.all().isEmpty())
    }

    @Test fun componentRefusalRestoresNothing() = test {
        server.startMode = refusal
        drafts.save("chat-a", Draft("typed", "my own words"))
        val id = component()
        val refused = awaitStatus<SendStatus.Refused>(id)
        assertFalse(refused.restoreOnRefuse)
        assertNull(drafts.load(COMPONENT))
        assertEquals("my own words", drafts.load("chat-a")?.text)
        assertNull(drafts.load("chat-a")?.restoredFromTurnId)
        assertTrue(records.all().isEmpty())
    }

    @Test fun componentEditRestoresNothing() = test {
        val id = asked("old", restoreOnRefuse = false)
        drafts.save(NEW, Draft("d2", "new"))
        manager.edit(id)
        assertEquals(Draft("d2", "new"), drafts.load(NEW))
        assertTrue(records.all().isEmpty())
        assertTrue(manager.sends.value.isEmpty())
    }

    @Test fun statusCarriesRestoreFlag() = test {
        val typed = asked("typed")
        val fromComponent = asked("tapped", restoreOnRefuse = false)
        assertTrue(awaitStatus<SendStatus.AskUser>(typed).restoreOnRefuse)
        assertFalse(awaitStatus<SendStatus.AskUser>(fromComponent).restoreOnRefuse)
        assertFalse(records.all().single { it.turnId == fromComponent }.restoreOnRefuse)
        server.startMode = refusal
        val refused = awaitStatus<SendStatus.Refused>(send("plain", threadId = "chat-b"))
        assertTrue(refused.restoreOnRefuse)
    }

    @Test fun unauthorizedRestoresDraft() = test {
        server.unauthorized = true
        val id = send()
        assertEquals(Problem.Unauthorized, awaitStatus<SendStatus.Refused>(id).problem)
        assertEquals(TEXT, drafts.load(NEW)?.text)
        assertEquals(id, drafts.load(NEW)?.restoredFromTurnId)
        assertTrue(records.all().isEmpty())
    }

    @Test fun gateway502IsChecked() = test {
        val id = unanswered()
        assertEquals(1, records.all().size)
        server.startMode = StartMode.Normal
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(listOf(id, id), startTurns().map { it.turnId })
        assertEquals(1, server.turnsStarted(id))
    }

    @Test fun htmlAnswerIsChecked() = test {
        server.startMode = StartMode.Status(200, "<html><body>Sign in</body></html>")
        val id = send()
        awaitStatus<SendStatus.Checking>(id)
        server.startMode = StartMode.Normal
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(2, startTurns().size)
    }

    @Test fun noResendWithoutFreshSnapshot() = test {
        val id = unanswered()
        server.startMode = StartMode.Normal
        delay(500)
        assertEquals(1, startTurns().size)
        assertTrue(manager.sends.value.single() is SendStatus.Checking)
        assertEquals(State.Sending, records.all().single().state)
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
    }

    @Test fun droppedAnswerIsResentWithSameIdAndRunsOnce() = test {
        val id = dropped()
        // The turn is still being prepared, so the check can't see it.
        server.hiddenTurns = setOf(id)
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(1, server.turnsStarted(id))
        assertTrue(rpcs(Channels.BACKEND_START_TURN).size >= 2)
        assertTrue(startTurns().all { it.turnId == id })
        assertTrue(records.all().isEmpty())
    }

    @Test fun runningOnServerIsAccepted() = test {
        val id = dropped()
        server.closeStreams()
        assertEquals("thread-1", awaitStatus<SendStatus.Accepted>(id).threadId)
        assertEquals(1, startTurns().size)
        assertTrue(records.all().isEmpty())
    }

    @Test fun repliedInHistoryIsAccepted() = test {
        val id = dropped()
        server.finishTurn(id, "Booked.")
        server.closeStreams()
        assertEquals("thread-1", awaitStatus<SendStatus.Accepted>(id).threadId)
        assertEquals(1, startTurns().size)
        assertTrue(records.all().isEmpty())
    }

    @Test fun receivedNoReplyAsksUser() = test {
        val id = dropped()
        server.finishTurn(id, null)
        server.closeStreams()
        val asked = awaitStatus<SendStatus.AskUser>(id)
        assertEquals(AskReason.Interrupted, asked.reason)
        assertEquals("thread-1", asked.threadId)
        assertEquals(1, startTurns().size)
        val record = records.all().single()
        assertEquals(State.AskUser, record.state)
        assertEquals(AskReason.Interrupted, record.reason)
    }

    @Test fun notFoundAfterWindowAsksUser() = test {
        val id = unanswered()
        clock.now = FIRST + 540_000
        server.startMode = StartMode.Normal
        server.closeStreams()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(id).reason)
        assertEquals(1, startTurns().size)
        assertEquals(AskReason.TooOld, records.all().single().reason)
    }

    @Test fun clockSetBackAsksUser() = test {
        val id = unanswered()
        clock.now = FIRST - 1
        server.startMode = StartMode.Normal
        server.closeStreams()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(id).reason)
        assertEquals(1, startTurns().size)
    }

    @Test fun partialClockSetBackAsksUser() = test {
        val id = unanswered()
        // Ten minutes really pass, but the wall clock is set back so that it shows less than nine.
        clock.elapsed += 600_000
        clock.now = FIRST + 500_000
        server.startMode = StartMode.Normal
        server.closeStreams()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(id).reason)
        assertEquals(1, startTurns().size)
    }

    @Test fun clockSetBackBetweenChecksAsksUser() = test {
        server.startMode = StartMode.Status(503, "Service unavailable")
        // After two spaced resends the wall clock goes back below a reading already taken.
        onPause = { if (pauses.size == 2) clock.now -= 7_000 }
        val id = send()
        awaitStatus<SendStatus.Checking>(id)
        server.closeStreams()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(id).reason)
        assertEquals(listOf(5_000L, 5_000L), pauses)
        assertEquals(FIRST + 5_000, records.all().single().lastSeenMs)
    }

    @Test fun unknownAsksForFreshSnapshotOnce() = test {
        val id = unanswered()
        assertEquals(1, freshSnapshotRequests)
        server.startMode = StartMode.Normal
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(1, freshSnapshotRequests)
    }

    @Test fun freshSnapshotRequestRecoversOnHealthyStream() = test {
        // Without a reconnect from outside, the stream stays as it is.
        onFreshSnapshotRequest = {
            server.startMode = StartMode.Normal
            connection.foreground()
        }
        server.startMode = gateway
        val id = send()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(2, startTurns().size)
    }

    @Test fun resendsAreFiveSecondsApart() = test {
        server.startMode = StartMode.Status(503, "Service unavailable")
        val id = send()
        awaitStatus<SendStatus.Checking>(id)
        server.closeStreams()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(id).reason)
        assertTrue(pauses.isNotEmpty())
        assertTrue(pauses.all { it == 5_000L })
        // The first send, one resend on the fresh snapshot, then one after each wait but the last.
        assertEquals(pauses.size + 1, startTurns().size)
        assertTrue(clock.now - FIRST >= 540_000)
    }

    @Test fun historyReadOncePerSnapshot() = test {
        server.startMode = StartMode.Status(503, "Service unavailable")
        onPause = { if (pauses.size == 2) server.startMode = StartMode.Normal }
        val id = send(threadId = "chat-a")
        awaitStatus<SendStatus.Checking>(id)
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(listOf(5_000L, 5_000L), pauses)
        assertEquals(4, startTurns().size)
        assertEquals(1, rpcs(Channels.CHATS_HISTORY).size)
    }

    @Test fun hangingRequestDroppedAfterTenSeconds() = test {
        // A server that answers without the turn showing anywhere yet.
        server.handle(Channels.BACKEND_START_TURN) { args ->
            buildJsonObject {
                put("threadId", "chat-a")
                put("turnId", args.first().str("turnId"))
            }
        }
        server.startMode = StartMode.Hang
        onPause = { if (it == 10_000L) server.startMode = StartMode.Normal }
        val id = send(threadId = "chat-a")
        awaitRpc(Channels.BACKEND_START_TURN)
        server.closeStreams()
        assertEquals("chat-a", awaitStatus<SendStatus.Accepted>(id).threadId)
        assertEquals(listOf(10_000L), pauses)
        assertEquals(2, startTurns().size)
    }

    @Test fun hangingRequestReceivedNoReplyWaitsOutTheDrop() = test {
        // The server has written the prompt to history and has not yet marked the turn as running.
        server.startMode = StartMode.Hang
        onPause = { if (it == 10_000L) server.startMode = StartMode.Normal }
        val id = send(threadId = "chat-a")
        awaitRpc(Channels.BACKEND_START_TURN)
        server.liveTurns = emptyMap()
        server.closeStreams()
        assertEquals("chat-a", awaitStatus<SendStatus.Accepted>(id).threadId)
        assertEquals(listOf(10_000L), pauses)
        assertEquals(1, server.turnsStarted(id))
        assertTrue(startTurns().all { it.turnId == id })
    }

    @Test fun hangingRequestFoundIsSettled() = test {
        server.startMode = StartMode.Hang
        val id = send()
        awaitRpc(Channels.BACKEND_START_TURN)
        server.closeStreams()
        assertEquals("thread-1", awaitStatus<SendStatus.Accepted>(id).threadId)
        assertTrue(pauses.isEmpty())
        assertEquals(1, startTurns().size)
        assertTrue(records.all().isEmpty())
    }

    @Test fun stopInterruptsAndAsksUser() = test {
        val id = unanswered()
        manager.stop(id)
        assertEquals(AskReason.Stopped, awaitStatus<SendStatus.AskUser>(id).reason)
        awaitRpc(Channels.BACKEND_INTERRUPT_TURN)
        assertEquals(id, rpcs(Channels.BACKEND_INTERRUPT_TURN).single().args.first().idText())
        server.startMode = StartMode.Normal
        server.closeStreams()
        settle()
        assertEquals(1, startTurns().size)
        assertEquals(AskReason.Stopped, records.all().single().reason)
    }

    @Test fun stopCancelsOpenRequest() = test {
        server.startMode = StartMode.Hang
        val id = send()
        awaitRpc(Channels.BACKEND_START_TURN)
        manager.stop(id)
        assertEquals(AskReason.Stopped, awaitStatus<SendStatus.AskUser>(id).reason)
        server.releaseHang()
        server.closeStreams()
        settle()
        assertTrue(manager.sends.value.single() is SendStatus.AskUser)
        assertEquals(State.AskUser, records.all().single().state)
    }

    @Test fun sendAgainAfterInterruptedUsesNewId() = test {
        val id = dropped()
        server.finishTurn(id, null)
        server.closeStreams()
        awaitStatus<SendStatus.AskUser>(id)
        manager.sendAgain(id)
        val again = "t2"
        assertEquals("thread-1", awaitStatus<SendStatus.Accepted>(again).threadId)
        val input = startTurns().last()
        assertEquals(again, input.turnId)
        assertEquals("thread-1", input.threadId)
        assertEquals(TEXT, input.input)
        assertNull(input.format)
        assertTrue(manager.sends.value.none { it.turnId == id })
        assertTrue(records.all().isEmpty())
    }

    @Test fun sendRestartedUnderNewIdNamesItsFirstId() = test {
        val id = dropped()
        server.finishTurn(id, null)
        server.closeStreams()
        awaitStatus<SendStatus.AskUser>(id)
        // Every list the screens see holds the send under one id or the other.
        val gaps = mutableListOf<List<SendStatus>>()
        val watch = launch(start = CoroutineStart.UNDISPATCHED) {
            manager.sends.collect { l -> if (l.none { it.turnId == id || it.replaces == id }) gaps.add(l) }
        }
        manager.sendAgain(id)
        val accepted = awaitStatus<SendStatus.Accepted>("t2")
        watch.cancel()
        assertEquals(id, accepted.replaces)
        assertTrue(gaps.isEmpty())
    }

    @Test fun sendAgainOtherwiseKeepsId() = test {
        val id = asked()
        clock.now = FIRST + 600_000
        manager.sendAgain(id)
        // Still no answer: the resend has a window of its own.
        awaitRpc(Channels.BACKEND_START_TURN, 2)
        awaitStatus<SendStatus.Checking>(id)
        assertEquals(FIRST + 600_000, records.all().single().firstAttemptMs)
        server.startMode = StartMode.Normal
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(listOf(id, id, id), startTurns().map { it.turnId })
    }

    @Test fun sendAgainFindsRunningTurn() = test {
        val id = dropped()
        manager.stop(id)
        awaitStatus<SendStatus.AskUser>(id)
        // The stop above went to a server that ignores it; the turn still runs.
        server.closeStreams()
        settle()
        manager.sendAgain(id)
        assertEquals("thread-1", awaitStatus<SendStatus.Accepted>(id).threadId)
        assertEquals(1, startTurns().size)
    }

    @Test fun refusedEditLeavesTheSendRunning() = test {
        server.startMode = StartMode.Hang
        val id = send(threadId = "chat-a")
        awaitRpc(Channels.BACKEND_START_TURN)
        val before = manager.sends.value
        drafts.refuseSaves = true

        assertThrows(IOException::class.java) { manager.edit(id) }

        assertEquals(before, manager.sends.value)
        assertEquals(listOf(id), records.all().map { it.turnId })
        server.releaseHang()
        awaitStatus<SendStatus.Accepted>(id)
    }

    @Test fun editRestoresTextBeforeCurrentDraft() = test {
        val id = asked("old")
        drafts.save(NEW, Draft("d2", "new"))
        manager.edit(id)
        val draft = drafts.load(NEW)!!
        assertEquals("old\nnew", draft.text)
        assertEquals(id, draft.restoredFromTurnId)
        assertTrue(records.all().isEmpty())
        assertTrue(manager.sends.value.isEmpty())
    }

    @Test fun discardDeletesRecord() = test {
        val id = asked()
        manager.discard(id)
        assertTrue(records.all().isEmpty())
        assertTrue(manager.sends.value.isEmpty())
        assertNull(drafts.load(NEW))
        assertEquals(1, startTurns().size)
    }

    @Test fun newChatWithFolderIsFiled() = test {
        val id = send(folderId = "f1")
        assertEquals("thread-1", awaitStatus<SendStatus.Accepted>(id).threadId)
        awaitRpc(Channels.CHATS_SET_FOLDER)
        val args = rpcs(Channels.CHATS_SET_FOLDER).single().args
        assertEquals(listOf(JsonPrimitive("thread-1"), JsonPrimitive("f1")), args.toList())
    }

    @Test fun restartWithTurnForgottenResendsAndRunsAgain() = test {
        // The gap only the server can close: it acted, then lost the turn.
        val id = dropped()
        server.restart(keepTurns = false)
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(2, server.turnsStarted(id))
    }

    @Test fun restartWithTurnKeptIsFoundNotResent() = test {
        val id = dropped()
        server.finishTurn(id, "Booked.")
        server.restart(keepTurns = true)
        awaitStatus<SendStatus.Accepted>(id)
        assertEquals(1, server.turnsStarted(id))
        assertEquals(1, startTurns().size)
    }

    @Test fun severalRecordsSettleIndependently() = test {
        val lost = dropped(threadId = "chat-b")
        server.startMode = refusal
        val refused = send("refuse me", threadId = "chat-a")
        awaitStatus<SendStatus.Refused>(refused)
        server.startMode = StartMode.Normal
        val accepted = send("fine", threadId = "chat-c")
        awaitStatus<SendStatus.Accepted>(accepted)
        assertTrue(manager.sends.value.first { it.turnId == lost } is SendStatus.Checking)
        server.closeStreams()
        assertEquals("chat-b", awaitStatus<SendStatus.Accepted>(lost).threadId)
        assertEquals("refuse me", drafts.load("chat-a")?.text)
        assertTrue(records.all().isEmpty())
    }

    @Test fun logHasNoText() = test {
        val id = dropped()
        server.hiddenTurns = setOf(id)
        server.closeStreams()
        awaitStatus<SendStatus.Accepted>(id)
        server.startMode = refusal
        awaitStatus<SendStatus.Refused>(send())
        val events = log.entries.map { it.event }.toSet()
        for (e in listOf("send.start", "send.unknown", "send.lookup", "send.resend", "send.accepted", "send.refused")) {
            assertTrue(e, e in events)
        }
        for (entry in log.entries) {
            assertTrue(entry.ids.keys.all { it in setOf("turnId", "threadId", "result", "reason") })
            assertFalse(entry.toString().contains("dentist"))
        }
    }

    private companion object {
        const val COMPONENT = "component:chat-a"
    }
}
