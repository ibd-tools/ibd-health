package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Pure logic of the body tab (no Android), so that it can be checked as a JVM test. */

enum class Gran(@StringRes val labelRes: Int, val span: Int) {
    DAY(R.string.body_stats_gran_day, 30),
    WEEK(R.string.body_stats_gran_week, 26),
    MONTH(R.string.body_stats_gran_month, 12),
}

/** How daily values are combined into weeks/months. */
enum class Agg { MEAN, MIN, MAX }

data class DayVal(val date: LocalDate, val v: Double)

fun bucketStart(d: LocalDate, g: Gran): LocalDate = when (g) {
    Gran.DAY -> d
    Gran.WEEK -> d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    Gran.MONTH -> d.withDayOfMonth(1)
}

/** Combine daily values per week/month (days without a value are not counted). */
fun regroup(days: List<DayVal>, g: Gran, agg: Agg): List<DayVal> {
    val sorted = days.sortedBy { it.date }
    if (g == Gran.DAY) return sorted
    return sorted.groupBy { bucketStart(it.date, g) }.toSortedMap().map { (k, l) ->
        val vs = l.map { it.v }
        DayVal(k, when (agg) { Agg.MEAN -> vs.average(); Agg.MIN -> vs.min(); Agg.MAX -> vs.max() })
    }
}

data class Summary(val mean: Double, val min: Double, val max: Double, val n: Int)

fun summarize(points: List<DayVal>): Summary? {
    if (points.isEmpty()) return null
    val vs = points.map { it.v }
    return Summary(vs.average(), vs.min(), vs.max(), vs.size)
}

/** Mean of the last 7 calendar days (up to the latest value) and of the 7 days before; null if either is empty. */
fun weekDelta(days: List<DayVal>): Pair<Double, Double>? {
    if (days.isEmpty()) return null
    val end = days.maxOf { it.date }
    val a = days.filter { it.date > end.minusDays(7) }.map { it.v }
    val b = days.filter { it.date <= end.minusDays(7) && it.date > end.minusDays(14) }.map { it.v }
    if (a.isEmpty() || b.isEmpty()) return null
    return a.average() to b.average()
}

// ---- Sleep ----

enum class SleepStage { AWAKE, LIGHT, DEEP, REM, SLEEPING }

data class StageSeg(val stage: SleepStage, val minutes: Double)

data class SleepSess(val end: Instant, val durationMin: Double, val stages: List<StageSeg>)

data class SleepNight(
    val date: LocalDate,
    val totalMin: Double,
    /** null = the session delivered no sleep stages (not 0, otherwise it would distort means). */
    val deepMin: Double?,
    val lightMin: Double?,
    val remMin: Double?,
    val awakeMin: Double?,
)

/**
 * Per wake-up date, the longest session is the night (date = local end date); naps are not added.
 * Total sleep = sleep stages without "awake", without stages the session duration. Deep/light/REM only if the source
 * delivers such stages (only "asleep/awake" → missing instead of 0). Sessions under 20 minutes do not count.
 */
fun sleepNights(sessions: List<SleepSess>, zone: ZoneId): List<SleepNight> =
    sessions.filter { it.durationMin >= 20 }
        .groupBy { it.end.atZone(zone).toLocalDate() }
        .toSortedMap()
        .map { (date, l) ->
            val main = l.maxBy { it.durationMin }
            fun m(vararg st: SleepStage) = main.stages.filter { it.stage in st }.sumOf { it.minutes }
            val phases = main.stages.any { it.stage == SleepStage.DEEP || it.stage == SleepStage.LIGHT || it.stage == SleepStage.REM }
            val deep = m(SleepStage.DEEP)
            val light = m(SleepStage.LIGHT)
            val rem = m(SleepStage.REM)
            val total = if (main.stages.isEmpty()) main.durationMin else deep + light + rem + m(SleepStage.SLEEPING)
            SleepNight(
                date, total, deep.takeIf { phases }, light.takeIf { phases }, rem.takeIf { phases },
                m(SleepStage.AWAKE).takeIf { main.stages.isNotEmpty() },
            )
        }

