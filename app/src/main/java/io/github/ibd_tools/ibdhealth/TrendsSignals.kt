package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sqrt

/** Thresholds of the abnormalities (changeable in the app). */
data class SignalConfig(
    val calproHigh: Double = 50.0,
    val calproStrong: Double = 150.0,
    /** Week overview: marked from this unfavourable deviation (robust z) on. The signals have their own limit, see [WeekChart]. */
    val zOn: Double = 1.5,
    val crpFactor: Double = 2.0,
    /** A CRP rise only counts if the new value is above the reference or at least this high (mg/l). */
    val crpMin: Double = 5.0,
    /** … and the previous value is at most this old. */
    val crpPrevDays: Int = 180,
    /** Older abnormal values are only a reminder, see [STALE_LAB_DAYS]. */
    val labDays: Int = 90,
    val bloodDays: Int = 14,
    val symptomIntensity: Int = 2,
    val symptomMinDays: Int = 3,
)

/** An abnormal last lab value without a newer one stays visible up to this age, as a weak hint with its age (own choice). */
const val STALE_LAB_DAYS = 365L

/** A triggered unfavourable signal. [weak] = supplementary hint only, [strong] = marked. [metric] = track that tapping jumps to. */
class Signal(
    val id: String, val metric: TrendMetric?, val text: UiText, val since: LocalDate?,
    val weak: Boolean = false, val strong: Boolean = false,
    /** Track ID that tapping jumps to (fixed metric or custom track); null = no track. */
    val customTrack: String? = null,
    /** Set for the weight hint: the user can say whether the loss was intended. */
    val weightLoss: WeightLoss? = null,
) {
    val trackId: String? get() = customTrack ?: metric?.name
}

/** Flagged lab value that is not a trend metric of its own (leukocytes/platelets high, albumin/Hb low). */
class FlagLab(val label: String, val unit: String, val wantHigh: Boolean, val samples: List<LabSample>)

private fun num(x: Double, dec: Int) = String.format(Locale.getDefault(), "%.${dec}f", x)
/** Short day.month, ordered by the resource (args: day, month). */
/** German uses the number of the month, English its name: never digits only, 12/11 could be read both ways. */
internal fun signalDate(d: LocalDate) = UiText(R.string.trends_signals_day_month, d.dayOfMonth, d.monthValue,
    d.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.UK))

/** Control chart over whole weeks, see [weekShift]. */
object WeekChart {
    /** Weight of the newest week. */
    const val LAMBDA = 0.25
    /** Weeks that are judged, and weeks before them they are compared with (fewer than [MIN_BASE]: no statement). */
    const val JUDGED = 8
    const val BASE = 26
    const val MIN_BASE = 8
    /** Single weeks count at most this many σ, so that one odd week after usual ones does not reach the limit. */
    const val CLIP = 3.0
    /**
     * Limit in σ of the smoothed value. From simulation for this app: with it about 10 % of stable series (daily values with
     * autocorrelation 0.5) give a signal within half a year; a lasting shift of 1.5 daily SD shows within 8 weeks in 85–99 %.
     * Not covered: slow drift and seasons, which are real changes and do give signals (±0.5 SD over the year: about 44 %).
     * The shifted weeks become the usual ones in time, so a signal ends after about 3 to 5 months even if the shift stays.
     */
    fun limit(nBase: Int) = 2.7 + 21.5 / nBase
}

/**
 * A lasting shift: mean of the last full week, usual weekly mean, and the Monday from which on it has been noticeable without
 * a break; the shift itself began earlier, about 2 weeks in the simulation.
 */
class WeekShift(val recent: Double, val usual: Double, val since: LocalDate)
/** [shift] null: judged and nothing found. */
class WeekCheck(val shift: WeekShift?)

/**
 * Exponentially weighted moving average of weekly means (Lucas & Saccucci, Technometrics 1990;32(1):1-12,
 * doi:10.1080/00401706.1990.10484583) against median and σ of the weeks before. Only full weeks, so the answer changes at most
 * once a week and short swings stay silent. [dir] +1 high, −1 low, 0 both sides. null = too little data.
 */
