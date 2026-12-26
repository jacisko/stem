package sk.awantech.stem.ui.mdx

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.FormDraftStore
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.mdx.FormInMessage
import sk.awantech.stem.core.mdx.MdxSubmission

/**
 * The bar above the composer while [form] waits for answers: it counts them and holds the form's one
 * Send button, so the composer stays free for asking about a question. [onSend] gives the turn id,
 * or null when nothing was sent; only then is the form marked sent. [onReveal] shows the form.
 */
@Composable
fun MdxAnswerBar(
    form: FormInMessage?,
    drafts: FormDraftStore,
    busy: Boolean,
    onSend: (String) -> String?,
    onReveal: () -> Unit,
) {
    if (form == null) return
    val fields = form.spec.fields
    val total = fields.size
    val answered = (drafts.load(form.draftKey) ?: FormDraft()).answered(fields)
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.form_answers)

    fun send() {
        val draft = drafts.load(form.draftKey) ?: FormDraft()
        if (busy || draft.sent || draft.answered(fields) == 0) return
        if (onSend(MdxSubmission.formAnswers(form.spec.prompt, fields, draft)) != null) {
            drafts.save(form.draftKey, draft.copy(sent = true))
        }
    }

    Row(
        Modifier
            .fillMaxWidth()
            .background(colors.surfaceContainer)
            .semantics { contentDescription = label }
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            repeat(total) { i ->
                Box(Modifier.size(6.dp).background(if (i < answered) colors.primary else colors.outlineVariant, CircleShape))
            }
        }
        Text(
            stringResource(R.string.form_answered, answered, total),
            style = MaterialTheme.typography.bodySmall,
            color = colors.onSurfaceVariant,
        )
        IconButton(onClick = onReveal) {
            Icon(painterResource(R.drawable.ic_chevron_up), stringResource(R.string.form_reveal), Modifier.size(16.dp))
        }
        Spacer(Modifier.weight(1f))
        Button(
            onClick = ::send,
            enabled = answered > 0 && !busy,
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        ) {
            Text(
                if (answered == 0 || answered == total) {
                    stringResource(R.string.form_send_all)
                } else {
                    pluralStringResource(R.plurals.form_send_some, answered, answered)
                },
            )
        }
    }
}