/** Metric as in the lab list: mean of the last days against a longer baseline before them. */
class TrendStat(
    val recentMean: Double, val nRecent: Int,
    /** Median of the baseline's weekly means (without enough weeks: mean of the baseline days). */
    val baseMean: Double, val baseSd: Double?, val nBase: Int,
    val pct: Double?, val sigmas: Double?,
) {
    /** Enough recent days for a comparison: single days scatter far more than weekly means. No arrow: one week alone crosses 1 σ too often by chance. */
    val comparable: Boolean get() = nRecent >= MIN_WEEK_DAYS
}

/** Days with a value that a 7-day mean needs, in the baseline and in the week compared with it. */
const val MIN_WEEK_DAYS = 4

private fun bsMedian(l: List<Double>): Double {
    val s = l.sorted()
    return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
}

/** Completed days only: today's partial day distorts sums (steps, kcal) and min/max. */
fun completedDays(days: List<DayVal>, today: LocalDate): List<DayVal> = days.filter { it.date < today }

/**
 * The last [recentDays] calendar days (up to the latest value) against the baseline before them. The baseline is up to
 * [baseWeeks] non-overlapping 7-day blocks directly before the window (block mean from at least [MIN_WEEK_DAYS] days with a
 * value). From 4 blocks on: x̃ = median of the block means, σ = max(1.4826·MAD, [minScale]) and z = (Ø − x̃)/σ.
 * Days without a measurement do not count. Fewer blocks: only Δ % against the mean of the baseline days (min. 3 days), no σ.
 * With fewer than [MIN_WEEK_DAYS] recent days only their mean and the baseline, neither Δ % nor σ.
 */
fun trendStats(days: List<DayVal>, recentDays: Int = 7, baseWeeks: Int = 8, minScale: Double = 1e-9): TrendStat? {
    if (days.isEmpty()) return null
    val end = days.maxOf { it.date }
    val rs = end.minusDays(recentDays.toLong())
    val recent = days.filter { it.date > rs }.map { it.v }
    if (recent.isEmpty()) return null
    val blocks = ArrayList<Double>()
    var nDays = 0
    for (k in 0 until baseWeeks) {
        val hi = rs.minusDays(7L * k)
        val lo = hi.minusDays(7)
        val v = days.filter { it.date <= hi && it.date > lo }.map { it.v }
        if (v.size >= MIN_WEEK_DAYS) { blocks += v.average(); nDays += v.size }
    }
    val rm = recent.average(); val enough = recent.size >= MIN_WEEK_DAYS
    if (blocks.size >= 4) {
        val med = bsMedian(blocks)
        val sigma = maxOf(1.4826 * bsMedian(blocks.map { kotlin.math.abs(it - med) }), minScale)
        return TrendStat(rm, recent.size, med, sigma, nDays, if (enough && med != 0.0) (rm - med) / kotlin.math.abs(med) * 100 else null, if (enough) (rm - med) / sigma else null)
    }
    val base = days.filter { it.date <= rs && it.date > rs.minusDays(7L * baseWeeks) }.map { it.v }
    if (base.size < 3) return null
    val bm = base.average()
    return TrendStat(rm, recent.size, bm, null, base.size, if (enough && bm != 0.0) (rm - bm) / kotlin.math.abs(bm) * 100 else null, null)
}

/**
 * Collects HRV values that fall into a sleep window into a mean (and sample SD) per night (date = day of waking).
 * Windows under 2 h (naps) do not count. Streaming (Welford), so that raw values do not stay in memory.
 */
class NightHrvAcc(sessions: List<Pair<Instant, Instant>>, private val zone: ZoneId) {
    private val wins = sessions.filter { (s, e) -> e.toEpochMilli() - s.toEpochMilli() >= 2 * 3_600_000L }
        .sortedBy { it.first }
    // per night: [n, mean, m2]
    private val sum = HashMap<LocalDate, DoubleArray>()

