package sk.awantech.stem.core.mdx

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

// The numbers of a <Chart>: the first mostly-text column is x, every other column with numbers a
// series. Same rules, kinds and aliases as the desktop's chart and the iPhone's.

enum class MdxChartKind {
    LINE, AREA, BAR, STACKED, DONUT, SCATTER;

    companion object {
        /** The kind a `type` attribute names; unknown and missing types draw a line. */
        fun of(type: String?): MdxChartKind = when ((type ?: "line").lowercase()) {
            "area" -> AREA
            "bar", "column" -> BAR
            "stacked", "stacked-bar" -> STACKED
            "donut", "pie" -> DONUT
            "scatter" -> SCATTER
            else -> LINE
        }

        /** As [of], but a scatter needs two numeric axes: without them it is a line of categories. */
        fun of(type: String?, data: MdxChartData?): MdxChartKind {
            val kind = of(type)
            if (kind == SCATTER && data != null && data.xs == null && data.series.size < 2) return LINE
            return kind
        }
    }
}

data class MdxChartSeries(val name: String, val values: List<Double?>)

data class MdxChartData(
    val labels: List<String>,
    /** Numeric x of each row when no column is text (scatter). */
    val xs: List<Double?>?,
    val xName: String,
    val series: List<MdxChartSeries>,
) {
    /** The series a line, area, bar or stacked chart draws. */
    val cartesianSeries: List<MdxChartSeries> get() = series.take(MAX_SERIES)

    /** The x categories of a line, area, bar or stacked chart: each label once, in the order first seen. */
    val categories: List<String> get() = labels.distinct()

    /** The row a selected category shows: the first with its label. */
    fun firstRow(category: Int): Int = labels.indexOf(categories[category])

    /**
     * Where each of [cartesianSeries] is drawn, in row order; a row sits at the category its label first
     * named. Bars at one category stack, so for [bars] a series' rows there become one part above zero and
     * one below.
     */
    fun cartesianPoints(bars: Boolean): List<List<MdxPoint>> {
        val at = labels.map(categories::indexOf)
        return cartesianSeries.map { s ->
            val points = s.values.withIndex().mapNotNull { (j, v) -> v?.let { MdxPoint(at[j], it) } }
            if (!bars) {
                points
            } else {
                points.groupBy { it.category }.toSortedMap().flatMap { (category, parts) ->
                    val (below, above) = parts.map { it.value }.partition { it < 0 }
                    listOfNotNull(
                        above.takeIf { it.isNotEmpty() }?.let { MdxPoint(category, it.sum()) },
                        below.takeIf { it.isNotEmpty() }?.let { MdxPoint(category, it.sum()) },
                    )
                }
            }
        }
    }

    /** The value axis of a line, area, bar or stacked chart: from zero or below, past every point or stack. */
    fun valueTicks(kind: MdxChartKind): MdxTicks {
        val points = cartesianPoints(bars = kind == MdxChartKind.BAR || kind == MdxChartKind.STACKED).flatten()
        val extents = if (kind == MdxChartKind.STACKED) {
            points.groupBy { it.category }.values.flatMap { parts ->
                listOf(parts.filter { it.value < 0 }.sumOf { it.value }, parts.filter { it.value > 0 }.sumOf { it.value })
            }
        } else {
            points.map { it.value }
        }
        return MdxTicks.nice(minOf(0.0, extents.minOrNull() ?: 0.0), maxOf(0.0, extents.maxOrNull() ?: 0.0))
    }

    /** A scatter's axes: x is the first column when every column is numeric, else the first series. */
    fun scatter(): MdxScatter {
        val numericX = xs != null
        val ys = if (numericX) series else series.drop(1)
        return MdxScatter(
            xs = xs ?: series[0].values,
            xName = if (numericX) xName else series[0].name,
            series = ys.take(MAX_SCATTER_SERIES),
        )
    }

    /** A donut's slices, from the first series. */
    fun donut(): List<MdxSlice> = MdxDonut.slices(labels, series[0].values)

    companion object {
        const val MAX_SERIES = 8
        const val MAX_SCATTER_SERIES = 3
        /** The hole of a donut, as a share of its radius. */
        const val DONUT_INNER_RATIO = 0.62

        fun from(raw: String?): MdxChartData? {
            val table = MdxDataParse.table(raw) ?: return null
            if (table.rows.isEmpty() || table.columns.isEmpty()) return null
            val rows = table.rows
            fun numericShare(c: String): Double =
                rows.count { MdxDataParse.number(it[c]) != null }.toDouble() / rows.size
            val textColumn = table.columns.firstOrNull { numericShare(it) < 0.5 }
            val xName = textColumn ?: table.columns[0]
            val seriesColumns = table.columns.filter { it != xName && numericShare(it) > 0 }
            if (seriesColumns.isEmpty()) return null
            return MdxChartData(
                labels = rows.map { it[xName]?.text ?: "" },
                xs = if (textColumn == null) rows.map { MdxDataParse.number(it[xName]) } else null,
                xName = xName,
                series = seriesColumns.map { c -> MdxChartSeries(c, rows.map { MdxDataParse.number(it[c]) }) },
            )
        }
    }
}

