package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Pure logic of the Trends tab (no Android): daily series, robust baseline (median/MAD), „Stand jetzt“,
 * resolution per zoom, event windows before lab values. No flare probability, no diagnosis.
 */

enum class MetricGroup(val label: String) { LABOR("Labor"), KOERPER("Körper"), STUHL("Stuhl") }

/**
 * @param dir  +1: high is unfavourable, −1: low is unfavourable, 0: both directions.
 * @param minScale lower bound of the spread (metric units, lab: ln units), so that a baseline without
 *                 spread (e.g. never blood) does not yield huge z values for every trifle.
 * @param minRecent minimum number of days with a value in the 7-day window.
 */
enum class TrendMetric(
    @StringRes val labelRes: Int, val unit: String, val group: MetricGroup, val dir: Int,
    val minScale: Double, val decimals: Int, val minRecent: Int = 3,
    /** Translatable unit; replaces [unit] (then empty) if not 0. */
    @StringRes val unitRes: Int = 0,
) {
    CALPRO(R.string.trends_core_metric_calpro, "µg/g", MetricGroup.LABOR, +1, 0.3, 0),
    CRP(R.string.trends_core_metric_crp, "mg/l", MetricGroup.LABOR, +1, 0.3, 1),
    RHR(R.string.trends_core_metric_rhr, "bpm", MetricGroup.KOERPER, +1, 1.5, 0),
    HRV(R.string.trends_core_metric_hrv, "ms", MetricGroup.KOERPER, -1, 3.0, 0),
    HRV_MORNING(R.string.trends_core_metric_hrv_morning, "ms", MetricGroup.KOERPER, -1, 3.0, 0, 2),
    STEPS(R.string.trends_core_metric_steps, "", MetricGroup.KOERPER, -1, 800.0, 0, unitRes = R.string.trends_core_unit_per_day),
    SLEEP(R.string.trends_core_metric_sleep, "", MetricGroup.KOERPER, 0, 0.4, 1, unitRes = R.string.trends_core_unit_h_per_night),
    STOOLS(R.string.trends_core_metric_stools, "", MetricGroup.STUHL, +1, 0.5, 1, unitRes = R.string.trends_core_unit_per_day),
    HIGH_SHARE(R.string.trends_core_metric_high_share, "%", MetricGroup.STUHL, +1, 10.0, 0),
    BLOOD(R.string.trends_core_metric_blood, "", MetricGroup.STUHL, +1, 5.0, 0, unitRes = R.string.trends_core_unit_percent_days),   // 5: one day with blood in a full week (14 %) must stand out
    MUCUS(R.string.trends_core_metric_mucus, "", MetricGroup.STUHL, +1, 10.0, 0, unitRes = R.string.trends_core_unit_percent_days),
    SYMPTOMS(R.string.trends_core_metric_symptoms, "", MetricGroup.STUHL, +1, 0.5, 1),
    /** One value per day from 0 to 4 ([Fatigue]): only its track, without comparison, colour or signal. */
    FATIGUE(R.string.fatigue_scale, "", MetricGroup.STUHL, +1, 0.5, 1),
    /** Ticked additions ([StoolExtras]): shown, no signal. */
    NIGHT(R.string.trends_core_metric_night, "", MetricGroup.STUHL, +1, 10.0, 0, unitRes = R.string.trends_core_unit_percent_days),
    URGENT(R.string.trends_core_metric_urgent, "", MetricGroup.STUHL, +1, 10.0, 0, unitRes = R.string.trends_core_unit_percent_days),
    LATE(R.string.trends_core_metric_late, "", MetricGroup.STUHL, +1, 10.0, 0, unitRes = R.string.trends_core_unit_percent_days),
    /** Often measured only once a week, so a single value per week is enough. Shown, no signal. */
    WEIGHT(R.string.trends_core_metric_weight, "kg", MetricGroup.KOERPER, -1, 0.5, 1, 1);

    val isLab get() = group == MetricGroup.LABOR

    /** Not part of the current status, the week overview and the longer-term changes. */
    val trackOnly get() = this == FATIGUE

    /** Daily values that are only partial on the current day (sums); today is left out. */
    val cumulative get() = this == STEPS || this == STOOLS || this == SYMPTOMS
}

object TrendParams {
    const val BASE_DAYS = 90
    const val BASE_DAYS_LAB = 365L
    const val RECENT_DAYS = 7
    /** At least this many full baseline weeks (non-overlapping 7-day blocks), otherwise „zu wenige Daten“. */
    const val MIN_BASE_WEEKS = 6
    const val BASE_WEEKS = 13
    /** For a long inflammation phase/flare: fall back to up to this many days before. */
    const val FALLBACK_DAYS = 365
    const val MIN_BASE_LAB = 3
    /**
     * Lead time before a recorded flare that does not count towards the baseline: wearable values changed up to 7 weeks before flares
     * (Hirten et al., Gastroenterology 2025;168(5):939-951.e5, doi:10.1053/j.gastro.2024.12.024).
     */
    const val FLARE_PRE_DAYS = 49
    /** Period around an abnormal inflammation value that is excluded from the baseline (own choice). */
    const val INFLAM_BEFORE_DAYS = 14L
    const val INFLAM_AFTER_DAYS = 28L
    /** Two elevated values of a marker in a row, at most this far apart: the time between them counts as inflamed too (own choice). */
    const val INFLAM_BRIDGE_DAYS = 183L
    /** A day with a bowel movement but no symptom entry counts as symptom-free only with a symptom entry or mark this close (own choice). */
    const val SYMPTOM_USE_DAYS = 14L
    const val HISTORY_DAYS = 180
}