    fun add(t: Instant, v: Double) {
        if (v <= 0) return
        val w = wins.firstOrNull { !t.isBefore(it.first) && !t.isAfter(it.second) } ?: return
        val a = sum.getOrPut(w.second.atZone(zone).toLocalDate()) { DoubleArray(3) }
        a[0] += 1.0
        val d = v - a[1]
        a[1] += d / a[0]
        a[2] += d * (v - a[1])
    }

    fun result(): List<DayVal> = sum.toSortedMap().map { (d, a) -> DayVal(d, a[1]) }
    fun resultSd(): List<DayVal> = sum.toSortedMap().mapNotNull { (d, a) ->
        if (a[0] >= 2.0) DayVal(d, kotlin.math.sqrt((a[2] / (a[0] - 1.0)).coerceAtLeast(0.0))) else null
    }
}

/** Takes the latest measurement per calendar day (e.g. resting heart rate, which the watch recalculates several times a day). */
fun dailyLatest(samples: Iterable<Pair<Instant, Double>>, zone: ZoneId): List<DayVal> {
    val best = HashMap<LocalDate, Pair<Instant, Double>>()
    for ((t, v) in samples) {
        val d = t.atZone(zone).toLocalDate()
        val cur = best[d]
        if (cur == null || !t.isBefore(cur.first)) best[d] = t to v
    }
    return best.toSortedMap().map { (d, p) -> DayVal(d, p.second) }
}

/** Discard data before [from] (do not let the cache grow without bound). */
fun trimBody(d: BodyData, from: LocalDate): BodyData {
    fun t(l: List<DayVal>) = l.filter { it.date >= from }
    return BodyData(t(d.hrMean), t(d.hrMin), t(d.hrMax), t(d.rhr), t(d.hrv), t(d.spo2), t(d.steps), t(d.distanceKm),
        t(d.energyKcal), d.sleep.filter { it.date >= from }, t(d.hrvNight),
        rhrSd = t(d.rhrSd), hrvSd = t(d.hrvSd), spo2Sd = t(d.spo2Sd), hrvNightSd = t(d.hrvNightSd), hrSd = t(d.hrSd), weight = t(d.weight))
}

// ---- Cards ----

class BodySeries(@StringRes val nameRes: Int, val agg: Agg, val days: List<DayVal>)

/** One tile/detail view; the first series is the main series (tile, sparkline). */
class BodyCard(
    val id: String,
    @StringRes val titleRes: Int,
    val unit: String,
    val decimals: Int,
    val bar: Boolean,
    val series: List<BodySeries>,
    /** Note on the aggregation, e.g. "avg per day"; 0 = none. */
    @StringRes val noteRes: Int = 0,
    /** Min/max as dashed companion lines around the main series (pulse); the band still shows Ø ± SD. */
    val band: Boolean = false,
    /** Today's partial day is left out of the trend metric (sums, min/max). */
    val excludeToday: Boolean = false,
    /** Lower bound for σ in the unit of the metric. */
    val minScale: Double = 1e-9,
    /** Optional daily spread (sample SD per day/night) for the day view. */
    val dailySd: List<DayVal> = emptyList(),
    /** Whether the daily spread is drawn as a band in the day view. */
    val showDailySd: Boolean = true,
)

data class BodyData(
    val hrMean: List<DayVal> = emptyList(),
    val hrMin: List<DayVal> = emptyList(),
    val hrMax: List<DayVal> = emptyList(),
    val rhr: List<DayVal> = emptyList(),
    val hrv: List<DayVal> = emptyList(),
    val spo2: List<DayVal> = emptyList(),
    val steps: List<DayVal> = emptyList(),
    val distanceKm: List<DayVal> = emptyList(),
    val energyKcal: List<DayVal> = emptyList(),
    val sleep: List<SleepNight> = emptyList(),
    /** Mean of the HRV values in the sleep window, per night (date = wake-up day). */
    val hrvNight: List<DayVal> = emptyList(),
    /** Sample SD per day/night (only days with ≥ 2 measurements). */
    val rhrSd: List<DayVal> = emptyList(),
    val hrvSd: List<DayVal> = emptyList(),
    val spo2Sd: List<DayVal> = emptyList(),
    val hrvNightSd: List<DayVal> = emptyList(),
    val hrSd: List<DayVal> = emptyList(),
    /** Last weight of the day in kg. */
    val weight: List<DayVal> = emptyList(),
)

