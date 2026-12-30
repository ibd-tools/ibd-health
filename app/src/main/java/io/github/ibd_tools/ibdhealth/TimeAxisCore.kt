package io.github.ibd_tools.ibdhealth

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** Visible window of the time axis; x in epoch days (Double), [from] < [to]. */
data class TimeWindow(val from: Double, val to: Double) {
    val span: Double get() = to - from
    operator fun contains(x: Double): Boolean = x >= from && x <= to
}

/** Data point; x in epoch days. Separate name because [Pt] (TrendsCore) is already taken. */
data class TimePt(val x: Double, val y: Double)

/** Band sample (min/max or lo/hi) at position x. */
data class BandPt(val x: Double, val lo: Double, val hi: Double)

/** Axis tick: x in epoch days; [major] = start of a month or year. */
data class Tick(val x: Double, val label: String, val major: Boolean)

/**
 * Shared, pure logic of the time-axis charts (no Android/Compose): clamp the window,
 * pan, zoom, axis ticks, gaps (missing days = not recorded, never interpolated),
 * moving average, y range.
 */
object TimeAxis {
    // ---- Window ----

    /**
     * Clamps [w] to [domain]: span in [minSpan, maxSpan] (itself at most the domain span;
     * if the domain is shorter than [minSpan], the domain span applies), window lies entirely within the domain.
     */
    fun clampWindow(w: TimeWindow, domain: TimeWindow, minSpan: Double, maxSpan: Double = Double.MAX_VALUE): TimeWindow {
        val dSpan = domain.span
        if (dSpan <= 0.0) return domain
        val hiSpan = min(maxSpan, dSpan)
        val loSpan = min(minSpan, hiSpan)
        val span = w.span.coerceIn(loSpan, hiSpan)
        val from = w.from.coerceIn(domain.from, domain.to - span)
        return TimeWindow(from, from + span)
    }

    /** Pans [w] by [dxFraction] × span (positive = later), clamped to [domain]. */
    fun pan(w: TimeWindow, dxFraction: Double, domain: TimeWindow, minSpan: Double = 0.0): TimeWindow =
        clampWindow(TimeWindow(w.from + dxFraction * w.span, w.to + dxFraction * w.span), domain, minSpan)

    /**
     * Zooms around the anchor point [centerFraction] ∈ [0,1] (fraction of the window width); factor > 1 = in.
     * The anchor point stays in place as long as the domain edge does not take effect.
     */
    fun zoomAbout(
        w: TimeWindow, centerFraction: Double, factor: Double, domain: TimeWindow,
        minSpan: Double, maxSpan: Double = Double.MAX_VALUE,
    ): TimeWindow {
        if (factor <= 0.0 || factor.isNaN()) return clampWindow(w, domain, minSpan, maxSpan)
        val c = centerFraction.coerceIn(0.0, 1.0)
        val anchor = w.from + c * w.span
        val hiSpan = min(maxSpan, domain.span)
        val newSpan = (w.span / factor).coerceIn(min(minSpan, hiSpan), hiSpan)
        val from = anchor - c * newSpan
        return clampWindow(TimeWindow(from, from + newSpan), domain, minSpan, maxSpan)
    }

    fun toPx(x: Double, w: TimeWindow, left: Float, width: Float): Float =
        left + ((x - w.from) / w.span * width).toFloat()

    fun fromPx(px: Float, w: TimeWindow, left: Float, width: Float): Double =
        w.from + (px - left).toDouble() / width * w.span

    // ---- Axis ticks ----

    /** Nice axis scale: step 1, 2 or 5 × 10^k (same logic as Chart.kt niceTicks). */
    fun niceTicks(lo: Double, hi: Double, n: Int): Pair<List<Double>, Double> {
        val span = hi - lo
        if (span <= 0) return listOf(lo) to 1.0
        val raw = span / n
        val mag = 10.0.pow(floor(log10(raw)))
        val r = raw / mag
        val step = mag * when {
            r < 1.5 -> 1.0
            r < 3.0 -> 2.0
            r < 7.0 -> 5.0
            else -> 10.0
        }
        val ticks = ArrayList<Double>()
        var t = ceil(lo / step) * step
        while (t <= hi + step * 1e-9) {
            ticks += t
            t += step
        }
        return ticks to step
    }

