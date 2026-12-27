package sk.awantech.stem.ui.mdx

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.mdx.ComponentSpec
import sk.awantech.stem.core.mdx.FormDraft
import sk.awantech.stem.core.mdx.FormInMessage
import sk.awantech.stem.core.mdx.MdxSubmission
import sk.awantech.stem.ui.theme.LocalStemColors

// Quiz, Form and Replies: the components that answer back. Each sends a plain user message
// through ReplyContext.onSend, only from a tap, in the wording of MdxSubmission.

/** A quiz's picks, choice index by question index, kept as flat pairs. */
private val PicksSaver = listSaver<Map<Int, Int>, Int>(
    save = { picks -> picks.flatMap { listOf(it.key, it.value) } },
    restore = { flat -> flat.chunked(2).associate { it[0] to it[1] } },
)

@Composable
internal fun MdxQuiz(spec: ComponentSpec.Quiz, context: ReplyContext) {
    val questions = spec.questions
    // Saved with the row, so that scrolling away and back cannot send the quiz twice.
    var picks by rememberSaveable(stateSaver = PicksSaver) { mutableStateOf(emptyMap<Int, Int>()) }
    var checked by rememberSaveable { mutableStateOf(false) }
    var sent by rememberSaveable { mutableStateOf(false) }

    fun picked(qi: Int): String? = picks[qi]?.let { questions[qi].choices.getOrNull(it) }
    val score = questions.indices.count { qi ->
        picked(qi)?.let { MdxSubmission.isRight(it, questions[qi].answer.orEmpty()) } == true
    }

    fun send() {
        if (context.busy || sent) return
        val chosen = questions.indices.mapNotNull { qi -> picked(qi)?.let { qi to it } }.toMap()
        // Locked once the send has started; a refusal then shows as the send's notice.
        if (context.onSend(MdxSubmission.quizResult(spec.topic, questions, chosen)) != null) sent = true
    }

    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        spec.topic?.takeIf { it.isNotEmpty() }?.let { topic ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(painterResource(R.drawable.ic_check_check), null, Modifier.size(16.dp))
                Text(topic, style = MaterialTheme.typography.titleSmall)
            }
        }
        questions.forEachIndexed { qi, q ->
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(q.prompt ?: stringResource(R.string.quiz_question, qi + 1), style = MaterialTheme.typography.titleSmall)
                q.choices.forEachIndexed { ci, choice ->
                    QuizChoice(
                        text = choice,
                        picked = picks[qi] == ci,
                        right = checked && MdxSubmission.isRight(choice, q.answer.orEmpty()),
                        checked = checked,
                    ) { picks = picks + (qi to ci) }
                }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!checked) {
                Button(onClick = { checked = true }, enabled = questions.indices.all { it in picks }) {
                    Text(stringResource(R.string.quiz_check))
                }
            } else {
                Text(stringResource(R.string.quiz_score, score, questions.size), style = MaterialTheme.typography.titleSmall)
                if (context.canSend) {
                    OutlinedButton(onClick = ::send, enabled = !context.busy && !sent) {
                        Text(stringResource(if (sent) R.string.quiz_sent else R.string.quiz_send))
                    }
                }
            }
        }
    }
}

