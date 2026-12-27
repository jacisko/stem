package sk.awantech.stem.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import sk.awantech.stem.R
import sk.awantech.stem.core.net.ConnectionStatus

class StatusDotTest {
    @Test
    fun runningWinsOverUnread() {
        assertEquals(DotState.Running, dotState(running = true, unread = true))
        assertEquals(DotState.Unread, dotState(running = false, unread = true))
        assertEquals(DotState.None, dotState(running = false, unread = false))
    }

    @Test
    fun connectionMapsToDots() {
        assertEquals(DotState.Unpaired, connectionDot(ConnectionStatus.Unauthorized))
        assertEquals(DotState.Live, connectionDot(ConnectionStatus.Live))
        assertEquals(DotState.Connecting, connectionDot(ConnectionStatus.Connecting))
        assertEquals(DotState.Offline, connectionDot(ConnectionStatus.Offline))
    }

    @Test
    fun everyVisibleStateIsDescribed() {
        assertNull(dotDescription(DotState.None))
        assertEquals(R.string.state_running, dotDescription(DotState.Running))
        assertEquals(R.string.state_unread, dotDescription(DotState.Unread))
        assertEquals(R.string.status_connected, dotDescription(DotState.Live))
        assertEquals(R.string.status_connecting, dotDescription(DotState.Connecting))
        assertEquals(R.string.status_offline, dotDescription(DotState.Offline))
        assertEquals(R.string.status_unpaired, dotDescription(DotState.Unpaired))
    }
}
