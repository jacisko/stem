package sk.awantech.stem.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.wire.QueuedChatMessage

/** Messages waiting on the server for the running reply, to look at only. */
@Composable
internal fun QueuedMessages(queue: List<QueuedChatMessage>, busy: Boolean) {
    if (queue.isEmpty()) return
    val waiting = queue.count { it.state != "steering" }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            queueHeader(waiting, busy)?.let { stringResource(it) }
                ?: pluralStringResource(R.plurals.queue_many, waiting, waiting),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        queue.forEach { QueuedRow(it) }
    }
}

@Composable
private fun QueuedRow(queued: QueuedChatMessage) {
    val steering = queued.state == "steering"
    val files = queued.attachments.orEmpty()
    val filesLabel = files.singleOrNull()?.name
        ?: pluralStringResource(R.plurals.attachment_count, files.size, files.size)
    Row(
        Modifier
            .semantics(mergeDescendants = true) {}
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(if (steering) R.drawable.ic_corner_down_right else R.drawable.ic_clock),
            stringResource(if (steering) R.string.steering else R.string.queued),
            Modifier.size(16.dp),
        )
        Column {
            Text(queued.text.ifEmpty { filesLabel }, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val note = when {
                steering -> stringResource(R.string.queue_steering_row)
                queued.text.isNotEmpty() && files.isNotEmpty() -> filesLabel
                else -> null
            }
            if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
        }
    }
}
