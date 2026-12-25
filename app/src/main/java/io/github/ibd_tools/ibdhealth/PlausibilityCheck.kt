package io.github.ibd_tools.ibdhealth

/**
 * Flags rows whose value is implausible on its own, independent of the cross-check. Nothing is changed; a reason
 * is appended to [BefundRow.uneinig], so the import screen requires the same per-row confirmation.
 *
 * Rules (heuristic, tuned on a small set of reports):
 *  1. Truncated value: "29." or ".5" (a decimal separator at the edge means a digit was lost).
 *  2. Order of magnitude: the mapping knows this name with the same unit and a range reference, and the value is
 *     above 5 × upper limit, or (for narrow ranges, lo ≥ hi/2, e.g. sodium) below half the lower limit. Every
 *     matching mapping entry must agree, so a name used in several labs only triggers when all say implausible.
 *  3. Reference is a bare integer and the unit is empty: typical when OCR splits "15.5" into value "15" and
 *     reference "5" (row-association error in tables without clear column gaps).
 *  4. Numbers inside the name and no unit: the unit/reference columns were merged into the name (e.g. a name ending
 *     in "39.51" or "% 14 634"), so the value column is suspect too. A number glued to letters ("B12", "A1c") does
 *     not count.
 */
object PlausibilityCheck {
    private val TRUNCATED_RE = Regex("""^\d+[.,]$|^[.,]\d+$""")
    private val PLAIN_NUM_RE = Regex("""^\d+(?:[.,]\d+)?$""")
    private val BARE_INT_RE = Regex("""^\d+$""")
    private val STANDALONE_NUM_RE = Regex("""(?<![\w.,])\d+(?:[.,]\d+)?(?![\w.,])""")

    private fun num(s: String): Double? = s.trim().takeIf { PLAIN_NUM_RE.matches(it) }?.replace(',', '.')?.toDoubleOrNull()

    /** Reasons why [r] looks implausible; empty = nothing found. */
    fun reasons(r: BefundRow, byName: Map<String, List<MapEntry>>): List<String> = buildList {
        val wert = r.wert.trim()
        if (TRUNCATED_RE.matches(wert)) add(ParserText.of(ParserText.Msg.TRUNCATED, wert))
        val v = num(wert)
        if (v != null) {
            val unit = ParamMatcher.normUnit(r.einheit)
            val ranges = byName[ParamMatcher.normName(r.name)].orEmpty()
                .filter { ParamMatcher.normUnit(it.labUnit) == unit && it.ref?.kind == "range" && it.ref.lo != null && it.ref.hi != null }
                .map { it.ref!!.lo!! to it.ref.hi!! }
            if (ranges.isNotEmpty() && ranges.all { (lo, hi) -> v > 5 * hi || (lo >= 0.5 * hi && v < lo / 2) }) {
                add(ParserText.of(ParserText.Msg.MAGNITUDE, wert, ranges.first().first.fmt(), ranges.first().second.fmt()))
            }
        }
        if (BARE_INT_RE.matches(r.referenz.trim()) && r.einheit.isBlank()) add(ParserText.of(ParserText.Msg.BARE_REF, r.referenz.trim()))
        else if (v != null && r.einheit.isBlank() && STANDALONE_NUM_RE.containsMatchIn(r.name)) add(ParserText.of(ParserText.Msg.NUMBERS_IN_NAME))
    }

    private fun Double.fmt() = java.math.BigDecimal.valueOf(this).stripTrailingZeros().toPlainString()

    fun annotate(pages: List<BefundPage>, m: ParamMatcher): List<BefundPage> {
        val byName = m.mapping.groupBy { ParamMatcher.normName(it.labName) }
        return pages.map { p ->
            p.copy(rows = p.rows.map { r ->
                val why = reasons(r, byName)
                if (why.isEmpty()) r
                else r.copy(uneinig = listOf(r.uneinig, ParserText.of(ParserText.Msg.PLAUSIBILITY, why.joinToString(", "))).filter { it.isNotEmpty() }.joinToString("; "))
            })
        }
    }
}
