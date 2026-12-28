package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** Only changes over weeks to months; single outliers are left out on purpose (they say nothing about the course). */
enum class ChangePattern { PERSISTENT_SHIFT, TEMPORARY_EXCURSION, GRADUAL }

data class TrendChange(
    val trackId: String,
    val label: String,
    val unit: String,
    val logScale: Boolean,
    val pattern: ChangePattern,
    val from: LocalDate,
    val to: LocalDate,
    val delta: Double,
    /** Resource ids overriding [label]/[unit] if not 0. */
    val labelRes: Int = 0,
    val unitRes: Int = 0,
)

private data class ChangePoint(val date: LocalDate, val value: Double)
private data class SeasonalityResult(val isPeriodic: Boolean, val deseasonalized: DoubleArray)

/** Every level needs at least four weekly values over four weeks (first to last week: 21 days); shorter peaks are left out. */
private const val MIN_SEGMENT_POINTS = 4
private const val MIN_SEGMENT_DAYS = 21L
private const val CHANGE_HISTORY_DAYS = 1826L
private const val MAX_EXCURSION_WEEKS = 26
/** Steps in the same direction at most this far apart are one gradual change. */
private const val GRADUAL_GAP_DAYS = 91L
private const val RECENT_EXCURSION_DAYS = 90L
private const val RECENT_SHIFT_DAYS = 180L
/**
 * Limit for the test in [Segmentation]. From simulation for this app, one year of weekly values: up to about 2 % of stable series
 * give a change (autocorrelation from week to week up to 0.3; with 0.7 about 8 %, with half a year of values 13 %). A lasting shift of
 * 1.5 daily SD (daily autocorrelation 0.5) is found in about 71 % after 8 weeks and in over 90 % after 13.
 */
private const val CHANGE_LIMIT = 5.0
private const val MAX_R1 = 0.8
/** Most levels in a row compared with a straight line at once; further ones are found when the parts are searched. */
private const val MAX_LEVELS = 4
private const val SEASONAL_MIN_POINTS = 78
private const val SEASONAL_R_SIN_MIN = 0.55
private const val SEASONAL_R_LAG52_MIN = 0.30
private const val SEASONAL_PERIOD_DAYS = 364.0
private const val SEASONAL_LAG_TOLERANCE_DAYS = 21L

/** Whether a pattern is still relevant (not outdated) for the current trend overview. */
fun isRecentTrendChange(change: TrendChange, today: LocalDate): Boolean = when (change.pattern) {
    ChangePattern.TEMPORARY_EXCURSION -> ChronoUnit.DAYS.between(change.to, today) <= RECENT_EXCURSION_DAYS
    ChangePattern.PERSISTENT_SHIFT -> ChronoUnit.DAYS.between(change.from, today) <= RECENT_SHIFT_DAYS
    ChangePattern.GRADUAL -> ChronoUnit.DAYS.between(change.to, today) <= RECENT_SHIFT_DAYS
}

fun recentTrendChanges(changes: List<TrendChange>, today: LocalDate): List<TrendChange> =
    changes.filter { isRecentTrendChange(it, today) }

fun detectTrendChanges(spec: TrackSpec): List<TrendChange> {
    val raw = if (spec.lab) {
        spec.samples.filterNot { it.censored }.map { sample ->
            sample.date to if (spec.log) logOf(sample.value) else sample.value
        }
    } else {
        spec.daily.entries.map { it.key to it.value }
    }
    val weekly = raw.asSequence()
        .filter { it.second.isFinite() }
        .groupBy { weekOf(it.first) }
        .map { (date, values) -> ChangePoint(date, Stats.median(values.map { it.second })) }
        .sortedBy { it.date }
        .takeLast((CHANGE_HISTORY_DAYS / 7).toInt())
    if (weekly.size < MIN_SEGMENT_POINTS * 2) return emptyList()

    val weeklyValues = DoubleArray(weekly.size) { weekly[it].value }
    val globalNoise = estimateGlobalNoise(weeklyValues)
    val isolatedIndices = findIsolatedPoints(weeklyValues, spec.changeFloor, globalNoise)
    // Single outliers are never reported and must not distort the detection of longer changes
    val clean = weekly.filterIndexed { index, _ -> index !in isolatedIndices }
    if (clean.size < MIN_SEGMENT_POINTS * 2) return emptyList()

    val days = LongArray(clean.size) { ChronoUnit.DAYS.between(clean[0].date, clean[it].date) }
    val seasonal = seasonalityCheck52w(days, DoubleArray(clean.size) { clean[it].value })
    return Segmentation(clean.map { it.date }, days, seasonal.deseasonalized, max(spec.changeFloor, 1e-9) * 1.5).changes()
        .map { (pattern, from, to, delta) -> change(spec, pattern, from, to, delta) }
}

