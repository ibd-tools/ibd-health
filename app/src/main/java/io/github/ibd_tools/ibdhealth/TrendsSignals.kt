package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Thresholds of the abnormalities (changeable in the app). */
data class SignalConfig(
    val calproHigh: Double = 50.0,
    val calproStrong: Double = 150.0,
    /** Deviation (robust z) in the unfavourable direction from which a signal triggers (1.5 instead of 1: otherwise with 6 metrics at least one signal ~65 % of the time). */
    val zOn: Double = 1.5,
    /** Hysteresis: the signal only switches off once the deviation falls below this value again. */
    val zOff: Double = 0.75,
    /** The signal only applies if the deviation reaches at least [zOff] on this many of the last 7 days. */
    val persistDays: Int = 5,
    val crpFactor: Double = 2.0,
    /** A CRP rise only counts if the new value is above the reference or at least this high (mg/l). */
    val crpMin: Double = 5.0,
    /** … and the previous value is at most this old. */
    val crpPrevDays: Int = 180,
    val labDays: Int = 90,
    val bloodDays: Int = 14,
    val symptomIntensity: Int = 2,
    val symptomMinDays: Int = 3,
)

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
private fun sgn(x: Double) = signedNum(x, 1)
/** Short day.month, ordered by the resource (args: day, month). */
/** German uses the number of the month, English its name: never digits only, 12/11 could be read both ways. */
internal fun signalDate(d: LocalDate) = UiText(R.string.trends_signals_day_month, d.dayOfMonth, d.monthValue,
    d.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.UK))

/**
 * On/off with hysteresis over a daily sequence of unfavourable deviations (null = no statement, state stays):
 * on from [on], off only below [off]; after [resetAfterNull] days without a statement the state is reset. Result: state at the end and the day it last switched on.
 */
fun hysteresis(values: List<Pair<LocalDate, Double?>>, on: Double, off: Double, resetAfterNull: Int = 7): Pair<Boolean, LocalDate?> {
    var active = false; var since: LocalDate? = null; var nulls = 0
    for ((d, u) in values) {
        if (u == null) { if (++nulls >= resetAfterNull) { active = false; since = null }; continue }
        nulls = 0
        if (!active && u >= on) { active = true; since = d }
        else if (active && u < off) { active = false; since = null }
    }
    return active to since
}

fun computeSignals(
    daily: Map<TrendMetric, Map<LocalDate, Double>>, labs: Map<TrendMetric, List<LabSample>>, otherLabs: List<FlagLab>,
    symptomMax: Map<LocalDate, Int>, excluded: Set<LocalDate>, today: LocalDate, cfg: SignalConfig,
    weights: Map<TrendMetric, Map<LocalDate, Double>> = emptyMap(),
): List<Signal> {
    val out = ArrayList<Signal>()
    fun shown(s: LabSample, d: Int) = s.comparator.orEmpty() + num(s.value, d)
    fun fresh(s: LabSample) = ChronoUnit.DAYS.between(s.date, today) <= cfg.labDays

    // Lab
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
        val last = o.samples.maxByOrNull { it.date }?.takeIf { fresh(it) } ?: continue
        if ((o.wantHigh && last.high) || (!o.wantHigh && last.low))
            out += Signal("lab:${o.label}", null,
                UiText(if (o.wantHigh) R.string.trends_signals_lab_above else R.string.trends_signals_lab_below,
                    ParamNames.label(o.label), shown(last, 1), prettyUnit(o.unit), signalDate(last.date)), last.date)
    }

    // Wearable and BM: 7-day mean against baseline, with hysteresis over the last months
    fun stat(m: TrendMetric, label: Int, id: String, weak: Boolean = false): Signal? {
        val d = daily[m] ?: return null
        return statSignal(id, UiText(label), if (m.unitRes != 0) UiText(m.unitRes) else m.unit, m.decimals, d, weights[m], excluded, today, cfg, weak, m.minRecent, m.minScale, m.dir, m, null)
    }
    // HRV: morning measurement preferred, otherwise nightly
    val hrvM = TrendMetric.HRV_MORNING.takeIf { m -> daily[m]?.let { currentStatus(m, it, today, excluded) } != null } ?: TrendMetric.HRV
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
        out += Signal("weight", TrendMetric.WEIGHT, UiText(R.string.trends_signals_weight, num(it.percent, 1), signalDate(it.since), num(it.from, 1), num(it.to, 1)), it.since, weak = true, weightLoss = it)
    }
    // Steps only as a weak additional signal
    stat(TrendMetric.STEPS, R.string.trends_signals_steps_low, "steps", weak = true)?.let { out += it }
    return out
}

