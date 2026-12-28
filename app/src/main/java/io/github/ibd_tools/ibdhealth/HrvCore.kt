package io.github.ibd_tools.ibdhealth

import androidx.annotation.StringRes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/** One packet of the "Heart Rate Measurement" characteristic (GATT 0x2A37). RR values already in milliseconds. */
class HrmPacket(val heartRate: Int, val rrMs: List<Double>)

/** Pure logic of the HRV morning measurement (Polar H10, standard heart rate profile 0x180D); no Android dependencies apart from resource ids. */
object HrvCore {
    // Limits of the artifact filter: own choice, not taken from a guideline
    const val ARTIFACT_LIMIT = 0.20          // deviation from the local median
    const val WARN_ARTIFACT_PCT = 5.0        // above this: „Messung wiederholen“
    const val MIN_RR_MS = 300.0              // 200 … 30 beats/min
    const val MAX_RR_MS = 2000.0
    const val DEFAULT_TOTAL_S = 180
    const val DEFAULT_DISCARD_S = 30
    private const val HALF_WINDOW = 2        // local median over up to 5 beats

    /**
     * Parses one notification packet. Flags: bit0 = 16-bit heart rate, bit3 = energy (2 bytes) present,
     * bit4 = RR intervals present (any number, 2 bytes each, little-endian in 1/1024 s). Null for a broken packet.
     */
    fun parseHrm(d: ByteArray): HrmPacket? {
        if (d.isEmpty()) return null
        val flags = d[0].toInt() and 0xFF
        var i = 1
        val hr = if (flags and 0x01 != 0) {
            if (d.size < i + 2) return null
            ((d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8)).also { i += 2 }
        } else {
            if (d.size < i + 1) return null
            (d[i].toInt() and 0xFF).also { i += 1 }
        }
        if (flags and 0x08 != 0) i += 2
        val rr = ArrayList<Double>()
        if (flags and 0x10 != 0) {
            while (i + 1 < d.size) {
                val raw = (d[i].toInt() and 0xFF) or ((d[i + 1].toInt() and 0xFF) shl 8)
                rr += raw * 1000.0 / 1024.0
                i += 2
            }
        }
        return HrmPacket(hr, rr)
    }

    /**
     * Discards the first [discardS] seconds (measured as the sum of RR intervals) and returns the rest.
     * The total window [totalS] is also counted in RR time; beats after it are ignored.
     */
    fun window(rr: List<Double>, discardS: Int, totalS: Int): List<Double> {
        var t = 0.0
        val out = ArrayList<Double>()
        for (x in rr) {
            t += x
            if (t > totalS * 1000.0) break
            if (t > discardS * 1000.0) out += x
        }
        return out
    }

    /** Median of a non-empty list. */
    fun median(v: List<Double>): Double {
        val s = v.sorted(); val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }

    /** true = keep beat. Outside [MIN_RR_MS, MAX_RR_MS] or > 20 % away from the local median (±2 neighbors) = artifact. */
    fun keepMask(rr: List<Double>): BooleanArray = BooleanArray(rr.size) { i ->
        val x = rr[i]
        if (x < MIN_RR_MS || x > MAX_RR_MS) return@BooleanArray false
        val lo = maxOf(0, i - HALF_WINDOW); val hi = minOf(rr.size - 1, i + HALF_WINDOW)
        val med = median(rr.subList(lo, hi + 1))
        abs(x - med) <= ARTIFACT_LIMIT * med
    }

    @StringRes
    fun signalLabelRes(artifactPct: Double): Int = when {
        artifactPct < 2.0 -> R.string.hrv_core_signal_good
        artifactPct < WARN_ARTIFACT_PCT -> R.string.hrv_core_signal_moderate
        else -> R.string.hrv_core_signal_poor
    }

    /** Quick live RMSSD (ms) over the given beats; null with < [minDiffs] valid differences. */
    fun rmssdQuick(rr: List<Double>, minDiffs: Int = 10): Double? {
        if (rr.size < 2) return null
        val keep = keepMask(rr)
        val d = ArrayList<Double>()
        for (i in 1 until rr.size) if (keep[i] && keep[i - 1]) d += rr[i] - rr[i - 1]
        return if (d.size < minDiffs) null else sqrt(d.sumOf { it * it } / d.size)
    }

