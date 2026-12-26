package sk.awantech.stem.ui.mdx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sk.awantech.stem.core.image.ImageLoader
import sk.awantech.stem.core.markdown.MdBlock
import sk.awantech.stem.core.mdx.ComponentSpec
import sk.awantech.stem.core.mdx.FormInMessage
import sk.awantech.stem.core.mdx.ReplyNode
import sk.awantech.stem.ui.chat.ImageSource
import sk.awantech.stem.ui.chat.ReplyImage
import sk.awantech.stem.ui.markdown.MarkdownView

private val MaxRemoteHeight = 480.dp

/** What a reply's components need of the chat around them. */
data class ReplyContext(
    val threadId: String?,
    /** The reply ends its settled chat. */
    val isLatest: Boolean,
    val busy: Boolean,
    /** Sends a component's text as a message; the turn id, or null if nothing was sent. */
    val onSend: (String) -> String? = { null },
    /** Where the reply's forms keep their answers; without it, or [messageKey], a form shows as text. */
    val formDrafts: LiveFormDrafts? = null,
    /** The reply's turn id, or its id: with [threadId], what its forms' drafts are kept under. */
    val messageKey: String? = null,
    /** A form field's Ask, with the field's label. */
    val onAsk: (String) -> Unit = {},
    /** The draft key of the form the answer bar has just revealed. */
    val flashed: String? = null,
    /** A form has been drawn, with its draft key: one in a closed section or another tab joins the answer bar then. */
    val onFormShown: (String) -> Unit = {},
    /** False where nothing may be sent, as in an approval card: a quiz shows no Send button. */
    val canSend: Boolean = true,
    /** Fetches the reply's pictures; without it they show as text or links. */
    val images: ImageLoader? = null,
    /** The server makes pictures that can be fetched. */
    val canShowGenerated: Boolean = false,
    /** The server fetches web pictures for the phone. */
    val canShowRemote: Boolean = false,
) {
    fun form(spec: ComponentSpec.Form): FormInMessage? =
        if (threadId != null && messageKey != null) FormInMessage(threadId, messageKey, spec) else null
}

/** A reply: runs of Markdown and, between them, its components. */
@Composable
fun ReplyView(nodes: List<ReplyNode>, context: ReplyContext, spacing: Dp = 10.dp) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(spacing)) {
        nodes.forEach {
            when (it) {
                is ReplyNode.Markdown -> ReplyMarkdown(it.blocks, context)
                // Keyed by place, so a component keeps its saved state when one before it appears.
                is ReplyNode.Component -> key(it.spec.path) { Component(it, context) }
            }
        }
    }
}

@Composable
private fun Component(node: ReplyNode.Component, context: ReplyContext) {
    when (val spec = node.spec) {
        is ComponentSpec.Children -> ReplyView(spec.children, context)
        is ComponentSpec.Callout -> MdxCallout(spec, context)
        is ComponentSpec.Steps -> MdxSteps(spec, context)
        is ComponentSpec.Tabs -> MdxTabs(spec, context)
        is ComponentSpec.Collapsible -> MdxCollapsible(spec, context)
        is ComponentSpec.Chart -> MdxChart(spec)
        is ComponentSpec.DataTable -> MdxDataTable(spec)
        is ComponentSpec.Stats -> MdxStats(spec)
        is ComponentSpec.Compare -> MdxCompare(spec)
        is ComponentSpec.FactChange -> Readable(node, context)
        // What is tapped or dragged is no part of a selection of the reply's text.
        is ComponentSpec.Diagram -> DisableSelection { MdxDiagram(spec, isSystemInDarkTheme()) }
        is ComponentSpec.Quiz -> DisableSelection { MdxQuiz(spec, context) }
        is ComponentSpec.Form -> DisableSelection {
            val form = context.form(spec)
            val drafts = context.formDrafts
            if (form != null && drafts != null) MdxForm(form, drafts, context) else Readable(node, context)
        }
        is ComponentSpec.Replies -> DisableSelection { MdxReplies(spec, context) }
    }
}

@Composable
private fun Readable(node: ReplyNode.Component, context: ReplyContext) {
    // An empty column would still take the space between two nodes.
    if (node.readable.isNotEmpty()) ReplyMarkdown(node.readable, context)
}

@Composable
private fun ReplyMarkdown(blocks: List<MdBlock>, context: ReplyContext) {
    val loader = context.images
    val threadId = context.threadId
    // A reply still being written would ask for half-typed addresses.
    val settled = !(context.busy && context.isLatest)
    if (loader == null || threadId == null || !context.canShowRemote || !settled) {
        MarkdownView(blocks)
        return
    }
    val uriHandler = LocalUriHandler.current
    MarkdownView(blocks) { alt, url ->
        ReplyImage(ImageSource.Remote(threadId, url, alt), loader, MaxRemoteHeight) { uriHandler.openUri(it) }
    }
}

/** A component's card; [highlight] is drawn over its edge. */
@Composable
internal fun Modifier.card(highlight: Color = Color.Transparent): Modifier {
    val shape = MaterialTheme.shapes.medium
    return fillMaxWidth()
        .background(MaterialTheme.colorScheme.surfaceContainer, shape)
        .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        .border(2.dp, highlight, shape)
        .padding(14.dp)
}

/** A short line in place of a component: why it cannot be drawn, or, while [busy], that it is on its way. */
@Composable
internal fun MdxNote(text: String, busy: Boolean = false) {
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.small)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(14.dp), color = color, strokeWidth = 2.dp)
        Text(text, style = MaterialTheme.typography.bodySmall, color = color)
    }
}
