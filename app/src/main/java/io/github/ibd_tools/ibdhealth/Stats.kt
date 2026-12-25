package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sign
import kotlin.math.sqrt

/**
 * Statistics for small, irregularly measured lab series. Deliberately robust and nonparametric:
 * median/MAD instead of mean/SD, Theil-Sen + Mann-Kendall instead of linear regression,
 * Spearman instead of Pearson, Benjamini-Hochberg for many tests.
 *
 * Censored values: "<x" counts as x/2 (in every rank statistic it lies below all measured values ≥ x),
 * ">x" as x.
 */
object Stats {

    // ------------------------------------------------------------ Basic functions

    fun statValue(p: LabPoint): Double? = p.value?.let { if (p.comparator?.startsWith("<") == true) it / 2 else it }

    fun median(xs: List<Double>): Double {
        val s = xs.sorted()
        val n = s.size
        return if (n % 2 == 1) s[n / 2] else (s[n / 2 - 1] + s[n / 2]) / 2
    }

    fun quantile(xs: List<Double>, q: Double): Double {
        val s = xs.sorted()
        val h = (s.size - 1) * q
        val lo = h.toInt()
        val hi = minOf(lo + 1, s.size - 1)
        return s[lo] + (h - lo) * (s[hi] - s[lo])
    }

    /** MAD · 1,4826 = SD estimator for a normal distribution. */
    fun madSigma(xs: List<Double>, center: Double = median(xs)): Double = 1.4826 * median(xs.map { abs(it - center) })

    /** Ranks with average ranks for ties (1-based). */
    fun ranks(xs: List<Double>): DoubleArray {
        val idx = xs.indices.sortedBy { xs[it] }
        val r = DoubleArray(xs.size)
        var i = 0
        while (i < idx.size) {
            var j = i
            while (j + 1 < idx.size && xs[idx[j + 1]] == xs[idx[i]]) j++
            val avg = (i + j) / 2.0 + 1
            for (k in i..j) r[idx[k]] = avg
            i = j + 1
        }
        return r
    }

    fun pearson(x: DoubleArray, y: DoubleArray): Double? {
        val n = x.size
        val mx = x.average()
        val my = y.average()
        var sxy = 0.0; var sxx = 0.0; var syy = 0.0
        for (i in 0 until n) {
            sxy += (x[i] - mx) * (y[i] - my); sxx += (x[i] - mx) * (x[i] - mx); syy += (y[i] - my) * (y[i] - my)
        }
        if (sxx == 0.0 || syy == 0.0) return null
        return sxy / sqrt(sxx * syy)
    }

    fun spearman(x: List<Double>, y: List<Double>): Double? = pearson(ranks(x), ranks(y))

    /** Two-sided p-value of a correlation coefficient via the t distribution (df = n − 2). */
    fun corrPValue(r: Double, n: Int): Double {
        if (n < 3) return 1.0
        if (abs(r) >= 1.0) return 0.0
        val df = n - 2.0
        val t2 = r * r * df / (1 - r * r)
        return betai(df / 2, 0.5, df / (df + t2))
    }

    /** Two-sided p-value of a standard normal quantity. */
    fun normTwoSided(z: Double): Double = erfc(abs(z) / sqrt(2.0))

    /** erfc, Chebyshev approximation (Numerical Recipes, relative error < 1,2·10⁻⁷). */
    fun erfc(x: Double): Double {
        val z = abs(x)
        val t = 1.0 / (1.0 + 0.5 * z)
        val ans = t * exp(-z * z - 1.26551223 + t * (1.00002368 + t * (0.37409196 + t * (0.09678418 +
            t * (-0.18628806 + t * (0.27886807 + t * (-1.13520398 + t * (1.48851587 +
            t * (-0.82215223 + t * 0.17087277)))))))))
        return if (x >= 0) ans else 2.0 - ans
    }

    private fun lnGamma(x: Double): Double {
        if (x < 0.5) return ln(Math.PI / kotlin.math.sin(Math.PI * x)) - lnGamma(1 - x)
        val g = doubleArrayOf(0.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313,
            -176.61502916214059, 12.507343278686905, -0.13857109526572012, 9.9843695780195716e-6,
            1.5056327351493116e-7)
        val xx = x - 1
        var a = g[0]
        val t = xx + 7.5
        for (i in 1 until 9) a += g[i] / (xx + i)
        return 0.5 * ln(2 * Math.PI) + (xx + 0.5) * ln(t) - t + ln(a)
    }

    /** Regularized incomplete beta function I_x(a, b). */
    fun betai(a: Double, b: Double, x: Double): Double {
        if (x <= 0) return 0.0
        if (x >= 1) return 1.0
        val bt = exp(lnGamma(a + b) - lnGamma(a) - lnGamma(b) + a * ln(x) + b * ln(1 - x))
        return if (x < (a + 1) / (a + b + 2)) bt * betacf(a, b, x) / a else 1 - bt * betacf(b, a, 1 - x) / b
    }

