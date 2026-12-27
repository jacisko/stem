package sk.awantech.stem.ui.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import sk.awantech.stem.R
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.fits
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.chat.LearnResult
import sk.awantech.stem.core.compose.ComposerInputs
import sk.awantech.stem.core.compose.DraftCalls
import sk.awantech.stem.core.compose.NoteResult
import sk.awantech.stem.core.compose.NoteSaves
import sk.awantech.stem.core.compose.SendAction
import sk.awantech.stem.core.compose.SendArea
import sk.awantech.stem.core.compose.SlashCommand
import sk.awantech.stem.core.compose.canSend
import sk.awantech.stem.core.compose.notePrefix
import sk.awantech.stem.core.compose.queueing
import sk.awantech.stem.core.compose.route
import sk.awantech.stem.core.compose.sendArea
import sk.awantech.stem.core.compose.slashSuggestions
import sk.awantech.stem.core.compose.steerOffered
import sk.awantech.stem.ui.chats.MenuIcon
import sk.awantech.stem.ui.components.RoundIconButton
import sk.awantech.stem.ui.problemWords
import sk.awantech.stem.ui.text
import java.io.File

/**
 * The text field with "+" and Send, or Stop while a reply runs, over the
 * attachments of [field]. Send goes through [confirmSend], which calls its
 * second argument once the send may go ahead. While a reply runs and
 * [canQueue], a queue Send button beside Stop hands the draft to [enqueue]
 * through [launch], which must outlive the screen; holding it also offers to
 * steer the draft into the running reply. [onDraftReturned] is called when the
 * draft came back because it was not queued. [hasThread] is whether
 * the chat has started. [onPages] is asked to turn a PDF
 * into page images. [reloadOn] emits when a send may have given text back;
 * [ownTurns] is as in [DraftField.adoptRestored]. [controls] go under the field.
 * Each change of [focusRequests] focuses the field and opens the keyboard.
 * With [notes] there is a note mode, in which Send saves the draft to memory
 * through it instead of sending it.
 * With [learns] and [onLearn], `/learn` in a started chat calls [onLearn] with its
 * focus instead of sending the text.
 * With [canRetract], holding Stop offers [onStopAndEdit]. While [retracting], Stop is off and the
 * draft cannot be changed, so that nothing is typed over the message on its way back.
 */
