package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.sqrt

enum class StoolPeriod(@StringRes val labelRes: Int) {
    DAY(R.string.stool_stats_period_day), WEEK(R.string.stool_stats_period_week), MONTH(R.string.stool_stats_period_month)
}

/** A recorded day: with a bowel movement, or marked as one without (other days do not exist here: "not recorded", never 0). */
data class DayStat(val date: LocalDate, val stools: Int, val bristolSum: Int, val high: Int, val blood: Boolean, val mucus: Boolean = false)

data class SymptomAgg(val count: Int, val maxIntensity: Int)

/**
 * Key figures of a period (day, ISO week Mon–Sun, calendar month), over recorded days only.
 * [bloodDays] and [mucusDays] also count days on which they were recorded as a symptom ([FindingDays]).
 * [totalDays] = days of the period, for the current period only up to today.
 */
data class PeriodStat(
    val start: LocalDate,
    val end: LocalDate,
    val totalDays: Int,
    val recordedDays: Int,
    val stoolCount: Int,
    val meanBristol: Double?,
    val sdBristol: Double?,
    val stoolsPerRecordedDay: Double?,
    val highPerRecordedDay: Double?,
    val bloodDays: Int,
    val mucusDays: Int = 0,
    val symptomDays: Int,
    /** Without blood and mucus, which have their own counts above. */
    val symptoms: Map<String, SymptomAgg>,
    val sdStoolsPerRecordedDay: Double? = null,
    val sdHighPerRecordedDay: Double? = null,
    val symptomFreeDays: Int = 0,
    /** Highest fatigue value from 0 to 4; null = not recorded. Its own scale, so it is not among [symptoms]. */
    val fatigue: Int? = null,
) {
    /** E.g. „5/7 Tage“ */
    val daysLabel: UiText get() = UiText(R.string.stool_stats_days, recordedDays, totalDays)
}

object StoolStats {
    /** Local date of the entry in its own time zone. */
    fun localDate(time: Long, zoneId: String, fallback: ZoneId = ZoneId.systemDefault()): LocalDate =
        Instant.ofEpochMilli(time).atZone(zoneOrDefault(zoneId, fallback)).toLocalDate()

    /** Daily values; tombstones excluded. Only days with at least one bowel movement and those of [noStool] ([DayMarks.noStool]). */
    fun perDay(stools: List<StoolEntry>, threshold: Int, fallback: ZoneId = ZoneId.systemDefault(), noStool: Set<LocalDate> = emptySet()): java.util.TreeMap<LocalDate, DayStat> {
        val m = java.util.TreeMap<LocalDate, DayStat>()
        for (e in stools) {
            if (e.deleted) continue
            val d = localDate(e.time, e.zoneId, fallback)
            val c = m[d]
            m[d] = DayStat(d, (c?.stools ?: 0) + 1, (c?.bristolSum ?: 0) + e.bristol,
                (c?.high ?: 0) + if (e.bristol >= threshold) 1 else 0, (c?.blood ?: false) || e.blood, (c?.mucus ?: false) || e.mucus)
        }
        for (d in noStool) if (d !in m) m[d] = DayStat(d, 0, 0, 0, false)
        return m
    }

    fun periodStart(d: LocalDate, p: StoolPeriod): LocalDate = when (p) {
        StoolPeriod.DAY -> d
        StoolPeriod.WEEK -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        StoolPeriod.MONTH -> d.withDayOfMonth(1)
    }

    fun periodEnd(start: LocalDate, p: StoolPeriod): LocalDate = when (p) {
        StoolPeriod.DAY -> start
        StoolPeriod.WEEK -> start.plusDays(6)
        StoolPeriod.MONTH -> start.with(TemporalAdjusters.lastDayOfMonth())
    }

    /** The last [count] periods up to and including the one containing [today] (oldest first). */
    fun bucketStarts(p: StoolPeriod, today: LocalDate, count: Int): List<LocalDate> {
        val cur = periodStart(today, p)
        return (count - 1 downTo 0).map { k ->
            when (p) {
                StoolPeriod.DAY -> cur.minusDays(k.toLong())
                StoolPeriod.WEEK -> cur.minusWeeks(k.toLong())
                StoolPeriod.MONTH -> cur.minusMonths(k.toLong())
            }
        }
    }