/**
 * Splits weekly values into stretches of the same level by circular binary segmentation (Olshen et al., Biostatistics 2004;5(4):557-572,
 * doi:10.1093/biostatistics/kxh008): the stretch that differs most from the rest is cut out if the difference is beyond a limit, then the
 * parts are searched in the same way. Differences to the paper, own choices: the limit comes from simulation instead of permutations, the
 * noise takes the autocorrelation into account, and where a straight line fits better than one or several steps the change counts as gradual.
 */
private class Segmentation(private val dates: List<LocalDate>, private val days: LongArray, private val x: DoubleArray, private val minDelta: Double) {
    /** Points [ix] with one level, or with a line if [slope] (per day) is set. */
    private inner class Part(val ix: IntArray, val slope: Double? = null) {
        val from: LocalDate get() = dates[ix.first()]
        val to: LocalDate get() = dates[ix.last()]
        private val span = days[ix.last()] - days[ix.first()]
        private val mid = level(ix)
        val start = mid - (slope ?: 0.0) * span / 2
        val end = mid + (slope ?: 0.0) * span / 2
    }
    private class Best(val t: Double, val i: Int, val j: Int, val delta: Double, val slope: Double?)
    data class Found(val pattern: ChangePattern, val from: LocalDate, val to: LocalDate, val delta: Double)

    private fun level(ix: IntArray) = medianInPlace(DoubleArray(ix.size) { x[ix[it]] })

    /** Autocorrelation at lag 1, corrected for its bias in short series. */
    private fun lag1(r: DoubleArray): Double {
        val ss = r.sumOf { it * it }
        if (ss < 1e-18) return 0.0
        val raw = (1 until r.size).sumOf { r[it] * r[it - 1] } / ss
        return (raw + (1 + 4 * raw) / r.size).coerceIn(0.0, MAX_R1)
    }

    /** σ of the residuals, enlarged for autocorrelation. */
    private fun noise(r: DoubleArray): Double {
        val ss = r.sumOf { it * it }
        if (ss < 1e-18) return 1e-9
        val r1 = lag1(r)
        return sqrt(ss / (r.size - 3) * (1 + r1) / (1 - r1))
    }

    /** Residuals of the best fits with 3 up to [MAX_LEVELS] levels in a row (least squares, dynamic programming). */
    private fun staircases(p: IntArray): List<Pair<Int, DoubleArray>> {
        val n = p.size; val m = MIN_SEGMENT_POINTS; val mean = p.sumOf { x[it] } / n
        val s1 = DoubleArray(n + 1); val s2 = DoubleArray(n + 1)
        for (k in 0 until n) { val v = x[p[k]] - mean; s1[k + 1] = s1[k] + v; s2[k + 1] = s2[k] + v * v }
        fun cost(a: Int, b: Int): Double { val d = s1[b] - s1[a]; return s2[b] - s2[a] - d * d / (b - a) }
        var prev = DoubleArray(n + 1) { if (it >= m) cost(0, it) else Double.POSITIVE_INFINITY }
        val cuts = ArrayList<IntArray>(); val out = ArrayList<Pair<Int, DoubleArray>>()
        for (levels in 2..minOf(MAX_LEVELS, n / m)) {
            val cur = DoubleArray(n + 1) { Double.POSITIVE_INFINITY }; val cut = IntArray(n + 1)
            for (b in levels * m..n) for (a in (levels - 1) * m..b - m) {
                val c = prev[a] + cost(a, b)
                if (c < cur[b]) { cur[b] = c; cut[b] = a }
            }
            cuts += cut; prev = cur
            if (levels < 3) continue
            val r = DoubleArray(n); var b = n
            for (l in cuts.size downTo 0) {
                val a = if (l == 0) 0 else cuts[l - 1][b]; val own = mean + (s1[b] - s1[a]) / (b - a)
                for (k in a until b) r[k] = x[p[k]] - own
                b = a
            }
            out += levels to r
        }
        return out
    }

