package io.github.ibd_tools.ibdhealth

import java.util.Locale

/**
 * Selection of the lab series for Trends: preferably via LOINC, otherwise via the name (with exclusions against urine, HbA1c
 * and ratio values). [unit] = target unit for values compared in the signal rules (null = unit unchanged,
 * only the lab's flags count).
 */
class LabSpec(
    val label: String, val loincs: Set<String>, val nameStarts: List<String>, val excludes: List<String> = emptyList(),
    val unit: String? = null,
)

object LabSpecs {
    private val COMMON = listOf("urin", "harn", "quotient", "ratio", "/krea", "index")
    val CALPRO = LabSpec("Calprotectin", setOf("38445-3", "100747-3"), listOf("calprotectin"), COMMON, "ug/g")
    val CRP = LabSpec("CRP", setOf("1988-5", "76486-0", "11039-5"), listOf("crp", "c-reaktives", "c-reactive"), COMMON + "anti", "mg/L")
    val LEUKO = LabSpec("Leukozyten", setOf("6690-2", "26464-8"), listOf("leukozyten"), COMMON + listOf("ester", "diff", "neutro", "lympho", "mono"))
    val THROMBO = LabSpec("Thrombozyten", setOf("777-3", "26515-7"), listOf("thrombozyten"), COMMON + listOf("mpv", "volumen", "antik", "ak"))
    val ALBUMIN = LabSpec("Albumin", setOf("1751-7", "2862-1"), listOf("albumin"), COMMON + listOf("mikro", "globulin", "präalbumin", "prealbumin", "elektro"))
    val HB = LabSpec("Hämoglobin", setOf("718-7", "20509-6"), listOf("hämoglobin", "haemoglobin", "hemoglobin", "hb"),
        COMMON + listOf("a1c", "hba", "glyk", "mch", "fetal", "hbf", "hbe", "hba2", "variant"))
    val FERRITIN = LabSpec("Ferritin", setOf("2276-4", "20567-4"), listOf("ferritin"), COMMON + listOf("log", "rezeptor", "receptor"), "ug/L")
    val TSAT = LabSpec("Transferrinsättigung", setOf("2502-3", "14801-5"),
        listOf("transferrinsättigung", "transferrin-sättigung", "transferrinsaettigung", "transferrin saturation", "eisensättigung", "iron saturation", "tsat"), COMMON, "%")
}

/** 1 µg/g = 1 mg/kg: the unit as the lab wrote it, if the number is the same in both; otherwise null. */
fun calproUnitAsWritten(series: List<LabSeries>): String? =
    series.filter { matchesSpec(it.name, it.loinc, LabSpecs.CALPRO) }.maxByOrNull { it.latest.date }?.shownUnit?.takeIf { it == "mg/kg" || it == "µg/g" }

/** Does the series match the specification? LOINC takes precedence; otherwise name prefix (lowercased) without exclusion words. */
fun matchesSpec(name: String, loinc: String?, spec: LabSpec): Boolean {
    if (loinc != null && loinc in spec.loincs) return true
    val n = name.trim().lowercase(Locale.ROOT)
    if (spec.excludes.any { it in n }) return false
    return spec.nameStarts.any { st -> n.startsWith(st) && (st.length > 3 || n.length == st.length || !n[st.length].isLetter()) }
}

private fun pointHigh(p: LabPoint, v: Double): Boolean =
    p.refHigh?.let { isHigh(v, p.comparator, it) } ?: ((p.flag == "H" || p.flag == "HH") && p.comparator?.startsWith("<") != true)
private fun pointLow(p: LabPoint, v: Double): Boolean =
    p.refLow?.let { isLow(v, p.comparator, it) } ?: ((p.flag == "L" || p.flag == "LL") && p.comparator?.startsWith(">") != true)

/**
 * Best series for the specification (most numeric points) as samples. With a target unit, conversion goes via Ucum.kt
 * (CRP mg/dl → mg/l); if the unit cannot be converted, the series is discarded. Censored values („<0,6“)
 * remain as samples with [LabSample.censored].
 */
fun pickLab(series: List<LabSeries>, spec: LabSpec): Pair<LabSeries, List<LabSample>>? {
    val cands = series.filter { it.numeric && matchesSpec(it.name, it.loinc, spec) }
        .sortedByDescending { s -> s.points.count { it.value != null } }
    for (s in cands) {
        val f = if (spec.unit == null) 1.0 else Ucum.convertFactor(s.unit, spec.unit) ?: continue
        val smp = s.points.mapNotNull { p ->
            val v = p.value ?: return@mapNotNull null
            val hi = p.refHigh?.times(f)
            val lo = p.refLow?.times(f)
            val cens = p.censored
            LabSample(p.date, v * f, pointHigh(p, v), hi, pointLow(p, v), cens, lo, p.comparator)
        }
        if (smp.isNotEmpty()) return s to smp
    }
    return null
}

/** All numeric points of a series as samples in the original unit (for custom lab tracks). */
fun labSamplesOf(s: LabSeries): List<LabSample> = s.points.mapNotNull { p ->
    val v = p.value ?: return@mapNotNull null
    val cens = p.censored
    LabSample(p.date, v, pointHigh(p, v), p.refHigh, pointLow(p, v), cens, p.refLow, p.comparator)
}
