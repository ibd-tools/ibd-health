package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

class StatsTest {
    private fun series(name: String, vals: List<Double>, start: LocalDate = LocalDate.of(2025, 1, 1), stepDays: Long = 30) =
        LabSeries(name, name, null, "u", listOf("X"), vals.mapIndexed { i, v ->
            LabPoint(start.plusDays(i * stepDays), v, null, fmt(v), null, null, null)
        })

    @Test fun referenceValues() {
        // reference values: t distribution df=10, t=1.8257 → p≈0.0979; normal z=1.96 → p≈0.05
        assertEquals(0.0979, Stats.corrPValue(0.5, 12), 5e-4)
        assertEquals(0.05, Stats.normTwoSided(1.959964), 1e-6)
        assertEquals(1.0, Stats.spearman(listOf(1.0, 2.0, 3.0, 4.0), listOf(10.0, 20.0, 25.0, 100.0))!!, 1e-12)
        assertEquals(listOf(1.5, 1.5, 3.0), Stats.ranks(listOf(5.0, 5.0, 7.0)).toList())
        val q = Stats.bh(listOf(0.01, 0.04, 0.03, 0.2))
        assertEquals(listOf(0.04, 0.16 / 3, 0.16 / 3, 0.2).map { "%.6f".format(it) }, q.map { "%.6f".format(it) })
        val (tau, p) = Stats.mannKendall((1..10).map { it.toDouble() })
        assertEquals(1.0, tau, 1e-12)
        assertEquals(2.0 / 3628800, p, 1e-12)   // exact: only 2 of 10! orderings this extreme
        assertEquals(2.0, Stats.theilSen(listOf(0.0, 1.0, 2.0, 3.0, 4.0), listOf(1.0, 3.0, 5.0, 7.0, 100.0))!!, 1e-12)  // outlier does not matter
    }

    @Test fun jumpDetectsOutlierOnly() {
        val stable = listOf(10.0, 11.0, 10.5, 9.8, 10.2, 10.9, 10.1, 10.4, 9.9)
        val calm = Stats.seriesStats(series("A", stable + 10.6), emptyList())!!
        assertFalse(calm.jump!!.significant)
        val jumpy = Stats.seriesStats(series("A", stable + 25.0), emptyList())!!
        assertTrue(jumpy.jump!!.significant)
        assertTrue(jumpy.baseline!!.z > 2.5)
        assertNotNull(calm.cvIndividual)
    }

    @Test fun censoredJumpIgnored() {
        val stable = listOf(10.0, 11.0, 10.5, 9.8, 10.2, 10.9, 10.1, 10.4, 9.9)
        val base = series("A", stable + 10.6)
        // last value „<5“ (→ 2.5): a jump would be an artifact of the substitute value
        val pts = base.points.dropLast(1) + LabPoint(base.points.last().date, 5.0, "<", "<5", null, null, null)
        assertNull(Stats.seriesStats(base.copy(points = pts), emptyList())!!.jump)
    }

    @Test fun exactMannKendall() {
        // n = 5 strictly monotonic: only 2 of 120 permutations this extreme → p = 1/60
        assertEquals(2.0 / 120, Stats.mannKendall(listOf(1.0, 2.0, 3.0, 4.0, 5.0)).second, 1e-12)
        assertEquals(1.0, Stats.mannKendallExactP(4, 0.0), 1e-12)
    }

    @Test fun hodgesLehmannShift() {
        val y = listOf(1.0, 2.0, 3.0, 4.0, 5.0, 6.0, 7.0, 8.0)
        val (hl, lo, hi) = Stats.hodgesLehmann(y.map { it + 10 }, y)
        assertEquals(10.0, hl, 1e-12)
        assertTrue(lo!! < 10 && hi!! > 10 && lo > 0)
    }

