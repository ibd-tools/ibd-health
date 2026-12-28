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
enum class ChangePattern { PERSISTENT_SHIFT, TEMPORARY_EXCURSION }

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
private data class ShiftCandidate(val score: Double, val splitRel: Int, val delta: Double)

private const val MIN_SEGMENT_POINTS = 4
private const val MIN_SEGMENT_DAYS = 28L
private const val CHANGE_HISTORY_DAYS = 1826L
private const val MAX_EXCURSION_WEEKS = 26
/** A temporary change must last at least four weeks (first to last weekly value) and be supported by several of them. */
private const val MIN_EXCURSION_DAYS = 21L
private const val MIN_EXCURSION_POINTS = 3
private const val RECENT_EXCURSION_DAYS = 90L
private const val RECENT_SHIFT_DAYS = 180L
private const val AR1_VIF_CAP = 2.0
private const val AR1_R1_DEADZONE = 0.20
private const val SEASONAL_MIN_POINTS = 78
private const val SEASONAL_R_SIN_MIN = 0.55
private const val SEASONAL_R_LAG52_MIN = 0.30
private const val SEASONAL_PERIOD_DAYS = 364.0
private const val SEASONAL_LAG_TOLERANCE_DAYS = 21L

/** Whether a pattern is still relevant (not outdated) for the current trend overview. */
fun isRecentTrendChange(change: TrendChange, today: LocalDate): Boolean = when (change.pattern) {
    ChangePattern.TEMPORARY_EXCURSION -> ChronoUnit.DAYS.between(change.to, today) <= RECENT_EXCURSION_DAYS
    ChangePattern.PERSISTENT_SHIFT -> ChronoUnit.DAYS.between(change.from, today) <= RECENT_SHIFT_DAYS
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

    val cleanCache = buildLineFitCache(clean)
    val cleanNoise = estimateGlobalNoise(cleanCache.values)
    val changes = findTemporaryExcursions(cleanCache, spec.changeFloor, cleanNoise).map { (from, to, delta) ->
        change(spec, ChangePattern.TEMPORARY_EXCURSION, from, to, delta)
    }.toMutableList()
    val seasonal = seasonalityCheck52w(cleanCache.dayOffsets, cleanCache.values)
    val shiftChanges = if (seasonal.isPeriodic) {
        val deseasCache = LineFitCache(cleanCache.dates, cleanCache.dayOffsets, cleanCache.t0, seasonal.deseasonalized)
        val deseasNoise = estimateGlobalNoise(deseasCache.values)
        findPersistentShifts(deseasCache, spec.changeFloor, deseasNoise)
    } else {
        findPersistentShifts(cleanCache, spec.changeFloor, cleanNoise)
    }
    changes += shiftChanges.map { (date, delta) ->
        change(spec, ChangePattern.PERSISTENT_SHIFT, date, clean.last().date, delta)
    }
    return changes.sortedWith(compareBy<TrendChange> { it.from }.thenBy { it.pattern.ordinal })
        .distinctBy { Triple(it.pattern, it.from, it.to) }
}

private fun change(
    spec: TrackSpec,
    pattern: ChangePattern,
    from: LocalDate,
    to: LocalDate,
    delta: Double,
) = TrendChange(spec.id, spec.label, spec.unit, spec.log, pattern, from, to,
    // A share cannot change by more than 100 points, the fitted lines can
    if (spec.unit == "%" && !spec.log) delta.coerceIn(-100.0, 100.0) else delta, spec.labelRes, spec.unitRes)

private const val ISOLATED_SIGMA_MULTIPLIER = 4.0
private const val EXCURSION_SIGMA_MULTIPLIER = 3.5
private const val SHIFT_SIGMA_MULTIPLIER = 3.2