const val SHOW_WEEKS = 26

fun weekOf(d: LocalDate): LocalDate = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

/** A lab value of a metric; [high]/[low] = above/below the reference range or flagged by the lab. */
data class LabSample(
    val date: LocalDate, val value: Double, val high: Boolean,
    val refHigh: Double? = null, val low: Boolean = false,
    /** Censored value („<0,6“, „>1800“): never counts as a rise; [high]/[low] only if the direction leaves no doubt. */
    val censored: Boolean = false,
    val refLow: Double? = null,
    val comparator: String? = null,
) {
    /** Beyond the upper measuring limit („>1800“). */
    val above get() = comparator?.startsWith(">") == true
    /** „>x“ below the limit: neither normal nor elevated, and never part of a baseline. */
    val undecided get() = above && !high
}

/** Above the limit [hi]? „>x“ counts from x = hi on, „<x“ never. */
fun isHigh(v: Double, comparator: String?, hi: Double): Boolean =
    if (comparator == null) v > hi else comparator.startsWith(">") && v >= hi
/** Below the limit [lo]? „<x“ counts up to x = lo, „>x“ never. */
fun isLow(v: Double, comparator: String?, lo: Double): Boolean =
    if (comparator == null) v < lo else comparator.startsWith("<") && v <= lo

/** Days in recorded flare periods including lead time (ongoing flares up to today); they do not count towards the baseline. */
fun flareDays(flares: List<Flare>, today: LocalDate, preDays: Int = TrendParams.FLARE_PRE_DAYS): Set<LocalDate> {
    val out = HashSet<LocalDate>()
    for (f in flares) { var d = f.start.minusDays(preDays.toLong()); val e = f.effectiveEnd(today); while (!d.isAfter(e)) { out += d; d = d.plusDays(1) } }
    return out
}

// ---- Inflammation phases ----

/**
 * Up to the next normal value of the same marker, at most 28 days after an elevated value; overlapping phases merged.
 * If the next value is elevated as well, the phase goes on until then: otherwise a slow relapse becomes the usual state.
 * One list per marker: a normal CRP does not end a phase shown by calprotectin.
 */
fun inflammationPhases(vararg markers: List<LabSample>): List<Pair<LocalDate, LocalDate>> {
    val raw = ArrayList<Pair<LocalDate, LocalDate>>()
    for (samples in markers) {
        val all = samples.sortedBy { it.date }
        for ((i, s) in all.withIndex()) {
            if (!s.high) continue
            val maxEnd = s.date.plusDays(TrendParams.INFLAM_AFTER_DAYS)
            val next = all.drop(i + 1).firstOrNull { !it.undecided }
            val limit = if (next?.high == true) s.date.plusDays(TrendParams.INFLAM_BRIDGE_DAYS) else maxEnd
            raw += s.date to (next?.date?.takeIf { !it.isAfter(limit) } ?: maxEnd)
        }
    }
    val out = ArrayList<Pair<LocalDate, LocalDate>>()
    for (p in raw.sortedBy { it.first }) {
        val l = out.lastOrNull()
        if (l != null && !p.first.isAfter(l.second)) out[out.size - 1] = l.first to maxOf(l.second, p.second) else out += p
    }
    return out
}

/** Days that do not count towards the baseline: phases, starting 14 days earlier, extended to full weeks. */
fun inflammationDays(vararg markers: List<LabSample>): Set<LocalDate> {
    val out = HashSet<LocalDate>()
    for ((a, b) in inflammationPhases(*markers)) {
        var d = weekOf(a.minusDays(TrendParams.INFLAM_BEFORE_DAYS))
        val end = weekOf(b).plusDays(6)
        while (!d.isAfter(end)) { out += d; d = d.plusDays(1) }
    }
    return out
}

// ---- Baseline ----

class Baseline(val median: Double, val sigma: Double, val n: Int)

fun median(xs: List<Double>): Double {
    val s = xs.sorted()
    val n = s.size
    return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2.0
}

/** Median and robust σ = max(1.4826·MAD, minScale). */
fun robustBaseline(values: List<Double>, minScale: Double): Baseline? {
    if (values.isEmpty()) return null
    val med = median(values)
    val mad = median(values.map { abs(it - med) })
    return Baseline(med, max(1.4826 * mad, minScale), values.size)
}

/** ln with a floor, so that a value printed as 0.00 does not end up infinitely far away; small counts such as basophils stay distinct. */
internal fun logOf(v: Double): Double = ln(max(v, 0.01))

/** Baseline of a lab value on ln scale (“<x” counts as x here: half of it would make a normal value just below x look raised) from normal values of the last 365 days before/up to [end]. */
fun labBaseline(samples: List<LabSample>, end: LocalDate, minScale: Double): Baseline? {
    val v = samples.filter { !it.high && !it.above && !it.date.isAfter(end) && it.date.isAfter(end.minusDays(TrendParams.BASE_DAYS_LAB)) }
        .map { logOf(it.value) }
    return if (v.size < TrendParams.MIN_BASE_LAB) null else robustBaseline(v, minScale)
}

