package io.github.ibd_tools.ibdhealth

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Figures for the PDF summary. Pure; only counts and measured values, no assessment. */
object DoctorSummary {
    data class LabRow(val name: String, val unit: String, val ref: String, val points: List<LabPoint>)
    data class StoolMonth(val month: YearMonth, val loggedDays: Int, val total: Int, val bloodDays: Int, val loose: Int,
                          val nightDays: Int = 0, val urgentDays: Int = 0, val lateDays: Int = 0) {
        /** Per day with an entry or marked as one without a bowel movement: other days may simply not have been logged. */
        val perDay: Double? get() = if (loggedDays == 0) null else total.toDouble() / loggedDays
    }
    /** [meanIntensity] is null if blood or mucus was only ticked on bowel movements, which have no intensity. */
    data class SymptomRow(val category: String, val days: Int, val meanIntensity: Double?)

    private val DEFAULTS = listOf("crp", "c-reaktives", "calprotectin", "hämoglobin", "haemoglobin", "ferritin", "albumin", "leukozyten", "thrombozyten")

    private fun inRange(d: LocalDate, from: LocalDate, to: LocalDate) = !d.isBefore(from) && !d.isAfter(to)

    /** Series preselected for the summary: common IBD markers and whatever was last abnormal in the period. */
    fun preselect(series: List<LabSeries>, from: LocalDate, to: LocalDate): Set<String> = series.filter { s ->
        val p = s.points.filter { inRange(it.date, from, to) }
        p.isNotEmpty() && (p.last().abnormal || DEFAULTS.any { s.name.lowercase().startsWith(it) })
    }.mapTo(LinkedHashSet()) { it.key }

    fun labs(series: List<LabSeries>, keys: Set<String>, from: LocalDate, to: LocalDate): List<LabRow> = series.filter { it.key in keys }.mapNotNull { s ->
        val p = s.points.filter { inRange(it.date, from, to) }
        if (p.isEmpty()) return@mapNotNull null
        val r = p.lastOrNull { it.hasRef }
        val ref = when {
            r == null -> ""
            r.refLow != null && r.refHigh != null -> "${fmtShown(r.refLow)}–${fmtShown(r.refHigh)}"
            r.refHigh != null -> "≤ ${fmtShown(r.refHigh)}"
            else -> "≥ ${fmtShown(r.refLow!!)}"
        }
        LabRow(displayName(s), s.unit, ref, p)
    }

    private fun day(time: Long, zone: String): LocalDate = Instant.ofEpochMilli(time).atZone(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault())).toLocalDate()

    fun stools(l: List<StoolEntry>, from: LocalDate, to: LocalDate, noStool: Set<LocalDate> = emptySet(), symptoms: List<SymptomEntry> = emptyList()): List<StoolMonth> {
        val entries = l.filter { !it.deleted }.map { day(it.time, it.zoneId) to it }.filter { inRange(it.first, from, to) }.groupBy { YearMonth.from(it.first) }
        val zero = noStool.filter { inRange(it, from, to) }.groupBy { YearMonth.from(it) }
        val blood = FindingDays.of(l, symptoms).blood.filter { inRange(it, from, to) }.groupBy { YearMonth.from(it) }
        return (entries.keys + zero.keys + blood.keys).sorted().map { m ->
            val e = entries[m].orEmpty()
            StoolMonth(m, e.distinctBy { it.first }.size + zero[m].orEmpty().size, e.size, blood[m].orEmpty().size,
                e.count { it.second.bristol >= 6 }, tickedDays(e) { it.night }, tickedDays(e) { it.urgent }, tickedDays(e) { it.late })
        }
    }

    /** Blood and mucus: one row each, with the days ticked on a bowel movement included. */
    fun symptoms(l: List<SymptomEntry>, from: LocalDate, to: LocalDate, stools: List<StoolEntry> = emptyList()): List<SymptomRow> {
        val live = l.filter { !it.deleted }.map { day(it.time, it.zoneId) to it }.filter { inRange(it.first, from, to) }
        val found = FindingDays.of(stools, l)
        fun row(f: Finding, category: String, days: Set<LocalDate>): SymptomRow? {
            val n = days.count { inRange(it, from, to) }
            val own = live.filter { Finding.of(it.second.category) == f }.map { it.second.intensity }
            return if (n == 0) null else SymptomRow(category, n, if (own.isEmpty()) null else own.average())
        }
        return (live.filter { Finding.of(it.second.category) == null }.groupBy { it.second.category }
            .map { (c, e) -> SymptomRow(c, e.distinctBy { it.first }.size, e.map { it.second.intensity }.average()) } +
            listOfNotNull(row(Finding.BLOOD, "Blut", found.blood), row(Finding.MUCUS, "Schleim", found.mucus))).sortedByDescending { it.days }
    }

    fun flares(l: List<Flare>, from: LocalDate, to: LocalDate): List<Flare> =
        l.filter { !it.deleted && !it.start.isAfter(to) && !(it.end ?: to).isBefore(from) }.sortedByDescending { it.start }
    fun therapies(l: List<Therapy>, from: LocalDate, to: LocalDate): List<Therapy> =
        l.filter { !it.start.isAfter(to) && !(it.end ?: to).isBefore(from) }.sortedByDescending { it.start }
}