    @Test fun labChangeExcludedFromVariation() {
        val d0 = LocalDate.of(2025, 1, 1)
        // same lab (ref 0–50) with small fluctuation, then switch to a lab with ref 0–100 and doubled values
        val v = listOf(20.0, 22.0, 21.0, 19.0, 23.0, 20.0, 21.0, 22.0, 20.0, 44.0)
        val pts = v.mapIndexed { i, x ->
            val hi = if (i < 9) 50.0 else 100.0
            LabPoint(d0.plusDays(i * 30L), x, null, x.toString(), 0.0, hi, null)
        }
        val st = Stats.seriesStats(LabSeries("C", "C", null, "u", listOf("X"), pts), emptyList(),
            Stats.Opts(ignoreLabChanges = false))!!
        assertEquals(1, st.labChanges)
        assertTrue(st.jump!!.labChange)
        assertFalse(st.jump!!.significant)   // 20/50 → 44/100: practically equal
        // option on (default): lab changes count as no change, raw values are compared
        val on = Stats.seriesStats(LabSeries("C", "C", null, "u", listOf("X"), pts), emptyList())!!
        assertEquals(0, on.labChanges)
        assertFalse(on.jump!!.labChange)
        assertTrue(on.jump!!.significant)    // 20 → 44 raw: more than usual
    }

    @Test fun sameSourceRespectsOpts() {
        val d = LocalDate.of(2025, 1, 1)
        val a = LabPoint(d, 1.0, null, "1", 0.0, 5.0, null, "Labor A")
        val b = LabPoint(d, 1.0, null, "1", 0.0, 9.0, null, "Labor B")
        assertTrue(Stats.sameSource(a, b))
        assertFalse(Stats.sameSource(a, b, Stats.Opts(ignoreLabChanges = false)))
        assertTrue(Stats.sameSource(a, a, Stats.Opts(ignoreLabChanges = false)))
    }

    @Test fun baselineMonthsFromOpts() {
        val d = LocalDate.of(2025, 12, 1)
        assertEquals(UiText(R.string.stats_basis_last_months, 6L), Stats.basis(emptyList(), d, emptyList(), 6L).label)
        assertEquals(d.minusMonths(6), Stats.basis(emptyList(), d, emptyList(), 6L).from)
    }

    @Test fun indicatorSeparatesTrendFromDrop() {
        // steady decline over a year → strong downward arrow
        val falling = Stats.indicator(series("A", (0 until 12).map { 20.0 - it }))!!
        assertEquals("↓", falling.arrow)
        // constant for a long time (with noise), then a drop → no downward trend arrow, but far below the median
        val noise = listOf(10.0, 10.6, 9.7, 10.3, 9.9, 10.5, 9.6, 10.2, 10.4, 9.8, 10.1)
        val drop = Stats.indicator(series("A", noise + 6.0))!!
        assertTrue(drop.arrow == "→" || drop.arrow == "↘")
        assertTrue(drop.z!! < -3)
        assertEquals(-0.4, drop.pct!!, 0.03)
    }

    @Test fun therapyBasis() {
        val d = LocalDate.of(2026, 6, 15)
        val ifx = Therapy("Infliximab", LocalDate.of(2024, 5, 10), LocalDate.of(2026, 7, 1), "")
        val uste = Therapy("Ustekinumab", d, null, "")
        val pred = Therapy("Hydrocortison", LocalDate.of(2024, 2, 5), LocalDate.of(2024, 3, 20), "")
        val dates = (1..30).map { d.minusMonths(it.toLong()) }
        // directly after the switch: maintenance phase on infliximab, at most 18 months before the switch
        val b = Stats.basis(dates, d, listOf(pred, ifx, uste))
        assertEquals(UiText(R.string.stats_basis_previous_phase, "Infliximab"), b.label)
        assertEquals(d.minusMonths(18), b.from)
        // one year later: baseline on ustelizumab without induction
        val later = d.plusMonths(12)
        val b2 = Stats.basis(dates + (1..11).map { d.plusMonths(it.toLong()) }, later, listOf(pred, ifx, uste))
        assertEquals(UiText(R.string.stats_basis_on_therapy, "Ustekinumab"), b2.label)
        assertEquals(d.plusDays(Stats.INDUCTION_DAYS), b2.from)
        // without therapies: fixed months
        assertEquals(UiText(R.string.stats_basis_last_months, Stats.BASELINE_MONTHS), Stats.basis(dates, d, emptyList()).label)
        assertFalse(Stats.isMaintenance(pred))
    }