/** Baseline of a custom lab track: normal values of the last 365 days (without enough of them, all values); ln scale optional. */
fun customLabBaseline(samples: List<LabSample>, end: LocalDate, log: Boolean): Baseline? {
    fun t(v: Double) = if (log) logOf(v) else v
    val win = samples.filter { !it.above && !it.date.isAfter(end) && it.date.isAfter(end.minusDays(TrendParams.BASE_DAYS_LAB)) }
    val normal = win.filter { !it.high && !it.low }
    val use = if (normal.size >= TrendParams.MIN_BASE_LAB) normal else win
    if (use.size < TrendParams.MIN_BASE_LAB) return null
    val v = use.map { t(it.value) }
    return robustBaseline(v, if (log) 0.3 else max(1e-9, 0.05 * abs(median(v))))
}

private fun asTree(m: Map<LocalDate, Double>): java.util.NavigableMap<LocalDate, Double> =
    (m as? java.util.NavigableMap<LocalDate, Double>) ?: java.util.TreeMap(m)

internal fun wmean(entries: Collection<Map.Entry<LocalDate, Double>>, weights: Map<LocalDate, Double>?): Double {
    if (weights == null) return entries.map { it.value }.average()
    val sw = entries.sumOf { weights[it.key] ?: 1.0 }
    return if (sw <= 0.0) entries.map { it.value }.average() else entries.sumOf { it.value * (weights[it.key] ?: 1.0) } / sw
}

/**
 * Means of non-overlapping 7-day blocks backwards from [baseEnd] (newest first); a block counts from [minDays] days with a value
 * (without [excluded]). Weighted with [weights], e.g. number of stools per day (pooled mean).
 */
fun weekBlocks(
    daily: Map<LocalDate, Double>, baseEnd: LocalDate, excluded: Set<LocalDate>, minDays: Int,
    weights: Map<LocalDate, Double>? = null, blocks: Int = TrendParams.BASE_WEEKS, lookbackDays: Int = TrendParams.BASE_DAYS,
): List<Double> {
    val t = asTree(daily)
    val out = ArrayList<Double>()
    var i = 0
    while (i * 7 < lookbackDays && out.size < blocks) {
        val e = baseEnd.minusDays(7L * i)
        val v = t.subMap(e.minusDays(6), true, e, true).entries.filter { it.key !in excluded }
        if (v.size >= minDays) out += wmean(v, weights)
        i++
    }
    return out
}

/**
 * Baseline from full weekly means: the last 13 weeks (90 days); if fewer than [TrendParams.MIN_BASE_WEEKS] of them remain
 * (long inflammation phase or flare), it reaches back up to 365 days. Median and σ = max(1.4826·MAD, minScale)
 * of the weekly means. Fewer than 6 weeks → null.
 */
fun baselineAt(
    m: TrendMetric, daily: Map<LocalDate, Double>, baseEnd: LocalDate, excluded: Set<LocalDate>, weights: Map<LocalDate, Double>? = null,
): Baseline? = baselineGeneric(daily, baseEnd, excluded, m.minRecent, m.minScale, weights)

/** Like [baselineAt] for arbitrary series (custom tracks): [minRecent] days per block, [minScale] as minimum σ. */
fun baselineGeneric(
    daily: Map<LocalDate, Double>, baseEnd: LocalDate, excluded: Set<LocalDate>, minRecent: Int, minScale: Double,
    weights: Map<LocalDate, Double>? = null,
): Baseline? {
    var b = weekBlocks(daily, baseEnd, excluded, minRecent, weights)
    if (b.size < TrendParams.MIN_BASE_WEEKS) b = weekBlocks(daily, baseEnd, excluded, minRecent, weights, lookbackDays = TrendParams.FALLBACK_DAYS)
    return if (b.size < TrendParams.MIN_BASE_WEEKS) null else robustBaseline(b, minScale)
}

// ---- Current status ----

/** 7-day mean against median/σ of the preceding non-overlapping weekly means (one definition for all views). */
class Status(val metric: TrendMetric, val recent: Double, val nRecent: Int, val baseline: Baseline, val z: Double, val deltaPct: Double?) {
    /** ≥ 0 = unfavourable direction. */
    val unfav: Double get() = unfavourable(metric, z)
}

fun unfavourable(m: TrendMetric, z: Double): Double = if (m.dir == 0) abs(z) else z * m.dir

fun currentStatus(
    m: TrendMetric, daily: Map<LocalDate, Double>, end: LocalDate, excluded: Set<LocalDate>, weights: Map<LocalDate, Double>? = null,
): Status? = statCore(daily, end, excluded, weights, m.minRecent, m.minScale)?.let { Status(m, it.recent, it.nRecent, it.baseline, it.z, it.deltaPct) }

/** Core of the statistics without reference to a fixed metric (also for custom tracks). */
class Stat(val recent: Double, val nRecent: Int, val baseline: Baseline, val z: Double, val deltaPct: Double?)

