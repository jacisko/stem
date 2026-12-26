package sk.awantech.stem.ui.chat

/**
 * The Stop button's action: runs [stop] through [launch], and ignores a tap while one is still running, so
 * that a quick second tap takes the queue and interrupts only once. [onTaken] gets the queued text Stop
 * took back. [tap] and [launch]'s work run on the main thread.
 */
internal class StopOnce(
    private val launch: (suspend () -> Unit) -> Unit,
    private val stop: suspend () -> String?,
    private val onTaken: (String) -> Unit,
) {
    private var stopping = false

    fun tap() {
        if (stopping) return
        stopping = true
        launch {
            try {
                stop()?.let(onTaken)
            } finally {
                stopping = false
            }
        }
    }
}