private class LineFitCache(
    val dates: List<LocalDate>,
    val dayOffsets: LongArray,
    val t0: DoubleArray,
    val values: DoubleArray,
) {
    val n: Int = values.size
    private val stride: Int = n + 1
    private val slopeCache = DoubleArray(stride * stride)
    private val levelCache = DoubleArray(stride * stride)
    private val computed = BooleanArray(stride * stride)

    private fun ensureFitted(start: Int, end: Int): Int {
        val idx = start * stride + end
        if (!computed[idx]) {
            fitSlopeLevel(start, end, idx)
            computed[idx] = true
        }
        return idx
    }

    private fun fitSlopeLevel(start: Int, end: Int, idx: Int) {
        val count = end - start
        if (count <= 0) return
        var sumT = 0.0
        var sumV = 0.0
        for (i in start until end) {
            sumT += t0[i]
            sumV += values[i]
        }
        val meanT = sumT / count
        val meanV = sumV / count
        var varT = 0.0
        var cov = 0.0
        for (i in start until end) {
            val dt = t0[i] - meanT
            varT += dt * dt
            cov += dt * (values[i] - meanV)
        }
        val slope = if (varT == 0.0) 0.0 else cov / varT
        val intercepts = DoubleArray(count) { k ->
            val i = start + k
            values[i] - slope * t0[i]
        }
        slopeCache[idx] = slope
        levelCache[idx] = medianInPlace(intercepts)
    }

    fun slope(start: Int, end: Int): Double = slopeCache[ensureFitted(start, end)]

    fun level0(start: Int, end: Int): Double = levelCache[ensureFitted(start, end)]

    fun levelAt(start: Int, end: Int, refDayOffset: Long): Double =
        level0(start, end) + slope(start, end) * (refDayOffset / 365.25)

    fun residuals(start: Int, end: Int): DoubleArray {
        val idx = ensureFitted(start, end)
        val s = slopeCache[idx]
        val l0 = levelCache[idx]
        return DoubleArray(end - start) { k ->
            val i = start + k
            values[i] - (l0 + s * t0[i])
        }
    }

    fun sse(start: Int, end: Int): Double {
        val idx = ensureFitted(start, end)
        val s = slopeCache[idx]
        val l0 = levelCache[idx]
        var sum = 0.0
        for (i in start until end) {
            val r = values[i] - (l0 + s * t0[i])
            sum += r * r
        }
        return sum
    }

    fun longEnough(start: Int, end: Int): Boolean =
        (end - start) >= MIN_SEGMENT_POINTS &&
            (dayOffsets[end - 1] - dayOffsets[start]) >= MIN_SEGMENT_DAYS
}

private fun buildLineFitCache(points: List<ChangePoint>): LineFitCache {
    val n = points.size
    val dates = ArrayList<LocalDate>(n)
    val dayOffsets = LongArray(n)
    val t0 = DoubleArray(n)
    val values = DoubleArray(n)
    if (n > 0) {
        val origin = points.first().date
        for (i in 0 until n) {
            val p = points[i]
            dates.add(p.date)
            val d = ChronoUnit.DAYS.between(origin, p.date)
            dayOffsets[i] = d
            t0[i] = d / 365.25
            values[i] = p.value
        }
    }
    return LineFitCache(dates, dayOffsets, t0, values)
}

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

private fun median(arr: DoubleArray): Double {
    if (arr.isEmpty()) return 0.0
    return medianInPlace(arr.copyOf())
}

private fun robustSigmaInPlace(arr: DoubleArray): Double {
    if (arr.isEmpty()) return 0.0
    val med = medianInPlace(arr)
    for (i in arr.indices) arr[i] = abs(arr[i] - med)
    return 1.4826 * medianInPlace(arr)
}

private fun robustSigma(arr: DoubleArray): Double {
    if (arr.isEmpty()) return 0.0
    return robustSigmaInPlace(arr.copyOf())
}