fun statCore(
    daily: Map<LocalDate, Double>, end: LocalDate, excluded: Set<LocalDate>, weights: Map<LocalDate, Double>?, minRecent: Int, minScale: Double,
): Stat? {
    val rec = asTree(daily).subMap(end.minusDays(TrendParams.RECENT_DAYS - 1L), true, end, true).entries.toList()
    if (rec.size < minRecent) return null
    val b = baselineGeneric(daily, end.minusDays(TrendParams.RECENT_DAYS.toLong()), excluded, minRecent, minScale, weights) ?: return null
    val r = wmean(rec, weights)
    return Stat(r, rec.size, b, (r - b.median) / b.sigma, if (b.median != 0.0) (r - b.median) / abs(b.median) * 100 else null)
}

// ---- Resolution per zoom, tracks ----

enum class Res(@StringRes val labelRes: Int) { DAY(R.string.trends_core_res_day), WEEK(R.string.trends_core_res_week), MONTH(R.string.trends_core_res_month) }

fun resolutionFor(spanDays: Double): Res = when {
    spanDays <= 92.0 -> Res.DAY
    spanDays <= 366.0 -> Res.WEEK
    else -> Res.MONTH
}

class Bucket(val start: LocalDate, val endExcl: LocalDate, val mean: Double, val n: Int, val sd: Double = 0.0)

fun bucketStartOf(d: LocalDate, r: Res): LocalDate = when (r) {
    Res.DAY -> d
    Res.WEEK -> weekOf(d)
    Res.MONTH -> d.withDayOfMonth(1)
}

fun bucketEnd(start: LocalDate, r: Res): LocalDate = when (r) {
    Res.DAY -> start.plusDays(1)
    Res.WEEK -> start.plusWeeks(1)
    Res.MONTH -> start.plusMonths(1)
}

/** Mean per day/week/month over all days with a value (days without a value do not count); periods touching `[from, to]`. */
fun resample(daily: Map<LocalDate, Double>, from: LocalDate, to: LocalDate, r: Res): List<Bucket> =
    daily.filter { (d, _) -> !d.isBefore(bucketStartOf(from, r)) && d.isBefore(bucketEnd(bucketStartOf(to, r), r)) }
        .entries.groupBy { bucketStartOf(it.key, r) }.toSortedMap()
        .map { (s, l) ->
            val v = l.map { it.value }; val m = v.average()
            val sd = if (v.size >= 2) Math.sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1)) else 0.0
            Bucket(s, bucketEnd(s, r), m, l.size, sd)
        }

/** 7-day rolling mean (incl. the day itself) for every day in `[from, to]` with at least [minN] values in the window. */
fun rollingMean(daily: Map<LocalDate, Double>, from: LocalDate, to: LocalDate, days: Int = 7, minN: Int = 1): List<Pair<LocalDate, Double>> =
    rollingMeanSd(daily, from, to, days, minN).map { it.first to it.second }

/** Like [rollingMean], but additionally with sample SD (null for < 2 values in the window). */
fun rollingMeanSd(daily: Map<LocalDate, Double>, from: LocalDate, to: LocalDate, days: Int = 7, minN: Int = 1): List<Triple<LocalDate, Double, Double?>> {
    val t = asTree(daily)
    val out = ArrayList<Triple<LocalDate, Double, Double?>>()
    var d = from
    while (!d.isAfter(to)) {
        val v = t.subMap(d.minusDays(days - 1L), true, d, true).values
        if (v.size >= minN) {
            val m = v.average()
            val sd = if (v.size >= 2) Math.sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1)) else null
            out += Triple(d, m, sd)
        }
        d = d.plusDays(1)
    }
    return out
}

class Pt(val x: Double, val y: Double)

/** Ready-to-draw data of a track; x in epoch days, y in the chosen scale (lab: ln or z). */
class TrackData(
    val dots: List<Pt>, val line: List<Pt>, val band: Pair<Double, Double>?, val ref: Double?,
    val yMin: Double, val yMax: Double, val res: Res?, val lab: Boolean, val zMode: Boolean,
    /** Lab: y = ln(value) (otherwise linear). */
    val log: Boolean = true,
    /** Lab: point outside the reference range (same order as [dots]). */
    val flags: List<Boolean> = emptyList(),
    /** Weekly/monthly mean ± standard deviation (only daily-value tracks in weekly/monthly resolution). */
    val sdBand: List<BandPt> = emptyList(),
    /** Lab: lower reference limit of the latest known reference range in the plot scale. */
    val refLow: Double? = null,
)

/**
 * Track for `[from, to]`. Daily values: up to 3 months faint daily dots plus 7-day mean, beyond that weekly/monthly means.
 * [zMode]: y = (value − median)/σ of the baseline, band = ±1; otherwise units. [baseline] missing → no band, empty in z mode.
 */
fun buildTrack(
    m: TrendMetric, daily: Map<LocalDate, Double>, from: LocalDate, to: LocalDate, baseline: Baseline?, zMode: Boolean,
): TrackData = buildTrackN(m.minRecent, daily, from, to, baseline, zMode)

