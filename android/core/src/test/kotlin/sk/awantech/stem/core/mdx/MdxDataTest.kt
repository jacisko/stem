package sk.awantech.stem.core.mdx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class MdxDataTest {
    @Test
    fun testColumnsRowsShape() {
        val t = MdxDataParse.table("""{"columns":["C","2025"],"rows":[["SK","1,200"],["CZ",90]]}""")!!
        assertEquals(listOf("C", "2025"), t.columns)
        assertEquals(listOf(1200.0, 90.0), t.rows.map { MdxDataParse.number(it["2025"]) })
    }

    @Test
    fun testStatsChanges() {
        val stats = MdxStat.list(
            """[{"label":"Revenue","value":8200,"previous":8900,"unit":"$"},{"label":"Churn","value":3.1,"previous":3.8,"unit":"%","good":"down"},{"label":"Up","value":"99.98%","delta":"+0.02 pp"},{"label":"Big","value":12500,"previous":0}]""",
        )!!
        assertEquals("$8,200", stats[0].value)
        assertEquals(MdxStat.Change("−7.9%", MdxStat.Dir.DOWN, false), stats[0].change)
        assertEquals(MdxStat.Change("−0.7 pp", MdxStat.Dir.DOWN, true), stats[1].change)
        assertEquals("99.98%", stats[2].value)
        assertEquals(MdxStat.Dir.FLAT, stats[2].change?.dir)
        assertEquals("12.5k", stats[3].value)
        assertEquals("12.5k", stats[3].change?.text)
    }

    @Test
    fun testToNumber() {
        assertEquals(12.5, MdxDataParse.number(OJSON.Str("12.5%")))
        assertEquals(1234.0, MdxDataParse.number(OJSON.Str(" 1,234 ")))
        assertNull(MdxDataParse.number(OJSON.Str("2h 14m")))
        assertNull(MdxDataParse.number(OJSON.Bool(true)))
    }

    // Data is model output: malformed or hostile input must be refused, never
    // crash or overflow the stack.
    @Test
    fun testMalformedSurrogatePairIsRefusedNotTrapped() {
        assertNull(OJSON.parse("""["\uD800\u0041"]"""))
        assertNotNull(OJSON.parse("""["\uD83D\uDE00"]"""))
    }

    @Test
    fun testDeepJSONIsRefused() {
        assertNull(OJSON.parse("[".repeat(100_000)))
        assertNotNull(OJSON.parse("[".repeat(10) + "]".repeat(10)))
    }

    // The number texts must read as they do on the phone app and desktop, not as Java prints them.
    @Test
    fun numbersAreWrittenLikeTheOriginals() {
        assertEquals("1.02", MdxFormat.compact(1.015))
        assertEquals("0.125", MdxFormat.compact(0.125))
        assertEquals("-1,234.5", MdxFormat.compact(-1234.5))
        assertEquals("1.25M", MdxFormat.compact(1_250_000.0))
        assertEquals("100B", MdxFormat.compact(1e11))
        assertEquals("42", MdxFormat.jsNumber(42.0))
        assertEquals("0.0001", MdxFormat.jsNumber(0.0001))
        assertEquals("1e-05", MdxFormat.jsNumber(0.00001))
        assertEquals("1e+20", MdxFormat.jsNumber(1e20))
        assertEquals("1000000000000000.0", MdxFormat.jsNumber(1e15))
        // Out-of-range data parses to infinity; it must format rather than throw.
        assertEquals("infB", MdxFormat.compact(Double.POSITIVE_INFINITY))
        // A value in full, as a chart's tooltip and table show it.
        assertEquals("€12,500.5", MdxFormat.value(12500.5, "€"))
        assertEquals("1,250,000 k", MdxFormat.value(1_250_000.0, "k"))
    }

    // Slashes are escaped the way the phone app writes nested values.
    @Test
    fun nestedValuesKeepKeyOrder() {
        assertEquals("""["a\/b"]""", OJSON.parse("""["a/b"]""")?.text)
        assertEquals("""{"b":1,"a":["x\n",true,null]}""", OJSON.parse("""{"b":1,"a":["x\n",true,null]}""")?.text)
    }
}
