package sk.awantech.stem.ui.mdx

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.patrykandpatrick.vico.compose.cartesian.CartesianChartHost
import com.patrykandpatrick.vico.compose.cartesian.CartesianDrawingContext
import com.patrykandpatrick.vico.compose.cartesian.Zoom
import com.patrykandpatrick.vico.compose.cartesian.axis.HorizontalAxis
import com.patrykandpatrick.vico.compose.cartesian.axis.VerticalAxis
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianChartModel
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianLayerRangeProvider
import com.patrykandpatrick.vico.compose.cartesian.data.CartesianValueFormatter
import com.patrykandpatrick.vico.compose.cartesian.data.ColumnCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.data.LineCartesianLayerModel
import com.patrykandpatrick.vico.compose.cartesian.layer.ColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.LineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberColumnCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.layer.rememberLineCartesianLayer
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarker
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerController
import com.patrykandpatrick.vico.compose.cartesian.marker.CartesianMarkerVisibilityListener
import com.patrykandpatrick.vico.compose.cartesian.rememberCartesianChart
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoScrollState
import com.patrykandpatrick.vico.compose.cartesian.rememberVicoZoomState
import com.patrykandpatrick.vico.compose.common.Fill
import com.patrykandpatrick.vico.compose.common.MeasuringContext
import com.patrykandpatrick.vico.compose.common.ProvideVicoTheme
import com.patrykandpatrick.vico.compose.common.component.LineComponent
import com.patrykandpatrick.vico.compose.common.component.ShapeComponent
import com.patrykandpatrick.vico.compose.common.component.rememberTextComponent
import com.patrykandpatrick.vico.compose.common.data.ExtraStore
import com.patrykandpatrick.vico.compose.m3.common.rememberM3VicoTheme
import com.patrykandpatrick.vico.compose.pie.PieChart
import com.patrykandpatrick.vico.compose.pie.PieChartHost
import com.patrykandpatrick.vico.compose.pie.PieSize
import com.patrykandpatrick.vico.compose.pie.data.PieChartModel
import com.patrykandpatrick.vico.compose.pie.rememberPieChart
import sk.awantech.stem.R
import sk.awantech.stem.core.mdx.ComponentSpec
import sk.awantech.stem.core.mdx.MdxChartData
import sk.awantech.stem.core.mdx.MdxChartKind
import sk.awantech.stem.core.mdx.MdxFormat
import sk.awantech.stem.core.mdx.MdxPoint
import sk.awantech.stem.core.mdx.MdxTicks
import sk.awantech.stem.ui.theme.ChartBarShape
import sk.awantech.stem.ui.theme.LocalStemColors
import sk.awantech.stem.ui.theme.SwatchShape
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

// <Chart>: the iPhone's Swift Charts chart drawn with Vico. Data rules, kinds, series limits and
// the donut's fold come from core (MdxChartData); colours are the desktop's series palette.

/** The drawing area of a line, area, bar, stacked or scatter chart. */
internal const val CHART_TAG = "mdx-chart"

/** The box listing every series at the category under the finger. */
internal const val CHART_TOOLTIP_TAG = "mdx-chart-tooltip"

private val ChartHeight = 220.dp
private val DonutHeight = 180.dp

/** Past this many categories the points are left off the lines. */
private const val MAX_POINTED = 24

/** About as many category labels as fit under a phone-width chart. */
private const val MAX_LABELS = 8

