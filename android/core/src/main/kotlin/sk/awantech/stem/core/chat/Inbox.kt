package sk.awantech.stem.core.chat

import sk.awantech.stem.core.wire.InboxState

/**
 * Port of src/shared/inbox.ts: archive and snooze are timestamps, so new
 * activity lifts a row out of the archive by itself.
 */
object Inbox {
    enum class Placement { Inbox, Snoozed, Archived }

    /** Row times may be seconds or milliseconds; inbox times are milliseconds. */
    fun toMs(ts: Double): Double = if (ts < 1e12) ts * 1000 else ts

    fun placement(id: String, updatedAt: Double, state: InboxState, nowMs: Double): Placement {
        val e = state.entries[id] ?: return Placement.Inbox
        val updated = toMs(updatedAt)
        val until = e.snoozedUntil
        val at = e.snoozedAt
        if (until != null && at != null && nowMs < until && updated <= at) return Placement.Snoozed
        val archived = e.archivedAt
        if (archived != null && updated <= archived) return Placement.Archived
        return Placement.Inbox
    }

    fun isUnread(id: String, updatedAt: Double, state: InboxState, turnRunning: Boolean = false): Boolean {
        val e = state.entries[id]
        if (e?.forcedUnread == true) return true
        if (turnRunning) return false
        return toMs(updatedAt) > maxOf(e?.readAt ?: 0.0, state.baseline)
    }
}
