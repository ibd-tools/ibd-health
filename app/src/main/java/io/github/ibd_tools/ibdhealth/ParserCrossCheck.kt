package io.github.ibd_tools.ibdhealth

/**
 * Cross-check during import: the same OCR words additionally run through the AnchorParser. If it reads a different
 * value, unit or reference for the same parameter (same normalised name on the same page),
 * the main parser's row is marked as „uneinig“. Nothing is ever adopted; if the row is missing in the
 * cross-check, there is no marking (the AnchorParser finds fewer rows, which is no indication of an error).
 *
 * The mark is only a hint.
 */
object ParserCrossCheck {
    private fun nVal(s: String): String {
        val t = s.trim().replace(',', '.')
        return t.toDoubleOrNull()?.toString() ?: t.lowercase()
    }

    private fun nRef(s: String): String {
        var t = s.replace(',', '.').replace('−', '-').replace('–', '-').filter { !it.isWhitespace() }.lowercase()
        t = t.replaceFirst(Regex("^(bis|<=|≤)"), "<").replaceFirst(Regex("^(ab|>=|≥)"), ">")
        return t
    }

    private val refNum = Regex("""\d+(?:\.\d+)?""")

    /**
     * Same reference, ignoring punctuation and order of a stray flag: equal normalised text, or the same
     * unsigned number sequence and the same comparators. Covers e.g. „- 100 300“ (low flag absorbed into the
     * reference by the AnchorParser) vs. „100 - 300“.
     * Cost: „-2 - 2“ and „2 - 2“ count as equal (reference only; value and unit are still compared).
     */
    internal fun sameRef(a: String, b: String): Boolean {
        val na = nRef(a); val nb = nRef(b)
        if (na == nb) return true
        // numbers from the raw text: nRef drops whitespace, which would merge „- 10 20“ into 1020
        fun nums(t: String) = refNum.findAll(t.replace(',', '.')).map { it.value.toDouble() }.toList()
        fun cmps(t: String) = t.filter { it == '<' || it == '>' }.toSet()
        return nums(a).isNotEmpty() && nums(a) == nums(b) && cmps(na) == cmps(nb)
    }

    /** Differences of a row compared with the cross-check, empty = in agreement. */
    fun differences(main: BefundRow, other: BefundRow): List<String> = buildList {
        if (nVal(main.wert) != nVal(other.wert)) add(ParserText.of(ParserText.Msg.CROSS_VALUE, other.wert))
        if (ParamMatcher.normUnit(main.einheit) != ParamMatcher.normUnit(other.einheit)) add(ParserText.of(ParserText.Msg.CROSS_UNIT, other.einheit))
        if (!sameRef(main.referenz, other.referenz)) add(ParserText.of(ParserText.Msg.CROSS_REF, other.referenz))
    }

    /** Marks rows in [main] that contradict the cross-check [check] (same page order). */
    fun annotate(main: List<BefundPage>, check: List<BefundPage>): List<BefundPage> =
        main.mapIndexed { i, p ->
            val other = check.getOrNull(i) ?: return@mapIndexed p
            if (other.rows.isEmpty()) return@mapIndexed p
            val byName = other.rows.groupBy { ParamMatcher.normName(it.name) }
            p.copy(rows = p.rows.map { r ->
                val cands = byName[ParamMatcher.normName(r.name)] ?: return@map r
                // rows with the same name (e.g. repeats): in agreement if one of them matches
                if (cands.any { differences(r, it).isEmpty() }) return@map r
                r.copy(uneinig = ParserText.of(ParserText.Msg.CROSS_CHECK, differences(r, cands.first()).joinToString(", ")))
            })
        }
}
