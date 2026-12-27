package sk.awantech.stem.core.mdx

import kotlinx.serialization.json.JsonPrimitive

/**
 * JSON that keeps the order object keys were written in, which becomes the column order of a table,
 * and refuses input nested too deeply to read safely.
 */
sealed interface OJSON {
    data object Null : OJSON
    data class Bool(val value: Boolean) : OJSON
    data class Num(val value: Double) : OJSON
    data class Str(val value: String) : OJSON
    data class Arr(val items: List<OJSON>) : OJSON
    data class Obj(val pairs: List<Pair<String, OJSON>>) : OJSON

    operator fun get(key: String): OJSON? = (this as? Obj)?.pairs?.firstOrNull { it.first == key }?.second

    val string: String? get() = (this as? Str)?.value

    /** The value as a table cell shows it (JS `String(v)`; arrays and objects as JSON). */
    val text: String
        get() = when (this) {
            Null -> ""
            is Bool -> value.toString()
            is Num -> MdxFormat.jsNumber(value)
            is Str -> value
            is Arr, is Obj -> json
        }

    val json: String
        get() = when (this) {
            Null -> "null"
            is Bool -> value.toString()
            is Num -> MdxFormat.jsNumber(value)
            // Forward slashes are escaped, as the iOS app writes them.
            is Str -> JsonPrimitive(value).toString().replace("/", "\\/")
            is Arr -> items.joinToString(",", "[", "]") { it.json }
            is Obj -> pairs.joinToString(",", "{", "}") { Str(it.first).json + ":" + it.second.json }
        }

    companion object {
        fun parse(text: String): OJSON? {
            val parser = Parser(text)
            parser.skipSpace()
            val value = parser.value() ?: return null
            parser.skipSpace()
            return value.takeIf { parser.atEnd }
        }
    }

    private class Parser(private val s: String) {
        private var i = 0
        private var depth = 0

        val atEnd get() = i == s.length

        fun skipSpace() {
            while (i < s.length && s[i] in " \t\n\r") i++
        }

        private fun eat(c: Char): Boolean {
            if (i >= s.length || s[i] != c) return false
            i++
            return true
        }

        private fun literal(word: String, value: OJSON): OJSON? {
            if (!s.startsWith(word, i)) return null
            i += word.length
            return value
        }

        fun value(): OJSON? {
            if (i >= s.length || depth >= MAX_DEPTH) return null
            depth++
            try {
                return when (s[i]) {
                    '{' -> obj()
                    '[' -> array()
                    '"' -> str()?.let(::Str)
                    't' -> literal("true", Bool(true))
                    'f' -> literal("false", Bool(false))
                    'n' -> literal("null", Null)
                    else -> number()
                }
            } finally {
                depth--
            }
        }

        private fun obj(): OJSON? {
            i++
            val pairs = LinkedHashMap<String, OJSON>()
            fun done() = Obj(pairs.map { it.key to it.value })
            skipSpace()
            if (eat('}')) return done()
            while (true) {
                skipSpace()
                val key = str() ?: return null
                skipSpace()
                if (!eat(':')) return null
                skipSpace()
                // A repeated key keeps its first position and takes the later value.
                pairs[key] = value() ?: return null
                skipSpace()
                if (eat(',')) continue
                return if (eat('}')) done() else null
            }
        }

        private fun array(): OJSON? {
            i++
            val items = mutableListOf<OJSON>()
            skipSpace()
            if (eat(']')) return Arr(items)
            while (true) {
                skipSpace()
                items += value() ?: return null
                skipSpace()
                if (eat(',')) continue
                return if (eat(']')) Arr(items) else null
            }
        }

        private fun number(): OJSON? {
            val start = i
            while (i < s.length && s[i] in "+-0123456789.eE") i++
            return s.substring(start, i).toDoubleOrNull()?.let(::Num)
        }

        private fun str(): String? {
            if (!eat('"')) return null
            val out = StringBuilder()
            while (i < s.length) {
                val c = s[i++]
                if (c == '"') return out.toString()
                if (c != '\\') {
                    out.append(c)
                    continue
                }
                if (i >= s.length) return null
                when (val e = s[i++]) {
                    'n' -> out.append('\n')
                    't' -> out.append('\t')
                    'r' -> out.append('\r')
                    'b' -> out.append('\b')
                    'f' -> out.append('\u000C')
                    'u' -> {
                        val unit = hex4() ?: return null
                        if (unit.isHighSurrogate() && i + 1 < s.length && s[i] == '\\' && s[i + 1] == 'u') {
                            i += 2
                            // A high surrogate must be followed by a low one.
                            val low = hex4()?.takeIf { it.isLowSurrogate() } ?: return null
                            out.append(unit).append(low)
                        } else if (!unit.isSurrogate()) {
                            out.append(unit)
                        }
                    }
                    else -> out.append(e)
                }
            }
            return null
        }

        private fun hex4(): Char? {
            if (i + 4 > s.length) return null
            val digits = s.substring(i, i + 4)
            if (digits.any { it.code > 127 }) return null
            val code = digits.toIntOrNull(16)?.takeIf { it >= 0 } ?: return null
            i += 4
            return code.toChar()
        }

        companion object {
            /** Model-written data never nests this deep; past it the parser would risk the stack. */
            const val MAX_DEPTH = 64
        }
    }
}
