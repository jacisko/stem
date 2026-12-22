package sk.awantech.stem.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.mdx.MdxCopy
import sk.awantech.stem.core.wire.ActivityItem
import sk.awantech.stem.core.wire.ChatMessage
import sk.awantech.stem.core.wire.SourceRef
import sk.awantech.stem.ui.activityWords
import sk.awantech.stem.ui.markdown.MarkdownView
import sk.awantech.stem.ui.noticeWords
import sk.awantech.stem.ui.text
import java.net.URI

internal fun copyText(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))
}

/**
 * One message of the transcript; [format] is the chat's, "md" or "mdx".
 * [onParsed] runs when a reply's blocks are ready and its height may change.
 */
@Composable
internal fun MessageRow(message: ChatMessage, format: String?, onParsed: () -> Unit) {
    when (message.role) {
        "user" -> UserMessage(message)
        "system" -> Text(
            "ⓘ ${message.notice?.let { noticeWords(it).text() } ?: message.content}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                .padding(10.dp),
        )
        else -> AssistantMessage(message, format, onParsed)
    }
}

@Composable
private fun UserMessage(message: ChatMessage) {
    Column(
        Modifier.fillMaxWidth().padding(start = 40.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        message.attachments.orEmpty().forEach {
            Text("📎 ${it.name ?: stringResource(R.string.file_label)}", style = MaterialTheme.typography.bodySmall)
        }
        if (message.content.isNotEmpty()) {
            SelectionContainer {
                Text(
                    message.content,
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.primaryContainer, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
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
private fun AssistantMessage(message: ChatMessage, format: String?, onParsed: () -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        message.activity?.takeIf { it.isNotEmpty() }?.let { ActivityList(it) }
        if (message.content.isNotEmpty()) {
            val blocks = replyBlocks(message.content, format, onParsed)
            // As written until the blocks are ready.
            SelectionContainer {
                if (blocks == null) Text(message.content, style = MaterialTheme.typography.bodyLarge) else MarkdownView(blocks)
            }
        }
        message.images.orEmpty().forEach {
            val label = it.prompt?.let { prompt -> stringResource(R.string.generated_image, prompt) }
            Text(label ?: stringResource(R.string.image_label), style = MaterialTheme.typography.bodySmall)
        }
        message.sources?.takeIf { it.isNotEmpty() }?.let { SourcesList(it) }
        if (message.content.isNotEmpty()) {
            TextButton(onClick = { copyText(context, MdxCopy.markdown(message.content)) }) {
                Text(stringResource(R.string.copy), style = MaterialTheme.typography.labelMedium)
            }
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
        val failed = if (items.any { it.status == "error" }) " ⚠" else ""
        Text(
            "🔧 $summary$failed ${if (open) "▴" else "▾"}",
            style = style,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.clickable { open = !open },
        )
        if (open) {
            items.forEach {
                val mark = when (it.status) {
                    "error" -> "✕"
                    "running" -> "◌"
                    else -> "✓"
                }
                Text(
                    "$mark ${activityWords(it).text()}",
                    style = style,
                    color = if (it.status == "error") MaterialTheme.colorScheme.error else color,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The web pages a reply drew on: the site without "www." and the page title. */
@Composable
private fun SourcesList(sources: List<SourceRef>) {
    val linkStyles = TextLinkStyles()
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
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                    .padding(10.dp),
            )
        }
    }
}