    /**
     * Residuals of a staircase that explains [p] better than the straight line with the residuals [line], or null. Compared by BIC; every
     * step costs two parameters (place and height), the number of values is reduced for autocorrelation.
     */
    private fun staircase(p: IntArray, line: DoubleArray): DoubleArray? {
        val ssLine = line.sumOf { it * it }
        return staircases(p).map { (levels, r) ->
            val r1 = lag1(r); val nEff = max(p.size * (1 - r1) / (1 + r1), 3.0)
            r to nEff * ln(max(r.sumOf { it * it }, 1e-18) / max(ssLine, 1e-18)) + (2 * (levels - 1) - 1) * ln(nEff)
        }.filter { it.second < 0 }.minByOrNull { it.second }?.first
    }

    private fun best(p: IntArray): Best {
        val n = p.size; val mean = p.sumOf { x[it] } / n
        val sum = DoubleArray(n + 1); for (k in 0 until n) sum[k + 1] = sum[k] + x[p[k]] - mean
        var ss = -1.0; var bi = 0; var bj = 0
        for (i in 0..n - MIN_SEGMENT_POINTS) if (i == 0 || i >= MIN_SEGMENT_POINTS) for (j in i + MIN_SEGMENT_POINTS..n) {
            val len = j - i
            if (n - len < MIN_SEGMENT_POINTS || j != n && n - j < MIN_SEGMENT_POINTS) continue
            val d = sum[j] - sum[i]; val s = d * d * (1.0 / len + 1.0 / (n - len))
            if (s > ss) { ss = s; bi = i; bj = j }
        }
        val len = bj - bi; val inside = mean + (sum[bj] - sum[bi]) / len; val outside = mean - (sum[bj] - sum[bi]) / (n - len)
        val steps = DoubleArray(n) { x[p[it]] - if (it in bi until bj) inside else outside }
        val tm = p.sumOf { days[it].toDouble() } / n; val stt = p.sumOf { (days[it] - tm) * (days[it] - tm) }
        val slope = p.sumOf { (days[it] - tm) * (x[it] - mean) } / stt
        val line = DoubleArray(n) { x[p[it]] - mean - slope * (days[p[it]] - tm) }
        val step = { r: DoubleArray -> Best(sqrt(ss) / noise(r), bi, bj, inside - outside, null) }
        if (line.sumOf { it * it } >= steps.sumOf { it * it }) return step(steps)
        // One cut fits several steps in a row worse than a line does, so compare the line with whole staircases too
        staircase(p, line)?.let { return step(it) }
        return Best(abs(slope) * sqrt(stt) / noise(line), 0, n, slope * (days[p.last()] - days[p.first()]), slope)
    }

    private fun split(all: IntArray): List<Part> {
        var p = all
        while (p.size >= 2 * MIN_SEGMENT_POINTS) {
            val b = best(p)
            if (b.t < CHANGE_LIMIT || abs(b.delta) < minDelta) break
            if (b.slope != null) return listOf(Part(p, b.slope))
            val now = p
            val inside = level(now.copyOfRange(b.i, b.j)); val outside = level(now.copyOfRange(0, b.i) + now.copyOfRange(b.j, now.size))
            fun near(k: Int, a: Double, c: Double) = abs(x[now[k]] - a) < abs(x[now[k]] - c)
            // Weeks at the edges go to the level they fit better
            var i = b.i; var j = b.j
            if (i > 0) while (i < j && near(i, outside, inside)) i++
            if (j < now.size) while (j > i && near(j - 1, outside, inside)) j--
            // A part whose own level is reached in a few weeks only is a short peak: leave these weeks out and look again
            val short = listOf(Triple(0, i, false), Triple(i, j, true), Triple(j, now.size, false)).filter { it.second > it.first }.firstNotNullOfOrNull { (from, to, inner) ->
                val own = (from until to).filter { if (inner) near(it, inside, outside) else near(it, outside, inside) }
                own.takeIf { it.size < MIN_SEGMENT_POINTS || days[now[it.last()]] - days[now[it.first()]] < MIN_SEGMENT_DAYS }
            }
            if (short == null) return listOf(0 to i, i to j, j to now.size).filter { it.second > it.first }.flatMap { split(now.copyOfRange(it.first, it.second)) }
            if (short.isEmpty()) break
            p = now.filterIndexed { k, _ -> k !in short }.toIntArray()
        }
        return listOf(Part(p))
    }

