package sk.awantech.stem.ui.mdx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sk.awantech.stem.R
import sk.awantech.stem.core.mdx.ComponentSpec
import sk.awantech.stem.core.mdx.MdxStat
import sk.awantech.stem.ui.theme.LocalStemColors

// DataTable, Stats and Compare: the components that carry their content as JSON data, parsed in
// core. While one streams, it shows the rows complete so far.

/** Digits of one width, so that numbers in a column line up. */
internal fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = "tnum")

@Composable
internal fun MdxDataTable(spec: ComponentSpec.DataTable) {
    val table = spec.table
    if (table == null) {
        if (spec.closed) MdxNote(stringResource(R.string.table_unreadable))
        else MdxNote(stringResource(R.string.table_loading), busy = true)
        return
    }
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        spec.caption?.takeIf { it.isNotEmpty() }?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        TableGrid(
            header = table.columns,
            rows = table.rows.map { row -> table.columns.map { row[it]?.text ?: "" } },
            columnSpacing = 16.dp,
            maxCellWidth = 240.dp,
        )
    }
}

/**
 * A table that scrolls sideways: each column as wide as its widest cell up to [maxCellWidth], where
 * longer cells wrap, and each row as tall as its tallest cell. [endAligned] columns hold numbers.
 */
@Composable
internal fun TableGrid(
    header: List<String>,
    rows: List<List<String>>,
    columnSpacing: Dp,
    maxCellWidth: Dp = Dp.Infinity,
    endAligned: (Int) -> Boolean = { false },
) {
    val columns = header.size
    val headStyle = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold)
    val cellStyle = MaterialTheme.typography.bodySmall.tabular()
    val line = MaterialTheme.colorScheme.outlineVariant
    Layout(
        content = {
            (listOf(header) + rows).forEachIndexed { r, row ->
                repeat(columns) { c ->
                    Text(
                        row.getOrElse(c) { "" },
                        style = if (r == 0) headStyle else cellStyle,
                        textAlign = if (endAligned(c)) TextAlign.End else TextAlign.Start,
                    )
                }
            }
            Box(Modifier.background(line))
        },
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) { measurables, _ ->
        val cells = measurables.dropLast(1)
        val cap = if (maxCellWidth == Dp.Infinity) Int.MAX_VALUE else maxCellWidth.roundToPx()
        val widths = IntArray(columns) { c ->
            cells.indices.filter { it % columns == c }.maxOfOrNull { minOf(cells[it].maxIntrinsicWidth(Int.MAX_VALUE), cap) } ?: 0
        }
        val placeables = cells.mapIndexed { i, m -> m.measure(Constraints.fixedWidth(widths[i % columns])) }
        val gap = columnSpacing.roundToPx()
        val rowGap = 6.dp.roundToPx()
        val lineHeight = maxOf(1, 0.5.dp.roundToPx())
        val width = widths.sum() + gap * (columns - 1).coerceAtLeast(0)
        val heights = placeables.chunked(columns.coerceAtLeast(1)).map { row -> row.maxOf { it.height } }
        val divider = measurables.last().measure(Constraints.fixed(width, lineHeight))
        // The header, the line under it with a gap on each side, then the rows.
        val height = heights.sum() + rowGap * heights.size + lineHeight
        layout(width, height) {
            var y = 0
            heights.forEachIndexed { r, h ->
                var x = 0
                repeat(columns) { c ->
                    placeables[r * columns + c].place(x, y)
                    x += widths[c] + gap
                }
                y += h + rowGap
                if (r == 0) {
                    divider.place(0, y - rowGap / 2)
                    y += lineHeight
                }
            }
        }
    }
}

@Composable
internal fun MdxStats(spec: ComponentSpec.Stats) {
    val stats = spec.stats
    if (stats == null) {
        if (spec.closed) MdxNote(stringResource(R.string.stats_unreadable))
        else MdxNote(stringResource(R.string.stats_loading), busy = true)
        return
    }
    // Two to a row; tiles in a row share its height.
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        stats.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StatTile(pair[0], Modifier.weight(1f))
                if (pair.size > 1) StatTile(pair[1], Modifier.weight(1f)) else Spacer(Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun StatTile(stat: MdxStat, modifier: Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier
            .fillMaxHeight()
            .background(MaterialTheme.colorScheme.surfaceContainer, MaterialTheme.shapes.small)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(stat.label, style = MaterialTheme.typography.labelMedium, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        val valueStyle = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.SemiBold).tabular()
        Text(
            stat.value,
            style = valueStyle,
            maxLines = 1,
            autoSize = TextAutoSize.StepBased(minFontSize = valueStyle.fontSize * 0.6f, maxFontSize = valueStyle.fontSize),
        )
        stat.change?.let { change ->
            val arrow = when (change.dir) {
                MdxStat.Dir.UP -> "▲"
                MdxStat.Dir.DOWN -> "▼"
                MdxStat.Dir.FLAT -> "■"
            }
            val spoken = when (change.good) {
                null -> change.text
                true -> stringResource(R.string.stats_better, change.text)
                false -> stringResource(R.string.stats_worse, change.text)
            }
            Text(
                "$arrow ${change.text}",
                style = MaterialTheme.typography.labelMedium.tabular(),
                color = when (change.good) {
                    null -> muted
                    true -> LocalStemColors.current.success
                    false -> MaterialTheme.colorScheme.error
                },
                modifier = Modifier.semantics { contentDescription = spoken },
            )
        }
        if (stat.trend.size >= 2) Sparkline(stat.trend, Modifier.fillMaxWidth().height(24.dp))
    }
}

@Composable
internal fun MdxCompare(spec: ComponentSpec.Compare) {
    val options = spec.options
    if (options == null) {
        if (spec.closed) MdxNote(stringResource(R.string.compare_unreadable))
        else MdxNote(stringResource(R.string.compare_loading), busy = true)
        return
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { CompareCard(it) }
    }
}

@Composable
private fun CompareCard(option: ComponentSpec.CompareOption) {
    val shape = MaterialTheme.shapes.small
    val accent = MaterialTheme.colorScheme.primary
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, shape)
            .then(if (option.recommended) Modifier.border(1.5.dp, accent, shape) else Modifier)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(option.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (option.recommended) {
                Text(
                    stringResource(R.string.compare_recommended),
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.background(accent, CircleShape).padding(horizontal = 8.dp, vertical = 3.dp),
                )
            }
        }
        if (option.summary.isNotEmpty()) {
            Text(option.summary, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        option.pros.forEach { Mark("+", stringResource(R.string.compare_pro), it, LocalStemColors.current.success) }
        option.cons.forEach { Mark("−", stringResource(R.string.compare_con), it, MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun Mark(sign: String, spoken: String, text: String, color: Color) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            sign,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
            color = color,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(12.dp).semantics { contentDescription = spoken },
        )
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