fun buildTrackN(
    minRecent: Int, daily: Map<LocalDate, Double>, from: LocalDate, to: LocalDate, baseline: Baseline?, zMode: Boolean,
): TrackData {
    val res = resolutionFor(ChronoUnit.DAYS.between(from, to).toDouble())
    fun tr(v: Double) = if (zMode) (v - (baseline?.median ?: 0.0)) / (baseline?.sigma ?: 1.0) else v
    fun x(d: LocalDate) = d.toEpochDay().toDouble()
    val dots: List<Pt>; val line: List<Pt>
    var sdBand: List<BandPt> = emptyList()
    if (res == Res.DAY) {
        dots = asTree(daily).subMap(from, true, to, true).entries.map { Pt(x(it.key) + 0.5, tr(it.value)) }
        val r = rollingMeanSd(daily, from, to, 7, minRecent)
        line = withGaps(r.map { Pt(x(it.first) + 0.5, tr(it.second)) }, 1.5)
        sdBand = r.mapNotNull { (d, m, sd) -> sd?.let { BandPt(x(d) + 0.5, tr(m - it), tr(m + it)) } }
    } else {
        // Incomplete weeks/months only as faint dots, not in the line
        val minN = if (minRecent == 1) 1 else if (res == Res.WEEK) 3 else 10
        val bs = resample(daily, from, to, res)
        fun c(b: Bucket) = Pt((x(b.start) + x(b.endExcl)) / 2.0, tr(b.mean))
        dots = bs.filter { it.n < minN }.map { c(it) }
        line = withGaps(bs.filter { it.n >= minN }.map { c(it) }, if (res == Res.WEEK) 10.5 else 46.0)
        sdBand = bs.filter { it.n >= minN }.map { BandPt((x(it.start) + x(it.endExcl)) / 2.0, tr(it.mean - it.sd), tr(it.mean + it.sd)) }
    }
    val band = baseline?.let { if (zMode) -1.0 to 1.0 else (it.median - it.sigma) to (it.median + it.sigma) }
    return finish(dots, line, band, null, res, false, zMode, sdBand = sdBand)
}

/** Gaps: between points more than [maxGap] days apart, a separator point (y = NaN) so that no line is drawn. */
fun withGaps(pts: List<Pt>, maxGap: Double): List<Pt> {
    val out = ArrayList<Pt>()
    for ((i, p) in pts.withIndex()) {
        if (i > 0 && p.x - pts[i - 1].x > maxGap) out += Pt(pts[i - 1].x, Double.NaN)
        out += p
    }
    return out
}

/** Lab track: points on the measurement days (ln scale or z); line = dashed connection (interval unknown). */
fun buildLabTrack(
    samples: List<LabSample>, from: LocalDate, to: LocalDate, baseline: Baseline?, zMode: Boolean, log: Boolean = true,
): TrackData {
    fun lv(v: Double) = if (log) logOf(v) else v
    fun tr(v: Double) = if (zMode) (lv(v) - (baseline?.median ?: 0.0)) / (baseline?.sigma ?: 1.0) else lv(v)
    val inView = samples.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }.sortedBy { it.date }
    val pts = inView.map { Pt(it.date.toEpochDay() + 0.5, tr(it.value)) }
    val band = baseline?.let { if (zMode) -1.0 to 1.0 else (it.median - it.sigma) to (it.median + it.sigma) }
    val latestRef = samples.filter { it.refLow != null || it.refHigh != null }.maxByOrNull { it.date }
    val ref = latestRef?.refHigh?.let { tr(it) }
    val refLow = latestRef?.refLow?.let { tr(it) }
    return finish(pts, pts, band, ref, null, true, zMode, log, inView.map { it.high || it.low }, refLow = refLow)
}

private fun finish(
    dots: List<Pt>, line: List<Pt>, band: Pair<Double, Double>?, ref: Double?, res: Res?, lab: Boolean, zMode: Boolean,
    log: Boolean = true, flags: List<Boolean> = emptyList(), sdBand: List<BandPt> = emptyList(), refLow: Double? = null,
): TrackData {
    val ys = (dots + line).map { it.y }.filter { !it.isNaN() } + listOfNotNull(band?.first, band?.second, refLow, ref) + sdBand.flatMap { listOf(it.lo, it.hi) }.filter { !it.isNaN() }
    if (ys.isEmpty()) return TrackData(dots, line, band, ref, 0.0, 1.0, res, lab, zMode, log, flags, sdBand, refLow)
    var lo = ys.min(); var hi = ys.max()
    if (zMode) { lo = lo.coerceIn(-4.0, -1.0); hi = hi.coerceIn(1.0, 4.0) }
    val pad = max((hi - lo) * 0.08, 1e-6)
    return TrackData(dots, line, band, ref, lo - pad, hi + pad, res, lab, zMode, log, flags, sdBand, refLow)
}

// ---- Zoom/pan ----

/**
 * New view (end day as epoch day, span in days) after zooming around an anchor and panning.
 * [pivotFrac] = anchor (0…1 from left), [panFrac] = shift of the content to the right in fractions of the width.
 * End at most [latest], start not before [earliest] (oldest data day), span between [minSpan] and [maxSpan].
 */
fun transformView(
    end: Double, span: Double, pivotFrac: Double, panFrac: Double, zoom: Double, latest: Double,
    minSpan: Double = 14.0, maxSpan: Double = 1500.0, earliest: Double = Double.NEGATIVE_INFINITY,
): Pair<Double, Double> {
    val from = end - span
    val pivot = from + pivotFrac * span
    val newSpan = (span / zoom).coerceIn(minSpan, maxSpan)
    var newFrom = pivot - pivotFrac * newSpan
    newFrom -= panFrac * newSpan
    var newEnd = (newFrom + newSpan).coerceAtMost(latest)
    if (newEnd - newSpan < earliest) newEnd = minOf(earliest + newSpan, latest)
    return newEnd to newSpan
}