    fun defaultCount(p: StoolPeriod): Int = when (p) { StoolPeriod.DAY -> 14; StoolPeriod.WEEK -> 12; StoolPeriod.MONTH -> 12 }

    fun aggregate(
        stools: List<StoolEntry>, symptoms: List<SymptomEntry>, period: StoolPeriod, today: LocalDate,
        threshold: Int, count: Int = defaultCount(period), fallback: ZoneId = ZoneId.systemDefault(),
        marks: DayMarks = DayMarks.NONE, fatigue: List<FatigueEntry> = emptyList(),
    ): List<PeriodStat> {
        val live = stools.filter { !it.deleted }
        val days = perDay(live, threshold, fallback, marks.noStool)
        val found = FindingDays.of(stools, symptoms, fallback)
        val tired = Fatigue.counted(fatigue, marks.symptomFree)
        // Individual values per period for mean/SD (over all bowel movements of the recorded days)
        val bristolsByStart = HashMap<LocalDate, MutableList<Int>>()
        for (e in live) {
            val s = periodStart(localDate(e.time, e.zoneId, fallback), period)
            bristolsByStart.getOrPut(s) { ArrayList() }.add(e.bristol)
        }
        val symByStart = HashMap<LocalDate, MutableList<Pair<LocalDate, SymptomEntry>>>()
        for (e in symptoms) {
            if (e.deleted) continue
            val d = localDate(e.time, e.zoneId, fallback)
            symByStart.getOrPut(periodStart(d, period)) { ArrayList() }.add(d to e)
        }
        return bucketStarts(period, today, count).map { s ->
            val end = periodEnd(s, period)
            val last = if (end.isAfter(today)) today else end
            val total = (ChronoUnit.DAYS.between(s, last) + 1).toInt().coerceAtLeast(0)
            val recorded = days.subMap(s, true, end, true).values
            val bs = bristolsByStart[s].orEmpty()
            val n = recorded.size
            val mean = if (bs.isEmpty()) null else bs.sum().toDouble() / bs.size
            val sd = if (bs.size < 2 || mean == null) null
                else sqrt(bs.sumOf { (it - mean) * (it - mean) } / (bs.size - 1))
            val sy = symByStart[s].orEmpty()
            val agg = LinkedHashMap<String, SymptomAgg>()
            for ((_, e) in sy) {
                if (Finding.of(e.category) != null) continue
                val c = agg[e.category]
                agg[e.category] = SymptomAgg((c?.count ?: 0) + 1, maxOf(c?.maxIntensity ?: 0, e.intensity))
            }
            val meanStools = if (n == 0) null else recorded.sumOf { it.stools }.toDouble() / n
            val meanHigh = if (n == 0) null else recorded.sumOf { it.high }.toDouble() / n
            val sdStools = if (n < 2 || meanStools == null) null
                else sqrt(recorded.sumOf { (it.stools - meanStools) * (it.stools - meanStools) } / (n - 1))
            val sdHigh = if (n < 2 || meanHigh == null) null
                else sqrt(recorded.sumOf { (it.high - meanHigh) * (it.high - meanHigh) } / (n - 1))
            PeriodStat(
                start = s, end = end, totalDays = total, recordedDays = n, stoolCount = bs.size,
                meanBristol = mean, sdBristol = sd,
                stoolsPerRecordedDay = meanStools,
                highPerRecordedDay = meanHigh,
                bloodDays = found.blood.count { it in s..end },
                mucusDays = found.mucus.count { it in s..end },
                symptomDays = (sy.map { it.first } + found.any.filter { it in s..end }).distinct().size,
                symptoms = agg,
                sdStoolsPerRecordedDay = sdStools,
                sdHighPerRecordedDay = sdHigh,
                symptomFreeDays = marks.symptomFree.count { !it.isBefore(s) && !it.isAfter(end) },
                fatigue = tired.filterKeys { it in s..end }.values.maxOrNull(),
            )
        }
    }
}