@Composable
internal fun Composer(
    field: DraftField,
    busy: Boolean,
    onSend: (Draft) -> Unit,
    onStop: () -> Unit,
    onAttach: (AttachKind) -> Unit,
    confirmSend: (Draft, () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    reloadOn: Flow<Any> = emptyFlow(),
    ownTurns: Set<String> = emptySet(),
    onPages: (AttachedFile) -> Unit = {},
    preview: (AttachedFile) -> File? = { null },
    controls: @Composable () -> Unit = {},
    focusRequests: Int = 0,
    canQueue: Boolean = false,
    hasThread: Boolean = false,
    launch: (suspend () -> Unit) -> Unit = {},
    enqueue: suspend (Draft, steer: Boolean) -> Boolean = { _, _ -> false },
    onDraftReturned: () -> Unit = {},
    notes: NoteSaves? = null,
    learns: DraftCalls<LearnResult>? = null,
    onLearn: (suspend (String?) -> LearnResult)? = null,
    canRetract: Boolean = false,
    retracting: Boolean = false,
    onStopAndEdit: () -> Unit = {},
) {
    var flash by remember { mutableStateOf<Flash?>(null) }
    LaunchedEffect(flash) {
        if (flash == null) return@LaunchedEffect
        delay(flash?.millis ?: return@LaunchedEffect)
        flash = null
    }
    // An enqueue is under way; it outlives this composer when the screen is left.
    var enqueueing by remember { mutableStateOf(false) }
    // Kept when a new chat gets its thread, so that a note is not sent as a message.
    var noteMode by rememberSaveable { mutableStateOf(false) }
    // Empties the field after a call that used up its draft, unless another draft has taken its place.
    fun spent(call: Running<*>) {
        if (!field.continues(call.draftId)) return
        if (!field.clear(keepMeta = true)) flash = Flash.Error(R.string.draft_not_saved)
    }
    // The note save of this draft that is under way, also one begun before this composer. Not keyed by
    // the draft id: Stop putting the queue back gives the draft a new id while the call runs.
    var saving by remember(field) { mutableStateOf(field.running(notes?.let { it::running })) }
    LaunchedEffect(saving) {
        val call = saving ?: return@LaunchedEffect
        val result = call.result.await()
        flash = Flash.Note(result)
        if (result == NoteResult.Saved) {
            noteMode = false
            spent(call)
        }
        saving = null
    }
    // As for a note save, for the `/learn` of this draft.
    var learning by remember(field) { mutableStateOf(field.running(learns?.let { it::running })) }
    // A draft that came in from outside may have a call of its own under way.
    LaunchedEffect(field.draft.id) {
        if (saving == null) saving = field.running(notes?.let { it::running })
        if (learning == null) learning = field.running(learns?.let { it::running })
    }
    LaunchedEffect(learning) {
        val call = learning ?: return@LaunchedEffect
        flash = Flash.Learning
        flash = Flash.Learnt(call.result.await())
        spent(call)
        learning = null
    }
    LaunchedEffect(field, reloadOn) {
        // Before the next key press, which would save the field over the returned text.
        withContext(Dispatchers.Main.immediate) { reloadOn.collect { field.adoptRestored(ownTurns) } }
    }
    // Keyed by the draft, so that text put there from outside gets the caret at its end.
    var value by remember(field.draft.id, field.caretToEnd) {
        mutableStateOf(TextFieldValue(field.draft.text, TextRange(field.draft.text.length)))
    }

    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Counts the commands picked here, after which the user goes on typing.
    var commands by remember { mutableIntStateOf(0) }
    LaunchedEffect(focusRequests, commands) {
        if (focusRequests == 0 && commands == 0) return@LaunchedEffect
        focus.requestFocus()
        keyboard?.show()
    }
    fun replaceText(text: String) {
        value = TextFieldValue(text, TextRange(text.length))
        if (!field.edit(text)) flash = Flash.Error(R.string.draft_not_saved)
    }

    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        flash?.let {
            Text(
                when (it) {
                    is Flash.Error -> stringResource(it.words)
                    is Flash.Note -> noteFlash(it.result)
                    Flash.Learning -> stringResource(R.string.learning)
                    is Flash.Learnt -> when (it.result) {
                        is LearnResult.Message -> it.result.text
                        is LearnResult.Failed -> problemWords(it.result.problem).text()
                    }
                },
                color = when (it) {
                    is Flash.Error -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!noteMode && !retracting) {
            val suggested = slashSuggestions(field.draft.text).filter { it != SlashCommand.Note || notes != null }
            SlashSuggestions(suggested) {
                when (it) {
                    SlashCommand.Note -> {
                        noteMode = true
                        replaceText("")
                    }
                    SlashCommand.Learn -> replaceText("${it.command} ")
                }
                commands++
            }
        }
        AttachmentChips(
            field,
            onPages = onPages,
            onPdf = { flash = if (field.setPages(it.id, null)) null else Flash.Error(R.string.draft_not_saved) },
            preview = preview,
            enabled = !retracting,
        )
        if (noteMode) NoteChip { noteMode = false }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AttachMenu(
                onAttach,
                noteMode = noteMode,
                onToggleNote = notes?.let {
                    {
                        noteMode = !noteMode
                        commands++
                    }
                },
                onLearn = if (hasThread && onLearn != null) {
                    {
                        replaceText("${SlashCommand.Learn.command} ")
                        commands++
                    }
                } else {
                    null
                },
                enabled = !retracting,
            )
            OutlinedTextField(
                value = value.copy(text = field.draft.text),
                readOnly = retracting,
                onValueChange = {
                    val changed = it.text != field.draft.text
                    // Typing or pasting a note prefix switches to note mode and drops the prefix.
                    val note = if (changed && !noteMode && notes != null) notePrefix(it.text) else null
                    value = if (note == null) {
                        it
                    } else {
                        noteMode = true
                        val caret = it.selection.start - (it.text.length - note.length)
                        TextFieldValue(note, TextRange(caret.coerceAtLeast(0)))
                    }
                    if (changed) {
                        if (!field.edit(value.text)) {
                            flash = Flash.Error(R.string.draft_not_saved)
                        } else if (flash is Flash.Error) {
                            flash = null
                        }
                    }
                },
                placeholder = {
                    Text(
                        stringResource(
                            when {
                                noteMode -> R.string.note_to_memory
                                field.isNewChat -> R.string.new_chat_placeholder
                                else -> R.string.message_placeholder
                            },
                        ),
                    )
                },
                maxLines = 8,
                // Dictation is the keyboard's own mic. Keyboards may hide it for password, no-suggestion
                // and private-mode fields, and a keyboard Send action would let a spoken "send" go out
                // before the user has read the text, so these options stay as they are. Check that the
                // keyboard still shows its mic after any change here.
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                shape = MaterialTheme.shapes.extraLarge,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                    cursorColor = MaterialTheme.colorScheme.primary,
                ),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            val inputs = ComposerInputs(
                busy = busy,
                canQueue = canQueue,
                noteMode = noteMode,
                sending = enqueueing || saving != null || learning != null,
                hasText = field.draft.text.isNotBlank(),
                hasFiles = field.draft.files.isNotEmpty(),
                hasThread = hasThread,
                retracting = retracting,
            )
            // A draft over the limits is told about by the chips.
            val ready = canSend(inputs) && fits(field.draft.files) && field.importing == 0
            fun deliver(action: SendAction) = when (action) {
                SendAction.Enqueue, SendAction.Steer -> confirmSend(field.draft) {
                    enqueueing = true
                    launch {
                        try {
                            val queued = field.sendAsync { enqueue(it, action == SendAction.Steer) }
                            if (!queued) onDraftReturned()
                        } finally {
                            enqueueing = false
                        }
                    }
                }
                else -> confirmSend(field.draft) {
                    flash = if (field.send(onSend)) null else Flash.Error(R.string.send_not_saved)
                }
            }
            val submit = { steer: Boolean ->
                when (val action = route(field.draft.text, inputs, steer)) {
                    SendAction.Note -> saving = notes?.let { Running(field.draft.id, it.save(field.draft, field::key)) }
                    is SendAction.Learn -> if (learns != null && onLearn != null) {
                        val call = learns.run(field.draft, field::key) { onLearn(action.focus) }
                        learning = Running(field.draft.id, call)
                    } else {
                        deliver(if (queueing(inputs)) SendAction.Enqueue else SendAction.Send)
                    }
                    else -> deliver(action)
                }
            }
            val area = sendArea(inputs)
            when (area) {
                SendArea.Stop, SendArea.StopAndQueue -> {
                    StopButton(canRetract = canRetract && !retracting, enabled = !retracting, onStop, onStopAndEdit)
                    if (area == SendArea.StopAndQueue) {
                        QueueSendButton(
                            sending = inputs.sending,
                            canQueueNow = ready,
                            canSteerNow = ready && steerOffered(inputs),
                            onQueue = { submit(false) },
                            onSteer = { submit(true) },
                        )
                    }
                }
                SendArea.Send -> if (inputs.sending) {
                    Sending(MaterialTheme.colorScheme.primary)
                } else {
                    RoundIconButton(
                        R.drawable.ic_arrow_up,
                        stringResource(R.string.send),
                        onClick = { submit(false) },
                        filled = MaterialTheme.colorScheme.primary,
                        enabled = ready,
                    )
                }
                SendArea.SaveNote -> if (inputs.sending) {
                    Sending(MaterialTheme.colorScheme.tertiary)
                } else {
                    RoundIconButton(
                        R.drawable.ic_brain,
                        stringResource(R.string.save_note),
                        onClick = { submit(false) },
                        filled = MaterialTheme.colorScheme.tertiary,
                        enabled = ready,
                    )
                }
            }
        }
        controls()
    }
}

/** Stop: a tap stops the reply, and with [canRetract] holding it offers to edit the message too. */
@Composable
private fun StopButton(canRetract: Boolean, enabled: Boolean, onStop: () -> Unit, onStopAndEdit: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    // An offer that was withdrawn must not open by itself when it comes back.
    if (!canRetract) menu = false
    val stopAndEdit = stringResource(R.string.stop_and_edit)
    Box {
        RoundIconButton(
            R.drawable.ic_square,
            stringResource(R.string.stop),
            onClick = onStop,
            modifier = Modifier.semantics {
                if (canRetract) customActions = listOf(CustomAccessibilityAction(stopAndEdit) { onStopAndEdit(); true })
            },
            filled = MaterialTheme.colorScheme.error,
            enabled = enabled,
            onLongClick = if (canRetract) ({ menu = true }) else null,
            onLongClickLabel = stopAndEdit.takeIf { canRetract },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stopAndEdit) },
                leadingIcon = { MenuIcon(R.drawable.ic_square_pen) },
                onClick = {
                    menu = false
                    onStopAndEdit()
                },
            )
        }
    }
}