/** Label days of the time axis: weekly Mondays, month starts, quarter starts or year starts depending on the span. */
fun axisTicks(from: LocalDate, to: LocalDate): List<LocalDate> {
    val span = ChronoUnit.DAYS.between(from, to)
    val out = ArrayList<LocalDate>()
    when {
        span <= 49 -> { var d = weekOf(from).let { if (it.isBefore(from)) it.plusWeeks(1) else it }; while (!d.isAfter(to)) { out += d; d = d.plusWeeks(1) } }
        span <= 200 -> { var d = from.withDayOfMonth(1).let { if (it.isBefore(from)) it.plusMonths(1) else it }; while (!d.isAfter(to)) { out += d; d = d.plusMonths(1) } }
        span <= 800 -> { var d = from.withDayOfMonth(1).let { it.minusMonths(((it.monthValue - 1) % 3).toLong()) }.let { if (it.isBefore(from)) it.plusMonths(3) else it }; while (!d.isAfter(to)) { out += d; d = d.plusMonths(3) } }
        else -> { var d = LocalDate.of(from.year, 1, 1).let { if (it.isBefore(from)) it.plusYears(1) else it }; while (!d.isAfter(to)) { out += d; d = d.plusYears(1) } }
    }
    return out
}

// ---- Weekly overview (heatmap): weekly mean against the preceding weeks ----

class ZCell(val week: LocalDate, val value: Double, val median: Double, val sigma: Double, val z: Double, val nBase: Int)

/** Daily values → weekly means; weeks with fewer than [minDays] days with a value are dropped. */
fun weeklyMeans(daily: Map<LocalDate, Double>, minDays: Int): Map<LocalDate, Double> =
    daily.entries.groupBy { weekOf(it.key) }.filter { it.value.size >= minDays }.mapValues { (_, l) -> l.map { it.value }.average() }

/**
 * Robust z values per week: (x − median)/max(1.4826·MAD, minScale) against the weeks in the window `[week − windowDays, week)`
 * without [excluded]; the week itself is not part of the baseline. Too few baseline weeks (< [minBase]) → no z value.
 */
fun robustZ(
    weekly: Map<LocalDate, Double>, excluded: Set<LocalDate>, windowDays: Long, minBase: Int, minScale: Double, log: Boolean = false,
): Map<LocalDate, ZCell> {
    fun t(x: Double) = if (log) logOf(x) else x
    val out = java.util.TreeMap<LocalDate, ZCell>()
    for ((w, v) in weekly) {
        val from = w.minusDays(windowDays)
        val base = weekly.filter { (k, _) -> k >= from && k < w && k !in excluded }.values.map { t(it) }
        if (base.size < minBase) continue
        val b = robustBaseline(base, minScale) ?: continue
        out[w] = ZCell(w, v, b.median, b.sigma, (t(v) - b.median) / b.sigma, base.size)
    }
    return out
}

/** The last [showWeeks] weeks (Mondays, oldest first) up to the week of [today]. */
fun weekAxis(today: LocalDate, showWeeks: Int): List<LocalDate> = (showWeeks - 1 downTo 0).map { weekOf(today).minusWeeks(it.toLong()) }

/** Cells of the weekly overview per metric; lab only in the week of the measurement (no filling in between). */
fun weeklyCells(
    daily: Map<TrendMetric, Map<LocalDate, Double>>, labs: Map<TrendMetric, List<LabSample>>, excludedDays: Set<LocalDate>,
    weeks: List<LocalDate>,
): Map<TrendMetric, Map<LocalDate, ZCell>> {
    val exW = excludedDays.map { weekOf(it) }.toSet()
    val out = LinkedHashMap<TrendMetric, Map<LocalDate, ZCell>>()
    for ((m, d) in daily) {
        val z = robustZ(weeklyMeans(d, m.minRecent), exW, TrendParams.BASE_DAYS.toLong(), 5, m.minScale).filterKeys { it in weeks }
        if (z.isNotEmpty()) out[m] = z
    }
    for ((m, l) in labs) {
        val wk = l.groupBy { weekOf(it.date) }.mapValues { (_, v) -> v.maxBy { it.date }.value }
        val z = robustZ(wk, exW, TrendParams.BASE_DAYS_LAB, TrendParams.MIN_BASE_LAB, m.minScale, log = true).filterKeys { it in weeks }
        if (z.isNotEmpty()) out[m] = z
    }
    return out
}

// ---- Daily series from the sources ----

fun dayMean(items: List<Pair<LocalDate, Double>>): Map<LocalDate, Double> =
    items.groupBy({ it.first }, { it.second }).mapValues { it.value.average() }