@Composable
private fun QuizChoice(text: String, picked: Boolean, right: Boolean, checked: Boolean, onPick: () -> Unit) {
    val wrongPick = checked && picked && !right
    val colors = MaterialTheme.colorScheme
    val tint: Color? = when {
        right -> LocalStemColors.current.success
        wrongPick -> colors.error
        picked -> colors.primary
        else -> null
    }
    val shape = MaterialTheme.shapes.small
    Row(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(tint?.copy(alpha = 0.14f) ?: colors.surface, shape)
            .border(if (tint == null) 0.5.dp else 1.2.dp, tint ?: colors.outlineVariant, shape)
            .selectable(selected = picked, enabled = !checked, role = Role.RadioButton, onClick = onPick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(text, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (right) {
            Icon(painterResource(R.drawable.ic_check), stringResource(R.string.quiz_right), Modifier.size(16.dp), tint = tint!!)
        } else if (wrongPick) {
            Icon(painterResource(R.drawable.ic_x), stringResource(R.string.quiz_wrong), Modifier.size(16.dp), tint = tint!!)
        }
    }
}

/**
 * A form's fields, answered here and sent from the answer bar. Picks are written at once; typed
 * text once typing pauses or the field loses focus.
 */
@Composable
internal fun MdxForm(form: FormInMessage, drafts: LiveFormDrafts, context: ReplyContext) {
    val key = form.draftKey
    val spec = form.spec
    val draft = drafts.load(key) ?: FormDraft()
    val locked = draft.sent
    // The answer bar's reveal outlines the form for a moment.
    val flash by animateFloatAsState(if (context.flashed == key) 1f else 0f, tween(400))
    LaunchedEffect(key) { context.onFormShown(key) }

    Column(
        Modifier.alpha(if (locked) 0.75f else 1f).card(MaterialTheme.colorScheme.primary.copy(alpha = flash)),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        spec.prompt?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        spec.fields.forEach { field ->
            key(field.key) { FormFieldView(field, key, drafts, locked, context.onAsk) }
        }
        if (locked) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                Icon(painterResource(R.drawable.ic_check), null, Modifier.size(14.dp), tint = color)
                Text(stringResource(R.string.form_sent), style = MaterialTheme.typography.bodySmall, color = color)
            }
        } else {
            Text(
                stringResource(R.string.form_footer, draft.answered(spec.fields), spec.fields.size),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun FormFieldView(
    field: ComponentSpec.FormField,
    key: String,
    drafts: LiveFormDrafts,
    locked: Boolean,
    onAsk: (String) -> Unit,
) {
    fun current() = drafts.load(key) ?: FormDraft()
    val draft = current()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(field.label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            if (!locked) AskButton { onAsk(field.label) }
        }
        field.hint?.takeIf { it.isNotEmpty() }?.let { hint ->
            Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        // Typed text leaves the field at once when it loses focus, so it is not lost to a pause cut short.
        val settle = Modifier.fillMaxWidth().onFocusChanged { if (!it.isFocused) drafts.flush() }
        if (field.kind == ComponentSpec.FieldKind.CHOICE) {
            val picked = draft.values[field.key].orEmpty()
            var focusOther by remember { mutableStateOf(false) }
            val options = field.options + if (field.other) listOf(FormDraft.OTHER) else emptyList()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { option ->
                    FilterChip(
                        selected = option in picked,
                        onClick = {
                            val d = current()
                            val now = d.values[field.key].orEmpty()
                            val next = when {
                                field.multiple -> if (option in now) now - option else now + option
                                now == listOf(option) -> emptyList()
                                else -> listOf(option)
                            }
                            drafts.save(key, d.copy(values = d.values + (field.key to next)))
                            if (option == FormDraft.OTHER && option !in now) focusOther = true
                        },
                        label = { Text(if (option == FormDraft.OTHER) stringResource(R.string.form_other) else option) },
                        enabled = !locked,
                    )
                }
            }
            if (field.other && FormDraft.OTHER in picked) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(focusOther) {
                    if (!focusOther) return@LaunchedEffect
                    focus.requestFocus()
                    focusOther = false
                }
                OutlinedTextField(
                    value = draft.others[field.key].orEmpty(),
                    onValueChange = { text ->
                        val d = current()
                        drafts.type(key, d.copy(others = d.others + (field.key to text)))
                    },
                    placeholder = { Text(stringResource(R.string.form_your_answer)) },
                    singleLine = true,
                    enabled = !locked,
                    modifier = settle.focusRequester(focus),
                )
            }
        } else {
            val long = field.kind == ComponentSpec.FieldKind.TEXTAREA
            OutlinedTextField(
                value = draft.values[field.key]?.firstOrNull().orEmpty(),
                onValueChange = { text ->
                    val d = current()
                    drafts.type(key, d.copy(values = d.values + (field.key to listOf(text))))
                },
                placeholder = field.placeholder?.let { { Text(it) } },
                singleLine = !long,
                minLines = if (long) 3 else 1,
                maxLines = if (long) 8 else 1,
                keyboardOptions = if (field.kind == ComponentSpec.FieldKind.NUMBER) {
                    KeyboardOptions(keyboardType = KeyboardType.Decimal)
                } else {
                    KeyboardOptions.Default
                },
                enabled = !locked,
                modifier = settle,
            )
        }
    }
}

@Composable
private fun AskButton(onClick: () -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    Row(
        Modifier
            .clip(MaterialTheme.shapes.small)
            .clickable(onClickLabel = stringResource(R.string.form_ask_hint), role = Role.Button, onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_help), null, Modifier.size(14.dp), tint = color)
        Text(stringResource(R.string.form_ask), style = MaterialTheme.typography.labelMedium, color = color)
    }
}

/** Suggested follow-ups: only on the newest settled reply of a chat, once they are all written. */
@Composable
internal fun MdxReplies(spec: ComponentSpec.Replies, context: ReplyContext) {
    if (!spec.closed || !context.isLatest || spec.texts.isEmpty()) return
    fun send(text: String) {
        if (context.busy) return
        // A reply button does not lock: the buttons go once the next reply runs.
        val _ = context.onSend(text)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        spec.texts.forEach { text ->
            SuggestionChip(
                onClick = { send(text) },
                label = { Text(text) },
                enabled = !context.busy,
                border = BorderStroke(0.8.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
            )
        }
    }
}