/**
 * Send while a reply runs: a tap queues the draft, and holding it offers to steer it in instead.
 * While [sending] it shows the call's progress.
 */
@Composable
private fun QueueSendButton(
    sending: Boolean,
    canQueueNow: Boolean,
    canSteerNow: Boolean,
    onQueue: () -> Unit,
    onSteer: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val hint = stringResource(R.string.queue_message_hint)
    val steer = stringResource(R.string.steer_now)
    if (sending) {
        Sending(MaterialTheme.colorScheme.primary)
        return
    }
    Box {
        RoundIconButton(
            R.drawable.ic_arrow_up,
            stringResource(R.string.queue_message),
            onClick = onQueue,
            modifier = Modifier.semantics {
                stateDescription = hint
                if (canSteerNow) customActions = listOf(CustomAccessibilityAction(steer) { onSteer(); true })
            },
            filled = MaterialTheme.colorScheme.primary,
            enabled = canQueueNow,
            onLongClick = { menu = true },
            onLongClickLabel = steer,
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            fun choose(action: () -> Unit) {
                menu = false
                action()
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.send_when_reply_ends)) },
                leadingIcon = { MenuIcon(R.drawable.ic_clock) },
                enabled = canQueueNow,
                onClick = { choose(onQueue) },
            )
            DropdownMenuItem(
                text = { Text(steer) },
                leadingIcon = { MenuIcon(R.drawable.ic_corner_down_right) },
                enabled = canSteerNow,
                onClick = { choose(onSteer) },
            )
        }
    }
}