@Composable
internal fun MdxChart(spec: ComponentSpec.Chart) {
    val data = spec.data
    if (data == null) {
        if (spec.closed) MdxNote(stringResource(R.string.chart_unreadable))
        else MdxNote(stringResource(R.string.chart_loading), busy = true)
        return
    }
    var showTable by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.card(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val title = spec.title?.takeIf { it.isNotEmpty() }
            if (title != null) {
                Text(title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            TextButton(onClick = { showTable = !showTable }) {
                Text(
                    stringResource(if (showTable) R.string.chart_show_chart else R.string.chart_show_table),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (showTable) {
            ChartTable(data, spec.unit)
        } else {
            ChartTheme {
                when (spec.kind) {
                    MdxChartKind.DONUT -> Donut(data, spec.unit)
                    MdxChartKind.SCATTER -> Scatter(data, spec.unit)
                    else -> Cartesian(data, spec.kind, spec.unit)
                }
            }
        }
    }
}

/** Vico's axis lines and labels in the app's colours. */
@Composable
private fun ChartTheme(content: @Composable () -> Unit) {
    val colors = MaterialTheme.colorScheme
    ProvideVicoTheme(
        rememberM3VicoTheme(
            columnCartesianLayerColors = LocalStemColors.current.series,
            lineColor = colors.outlineVariant,
            textColor = colors.onSurfaceVariant,
        ),
        content,
    )
}

/** The category under the finger: its index and where it is drawn. */
private data class Selection(val index: Int, val x: Float)

@Composable
private fun Cartesian(data: MdxChartData, kind: MdxChartKind, unit: String?) {
    val series = data.cartesianSeries
    val categories = remember(data) { data.categories }
    val stem = LocalStemColors.current
    val bars = kind == MdxChartKind.BAR || kind == MdxChartKind.STACKED
    val model = remember(data, bars) { cartesianModel(data.cartesianPoints(bars), bars) }
    val ticks = remember(data, kind) { data.valueTicks(kind) }
    val range = remember(ticks) { CartesianLayerRangeProvider.fixed(minY = ticks.min, maxY = ticks.max) }
    val selection = remember { mutableStateOf<Selection?>(null) }

    if (series.size >= 2) Legend(series.map { it.name })
    if (model == null) return

    val layer = if (bars) {
        val columns = remember(stem, kind, series.size) {
            series.indices.map {
                LineComponent(Fill(stem.series(it)), 10.dp, if (kind == MdxChartKind.BAR) ChartBarShape else RectangleShape)
            }
        }
        rememberColumnCartesianLayer(
            columnProvider = remember(columns) { KeyedColumns(columns) },
            stackKeyProvider = if (kind == MdxChartKind.STACKED) {
                ColumnCartesianLayer.StackKeyProvider.Stacked
            } else {
                ColumnCartesianLayer.StackKeyProvider.Grouped
            },
            stackSpacing = if (kind == MdxChartKind.STACKED) 0.dp else 2.dp,
            rangeProvider = range,
        )
    } else {
        val pointed = data.labels.size <= MAX_POINTED
        val lines = remember(stem, kind, series.size, pointed) {
            series.indices.map { slot ->
                val color = stem.series(slot)
                LineCartesianLayer.Line(
                    fill = LineCartesianLayer.LineFill.single(Fill(color)),
                    stroke = LineCartesianLayer.LineStroke.Continuous(2.dp),
                    areaFill = if (kind == MdxChartKind.AREA) {
                        LineCartesianLayer.AreaFill.single(Fill(color.copy(alpha = 0.18f)))
                    } else {
                        null
                    },
                    pointProvider = if (pointed) {
                        LineCartesianLayer.PointProvider.single(LineCartesianLayer.Point(ShapeComponent(Fill(color), CircleShape), 5.dp))
                    } else {
                        null
                    },
                )
            }
        }
        rememberLineCartesianLayer(lineProvider = remember(lines) { KeyedLines(lines) }, rangeProvider = range)
    }
    val guide = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
    val marker = remember(guide) { GuideMarker(LineComponent(Fill(guide), 1.dp)) }
    val chart = rememberCartesianChart(
        layer,
        startAxis = valueAxis(unit, ticks),
        bottomAxis = HorizontalAxis.rememberBottom(
            guideline = null,
            valueFormatter = remember(categories) {
                CartesianValueFormatter { _, x, _ -> categories.getOrNull(x.roundToInt()) ?: "" }
            },
            itemPlacer = remember(categories.size) {
                HorizontalAxis.ItemPlacer.aligned(spacing = { ceil(categories.size / MAX_LABELS.toDouble()).toInt().coerceAtLeast(1) })
            },
        ),
        marker = marker,
        markerVisibilityListener = remember { SelectionListener(selection) },
        // Categories are one step apart even where a series has no value.
        getXStep = { _, _, _ -> 1.0 },
        // The selection follows the finger while it is down and clears on release. Moves are left to
        // the chat list, so a vertical drag on the chart still scrolls it.
        markerController = CartesianMarkerController.rememberShowOnPress(consumeMoveEvents = false),
    )

    // A press on the chart selects a category, not the reply's text.
    DisableSelection {
        Box(Modifier.fillMaxWidth().height(ChartHeight)) {
            CartesianChartHost(
                chart,
                model,
                Modifier.fillMaxSize().testTag(CHART_TAG),
                scrollState = rememberVicoScrollState(scrollEnabled = false),
                zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
            )
            val selected = selection.value?.takeIf { it.index in categories.indices }
            if (selected != null) {
                val row = data.firstRow(selected.index)
                val rows = series.mapIndexedNotNull { slot, s ->
                    s.values.getOrNull(row)?.let { TooltipRow(slot, s.name, MdxFormat.value(it, unit)) }
                }
                Tooltip(categories[selected.index], rows, selected.x)
            }
        }
    }
}

/** Each series' points keyed by its slot; null when no series has a value. */
private fun cartesianModel(points: List<List<MdxPoint>>, bars: Boolean): CartesianChartModel? {
    val drawn = points.withIndex().filter { it.value.isNotEmpty() }
    if (drawn.isEmpty()) return null
    return if (bars) {
        CartesianChartModel(
            ColumnCartesianLayerModel.build {
                drawn.forEach { (slot, p) -> series(p.map { it.category }, p.map { it.value }, key = slot) }
            },
        )
    } else {
        CartesianChartModel(
            LineCartesianLayerModel.build {
                drawn.forEach { (slot, p) -> series(p.map { it.category }, p.map { it.value }, key = slot) }
            },
        )
    }
}

/** The value axis at [ticks], whose bounds the layer's range matches. */
@Composable
private fun valueAxis(unit: String?, ticks: MdxTicks) = VerticalAxis.rememberStart(
    line = null,
    tick = null,
    valueFormatter = remember(unit) { CartesianValueFormatter { _, v, _ -> MdxFormat.compact(v, unit) } },
    itemPlacer = remember(ticks) { VerticalAxis.ItemPlacer.step({ ticks.step }) },
)

/** Columns coloured by their series' slot, which stays the same when a series is left out. */
private class KeyedColumns(private val columns: List<LineComponent>) : ColumnCartesianLayer.ColumnProvider {
    override fun getColumn(entry: ColumnCartesianLayerModel.Entry, extraStore: ExtraStore) = columns[entry.seriesKey as Int]

    override fun getWidestSeriesColumn(seriesKey: Any, seriesIndex: Int, extraStore: ExtraStore) = columns[seriesKey as Int]
}

private class KeyedLines(private val lines: List<LineCartesianLayer.Line>) : LineCartesianLayer.LineProvider {
    override fun getLine(seriesKey: Any, seriesIndex: Int, extraStore: ExtraStore) = lines[seriesKey as Int]
}

/** The rule through the tapped category; the values are listed by [Tooltip]. */
private class GuideMarker(private val line: LineComponent) : CartesianMarker {
    override fun drawOverLayers(context: CartesianDrawingContext, targets: List<CartesianMarker.Target>) {
        targets.map { it.canvasX }.toSet().forEach {
            line.drawVertical(context, it, context.layerBounds.top, context.layerBounds.bottom)
        }
    }
}

private class SelectionListener(private val selection: MutableState<Selection?>) : CartesianMarkerVisibilityListener {
    override fun onShown(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = select(targets)

    override fun onUpdated(marker: CartesianMarker, targets: List<CartesianMarker.Target>) = select(targets)

    override fun onHidden(marker: CartesianMarker) {
        selection.value = null
    }

    private fun select(targets: List<CartesianMarker.Target>) {
        val target = targets.firstOrNull() ?: return
        selection.value = Selection(target.x.roundToInt(), target.canvasX)
    }
}

private data class TooltipRow(val slot: Int, val name: String, val value: String)

/** The tapped category and each series' value there, over the top of the chart, centred on [x] where it fits. */
@Composable
private fun Tooltip(title: String, rows: List<TooltipRow>, x: Float) {
    val stem = LocalStemColors.current
    val shape = MaterialTheme.shapes.extraSmall
    Column(
        Modifier
            .testTag(CHART_TOOLTIP_TAG)
            .layout { measurable, constraints ->
                val box = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
                val left = (x - box.width / 2f).roundToInt().coerceIn(0, (constraints.maxWidth - box.width).coerceAtLeast(0))
                layout(constraints.maxWidth, box.height) { box.place(left, 0) }
            }
            .width(IntrinsicSize.Max)
            .widthIn(min = 120.dp)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
            .border(0.5.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(title, style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold))
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Swatch(stem.series(row.slot), 8.dp)
                Text(
                    row.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 6.dp, end = 8.dp).weight(1f),
                )
                Text(row.value, style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold).tabular())
            }
        }
    }
}

@Composable
private fun Legend(names: List<String>) {
    val stem = LocalStemColors.current
    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        names.forEachIndexed { slot, name ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Swatch(stem.series(slot), 8.dp)
                Text(name, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Swatch(color: Color, size: Dp) {
    Box(Modifier.size(size).background(color, SwatchShape))
}

@Composable
private fun Scatter(data: MdxChartData, unit: String?) {
    val scatter = data.scatter()
    val stem = LocalStemColors.current
    val points = remember(data) {
        scatter.series.mapIndexed { slot, s ->
            slot to s.values.withIndex().mapNotNull { (j, v) ->
                val x = scatter.xs.getOrNull(j)
                if (v != null && x != null) x to v else null
            }
        }.filter { it.second.isNotEmpty() }
    }
    if (scatter.series.size >= 2) Legend(scatter.series.map { it.name })
    if (points.isEmpty()) return

    val xTicks = remember(points) { points.flatMap { (_, p) -> p.map { it.first } }.let { MdxTicks.nice(it.min(), it.max()) } }
    val yTicks = remember(points) {
        points.flatMap { (_, p) -> p.map { it.second } }.let { MdxTicks.nice(minOf(0.0, it.min()), maxOf(0.0, it.max())) }
    }
    val model = remember(points) {
        CartesianChartModel(
            LineCartesianLayerModel.build {
                points.forEach { (slot, p) -> series(p.map { it.first }, p.map { it.second }, key = slot) }
            },
        )
    }
    val lines = remember(stem, scatter.series.size) {
        scatter.series.indices.map { slot ->
            // Points only: the line between them is not drawn.
            LineCartesianLayer.Line(
                fill = LineCartesianLayer.LineFill.single(Fill.Transparent),
                pointProvider = LineCartesianLayer.PointProvider.single(
                    LineCartesianLayer.Point(ShapeComponent(Fill(stem.series(slot)), CircleShape), 7.dp),
                ),
            )
        }
    }
    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(
            lineProvider = remember(lines) { KeyedLines(lines) },
            rangeProvider = remember(xTicks, yTicks) {
                CartesianLayerRangeProvider.fixed(minX = xTicks.min, maxX = xTicks.max, minY = yTicks.min, maxY = yTicks.max)
            },
        ),
        startAxis = valueAxis(null, yTicks),
        bottomAxis = HorizontalAxis.rememberBottom(
            guideline = null,
            valueFormatter = remember { CartesianValueFormatter { _, x, _ -> MdxFormat.compact(x) } },
            titleComponent = rememberTextComponent(
                MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant),
            ),
            title = { scatter.xName },
        ),
        // Round ticks: the default step follows the spacing of the values.
        getXStep = { _, _, _ -> xTicks.step },
    )
    DisableSelection {
        CartesianChartHost(
            chart,
            model,
            Modifier.fillMaxWidth().height(ChartHeight).testTag(CHART_TAG),
            scrollState = rememberVicoScrollState(scrollEnabled = false),
            zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        )
    }
}

/** A donut's hole, at the iPhone's share of its radius. */
private object DonutHole : PieSize.Inner {
    override fun getRadius(context: MeasuringContext, availableWidth: Float, availableHeight: Float): Float =
        min(availableWidth, availableHeight) / 2 * MdxChartData.DONUT_INNER_RATIO.toFloat()
}

@Composable
private fun Donut(data: MdxChartData, unit: String?) {
    val slices = remember(data) { data.donut() }
    val total = slices.sumOf { it.value }
    val stem = LocalStemColors.current
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    fun percent(v: Double): String {
        val p = floor(v / total * 100 + 0.5)
        return if (total > 0 && p.isFinite()) "${p.toInt()}%" else ""
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(DonutHeight), contentAlignment = Alignment.Center) {
            if (slices.isNotEmpty()) {
                val chart = rememberPieChart(
                    sliceProvider = remember(stem, slices) {
                        PieChart.SliceProvider.series(slices.map { PieChart.Slice(fill = Fill(stem.series(it.slot))) })
                    },
                    spacing = 1.5.dp,
                    innerSize = DonutHole,
                )
                val model = remember(slices) { PieChartModel.build(*slices.map { it.value }.toTypedArray()) }
                PieChartHost(chart, model, Modifier.fillMaxSize())
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(MdxFormat.compact(total, unit), style = MaterialTheme.typography.titleMedium.tabular())
                Text(stringResource(R.string.chart_total), style = MaterialTheme.typography.labelSmall, color = muted)
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            slices.forEach { s ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Swatch(stem.series(s.slot), 10.dp)
                    Text(
                        s.label,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        MdxFormat.value(s.value, unit),
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold).tabular(),
                    )
                    Text(
                        percent(s.value),
                        style = MaterialTheme.typography.bodySmall.tabular(),
                        color = muted,
                        textAlign = TextAlign.End,
                        modifier = Modifier.widthIn(min = 36.dp),
                    )
                }
            }
        }
    }
}