    @Test fun indicatorVitaminDLike() {
        // lab changes are ignored in the list view: raw values of all labs
        fun p(d: String, v: Double, lo: Double, hi: Double?) = LabPoint(LocalDate.parse(d), v, null, v.toString(), lo, hi, null)
        val pts = listOf(p("2024-03-05", 61.0, 20.0, 100.0), p("2024-10-08", 63.0, 30.0, 60.0),
            p("2025-08-12", 66.0, 30.0, null), p("2025-11-04", 64.0, 30.0, null),
            p("2026-02-03", 38.0, 30.0, null), p("2026-03-10", 29.0, 30.0, null))
        val i = Stats.indicator(LabSeries("D", "25-OH-Vitamin D", null, "ng/mL", listOf("X"), pts))!!
        assertTrue(i.pct!! < -0.4)
        assertEquals("↓", i.arrow)
    }

    @Test fun trendInLastYear() {
        val up = Stats.seriesStats(series("A", (0 until 12).map { 5.0 + it * 0.5 }), emptyList())!!
        assertTrue(up.trend!!.p < 0.01)
        assertTrue(up.trend!!.slopePerYear > 0)
        assertEquals(12, up.trend!!.n)
        assertEquals(up.trend!!.from.plusDays(330), up.trend!!.to)
        assertTrue(up.trend!!.slopeLowPerYear!! <= up.trend!!.slopePerYear)
        assertTrue(up.trend!!.slopeHighPerYear!! >= up.trend!!.slopePerYear)
        assertTrue(up.trend!!.directionStableWithoutOnePoint!!)
    }

    @Test fun senSlopeIntervalAndLeaveOneOutStabilityHandleSparseSeries() {
        val t = (0..5).map { it.toDouble() }
        val x = t.map { 2.0 * it + 1.0 }
        val interval = Stats.theilSenConfidenceInterval(t, x)!!
        assertEquals(2.0, interval.first, 1e-12)
        assertEquals(2.0, interval.second, 1e-12)
        assertTrue(Stats.theilSenDirectionStable(t, x)!!)
        assertNull(Stats.theilSenConfidenceInterval(t.take(4), x.take(4)))
        assertNull(Stats.theilSenDirectionStable(t.take(5), x.take(5)))
    }

    @Test fun repeatedSameDayMeasurementsDoNotInflateTrendSampleCount() {
        val points = (0 until 6).flatMap { index ->
            val date = LocalDate.of(2026, 1, 1).plusMonths(index.toLong())
            listOf(
                LabPoint(date, 10.0 + index, null, "", null, null, null),
                LabPoint(date, 12.0 + index, null, "", null, null, null),
            )
        }
        val trend = Stats.seriesStats(
            LabSeries("A", "A", null, "u", emptyList(), points),
            emptyList(),
        )!!.trend!!
        assertEquals(6, trend.n)
        assertEquals(LocalDate.of(2026, 1, 1), trend.from)
        assertEquals(LocalDate.of(2026, 6, 1), trend.to)
    }

    @Test fun definitionalPairsExcluded() {
        assertFalse(Stats.definitional("Neutrophile absolut", "Leukozyten"))   // part-whole stays
        assertTrue(Stats.definitional("NLR", "Neutrophile absolut"))
        assertTrue(Stats.definitional("PLR", "Thrombozyten"))
        assertTrue(Stats.definitional("PLR", "Lymphozyten absolut"))
        assertTrue(Stats.definitional("LMR", "Lymphozyten absolut"))
        assertTrue(Stats.definitional("Monozyten absolut", "LMR"))
        assertFalse(Stats.definitional("PLR", "Monozyten absolut"))
        assertTrue(Stats.definitional("Neutrophile Anteil", "Neutrophile absolut"))
        assertTrue(Stats.definitional("Kreatinin (molar)", "Kreatinin"))
        assertFalse(Stats.definitional("Transferrinsättigung", "Ferritin"))
        assertFalse(Stats.definitional("Lymphozyten absolut", "Neutrophile absolut"))
        assertTrue(Stats.definitional("MCH", "Hämoglobin"))
        assertTrue(Stats.definitional("Transferrinsättigung", "Eisen"))
        assertFalse(Stats.definitional("CRP", "Albumin"))
        assertFalse(Stats.definitional("Ferritin", "CRP"))
        val a = series("CRP", (0 until 10).map { it.toDouble() })
        val b = series("Albumin", (0 until 10).map { 50.0 - it })
        val c = Stats.correlations(listOf(a, b))
        assertEquals(1, c.size)
        assertEquals(-1.0, c[0].rho, 1e-12)
    }