private fun robustSigma(a: DoubleArray, b: DoubleArray): Double {
    val total = a.size + b.size
    if (total == 0) return 0.0
    val combined = DoubleArray(total)
    a.copyInto(combined, destinationOffset = 0)
    b.copyInto(combined, destinationOffset = a.size)
    return robustSigmaInPlace(combined)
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

private fun halvesStable(values: DoubleArray, maxDifference: Double): Boolean {
    if (values.size < 4) return false
    val mid = values.size / 2
    return abs(median(values.copyOfRange(0, mid)) - median(values.copyOfRange(mid, values.size))) <= maxDifference
}

private fun lag1AutocorrResiduals(res1: DoubleArray, res2: DoubleArray): Double {
    var num = 0.0
    var den = 0.0
    fun accumulate(r: DoubleArray) {
        val n = r.size
        if (n < 4) return
        var sum = 0.0
        for (i in 0 until n) sum += r[i]
        val mean = sum / n
        var prev = r[0] - mean
        den += prev * prev
        for (i in 1 until n) {
            val cur = r[i] - mean
            num += prev * cur
            den += cur * cur
            prev = cur
        }
    }
    accumulate(res1)
    accumulate(res2)
    return if (den <= 1e-12) 0.0 else num / den
}

private fun ar1Vif(res1: DoubleArray, res2: DoubleArray): Double {
    val r1 = lag1AutocorrResiduals(res1, res2)
    if (r1 <= AR1_R1_DEADZONE) return 1.0
    val r1Clamped = minOf(r1, 0.95)
    return minOf(sqrt((1.0 + r1Clamped) / (1.0 - r1Clamped)), AR1_VIF_CAP)
}

private fun seasonalityCheck52w(dayOffsets: LongArray, values: DoubleArray): SeasonalityResult {
    val n = values.size
    if (n < SEASONAL_MIN_POINTS) return SeasonalityResult(false, values)

    val t = DoubleArray(n) { dayOffsets[it] / 365.25 }
    var sumT = 0.0
    var sumY = 0.0
    for (i in 0 until n) {
        sumT += t[i]
        sumY += values[i]
    }
    val tm = sumT / n
    val ym = sumY / n
    var vt = 0.0
    var cov = 0.0
    for (i in 0 until n) {
        val dt = t[i] - tm
        vt += dt * dt
        cov += dt * (values[i] - ym)
    }
    val slope = if (vt == 0.0) 0.0 else cov / vt
    val res = DoubleArray(n) { i -> values[i] - (ym + slope * (t[i] - tm)) }

    val cosT = DoubleArray(n)
    val sinT = DoubleArray(n)
    val a = Array(3) { DoubleArray(4) }
    val twoPiOverPeriod = 2.0 * PI / SEASONAL_PERIOD_DAYS
    for (i in 0 until n) {
        val theta = twoPiOverPeriod * dayOffsets[i]
        val cs = cos(theta)
        val sn = sin(theta)
        cosT[i] = cs
        sinT[i] = sn
        val r = res[i]
        a[0][0] += 1.0
        a[0][1] += cs
        a[0][2] += sn
        a[1][1] += cs * cs
        a[1][2] += cs * sn
        a[2][2] += sn * sn
        a[0][3] += r
        a[1][3] += cs * r
        a[2][3] += sn * r
    }
    a[1][0] = a[0][1]
    a[2][0] = a[0][2]
    a[2][1] = a[1][2]

    for (col in 0 until 3) {
        var pivotRow = col
        var maxVal = abs(a[col][col])
        for (row in col + 1 until 3) {
            val v = abs(a[row][col])
            if (v > maxVal) {
                maxVal = v
                pivotRow = row
            }
        }
        if (maxVal <= 1e-12) return SeasonalityResult(false, values)
        if (pivotRow != col) {
            val tmp = a[col]
            a[col] = a[pivotRow]
            a[pivotRow] = tmp
        }
        val pivot = a[col][col]
        for (row in col + 1 until 3) {
            val factor = a[row][col] / pivot
            for (k in col until 4) {
                a[row][k] -= factor * a[col][k]
            }
        }
    }
    val c2 = a[2][3] / a[2][2]
    val c1 = (a[1][3] - a[1][2] * c2) / a[1][1]
    val c0 = (a[0][3] - a[0][1] * c1 - a[0][2] * c2) / a[0][0]

    val fittedHarm = DoubleArray(n) { i -> c0 + c1 * cosT[i] + c2 * sinT[i] }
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

private fun findTemporaryExcursions(
    cache: LineFitCache,
    floor: Double,
    globalNoise: Double,
): List<Triple<LocalDate, LocalDate, Double>> {
    val dates = cache.dates
    val dayOffsets = cache.dayOffsets
    val values = cache.values
    val n = cache.n
    val localFloor = max(floor, 1e-9)
    val minDelta = max(globalNoise * EXCURSION_SIGMA_MULTIPLIER, localFloor * 1.5)
    val yearsApart = if (n > 0) (dayOffsets[n - 1] - dayOffsets[0]) / 365.25 else 0.0
    val candidates = ArrayList<Triple<Double, Triple<LocalDate, LocalDate, Double>, IntRange>>()
    for (start in MIN_SEGMENT_POINTS until n - MIN_SEGMENT_POINTS - 1) {
        val maxEnd = minOf(start + MAX_EXCURSION_WEEKS, n - MIN_SEGMENT_POINTS - 1)
        for (end in start + 1..maxEnd) {
            if (!cache.longEnough(0, start) || !cache.longEnough(end + 1, n)) continue
            if (dayOffsets[end] - dayOffsets[start] < 7L) continue

            val refDay = dayOffsets[start + (end - start) / 2]
            val bLevel = cache.levelAt(0, start, refDay)
            val aLevel = cache.levelAt(end + 1, n, refDay)
            val eLevel = cache.levelAt(start, end + 1, refDay)
            val base = 0.5 * (bLevel + aLevel)
            val delta = eLevel - base
            if (abs(delta) < minDelta) continue

            val bRes = cache.residuals(0, start)
            val aRes = cache.residuals(end + 1, n)
            val baseNoise = max(robustSigma(bRes, aRes), globalNoise)
            val noise = baseNoise * ar1Vif(bRes, aRes)
            val stableLimit = max(noise * 2.0, localFloor)
            if (abs(bLevel - aLevel) > stableLimit) continue

            val bSlope = cache.slope(0, start)
            val aSlope = cache.slope(end + 1, n)
            if (abs(bSlope - aSlope) * yearsApart > stableLimit) continue

            val threshold = max(noise * EXCURSION_SIGMA_MULTIPLIER, localFloor * 1.5)
            if (abs(delta) < threshold) continue

            val score = abs(delta) / max(noise, localFloor)
            val baseSlope = 0.5 * (bSlope + aSlope)
            val deltaSign = sign(delta)
            var firstAnom = -1
            var lastAnom = -1
            var anomalous = 0
            for (idx in start..end) {
                val years = (dayOffsets[idx] - refDay) / 365.25
                val adjusted = values[idx] - baseSlope * years
                val pointDelta = adjusted - base
                if (sign(pointDelta) == deltaSign && abs(pointDelta) >= threshold) {
                    if (firstAnom == -1) firstAnom = idx
                    lastAnom = idx
                    anomalous++
                }
            }
            if (anomalous < MIN_EXCURSION_POINTS || dayOffsets[lastAnom] - dayOffsets[firstAnom] < MIN_EXCURSION_DAYS) continue
            candidates += Triple(score, Triple(dates[firstAnom], dates[lastAnom], delta), start..end)
        }
    }
    val selected = ArrayList<Triple<LocalDate, LocalDate, Double>>()
    val used = ArrayList<IntRange>()
    for ((_, event, range) in candidates.sortedByDescending { it.first }) {
        if (used.any { it.first <= range.last && range.first <= it.last }) continue
        selected += event
        used += range
        if (selected.size == 3) break
    }
    return selected
}

private fun evalShiftPair(
    cache: LineFitCache,
    segStart: Int,
    splitAbs: Int,
    segEnd: Int,
    floor: Double,
    globalNoise: Double,
): Pair<Double, Double>? {
    if (!cache.longEnough(segStart, splitAbs) || !cache.longEnough(splitAbs, segEnd)) return null
    val localFloor = max(floor, 1e-9)
    val refDay = cache.dayOffsets[splitAbs]
    val bLevel = cache.levelAt(segStart, splitAbs, refDay)
    val aLevel = cache.levelAt(splitAbs, segEnd, refDay)
    val delta = aLevel - bLevel
    val minDelta = max(globalNoise * SHIFT_SIGMA_MULTIPLIER, localFloor * 1.5)
    if (abs(delta) < minDelta) return null

    val bRes = cache.residuals(segStart, splitAbs)
    val aRes = cache.residuals(splitAbs, segEnd)
    val baseNoise = max(robustSigma(bRes, aRes), globalNoise)
    val noise = baseNoise * ar1Vif(bRes, aRes)
    val stableLimit = max(noise * 2.0, localFloor)
    if (!halvesStable(bRes, stableLimit) || !halvesStable(aRes, stableLimit)) return null

    val bSlope = cache.slope(segStart, splitAbs)
    val aSlope = cache.slope(splitAbs, segEnd)
    val yearsApart = (cache.dayOffsets[segEnd - 1] - cache.dayOffsets[segStart]) / 365.25
    if (abs(bSlope - aSlope) * yearsApart > stableLimit) return null

    if (abs(delta) < max(noise * SHIFT_SIGMA_MULTIPLIER, localFloor * 1.5)) return null
    val score = abs(delta) / max(noise, localFloor)
    return score to delta
}

private fun staircaseFallbackSplit(
    cache: LineFitCache,
    segStart: Int,
    segEnd: Int,
    floor: Double,
    globalNoise: Double,
    bestSingle: (Int, Int) -> ShiftCandidate?,
): ShiftCandidate? {
    val segLen = segEnd - segStart
    if (segLen < 15) return null
    val localFloor = max(floor, 1e-9)
    val sseWhole = cache.sse(segStart, segEnd)
    var best: ShiftCandidate? = null

    fun tryAccept(
        s0: Int,
        s1: Int,
        s2: Int,
        s3: Int,
        d1: Double,
        d2: Double,
        splitRel: Int,
        score: Double,
        deltaHere: Double,
    ) {
        if (d1 * d2 <= 0.0) return
        val sse3 = cache.sse(s0, s1) + cache.sse(s1, s2) + cache.sse(s2, s3)
        if (sse3 > 1e-12 && sseWhole > 1e-12 && segLen * ln(sse3 / sseWhole) + 4.0 * ln(segLen.toDouble()) >= 0.0) {
            return
        }
        if (best == null || score > best!!.score) {
            best = ShiftCandidate(score, splitRel, deltaHere)
        }
    }

    for (splitRel in 5 until segLen - 9) {
        val splitAbs = segStart + splitRel
        if (!cache.longEnough(segStart, splitAbs) || !cache.longEnough(splitAbs, segEnd)) continue
        val bRes = cache.residuals(segStart, splitAbs)
        val bNoise = max(robustSigma(bRes), globalNoise)
        if (!halvesStable(bRes, max(bNoise * 2.0, localFloor))) continue
        val rightChild = bestSingle(splitAbs, segEnd) ?: continue
        val split2Abs = splitAbs + rightChild.splitRel
        val pair = evalShiftPair(cache, segStart, splitAbs, split2Abs, floor, globalNoise) ?: continue
        tryAccept(segStart, splitAbs, split2Abs, segEnd, pair.second, rightChild.delta, splitRel, pair.first, pair.second)
    }

    for (splitRel in 10 until segLen - 4) {
        val splitAbs = segStart + splitRel
        if (!cache.longEnough(segStart, splitAbs) || !cache.longEnough(splitAbs, segEnd)) continue
        val aRes = cache.residuals(splitAbs, segEnd)
        val aNoise = max(robustSigma(aRes), globalNoise)
        if (!halvesStable(aRes, max(aNoise * 2.0, localFloor))) continue
        val leftChild = bestSingle(segStart, splitAbs) ?: continue
        val split0Abs = segStart + leftChild.splitRel
        val pair = evalShiftPair(cache, split0Abs, splitAbs, segEnd, floor, globalNoise) ?: continue
        tryAccept(segStart, split0Abs, splitAbs, segEnd, leftChild.delta, pair.second, splitRel, pair.first, pair.second)
    }

    return best
}

private fun findPersistentShifts(
    cache: LineFitCache,
    floor: Double,
    globalNoise: Double,
): List<Pair<LocalDate, Double>> {
    val output = ArrayList<Pair<LocalDate, Double>>()
    val singleShiftCache = HashMap<Long, ShiftCandidate?>()

    fun bestSingle(segStart: Int, segEnd: Int): ShiftCandidate? {
        val key = (segStart.toLong() shl 32) or (segEnd.toLong() and 0xffffffffL)
        if (singleShiftCache.containsKey(key)) return singleShiftCache[key]
        val segLen = segEnd - segStart
        var best: ShiftCandidate? = null
        for (splitRel in MIN_SEGMENT_POINTS..segLen - MIN_SEGMENT_POINTS) {
            val pair = evalShiftPair(cache, segStart, segStart + splitRel, segEnd, floor, globalNoise) ?: continue
            val (score, delta) = pair
            if (best == null || score > best.score) {
                best = ShiftCandidate(score, splitRel, delta)
            }
        }
        singleShiftCache[key] = best
        return best
    }

    fun search(segStart: Int, segEnd: Int, depth: Int) {
        if (depth >= 4 || (segEnd - segStart) < MIN_SEGMENT_POINTS * 2) return
        val best = bestSingle(segStart, segEnd)
            ?: (if (depth < 3) staircaseFallbackSplit(cache, segStart, segEnd, floor, globalNoise, ::bestSingle) else null)
            ?: return
        val splitRel = best.splitRel
        output += refineShiftDate(cache.dates, cache.values, segStart, segEnd, splitRel) to best.delta
        val splitAbs = segStart + splitRel
        search(segStart, splitAbs, depth + 1)
        search(splitAbs, segEnd, depth + 1)
    }

    search(0, cache.n, 0)
    return output.sortedBy { it.first }
}

private fun refineShiftDate(
    dates: List<LocalDate>,
    values: DoubleArray,
    segStart: Int,
    segEnd: Int,
    splitRel: Int,
): LocalDate {
    val segLen = segEnd - segStart
    val start = max(MIN_SEGMENT_POINTS, splitRel - 4)
    val end = minOf(segLen - MIN_SEGMENT_POINTS, splitRel + 4)
    var bestBoundary = splitRel
    var bestDifference = Double.NEGATIVE_INFINITY
    for (boundary in start..end) {
        if (boundary !in 1 until segLen) continue
        val absIdx = segStart + boundary
        val difference = abs(values[absIdx] - values[absIdx - 1])
        if (difference > bestDifference) {
            bestDifference = difference
            bestBoundary = boundary
        }
    }
    return dates[segStart + bestBoundary]
}