/** A value drawn at a category's position. */
data class MdxPoint(val category: Int, val value: Double)

/**
 * Round axis ticks from [min] to [max], [step] apart: d3's "nice" scale, steps of 1, 2 or 5 times a
 * power of ten, widened until the bounds are whole steps.
 */
class MdxTicks private constructor(private val first: Long, private val last: Long, private val increment: Double) {
    // Below a step of one, the step is stored as steps per unit so ticks divide exactly (0.6, not 0.6000000000000001).
    private fun at(i: Long): Double = if (increment > 0) i * increment else i / -increment

    val min: Double get() = at(first)
    val max: Double get() = at(last)
    val step: Double get() = if (increment > 0) increment else 1 / -increment
    val values: List<Double> get() = (first..last).map(::at)

    companion object {
        private val E10 = sqrt(50.0)
        private val E5 = sqrt(10.0)
        private val E2 = sqrt(2.0)

        /** About [count] steps covering [low] to [high]; an empty span gets one above [low]. */
        fun nice(low: Double, high: Double, count: Int = 5): MdxTicks {
            if (!low.isFinite() || !high.isFinite()) return nice(0.0, 1.0, count)
            var start = low
            var stop = if (high > low) high else low + 1
            var previous = Double.NaN
            for (round in 0 until 10) {
                val inc = increment(start, stop, count)
                if (inc == previous) break
                if (inc > 0) {
                    start = floor(start / inc) * inc
                    stop = ceil(stop / inc) * inc
                } else {
                    start = ceil(start * inc) / inc
                    stop = floor(stop * inc) / inc
                }
                previous = inc
            }
            val inc = increment(start, stop, count)
            val at = { i: Long -> if (inc > 0) i * inc else i / -inc }
            val scale = if (inc > 0) 1 / inc else -inc
            var first = Math.round(start * scale)
            var last = Math.round(stop * scale)
            if (at(first) < start) first++
            if (at(last) > stop) last--
            return MdxTicks(first, last, inc)
        }

        /** The step, or below one its negated inverse. */
        private fun increment(start: Double, stop: Double, count: Int): Double {
            val raw = (stop - start) / count
            val power = floor(log10(raw))
            val error = raw / 10.0.pow(power)
            val factor = when {
                error >= E10 -> 10.0
                error >= E5 -> 5.0
                error >= E2 -> 2.0
                else -> 1.0
            }
            return if (power >= 0) factor * 10.0.pow(power) else -(10.0.pow(-power)) / factor
        }
    }
}

data class MdxScatter(val xs: List<Double?>, val xName: String, val series: List<MdxChartSeries>)

data class MdxSlice(
    val label: String,
    val value: Double,
    /** Palette index; -1 for the folded "Other". */
    val slot: Int,
)

object MdxDonut {
    /** Non-positive values dropped; past [max] slices the smallest fold into "Other". */
    fun slices(labels: List<String>, values: List<Double?>, max: Int = 6): List<MdxSlice> {
        val items = labels.mapIndexed { i, l -> Triple(l, values.getOrNull(i) ?: 0.0, i) }.filter { it.second > 0 }
        if (items.size <= max) return items.mapIndexed { slot, (label, value) -> MdxSlice(label, value, slot) }
        val kept = items.sortedByDescending { it.second }.take(max - 1).map { it.third }.toSet()
        val out = mutableListOf<MdxSlice>()
        var other = 0.0
        for ((label, value, i) in items) {
            if (i in kept) out += MdxSlice(label, value, out.size) else other += value
        }
        out += MdxSlice("Other", other, -1)
        return out
    }
}
