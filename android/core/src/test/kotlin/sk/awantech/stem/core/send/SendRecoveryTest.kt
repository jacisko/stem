package sk.awantech.stem.core.send

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.fake.StartMode
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendRecord.State
import sk.awantech.stem.core.wire.StartTurnInput

/**
 * The app can end after any single write. Each case leaves the stores as that
 * write would, starts again, and checks the text is there exactly once.
 */
class SendRecoveryTest : SendTestBed() {
    private val turnId = "t-old"

    private val record = SendRecord(
        turnId = turnId,
        input = StartTurnInput(TEXT, turnId = turnId, format = "md"),
        draftKey = NEW,
        draftId = "d1",
        firstAttemptMs = FIRST,
        knownThreadIds = emptyList(),
    )

    /** How many times the text is kept on the phone, as a draft or as a record. */
    private fun copies(): Int =
        (if (drafts.load(NEW)?.text == TEXT) 1 else 0) + records.all().count { it.input.input == TEXT }

    @Test fun endedAfterRecordWrite() = test {
        records.save(record)
        drafts.save(NEW, Draft("d1", TEXT))
        manager.start()
        assertNull(drafts.load(NEW))
        assertEquals(1, copies())
        awaitStatus<SendStatus.Accepted>(turnId)
        assertEquals(1, server.turnsStarted(turnId))
    }

    @Test fun endedAfterDraftDelete() = test {
        records.save(record)
        manager.start()
        assertEquals(1, copies())
        awaitStatus<SendStatus.Accepted>(turnId)
        assertEquals(1, server.turnsStarted(turnId))
    }

    @Test fun endedAfterRestoredDraftWrite() = test {
        records.save(record)
        drafts.save(NEW, Draft("d9", TEXT, restoredFromTurnId = turnId))
        manager.start()
        assertTrue(records.all().isEmpty())
        assertEquals(1, copies())
        settleQuietly()
        assertTrue(startTurns().isEmpty())
    }

    @Test fun endedAfterRecordDelete() = test {
        drafts.save(NEW, Draft("d9", TEXT, restoredFromTurnId = turnId))
        manager.start()
        assertEquals(1, copies())
        settleQuietly()
        assertEquals(1, copies())
        assertTrue(startTurns().isEmpty())
    }

    @Test fun newerDraftUnderSameKeyIsKept() = test {
        records.save(record)
        drafts.save(NEW, Draft("d2", "something else"))
        manager.start()
        assertEquals("d2", drafts.load(NEW)?.id)
        assertEquals(1, copies())
    }

    @Test fun clockSetBackWhileEndedAsksUser() = test {
        // The last run read the clock at FIRST + 300 s; now it shows less.
        records.save(record.copy(lastSeenMs = FIRST + 300_000))
        clock.now = FIRST + 200_000
        manager.start()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(turnId).reason)
        assertTrue(startTurns().isEmpty())
    }

    @Test fun askUserSurvivesRestart() = test {
        val asked = record.copy(state = State.AskUser, reason = AskReason.TooOld)
        records.save(asked)
        manager.start()
        assertEquals(AskReason.TooOld, awaitStatus<SendStatus.AskUser>(turnId).reason)
        settleQuietly()
        assertEquals(listOf(asked), records.all())
        assertTrue(startTurns().isEmpty())
    }

    private val refusal = StartMode.Status(400, """{"ok":false,"error":"Not allowed"}""")

    @Test fun refusedPrivateSendWithoutStoredDraftRestoresChoices() = test {
        server.startMode = refusal
        records.save(record.copy(input = record.input.copy(personaId = "p1", private = true)))
        manager.start()
        awaitStatus<SendStatus.Refused>(turnId)
        val restored = drafts.load(NEW)!!
        assertEquals(TEXT, restored.text)
        assertEquals("p1", restored.personaId)
        assertTrue(restored.isPrivate)
    }

    @Test fun refusedSendKeepsStoredDraftsPrivate() = test {
        server.startMode = refusal
        records.save(record)
        drafts.save(NEW, Draft("d2", "next", personaId = "p2", isPrivate = true))
        manager.start()
        awaitStatus<SendStatus.Refused>(turnId)
        val restored = drafts.load(NEW)!!
        assertEquals("$TEXT\nnext", restored.text)
        assertEquals("p2", restored.personaId)
        assertTrue(restored.isPrivate)
    }

    /** Gives a check that should not happen the time to happen. */
    private suspend fun settleQuietly() {
        server.closeStreams()
        settle()
    }
}