fun buildDaily(
    body: BodyData?, stools: List<StoolEntry>, symptoms: List<SymptomEntry>, threshold: Int, morning: List<HrvRecord>,
    today: LocalDate = LocalDate.now(), marks: DayMarks = DayMarks.NONE, fatigue: List<FatigueEntry> = emptyList(),
): Map<TrendMetric, Map<LocalDate, Double>> {
    val w = LinkedHashMap<TrendMetric, Map<LocalDate, Double>>()
    if (body != null) {
        w[TrendMetric.RHR] = body.rhr.associate { it.date to it.v }
        w[TrendMetric.HRV] = body.hrvNight.associate { it.date to it.v }
        w[TrendMetric.STEPS] = body.steps.associate { it.date to it.v }
        if (body.weight.isNotEmpty()) w[TrendMetric.WEIGHT] = body.weight.associate { it.date to it.v }
        w[TrendMetric.SLEEP] = body.sleep.associate { it.date to it.totalMin / 60.0 }
    }
    val am = morning.filter { it.type == HrvType.MORGEN }.groupBy {
        java.time.Instant.ofEpochMilli(it.epochMs).atZone(zoneOrDefault(it.zoneId)).toLocalDate()
    }
    w[TrendMetric.HRV_MORNING] = am.mapValues { (_, l) -> exp(l.map { it.s.lnRmssd }.average()) }
    val days = StoolStats.perDay(stools, threshold, noStool = marks.noStool)
    val withStool = days.filterValues { it.stools > 0 }   // shares and means have no value on a day without a bowel movement
    w[TrendMetric.STOOLS] = days.mapValues { it.value.stools.toDouble() }
    w[TrendMetric.HIGH_SHARE] = withStool.mapValues { 100.0 * it.value.high / it.value.stools }
    // Also on days with blood or mucus but no bowel movement; those days add nothing to the stool figures
    val found = FindingDays.of(stools, symptoms)
    w[TrendMetric.BLOOD] = days.mapValues { 0.0 } + found.blood.associateWith { 100.0 }
    w[TrendMetric.MUCUS] = days.mapValues { 0.0 } + found.mucus.associateWith { 100.0 }
    // Only ever ticked, never denied: before the first tick nothing is known, from then on a day with a bowel movement and no tick counts as 0
    fun ticked(m: TrendMetric, of: (StoolExtras) -> Boolean?) {
        val on = stools.filter { !it.deleted && of(it.extras) == true }.mapTo(HashSet()) { StoolStats.localDate(it.time, it.zoneId) }
        val first = on.minOrNull() ?: return
        w[m] = withStool.keys.filter { !it.isBefore(first) }.associateWith { if (it in on) 100.0 else 0.0 }
    }
    ticked(TrendMetric.NIGHT) { it.night }; ticked(TrendMetric.URGENT) { it.urgent }; ticked(TrendMetric.LATE) { it.late }
    // Symptoms are recorded irregularly: days marked as symptom-free count as 0, days with only a stool entry just while symptoms are being recorded at all
    val sym = HashMap<LocalDate, Double>()
    val used = java.util.TreeSet(marks.symptomFree)
    for (e in symptoms) if (!e.deleted && Finding.of(e.category) == null) used += StoolStats.localDate(e.time, e.zoneId)
    for (d in withStool.keys) if (used.subSet(d.minusDays(TrendParams.SYMPTOM_USE_DAYS), true, d.plusDays(TrendParams.SYMPTOM_USE_DAYS), true).isNotEmpty()) sym[d] = 0.0
    for (d in marks.symptomFree) sym[d] = 0.0
    for (e in symptoms) if (!e.deleted && Finding.of(e.category) == null) {   // blood and mucus have their own series
        val d = StoolStats.localDate(e.time, e.zoneId)
        sym[d] = max(sym[d] ?: 0.0, e.intensity.toDouble())   // strongest of the day: a sum would grow with the number of entries
    }
    w[TrendMetric.SYMPTOMS] = sym
    w[TrendMetric.FATIGUE] = Fatigue.counted(fatigue, marks.symptomFree).mapValues { it.value.toDouble() }
    // For sums and the strongest symptom the current day is only a partial value and is left out
    return w.mapValues { (m, d) -> java.util.TreeMap(if (m.cumulative) d.filterKeys { it.isBefore(today) } else d) }
        .filterValues { it.isNotEmpty() }
}

/** Strongest symptom per day, without blood and mucus: these have their own signals. */
fun symptomMax(symptoms: List<SymptomEntry>): Map<LocalDate, Int> =
    symptoms.filter { !it.deleted && Finding.of(it.category) == null }.groupBy { StoolStats.localDate(it.time, it.zoneId) }.mapValues { l -> l.value.maxOf { it.intensity } }

/** Everything the tab draws; computed on a background thread. */
class TrendModel(
    val today: LocalDate,
    val daily: Map<TrendMetric, Map<LocalDate, Double>>,
    val labs: Map<TrendMetric, List<LabSample>>,
    val baselines: Map<TrendMetric, Baseline>,
    val statuses: List<Status>,
    val labStatuses: List<LabStatus>,
    val signals: List<Signal>,
    val phases: List<Pair<LocalDate, LocalDate>>,
    val therapies: List<Therapy>,
    val weeks: List<LocalDate> = emptyList(),
    val weekly: Map<TrendMetric, Map<LocalDate, ZCell>> = emptyMap(),
    val flares: List<Flare> = emptyList(),
    /** Oldest data day (panning left is limited here). */
    val earliest: LocalDate? = null,
    /** All tracks (fixed and custom) by track ID. */
    val specs: Map<String, TrackSpec> = emptyMap(),
    val customRows: List<StatusRow> = emptyList(),
    val changes: List<TrendChange> = emptyList(),
) {
    /** Metrics with data, in enum order. */
    val metrics: List<TrendMetric> get() = TrendMetric.values().filter { daily.containsKey(it) || labs.containsKey(it) }
}

