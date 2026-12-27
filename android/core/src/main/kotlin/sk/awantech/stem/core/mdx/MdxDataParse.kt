package sk.awantech.stem.core.mdx

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

// Data children of DataTable, Chart, Stats and Compare.

data class MdxTable(val columns: List<String>, val rows: List<Map<String, OJSON>>)

object MdxDataParse {
    /**
     * The rows of a JSON array written so far, as JSON that parses: up to the last complete
     * top-level element, with the array closed. A streaming DataTable, Chart, Stats or Compare
     * draws from this. Null before the first row is complete, or when the data isn't an array.
     */
    fun completeRows(raw: String?): String? {
        if (raw == null) return null
        val start = raw.indexOfFirst { !isBlankChar(it) }
        if (start < 0 || raw[start] != '[') return null
        var depth = 0
        var inString = false
        var escaped = false
        var end = -1
        for (i in start until raw.length) {
            val c = raw[i]
            if (inString) {
                if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '[', '{' -> depth++
                ']', '}' -> {
                    depth--
                    if (depth == 0) return raw.substring(start, i + 1)
                    if (depth == 1) end = i + 1
                }
            }
        }
        return if (end < 0) null else raw.substring(start, end) + "]"
    }

    /** An array of objects (keys in first-seen order become columns), or `{columns, rows}` with rows as arrays. */
    fun table(raw: String?): MdxTable? {
        val parsed = raw?.let { OJSON.parse(it) } ?: return null
        if (parsed is OJSON.Arr) {
            val columns = LinkedHashSet<String>()
            val rows = parsed.items.filterIsInstance<OJSON.Obj>().map { item ->
                item.pairs.forEach { columns += it.first }
                item.pairs.toMap()
            }
            return MdxTable(columns.toList(), rows)
        }
        val cols = parsed["columns"] as? OJSON.Arr ?: return null
        val rowsRaw = parsed["rows"] as? OJSON.Arr ?: return null
        val columns = cols.items.map { it.text }
        val rows = rowsRaw.items.filterIsInstance<OJSON.Arr>().map { row ->
            columns.withIndex().associate { (i, c) -> c to (row.items.getOrNull(i) ?: OJSON.Null) }
        }
        return MdxTable(columns, rows)
    }

    private val separators = Regex("[,$REGEX_SPACE]")
    private val numberPattern = Regex("""[-+]?([0-9]++(\.[0-9]*+)?|\.[0-9]++)([eE][-+]?[0-9]++)?""")

    /** A cell as a number: numbers, and strings that are plainly numbers ("1,234", "12.5%"). */
    fun number(v: OJSON?): Double? = when (v) {
        is OJSON.Num -> v.value.takeIf { it.isFinite() }
        is OJSON.Str -> {
            val cleaned = v.value.trimBlank().replace(separators, "").removeSuffix("%")
            if (numberPattern.matches(cleaned)) cleaned.toDoubleOrNull()?.takeIf { it.isFinite() } else null
        }
        else -> null
    }
}

object MdxFormat {
    private val prefixUnits = setOf("$", "€", "£", "¥", "₹", "₩", "CHF")

    fun withUnit(text: String, unit: String?): String = when {
        unit.isNullOrEmpty() -> text
        unit in prefixUnits -> if (text.startsWith("-")) "-$unit${text.drop(1)}" else "$unit$text"
        unit == "%" -> "$text%"
        else -> "$text $unit"
    }

    /** Compact past ten thousand (12.5k, 3.2M), else grouped with at most two decimals. */
    fun compact(v: Double, unit: String? = null): String {
        val a = abs(v)
        val text = when {
            a >= 1e9 -> trim(v / 1e9) + "B"
            a >= 1e6 -> trim(v / 1e6) + "M"
            a >= 1e4 -> trim(v / 1e3) + "k"
            else -> full(v)
        }
        return withUnit(text, unit)
    }

    /** A value in full, with its unit: what a chart's tooltip and table show. */
    fun value(v: Double, unit: String? = null): String = withUnit(full(v), unit)

    /** US grouping; rounds half-even on the shortest decimal form, as the iOS number formatter does. */
    fun full(v: Double): String {
        if (v.isNaN()) return "NaN"
        val sign = if (v.toRawBits() < 0) "-" else ""
        if (v.isInfinite()) return "$sign∞"
        val digits = BigDecimal.valueOf(abs(v))
            .setScale(if (abs(v) < 1) 3 else 2, RoundingMode.HALF_EVEN)
            .toPlainString()
        val whole = digits.substringBefore('.').reversed().chunked(3).joinToString(",").reversed()
        val fraction = digits.substringAfter('.', "").trimEnd('0')
        return sign + whole + if (fraction.isEmpty()) "" else ".$fraction"
    }