    fun changes(): List<Found> {
        val parts = split(IntArray(x.size) { it }); val out = ArrayList<Found>(); val steps = ArrayList<Found>()
        /** Steps close together in one direction are one gradual change. */
        fun flush() {
            if (steps.size == 1) out += steps[0]
            else if (steps.isNotEmpty()) out += Found(ChangePattern.GRADUAL, steps.first().from, steps.last().from, steps.sumOf { it.delta })
            steps.clear()
        }
        parts.firstOrNull()?.takeIf { it.slope != null }?.let { out += Found(ChangePattern.GRADUAL, it.from, it.to, it.end - it.start) }
        var k = 1
        while (k < parts.size) {
            val before = parts[k - 1]; val p = parts[k]; val after = parts.getOrNull(k + 1)
            val up = p.start - before.end
            if (after != null && p.slope == null && ChronoUnit.WEEKS.between(p.from, p.to) < MAX_EXCURSION_WEEKS) {
                val back = after.start - p.end
                if (up * back < 0 && abs(after.start - before.end) < 0.5 * minOf(abs(up), abs(back))) {
                    flush(); out += Found(ChangePattern.TEMPORARY_EXCURSION, p.from, p.to, p.start - (before.end + after.start) / 2)
                    if (after.slope != null) out += Found(ChangePattern.GRADUAL, after.from, after.to, after.end - after.start)
                    k += 2; continue
                }
            }
            if (abs(up) >= minDelta) {
                if (steps.isNotEmpty() && (steps.last().delta * up < 0 || ChronoUnit.DAYS.between(steps.last().from, p.from) > GRADUAL_GAP_DAYS)) flush()
                steps += Found(ChangePattern.PERSISTENT_SHIFT, p.from, dates.last(), up)
            }
            if (p.slope != null) { flush(); out += Found(ChangePattern.GRADUAL, p.from, p.to, p.end - p.start) }
            k++
        }
        flush()
        return out.sortedBy { it.from }
    }
}

private fun change(
    spec: TrackSpec,
    pattern: ChangePattern,
    from: LocalDate,
    to: LocalDate,
    delta: Double,
) = TrendChange(spec.id, spec.label, spec.unit, spec.log, pattern, from, to,
    // A share cannot change by more than 100 points, the fitted lines can
    if ((spec.unit == "%" || spec.unitRes == R.string.trends_core_unit_percent_days) && !spec.log) delta.coerceIn(-100.0, 100.0) else delta, spec.labelRes, spec.unitRes)

private const val ISOLATED_SIGMA_MULTIPLIER = 4.0

private fun sortedMedian(sorted: DoubleArray): Double {
    val n = sorted.size
    if (n == 0) return 0.0
    val mid = n / 2
    return if (n % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) * 0.5
}

private fun medianInPlace(arr: DoubleArray): Double {
    if (arr.isEmpty()) return 0.0
    arr.sort()
    return sortedMedian(arr)
}

private fun robustSigmaInPlace(arr: DoubleArray): Double {
    if (arr.isEmpty()) return 0.0
    val med = medianInPlace(arr)
    for (i in arr.indices) arr[i] = abs(arr[i] - med)
    return 1.4826 * medianInPlace(arr)
}

/**
 * Robust, trend-resistant noise scale from first differences (MAD * 1.4826 / sqrt(2)).
 * Avoids the 2-df overfitting collapse that occurred when fitting a line to 4 local neighbors.
 */
private fun estimateGlobalNoise(values: DoubleArray): Double {
    if (values.size < 3) return 0.0
    val diffs = DoubleArray(values.size - 1) { values[it + 1] - values[it] }
    return robustSigmaInPlace(diffs) / sqrt(2.0)
}

/** Least-squares coefficients of [y] on [columns] (normal equations, Gaussian elimination), or null if they are not unique. */
private fun leastSquares(columns: Array<DoubleArray>, y: DoubleArray): DoubleArray? {
    val m = columns.size
    val a = Array(m) { r -> DoubleArray(m + 1) { c -> val o = if (c < m) columns[c] else y; y.indices.sumOf { columns[r][it] * o[it] } } }
    for (col in 0 until m) {
        val pivotRow = (col until m).maxByOrNull { abs(a[it][col]) }!!
        if (abs(a[pivotRow][col]) <= 1e-9) return null
        a[col] = a[pivotRow].also { a[pivotRow] = a[col] }
        for (row in 0 until m) if (row != col) {
            val f = a[row][col] / a[col][col]
            for (k in col..m) a[row][k] -= f * a[col][k]
        }
    }
    return DoubleArray(m) { a[it][m] / a[it][it] }
}

