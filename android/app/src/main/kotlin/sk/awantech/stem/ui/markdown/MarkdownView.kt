package sk.awantech.stem.ui.markdown

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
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
import sk.awantech.stem.ui.components.RoundIconButton
import sk.awantech.stem.ui.theme.LocalStemColors
import java.net.URI

private val TableColumn = 140.dp

/**
 * The blocks of a reply. Links go through the screen's `LocalUriHandler`. [image] draws a
 * picture from its description and address; without it a picture shows as a link.
 */
@Composable
fun MarkdownView(blocks: List<MdBlock>, image: (@Composable (alt: String, url: String) -> Unit)? = null) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        blocks.forEach { Block(it, image) }
    }
}

@Composable
internal fun Inline(text: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.bodyLarge) {
    val codeBackground = MaterialTheme.colorScheme.surfaceVariant
    val linkColour = MaterialTheme.colorScheme.primary
    val annotated = remember(text, linkColour, codeBackground) { annotate(text, linkColour, codeBackground) }
    Text(annotated, modifier, style = style)
}

@Composable
private fun Block(block: MdBlock, image: (@Composable (String, String) -> Unit)?) {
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
                block.blocks.forEach { Block(it, image) }
            }
        }
        is MdBlock.ListBlock -> Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            block.items.forEachIndexed { i, item ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (block.ordered) "${block.start + i}." else "•",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    MarkdownView(item, image)
                }
            }
        }
        is MdBlock.Table -> Table(block)
        MdBlock.Rule -> HorizontalDivider()
        is MdBlock.Image -> if (image == null) ImageLink(block.alt, block.url) else image(block.alt, block.url)
    }
}

@Composable
internal fun CodeBlock(lang: String, text: String) {
    val context = LocalContext.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1500)
            copied = false
        }
    }
    val colors = LocalStemColors.current
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.codeBg, MaterialTheme.shapes.small),
    ) {
        DisableSelection {
            Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    lang.ifEmpty { stringResource(R.string.code_label) },
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.codeInk,
                    modifier = Modifier.weight(1f),
                )
                RoundIconButton(
                    icon = if (copied) R.drawable.ic_check else R.drawable.ic_copy,
                    contentDescription = stringResource(if (copied) R.string.copied else R.string.copy),
                    onClick = {
                        copyText(context, text)
                        copied = true
                    },
                    tint = colors.codeInk,
                )
            }
        }
        Text(
            text,
            fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.bodySmall,
            color = colors.codeInk,
            softWrap = false,
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 10.dp, end = 10.dp, bottom = 10.dp),
        )
    }
}

/** Columns of one width, so that a cell that wraps keeps its row aligned. */
@Composable
private fun Table(table: MdBlock.Table) {
    val columns = table.header.size
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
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
}

/** A picture that is not drawn: a link with its description. */
@Composable
internal fun ImageLink(alt: String, url: String) {
    val description = alt.ifEmpty { stringResource(R.string.image_label) }
    val web = linkTarget(url) == LinkTarget.External && url.startsWith("http", ignoreCase = true)
    if (!web) {
        Text(description, style = MaterialTheme.typography.bodyMedium)
        return
    }
    val host = runCatching { URI(url).host }.getOrNull()
    val linkColour = MaterialTheme.colorScheme.primary
    val text = buildAnnotatedString {
        val styles = TextLinkStyles(SpanStyle(color = linkColour, textDecoration = TextDecoration.Underline))
        withLink(LinkAnnotation.Url(url, styles)) {
            append(description)
            if (host != null) append(" · $host")
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_image), null, Modifier.size(16.dp), tint = linkColour)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