class LabStatus(val metric: TrendMetric, val last: LabSample, val ageDays: Long)

fun buildModel(
    body: BodyData?, stools: List<StoolEntry>, symptoms: List<SymptomEntry>, threshold: Int,
    calpro: List<LabSample>, crp: List<LabSample>, otherLabs: List<FlagLab>, morning: List<HrvRecord>,
    therapies: List<Therapy>, today: LocalDate, cfg: SignalConfig = SignalConfig(), flares: List<Flare> = emptyList(),
    customs: List<CustomDef> = emptyList(), labOf: (String) -> Pair<String, List<LabSample>>? = { null },
    marks: DayMarks = DayMarks.NONE, fatigue: List<FatigueEntry> = emptyList(),
): TrendModel {
    val daily = buildDaily(body, stools, symptoms, threshold, morning, today, marks, fatigue)
    val compared = daily.filterKeys { !it.trackOnly }
    // Calprotectin limit from the settings instead of the lab flag (uniform for phases, signals and event groups)
    val calproC = calpro.map { it.copy(high = isHigh(it.value, it.comparator ?: "<".takeIf { _ -> it.censored }, cfg.calproHigh), refHigh = cfg.calproHigh) }
    val labs = LinkedHashMap<TrendMetric, List<LabSample>>()
    if (calproC.isNotEmpty()) labs[TrendMetric.CALPRO] = calproC.sortedBy { it.date }
    if (crp.isNotEmpty()) labs[TrendMetric.CRP] = crp.sortedBy { it.date }
    val excluded = inflammationDays(calproC, crp) + flareDays(flares, today)
    // Pooled: share of soft stools weighted by the number of stools per day
    val perDay = StoolStats.perDay(stools, threshold)
    val stoolW = perDay.mapValues { it.value.stools.toDouble() }
    val weights = mapOf(TrendMetric.HIGH_SHARE to stoolW)
    val baselines = HashMap<TrendMetric, Baseline>()
    for ((m, d) in daily) baselineAt(m, d, today.minusDays(TrendParams.RECENT_DAYS.toLong()), excluded, weights[m])?.let { baselines[m] = it }
    for ((m, l) in labs) labBaseline(l, today, m.minScale)?.let { baselines[m] = it }
    val statuses = compared.mapNotNull { (m, d) -> currentStatus(m, d, today, excluded, weights[m]) }
    val labStatuses = labs.map { (m, l) -> l.last().let { LabStatus(m, it, ChronoUnit.DAYS.between(it.date, today)) } }
    val fixedSignals = computeSignals(compared, labs, otherLabs, symptomMax(symptoms), excluded, today, cfg, weights)
    val custom = buildCustom(customs, body, labOf, excluded, today, cfg)
    val signals = fixedSignals + custom.signals
    val specs = LinkedHashMap<String, TrackSpec>()
    for (m in TrendMetric.values()) {
        val d = daily[m]; val l = labs[m]
        if (l != null) specs[m.name] = TrackSpec(m.name, "", m.unit, m.decimals, true, true, emptyMap(), l, baselines[m], 1, false, m.minScale,
            labelRes = m.labelRes, unitRes = m.unitRes)
        else if (d != null) specs[m.name] = TrackSpec(m.name, "", m.unit, m.decimals, false, false, d, emptyList(), baselines[m], m.minRecent, false, m.minScale,
            labelRes = m.labelRes, unitRes = m.unitRes)
    }
    for (c in custom.specs) specs[c.id] = c
    val quiet = TrendMetric.entries.filter { it.trackOnly }.mapTo(HashSet()) { it.name }
    val changes = specs.values.filter { it.id !in quiet }.flatMap(::detectTrendChanges)
    val weeks = weekAxis(today, SHOW_WEEKS)
    val earliest = (daily.values.mapNotNull { it.keys.minOrNull() } + labs.values.mapNotNull { l -> l.minOfOrNull { it.date } }).minOrNull()
    return TrendModel(today, daily, labs, baselines, statuses, labStatuses, signals, inflammationPhases(calproC, crp), therapies,
        weeks, weeklyCells(compared, labs, excluded, weeks), flares, earliest, specs, custom.rows, changes)
}

/** Order of the tracks: saved ones first (unknown names are dropped), new ones at the end. */
fun orderAll(saved: List<String>, available: List<String>): List<String> {
    val av = available.toSet()
    return saved.filter { it in av }.distinct() + available.filter { it !in saved }
}

/** Visible tracks in saved order (without hidden ones). */
fun orderTracks(saved: List<String>, hidden: Set<String>, available: List<String>): List<String> =
    orderAll(saved, available).filter { it !in hidden }

fun <T> moveItem(l: List<T>, i: Int, delta: Int): List<T> {
    val j = i + delta
    if (i !in l.indices || j !in l.indices) return l
    return l.toMutableList().also { val x = it[i]; it[i] = it[j]; it[j] = x }
}
