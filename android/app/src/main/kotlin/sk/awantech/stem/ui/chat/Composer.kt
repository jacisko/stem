package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import sk.awantech.stem.R
import sk.awantech.stem.core.attach.AttachedFile
import sk.awantech.stem.core.attach.fits
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.core.compose.ComposerInputs
import sk.awantech.stem.core.compose.SendAction
import sk.awantech.stem.core.compose.SendArea
import sk.awantech.stem.core.compose.canSend
import sk.awantech.stem.core.compose.route
import sk.awantech.stem.core.compose.sendArea
import sk.awantech.stem.core.compose.steerOffered
import sk.awantech.stem.ui.chats.MenuIcon
import sk.awantech.stem.ui.components.RoundIconButton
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
) {
    var failure by remember { mutableStateOf<Int?>(null) }
    // An enqueue is under way; it outlives this composer when the screen is left.
    var sending by remember { mutableStateOf(false) }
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
    LaunchedEffect(focusRequests) {
        if (focusRequests == 0) return@LaunchedEffect
        focus.requestFocus()
        keyboard?.show()
    }

    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        failure?.let {
            Text(
                stringResource(it),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        AttachmentChips(
            field,
            onPages = onPages,
            onPdf = { failure = if (field.setPages(it.id, null)) null else R.string.draft_not_saved },
            preview = preview,
        )
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AttachMenu(enabled = !busy, onAttach = onAttach)
            OutlinedTextField(
                value = value.copy(text = field.draft.text),
                onValueChange = {
                    val changed = it.text != field.draft.text
                    value = it
                    if (changed) failure = if (field.edit(it.text)) null else R.string.draft_not_saved
                },
                placeholder = {
                    Text(
                        stringResource(
                            if (field.isNewChat) R.string.new_chat_placeholder else R.string.message_placeholder,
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
                noteMode = false,
                sending = sending,
                hasText = field.draft.text.isNotBlank(),
                hasFiles = field.draft.files.isNotEmpty(),
                hasThread = hasThread,
            )
            // A draft over the limits is told about by the chips.
            val ready = canSend(inputs) && fits(field.draft.files) && field.importing == 0
            val submit = { steer: Boolean ->
                when (val action = route(field.draft.text.trim(), inputs, steer)) {
                    SendAction.Enqueue, SendAction.Steer -> confirmSend(field.draft) {
                        sending = true
                        launch {
                            try {
                                val queued = field.sendAsync { enqueue(it, action == SendAction.Steer) }
                                if (!queued) onDraftReturned()
                            } finally {
                                sending = false
                            }
                        }
                    }
                    else -> confirmSend(field.draft) {
                        failure = if (field.send(onSend)) null else R.string.send_not_saved
                    }
                }
            }
            val area = sendArea(inputs)
            when (area) {
                SendArea.Stop, SendArea.StopAndQueue -> {
                    RoundIconButton(
                        R.drawable.ic_square,
                        stringResource(R.string.stop),
                        onClick = onStop,
                        filled = MaterialTheme.colorScheme.error,
                    )
                    if (area == SendArea.StopAndQueue) {
                        QueueSendButton(
                            // The queue takes text only from here.
                            canQueueNow = ready && !inputs.hasFiles,
                            canSteerNow = ready && steerOffered(inputs),
                            onQueue = { submit(false) },
                            onSteer = { submit(true) },
                        )
                    }
                }
                SendArea.Send, SendArea.SaveNote -> RoundIconButton(
                    R.drawable.ic_arrow_up,
                    stringResource(R.string.send),
                    onClick = { submit(false) },
                    filled = MaterialTheme.colorScheme.primary,
                    enabled = ready,
                )
            }
        }
        controls()
    }
}

/** Send while a reply runs: a tap queues the draft, and holding it offers to steer it in instead. */
@Composable
private fun QueueSendButton(
    canQueueNow: Boolean,
    canSteerNow: Boolean,
    onQueue: () -> Unit,
    onSteer: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val hint = stringResource(R.string.queue_message_hint)
    val steer = stringResource(R.string.steer_now)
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