private fun seasonalityCheck52w(dayOffsets: LongArray, values: DoubleArray): SeasonalityResult {
    val n = values.size
    if (n < SEASONAL_MIN_POINTS) return SeasonalityResult(false, values)

    val twoPiOverPeriod = 2.0 * PI / SEASONAL_PERIOD_DAYS
    val cosT = DoubleArray(n) { cos(twoPiOverPeriod * dayOffsets[it]) }
    val sinT = DoubleArray(n) { sin(twoPiOverPeriod * dayOffsets[it]) }
    // The yearly rhythm is fitted together with a line or one step, whichever fits better: a step minus a line looks like a rhythm itself
    val line = DoubleArray(n) { dayOffsets[it] / 365.25 }
    val fits = sequenceOf(line) + (MIN_SEGMENT_POINTS..n - MIN_SEGMENT_POINTS).asSequence().map { c -> DoubleArray(n) { if (it >= c) 1.0 else 0.0 } }
    val (base, coef) = fits.mapNotNull { b -> leastSquares(arrayOf(DoubleArray(n) { 1.0 }, b, cosT, sinT), values)?.let { b to it } }
        .minByOrNull { (b, c) -> (0 until n).sumOf { i -> (values[i] - c[0] - c[1] * b[i] - c[2] * cosT[i] - c[3] * sinT[i]).let { it * it } } }
        ?: return SeasonalityResult(false, values)
    val res = DoubleArray(n) { values[it] - coef[0] - coef[1] * base[it] }
    val fittedHarm = DoubleArray(n) { coef[2] * cosT[it] + coef[3] * sinT[it] }
    var resMean = 0.0
    var harmMean = 0.0
    for (i in 0 until n) {
        resMean += res[i]
        harmMean += fittedHarm[i]
    }
    resMean /= n
    harmMean /= n
    var ssTot = 0.0
    var ssReg = 0.0
    for (i in 0 until n) {
        val dr = res[i] - resMean
        val dh = fittedHarm[i] - harmMean
        ssTot += dr * dr
        ssReg += dh * dh
    }
    val rSin52 = if (ssTot > 1e-12) sqrt((ssReg / ssTot).coerceIn(0.0, 1.0)) else 0.0

    var j = 1
    val xs = ArrayList<Double>(n)
    val ys = ArrayList<Double>(n)
    for (i in 0 until n) {
        if (j <= i) j = i + 1
        while (j + 1 < n && dayOffsets[j] - dayOffsets[i] < 364L) {
            val curErr = abs((dayOffsets[j] - dayOffsets[i]) - 364L)
            val nextErr = abs((dayOffsets[j + 1] - dayOffsets[i]) - 364L)
            if (nextErr <= curErr) j++ else break
        }
        if (j < n && abs((dayOffsets[j] - dayOffsets[i]) - 364L) <= SEASONAL_LAG_TOLERANCE_DAYS) {
            xs.add(res[i])
            ys.add(res[j])
        }
    }

    val rLag52 = if (xs.size < 5) {
        0.0
    } else {
        val m = xs.size
        var mx = 0.0
        var my = 0.0
        for (k in 0 until m) {
            mx += xs[k]
            my += ys[k]
        }
        mx /= m
        my /= m
        var num = 0.0
        var dx2 = 0.0
        var dy2 = 0.0
        for (k in 0 until m) {
            val dx = xs[k] - mx
            val dy = ys[k] - my
            num += dx * dy
            dx2 += dx * dx
            dy2 += dy * dy
        }
        val den = sqrt(dx2 * dy2)
        if (den > 1e-12) num / den else 0.0
    }

    val isPeriodic = rSin52 >= SEASONAL_R_SIN_MIN && rLag52 >= SEASONAL_R_LAG52_MIN
    val deseasonalized = if (isPeriodic) DoubleArray(n) { values[it] - fittedHarm[it] } else values
    return SeasonalityResult(isPeriodic, deseasonalized)
}

private fun findIsolatedPoints(values: DoubleArray, floor: Double, globalNoise: Double): Set<Int> {
    if (values.size < 5) return emptySet()
    val out = LinkedHashSet<Int>()
    val localFloor = max(floor, 1e-9)
    val threshold = max(globalNoise * ISOLATED_SIGMA_MULTIPLIER, localFloor * 2.0)
    for (i in 2 until values.size - 2) {
        val left = 0.5 * (values[i - 2] + values[i - 1])
        val right = 0.5 * (values[i + 1] + values[i + 2])
        val diffLeft = values[i] - left
        val diffRight = values[i] - right
        // Require protrusion in the same direction relative to both sides (excludes step edges and ramps).
        if (sign(diffLeft) != 0.0 && sign(diffLeft) == sign(diffRight) && minOf(abs(diffLeft), abs(diffRight)) >= threshold) {
            out += i
        }
    }
    return out
}