fun weekCheck(
    daily: Map<LocalDate, Double>, weights: Map<LocalDate, Double>?, excluded: Set<LocalDate>, today: LocalDate, minDays: Int, minScale: Double, dir: Int,
): WeekCheck? {
    val byWeek = daily.entries.groupBy { weekOf(it.key) }
    val means = byWeek.filterValues { it.size >= minDays }.mapValues { wmean(it.value, weights) }
    val base = byWeek.mapValues { (_, l) -> l.filter { it.key !in excluded } }.filterValues { it.size >= minDays }.mapValues { wmean(it.value, weights) }
    /** Usual value and whether the week [w] is out; null = cannot be judged. */
    fun judge(w: LocalDate): Pair<Double, Boolean>? {
        if (w !in means) return null
        val first = w.minusWeeks(WeekChart.JUDGED - 1L)
        val before = (1..TrendParams.FALLBACK_DAYS / 7).mapNotNull { base[first.minusWeeks(it.toLong())] }.take(WeekChart.BASE)
        if (before.size < WeekChart.MIN_BASE) return null
        val b = robustBaseline(before, minScale) ?: return null
        var e = 0.0; var z = 0.0; var n = 0
        for (k in 0 until WeekChart.JUDGED) {
            z = (((means[first.plusWeeks(k.toLong())] ?: continue) - b.median) / b.sigma).coerceIn(-WeekChart.CLIP, WeekChart.CLIP)
            e = WeekChart.LAMBDA * z + (1 - WeekChart.LAMBDA) * e; n++
        }
        val q = 1 - WeekChart.LAMBDA
        val x = e / sqrt(WeekChart.LAMBDA / (1 + q) * (1 - q.pow(2 * n)))
        val side = if (dir == 0) sign(x) else dir.toDouble()
        // The newest week must still be on that side: back to normal ends it at once
        return b.median to (x * side >= WeekChart.limit(before.size) && z * side > 0)
    }
    val last = weekOf(today).minusWeeks(1)
    val (usual, out) = judge(last) ?: return null
    if (!out) return WeekCheck(null)
    var since = last
    while (ChronoUnit.WEEKS.between(since, last) < 26 && judge(since.minusWeeks(1))?.second == true) since = since.minusWeeks(1)
    return WeekCheck(WeekShift(means.getValue(last), usual, since))
}

fun weekShift(
    daily: Map<LocalDate, Double>, weights: Map<LocalDate, Double>?, excluded: Set<LocalDate>, today: LocalDate, minDays: Int, minScale: Double, dir: Int,
): WeekShift? = weekCheck(daily, weights, excluded, today, minDays, minScale, dir)?.shift

