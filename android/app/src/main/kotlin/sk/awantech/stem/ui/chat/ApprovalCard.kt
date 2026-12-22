package sk.awantech.stem.ui.chat

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.Approval
import sk.awantech.stem.core.chat.ApprovalStore
import sk.awantech.stem.core.mdx.ReadableReply
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.problemWords

/**
 * An agent asking for permission. Only commands can be answered here. [launch]
 * must outlive the card, so that leaving the screen does not drop the answer.
 */
@Composable
fun ApprovalCard(
    approval: Approval,
    store: ApprovalStore,
    showOpen: Boolean,
    open: (Route) -> Unit,
    launch: (suspend () -> Unit) -> Unit,
) {
    Card(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (title, name) = approvalTitle(approval)
                Text(
                    if (name == null) stringResource(title) else stringResource(title, name),
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                if (showOpen) {
                    TextButton(onClick = { open(Route.Chat(approval.threadId)) }) {
                        Text(stringResource(R.string.approval_open))
                    }
                }
            }
            when (approval) {
                is Approval.Exec -> Command(approval.request, store, launch)
                else -> Text(stringResource(R.string.approval_elsewhere), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun Command(request: ExecApprovalRequest, store: ApprovalStore, launch: (suspend () -> Unit) -> Unit) {
    var expanded by remember(request.id) { mutableStateOf(false) }
    var working by remember(request.id) { mutableStateOf(false) }
    var error by remember(request.id) { mutableStateOf<String?>(null) }
    val context = LocalContext.current.applicationContext
    val resources = LocalResources.current

    fun answer(decision: String) {
        working = true
        error = null
        launch {
            val message = store.resolveExec(request, decision)?.let { problemWords(it).text(resources) }
            working = false
            error = message
            // An expired request takes its card with it, so the reason needs another place.
            if (message != null && store.queue.value.none { it.key == Approval.Exec(request).key }) {
                Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            }
        }
    }

    Text(
        request.command,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        maxLines = if (expanded) Int.MAX_VALUE else 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(8.dp))
            .clickable { expanded = !expanded }
            .padding(8.dp),
    )
    Text(
        stringResource(R.string.approval_cwd, request.cwd),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
    request.judgeReason?.takeIf { it.isNotEmpty() }?.let {
        val unsafe = request.judgeVerdict == "unsafe"
        Text(
            (if (unsafe) "⚠ " else "? ") + remember(it) { ReadableReply.preview(it) },
            style = MaterialTheme.typography.bodySmall,
            color = if (unsafe) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { answer("allowOnce") }, enabled = !working) {
            Text(stringResource(R.string.approval_allow_once))
        }
        if (request.prefixes.isNotEmpty()) {
            OutlinedButton(onClick = { answer("alwaysAllow") }, enabled = !working) {
                Text(stringResource(R.string.approval_always_allow))
            }
        }
        OutlinedButton(onClick = { answer("deny") }, enabled = !working) {
            Text(stringResource(R.string.approval_deny), color = MaterialTheme.colorScheme.error)
        }
    }
}
