package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.max

/**
 * Custom tracks in the Trends tab: arbitrary lab series and further body series. Same z definition as the fixed tracks
 * (7-day mean against non-overlapping weekly blocks, or normal values for lab). Signals only if the user switches them on.
 */

/** kind: "lab" (key = series key, usually LOINC) or "body" (key = [BodyField.key]); [signalDir] 0 = no signal, +1 = high unfavourable, −1 = low unfavourable. */
data class CustomDef(val kind: String, val key: String, val label: String, val unit: String, val log: Boolean = false, val signalDir: Int = 0) {
    val id: String get() = "c:$kind:$key"
}

private const val SEP = '\u001F'

fun encodeCustom(l: List<CustomDef>): String = l.joinToString("\n") { d ->
    listOf(d.kind, d.key, d.label, d.unit, if (d.log) "1" else "0", d.signalDir.toString()).joinToString(SEP.toString()) { it.replace('\n', ' ').replace(SEP, ' ') }
}

fun decodeCustom(s: String): List<CustomDef> = s.lines().mapNotNull { line ->
    val p = line.split(SEP)
    if (p.size < 6 || (p[0] != "lab" && p[0] != "body") || p[1].isBlank()) null
    else CustomDef(p[0], p[1], p[2], p[3], p[4] == "1", p[5].toIntOrNull()?.coerceIn(-1, 1) ?: 0)
}.distinctBy { it.id }

/** A body series from the cache that is not already present as a fixed metric. */
class BodyField(
    /** [label] is data (stored in the custom track definition); [labelRes] is what is displayed. */
    val key: String, val label: String, @StringRes val labelRes: Int, val unit: String, val decimals: Int, val cumulative: Boolean, val minScale: Double,
    val select: (BodyData) -> Map<LocalDate, Double>,
)

object BodyFields {
    private fun days(l: List<DayVal>) = l.associate { it.date to it.v }
    private fun hours(b: BodyData, f: (SleepNight) -> Double?) = b.sleep.mapNotNull { n -> f(n)?.let { n.date to it / 60.0 } }.toMap()
    val all = listOf(
        BodyField("spo2", "Sauerstoffsättigung", R.string.trends_custom_body_spo2, "%", 1, false, 0.3) { days(it.spo2) },
        BodyField("dist", "Strecke", R.string.trends_custom_body_dist, "km", 1, true, 0.3) { days(it.distanceKm) },
        BodyField("kcal", "Energie (gesamt)", R.string.trends_custom_body_kcal, "kcal", 0, true, 100.0) { days(it.energyKcal) },
        BodyField("hr_mean", "Herzfrequenz Ø", R.string.trends_custom_body_hr_mean, "bpm", 0, false, 1.0) { days(it.hrMean) },
        BodyField("hr_max", "Herzfrequenz Max", R.string.trends_custom_body_hr_max, "bpm", 0, false, 3.0) { days(it.hrMax) },
        BodyField("hr_min", "Herzfrequenz Min", R.string.trends_custom_body_hr_min, "bpm", 0, false, 1.0) { days(it.hrMin) },
        BodyField("sleep_deep", "Tiefschlaf", R.string.trends_custom_body_sleep_deep, "h", 1, false, 0.3) { b -> hours(b) { it.deepMin } },
        BodyField("sleep_light", "Leichtschlaf", R.string.trends_custom_body_sleep_light, "h", 1, false, 0.4) { b -> hours(b) { it.lightMin } },
        BodyField("sleep_rem", "REM-Schlaf", R.string.trends_custom_body_sleep_rem, "h", 1, false, 0.3) { b -> hours(b) { it.remMin } },
        BodyField("hrv_night", "Nacht-HRV", R.string.trends_custom_body_hrv_night, "ms", 0, false, 2.0) { it.hrvNight.associate { d -> d.date to d.v } },
        BodyField("sleep_awake", "Wachzeit im Schlaf", R.string.trends_custom_body_sleep_awake, "h", 1, false, 0.2) { b -> hours(b) { it.awakeMin } },
    )
    fun byKey(k: String) = all.firstOrNull { it.key == k }
    /** Fields with data (without those already taken by a [def]). */
    fun available(b: BodyData?): List<BodyField> = if (b == null) emptyList() else all.filter { it.select(b).isNotEmpty() }
}

