package sk.awantech.stem.core.compose

/** What the composer knows when it decides what Send shows and what a tap does. */
data class ComposerInputs(
    val busy: Boolean,
    /** The server can queue a message behind the running reply, and the chat has a thread. */
    val canQueue: Boolean,
    val noteMode: Boolean,
    /** A note, learn, enqueue or steer call is under way. */
    val sending: Boolean,
    /** Something other than whitespace is typed. */
    val hasText: Boolean,
    val hasFiles: Boolean,
    val hasThread: Boolean,
    /** A retract of the chat's last turn is under way; nothing can be sent until it ends. */
    val retracting: Boolean = false,
)

fun canSend(i: ComposerInputs): Boolean =
    !i.retracting && !i.sending && (i.hasText || i.hasFiles) && (!i.busy || i.noteMode || i.canQueue)

/** A reply is running, and Send queues behind it. */
fun queueing(i: ComposerInputs): Boolean = i.busy && !i.noteMode && i.canQueue

/** Steering takes text only. */
fun steerOffered(i: ComposerInputs): Boolean = queueing(i) && !i.hasFiles

/** The buttons in the Send area; [StopAndQueue] is Stop followed by the queue Send button. */
enum class SendArea { Send, SaveNote, Stop, StopAndQueue }

fun sendArea(i: ComposerInputs): SendArea = when {
    i.retracting -> SendArea.Stop
    i.noteMode -> SendArea.SaveNote
    !i.busy -> SendArea.Send
    // The queue button stays while its own call runs, to show the progress.
    queueing(i) && (canSend(i) || i.sending) -> SendArea.StopAndQueue
    else -> SendArea.Stop
}

sealed interface SendAction {
    data object Note : SendAction

    data class Learn(val focus: String?) : SendAction

    /** Queue the message, then steer it into the running reply. */
    data object Steer : SendAction

    data object Enqueue : SendAction

    data object Send : SendAction
}

private const val LEARN = "/learn"

/** A tab or any Unicode space separator; line breaks are not included. */
private fun isSpace(c: Char) = c == '\t' || c.category == CharCategory.SPACE_SEPARATOR

/** What a tap does; [steer] asks for the message to go into the running reply. Assumes [canSend]. */
fun route(text: String, i: ComposerInputs, steer: Boolean): SendAction {
    val trimmed = text.trim()
    return when {
        i.noteMode -> SendAction.Note
        // A new chat has no turn to learn from, so the text goes out as a message.
        i.hasThread && (trimmed == LEARN || trimmed.startsWith("$LEARN ")) -> {
            // A line break after the command belongs to the focus.
            val focus = trimmed.drop(LEARN.length).trim(::isSpace)
            SendAction.Learn(focus.ifEmpty { null })
        }
        steer && queueing(i) -> SendAction.Steer
        queueing(i) -> SendAction.Enqueue
        else -> SendAction.Send
    }
}

enum class SlashCommand(val command: String) { Note("/note"), Learn(LEARN) }

/** The commands the first word typed could become; none once one is typed and followed by a space. */
fun slashSuggestions(text: String): List<SlashCommand> {
    if (!text.startsWith("/")) return emptyList()
    val typed = text.substringBefore(' ')
    return SlashCommand.entries.filter {
        it.command.startsWith(typed) && (typed != it.command || ' ' !in text)
    }
}

private val NOTE_PREFIXES = listOf("${SlashCommand.Note.command} ", "//")

/** The text behind a leading note prefix, or null when there is none. */
fun notePrefix(text: String): String? =
    NOTE_PREFIXES.firstOrNull { text.startsWith(it) }?.let { text.drop(it.length) }
