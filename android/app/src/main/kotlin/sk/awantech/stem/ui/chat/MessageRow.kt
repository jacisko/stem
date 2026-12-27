package sk.awantech.stem.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.chat.UserText
import sk.awantech.stem.core.mdx.MdxCopy
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.SourceRef
import sk.awantech.stem.ui.activityWords
import sk.awantech.stem.ui.components.RoundIconButton
import sk.awantech.stem.ui.mdx.ReplyContext
import sk.awantech.stem.ui.mdx.ReplyView
import sk.awantech.stem.ui.noticeWords
import sk.awantech.stem.ui.text
import java.net.URI

internal fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
}

/**
 * One message of the transcript; [context] is what a reply's components need of its chat.
 * [onParsed] runs when a reply is parsed and its height may change.
 */
@Composable
internal fun MessageRow(message: ChatMessage, context: ReplyContext, onParsed: () -> Unit) {
    when (message.role) {
        "user" -> UserMessage(message)
        "system" -> Row(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.extraSmall)
                .padding(10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val color = MaterialTheme.colorScheme.onSurfaceVariant
            Icon(painterResource(R.drawable.ic_info), null, Modifier.size(16.dp), tint = color)
            Text(
                message.notice?.let { noticeWords(it).text() } ?: message.content,
                style = MaterialTheme.typography.bodySmall,
                color = color,
            )
        }
        else -> AssistantMessage(message, context, onParsed)
    }
}

@Composable
private fun FileRow(name: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(painterResource(R.drawable.ic_paperclip), null, Modifier.size(16.dp))
        Text(name, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun UserMessage(message: ChatMessage) {
    // The server adds attached files' text and skip notes after what was typed.
    val shown = UserText.split(message.content)
    Column(
        Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val attached = message.attachments.orEmpty()
        attached.forEach { FileRow(it.name ?: stringResource(R.string.file_label)) }
        // Files other than images are named only in the appended text.
        val listed = attached.mapNotNull { it.name }.toSet()
        shown.names.filterNot { it in listed }.forEach { FileRow(it) }
        if (shown.text.isNotEmpty()) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                SelectionContainer {
                    Text(
                        shown.text,
                        modifier = Modifier
                            .fillMaxWidth(0.8f)
                            .wrapContentWidth(Alignment.End)
                            .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.large)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
        if (shown.skipped) {
            Text(
                stringResource(R.string.file_not_read),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (message.steered == true) {
            Text(stringResource(R.string.sent_while_working), style = MaterialTheme.typography.labelSmall)
        }
        if (message.sendFailed == true) {
            Text(
                stringResource(R.string.not_sent),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun AssistantMessage(message: ChatMessage, reply: ReplyContext, onParsed: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message.activity?.takeIf { it.isNotEmpty() }?.let { ActivityList(it) }
        if (message.content.isNotEmpty()) {
            val nodes = replyNodes(message.content, onParsed)
            // As written until the nodes are ready.
            SelectionContainer {
                if (nodes == null) Text(message.content, style = MaterialTheme.typography.bodyLarge) else ReplyView(nodes, reply)
            }
        }
        message.images.orEmpty().forEach {
            val loader = reply.images
            if (loader != null && reply.canShowGenerated) {
                key(it.id) { ReplyImage(ImageSource.Generated(it), loader, maxHeight = null, onOpen = null) }
            } else {
                val label = it.prompt?.let { prompt -> stringResource(R.string.generated_image, prompt) }
                Text(label ?: stringResource(R.string.image_label), style = MaterialTheme.typography.bodySmall)
            }
        }
        message.sources?.takeIf { it.isNotEmpty() }?.let { SourcesList(it) }
        if (message.content.isNotEmpty()) {
            RoundIconButton(
                R.drawable.ic_copy,
                stringResource(R.string.copy_reply),
                onClick = { copyText(context, MdxCopy.markdown(message.content)) },
            )
        }
    }
}

/** The steps of a settled turn, on one line until tapped. */
@Composable
private fun ActivityList(items: List<ActivityItem>) {
    var open by rememberSaveable { mutableStateOf(false) }
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val summary = items.singleOrNull()?.let { activityWords(it).text() }
            ?: pluralStringResource(R.plurals.activity_steps, items.size, items.size)
        val openState = stringResource(if (open) R.string.expanded else R.string.collapsed)
        Row(
            Modifier.clickable(role = Role.Button) { open = !open }.semantics { stateDescription = openState },
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_wrench), null, Modifier.size(16.dp), tint = color)
            Text(
                summary,
                style = style,
                color = color,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                // Leaves room for the icons behind a long summary.
                modifier = Modifier.weight(1f, fill = false),
            )
            if (items.any { it.status == "error" }) {
                Icon(
                    painterResource(R.drawable.ic_alert),
                    stringResource(R.string.warning),
                    Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
            val chevron = if (open) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down
            Icon(painterResource(chevron), null, Modifier.size(16.dp), tint = color)
        }
        if (open) {
            items.forEach {
                val (icon, label) = when (it.status) {
                    "error" -> R.drawable.ic_x to R.string.step_failed
                    "running" -> R.drawable.ic_loader to R.string.step_running
                    else -> R.drawable.ic_check to R.string.step_done
                }
                val stepColor = if (it.status == "error") MaterialTheme.colorScheme.error else color
                Row(
                    Modifier.semantics(mergeDescendants = true) {},
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(icon), stringResource(label), Modifier.size(16.dp), tint = stepColor)
                    Text(
                        activityWords(it).text(),
                        style = style,
                        color = stepColor,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/** The web pages a reply drew on: the site without "www." and the page title. */
@Composable
private fun SourcesList(sources: List<SourceRef>) {
    val linkStyles = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary))
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.sources), style = MaterialTheme.typography.labelMedium)
        sources.take(8).forEach { source ->
            val site = runCatching { URI(source.url).host }.getOrNull()?.removePrefix("www.") ?: source.url
            val title = source.title?.trim()?.takeIf { it.isNotEmpty() } ?: source.url
            val text = AnnotatedString.Builder().apply {
                withLink(LinkAnnotation.Url(source.url, linkStyles)) { append("$site · $title") }
            }.toAnnotatedString()
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .widthIn(max = 480.dp)
                    .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.extraSmall)
                    .padding(10.dp),
            )
        }
    }
}
