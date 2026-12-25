package io.github.ibd_tools.ibdhealth

import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Frequency domain of the RR series via Lomb-Scargle periodogram. It works directly on the unevenly spaced,
 * kept beats: no interpolation, artifact gaps do no harm. Power in ms² (the band's share of variance).
 * LF 0.04–0.15 Hz, HF 0.15–0.40 Hz (Task Force, Eur Heart J 1996;17:354-381). The Task Force asks for at least ten
 * wavelengths of the lower limit, gives about 2 min for LF and prefers 5 min; ten LF wavelengths (250 s) are used as the limit here.
 */
object HrvFreq {
    const val LF_LO = 0.04; const val LF_HI = 0.15; const val HF_HI = 0.40
    const val MIN_SPAN_S = 90.0
    const val MIN_BEATS = 60
    const val STANDARD_SPAN_S = 300.0
    /** Frequency grid spacing: fine enough relative to the spectral resolution 1/T (otherwise the line width is undersampled). */
    private fun df(span: Double) = (1.0 / (5 * span)).coerceIn(0.0005, 0.005)

    class Bands(val lf: Double, val hf: Double, val spanS: Double) {
        val ratio: Double get() = if (hf > 0) lf / hf else Double.NaN
        /** Below ~250 s of usable recording, LF and LF/HF are only marked as approximations. */
        val approximate: Boolean get() = spanS < RELIABLE_LF_SPAN_S
    }

    const val RELIABLE_LF_SPAN_S = 250.0   // about ten times the longest LF period (25 s)

    /** Breathing rate from the spectral peak. [inHfBand] = peak lies in 0.15–0.40 Hz (9–24/min), otherwise the HF band is unreliable. */
    class Breathing(val perMin: Double) {
        val inHfBand: Boolean get() = perMin >= LF_HI * 60 - 1e-9 && perMin <= HF_HI * 60 + 1e-9
        fun label(): UiText = when {
            inHfBand -> UiText(R.string.hrv_freq_breathing_approx, perMin.toInt())
            perMin < LF_HI * 60 -> UiText(R.string.hrv_freq_breathing_below)
            else -> UiText(R.string.hrv_freq_breathing_above)
        }
    }

    private class Series(val t: DoubleArray, val y: DoubleArray, val span: Double)

    /** Time = sum of all RR (including discarded ones, so the time axis is correct); y = kept RR with linear trend removed. */
    private fun series(rr: List<Double>, keep: BooleanArray): Series? {
        val ts = ArrayList<Double>(); val ys = ArrayList<Double>()
        var t = 0.0
        for (i in rr.indices) { t += rr[i] / 1000.0; if (keep[i]) { ts += t; ys += rr[i] } }
        if (ts.size < 10) return null
        val n = ts.size
        val tm = ts.average(); val ym = ys.average()
        var sxy = 0.0; var sxx = 0.0
        for (i in 0 until n) { sxy += (ts[i] - tm) * (ys[i] - ym); sxx += (ts[i] - tm) * (ts[i] - tm) }
        val slope = if (sxx > 0) sxy / sxx else 0.0
        return Series(ts.toDoubleArray(), DoubleArray(n) { ys[it] - ym - slope * (ts[it] - tm) }, ts.last() - ts.first())
    }

    /** Unnormalized Lomb-Scargle power at frequency [f] (Hz). */
    private fun ls(s: Series, f: Double): Double {
        val w = 2 * PI * f
        var s2 = 0.0; var c2 = 0.0
        for (t in s.t) { s2 += sin(2 * w * t); c2 += cos(2 * w * t) }
        val tau = atan2(s2, c2) / (2 * w)
        var yc = 0.0; var ys = 0.0; var cc = 0.0; var ss = 0.0
        for (i in s.t.indices) {
            val a = w * (s.t[i] - tau); val c = cos(a); val sn = sin(a)
            yc += s.y[i] * c; ys += s.y[i] * sn; cc += c * c; ss += sn * sn
        }
        return 0.5 * ((if (cc > 0) yc * yc / cc else 0.0) + (if (ss > 0) ys * ys / ss else 0.0))
    }

    /** Variance in the band [lo, hi): (2/N)·T·Δf·ΣP. A sine oscillation of amplitude A yields A²/2. */
    private fun band(s: Series, lo: Double, hi: Double): Double {
        val d = df(s.span)
        var sum = 0.0; var f = lo + d / 2
        while (f < hi) { sum += ls(s, f); f += d }
        return 2.0 / s.t.size * s.span * d * sum
    }

    /** Null with fewer than [MIN_BEATS] valid beats or less than [MIN_SPAN_S] of recording time. */
    fun bands(rr: List<Double>, keep: BooleanArray): Bands? {
        val s = series(rr, keep) ?: return null
        if (s.t.size < MIN_BEATS || s.span < MIN_SPAN_S) return null
        return Bands(band(s, LF_LO, LF_HI), band(s, LF_HI, HF_HI), s.span)
    }

    /** Spectral peak within 0.10–0.50 Hz; null with too little data (< 30 s, < 20 beats). */
    fun breathing(rr: List<Double>, keep: BooleanArray): Breathing? {
        val s = series(rr, keep) ?: return null
        if (s.t.size < 20 || s.span < 30) return null
        val d = df(s.span)
        var best = 0.0; var bf = Double.NaN; var f = 0.10
        while (f <= 0.50) { val p = ls(s, f); if (p > best) { best = p; bf = f }; f += d }
        return if (bf.isNaN()) null else Breathing(bf * 60)
    }
}