    @Test fun censoredCountsAsHalf() {
        assertEquals(0.3, Stats.statValue(LabPoint(LocalDate.now(), 0.6, "<", "<0.6", null, null, null))!!, 1e-12)
        assertNull(Stats.statValue(LabPoint(LocalDate.now(), null, null, "neg", null, null, null)))
    }

    @Test fun smallSampleLimitsKeepTheStatedChanceRate() {
        val r = java.util.Random(7)
        fun rate(runs: Int, hit: () -> Boolean) = (0 until runs).count { hit() } / runs.toDouble()
        for (n in listOf(4, 6, 8, 10, 13, 18, 25, 40, 70)) {
            val far = rate(40_000) {
                val x = List(n) { r.nextGaussian() }; val m = Stats.median(x)
                abs(r.nextGaussian() - m) / Stats.madSigma(x, m) >= Stats.farLimit(n)
            }
            assertEquals("baseline n=$n", Stats.FAR_CHANCE, far, 0.003)
        }
        for (n in listOf(6, 7, 9, 12, 18, 25, 40, 70)) {
            val jump = rate(40_000) {
                val x = List(n + 2) { r.nextGaussian() }; val d = x.zipWithNext { a, b -> b - a }
                abs(d.last()) > Stats.rcvFactor(n) * 1.4826 * Stats.median(d.dropLast(1).map { abs(it) })
            }
            assertEquals("jump n=$n", Stats.JUMP_CHANCE, jump, 0.006)
        }
        assertEquals(2.5, Stats.farLimit(100_000), 0.01); assertEquals(1.96, Stats.rcvFactor(100_000), 0.01)
    }

    private fun withLast(vals: List<Double>, v: Double, cmp: String?): LabSeries = series("CRP", vals + v).let { s ->
        s.copy(points = s.points.dropLast(1) + s.points.last().copy(comparator = cmp))
    }

    @Test fun measuringLimitIsNoDistanceFromBaseline() {
        val v = listOf(0.7, 0.9, 0.6, 1.1, 0.8, 0.7)
        assertNull(Stats.seriesStats(withLast(v, 5.0, "<"), emptyList())!!.baseline)
        assertNotNull(Stats.seriesStats(withLast(v, 5.0, null), emptyList())!!.baseline)
        // values rounded up to a coarser limit do not make a trend
        val s = series("CRP", listOf(0.7, 0.9, 0.8, 0.6, 5.0, 5.0, 5.0))
        val coarse = s.copy(points = s.points.mapIndexed { i, p -> if (i > 3) p.copy(comparator = "<") else p })
        assertNull(Stats.seriesStats(coarse, emptyList())!!.trend)
    }

    @Test fun noYearlyTrendFromAWeek() {
        val d = LocalDate.of(2030, 1, 1)
        val pts = listOf(0L to 120.0, 1L to 85.0, 3L to 40.0, 5L to 18.0, 7L to 9.0).map { (k, v) -> LabPoint(d.plusDays(k), v, null, "", null, null, null) }
        val s = LabSeries("CRP", "CRP", null, "mg/L", emptyList(), pts)
        assertNull(Stats.seriesStats(s, emptyList())!!.trend)
        assertNull(Stats.indicator(s)!!.trendP)
    }

    @Test fun relativeTrendNeverFallsBelowMinusHundredPercent() {
        val t = Stats.seriesStats(series("A", listOf(400.0, 200.0, 100.0, 50.0, 25.0, 12.5)), emptyList())!!.trend!!
        assertTrue(t.relPerYear!! > -1.0 && t.relPerYear!! < -0.9)
    }

    @Test fun calprotectinLabChangeAlwaysCounts() {
        val d = LocalDate.of(2030, 1, 1)
        fun s(name: String) = LabSeries(name, name, null, "u", emptyList(), List(10) { i ->
            LabPoint(d.plusDays(i * 30L), if (i < 9) 90.0 + i % 3 * 5 else 300.0, null, "", null, if (i < 9) 50.0 else 160.0, null, if (i < 9) "Labor A" else "Labor B")
        })
        val c = Stats.seriesStats(s("Calprotectin"), emptyList())!!
        assertEquals(1, c.labChanges); assertTrue(c.jump!!.labChange); assertNull(c.baseline); assertNull(c.trend)
        assertNull(Stats.indicator(s("Calprotectin")))
        val other = Stats.seriesStats(s("Ferritin"), emptyList())!!
        assertEquals(0, other.labChanges); assertNotNull(other.baseline)
    }

