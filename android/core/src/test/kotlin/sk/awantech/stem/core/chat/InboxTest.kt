package sk.awantech.stem.core.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import sk.awantech.stem.core.wire.InboxEntry
import sk.awantech.stem.core.wire.InboxState

class InboxTest {
    @Test
    fun archiveLiftsOnNewActivity() {
        val s = InboxState(entries = mapOf("t" to InboxEntry(archivedAt = 2000.0)))
        assertEquals(Inbox.Placement.Archived, Inbox.placement("t", 1.5, s, nowMs = 10_000.0))
        assertEquals(Inbox.Placement.Inbox, Inbox.placement("t", 3.0, s, nowMs = 10_000.0))
    }

    @Test
    fun snoozeEndsAtItsTimeOrOnNewActivity() {
        val s = InboxState(entries = mapOf("t" to InboxEntry(snoozedAt = 2000.0, snoozedUntil = 9000.0)))
        assertEquals(Inbox.Placement.Snoozed, Inbox.placement("t", 1.5, s, nowMs = 5000.0))
        assertEquals(Inbox.Placement.Inbox, Inbox.placement("t", 1.5, s, nowMs = 9000.0))
        assertEquals(Inbox.Placement.Inbox, Inbox.placement("t", 3.0, s, nowMs = 5000.0))
    }

    @Test
    fun unreadUsesSecondsAndBaseline() {
        var s = InboxState(baseline = 1000.0, entries = emptyMap())
        assertTrue(Inbox.isUnread("t", 2.0, s))
        s = s.copy(entries = mapOf("t" to InboxEntry(readAt = 2500.0)))
        assertFalse(Inbox.isUnread("t", 2.0, s))
        assertFalse(Inbox.isUnread("x", 2.0, s, turnRunning = true))
    }
}
