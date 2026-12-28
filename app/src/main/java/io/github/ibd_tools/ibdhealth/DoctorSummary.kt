package io.github.ibd_tools.ibdhealth

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** Figures for the PDF summary. Pure; only counts and measured values, no assessment. */
object DoctorSummary {
    data class LabRow(val name: String, val unit: String, val ref: String, val points: List<LabPoint>,
                      /** Points measured by another laboratory than the one before, where that counts, see [labs]. */ val changes: Set<Int> = emptySet()) {
        /** The numeric points, separated where the laboratory changed. */
        fun segments(): List<List<LabPoint>> {
            val out = arrayListOf(ArrayList<LabPoint>())
            points.forEachIndexed { i, p -> if (i in changes && out.last().isNotEmpty()) out += ArrayList<LabPoint>(); if (p.value != null) out.last() += p }
            return out.filter { it.isNotEmpty() }
        }
    }
    data class StoolMonth(val month: YearMonth, val loggedDays: Int, val total: Int, val bloodDays: Int, val loose: Int,
                          val nightDays: Int = 0, val urgentDays: Int = 0, val lateDays: Int = 0) {
        /** Per day with an entry or marked as one without a bowel movement: other days may simply not have been logged. */
        val perDay: Double? get() = if (loggedDays == 0) null else total.toDouble() / loggedDays
    }
    /** [meanIntensity] is null if blood or mucus was only ticked on bowel movements, which have no intensity. */
    data class SymptomRow(val category: String, val days: Int, val meanIntensity: Double?)

    private val DEFAULTS = listOf("crp", "c-reaktives", "calprotectin", "hämoglobin", "haemoglobin", "ferritin", "albumin", "leukozyten", "thrombozyten")

    private val SPECS = listOf(LabSpecs.CRP, LabSpecs.CALPRO, LabSpecs.HB, LabSpecs.ALBUMIN, LabSpecs.LEUKO, LabSpecs.THROMBO)
    /** Stored names of the same markers, for the English names in [EnglishTests]. */
    private val STORED = setOf("CRP", "Calprotectin", "Hämoglobin", "Ferritin", "Albumin", "Leukozyten", "Thrombozyten")
    private fun isDefault(s: LabSeries) = DEFAULTS.any { s.name.lowercase().startsWith(it) } || SPECS.any { matchesSpec(s.name, s.loinc, it) } || EnglishTests.find(s.name).any { it.ziel in STORED }

    private fun inRange(d: LocalDate, from: LocalDate, to: LocalDate) = !d.isBefore(from) && !d.isAfter(to)

    /** Series preselected for the summary: common IBD markers and whatever was last abnormal in the period. */
    fun preselect(series: List<LabSeries>, from: LocalDate, to: LocalDate): Set<String> = series.filter { s ->
        val p = s.points.filter { inRange(it.date, from, to) }
        p.isNotEmpty() && (p.last().abnormal || isDefault(s))
    }.mapTo(LinkedHashSet()) { it.key }

    /** Calprotectin methods differ too much between laboratories, so a change always counts there; for the others only if the user does not ignore it ([opts]). */
    fun labs(series: List<LabSeries>, keys: Set<String>, from: LocalDate, to: LocalDate, opts: Stats.Opts = Stats.Opts()): List<LabRow> = series.filter { it.key in keys }.mapNotNull { s ->
        val p = s.points.filter { inRange(it.date, from, to) }
        if (p.isEmpty()) return@mapNotNull null
        val r = p.lastOrNull { it.hasRef }
        val ref = when {
            r == null -> ""
            r.refLow != null && r.refHigh != null -> "${fmtShown(r.refLow)}–${fmtShown(r.refHigh)}"
            r.refHigh != null -> "≤ ${fmtShown(r.refHigh)}"
            else -> "≥ ${fmtShown(r.refLow!!)}"
        }
        val o = if (matchesSpec(s.name, s.loinc, LabSpecs.CALPRO)) opts.copy(ignoreLabChanges = false) else opts
        LabRow(displayName(s), s.unit, ref, p, (1 until p.size).filterTo(HashSet()) { !Stats.sameSource(p[it - 1], p[it], o) })
    }