    @Test fun maintenanceByTradeNameOrChoice() {
        val d = LocalDate.of(2030, 1, 1)
        val brand = Therapy("Humira 40 mg", d.minusYears(1), null, "")
        val dates = (1..8).map { d.minusMonths(it.toLong()) }
        assertEquals(UiText(R.string.stats_basis_on_therapy, brand.name), Stats.basis(dates, d, listOf(brand)).label)
        assertFalse(Stats.isMaintenance(Therapy("Vitaminpräparat", d.minusYears(1), d, "")))
        assertTrue(Stats.isMaintenance(Therapy("Mittel X", d, null, "", longTerm = true)))
        assertFalse(Stats.isMaintenance(brand.copy(longTerm = false)))
    }

    // ---- Iron status ----

    private val day = LocalDate.of(2030, 3, 1)
    private fun one(name: String, unit: String, v: Double, lo: Double?, hi: Double?, date: LocalDate = day) =
        LabSeries(name, name, null, unit, emptyList(), listOf(LabPoint(date, v, null, "", lo, hi, null)))
    private fun iron(ferritin: Double, vararg other: LabSeries, flares: List<Flare> = emptyList()) =
        Stats.ironStatus(LabData(listOf(one("Ferritin", "ug/L", ferritin, 30.0, 400.0)) + other, emptyList(), 0), flares, day.plusDays(60)).single()
    private fun texts(f: Stats.IronFinding) = f.verdict.map { it.res }
    private val crpLow = one("CRP", "mg/L", 2.0, null, 5.0)
    private val crpHigh = one("CRP", "mg/L", 40.0, null, 5.0)

    @Test fun ironNormalCrpDoesNotRuleOutInflammation() {
        val active = iron(60.0, crpLow, one("Calprotectin", "ug/g", 900.0, null, 50.0, day.plusDays(6)))
        assertEquals(true, active.inflamed)
        assertEquals(R.string.stats_verdict_possible, texts(active).first())
        val flare = Flare("f", day.minusDays(5), null, 2, setOf(FlareKind.SYMPTOMATISCH), "", 1)
        assertEquals(true, iron(60.0, crpLow, flares = listOf(flare)).inflamed)
        assertEquals(listOf(R.string.stats_verdict_none_if_inactive), texts(iron(60.0, crpLow)))
        assertEquals(listOf(R.string.stats_verdict_none), texts(iron(60.0, crpLow, one("Calprotectin", "ug/g", 40.0, null, 50.0))))
        assertEquals(listOf(R.string.stats_verdict_none), texts(iron(150.0, crpLow)))
    }

    @Test fun ironStatementsOnHbNeedAnHbValue() {
        val tsat = one("Transferrinsättigung", "%", 12.0, 16.0, 45.0)
        fun hb(v: Double) = one("Hämoglobin", "g/dL", v, 12.0, 16.0)
        assertEquals(listOf(R.string.stats_verdict_chronic, R.string.stats_verdict_hb_missing), texts(iron(150.0, crpHigh, tsat)))
        assertEquals(listOf(R.string.stats_verdict_chronic, R.string.stats_verdict_hb_not_low), texts(iron(150.0, crpHigh, tsat, hb(14.0))))
        assertEquals(listOf(R.string.stats_verdict_chronic), texts(iron(150.0, crpHigh, tsat, hb(10.0))))
        assertEquals(listOf(R.string.stats_verdict_possible, R.string.stats_verdict_hb_not_low), texts(iron(60.0, crpHigh, hb(14.0))))
        assertEquals(listOf(R.string.stats_verdict_mixed), texts(iron(60.0, crpHigh, hb(10.0))))
    }

    @Test fun everySourceHasItsOwnDoi() {
        val refs = Sources.GROUPS.flatMap { it.refs }
        assertEquals(refs.size, refs.map { it.doi }.distinct().size)
        assertEquals(refs.size, refs.map { it.citation }.distinct().size)
        assertTrue(refs.all { it.doi.matches(Regex("10\\.\\d{4,}/\\S+")) })
    }
}