    /**
     * Ticks for an axis of natural logarithms: round values (1, 2 or 5 × 10^k, at most about [n]) instead of powers of e.
     * [lo], [hi] and the result are logarithms; [smallest] is the smallest value the labels can show.
     */
    fun logTicks(lo: Double, hi: Double, n: Int, smallest: Double = 0.0): List<Double> {
        for (mantissas in listOf(listOf(1.0, 2.0, 5.0), listOf(1.0, 3.0), listOf(1.0))) {
            val out = (floor(lo / ln(10.0)).toInt()..ceil(hi / ln(10.0)).toInt()).flatMap { k -> mantissas.map { it * 10.0.pow(k) } }
                .filter { it >= smallest }.map { ln(it) }.filter { it in lo..hi }
            if (out.size in 2..n) return out
            if (out.size < 2) break
        }
        // Narrow range: evenly spaced values, still round
        return niceTicks(exp(lo), exp(hi), n).first.filter { it > 0 && it >= smallest }.map { ln(it) }
    }

    fun tickLabel(v: Double, step: Double): String {
        val decimals = max(0, -floor(log10(step)).toInt())
        return BigDecimal.valueOf(v).setScale(decimals, RoundingMode.HALF_UP).toPlainString()
    }

    private class Step(val approxDays: Double, val kind: Char, val n: Int)   // kind: 'd' days, 'm' months, 'y' years

    private val STEPS = listOf(
        Step(1.0, 'd', 1), Step(2.0, 'd', 2), Step(7.0, 'd', 7), Step(14.0, 'd', 14),
        Step(30.4, 'm', 1), Step(91.3, 'm', 3), Step(182.6, 'm', 6),
        Step(365.25, 'y', 1), Step(730.5, 'y', 2), Step(1826.0, 'y', 5), Step(3652.0, 'y', 10),
    )

    /**
     * Date ticks for the visible window, at most about [targetCount]; step size grows with the span
     * (days, weeks, months, quarters, years). Labels in [locale]: day.month after [dayMonthPattern], month, month + year, year.
     * Week/14-day steps fall on Mondays. x ascending, all within [w].
     */
    fun dateTicks(
        w: TimeWindow, targetCount: Int, locale: Locale = Locale.getDefault(), dayMonthPattern: String = "d.M.",
    ): List<Tick> {
        if (w.span <= 0.0 || targetCount < 1) return emptyList()
        val step = STEPS.firstOrNull { w.span / it.approxDays <= targetCount } ?: STEPS.last()
        val out = ArrayList<Tick>()
        val from = ceil(w.from).toLong()
        val to = floor(w.to).toLong()
        if (to < from) return out
        when (step.kind) {
            'd' -> {
                var e: Long
                if (step.n >= 7) {
                    // Mondays: epoch day 0 was a Thursday, Monday = (e + 3) % 7 == 0
                    e = from + Math.floorMod(-(from + 3), 7L)
                    if (step.n == 14) while (Math.floorMod(e / 7, 2L) != 0L) e += 7
                } else {
                    e = ceilMultiple(from, step.n.toLong())
                }
                val dayMonth = DateTimeFormatter.ofPattern(dayMonthPattern, locale)
                while (e <= to) {
                    val d = LocalDate.ofEpochDay(e)
                    out += Tick(e.toDouble(), d.format(dayMonth), d.dayOfMonth == 1)
                    e += step.n
                }
            }
            'm' -> {
                var d = LocalDate.ofEpochDay(from).withDayOfMonth(1)
                if (d.toEpochDay() < from) d = d.plusMonths(1)
                while ((d.monthValue - 1) % step.n != 0) d = d.plusMonths(1)
                val fmt = DateTimeFormatter.ofPattern(if (w.span <= 200) "MMM" else "MMM yy", locale)
                while (d.toEpochDay() <= to) {
                    out += Tick(d.toEpochDay().toDouble(), d.format(fmt), d.monthValue == 1)
                    d = d.plusMonths(step.n.toLong())
                }
            }
            else -> {
                var y = LocalDate.ofEpochDay(from).year
                if (LocalDate.of(y, 1, 1).toEpochDay() < from) y++
                while (y % step.n != 0) y++
                while (true) {
                    val d = LocalDate.of(y, 1, 1)
                    if (d.toEpochDay() > to) break
                    out += Tick(d.toEpochDay().toDouble(), y.toString(), true)
                    y += step.n
                }
            }
        }
        return out
    }