    /** C's `%.Nf`, which rounds the exact binary value; Java's formatter rounds differently. */
    fun fixed(v: Double, decimals: Int): String = when {
        v.isNaN() -> "nan"
        v.isInfinite() -> if (v > 0) "inf" else "-inf"
        else -> (if (v.toRawBits() < 0) "-" else "") +
            BigDecimal(abs(v)).setScale(decimals, RoundingMode.HALF_EVEN).toPlainString()
    }

    private fun trim(v: Double): String {
        val a = abs(v)
        val s = fixed(v, if (a >= 100) 0 else if (a >= 10) 1 else 2)
        return if ('.' in s) s.trimEnd('0').removeSuffix(".") else s
    }

    /** A number the way JavaScript's String(n) writes it, for plain integers and decimals. */
    fun jsNumber(n: Double): String {
        if (!n.isFinite()) return if (n.isNaN()) "nan" else if (n > 0) "inf" else "-inf"
        val a = abs(n)
        if (n == Math.rint(n) && a < 1e15) return n.toLong().toString()
        // Exponents from -4 up to 2^53 are written out in full.
        val exact = BigDecimal(n.toString()).stripTrailingZeros()
        val exponent = exact.precision() - exact.scale() - 1
        if (exponent >= -4 && a <= 9007199254740992.0) {
            val plain = exact.toPlainString()
            return if ('.' in plain) plain else "$plain.0"
        }
        val digits = exact.unscaledValue().abs().toString()
        val mantissa = if (digits.length == 1) digits else "${digits[0]}.${digits.substring(1)}"
        val sign = if (n < 0) "-" else ""
        val exponentSign = if (exponent < 0) "-" else "+"
        return "$sign${mantissa}e$exponentSign${abs(exponent).toString().padStart(2, '0')}"
    }
}

data class MdxStat(val label: String, val value: String, val change: Change?, val trend: List<Double>) {
    enum class Dir { UP, DOWN, FLAT }
    data class Change(val text: String, val dir: Dir, val good: Boolean?)

    companion object {
        fun list(raw: String?): List<MdxStat>? {
            val table = MdxDataParse.table(raw)?.takeIf { it.rows.isNotEmpty() } ?: return null
            return table.rows.map(::stat)
        }

        private fun stat(r: Map<String, OJSON>): MdxStat {
            val unit = r["unit"]?.string
            val raw = r["value"]
            val value = MdxDataParse.number(raw)
            val shown = if (raw is OJSON.Num) MdxFormat.compact(raw.value, unit) else raw?.text ?: ""
            val goodWhen = when (r["good"]?.string) {
                "down" -> Dir.DOWN
                "neither" -> null
                else -> Dir.UP
            }
            fun judge(dir: Dir): Boolean? = if (dir == Dir.FLAT || goodWhen == null) null else dir == goodWhen

            var change: Change? = null
            val previous = MdxDataParse.number(r["previous"])
            val delta = r["delta"]
            if (value != null && previous != null) {
                val diff = value - previous
                val dir = if (diff > 0) Dir.UP else if (diff < 0) Dir.DOWN else Dir.FLAT
                val sign = if (diff > 0) "+" else if (diff < 0) "−" else ""
                val text = when {
                    unit == "%" -> "$sign${MdxFormat.compact(abs(diff))} pp"
                    previous != 0.0 -> "$sign${MdxFormat.fixed(abs(diff / previous) * 100, 1).removeSuffix(".0")}%"
                    else -> MdxFormat.withUnit(MdxFormat.compact(diff), unit)
                }
                change = Change(text, dir, judge(dir))
            } else if (delta != null && delta != OJSON.Null && delta.text.trimSpaces().isNotEmpty()) {
                val text = delta.text.trimSpaces()
                val numeric = if (text.startsWith("−")) "-" + text.drop(1) else text.removePrefix("+")
                val n = MdxDataParse.number(OJSON.Str(numeric))
                val dir = if (n == null || n == 0.0) Dir.FLAT else if (n > 0) Dir.UP else Dir.DOWN
                change = Change(text, dir, judge(dir))
            }
            val trend = (r["trend"] as? OJSON.Arr)?.items?.mapNotNull { MdxDataParse.number(it) }.orEmpty()
            return MdxStat(r["label"]?.text ?: "", shown, change, trend)
        }
    }
}
