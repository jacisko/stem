package sk.awantech.stem

import android.os.SystemClock
import sk.awantech.stem.core.Clock

class DeviceClock : Clock {
    override fun nowMs(): Long = System.currentTimeMillis()

    // Counts while the phone sleeps, unlike uptime.
    override fun elapsedMs(): Long = SystemClock.elapsedRealtime()
}
