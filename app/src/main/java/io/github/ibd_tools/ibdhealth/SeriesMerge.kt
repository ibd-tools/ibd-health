package io.github.ibd_tools.ibdhealth

import java.math.BigDecimal

/**
 * Merges series of the same parameter that are stored under different keys
 * (e.g. an imported local code and "loinc:<code>" after confirmation in the app).
 * Display/data layer only, writes nothing to Health Connect.
 */
object SeriesMerge {
    private const val DERIVED_SUFFIX = " (berechnet)"

    private fun nameKey(name: String) = ParamMatcher.normName(name.removeSuffix(DERIVED_SUFFIX))

    fun merge(series: List<LabSeries>): List<LabSeries> {
        // Groups: same normalized name + compatible unit; input order is preserved.
        val groups = ArrayList<MutableList<LabSeries>>()
        val byName = HashMap<String, MutableList<MutableList<LabSeries>>>()
        for (s in series) {
            if (s.key.startsWith("derived:") || s.points.isEmpty()) { groups.add(mutableListOf(s)); continue }
            val nk = nameKey(s.name)
            if (nk.isEmpty()) { groups.add(mutableListOf(s)); continue }
            val cands = byName.getOrPut(nk) { ArrayList() }
            val g = cands.firstOrNull { compatible(it[0].unit, s.unit) }
            if (g != null) g.add(s) else {
                val n = mutableListOf(s); cands.add(n); groups.add(n)
            }
        }
        return groups.map { if (it.size == 1) it[0] else mergeGroup(it) }
    }

    private fun compatible(a: String, b: String): Boolean =
        a == b || (a.isNotBlank() && b.isNotBlank() && Fhir.unitsEquivalent(a, b))

    private fun mergeGroup(g: List<LabSeries>): LabSeries {
        val keyOwner = g.maxWith(
            compareBy<LabSeries>({ it.points.size }, { if (it.key.startsWith("loinc:")) 1 else 0 })
        )
        val newest = g.maxWith(
            compareBy<LabSeries>({ it.points.last().date }, { it.points.size }, { if (it.loinc != null) 1 else 0 })
        )
        val unit = newest.unit
        val pts = g.flatMap { s -> if (s.unit == unit) s.points else s.points.map { convert(it, s.unit, unit) } }
            .groupBy { it.date to it.display }
            .map { (_, same) ->
                // On a tie the own point wins (editable/deletable, hcRef known)
                same.maxWith(compareBy<LabPoint>({ (if (it.hasRef) 2 else 0) + (if (it.flag != null) 1 else 0) }, { if (it.own && it.hcRef != null) 1 else 0 }))
            }
            .sortedBy { it.date }
        val cats = g.flatMap { it.categories }.distinct()
            .let { c -> if (c.size > 1) c.filter { it != NO_CATEGORY } else c }
        return LabSeries(
            key = keyOwner.key,
            name = newest.name,
            loinc = newest.loinc ?: g.firstNotNullOfOrNull { it.loinc },
            unit = unit,
            categories = cats.ifEmpty { listOf(NO_CATEGORY) },
            points = pts,
        )
    }

    private fun convert(p: LabPoint, from: String, to: String): LabPoint {
        val f = Fhir.unitFactor(from, to) ?: return p
        fun cv(v: Double?) = v?.let { BigDecimal.valueOf(it * f).round(java.math.MathContext(12)).toDouble() }
        val v = cv(p.value)
        return p.copy(
            value = v,
            display = if (v != null) (p.comparator ?: "") + fmt(v) else p.display,
            refLow = cv(p.refLow),
            refHigh = cv(p.refHigh),
        )
    }
}