/** Weight loss within the last 6 months: [from] kg on [since], [to] kg on [until]. */
class WeightLoss(val since: LocalDate, val until: LocalDate, val from: Double, val to: Double) { val percent get() = (1 - to / from) * 100 }

const val WEIGHT_MONTHS = 6L
/** GLIM consensus, table 3: weight loss of more than 5 % within the past 6 months (doi:10.1002/jcsm.12383). */
const val WEIGHT_LOSS_PCT = 5.0
/** Own choice: without a newer weight the hint goes away. */
private const val WEIGHT_FRESH_DAYS = 60L

/**
 * Own choices for few and irregular entries: one value per week (median), three weeks are enough. The last two must both be
 * lower, so that one wrong entry does not count; an earlier value more than 5 % above both neighbours is taken for a slip.
 */
fun weightLoss(daily: Map<LocalDate, Double>, today: LocalDate): WeightLoss? {
    val start = today.minusMonths(WEIGHT_MONTHS)
    val weeks = daily.filter { (d, v) -> v > 0 && !d.isBefore(start) && !d.isAfter(today) }.entries.groupBy { weekOf(it.key) }.toSortedMap().values
        .map { l -> l.maxOf { it.key } to median(l.map { it.value }) }
    if (weeks.size < 3 || ChronoUnit.DAYS.between(weeks.last().first, today) > WEIGHT_FRESH_DAYS) return null
    val limit = 1 + WEIGHT_LOSS_PCT / 100
    val before = weeks.dropLast(2).filterIndexed { i, w -> i == 0 || w.second <= limit * maxOf(weeks[i - 1].second, weeks[i + 1].second) }
    val top = before.maxByOrNull { it.second } ?: return null
    return WeightLoss(top.first, weeks.last().first, top.second, weeks.takeLast(2).maxOf { it.second }).takeIf { it.percent > WEIGHT_LOSS_PCT + 1e-9 }   // exactly 5 % must not pass through rounding
}

/** Several independent signals at once (excluding weak ones): neutral additional hint, no probability. */
fun multipleSignals(signals: List<Signal>, min: Int = 3): Boolean = signals.count { !it.weak } >= min

/**
 * Signal of a daily series: 7-day mean against the weekly-block baseline, hysteresis over [TrendParams.HISTORY_DAYS] days and
 * minimum duration ([SignalConfig.persistDays] of 7 days above the off threshold). [dir] +1 high, −1 low, 0 both sides unfavourable.
 */
internal fun statSignal(
    id: String, label: UiText, unit: Any, decimals: Int, daily: Map<LocalDate, Double>, weights: Map<LocalDate, Double>?,
    excluded: Set<LocalDate>, today: LocalDate, cfg: SignalConfig, weak: Boolean, minRecent: Int, minScale: Double, dir: Int,
    metric: TrendMetric?, customTrack: String?,
): Signal? {
    fun unfav(z: Double) = if (dir == 0) kotlin.math.abs(z) else z * dir
    val now = statCore(daily, today, excluded, weights, minRecent, minScale) ?: return null
    val hist = (TrendParams.HISTORY_DAYS downTo 0).map { k ->
        val day = today.minusDays(k.toLong()); day to statCore(daily, day, excluded, weights, minRecent, minScale)?.let { unfav(it.z) }
    }
    val (active, since) = hysteresis(hist, cfg.zOn, cfg.zOff)
    // additionally: above the off threshold on at least persistDays of the last 7 days (no alarm after a single outlier day)
    val days = hist.takeLast(7).count { (it.second ?: Double.NEGATIVE_INFINITY) >= cfg.zOff }
    if (!active || days < cfg.persistDays) return null
    return Signal(id, metric,
        if (since == null) UiText(R.string.trends_signals_stat, label, num(now.recent, decimals), unit, num(now.baseline.median, decimals), sgn(now.z))
        else UiText(R.string.trends_signals_stat_since, label, num(now.recent, decimals), unit, num(now.baseline.median, decimals), sgn(now.z), signalDate(since)),
        since, weak = weak, customTrack = customTrack)
}