/** The chart's numbers as a table, every series included. */
@Composable
private fun ChartTable(data: MdxChartData, unit: String?) {
    TableGrid(
        header = listOf(data.xName) + data.series.map { it.name },
        rows = data.labels.mapIndexed { j, label ->
            listOf(label) + data.series.map { s -> s.values.getOrNull(j)?.let { MdxFormat.value(it, unit) } ?: "–" }
        },
        columnSpacing = 14.dp,
        endAligned = { it > 0 },
    )
}

/** A stat's trend: a line through its values, the last one marked, without axes. */
@Composable
internal fun Sparkline(values: List<Double>, modifier: Modifier) {
    val color = LocalStemColors.current.series(0)
    val last = values.lastIndex.toDouble()
    val model = remember(values) {
        CartesianChartModel(LineCartesianLayerModel.build { series(values.indices.toList(), values) })
    }
    val line = remember(color, last) {
        val dot = LineCartesianLayer.Point(ShapeComponent(Fill(color), CircleShape), 4.dp)
        LineCartesianLayer.Line(
            fill = LineCartesianLayer.LineFill.single(Fill(color)),
            stroke = LineCartesianLayer.LineStroke.Continuous(1.5.dp),
            pointProvider = LastPoint(dot, last),
            interpolator = Monotone,
        )
    }
    // The values' own range, so a small change still shows.
    val low = values.min()
    val high = values.max()
    val chart = rememberCartesianChart(
        rememberLineCartesianLayer(
            lineProvider = remember(line) { LineCartesianLayer.LineProvider.series(line) },
            rangeProvider = remember(low, high) {
                CartesianLayerRangeProvider.fixed(minY = low, maxY = if (high > low) high else low + 1)
            },
        ),
        getXStep = { _, _, _ -> 1.0 },
    )
    DisableSelection {
        CartesianChartHost(
            chart,
            model,
            modifier,
            scrollState = rememberVicoScrollState(scrollEnabled = false),
            zoomState = rememberVicoZoomState(zoomEnabled = false, initialZoom = Zoom.Content),
        )
    }
}

