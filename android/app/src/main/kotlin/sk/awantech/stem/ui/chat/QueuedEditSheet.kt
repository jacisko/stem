package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import sk.awantech.stem.R
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.core.wire.StemJson

/** Keeps the message being edited across a rebuilt screen. */
internal val QueuedMessageSaver = Saver<QueuedChatMessage?, String>(
    save = { message -> message?.let { StemJson.json.encodeToString(QueuedChatMessage.serializer(), it) } },
    restore = { StemJson.json.decodeFromString(QueuedChatMessage.serializer(), it) },
)

/** Edits a queued message's text before it goes out. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QueuedEditSheet(message: QueuedChatMessage, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var value by rememberSaveable(message.id, stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(message.text, TextRange(message.text.length)))
    }
    val sheet = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    fun close() {
        scope.launch { sheet.hide() }.invokeOnCompletion { onDismiss() }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = ::close) { Text(stringResource(R.string.cancel)) }
            Text(
                stringResource(R.string.queued_message),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = {
                    onSave(value.text)
                    close()
                },
                // A message with files may go out without any text.
                enabled = value.text.isNotBlank() || !message.attachments.isNullOrEmpty(),
            ) { Text(stringResource(R.string.save)) }
        }
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            minLines = 5,
            maxLines = 10,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .focusRequester(focus),
        )
        // Inside the sheet, so that the field is there to take the focus.
        LaunchedEffect(Unit) { focus.requestFocus() }
    }
}
