package sk.awantech.stem.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import sk.awantech.stem.R
import sk.awantech.stem.core.markdown.MdBlock
import sk.awantech.stem.ui.chat.copyText
import java.net.URI

private val TableColumn = 140.dp

/** The blocks of a reply. Links go through the screen's `LocalUriHandler`. */
@Composable
fun MarkdownView(blocks: List<MdBlock>) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEach { Block(it) }
    }
}

@Composable
private fun Inline(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    Text(remember(text, codeBackground) { annotate(text, codeBackground) }, modifier, style = style)
}

@Composable
private fun Block(block: MdBlock) {
    when (block) {
        is MdBlock.Heading -> Inline(
            block.text,
            style = when (block.level) {
                1 -> MaterialTheme.typography.titleLarge
                2 -> MaterialTheme.typography.titleMedium
                else -> MaterialTheme.typography.titleSmall
            }.copy(fontWeight = FontWeight.Bold),
        )
        is MdBlock.Paragraph -> Inline(block.text)
        is MdBlock.Code -> CodeBlock(block.lang, block.text)
        is MdBlock.Quote -> {
            val bar = MaterialTheme.colorScheme.outlineVariant
            Column(
                Modifier
                    .drawBehind { drawRect(bar, size = Size(3.dp.toPx(), size.height)) }
                    .padding(start = 13.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                block.blocks.forEach { Block(it) }
            }
        }
        is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            block.items.forEachIndexed { i, item ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (block.ordered) "${block.start + i}." else "•",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    MarkdownView(item)
                }
            }
        }
        is MdBlock.Table -> Table(block)
        MdBlock.Rule -> HorizontalDivider()
        is MdBlock.Image -> ImageLink(block.alt, block.url)
        is MdBlock.Component -> if (block.text.isNotEmpty()) Inline(block.text)
    }
}

@Composable
private fun CodeBlock(lang: String, text: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp)),
    ) {
        DisableSelection {
            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    lang.ifEmpty { stringResource(R.string.code_label) },
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    copyText(context, text)
                    copied = true
                }) { Text(stringResource(if (copied) R.string.copied else R.string.copy)) }
            }
        }
        Text(
            text,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            softWrap = false,
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
        )
    }
}

/** Columns of one width, so that a cell that wraps keeps its row aligned. */
@Composable
private fun Table(table: MdBlock.Table) {
    val columns = table.header.size
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        Row {
            table.header.forEach {
                Inline(
                    it,
                    Modifier.width(TableColumn).padding(6.dp),
                    MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                )
            }
        }
        HorizontalDivider(Modifier.width(TableColumn * columns))
        table.rows.forEach { row ->
            Row {
                repeat(columns) {
                    Inline(
                        row.getOrElse(it) { "" },
                        Modifier.width(TableColumn).padding(6.dp),
                        MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}

/** A picture in a reply is not fetched: it shows as a link with its description. */
@Composable
private fun ImageLink(alt: String, url: String) {
    val description = alt.ifEmpty { stringResource(R.string.image_label) }
    val web = linkTarget(url) == LinkTarget.External && url.startsWith("http", ignoreCase = true)
    val text = if (web) {
        val host = runCatching { URI(url).host }.getOrNull()
        buildAnnotatedString {
            val styles = TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline))
            withLink(LinkAnnotation.Url(url, styles)) {
                append("🖼 $description")
                if (host != null) append(" · $host")
            }
        }
    } else {
        AnnotatedString(description)
    }
    Text(text, style = MaterialTheme.typography.bodyMedium)
}
