package io.github.ibd_tools.ibdhealth

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Electrophoresis: labs print the fractions as a share in % (without LOINC mapping). If the same report also contains
 * total protein, the app adds the absolute fraction (g/l = % × total protein / 100) as a derived row, marked
 * “berechnet” in the review view. The absolute fraction has its own parameter in loinc.csv (…-Globulin absolut, g/L).
 * Reference: always stays empty. The product of the reference limits of share and total protein is statistically not a
 * reference range of the absolute fraction; the app does not invent one.
 */
object ElphDerive {
    /** Target of the share in % → (row name of the absolute fraction in mapping.csv, target of the absolute fraction). */
    private val FRACTIONS: Map<String, Pair<String, String>> = listOf(
        "Albumin", "alpha-1-Globulin", "alpha-2-Globulin", "beta-1-Globulin", "beta-2-Globulin", "gamma-Globulin",
    ).associate { n -> "Elektrophorese-$n" to ("$n absolut (berechnet)" to "Elektrophorese-$n absolut") }

    private const val TOTAL = "Gesamteiweiß"

    private fun num(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()
    private fun fmt(d: Double): String = BigDecimal(d).setScale(1, RoundingMode.HALF_UP).toPlainString()

    /** Factor unit → g/l (g/dl = 10, g/l = 1), null for an unknown unit. */
    private fun toGramPerLitre(unit: String): Double? = when (ParamMatcher.normUnit(unit)) { "g/l" -> 1.0; "g/dl" -> 10.0; else -> null }

    private fun zielOf(r: BefundRow, m: ParamMatcher): String =
        r.ziel.ifEmpty { m.match(r.name, r.einheit, r.referenz, r.wert, r.labor).best?.ziel.orEmpty() }

    /**
     * Derived rows for all shares in % for which total protein was read on the same report (same page or elsewhere
     * in the report). Absolute rows that already exist (printed by the lab or derived earlier) are not duplicated.
     */
    fun derive(rows: List<BefundRow>, m: ParamMatcher): List<BefundRow> {
        val zs = rows.map { zielOf(it, m) }
        val ti = zs.indexOf(TOTAL)
        if (ti < 0) return emptyList()
        val total = rows[ti]
        val tp = num(total.wert) ?: return emptyList()
        val tf = toGramPerLitre(total.einheit) ?: return emptyList()
        val tGl = tp * tf
        if (tGl <= 0) return emptyList()
        val have = zs.toSet()
        val out = ArrayList<BefundRow>()
        for ((i, r) in rows.withIndex()) {
            val (name, ziel) = FRACTIONS[zs[i]] ?: continue
            if (ziel in have || out.any { it.name == name }) continue
            if (ParamMatcher.normUnit(r.einheit) != "%") continue
            val pct = num(r.wert) ?: continue
            val abs = pct * tGl / 100
            out += BefundRow(r.seite, name, fmt(abs), "", "", "g/l",
                berechnet = "${r.wert.trim()} % × ${total.wert.trim()} ${total.einheit.trim()} / 100")
        }
        return out
    }
}