/** Mean ± standard deviation per week/month (sample SD, only groups with ≥ 2 days). */
data class DayBand(val date: LocalDate, val mean: Double, val sd: Double, val lo: Double = mean - sd, val hi: Double = mean + sd) {
    /** Drawn only where values are possible, e.g. never below 0; mean and SD stay as calculated. */
    fun within(min: Double, max: Double = Double.MAX_VALUE) = copy(lo = lo.coerceIn(min, max), hi = hi.coerceIn(min, max))
}

/** Builds [DayBand] entries for the day view from daily means and an optional daily SD. */
fun dailySdBands(means: List<DayVal>, sds: List<DayVal>): List<DayBand> {
    if (sds.isEmpty()) return emptyList()
    val byDate = sds.associate { it.date to it.v }
    return means.sortedBy { it.date }.mapNotNull { m -> byDate[m.date]?.let { DayBand(m.date, m.v, it) } }
}

/** Median SD per week or month, "typical spread"; null without bands. */
fun typicalSd(bands: List<DayBand>): Double? = bands.map { it.sd }.sorted().let { it.getOrNull(it.size / 2) }

fun regroupSd(days: List<DayVal>, g: Gran): List<DayBand> {
    if (g == Gran.DAY) return emptyList()
    return days.groupBy { bucketStart(it.date, g) }.toSortedMap().mapNotNull { (k, l) ->
        if (l.size < 2) return@mapNotNull null
        val m = l.sumOf { it.v } / l.size
        val sd = kotlin.math.sqrt(l.sumOf { (it.v - m) * (it.v - m) } / (l.size - 1))
        DayBand(k, m, sd)
    }
}