    /**
     * Metrics. RMSSD only from differences of directly consecutive beats that are both kept
     * (no differencing across a gap). Null if there is too little data (< 30 valid beats or < 20 differences).
     */
    fun compute(rr: List<Double>): HrvStats? {
        if (rr.size < 2) return null
        val keep = keepMask(rr)
        val kept = rr.filterIndexed { i, _ -> keep[i] }
        if (kept.size < 30) return null
        val diffs = ArrayList<Double>()
        for (i in 1 until rr.size) if (keep[i] && keep[i - 1]) diffs += rr[i] - rr[i - 1]
        if (diffs.size < 20) return null
        val rmssd = sqrt(diffs.sumOf { it * it } / diffs.size)
        val mean = kept.average()
        val sdnn = sqrt(kept.sumOf { (it - mean) * (it - mean) } / (kept.size - 1))
        val removed = rr.size - kept.size
        return HrvStats(
            rmssd = rmssd, lnRmssd = ln(rmssd), sdnn = sdnn, meanHr = 60000.0 / mean,
            artifactPct = 100.0 * removed / rr.size, beats = rr.size, usedBeats = kept.size,
            durationS = rr.sum() / 1000.0,
        )
    }
}

/** One point of the trend curve: day, lnRMSSD (daily mean) and – for spot measurements – the time of day (0…1). */
data class HrvDayPoint(val day: java.time.LocalDate, val ln: Double, val dayFraction: Double = 0.0)

object HrvSeries {
    /** Morning measurements: one point per day (mean of the day's lnRMSSD values). Spot measurements are never included. */
    fun morning(rs: List<HrvRecord>): List<HrvDayPoint> =
        rs.filter { it.type == HrvType.MORGEN }
            .groupBy { java.time.Instant.ofEpochMilli(it.epochMs).atZone(ZoneId.of(it.zoneId)).toLocalDate() }
            .toSortedMap().map { (d, l) -> HrvDayPoint(d, l.map { it.s.lnRmssd }.average()) }

    /** Spot measurements individually, with time of day, for display only (not part of the morning statistics). */
    fun spots(rs: List<HrvRecord>): List<HrvDayPoint> =
        rs.filter { it.type == HrvType.SPOT }.map {
            val t = java.time.Instant.ofEpochMilli(it.epochMs).atZone(ZoneId.of(it.zoneId))
            HrvDayPoint(t.toLocalDate(), it.s.lnRmssd, t.toLocalTime().toSecondOfDay() / 86400.0)
        }

    /** Rolling mean over the measurement days of the last [days] calendar days (including the day itself; only windows with ≥ [minN] values). */
    fun rolling(points: List<HrvDayPoint>, days: Int = 7, minN: Int = 1): List<HrvDayPoint> =
        points.mapNotNull { p ->
            val v = points.filter { !it.day.isAfter(p.day) && it.day.isAfter(p.day.minusDays(days.toLong())) }.map { it.ln }
            if (v.size < minN) null else HrvDayPoint(p.day, v.average())
        }

    /** Rolling mean ± sample SD over the measurement days of the last [days] calendar days (only windows with ≥ max(2, [minN]) values). */
    fun rollingSd(points: List<HrvDayPoint>, days: Int = 7, minN: Int = 2): List<BandPt> =
        points.mapNotNull { p ->
            val v = points.filter { !it.day.isAfter(p.day) && it.day.isAfter(p.day.minusDays(days.toLong())) }.map { it.ln }
            if (v.size < maxOf(2, minN)) return@mapNotNull null
            val m = v.average()
            val sd = kotlin.math.sqrt(v.sumOf { (it - m) * (it - m) } / (v.size - 1))
            BandPt(p.day.toEpochDay().toDouble(), m - sd, m + sd)
        }
}

data class HrvStats(
    val rmssd: Double, val lnRmssd: Double, val sdnn: Double, val meanHr: Double,
    val artifactPct: Double, val beats: Int, /** Only known right after measuring: not in the file, 0 when read. */ val usedBeats: Int, val durationS: Double,
    /** LF and HF power in ms² of measurements by app versions up to 1.3: no longer calculated or shown, only kept in the file. */
    val lf: Double? = null, val hf: Double? = null,
) {
    /** Good < 2 % artifacts, moderate < 5 %, otherwise poor. */
    @get:StringRes
    val signalRes: Int get() = HrvCore.signalLabelRes(artifactPct)
    val repeatAdvised get() = artifactPct > HrvCore.WARN_ARTIFACT_PCT
}

