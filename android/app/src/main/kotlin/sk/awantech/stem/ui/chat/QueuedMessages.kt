package sk.awantech.stem.ui.chat

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.wire.QueuedChatMessage
import sk.awantech.stem.ui.components.RoundIconButton

/** Messages waiting on the server for the running reply. */
@Composable
internal fun QueuedMessages(
    queue: List<QueuedChatMessage>,
    busy: Boolean,
    onSteer: (String) -> Unit,
    onEdit: (QueuedChatMessage) -> Unit,
    onRemove: (String) -> Unit,
    onSendNow: () -> Unit,
) {
    if (queue.isEmpty()) return
    val waiting = queue.count { !it.steering }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                queueHeader(waiting, busy)?.let { stringResource(it) }
                    ?: pluralStringResource(R.plurals.queue_many, waiting, waiting),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            // Held rows, as after a Stop, go out only when asked.
            if (!busy && waiting > 0) {
                TextButton(onClick = onSendNow, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(painterResource(R.drawable.ic_arrow_up), contentDescription = null, Modifier.size(16.dp))
                    Text(
                        stringResource(R.string.send_now),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(start = 4.dp),
                    )
                }
            }
        }
        queue.forEach { queued ->
            // Keyed, so that an open menu stays with its message when the rows above it go.
            key(queued.id) { QueuedRow(queued, busy, onSteer, onEdit, onRemove) }
        }
    }
}

@Composable
private fun QueuedRow(
    queued: QueuedChatMessage,
    busy: Boolean,
    onSteer: (String) -> Unit,
    onEdit: (QueuedChatMessage) -> Unit,
    onRemove: (String) -> Unit,
) {
    val steering = queued.steering
    val canSteer = queued.canSteer && busy
    val files = queued.attachments.orEmpty()
    val filesLabel = files.singleOrNull()?.name
        ?: pluralStringResource(R.plurals.attachment_count, files.size, files.size)
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
                .combinedClickable(onClick = {}, onLongClick = { menu = true })
                // The buttons bring their own space around their icons.
                .padding(
                    start = 10.dp,
                    end = if (steering) 10.dp else 2.dp,
                    top = if (steering) 10.dp else 4.dp,
                    bottom = if (steering) 10.dp else 4.dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (steering) R.drawable.ic_corner_down_right else R.drawable.ic_clock),
                stringResource(if (steering) R.string.steering else R.string.queued),
                Modifier.size(16.dp),
                tint = if (steering) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f)) {
                Text(queued.text.ifEmpty { filesLabel }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val note = when {
                    steering -> stringResource(R.string.queue_steering_row)
                    queued.text.isNotEmpty() && files.isNotEmpty() -> filesLabel
                    else -> null
                }
                if (note != null) Text(note, style = MaterialTheme.typography.bodySmall)
            }
            if (!steering) {
                val tint = MaterialTheme.colorScheme.onSurfaceVariant
                Row {
                    if (canSteer) {
                        RoundIconButton(
                            R.drawable.ic_corner_down_right,
                            stringResource(R.string.steer_now),
                            { onSteer(queued.id) },
                            tint = tint,
                        )
                    }
                    RoundIconButton(R.drawable.ic_square_pen, stringResource(R.string.edit), { onEdit(queued) }, tint = tint)
                    RoundIconButton(R.drawable.ic_x, stringResource(R.string.remove), { onRemove(queued.id) }, tint = tint)
                }
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            fun choose(action: () -> Unit) {
                menu = false
                action()
            }
            if (!steering) {
                if (canSteer) {
                    MenuItem(R.string.steer_now, R.drawable.ic_corner_down_right) { choose { onSteer(queued.id) } }
                }
                MenuItem(R.string.edit, R.drawable.ic_square_pen) { choose { onEdit(queued) } }
                MenuItem(R.string.remove, R.drawable.ic_trash, MaterialTheme.colorScheme.error) {
                    choose { onRemove(queued.id) }
                }
            }
            MenuItem(R.string.copy, R.drawable.ic_copy) { choose { copyText(context, queued.text) } }
        }
    }
}

@Composable
private fun MenuItem(
    @StringRes label: Int,
    @DrawableRes icon: Int,
    color: Color = MaterialTheme.colorScheme.onSurface,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(label), color = color) },
        leadingIcon = { Icon(painterResource(icon), contentDescription = null, Modifier.size(20.dp), tint = color) },
        onClick = onClick,
    )
}