/** Ready-to-draw description of a track (fixed or custom). */
class TrackSpec(
    val id: String, val label: String, val unit: String, val decimals: Int, val lab: Boolean, val log: Boolean,
    val daily: Map<LocalDate, Double>, val samples: List<LabSample>, val baseline: Baseline?, val minRecent: Int, val custom: Boolean,
    val changeFloor: Double = 0.0,
    /** Resource ids overriding [label]/[unit] if not 0. */
    val labelRes: Int = 0,
    val unitRes: Int = 0,
)

fun trackOf(spec: TrackSpec, from: LocalDate, to: LocalDate, zMode: Boolean): TrackData =
    if (spec.lab) buildLabTrack(spec.samples, from, to, spec.baseline, zMode, spec.log)
    else buildTrackN(spec.minRecent, spec.daily, from, to, spec.baseline, zMode)

/** Row for „Stand jetzt“ of a custom track. */
class StatusRow(
    val id: String, val label: String, val unit: String, val decimals: Int,
    val stat: Stat?, val last: LabSample?, val signal: Boolean,
    val labelRes: Int = 0,
)

class CustomResult(val specs: List<TrackSpec>, val rows: List<StatusRow>, val signals: List<Signal>)

fun buildCustom(
    defs: List<CustomDef>, body: BodyData?, labOf: (String) -> Pair<String, List<LabSample>>?,
    excluded: Set<LocalDate>, today: LocalDate, cfg: SignalConfig,
): CustomResult {
    val specs = ArrayList<TrackSpec>(); val rows = ArrayList<StatusRow>(); val sigs = ArrayList<Signal>()
    for (d in defs) {
        if (d.kind == "body") {
            val f = BodyFields.byKey(d.key) ?: continue
            val raw = body?.let { f.select(it) } ?: continue
            val daily = java.util.TreeMap(if (f.cumulative) raw.filterKeys { it.isBefore(today) } else raw)
            if (daily.isEmpty()) continue
            val scale = f.minScale
            val base = baselineGeneric(daily, today.minusDays(TrendParams.RECENT_DAYS.toLong()), excluded, 3, scale)
            specs += TrackSpec(d.id, d.label, f.unit, f.decimals, false, false, daily, emptyList(), base, 3, true, scale,
                labelRes = f.labelRes)
            val st = statCore(daily, today, excluded, null, 3, scale)
            val sig = if (d.signalDir != 0) statSignal(d.id, UiText(f.labelRes), f.unit, f.decimals, daily, null, excluded, today, cfg, false, 3, scale, d.signalDir, null, d.id) else null
            sig?.let { sigs += it }
            rows += StatusRow(d.id, d.label, f.unit, f.decimals, st, null, sig != null, f.labelRes)
        } else {
            val (unit, samples) = labOf(d.key) ?: continue
            if (samples.isEmpty()) continue
            val sorted = samples.sortedBy { it.date }
            val floor = if (d.log) 0.3 else max(1e-9, 0.05 * abs(Stats.median(sorted.map { it.value })))
            specs += TrackSpec(
                d.id, ParamNames.label(d.label), unit, 1, true, d.log, emptyMap(), sorted,
                customLabBaseline(sorted, today, d.log), 1, true, floor,
            )
            val last = sorted.last()
            val hit = d.signalDir != 0 && ChronoUnit.DAYS.between(last.date, today) <= cfg.labDays &&
                ((d.signalDir > 0 && last.high) || (d.signalDir < 0 && last.low))
            if (hit) sigs += Signal(d.id, null,
                UiText(if (d.signalDir > 0) R.string.trends_signals_lab_above else R.string.trends_signals_lab_below,
                    ParamNames.label(d.label), String.format(java.util.Locale.getDefault(), "%.1f", last.value), unit, signalDate(last.date)),
                last.date, customTrack = d.id)
            rows += StatusRow(d.id, ParamNames.label(d.label), unit, 1, null, last, hit)
        }
    }
    return CustomResult(specs, rows, sigs)
}
