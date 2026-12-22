package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.withContext
import sk.awantech.stem.R
import sk.awantech.stem.core.DraftStore
import sk.awantech.stem.core.chat.Draft
import sk.awantech.stem.ui.components.RoundIconButton

/**
 * The text field with Send, or Stop while a reply runs. The draft under
 * [draftKey] is saved on every change. [reloadOn] emits when a send may have
 * given text back; [ownTurns] is as in [DraftField.adoptRestored].
 */
@Composable
fun Composer(
    draftKey: String,
    drafts: DraftStore,
    busy: Boolean,
    onSend: (Draft) -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    reloadOn: Flow<Any> = emptyFlow(),
    ownTurns: Set<String> = emptySet(),
) {
    val field = remember(drafts) { DraftField(draftKey, drafts) }
    var failure by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(field, draftKey) { field.moveTo(draftKey) }
    LaunchedEffect(field, reloadOn) {
        // Before the next key press, which would save the field over the returned text.
        withContext(Dispatchers.Main.immediate) { reloadOn.collect { field.adoptRestored(ownTurns) } }
    }
    // Keyed by the draft, so that text put there from outside gets the caret at its end.
    var value by remember(field.draft.id) {
        mutableStateOf(TextFieldValue(field.draft.text, TextRange(field.draft.text.length)))
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
        failure?.let {
            Text(
                stringResource(it),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                            if (draftKey == NEW_CHAT_DRAFT) R.string.new_chat_placeholder else R.string.message_placeholder,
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
                modifier = Modifier.weight(1f),
            )
            if (busy) {
                RoundIconButton(
                    R.drawable.ic_square,
                    stringResource(R.string.stop),
                    onClick = onStop,
                    filled = MaterialTheme.colorScheme.error,
                )
            } else {
                RoundIconButton(
                    R.drawable.ic_arrow_up,
                    stringResource(R.string.send),
                    onClick = {
                        field.moveTo(draftKey)
                        failure = if (field.send(onSend)) null else R.string.send_not_saved
                    },
                    filled = MaterialTheme.colorScheme.primary,
                    enabled = field.draft.text.isNotBlank(),
                )
            }
        }
    }
}
