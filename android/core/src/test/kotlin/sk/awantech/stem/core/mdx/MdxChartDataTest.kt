package sk.awantech.stem.core.mdx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MdxChartDataTest {
    @Test
    fun columnOrder() {
        val d = MdxChartData.from("""[{"month":"Jan","power":92,"water":"31"},{"month":"Feb","power":88,"water":29}]""")!!
        assertEquals("month", d.xName)
        assertEquals(listOf("Jan", "Feb"), d.labels)
        assertEquals(listOf("power", "water"), d.series.map { it.name })
        assertEquals(listOf(31.0, 29.0), d.series[1].values)
        assertNull(d.xs)

        val rows = MdxChartData.from("""{"columns":["C","2025"],"rows":[["SK","1,200"],["CZ",90]]}""")!!
        assertEquals(listOf(1200.0, 90.0), rows.series[0].values)
    }

    @Test
    fun noSeriesOrNoRowsIsNoChart() {
        assertNull(MdxChartData.from("""[{"a":"x","b":"y"}]"""))
        assertNull(MdxChartData.from("[]"))
        assertNull(MdxChartData.from("not json"))
        assertNull(MdxChartData.from(null))
    }

    @Test
    fun allNumericColumnsGiveNumericX() {
        val d = MdxChartData.from("""[{"size":1,"ms":12},{"size":2,"ms":19}]""")!!
        assertEquals("size", d.xName)
        assertEquals(listOf(1.0, 2.0), d.xs)
        assertEquals(listOf("ms"), d.series.map { it.name })
    }

    @Test
    fun donutFold() {
        val s = MdxDonut.slices(listOf("a", "b", "c", "d", "e", "f", "g"), listOf(900.0, 420.0, 120.0, 80.0, 40.0, 30.0, 20.0))
        assertEquals(listOf("a", "b", "c", "d", "e", "Other"), s.map { it.label })
        assertEquals(50.0, s.last().value, 0.0)
        assertEquals(-1, s.last().slot)
        assertEquals(listOf(0, 1, 2, 3, 4), s.dropLast(1).map { it.slot })
    }

    @Test
    fun donutDropsNonPositiveAndKeepsSixOrFewer() {
        val s = MdxDonut.slices(listOf("a", "b", "c", "d"), listOf(5.0, 0.0, null, -2.0))
        assertEquals(listOf(MdxSlice("a", 5.0, 0)), s)
        assertEquals(0.62, MdxChartData.DONUT_INNER_RATIO, 0.0)
    }

    @Test
    fun kindAliases() {
        val cases = mapOf(
            null to MdxChartKind.LINE, "line" to MdxChartKind.LINE, "LINE" to MdxChartKind.LINE,
            "sparkline" to MdxChartKind.LINE, "area" to MdxChartKind.AREA, "bar" to MdxChartKind.BAR,
            "column" to MdxChartKind.BAR, "stacked" to MdxChartKind.STACKED, "stacked-bar" to MdxChartKind.STACKED,
            "donut" to MdxChartKind.DONUT, "Pie" to MdxChartKind.DONUT, "scatter" to MdxChartKind.SCATTER,
        )
        for ((type, kind) in cases) assertEquals(type, kind, MdxChartKind.of(type, null))
    }

    @Test
    fun scatterWithoutTwoNumericAxesIsALine() {
        val categories = MdxChartData.from("""[{"x":"a","y":1},{"x":"b","y":2}]""")
        assertEquals(MdxChartKind.LINE, MdxChartKind.of("scatter", categories))
        val twoSeries = MdxChartData.from("""[{"x":"a","y":1,"z":3},{"x":"b","y":2,"z":4}]""")
        assertEquals(MdxChartKind.SCATTER, MdxChartKind.of("scatter", twoSeries))
        val numeric = MdxChartData.from("""[{"x":1,"y":1},{"x":2,"y":2}]""")
        assertEquals(MdxChartKind.SCATTER, MdxChartKind.of("scatter", numeric))
    }

    @Test
    fun seriesLimits() {
        val columns = (1..10).map { "s$it" }
        fun row(label: String) = "{\"x\":\"$label\"," + columns.joinToString(",") { "\"$it\":1" } + "}"
        val d = MdxChartData.from("[${row("a")},${row("b")}]")!!
        assertEquals(10, d.series.size)
        assertEquals(8, MdxChartData.MAX_SERIES)
        assertEquals(columns.take(8), d.cartesianSeries.map { it.name })

        // Text x: the first series is x, the next three are drawn.
        val scatter = d.scatter()
        assertEquals("s1", scatter.xName)
        assertEquals(listOf(1.0, 1.0), scatter.xs)
        assertEquals(listOf("s2", "s3", "s4"), scatter.series.map { it.name })

        val numeric = MdxChartData.from("""[{"n":1,"a":2,"b":3,"c":4,"d":5}]""")!!.scatter()
        assertEquals("n", numeric.xName)
        assertEquals(listOf("a", "b", "c"), numeric.series.map { it.name })
        assertEquals(3, MdxChartData.MAX_SCATTER_SERIES)
    }

    @Test
    fun repeatedLabelsShareOneCategory() {
        val d = MdxChartData.from("""[{"m":"Jan","a":1,"b":5},{"m":"Feb","a":2,"b":6},{"m":"Jan","a":3,"b":null}]""")!!
        assertEquals(listOf("Jan", "Feb"), d.categories)
        // Every row is drawn, a repeated label at the category it first named.
        val lines = d.cartesianPoints(bars = false)
        assertEquals(listOf(MdxPoint(0, 1.0), MdxPoint(1, 2.0), MdxPoint(0, 3.0)), lines[0])
        assertEquals(listOf(MdxPoint(0, 5.0), MdxPoint(1, 6.0)), lines[1])
        // A selected category shows the first row with its label.
        assertEquals(0, d.firstRow(0))
        assertEquals(1, d.firstRow(1))
    }

    @Test
    fun barsAtARepeatedLabelStack() {
        val d = MdxChartData.from("""[{"m":"A","v":4},{"m":"B","v":1},{"m":"A","v":3},{"m":"A","v":-2}]""")!!
        assertEquals(listOf(MdxPoint(0, 7.0), MdxPoint(0, -2.0), MdxPoint(1, 1.0)), d.cartesianPoints(bars = true)[0])
    }

    @Test
    fun valueTicksAreRound() {
        val bills = MdxChartData.from(
            """[{"month":"Jan","power":92,"water":31},{"month":"Feb","power":88,"water":29},""" +
                """{"month":"Mar","power":75,"water":30},{"month":"Apr","power":61,"water":28}]""",
        )!!
        assertEquals(listOf(0.0, 20.0, 40.0, 60.0, 80.0, 100.0), bills.valueTicks(MdxChartKind.LINE).values)

        val negative = MdxChartData.from("""[{"q":"Q1","v":-37},{"q":"Q2","v":92},{"q":"Q3","v":12}]""")!!
        val ticks = negative.valueTicks(MdxChartKind.BAR)
        assertEquals(listOf(-40.0, -20.0, 0.0, 20.0, 40.0, 60.0, 80.0, 100.0), ticks.values)
        assertEquals(-40.0, ticks.min, 0.0)
        assertEquals(100.0, ticks.max, 0.0)
        assertEquals(20.0, ticks.step, 0.0)
    }

    @Test
    fun stackedTicksCoverTheStacks() {
        val d = MdxChartData.from("""[{"x":"a","p":30,"q":40},{"x":"b","p":-8,"q":-4}]""")!!
        // Stacks reach 70 and -12; one series alone never passes 40.
        assertEquals(listOf(-20.0, 0.0, 20.0, 40.0, 60.0, 80.0), d.valueTicks(MdxChartKind.STACKED).values)
        assertEquals(listOf(-10.0, 0.0, 10.0, 20.0, 30.0, 40.0), d.valueTicks(MdxChartKind.BAR).values)
    }

    @Test
    fun niceTicks() {
        assertEquals(listOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0), MdxTicks.nice(0.0, 0.93).values)
        assertEquals((12..18).map { it * 100.0 }, MdxTicks.nice(1234.0, 1789.0).values)
        // Nothing to span: one step above.
        assertEquals(listOf(0.0, 0.2, 0.4, 0.6, 0.8, 1.0), MdxTicks.nice(0.0, 0.0).values)
    }
}
