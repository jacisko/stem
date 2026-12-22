package sk.awantech.stem.core.markdown

/**
 * Phone numbers in a reply, so a tap can offer to call. Same shapes and same narrowness as
 * src/shared/phone-links.ts (dates, versions, ids and prices never match); change both together.
 */
object PhoneLinks {
    private const val WORD = """\p{L}\p{M}\p{Nd}\p{Pc}"""
    private const val D = """\p{Nd}"""

    private val regex = Regex(
        """(?<![$WORD/.+=:-])(?:\+$D{1,3}(?:[ .-]?\(?$D{1,4}\)?){2,6}|\(?0$D{1,4}\)?(?:[ .-]$D{2,4}){2,4}""" +
            """|\($D{3}\) ?$D{3}[ .-]$D{4}|$D{3}[.-]$D{3}[.-]$D{4})(?![$WORD/-]|[.,:]$D)""",
    )

    /** Each number's range in [text] and its tel: URL. */
    fun find(text: String): List<Pair<IntRange, String>> = regex.findAll(text).mapNotNull { m ->
        val digits = m.value.filter { it in '0'..'9' }
        if (digits.length !in 8..15) return@mapNotNull null
        m.range to "tel:${if (m.value.startsWith("+")) "+" else ""}$digits"
    }.toList()
}