    private fun ceilMultiple(v: Long, m: Long): Long = Math.floorDiv(v + m - 1, m) * m

    // ---- Series ----

    /** Index ranges of [xs] (sorted by x) within which no distance > [maxGap] occurs. */
    fun segments(xs: List<Double>, maxGap: Double): List<IntRange> {
        val out = ArrayList<IntRange>()
        var start = 0
        for (i in 1..xs.size) {
            if (i == xs.size || xs[i] - xs[i - 1] > maxGap) {
                if (i > start) out += start until i
                start = i
            }
        }
        return out
    }

    /**
     * Splits [points] (sorted by x; otherwise they get sorted) at gaps > [maxGap] (e.g. 1.0 = every missing day
     * splits). Points with NaN/∞ are discarded and split as well. Nothing is ever interpolated.
     */
    fun splitAtGaps(points: List<TimePt>, maxGap: Double): List<List<TimePt>> {
        val out = ArrayList<List<TimePt>>()
        var cur = ArrayList<TimePt>()
        for (p in points.sortedBy { it.x }) {
            if (!p.y.isFinite() || !p.x.isFinite()) {
                if (cur.isNotEmpty()) out += cur
                cur = ArrayList()
                continue
            }
            if (cur.isNotEmpty() && p.x - cur.last().x > maxGap) {
                out += cur
                cur = ArrayList()
            }
            cur += p
        }
        if (cur.isNotEmpty()) out += cur
        return out
    }

    /**
     * Moving average, trailing like HrvSeries.rolling / rollingMean: for each point the mean of the
     * recorded points in (x − [windowDays], x], including the point itself. Only recorded days count;
     * the output has one point per input point (gaps are not filled).
     */
    fun movingAverage(points: List<TimePt>, windowDays: Double): List<TimePt> {
        val s = points.filter { it.y.isFinite() && it.x.isFinite() }.sortedBy { it.x }
        val out = ArrayList<TimePt>(s.size)
        var lo = 0
        var sum = 0.0
        for (i in s.indices) {
            sum += s[i].y
            while (lo < i && s[lo].x <= s[i].x - windowDays) { sum -= s[lo].y; lo++ }
            out += TimePt(s[i].x, sum / (i - lo + 1))
        }
        return out
    }

    // ---- y range ----

    /**
     * Auto range over [values] with padding [padFrac] (like LabChart: 8 %); degenerate (all equal) → ±10 % or ±1;
     * if all values were ≥ 0, the range does not slip below 0 when [snapZero]. null for empty input.
     */
    fun yRangeFor(values: List<Double>, padFrac: Double = 0.08, snapZero: Boolean = true): Pair<Double, Double>? {
        val v = values.filter { it.isFinite() }
        if (v.isEmpty()) return null
        var lo = v.min()
        var hi = v.max()
        val nonNeg = lo >= 0
        if (hi - lo < 1e-9) {
            val d = if (abs(hi) > 0) abs(hi) * 0.1 else 1.0
            lo -= d; hi += d
        }
        val pad = (hi - lo) * padFrac
        lo -= pad; hi += pad
        if (snapZero && nonNeg && lo < 0) lo = 0.0
        return lo to hi
    }

    /** y range of the points lying within the window (± [marginDays]); null if none is visible. */
    fun visibleRange(points: List<TimePt>, w: TimeWindow, marginDays: Double = 1.0, padFrac: Double = 0.08): Pair<Double, Double>? =
        yRangeFor(points.filter { it.x >= w.from - marginDays && it.x <= w.to + marginDays }.map { it.y }, padFrac)

    /** x of the entry in [xs] closest to [x] (null for an empty list). */
    fun nearestX(xs: List<Double>, x: Double): Double? = xs.minByOrNull { abs(it - x) }
}