    /** First and last weight, and the lowest and highest in between if they differ from both as printed: a loss that has been made up for must not disappear. */
    data class Weights(val first: DayVal, val last: DayVal, val lowest: DayVal?, val highest: DayVal?)
    fun weights(l: List<DayVal>): Weights? {
        val s = l.sortedBy { it.date }; val first = s.firstOrNull() ?: return null; val last = s.last()
        fun tenths(d: DayVal) = Math.round(d.v * 10)
        fun other(d: DayVal) = d.takeIf { tenths(it) != tenths(first) && tenths(it) != tenths(last) }
        return Weights(first, last, other(s.minBy { it.v }), other(s.maxBy { it.v }))
    }

    /** „<x“ and „>x“ right at the limit count like in [LabPoint.abnormal]. A flag without a direction ("A") leaves it to the range. */
    fun mark(p: LabPoint) = when (p.flag) {
        "H", "HH" -> "↑"; "L", "LL" -> "↓"
        null, "A", "AA" -> if (p.value != null && p.refHigh != null && isHigh(p.value, p.comparator, p.refHigh)) "↑" else if (p.value != null && p.refLow != null && isLow(p.value, p.comparator, p.refLow)) "↓" else "!"
        else -> "!"
    }

    /**
     * Rows of a table per page. [lead]: height of what must stand above the first row (title, headings), [repeat]: headings on each further
     * page, [free]: space left on the current page, [full]: on an empty one. An empty first range: begin on a new page.
     */
    fun pages(rows: List<Float>, lead: Float, repeat: Float, free: Float, full: Float): List<IntRange> {
        val out = ArrayList<IntRange>(); var from = 0; var left = free - lead
        rows.forEachIndexed { i, h ->
            if (h > left && (i > from || out.isEmpty() && free < full)) { out += from until i; left = full - if (i == 0) lead else repeat; from = i }
            left -= h
        }
        return out.apply { add(from until rows.size) }
    }

    /** Told apart by shape, for printing in black and white. A triangle points towards the unknown true value. */
    enum class Marker { DOT, RINGED, UP, DOWN }
    fun marker(p: LabPoint) = when {
        p.comparator?.startsWith("<") == true -> Marker.DOWN
        p.censored -> Marker.UP
        p.abnormal -> Marker.RINGED
        else -> Marker.DOT
    }
    /** Range of the y axis: all values and the limits of the last reference. */
    data class Scale(val low: Double, val high: Double, val ref: LabPoint?) {
        /** 0 = bottom, 1 = top. */
        fun at(v: Double) = if (high > low) (v - low) / (high - low) else 0.5
    }
    fun scale(points: List<LabPoint>): Scale? {
        val v = points.mapNotNull { it.value }; if (v.isEmpty()) return null
        val ref = points.lastOrNull { it.hasRef }; val all = v + listOfNotNull(ref?.refLow, ref?.refHigh)
        return Scale(all.min(), all.max(), ref)
    }
    /** Left edges of the labels for the first and last date: at their points, but inside [left]..[right] and never on top of each other. */
    fun dateLabels(x1: Float, w1: Float, x2: Float, w2: Float, left: Float, right: Float, gap: Float = 6f): Pair<Float, Float> {
        fun inside(x: Float, w: Float) = (x - w / 2).coerceAtMost(right - w).coerceAtLeast(left)
        var a = inside(x1, w1); var b = inside(x2, w2)
        if (a + w1 + gap > b) { b = (a + w1 + gap).coerceAtMost(right - w2); a = (b - gap - w1).coerceAtMost(a) }
        return a to b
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
    /** Current ones first. */
    fun therapies(l: List<Therapy>, from: LocalDate, to: LocalDate): List<Therapy> =
        l.filter { !it.start.isAfter(to) && !(it.end ?: to).isBefore(from) }.sortedWith(compareBy<Therapy> { it.end != null && it.end.isBefore(to) }.thenByDescending { it.start })
}
