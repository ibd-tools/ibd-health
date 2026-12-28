package io.github.ibd_tools.ibdhealth

import android.content.Context
import java.time.LocalDate

/** Days with this addition. 0 means not recorded: it is only ever ticked, never denied. */
internal fun tickedDays(l: List<Pair<LocalDate, StoolEntry>>, ticked: (StoolExtras) -> Boolean?): Int = l.filter { ticked(it.second.extras) == true }.distinctBy { it.first }.size

/** Seven days of the diary as plain counts for the PDF: no score, no assessment. */
object WeekSummary {
    const val DAYS = 7
    val PAIN = StoolDefaults.SYMPTOM_CATEGORIES.first()

    data class Week(
        val from: LocalDate, val to: LocalDate, val stoolDays: Int, val stools: Int, val loose: Int, val bloodDays: Int,
        val nightDays: Int, val urgentDays: Int, val lateDays: Int,
        /** Days with a symptom, blood or mucus, or marked as symptom-free. */
        val symptomDays: Int,
        /** Days whose strongest abdominal pain had intensity 1, 2, 3. */
        val painDays: List<Int>, val freeDays: Int,
        /** Days with fatigue 0, 1, 2, 3, 4. They are not part of [symptomDays]: a day with only this value says nothing about pain. */
        val fatigueDays: List<Int> = Fatigue.LEVELS.map { 0 },
    ) {
        val perDay: Double? get() = if (stoolDays == 0) null else stools.toDouble() / stoolDays
    }

    /** The [DAYS] days up to and including [to]. */
    fun week(stools: List<StoolEntry>, symptoms: List<SymptomEntry>, marks: DayMarks, to: LocalDate, fatigue: List<FatigueEntry> = emptyList()): Week {
        val from = to.minusDays(DAYS - 1L)
        fun inside(d: LocalDate) = !d.isBefore(from) && !d.isAfter(to)
        val st = stools.filter { !it.deleted }.map { StoolStats.localDate(it.time, it.zoneId) to it }.filter { inside(it.first) }
        val sy = symptoms.filter { !it.deleted }.map { StoolStats.localDate(it.time, it.zoneId) to it }.filter { inside(it.first) }
        val pain = sy.filter { it.second.category.equals(PAIN, true) }.groupBy({ it.first }, { it.second.intensity }).values.map { it.max() }
        val found = FindingDays.of(stools, symptoms)
        val free = marks.symptomFree.count(::inside)
        return Week(from, to, st.distinctBy { it.first }.size + marks.noStool.count(::inside), st.size, st.count { it.second.bristol >= 6 },
            found.blood.count(::inside), tickedDays(st) { it.night }, tickedDays(st) { it.urgent }, tickedDays(st) { it.late },
            (sy.map { it.first } + found.any.filter(::inside)).distinct().size + free, StoolDefaults.INTENSITY_RANGE.map { k -> pain.count { it == k } }, free,
            Fatigue.counted(fatigue, marks.symptomFree).filterKeys(::inside).values.let { v -> Fatigue.LEVELS.map { k -> v.count { it == k } } })
    }

    /** Label, last seven days, seven days before; the first row is the heading. Ends the day before [today], which is not over yet. */
    fun table(ctx: Context, stools: List<StoolEntry>, symptoms: List<SymptomEntry>, marks: DayMarks, today: LocalDate, fatigue: List<FatigueEntry> = emptyList()): List<List<String>> {
        val df = DATE_SHORT
        fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)
        val now = week(stools, symptoms, marks, today.minusDays(1), fatigue); val before = week(stools, symptoms, marks, now.from.minusDays(1), fatigue)
        val none = s(R.string.diary_not_recorded)
        fun row(label: Int, value: (Week) -> String?) = listOf(s(label), value(now) ?: none, value(before) ?: none)
        fun span(title: Int, w: Week) = s(title) + "\n" + df.format(w.from) + " – " + df.format(w.to)
        fun stool(w: Week, v: String) = v.takeIf { w.stoolDays > 0 }
        fun symptom(w: Week, v: String) = v.takeIf { w.symptomDays > 0 }
        fun ticked(n: Int) = if (n == 0) null else "$n"
        fun tired(w: Week) = w.fatigueDays.sum() > 0
        return listOfNotNull(
            listOf("", span(R.string.week_last, now), span(R.string.week_before, before)),
            row(R.string.week_stool_days) { s(R.string.week_of, it.stoolDays, DAYS) },
            row(R.string.week_per_day) { w -> w.perDay?.let { "%.1f".format(it) } },
            row(R.string.week_loose) { stool(it, s(R.string.week_of, it.loose, it.stools)) },
            row(R.string.week_blood) { w -> "${w.bloodDays}".takeIf { w.stoolDays > 0 || w.bloodDays > 0 } },
            row(R.string.diary_night) { ticked(it.nightDays) },
            row(R.string.diary_urgent) { ticked(it.urgentDays) },
            row(R.string.diary_late) { ticked(it.lateDays) },
            row(R.string.week_symptom_days) { s(R.string.week_of, it.symptomDays, DAYS) },
            row(R.string.week_pain) { symptom(it, it.painDays.joinToString(" / ")) },
            if (tired(now) || tired(before)) row(R.string.week_fatigue) { w -> w.fatigueDays.joinToString(" / ").takeIf { tired(w) } } else null,
            row(R.string.week_free) { symptom(it, "${it.freeDays}") },
        )
    }

    fun note(ctx: Context): String {
        val ref = Sources.GROUPS.flatMap { it.refs }.first { it.citation == R.string.sources_ref_lewis }
        return ctx.getString(R.string.week_note, ctx.getString(ref.citation) + " doi:" + ref.doi)
    }
}
