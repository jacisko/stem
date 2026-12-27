package sk.awantech.stem.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.Approval
import sk.awantech.stem.core.mdx.ReplyNodes
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.str
import sk.awantech.stem.ui.mdx.ReplyContext
import sk.awantech.stem.ui.mdx.ReplyView

/** Nothing shown in an approval card may send a message. */
private val inert = ReplyContext(threadId = null, isLatest = false, busy = true, canSend = false)

/**
 * What an MCP server, custom instructions or skill approval proposes, and the buttons that
 * answer it. [launch] must outlive the card.
 */
@Composable
internal fun ProposalBody(
    approval: Approval,
    answer: suspend (Boolean) -> Problem?,
    launch: (suspend () -> Unit) -> Unit,
    notify: (String) -> Unit = rememberToast(),
) {
    var expanded by remember(approval.key) { mutableStateOf(false) }
    val state = rememberAnswer(launch, notify)

    when (approval) {
        is Approval.Mcp -> Text(
            approval.proposal.name ?: approval.proposal.input.str("name") ?: "",
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
        )
        is Approval.Instructions -> if (approval.proposal.action != "clear") {
            Text(
                approval.proposal.incomingText,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 6,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable { expanded = !expanded },
            )
        }
        is Approval.Skill -> {
            Text(approval.proposal.description, style = MaterialTheme.typography.bodySmall)
            if (expanded) {
                val body = approval.proposal.body
                ReplyView(remember(body) { ReplyNodes.of(body) }, inert)
            }
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.approval_hide_skill else R.string.approval_show_skill))
            }
        }
        // A command has a body of its own.
        is Approval.Exec -> Unit
    }
    ApprovalError(state.error)
    val skill = approval is Approval.Skill
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { state.answer { answer(true) } }, enabled = !state.working) {
            Text(stringResource(if (skill) R.string.save else R.string.approval_allow))
        }
        OutlinedButton(onClick = { state.answer { answer(false) } }, enabled = !state.working) {
            Text(
                stringResource(if (skill) R.string.discard else R.string.approval_deny),
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}
