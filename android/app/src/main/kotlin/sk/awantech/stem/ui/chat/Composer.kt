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
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import sk.awantech.stem.R
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.fits
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.ComposerInputs
import sk.awantech.stem.core.compose.NoteResult
import sk.awantech.stem.core.compose.NoteSaves
import sk.awantech.stem.core.compose.SendAction
import sk.awantech.stem.core.compose.SendArea
import sk.awantech.stem.core.compose.SlashCommand
import sk.awantech.stem.core.compose.canSend
import sk.awantech.stem.core.compose.notePrefix
import sk.awantech.stem.core.compose.route
import sk.awantech.stem.core.compose.sendArea
import sk.awantech.stem.core.compose.slashSuggestions
import sk.awantech.stem.ui.components.RoundIconButton
import java.io.File

/**
 * The text field with "+" and Send, or Stop while a reply runs, over the
 * attachments of [field]. Send goes through [confirmSend], which calls its
 * second argument once the send may go ahead. [onPages] is asked to turn a PDF
 * into page images. [reloadOn] emits when a send may have given text back;
 * [ownTurns] is as in [DraftField.adoptRestored]. [controls] go under the field.
 * Each change of [focusRequests] focuses the field and opens the keyboard.
 * With [notes] there is a note mode, in which Send saves the draft to memory
 * through it instead of sending it. [hasThread] is whether the chat has started.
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
    hasThread: Boolean = false,
    notes: NoteSaves? = null,
) {
    var flash by remember { mutableStateOf<Flash?>(null) }
    LaunchedEffect(flash) {
        if (flash == null) return@LaunchedEffect
        delay(FLASH_MS)
        flash = null
    }
    // Kept when a new chat gets its thread, so that a note is not sent as a message.
    var noteMode by rememberSaveable { mutableStateOf(false) }
    // The note save of this draft that is under way, also one begun before this composer.
    var saving by remember(field.draft.id) { mutableStateOf(notes?.running(field.draft.id)) }
    LaunchedEffect(saving) {
        val result = saving?.await() ?: return@LaunchedEffect
        flash = Flash.Note(result)
        if (result == NoteResult.Saved) {
            noteMode = false
            if (!field.clear(keepMeta = true)) flash = Flash.Error(R.string.draft_not_saved)
        }
        saving = null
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
                },
                color = when (it) {
                    is Flash.Error -> MaterialTheme.colorScheme.error
                    is Flash.Note -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (!noteMode) {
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
                onLearn = null,
            )
            OutlinedTextField(
                value = value.copy(text = field.draft.text),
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
                canQueue = false,
                noteMode = noteMode,
                sending = saving != null,
                hasText = field.draft.text.isNotBlank(),
                hasFiles = field.draft.files.isNotEmpty(),
                hasThread = hasThread,
            )
            // A draft over the limits is told about by the chips.
            val ready = canSend(inputs) && fits(field.draft.files) && field.importing == 0
            val submit = {
                if (route(field.draft.text, inputs, steer = false) != SendAction.Note) {
                    confirmSend(field.draft) {
                        flash = if (field.send(onSend)) null else Flash.Error(R.string.send_not_saved)
                    }
                } else {
                    saving = notes?.save(field.draft, field::key)
                }
            }
            when (sendArea(inputs)) {
                SendArea.Stop, SendArea.StopAndQueue -> RoundIconButton(
                    R.drawable.ic_square,
                    stringResource(R.string.stop),
                    onClick = onStop,
                    filled = MaterialTheme.colorScheme.error,
                )
                SendArea.Send -> RoundIconButton(
                    R.drawable.ic_arrow_up,
                    stringResource(R.string.send),
                    onClick = submit,
                    filled = MaterialTheme.colorScheme.primary,
                    enabled = ready,
                )
                SendArea.SaveNote -> if (saving != null) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), color = MaterialTheme.colorScheme.tertiary)
                    }
                } else {
                    RoundIconButton(
                        R.drawable.ic_brain,
                        stringResource(R.string.save_note),
                        onClick = submit,
                        filled = MaterialTheme.colorScheme.tertiary,
                        enabled = ready,
                    )
                }
            }
        }
        controls()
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

/** How long a line above the field stays. */
private const val FLASH_MS = 3_000L

/** The line above the field. */
private sealed interface Flash {
    data class Error(@StringRes val words: Int) : Flash

    data class Note(val result: NoteResult) : Flash
}