    private fun betacf(a: Double, b: Double, x: Double): Double {
        val fpmin = 1e-300
        val qab = a + b; val qap = a + 1; val qam = a - 1
        var c = 1.0
        var d = 1 - qab * x / qap
        if (abs(d) < fpmin) d = fpmin
        d = 1 / d
        var h = d
        for (m in 1..300) {
            val m2 = 2 * m
            var aa = m * (b - m) * x / ((qam + m2) * (a + m2))
            d = 1 + aa * d; if (abs(d) < fpmin) d = fpmin
            c = 1 + aa / c; if (abs(c) < fpmin) c = fpmin
            d = 1 / d; h *= d * c
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2))
            d = 1 + aa * d; if (abs(d) < fpmin) d = fpmin
            c = 1 + aa / c; if (abs(c) < fpmin) c = fpmin
            d = 1 / d
            val del = d * c
            h *= del
            if (abs(del - 1) < 3e-14) break
        }
        return h
    }

    /** Benjamini-Hochberg: q-values in input order. */
    fun bh(ps: List<Double>): List<Double> {
        val m = ps.size
        if (m == 0) return emptyList()
        val order = ps.indices.sortedBy { ps[it] }
        val q = DoubleArray(m)
        var running = 1.0
        for (k in m - 1 downTo 0) {
            val i = order[k]
            running = minOf(running, ps[i] * m / (k + 1))
            q[i] = running
        }
        return q.toList()
    }

    /** Mann-Kendall test (with tie correction): Kendall's τ and two-sided p-value. x sorted by time. */
    fun mannKendall(x: List<Double>): Pair<Double, Double> {
        val n = x.size
        var s = 0.0
        for (i in 0 until n) for (j in i + 1 until n) s += sign(x[j] - x[i])
        val ties = x.groupingBy { it }.eachCount().values.filter { it > 1 }
        val v = (n * (n - 1.0) * (2 * n + 5) - ties.sumOf { it * (it - 1.0) * (2 * it + 5) }) / 18
        val z = if (v <= 0) 0.0 else (s - sign(s)) / sqrt(v)
        // Small n without ties: exact (the normal approximation is inaccurate there)
        val p = if (ties.isEmpty() && n in 3..12) mannKendallExactP(n, s) else normTwoSided(z)
        return s / (n * (n - 1) / 2.0) to p
    }

    /**
     * Exact two-sided p-value for Mann-Kendall without ties: S = N − 2·(inversions), the distribution of the
     * inversion count under H0 (all permutations equally likely) by recursion (Mahonian numbers).
     */
    fun mannKendallExactP(n: Int, s: Double): Double {
        val nPairs = n * (n - 1) / 2
        var dist = DoubleArray(1) { 1.0 }
        for (k in 2..n) {                     // insert k-th element: 0..k−1 new inversions
            val next = DoubleArray(dist.size + k - 1)
            for (i in dist.indices) for (j in 0 until k) next[i + j] += dist[i]
            dist = next
        }
        val total = dist.sum()
        var tail = 0.0
        for (q in dist.indices) if (abs(nPairs - 2.0 * q) >= abs(s) - 1e-9) tail += dist[q]
        return (tail / total).coerceAtMost(1.0)
    }

    /** Theil-Sen slope: median of all pairwise slopes (unit per year). */
    fun theilSen(t: List<Double>, x: List<Double>): Double? {
        val sl = ArrayList<Double>()
        for (i in t.indices) for (j in i + 1 until t.size) if (t[j] != t[i]) sl += (x[j] - x[i]) / (t[j] - t[i])
        return if (sl.isEmpty()) null else median(sl)
    }

    /** Approximate distribution-free 95% Sen-slope interval; requires at least five observations. */
    fun theilSenConfidenceInterval(t: List<Double>, x: List<Double>): Pair<Double, Double>? {
        if (t.size != x.size || x.size < 5) return null
        val slopes = ArrayList<Double>()
        for (i in t.indices) for (j in i + 1 until t.size) {
            if (t[j] != t[i]) slopes += (x[j] - x[i]) / (t[j] - t[i])
        }
        if (slopes.isEmpty()) return null
        slopes.sort()

        val n = x.size
        val ties = x.groupingBy { it }.eachCount().values.filter { it > 1 }
        val variance = (
            n * (n - 1.0) * (2 * n + 5) -
                ties.sumOf { it * (it - 1.0) * (2 * it + 5) }
            ) / 18.0
        if (variance <= 0.0) return slopes.first() to slopes.last()

        val critical = 1.96 * sqrt(variance)
        val lowerRank = floor((slopes.size - critical) / 2.0).toInt().coerceIn(1, slopes.size)
        val upperRank = ceil((slopes.size + critical) / 2.0 + 1.0).toInt().coerceIn(1, slopes.size)
        return slopes[lowerRank - 1] to slopes[upperRank - 1]
    }

    /** Whether the slope direction survives deleting each point once; null when fewer than six points exist. */
    fun theilSenDirectionStable(t: List<Double>, x: List<Double>): Boolean? {
        if (t.size != x.size || x.size < 6) return null
        val slope = theilSen(t, x) ?: return null
        val direction = sign(slope)
        return t.indices.all { omitted ->
            val reducedT = t.filterIndexed { index, _ -> index != omitted }
            val reducedX = x.filterIndexed { index, _ -> index != omitted }
            val reducedSlope = theilSen(reducedT, reducedX) ?: return@all false
            sign(reducedSlope) == direction
        }
    }

    /**
     * Hodges-Lehmann shift (median of all differences x−y) with a distribution-free ~95 % interval
     * from the order statistics of the differences (Mann-Whitney, normal approximation). Interval null if too small.
     */
    fun hodgesLehmann(x: List<Double>, y: List<Double>): Triple<Double, Double?, Double?> {
        val d = ArrayList<Double>(x.size * y.size)
        for (a in x) for (b in y) d += a - b
        d.sort()
        val m = x.size.toDouble(); val n = y.size.toDouble(); val mn = d.size
        val c = (mn / 2.0 - 1.96 * sqrt(m * n * (m + n + 1) / 12.0)).toInt()   // rounded down → rather conservative
        return if (c >= 1) Triple(median(d), d[c - 1], d[mn - c]) else Triple(median(d), null, null)
    }

    private fun years(a: LocalDate, b: LocalDate) = ChronoUnit.DAYS.between(a, b) / 365.25

    // ------------------------------------------------------------ Key figures of a series

    data class Trend(
        val slopePerYear: Double,
        val relPerYear: Double?,
        val tau: Double,
        val p: Double,
        val n: Int,
        val from: LocalDate,
        val to: LocalDate,
        val slopeLowPerYear: Double?,
        val slopeHighPerYear: Double?,
        val directionStableWithoutOnePoint: Boolean?,
    )

    /** Jump from the previous to the last value compared with the usual variation (individual RCV). */
    data class Jump(
        val change: Double,      // relative (0,45 = +45 %) or absolute
        val thresholdUp: Double, // upward/downward threshold (relative is asymmetric: +x % ↔ −y %)
        val thresholdDown: Double,
        val ratio: Double,       // |change| / threshold, measured on the log scale
        val relative: Boolean, val from: LocalDate, val to: LocalDate, val nDiffs: Int,
        val labChange: Boolean = false,  // lab change: compared normalized to the upper limit of the reference range
    ) {
        val significant get() = ratio > 1
    }

    data class Baseline(val median: Double, val sigma: Double, val z: Double, val n: Int, val from: LocalDate,
                        val label: UiText) {
        /** Unusually far from the baseline; the limit depends on the number of values, see [farLimit]. */
        val far get() = abs(z) >= farLimit(n)
    }

    // ------------------------------------------------------------ Limits for small samples

    /** Share of stable series that exceed [farLimit] / [rcvFactor] by chance. */
    const val FAR_CHANCE = 0.0124
    const val JUMP_CHANCE = 0.05

    // σ is estimated from few values, so 2.5 σ and 1.96 σ would be exceeded far more often than under a known σ.
    // Quantiles simulated with 2 million stable, normally distributed series each (checked in StatsTest).
    private val FAR_LIMITS = listOf(4 to 14.0, 5 to 12.9, 6 to 7.46, 7 to 7.14, 8 to 5.54, 9 to 5.39, 10 to 4.68, 11 to 4.61, 12 to 4.18,
        13 to 4.14, 14 to 3.87, 15 to 3.84, 16 to 3.66, 20 to 3.38, 30 to 3.05, 50 to 2.81, 100 to 2.65)
    private val RCV_FACTORS = listOf(6 to 2.57, 7 to 2.63, 8 to 2.45, 9 to 2.48, 10 to 2.36, 11 to 2.38, 12 to 2.30, 13 to 2.31, 14 to 2.25,
        15 to 2.27, 16 to 2.22, 20 to 2.17, 30 to 2.11, 50 to 2.05, 100 to 2.00)

    /** Between two entries linear in 1/n; beyond the table towards [limit], the value for a known σ. */
    private fun smallSample(table: List<Pair<Int, Double>>, limit: Double, n: Int): Double {
        if (n <= table.first().first) return table.first().second
        val hi = table.firstOrNull { it.first >= n }
        val lo = table.last { it.first < n }
        val (x, y) = if (hi == null) 0.0 to limit else 1.0 / hi.first to hi.second
        val x0 = 1.0 / lo.first
        return lo.second + (y - lo.second) * (x0 - 1.0 / n) / (x0 - x)
    }
    /** |z| from which a value counts as far from a baseline of [n] values; towards 2.5 for many values. */
    fun farLimit(n: Int): Double = smallSample(FAR_LIMITS, 2.5, n)
    /** Factor on σ of the differences, estimated from [n] differences, that 95 % of stable changes stay below; towards 1.96. */
    fun rcvFactor(n: Int): Double = smallSample(RCV_FACTORS, 1.96, n)

    // ------------------------------------------------------------ Therapy-related baseline

    /** Maintenance therapies (biologics, JAK/S1P, thiopurines, MTX); steroid courses do not count as a separate phase. */
    private val MAINTENANCE = listOf("adalimumab", "infliximab", "certolizumab", "golimumab", "vedolizumab",
        "ustekinumab", "risankizumab", "mirikizumab", "guselkumab", "upadacitinib", "tofacitinib", "filgotinib",
        "ozanimod", "etrasimod", "azathioprin", "mercaptopurin", "methotrexat")
    /** Trade names of the same substances (EMA list of medicines, plus common national names of thiopurines and MTX). */
    private val TRADE_NAMES = listOf(
        "humira", "hukyndra", "imraldi", "idacio", "yuflyma", "hulio", "amgevita", "libmyris", "hefiya", "hyrimoz", "amsparity",
        "remicade", "remsima", "inflectra", "flixabi", "zessly", "cimzia", "simponi", "gobivaz", "gotenfia", "entyvio",
        "stelara", "fymskina", "imuldosa", "steqeyma", "yesintek", "usrenty", "wezenla", "otulfi", "pyzchiva", "usymro", "uzpruvo", "usgena",
        "skyrizi", "omvoh", "tremfya", "rinvoq", "xeljanz", "inijaq", "jyseleca", "zeposia", "velsipity",
        "imurek", "jayempi", "puri-nethol", "xaluprine", "metex", "lantarel", "nordimet", "jylamvo")

    /** The user's choice takes precedence; without one, only known substances and trade names count, not the duration. */
    fun isMaintenance(t: Therapy): Boolean = t.longTerm ?: isMaintenanceName(t.name)
    fun isMaintenanceName(name: String): Boolean = name.lowercase().let { n -> MAINTENANCE.any { it in n } || TRADE_NAMES.any { it in n } }

    /** Time window of the baseline (both bounds inclusive) and what it is called in the display. */
    data class Basis(val from: LocalDate, val to: LocalDate, val label: UiText)

    /**
     * Baseline for "unusual for you":
     *  1. current maintenance therapy without the first [INDUCTION_DAYS] days, at most [BASELINE_MONTHS] months – if ≥ 4 values;
     *  2. otherwise (e.g. shortly after a switch) the maintenance phase of the previous maintenance therapy up to the switch,
     *     likewise without induction and at most [BASELINE_MONTHS] months – the comparison then reads
     *     "compared with the time on the previous therapy";
     *  3. otherwise the [BASELINE_MONTHS] months before the last value.
     * [dates] are the dates eligible as baseline (excluding the last value).
     */
    fun basis(dates: List<LocalDate>, lastDate: LocalDate, therapies: List<Therapy>,
              baselineMonths: Long = BASELINE_MONTHS): Basis {
        val fallback = Basis(lastDate.minusMonths(baselineMonths), lastDate,
            UiText(R.string.stats_basis_last_months, baselineMonths))
        fun count(b: Basis) = dates.count { !it.isBefore(b.from) && !it.isAfter(b.to) }
        val maint = therapies.filter(::isMaintenance).sortedBy { it.start }
        val cur = maint.lastOrNull { !it.start.isAfter(lastDate) && (it.end == null || !it.end.isBefore(lastDate)) }
            ?: return fallback
        val c = Basis(maxOf(cur.start.plusDays(INDUCTION_DAYS), lastDate.minusMonths(baselineMonths)), lastDate,
            UiText(R.string.stats_basis_on_therapy, cur.name))
        if (count(c) >= 4) return c
        val prev = maint.lastOrNull { it.start.isBefore(cur.start) && it.name != cur.name }
        if (prev != null) {
            val end = minOf(prev.end ?: cur.start, cur.start)
            val p = Basis(maxOf(prev.start.plusDays(INDUCTION_DAYS), end.minusMonths(baselineMonths)), end,
                UiText(R.string.stats_basis_previous_phase, prev.name))
            if (count(p) >= 4) return p
        }
        return fallback
    }

    /** [name] is null for the values without any therapy. */
    data class TherapyStat(val name: String?, val n: Int, val median: Double, val q1: Double, val q3: Double)

    /** Difference on therapy (without induction phase) compared with times without therapy. */
    data class TherapyEffect(
        val name: String, val nTherapy: Int, val nWithout: Int,
        val shift: Double, val low: Double?, val high: Double?,  // relative (0,2 = +20 %) or absolute
        val relative: Boolean,
    )

    data class SeriesStats(
        val n: Int,
        val median: Double,
        val q1: Double,
        val q3: Double,
        val cvIndividual: Double?,   // usual measurement-to-measurement variation (relative), from successive differences
        val sdIndividual: Double?,   // the same in absolute terms, if values ≤ 0 occur
        val trend: Trend?,
        val jump: Jump?,
        val baseline: Baseline?,
        val therapies: List<TherapyStat>,
        val effects: List<TherapyEffect> = emptyList(),
        val nextLow: Double? = null,   // expected range of the next value (≈95 %), if the situation is stable
        val nextHigh: Double? = null,
        val labChanges: Int = 0,       // lab changes in the series (excluded from the variation)
    )

    const val INDUCTION_DAYS = 84L     // induction phase that does not count in the therapy comparison

    /** „Labor X (ohne Bogen)“ and „Labor X / Laborgemeinschaft …“ are the same lab. */
    fun labKey(s: String): String = LabDetect.labKey(s)

    /** Calprotectin assays differ up to 5-fold on the same samples (Labaere 2014, Whitehead 2013): lab changes always count there. */
    private fun optsFor(s: LabSeries, opts: Opts): Opts =
        if (matchesSpec(s.name, s.loinc, LabSpecs.CALPRO)) opts.copy(ignoreLabChanges = false) else opts
    /** For calprotectin only the values from the same source as the last one, otherwise all. */
    private fun comparable(s: LabSeries, pp: List<LabPoint>): List<LabPoint> =
        if (matchesSpec(s.name, s.loinc, LabSpecs.CALPRO)) pp.filter { sameSource(it, pp.last(), Opts(ignoreLabChanges = false)) } else pp

    /** Analysis options: ignore lab changes (default) and length of the baseline period in months. */
    data class Opts(val ignoreLabChanges: Boolean = true, val baselineMonths: Long = BASELINE_MONTHS)

    /**
     * Same measurement source? With [Opts.ignoreLabChanges] always true (every lab change counts as "no change").
     * Otherwise, with lab information on both points: the same lab. Else fallback criterion: same reference range
     * (a different range suggests a different lab/assay); if it is missing for a value, it counts as the same.
     */
    fun sameSource(a: LabPoint, b: LabPoint, opts: Opts = Opts()): Boolean = when {
        opts.ignoreLabChanges -> true
        a.lab != null && b.lab != null -> labKey(a.lab) == labKey(b.lab)
        !a.hasRef || !b.hasRef -> true
        else -> a.refLow == b.refLow && a.refHigh == b.refHigh
    }

    const val TREND_MONTHS = 12L
    /** Shorter series give no trend: a few days extrapolated to a year mean nothing (own choice). */
    const val MIN_TREND_DAYS = 90L
    const val BASELINE_MONTHS = 18L

    fun seriesStats(s: LabSeries, therapies: List<Therapy>, options: Opts = Opts()): SeriesStats? {
        val opts = optsFor(s, options)
        val pts = s.points.mapNotNull { p -> statValue(p)?.let { p.date to it } }
        if (pts.size < 3) return null
        val xs = pts.map { it.second }
        val positive = xs.all { it > 0 }
        val y = if (positive) xs.map { ln(it) } else xs       // relative variation on the log scale

        // Usual variation: σ of the successive differences without the last one (robust) → σ_individual = σ_d/√2.
        // Differences involving a censored value ("<x" as x/2) are artifacts of the substitute value and do not count.
        // Differences across a lab change contain the method difference and likewise do not count.
        val pp = s.points.filter { statValue(it) != null }
        val cens = pp.map { it.censored }
        val nLabChanges = (1 until pp.size).count { !sameSource(pp[it], pp[it - 1], opts) }
        val valid = (1 until y.size).filter { !cens[it] && !cens[it - 1] && sameSource(pp[it], pp[it - 1], opts) }
        val diffs = valid.map { y[it] - y[it - 1] }
        val lastValid = valid.lastOrNull() == y.size - 1
        val prior = if (lastValid) diffs.dropLast(1) else diffs
        val sigmaD = if (prior.size >= 6) 1.4826 * median(prior.map { abs(it) }) else null
        // Last step across a lab change: compare normalized to the respective upper limit (value ÷ ULN)
        val n1 = pp.size - 1
        val lastAcrossLabs = n1 >= 1 && positive && !cens[n1] && !cens[n1 - 1] && !sameSource(pp[n1], pp[n1 - 1], opts) &&
            (pp[n1].refHigh ?: 0.0) > 0 && (pp[n1 - 1].refHigh ?: 0.0) > 0
        val lastDiff: Double? = when {
            lastValid -> diffs.last()
            lastAcrossLabs -> ln(xs[n1] / pp[n1].refHigh!!) - ln(xs[n1 - 1] / pp[n1 - 1].refHigh!!)
            else -> null
        }
        val jump = if (lastDiff != null && sigmaD != null && sigmaD > 0) {
            val last = lastDiff
            val th = rcvFactor(prior.size) * sigmaD
            Jump(
                change = if (positive) exp(last) - 1 else last,
                thresholdUp = if (positive) exp(th) - 1 else th,
                thresholdDown = if (positive) exp(-th) - 1 else -th,
                ratio = abs(last) / th,
                relative = positive,
                from = pts[pts.size - 2].first, to = pts.last().first, nDiffs = prior.size,
                labChange = !lastValid,
            )
        } else null
        // Expected range of the next value: last value ± [rcvFactor] · σ_d (same lab, no real change)
        val sigmaNext = if (diffs.size >= 6) 1.4826 * median(diffs.map { abs(it) }) else null
        val lastY = y.last()
        val (nextLow, nextHigh) = if (sigmaNext != null && sigmaNext > 0 && !cens.last()) {
            val th = rcvFactor(diffs.size) * sigmaNext
            if (positive) exp(lastY - th) to exp(lastY + th) else (lastY - th) to (lastY + th)
        } else null to null
        val sigmaAll = if (diffs.size >= 5) 1.4826 * median(diffs.map { abs(it) }) / sqrt(2.0) else null

        // Trend and baseline only from measured values: a substitute value for "<x" or ">x" would create a direction or distance of its own
        val measured = comparable(s, pp).filter { !it.censored }.map { it.date to statValue(it)!! }

        // Trend of the last 12 months
        val lastDate = pts.last().first
        val window = measured.filter { !it.first.isBefore(lastDate.minusMonths(TREND_MONTHS)) }
            .groupBy { it.first }
            .map { (date, values) -> date to median(values.map { it.second }) }
            .sortedBy { it.first }
        val trend = if (window.size >= 5 && ChronoUnit.DAYS.between(window.first().first, window.last().first) >= MIN_TREND_DAYS) {
            val t = window.map { years(window.first().first, it.first) }
            val x = window.map { it.second }
            val slope = theilSen(t, x)
            val (tau, p) = mannKendall(x)
            slope?.let {
                val interval = theilSenConfidenceInterval(t, x)
                Trend(
                    slopePerYear = it,
                    // On the log scale: a positive value cannot fall by more than 100 %
                    relPerYear = if (positive) theilSen(t, x.map { v -> ln(v) })?.let { b -> exp(b) - 1 } else null,
                    tau = tau,
                    p = p,
                    n = window.size,
                    from = window.first().first,
                    to = window.last().first,
                    slopeLowPerYear = interval?.first,
                    slopeHighPerYear = interval?.second,
                    directionStableWithoutOnePoint = theilSenDirectionStable(t, x),
                )
            }
        } else null

        // Distance of the last value from the personal baseline (values of the BASELINE_MONTHS before)
        val earlier = if (cens.last()) emptyList() else measured.dropLast(1)
        val bas = basis(earlier.map { it.first }, lastDate, therapies, opts.baselineMonths)
        val base = earlier.filter { !it.first.isBefore(bas.from) && !it.first.isAfter(bas.to) }
        val baseline = if (base.size >= 4) {
            val by = base.map { if (positive) ln(it.second) else it.second }
            val med = median(by)
            val sg = madSigma(by, med)
            if (sg > 0) Baseline(if (positive) exp(med) else med, sg, (y.last() - med) / sg, base.size, base.first().first, bas.label)
            else null
        } else null

        // Values per therapy (period incl. start, until end or today) and without therapy
        val ts = therapies.groupBy { it.name }.map { (name, list) ->
            val v = pts.filter { (d, _) -> list.any { !d.isBefore(it.start) && (it.end == null || !d.isAfter(it.end)) } }
                .map { it.second }
            (name as String?) to v
        } + (null to pts.filter { (d, _) ->
            therapies.none { !d.isBefore(it.start) && (it.end == null || !d.isAfter(it.end)) }
        }.map { it.second })
        val therapyStats = ts.filter { it.second.isNotEmpty() }.map { (name, v) ->
            TherapyStat(name, v.size, median(v), quantile(v, 0.25), quantile(v, 0.75))
        }

        // Effect estimate per therapy versus "without therapy", induction phase (first 12 weeks) excluded
        fun onAny(d: LocalDate) = therapies.any { !d.isBefore(it.start) && (it.end == null || !d.isAfter(it.end)) }
        val tr: (Double) -> Double = { if (positive) ln(it) else it }
        val without = pts.filter { !onAny(it.first) }.map { tr(it.second) }
        val effects = if (without.size < 4) emptyList() else therapies.groupBy { it.name }.mapNotNull { (name, list) ->
            val on = pts.filter { (d, _) ->
                list.any { !d.isBefore(it.start.plusDays(INDUCTION_DAYS)) && (it.end == null || !d.isAfter(it.end)) }
            }.map { tr(it.second) }
            if (on.size < 4) return@mapNotNull null
            val (hl, lo, hi) = hodgesLehmann(on, without)
            val back: (Double?) -> Double? = { v -> v?.let { if (positive) exp(it) - 1 else it } }
            TherapyEffect(name, on.size, without.size, back(hl)!!, back(lo), back(hi), positive)
        }

        return SeriesStats(
            n = xs.size, median = median(xs), q1 = quantile(xs, 0.25), q3 = quantile(xs, 0.75),
            cvIndividual = if (positive) sigmaAll?.let { exp(it) - 1 } else null,
            sdIndividual = if (!positive) sigmaAll else null,
            trend = trend, jump = jump, baseline = baseline, therapies = therapyStats,
            effects = effects, nextLow = nextLow, nextHigh = nextHigh, labChanges = nLabChanges,
        )
    }

    // ------------------------------------------------------------ Correlations

    /**
     * Only pairs that are truly linked by calculation (exact parameter names): indices derived from their components
     * (MCH = Hb/Ery, MCV = Hkt/Ery, MCHC = Hb/Hkt, NLR = Neutro/Lympho, PLR = Thrombo/Lympho, LMR = Lympho/Mono, TSAT = iron/transferrin, eGFR from creatinine,
     * INR/Quick from prothrombin time, corrected calcium, non-HDL/LDL-HDL ratio, sTFR index, RPI),
     * plus Hb ↔ Hkt (Hkt ≈ 3·Hb). Part-whole pairs (e.g. neutrophils ↔ leukocytes) are kept.
     */
    val TRIVIAL_PAIRS: List<Pair<String, String>> = listOf(
        "MCH" to "Hämoglobin", "MCH" to "Erythrozyten", "MCV" to "Hämatokrit", "MCV" to "Erythrozyten",
        "MCHC" to "Hämoglobin", "MCHC" to "Hämatokrit", "MCHC" to "MCH", "MCHC" to "MCV", "Hämoglobin" to "Hämatokrit",
        "NLR" to "Neutrophile absolut", "NLR" to "Lymphozyten absolut",
        "PLR" to "Thrombozyten", "PLR" to "Lymphozyten absolut",
        "LMR" to "Lymphozyten absolut", "LMR" to "Monozyten absolut",
        "Transferrinsättigung" to "Eisen", "Transferrinsättigung" to "Transferrin",
        "eGFR" to "Kreatinin", "INR" to "Quick", "INR" to "Prothrombinzeit", "Quick" to "Prothrombinzeit",
        "Calcium korrigiert" to "Calcium", "Calcium korrigiert" to "Albumin",
        "Non-HDL-Cholesterin" to "Cholesterin gesamt", "Non-HDL-Cholesterin" to "HDL-Cholesterin",
        "LDL/HDL-Quotient" to "LDL-Cholesterin", "LDL/HDL-Quotient" to "HDL-Cholesterin",
        "sTFR/log(Ferritin)" to "sTFR", "sTFR/log(Ferritin)" to "Ferritin",
        "Retikulozyten-Produktionsindex" to "Retikulozyten", "Retikulozyten-Produktionsindex" to "Hämatokrit",
        "mittlere Blutglukose" to "HbA1c",
    )

    /** Base name without unit duplicates („Kreatinin (molar)“, „HbA1c (IFCC)“) and without „Anteil“/„absolut“. */
    fun baseName(n: String): String = n.replace(Regex("""\s*\((molar|IFCC)\)"""), "")
        .replace(Regex("""\s+(Anteil|absolut)$"""), "").trim().lowercase()

    /** Relative fractions and unit duplicates: not useful as separate series for heatmaps/correlations. */
    fun redundant(n: String): Boolean = n.contains(" Anteil") || n.startsWith("Anteil ") ||
        n.endsWith("(molar)") || n.endsWith("(IFCC)") || n == "Plättchenkrit"

    fun definitional(a: String, b: String): Boolean {
        if (baseName(a) == baseName(b)) return true      // same quantity (molar/Anteil/absolut)
        return TRIVIAL_PAIRS.any { (x, y) -> (a.equals(x, true) && b.equals(y, true)) || (a.equals(y, true) && b.equals(x, true)) }
    }

    data class Correlation(
        val a: LabSeries, val b: LabSeries, val n: Int,
        val rho: Double, val p: Double, val q: Double,
        val rhoDiff: Double?,   // Spearman of the changes between successive shared dates
    )

    /** Stool markers (Calprotectin, iFOBT) are often handed in later than the blood sample: larger tolerance there. */
    const val TOL_DEFAULT = 3L
    const val TOL_STOOL = 28L
    fun isStool(name: String) = name.contains("Calprotectin", true) || name.contains("iFOBT", true)
    fun tolerance(a: String, b: String): Long = if (isStool(a) || isStool(b)) TOL_STOOL else TOL_DEFAULT

    /** Values of two series on the same date (± [tolDays]; for each value the nearest date of the other series, each used at most once). */
    fun paired(a: LabSeries, b: LabSeries, tolDays: Long = tolerance(a.name, b.name)): List<Triple<LocalDate, Double, Double>> {
        val bs = b.points.mapNotNull { p -> statValue(p)?.let { p.date to it } }
        val used = HashSet<LocalDate>()
        return a.points.mapNotNull { p ->
            val va = statValue(p) ?: return@mapNotNull null
            val near = bs.filter { abs(ChronoUnit.DAYS.between(p.date, it.first)) <= tolDays && it.first !in used }
                .minByOrNull { abs(ChronoUnit.DAYS.between(p.date, it.first)) } ?: return@mapNotNull null
            used += near.first
            Triple(p.date, va, near.second)
        }
    }

    fun correlations(series: List<LabSeries>, minN: Int = 8): List<Correlation> {
        val num = series.filter { s -> !redundant(s.name) && s.points.count { it.value != null } >= minN }
        val raw = ArrayList<Triple<LabSeries, LabSeries, List<Triple<LocalDate, Double, Double>>>>()
        for (i in num.indices) for (j in i + 1 until num.size) {
            val a = num[i]; val b = num[j]
            if (definitional(a.name, b.name)) continue
            val pr = paired(a, b)
            if (pr.size >= minN) raw += Triple(a, b, pr)
        }
        val tested = raw.mapNotNull { (a, b, pr) ->
            val x = pr.map { it.second }
            val y = pr.map { it.third }
            val rho = spearman(x, y) ?: return@mapNotNull null
            val dx = (1 until x.size).map { x[it] - x[it - 1] }
            val dy = (1 until y.size).map { y[it] - y[it - 1] }
            val rd = if (dx.size >= 6) spearman(dx, dy) else null
            Triple(Triple(a, b, pr.size), rho, rd)
        }
        val ps = tested.map { corrPValue(it.second, it.first.third) }
        val qs = bh(ps)
        return tested.indices.map { k ->
            val (ab, rho, rd) = tested[k]
            Correlation(ab.first, ab.second, ab.third, rho, ps[k], qs[k], rd)
        }.sortedBy { it.p }
    }

    // ------------------------------------------------------------ Short display in the list

    /**
     * Compact classification of the last value, two separate questions:
     *  - Level: last value versus the personal median of the baseline period (see [basis], length
     *    [Opts.baselineMonths]), in % and in units of the usual variation σ (σ = MAD of the successive differences
     *    around their median / √2, i.e. without drift; all steps of the series without censored values;
     *    log scale for positive values).
     *  - Direction: Theil-Sen slope of the last [TREND_MONTHS] months, strength = change over the window in σ;
     *    only if Mann-Kendall p < 0,2, otherwise "→".
     * Lab changes are ignored (raw values of all labs, [Opts.ignoreLabChanges] has no effect here), except for calprotectin.
     */
    data class Indicator(val arrow: String, val pct: Double?, val z: Double?, val strongTrend: Boolean,
                         val basis: UiText? = null,
                         val angle: Float = 0f,          // arrow angle in degrees, −90 = steeply up, +90 = steeply down
                         val relPerYear: Double? = null,  // relative slope per year (0,5 = +50 %/year)
                         val trendP: Double? = null,      // Mann-Kendall p of the trend (≥ 0,2: arrow faded)
                         val median: Double? = null,      // baseline median in original unit
                         val sigmaAbs: Double? = null)    // σ in original unit (on log scale ≈ median·σ)

    fun indicator(s: LabSeries, therapies: List<Therapy> = emptyList(), opts: Opts = Opts()): Indicator? {
        val pp = comparable(s, s.points.filter { statValue(it) != null })
        if (pp.size < 3) return null
        val last = pp.last()
        if (last.censored) return null
        // Lab changes are deliberately ignored here (raw values of all labs), the display should stay simple
        val positive = pp.all { statValue(it)!! > 0 }
        fun y(p: LabPoint): Double = statValue(p)!!.let { v -> if (positive) ln(v) else v }

        val cand = pp.dropLast(1).filter { !it.censored }
        val bas = basis(cand.map { it.date }, last.date, therapies, opts.baselineMonths)
        val base = cand.filter { !it.date.isBefore(bas.from) && !it.date.isAfter(bas.to) }
        if (base.size < 4) return null
        val med = median(base.map(::y))
        val yl = y(last)
        val pct = if (positive) exp(yl - med) - 1 else null

        val diffs = (1 until pp.size)
            .filter { !pp[it].censored && !pp[it - 1].censored }
            .map { y(pp[it]) - y(pp[it - 1]) }
        val sigma = if (diffs.size >= 5) madSigma(diffs) / sqrt(2.0) else null
        val z = sigma?.takeIf { it > 0 }?.let { (yl - med) / it }

        var arrow = "→"
        var strong = false
        var angle = 0f
        var relPerYear: Double? = null
        var trendP: Double? = null
        // Trend: lab changes don't matter – raw values of all labs (Theil-Sen/Mann-Kendall are rank-based and robust enough)
        val tw = pp.filter { !it.censored && !it.date.isBefore(last.date.minusMonths(TREND_MONTHS)) }
        if (tw.size >= 4 && ChronoUnit.DAYS.between(tw.first().date, tw.last().date) >= MIN_TREND_DAYS) {
            val t = tw.map { years(tw.first().date, it.date) }
            val ys = tw.map { p -> statValue(p)!!.let { v -> if (positive) ln(v) else v } }
            val slope = theilSen(t, ys)
            val p = mannKendall(ys).second
            val scale = sigma?.takeIf { it > 0 } ?: madSigma(ys).takeIf { it > 0 }
            if (slope != null && scale != null) {
                trendP = p
                val delta = slope * t.last()
                val k = abs(delta) / scale
                if (p < 0.2) arrow = when {
                    k < 1 -> "→"
                    k < 2 -> if (delta > 0) "↗" else "↘"
                    else -> if (delta > 0) "↑" else "↓"
                }
                strong = k >= 2 && p < 0.05
                // Angle continuous from the slope: relative (%/year) for positive values, otherwise in σ over the window.
                // atan mapping: ±50 %/year → ±45°, ±200 %/year → ≈ ±76°, never fully vertical.
                val g = if (positive) {
                    relPerYear = exp(slope) - 1
                    relPerYear!! / 0.5
                } else delta / scale / 2
                angle = (-90.0 * (2 / Math.PI) * kotlin.math.atan(g)).toFloat()
            }
        }
        val medOrig = if (positive) exp(med) else med
        val sigAbs = sigma?.takeIf { it > 0 }?.let { if (positive) medOrig * (exp(it) - 1) else it }
        return Indicator(arrow, pct, z, strong, bas.label, angle, relPerYear, trendP, medOrig, sigAbs)
    }

    // ------------------------------------------------------------ Iron status

    /**
     * Classification following the ECCO consensus on iron deficiency and anaemia in IBD
     * (Dignass et al., J Crohns Colitis 2015;9(3):211-222, doi:10.1093/ecco-jcc/jju009, statements 1D and 1E): without inflammation ferritin < 30 µg/l → iron deficiency; with inflammation ferritin up to 100 µg/l can still mean
     * iron deficiency; ferritin > 100 µg/l with TSAT < 20 % during inflammation → anaemia of chronic disease,
     * 30–100 µg/l with inflammation → probably a mixed form. 1E describes an anaemia, so it needs a low Hb.
     * Inflammation here: CRP above the upper limit, calprotectin above [CALPRO_ACTIVE] or a recorded flare; a normal CRP
     * alone does not rule it out.
     */
    data class IronFinding(
        val date: LocalDate, val ferritin: Double, val tsat: Double?, val crp: Double?, val inflamed: Boolean?,
        val hbLow: Boolean?, val verdict: List<UiText>, val alert: Boolean, val ferritinComparator: String? = null, val crpComparator: String? = null,
        val calpro: LabSample? = null, val flare: Boolean = false,
    )

    /** Decision limit of the AGA guidelines on biomarkers (doi:10.1053/j.gastro.2022.12.007, doi:10.1053/j.gastro.2023.09.029), µg/g. */
    const val CALPRO_ACTIVE = 150.0

    fun ironStatus(data: LabData, flares: List<Flare> = emptyList(), today: LocalDate = LocalDate.now()): List<IronFinding> {
        val fer = Presets.find("Ferritin", data.series) ?: return emptyList()
        val crp = Presets.find("CRP", data.series)
        val tsat = Presets.find("Transferrinsättigung", data.series)
        val hb = Presets.find("Hämoglobin", data.series)
        val calpro = pickLab(data.series, LabSpecs.CALPRO)?.second.orEmpty()
        fun near(s: LabSeries?, d: LocalDate): LabPoint? = s?.points?.filter { it.value != null }
            ?.filter { abs(ChronoUnit.DAYS.between(d, it.date)) <= 3 }
            ?.minByOrNull { abs(ChronoUnit.DAYS.between(d, it.date)) }
        return fer.points.filter { it.value != null }.map { f ->
            val c = near(crp, f.date)
            val t = near(tsat, f.date)?.takeIf { !it.censored }?.value
            val h = near(hb, f.date)
            val crpHigh = c?.let { p -> (p.refHigh ?: crp?.latestRef?.refHigh)?.let { hi -> if (p.comparator?.startsWith(">") == true && p.value!! < hi) null else isHigh(p.value!!, p.comparator, hi) } }
            val cal = calpro.filter { abs(ChronoUnit.DAYS.between(f.date, it.date)) <= TOL_STOOL }
                .minByOrNull { abs(ChronoUnit.DAYS.between(f.date, it.date)) }
            val calHigh = cal?.let { if (it.above && it.value < CALPRO_ACTIVE) null else isHigh(it.value, it.comparator, CALPRO_ACTIVE) }
            val flare = flares.any { !it.deleted && it.contains(f.date, today) }
            val inflamed = if (crpHigh == true || calHigh == true || flare) true else if (crpHigh == null) null else false
            val hbLow = h?.let { p -> (p.refLow ?: hb?.latestRef?.refLow)?.let { lo -> isLow(p.value!!, p.comparator, lo) } }
            val fv0 = f.value!!
            val lowT = t != null && t < 20
            // Beyond a measuring limit only the clear cases count: „<x“ up to 30, „>x“ from 100 on
            val unclear = f.comparator != null && !(if (f.comparator.startsWith("<")) fv0 <= 30 else fv0 >= 100)
            val fv = if (f.comparator?.startsWith("<") == true) fv0 - 1e-6 else if (f.comparator != null) fv0 + 1e-6 else fv0
            val (verdict, alert) = when {
                unclear -> listOf(UiText(R.string.stats_verdict_unclear)) to false
                fv < 30 -> listOf(UiText(R.string.stats_verdict_deficiency)) to true
                inflamed == true && fv <= 100 -> when (hbLow) {
                    true -> listOf(UiText(R.string.stats_verdict_mixed)) to true
                    false -> listOf(UiText(R.string.stats_verdict_possible), UiText(R.string.stats_verdict_hb_not_low)) to false
                    null -> listOf(UiText(R.string.stats_verdict_possible), UiText(R.string.stats_verdict_hb_missing)) to true
                }
                inflamed == true && lowT -> listOfNotNull(UiText(R.string.stats_verdict_chronic),
                    when (hbLow) { true -> null; false -> UiText(R.string.stats_verdict_hb_not_low); null -> UiText(R.string.stats_verdict_hb_missing) }) to (hbLow == true)
                inflamed == null && fv <= 100 -> listOf(UiText(R.string.stats_verdict_no_crp)) to false
                lowT -> listOf(UiText(R.string.stats_verdict_low_tsat)) to false
                fv <= 100 && calHigh != false -> listOf(UiText(R.string.stats_verdict_none_if_inactive)) to false
                else -> listOf(UiText(R.string.stats_verdict_none)) to false
            }
            IronFinding(f.date, fv0, t, c?.value, inflamed, hbLow, verdict, alert, f.comparator, c?.comparator, cal, flare)
        }.sortedByDescending { it.date }
    }

    // ------------------------------------------------------------ Overall analysis

    data class Analysis(
        val stats: Map<String, SeriesStats>,
        val trendQ: Map<String, Double>,      // BH over all tested trends
        val correlations: List<Correlation>,
        val testedPairs: Int,
    )

    fun analyse(data: LabData, opts: Opts = Opts()): Analysis {
        val stats = data.series.filter { it.numeric }
            .mapNotNull { s -> seriesStats(s, data.therapies, opts)?.let { s.key to it } }.toMap()
        val withTrend = stats.filter { it.value.trend != null }
        val q = bh(withTrend.values.map { it.trend!!.p })
        val corr = correlations(data.series)
        return Analysis(stats, withTrend.keys.zip(q).toMap(), corr, corr.size)
    }
}