/** Only tiles with at least one value – this way the tab adapts to the available data types. */
fun buildCards(d: BodyData): List<BodyCard> {
    val out = ArrayList<BodyCard>()
    fun hours(f: (SleepNight) -> Double?) = d.sleep.mapNotNull { n -> f(n)?.let { DayVal(n.date, it / 60.0) } }
    if (d.hrMean.isNotEmpty()) out += BodyCard("hr", R.string.body_stats_title_hr, "bpm", 0, false, listOf(
        BodySeries(R.string.body_stats_series_avg, Agg.MEAN, d.hrMean),
        BodySeries(R.string.body_stats_series_min, Agg.MIN, d.hrMin),
        BodySeries(R.string.body_stats_series_max, Agg.MAX, d.hrMax),
    ).filter { it.days.isNotEmpty() }, band = true, excludeToday = true, minScale = 1.0, dailySd = d.hrSd)
    if (d.rhr.isNotEmpty()) out += BodyCard("rhr", R.string.body_stats_title_rhr, "bpm", 0, false, listOf(BodySeries(R.string.body_stats_title_rhr, Agg.MEAN, d.rhr)), R.string.body_stats_note_rhr, minScale = 0.7, dailySd = d.rhrSd, showDailySd = false)
    if (d.hrv.isNotEmpty()) out += BodyCard("hrv", R.string.body_stats_title_hrv, "ms", 0, false, listOf(BodySeries(R.string.body_stats_series_day_avg, Agg.MEAN, d.hrv)), R.string.body_stats_note_hrv, minScale = 2.0, dailySd = d.hrvSd)
    val night = d.hrvNight
    if (night.isNotEmpty()) out += BodyCard("hrvn", R.string.body_stats_title_hrv_night, "ms", 0, false, listOf(BodySeries(R.string.body_stats_series_night_avg, Agg.MEAN, night)),
        R.string.body_stats_note_hrv_night, minScale = 2.0, dailySd = d.hrvNightSd)
    if (d.spo2.isNotEmpty()) out += BodyCard("spo2", R.string.body_stats_title_spo2, "%", 1, false, listOf(BodySeries(R.string.body_stats_series_spo2, Agg.MEAN, d.spo2)), minScale = 0.3, dailySd = d.spo2Sd)
    if (d.steps.isNotEmpty()) out += BodyCard("steps", R.string.body_stats_title_steps, "", 0, true, listOf(BodySeries(R.string.body_stats_title_steps, Agg.MEAN, d.steps)), R.string.body_stats_note_per_day, excludeToday = true, minScale = 500.0)
    if (d.distanceKm.isNotEmpty()) out += BodyCard("dist", R.string.body_stats_title_distance, "km", 1, true, listOf(BodySeries(R.string.body_stats_title_distance, Agg.MEAN, d.distanceKm)), R.string.body_stats_note_per_day, excludeToday = true, minScale = 0.4)
    if (d.energyKcal.isNotEmpty()) out += BodyCard("kcal", R.string.body_stats_title_energy, "kcal", 0, true, listOf(BodySeries(R.string.body_stats_series_energy, Agg.MEAN, d.energyKcal)), R.string.body_stats_note_per_day, excludeToday = true, minScale = 60.0)
    if (d.sleep.isNotEmpty()) {
        val s = ArrayList<BodySeries>()
        s += BodySeries(R.string.body_stats_series_total, Agg.MEAN, hours { it.totalMin })
        if (d.sleep.any { (it.deepMin ?: 0.0) > 0 }) s += BodySeries(R.string.body_stats_series_deep, Agg.MEAN, hours { it.deepMin })
        if (d.sleep.any { (it.lightMin ?: 0.0) > 0 }) s += BodySeries(R.string.body_stats_series_light, Agg.MEAN, hours { it.lightMin })
        if (d.sleep.any { (it.remMin ?: 0.0) > 0 }) s += BodySeries(R.string.body_stats_series_rem, Agg.MEAN, hours { it.remMin })
        out += BodyCard("sleep", R.string.body_stats_title_sleep, "h", 1, false, s, R.string.body_stats_note_per_night, minScale = 0.3)
    }
    if (d.weight.isNotEmpty()) out += BodyCard("weight", R.string.body_stats_title_weight, "kg", 1, false, listOf(BodySeries(R.string.body_stats_title_weight, Agg.MEAN, d.weight)), R.string.body_stats_note_weight, minScale = 0.3)
    return out
}

/** Newly read days from [from] on replace the old ones; older days remain (incremental reload). */
fun mergeBody(old: BodyData, fresh: BodyData, from: LocalDate): BodyData {
    fun m(a: List<DayVal>, b: List<DayVal>) = (a.filter { it.date < from } + b.filter { it.date >= from }).sortedBy { it.date }
    return BodyData(
        m(old.hrMean, fresh.hrMean), m(old.hrMin, fresh.hrMin), m(old.hrMax, fresh.hrMax),
        m(old.rhr, fresh.rhr), m(old.hrv, fresh.hrv), m(old.spo2, fresh.spo2),
        m(old.steps, fresh.steps), m(old.distanceKm, fresh.distanceKm), m(old.energyKcal, fresh.energyKcal),
        (old.sleep.filter { it.date < from } + fresh.sleep.filter { it.date >= from }).sortedBy { it.date },
        m(old.hrvNight, fresh.hrvNight),
        rhrSd = m(old.rhrSd, fresh.rhrSd), hrvSd = m(old.hrvSd, fresh.hrvSd),
        spo2Sd = m(old.spo2Sd, fresh.spo2Sd), hrvNightSd = m(old.hrvNightSd, fresh.hrvNightSd), hrSd = m(old.hrSd, fresh.hrSd),
        weight = m(old.weight, fresh.weight),
    )
}