/** MORGEN counts toward the morning statistics, SPOT (any time of day) is stored and shown but not counted. */
enum class HrvType(val csv: String) { MORGEN("morgen"), SPOT("spot") }

/** A stored measurement (one CSV line). [epochMs] = start of the evaluation, [zoneId] at the time of measurement. */
data class HrvRecord(val epochMs: Long, val zoneId: String, val discardedS: Int, val s: HrvStats, val type: HrvType = HrvType.MORGEN)

object HrvCsv {
    const val FILE = "hrv_messungen.csv"
    const val HEADER = "datum,zeit,zeitzone,dauer_s,verworfen_s,rmssd_ms,ln_rmssd,sdnn_ms,hf_mittel,artefakt_prozent,rr_anzahl,typ,lf_ms2,hf_ms2"
    private val D = DateTimeFormatter.ISO_LOCAL_DATE
    private val T = DateTimeFormatter.ofPattern("HH:mm:ss")

    private fun f(x: Double, n: Int) = String.format(java.util.Locale.ROOT, "%.${n}f", x)

    /** When the clocks go back an hour occurs twice; reading takes the first one, so the second is written with its offset, which every version reads. */
    private fun zone(t: java.time.ZonedDateTime, id: String): String =
        if (t.offset == t.withEarlierOffsetAtOverlap().offset) id else t.offset.id

    fun line(r: HrvRecord): String {
        val z = ZoneId.of(r.zoneId); val t = Instant.ofEpochMilli(r.epochMs).atZone(z)
        val s = r.s
        return listOf(D.format(t), T.format(t), zone(t, r.zoneId), f(s.durationS, 0), r.discardedS.toString(), f(s.rmssd, 1), f(s.lnRmssd, 3),
            f(s.sdnn, 1), f(s.meanHr, 1), f(s.artifactPct, 1), s.beats.toString(), r.type.csv, s.lf?.let { f(it, 1) } ?: "", s.hf?.let { f(it, 1) } ?: "").joinToString(",")
    }

    fun write(rs: List<HrvRecord>): String =
        HEADER + "\n" + rs.sortedBy { it.epochMs }.joinToString("") { line(it) + "\n" }

    /** Reads a CSV; unreadable lines are counted. The merge key is the timestamp. */
    fun parse(text: String): Pair<List<HrvRecord>, Int> {
        val out = ArrayList<HrvRecord>(); var bad = 0
        for ((n, raw) in text.removePrefix("\uFEFF").lineSequence().withIndex()) {
            val l = raw.trim()
            if (l.isEmpty() || (n == 0 && l.startsWith("datum"))) continue
            val c = l.split(',')
            try {
                require(c.size == 11 || c.size == 12 || c.size == 14)
                val type = if (c.size >= 12) HrvType.values().first { it.csv == c[11] } else HrvType.MORGEN
                val z = ZoneId.of(c[2])
                val ms = java.time.LocalDateTime.parse(c[0] + "T" + c[1]).atZone(z).toInstant().toEpochMilli()
                val rmssd = c[5].toDouble()
                out += HrvRecord(ms, c[2], c[4].toInt(), HrvStats(
                    rmssd = rmssd, lnRmssd = c[6].toDouble(), sdnn = c[7].toDouble(), meanHr = c[8].toDouble(),
                    artifactPct = c[9].toDouble(), beats = c[10].toInt(), usedBeats = 0, durationS = c[3].toDouble(),
                    lf = c.getOrNull(12)?.toDoubleOrNull(), hf = c.getOrNull(13)?.toDoubleOrNull()), type)
            } catch (e: Exception) { bad++ }
        }
        return out to bad
    }

    /** Union by timestamp (on a tie the entry from [b] wins). */
    fun merge(a: List<HrvRecord>, b: List<HrvRecord>): List<HrvRecord> =
        (a.associateBy { it.epochMs } + b.associateBy { it.epochMs }).values.sortedBy { it.epochMs }
}
