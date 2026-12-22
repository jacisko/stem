package sk.awantech.stem.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.send.SendManager
import sk.awantech.stem.core.send.SendRecord.AskReason
import sk.awantech.stem.core.send.SendStatus
import sk.awantech.stem.ui.problemWords
import sk.awantech.stem.ui.text
import java.io.IOException

/** Where one send stands, and what the user can do about it. */
@Composable
fun SendNotice(status: SendStatus, sends: SendManager) {
    var failed by remember(status.turnId) { mutableStateOf(false) }

    fun act(action: () -> Unit) {
        failed = try {
            action()
            false
        } catch (_: IOException) {
            true
        }
    }

    val message = when (status) {
        is SendStatus.Sending -> stringResource(R.string.send_sending)
        is SendStatus.Checking -> stringResource(R.string.send_checking_this)
        is SendStatus.AskUser -> stringResource(
            when (status.reason) {
                AskReason.Interrupted -> R.string.send_interrupted
                AskReason.TooOld, AskReason.Stopped -> R.string.send_maybe_not_sent
            },
        )
        is SendStatus.Refused -> problemWords(status.problem).text()
        // An accepted send is a message in the chat.
        is SendStatus.Accepted -> return
    }
    val isError = status is SendStatus.Refused || failed
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.small,
        color = if (isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceVariant,
        contentColor = if (isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
    ) {
        Row(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (isError) {
                Icon(painterResource(R.drawable.ic_alert), stringResource(R.string.warning), Modifier.size(16.dp))
            }
            Column(Modifier.weight(1f)) {
                // A send that waits or failed has no bubble in the chat, so its text shows here.
                if (status is SendStatus.AskUser || status is SendStatus.Refused) {
                    Text(status.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                Text(message, style = MaterialTheme.typography.bodySmall)
                if (failed) {
                    Text(stringResource(R.string.action_not_saved), style = MaterialTheme.typography.bodySmall)
                }
                when (status) {
                    is SendStatus.AskUser -> FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { act { sends.sendAgain(status.turnId) } }) {
                            Text(stringResource(R.string.send_again))
                        }
                        TextButton(onClick = { act { sends.edit(status.turnId) } }) { Text(stringResource(R.string.edit)) }
                        TextButton(onClick = { act { sends.discard(status.turnId) } }) {
                            Text(
                                stringResource(R.string.discard),
                                color = if (isError) {
                                    MaterialTheme.colorScheme.onErrorContainer
                                } else {
                                    MaterialTheme.colorScheme.error
                                },
                            )
                        }
                    }
                    // Its text is already back in the field; this only removes the notice.
                    is SendStatus.Refused -> TextButton(onClick = { act { sends.discard(status.turnId) } }) {
                        Text(stringResource(R.string.ok))
                    }
                    else -> Unit
                }
            }
        }
    }
}