private class LastPoint(private val point: LineCartesianLayer.Point, private val x: Double) : LineCartesianLayer.PointProvider {
    override fun getPoint(entry: LineCartesianLayerModel.Entry, extraStore: ExtraStore) = point.takeIf { entry.x == x }

    override fun getLargestPoint(extraStore: ExtraStore) = point
}

/**
 * Monotone cubic interpolation, as Swift Charts' `.monotone`: smooth, but never above or below the
 * values on either side of a segment.
 */
private object Monotone : LineCartesianLayer.Interpolator {
    override fun interpolate(context: CartesianDrawingContext, path: Path, points: List<Offset>, visibleIndexRange: IntRange) {
        val p = visibleIndexRange.map { points[it] }
        if (p.isEmpty()) return
        path.moveTo(p[0].x, p[0].y)
        if (p.size == 2) path.lineTo(p[1].x, p[1].y)
        if (p.size <= 2) return
        val tangents = FloatArray(p.size)
        for (i in 1 until p.lastIndex) tangents[i] = innerTangent(p[i - 1], p[i], p[i + 1])
        tangents[0] = endTangent(p[0], p[1], tangents[1])
        tangents[p.lastIndex] = endTangent(p[p.lastIndex - 1], p[p.lastIndex], tangents[p.lastIndex - 1])
        for (i in 0 until p.lastIndex) {
            val a = p[i]
            val b = p[i + 1]
            val dx = (b.x - a.x) / 3
            path.cubicTo(a.x + dx, a.y + dx * tangents[i], b.x - dx, b.y - dx * tangents[i + 1], b.x, b.y)
        }
    }

    private fun innerTangent(a: Offset, b: Offset, c: Offset): Float {
        val h0 = b.x - a.x
        val h1 = c.x - b.x
        if (h0 == 0f || h1 == 0f) return 0f
        val s0 = (b.y - a.y) / h0
        val s1 = (c.y - b.y) / h1
        val mid = (s0 * h1 + s1 * h0) / (h0 + h1)
        return (sign(s0) + sign(s1)) * minOf(abs(s0), abs(s1), 0.5f * abs(mid))
    }

    private fun endTangent(a: Offset, b: Offset, inner: Float): Float {
        val h = b.x - a.x
        return if (h == 0f) inner else (3 * (b.y - a.y) / h - inner) / 2
    }
}