fun computeSignals(
    daily: Map<TrendMetric, Map<LocalDate, Double>>, labs: Map<TrendMetric, List<LabSample>>, otherLabs: List<FlagLab>,
    symptomMax: Map<LocalDate, Int>, excluded: Set<LocalDate>, today: LocalDate, cfg: SignalConfig,
    weights: Map<TrendMetric, Map<LocalDate, Double>> = emptyMap(),
): List<Signal> {
    val out = ArrayList<Signal>()
    fun shown(s: LabSample, d: Int) = s.comparator.orEmpty() + num(s.value, d)
    fun fresh(s: LabSample) = ChronoUnit.DAYS.between(s.date, today) <= cfg.labDays

    // Abnormal and never checked again: silence after labDays would look like the all-clear
    fun stale(id: String, metric: TrendMetric?, name: Any, unit: String, s: LabSample, dec: Int) {
        val age = ChronoUnit.DAYS.between(s.date, today)
        if (age > cfg.labDays && age <= STALE_LAB_DAYS) out += Signal(id, metric,
            UiText(R.string.trends_signals_lab_stale, name, shown(s, dec), prettyUnit(unit), signalDate(s.date), age), s.date, weak = true)
    }

    // Lab
    labs[TrendMetric.CALPRO]?.lastOrNull()?.takeIf { isHigh(it.value, it.comparator, cfg.calproStrong) }
        ?.let { stale("calpro", TrendMetric.CALPRO, UiText(TrendMetric.CALPRO.labelRes), TrendMetric.CALPRO.unit, it, 0) }
    labs[TrendMetric.CRP]?.lastOrNull()?.takeIf { it.high }?.let { stale("crp", TrendMetric.CRP, UiText(TrendMetric.CRP.labelRes), TrendMetric.CRP.unit, it, 1) }
    labs[TrendMetric.CALPRO]?.lastOrNull()?.takeIf { fresh(it) && isHigh(it.value, it.comparator ?: "<".takeIf { _ -> it.censored }, cfg.calproHigh) }?.let {
        val strong = isHigh(it.value, it.comparator, cfg.calproStrong)
        out += Signal("calpro", TrendMetric.CALPRO,
            UiText(if (strong) R.string.trends_signals_calpro_strong else R.string.trends_signals_calpro,
                shown(it, 0), signalDate(it.date), num(cfg.calproHigh, 0)),
            it.date, strong = strong)
    }
    labs[TrendMetric.CRP]?.let { l ->
        val last = l.lastOrNull()?.takeIf { fresh(it) }
        // Previous value: not censored and not older than crpPrevDays; rise only if also above reference or ≥ crpMin
        val prev = if (l.size >= 2) l[l.size - 2] else null
        if (last != null) {
            val rise = prev != null && !prev.censored && !last.censored && prev.value > 0 &&
                ChronoUnit.DAYS.between(prev.date, last.date) <= cfg.crpPrevDays &&
                last.value >= cfg.crpFactor * prev.value && (last.high || last.value >= cfg.crpMin)
            if (last.high || rise) out += Signal("crp", TrendMetric.CRP,
                if (rise) UiText(R.string.trends_signals_crp_rise, num(last.value, 1), signalDate(last.date), num(last.value / prev!!.value, 1))
                else UiText(R.string.trends_signals_crp_above, shown(last, 1), signalDate(last.date)), last.date)
        }
    }
    for (o in otherLabs) {
        val newest = o.samples.maxByOrNull { it.date } ?: continue
        if (!o.wantHigh && newest.low) stale("lab:${o.label}", null, ParamNames.label(o.label), o.unit, newest, 1)
        val last = newest.takeIf { fresh(it) } ?: continue
        if ((o.wantHigh && last.high) || (!o.wantHigh && last.low))
            out += Signal("lab:${o.label}", null,
                UiText(if (o.wantHigh) R.string.trends_signals_lab_above else R.string.trends_signals_lab_below,
                    ParamNames.label(o.label), shown(last, 1), prettyUnit(o.unit), signalDate(last.date)), last.date)
    }

    // Wearable and stool: only lasting shifts of the weekly means
    fun stat(m: TrendMetric, label: Int, id: String, weak: Boolean = false): Signal? {
        val d = daily[m] ?: return null
        return statSignal(id, UiText(label), if (m.unitRes != 0) UiText(m.unitRes) else m.unit, m.decimals, d, weights[m], excluded, today, weak, m.minRecent, m.minScale, m.dir, m, null)
    }
    // HRV: morning measurement preferred as soon as it can be judged, otherwise nightly
    val hrvM = TrendMetric.HRV_MORNING.takeIf { m -> daily[m]?.let { weekCheck(it, null, excluded, today, m.minRecent, m.minScale, m.dir) } != null } ?: TrendMetric.HRV
    stat(hrvM, if (hrvM == TrendMetric.HRV_MORNING) R.string.trends_signals_hrv_morning_low else R.string.trends_signals_hrv_night_low, "hrv")?.let { out += it }
    stat(TrendMetric.RHR, R.string.trends_signals_rhr_high, "rhr")?.let { out += it }
    stat(TrendMetric.STOOLS, R.string.trends_signals_stools_high, "stools")?.let { out += it }
    stat(TrendMetric.HIGH_SHARE, R.string.trends_signals_share_high, "share")?.let { out += it }
    // Blood on any day of the last days
    daily[TrendMetric.BLOOD]?.filter { (d, v) -> v > 0 && !d.isAfter(today) && ChronoUnit.DAYS.between(d, today) < cfg.bloodDays }
        ?.keys?.maxOrNull()?.let { d ->
            out += Signal("blood", TrendMetric.BLOOD, UiText(R.string.trends_signals_blood, signalDate(d), cfg.bloodDays), d)
        }
    daily[TrendMetric.MUCUS]?.filter { (d, v) -> v > 0 && !d.isAfter(today) && ChronoUnit.DAYS.between(d, today) < cfg.bloodDays }
        ?.keys?.maxOrNull()?.let { d ->
            out += Signal("mucus", TrendMetric.MUCUS, UiText(R.string.trends_signals_mucus, signalDate(d), cfg.bloodDays), d)
        }
    // Symptoms: intensity ≥ n on at least k of the last 7 days
    val heavy = symptomMax.filter { (d, v) -> v >= cfg.symptomIntensity && !d.isAfter(today) && ChronoUnit.DAYS.between(d, today) < 7 }.keys
    if (heavy.size >= cfg.symptomMinDays) out += Signal("symptoms", TrendMetric.SYMPTOMS,
        UiText(R.string.trends_signals_symptoms, cfg.symptomIntensity, heavy.size), heavy.min())
    // Weight loss: neutral hint, it says nothing about the cause
    daily[TrendMetric.WEIGHT]?.let { weightLoss(it, today) }?.let {
        out += Signal("weight", TrendMetric.WEIGHT, if (it.slow) UiText(R.string.trends_signals_weight_slow, num(it.percent, 1), it.since.format(DATE_SHORT), num(it.from, 1), num(it.to, 1))
            else UiText(R.string.trends_signals_weight, num(it.percent, 1), signalDate(it.since), num(it.from, 1), num(it.to, 1)), it.since, weak = true, weightLoss = it)
    }
    // Steps only as a weak additional signal
    stat(TrendMetric.STEPS, R.string.trends_signals_steps_low, "steps", weak = true)?.let { out += it }
    return out
}