/** A call that uses up the draft [draftId], under way. */
private class Running<R>(val draftId: String, val result: Deferred<R>)

/** The call under way for the draft shown, found by [running] under any of [DraftField.ownIds]. */
private fun <R> DraftField.running(running: ((String) -> Deferred<R>?)?): Running<R>? =
    running?.let { find -> ownIds().firstNotNullOfOrNull { id -> find(id)?.let { Running(id, it) } } }

/** Takes the Send button's place while its call is under way. */
@Composable
private fun Sending(color: Color) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(20.dp), color = color)
    }
}

/** Says that Send saves to memory; tapping it goes back to writing a message. */
@Composable
private fun NoteChip(onClose: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    InputChip(
        selected = false,
        onClick = onClose,
        label = { Text(stringResource(R.string.note_to_memory)) },
        trailingIcon = {
            Icon(painterResource(R.drawable.ic_x), stringResource(R.string.back_to_message), Modifier.size(14.dp))
        },
        colors = InputChipDefaults.inputChipColors(
            containerColor = colors.tertiaryContainer,
            labelColor = colors.onTertiaryContainer,
            trailingIconColor = colors.onTertiaryContainer,
        ),
        border = null,
    )
}

/** How long a line above the field stays, and how long the answer to `/learn` does. */
private const val FLASH_MS = 3_000L
private const val LEARNT_MS = 8_000L

/** The line above the field. */
private sealed interface Flash {
    val millis: Long get() = FLASH_MS

    data class Error(@StringRes val words: Int) : Flash

    data class Note(val result: NoteResult) : Flash

    data object Learning : Flash

    data class Learnt(val result: LearnResult) : Flash {
        override val millis get() = LEARNT_MS
    }
}
