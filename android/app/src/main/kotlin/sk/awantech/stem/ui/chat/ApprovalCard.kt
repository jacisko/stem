package sk.awantech.stem.ui.chat

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.Approval
import sk.awantech.stem.core.chat.ApprovalStore
import sk.awantech.stem.core.mdx.ReadableReply
import sk.awantech.stem.core.net.Problem
import sk.awantech.stem.core.wire.ExecApprovalRequest
import sk.awantech.stem.ui.Route
import sk.awantech.stem.ui.problemWords
import sk.awantech.stem.ui.theme.LocalStemColors

/**
 * An agent asking for permission. An MCP server edit cannot be answered here.
 * [launch] must outlive the card, so that leaving the screen does not drop the answer.
 */
@Composable
fun ApprovalCard(
    approval: Approval,
    store: ApprovalStore,
    showOpen: Boolean,
    open: (Route) -> Unit,
    launch: (suspend () -> Unit) -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        border = BorderStroke(0.5.dp, LocalStemColors.current.warnEdge),
    ) {
        val bar = MaterialTheme.colorScheme.tertiary
        Column(
            Modifier
                .fillMaxWidth()
                .drawBehind {
                    val width = 3.dp.toPx()
                    val x = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
                    drawRect(bar, topLeft = Offset(x, 0f), size = Size(width, size.height))
                }
                // The extra 3 dp at the start is the bar's.
                .padding(start = 15.dp, top = 12.dp, end = 12.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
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
            if (!answersHere(approval)) {
                Text(stringResource(R.string.approval_elsewhere), style = MaterialTheme.typography.bodySmall)
            } else {
                when (approval) {
                    is Approval.Exec -> Command(approval.request, store, launch)
                    is Approval.Mcp ->
                        ProposalBody(approval, { store.resolveMcp(approval.proposal, it) }, launch)
                    is Approval.Instructions ->
                        ProposalBody(approval, { store.resolveInstructions(approval.proposal, it) }, launch)
                    is Approval.Skill ->
                        ProposalBody(approval, { store.resolveSkill(approval.proposal, it) }, launch)
                }
            }
        }
    }
}

/** Where an answer to a card stands. */
internal class AnswerState internal constructor(
    private val launch: (suspend () -> Unit) -> Unit,
    private val report: (Problem) -> String,
) {
    var working by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    /** Sends an answer, unless one is already on its way. */
    fun answer(call: suspend () -> Problem?) {
        if (working) return
        working = true
        error = null
        launch {
            error = call()?.let(report)
            working = false
        }
    }
}

/** A card's answer state. A failure shows on the card and also goes to [notify], as the card may be gone. */
@Composable
internal fun rememberAnswer(launch: (suspend () -> Unit) -> Unit, notify: (String) -> Unit): AnswerState {
    val resources = LocalResources.current
    val start by rememberUpdatedState(launch)
    val report by rememberUpdatedState<(Problem) -> String> { problemWords(it).text(resources).also(notify) }
    return remember { AnswerState({ start(it) }, { report(it) }) }
}

/** A long toast, which stays up when the card or the screen is gone. */
@Composable
internal fun rememberToast(): (String) -> Unit {
    val context = LocalContext.current.applicationContext
    return remember(context) { { Toast.makeText(context, it, Toast.LENGTH_LONG).show() } }
}

@Composable
internal fun ApprovalError(text: String?) {
    text?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

@Composable
private fun Command(request: ExecApprovalRequest, store: ApprovalStore, launch: (suspend () -> Unit) -> Unit) {
    var expanded by remember(request.id) { mutableStateOf(false) }
    val state = rememberAnswer(launch, rememberToast())

    fun answer(decision: String) = state.answer { store.resolveExec(request, decision) }

    Text(
        request.command,
        fontFamily = FontFamily.Monospace,
        style = MaterialTheme.typography.bodySmall,
        color = LocalStemColors.current.codeInk,
        maxLines = if (expanded) Int.MAX_VALUE else 4,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .background(LocalStemColors.current.codeBg, MaterialTheme.shapes.extraSmall)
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
        val color = if (unsafe) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
        Row(
            Modifier.semantics(mergeDescendants = true) {},
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(if (unsafe) R.drawable.ic_alert else R.drawable.ic_help),
                if (unsafe) stringResource(R.string.warning) else null,
                Modifier.size(16.dp),
                tint = if (unsafe) MaterialTheme.colorScheme.tertiary else color,
            )
            Text(
                remember(it) { ReadableReply.preview(it) },
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
        }
    }
    ApprovalError(state.error)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { answer("allowOnce") }, enabled = !state.working) {
            Text(stringResource(R.string.approval_allow_once))
        }
        if (request.prefixes.isNotEmpty()) {
            OutlinedButton(onClick = { answer("alwaysAllow") }, enabled = !state.working) {
                Text(stringResource(R.string.approval_always_allow))
            }
        }
        OutlinedButton(onClick = { answer("deny") }, enabled = !state.working) {
            Text(stringResource(R.string.approval_deny), color = MaterialTheme.colorScheme.error)
        }
    }
}