/** Weight loss within the last 6 months, [slow] = over a longer time: [from] kg on [since], [to] kg on [until]. */
class WeightLoss(val since: LocalDate, val until: LocalDate, val from: Double, val to: Double, val slow: Boolean = false) { val percent get() = (1 - to / from) * 100 }

const val WEIGHT_MONTHS = 6L
/** GLIM consensus, table 3: weight loss of more than 5 % within the past 6 months, or more than 10 % beyond 6 months (doi:10.1002/jcsm.12383). */
const val WEIGHT_LOSS_PCT = 5.0
const val WEIGHT_LOSS_SLOW_PCT = 10.0
/** GLIM gives no limit for "beyond 6 months"; own choice, so that a loss from years ago does not come up. */
const val WEIGHT_SLOW_MONTHS = 24L
/** Own choice: without a newer weight the hint goes away. */
private const val WEIGHT_FRESH_DAYS = 60L
/** Own choice: with neighbours further apart, a real gain and loss in between is possible. */
private const val WEIGHT_SLIP_DAYS = 60L

/**
 * Own choices for few and irregular entries: one value per week (median), three weeks are enough. The last two must both be
 * lower, so that one wrong entry does not count; an earlier value more than 5 % above both neighbours is
 * taken for a slip if they are close in time. The very first value has one neighbour only: a slip if that much lower within two weeks.
 */
fun weightLoss(daily: Map<LocalDate, Double>, today: LocalDate): WeightLoss? =
    lossSince(daily, today, WEIGHT_MONTHS, WEIGHT_LOSS_PCT, false) ?: lossSince(daily, today, WEIGHT_SLOW_MONTHS, WEIGHT_LOSS_SLOW_PCT, true)

private fun lossSince(daily: Map<LocalDate, Double>, today: LocalDate, months: Long, pct: Double, slow: Boolean): WeightLoss? {
    val start = today.minusMonths(months)
    val weeks = daily.filter { (d, v) -> v > 0 && !d.isAfter(today) }.entries.groupBy { weekOf(it.key) }.toSortedMap().values
        .map { l -> l.maxOf { it.key } to median(l.map { it.value }) }
    if (weeks.count { !it.first.isBefore(start) } < 3 || ChronoUnit.DAYS.between(weeks.last().first, today) > WEIGHT_FRESH_DAYS) return null
    val limit = 1 + WEIGHT_LOSS_PCT / 100
    fun slip(i: Int): Boolean {
        val next = weeks[i + 1]; val prev = weeks.getOrNull(i - 1)
        val close = if (prev == null) ChronoUnit.DAYS.between(weeks[i].first, next.first) <= 14 else ChronoUnit.DAYS.between(prev.first, next.first) <= WEIGHT_SLIP_DAYS
        return close && weeks[i].second > limit * maxOf(prev?.second ?: 0.0, next.second)
    }
    val before = weeks.dropLast(2).filterIndexed { i, w -> !w.first.isBefore(start) && !slip(i) }
    val top = before.maxByOrNull { it.second } ?: return null
    return WeightLoss(top.first, weeks.last().first, top.second, weeks.takeLast(2).maxOf { it.second }, slow).takeIf { it.percent > pct + 1e-9 }   // exactly the limit must not pass through rounding
}

/** Several independent signals at once (excluding weak ones): neutral additional hint, no probability. */
fun multipleSignals(signals: List<Signal>, min: Int = 3): Boolean = signals.count { !it.weak } >= min

/** Signal of a daily series, see [weekShift]. */
internal fun statSignal(
    id: String, label: UiText, unit: Any, decimals: Int, daily: Map<LocalDate, Double>, weights: Map<LocalDate, Double>?,
    excluded: Set<LocalDate>, today: LocalDate, weak: Boolean, minRecent: Int, minScale: Double, dir: Int, metric: TrendMetric?, customTrack: String?,
): Signal? {
    val s = weekShift(daily, weights, excluded, today, minRecent, minScale, dir) ?: return null
    return Signal(id, metric, UiText(R.string.trends_signals_stat, label, num(s.recent, decimals), unit, num(s.usual, decimals), s.since.format(DATE_SHORT)),
        s.since, weak = weak, customTrack = customTrack)
}
