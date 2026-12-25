package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Synthetic values only. */
class TrendsCoreTest {
    private val end = LocalDate.of(2026, 6, 15)
    private fun day(k: Int) = end.minusDays(k.toLong())

    /** 10/11 alternating on days 119…7 before [end], then [last] in the last 7 days. */
    private fun series(last: Double, base: (Int) -> Double = { 10.0 + it % 2 }): Map<LocalDate, Double> {
        val m = HashMap<LocalDate, Double>()
        for (k in 119 downTo 7) m[day(k)] = base(k)
        for (k in 6 downTo 0) m[day(k)] = last
        return m
    }

    @Test fun robustBaselineMedianMad() {
        val b = robustBaseline(listOf(10.0, 11.0, 12.0, 10.0, 11.0, 12.0, 10.0, 11.0, 12.0, 10.0), 0.1)!!
        assertEquals(11.0, b.median, 1e-9)
        assertEquals(1.4826, b.sigma, 1e-9)
        assertEquals(10.0, robustBaseline(listOf(0.0, 0.0, 0.0), 10.0)!!.sigma, 1e-9)
        assertNull(robustBaseline(emptyList(), 1.0))
    }

    @Test fun phasesMergeAndDays() {
        val s = listOf(
            LabSample(LocalDate.of(2026, 3, 10), 500.0, true),
            LabSample(LocalDate.of(2026, 3, 20), 400.0, true),
            LabSample(LocalDate.of(2026, 4, 5), 30.0, false),
            LabSample(LocalDate.of(2026, 1, 5), 20.0, false),
        )
        val p = inflammationPhases(s)
        assertEquals(1, p.size)
        assertEquals(LocalDate.of(2026, 3, 10), p[0].first)
        assertEquals(LocalDate.of(2026, 4, 5), p[0].second)
        val d = inflammationDays(s)
        assertTrue(LocalDate.of(2026, 3, 1) in d)      // 14 days before, snapped to the start of the week
        assertTrue(LocalDate.of(2026, 4, 5) in d)      // until the end of the week of the all-clear (Sunday)
        assertFalse(LocalDate.of(2026, 1, 5) in d)
        assertFalse(LocalDate.of(2026, 4, 6) in d)
    }

    @Test fun inflammationWithoutFollowUpLasts28Days() {
        val p = inflammationPhases(listOf(LabSample(LocalDate.of(2026, 3, 10), 500.0, true)))
        assertEquals(LocalDate.of(2026, 4, 7), p.single().second)
    }

    @Test fun inflammationDoesNotSpanLongGapsBetweenLabResults() {
        val p = inflammationPhases(listOf(
            LabSample(LocalDate.of(2023, 1, 1), 500.0, true),
            LabSample(LocalDate.of(2026, 1, 1), 30.0, false),
        ))
        assertEquals(LocalDate.of(2023, 1, 29), p.single().second)
    }

    @Test fun currentStatusUnfavourableDirection() {
        val s = currentStatus(TrendMetric.RHR, series(30.0), end, emptySet())!!
        assertTrue(s.z > 5)
        assertEquals(s.z, s.unfav, 1e-9)
        assertEquals(7, s.nRecent)
        assertNotNull(s.deltaPct)
        // HRV: low is unfavourable
        val h = currentStatus(TrendMetric.HRV, series(-30.0), end, emptySet())!!
        assertTrue(h.z < -5)
        assertEquals(-h.z, h.unfav, 1e-9)
        // favourable = negative deviation
        assertTrue(currentStatus(TrendMetric.RHR, series(-30.0), end, emptySet())!!.unfav < 0)
    }

    @Test fun currentStatusNeedsDataAndHonoursExclusion() {
        val few = series(30.0).filterKeys { it.isBefore(day(6)) || it == day(0) }
        assertNull(currentStatus(TrendMetric.RHR, few, end, emptySet()))      // only 1 day in the window
        assertNull(currentStatus(TrendMetric.RHR, series(30.0).filterKeys { it.isAfter(day(15)) }, end, emptySet()))
        val spiky = series(10.5) { k -> if (k in 40..60) 100.0 else 10.0 + k % 2 }
        val with = currentStatus(TrendMetric.RHR, spiky, end, emptySet())!!
        val excl = (40..66).map { day(it) }.toSet()
        val without = currentStatus(TrendMetric.RHR, spiky, end, excl)!!
        assertTrue(without.baseline.median < with.baseline.median + 1e-9)
        assertTrue(without.baseline.median < 11.0)
    }

    @Test fun resolutionBoundaries() {
        assertEquals(Res.DAY, resolutionFor(30.0))
        assertEquals(Res.DAY, resolutionFor(92.0))
        assertEquals(Res.WEEK, resolutionFor(93.0))
        assertEquals(Res.WEEK, resolutionFor(366.0))
        assertEquals(Res.MONTH, resolutionFor(367.0))
    }

    @Test fun resampleSkipsMissingDays() {
        val mon = LocalDate.of(2026, 1, 5)
        val d = mapOf(mon to 10.0, mon.plusDays(1) to 20.0, mon.plusDays(8) to 40.0)
        val w = resample(d, mon, mon.plusDays(10), Res.WEEK)
        assertEquals(2, w.size)
        assertEquals(15.0, w[0].mean, 1e-9)
        assertEquals(2, w[0].n)
        assertEquals(40.0, w[1].mean, 1e-9)
        val m = resample(d, mon, mon.plusDays(10), Res.MONTH)
        assertEquals(1, m.size)
        assertEquals(70.0 / 3, m[0].mean, 1e-9)
    }

    @Test fun rollingMeanUsesDaysWithData() {
        val a = LocalDate.of(2026, 1, 5)
        val r = rollingMean(mapOf(a to 10.0, a.plusDays(1) to 20.0, a.plusDays(20) to 5.0), a, a.plusDays(21))
        assertEquals(10.0, r.first { it.first == a }.second, 1e-9)
        assertEquals(15.0, r.first { it.first == a.plusDays(1) }.second, 1e-9)
        assertEquals(15.0, r.first { it.first == a.plusDays(6) }.second, 1e-9)   // window: day 0..6
        assertTrue(r.none { it.first == a.plusDays(10) })                         // nothing in the window
        assertEquals(5.0, r.first { it.first == a.plusDays(21) }.second, 1e-9)
        val dayTrack = buildTrack(TrendMetric.HRV_MORNING, mapOf(a to 10.0, a.plusDays(1) to 20.0), a, a.plusDays(2), null, false)
        assertEquals(Res.DAY, dayTrack.res)
        assertTrue(dayTrack.sdBand.isNotEmpty())
        assertEquals(15.0 - kotlin.math.sqrt(50.0), dayTrack.sdBand.first().lo, 1e-9)
        assertEquals(15.0 + kotlin.math.sqrt(50.0), dayTrack.sdBand.first().hi, 1e-9)
    }

    @Test fun trackResolutionAndZMode() {
        val d = series(12.0)
        val b = Baseline(10.5, 2.0, 30)
        val dayTrack = buildTrack(TrendMetric.RHR, d, day(60), end, b, false)
        assertEquals(Res.DAY, dayTrack.res)
        assertTrue(dayTrack.dots.isNotEmpty())
        assertEquals(8.5, dayTrack.band!!.first, 1e-9)
        assertEquals(12.5, dayTrack.band!!.second, 1e-9)
        val weekTrack = buildTrack(TrendMetric.RHR, d, day(119), end, b, false)
        assertEquals(Res.WEEK, weekTrack.res)
        assertTrue(weekTrack.line.isNotEmpty())
        val z = buildTrack(TrendMetric.RHR, d, day(60), end, b, true)
        assertEquals(-1.0, z.band!!.first, 1e-9)
        assertTrue(z.yMin >= -4.1 && z.yMax <= 4.1)
        assertEquals((12.0 - 10.5) / 2.0, z.line.last().y, 1e-9)
    }

    @Test fun labTrackIsLogAndKeepsOnlyMeasurementDays() {
        val s = listOf(LabSample(day(30), 100.0, true, refHigh = 50.0), LabSample(day(100), 20.0, false, refHigh = 50.0))
        val t = buildLabTrack(s, day(60), end, null, false)
        assertEquals(1, t.dots.size)
        assertEquals(kotlin.math.ln(100.0), t.dots[0].y, 1e-9)
        assertEquals(kotlin.math.ln(50.0), t.ref!!, 1e-9)
        assertTrue(t.lab)
    }

    @Test fun labTrackShowsLatestKnownReferenceRangeInPlotScale() {
        val older = LabSample(day(30), 5.0, false, refHigh = 8.0, low = true, refLow = 2.0)
        val newerWithoutRange = LabSample(day(80), 4.0, false)
        val t = buildLabTrack(listOf(newerWithoutRange, older), day(20), end, null, false)
        assertEquals(kotlin.math.ln(2.0), t.refLow!!, 1e-9)
        assertEquals(kotlin.math.ln(8.0), t.ref!!, 1e-9)
        assertTrue(t.yMin < t.refLow && t.yMax > t.ref!!)

        val z = buildLabTrack(listOf(older), day(20), end, Baseline(kotlin.math.ln(4.0), 2.0, 10), true)
        assertEquals((kotlin.math.ln(2.0) - kotlin.math.ln(4.0)) / 2.0, z.refLow!!, 1e-9)
        assertEquals((kotlin.math.ln(8.0) - kotlin.math.ln(4.0)) / 2.0, z.ref!!, 1e-9)
    }

    @Test fun transformViewZoomPanClamp() {
        val latest = 1000.0
        val (e, s) = transformView(1000.0, 100.0, 0.5, 0.0, 2.0, latest)
        assertEquals(50.0, s, 1e-9)
        assertEquals(975.0, e, 1e-9)   // center (950) stays the center
        // moving the content right by 10 % of the span = looking earlier
        val (e2, _) = transformView(900.0, 100.0, 0.5, 0.1, 1.0, latest)
        assertEquals(890.0, e2, 1e-9)
        // not beyond "today"
        assertEquals(latest, transformView(990.0, 100.0, 0.5, -0.5, 1.0, latest).first, 1e-9)
        // span is limited
        assertEquals(14.0, transformView(1000.0, 20.0, 0.5, 0.0, 100.0, latest).second, 1e-9)
        assertEquals(1500.0, transformView(1000.0, 1400.0, 0.5, 0.0, 0.1, latest).second, 1e-9)
    }

    @Test fun axisTicksByZoom() {
        val a = LocalDate.of(2026, 3, 4)   // Wednesday
        val w = axisTicks(a, a.plusDays(30))
        assertTrue(w.all { it.dayOfWeek == java.time.DayOfWeek.MONDAY })
        assertEquals(LocalDate.of(2026, 3, 9), w.first())
        val m = axisTicks(a, a.plusDays(100))
        assertTrue(m.all { it.dayOfMonth == 1 })
        assertEquals(LocalDate.of(2026, 4, 1), m.first())
        val q = axisTicks(a, a.plusDays(500))
        assertTrue(q.all { it.dayOfMonth == 1 && (it.monthValue - 1) % 3 == 0 })
        val y = axisTicks(a, a.plusDays(1500))
        assertTrue(y.all { it.dayOfYear == 1 })
    }

    @Test fun eventWindowShowsSpikeBeforeMeasurement() {
        val d = series(10.5).toMutableMap()
        for (k in 0..6) d[day(k)] = 40.0                // rise in the week of the measurement
        val lines = eventWindows(TrendMetric.RHR, d, listOf(LabSample(end, 300.0, true)), emptySet())
        val l = lines.single()
        assertTrue(l.high)
        assertTrue(l.values.getValue(0) > 5)
        assertTrue(l.values.getValue(-3) < 2)
        assertTrue(l.values.keys.all { it in -7..0 })
        val mean = eventMeans(lines, true)
        assertEquals(1, mean.getValue(0).second)
        assertTrue(eventMeans(lines, false).isEmpty())
        // no wearable data before the measurement: no line
        assertTrue(eventWindows(TrendMetric.RHR, emptyMap(), listOf(LabSample(end, 300.0, true)), emptySet()).isEmpty())
    }

    @Test fun buildDailyFromSources() {
        val zone = java.time.ZoneId.systemDefault()
        val mon = LocalDate.of(2026, 1, 5)
        fun stool(d: LocalDate, hour: Int, b: Int, blood: Boolean = false) = StoolEntry(
            id = "$d$hour", time = d.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli(), zoneId = zone.id,
            bristol = b, blood = blood, note = "", modified = 1L)
        val e = listOf(stool(mon, 8, 4), stool(mon, 18, 7, true), stool(mon.plusDays(1), 8, 4))
        val sym = listOf(SymptomEntry("s", mon.plusDays(3).atTime(9, 0).atZone(zone).toInstant().toEpochMilli(), zone.id, "Bauchschmerz", 2, "", 1L))
        fun hrv(d: LocalDate, v: Double, t: HrvType) = HrvRecord(d.atTime(7, 0).atZone(zone).toInstant().toEpochMilli(), zone.id, 0,
            HrvStats(v, kotlin.math.ln(v), v * 1.2, 60.0, 1.0, 300, 290, 300.0), t)
        val m = buildDaily(null, e, sym, 6, listOf(hrv(mon, 40.0, HrvType.MORGEN), hrv(mon.plusDays(1), 5.0, HrvType.SPOT)))
        assertEquals(2.0, m.getValue(TrendMetric.STOOLS).getValue(mon), 1e-9)
        assertEquals(50.0, m.getValue(TrendMetric.HIGH_SHARE).getValue(mon), 1e-9)
        assertEquals(5.5, m.getValue(TrendMetric.BRISTOL).getValue(mon), 1e-9)
        assertEquals(100.0, m.getValue(TrendMetric.BLOOD).getValue(mon), 1e-9)
        assertEquals(0.0, m.getValue(TrendMetric.BLOOD).getValue(mon.plusDays(1)), 1e-9)
        assertEquals(0.0, m.getValue(TrendMetric.SYMPTOMS).getValue(mon), 1e-9)   // recorded day without a symptom
        assertEquals(2.0, m.getValue(TrendMetric.SYMPTOMS).getValue(mon.plusDays(3)), 1e-9)
        assertEquals(1, m.getValue(TrendMetric.HRV_MORNING).size)                  // spot does not count
        assertEquals(40.0, m.getValue(TrendMetric.HRV_MORNING).getValue(mon), 1e-9)
        assertEquals(48.0, m.getValue(TrendMetric.SDNN_MORNING).getValue(mon), 1e-9)
        assertFalse(m.containsKey(TrendMetric.RHR))
    }

    @Test fun modelEndToEnd() {
        val d = series(30.0)
        val body = BodyData(rhr = d.map { DayVal(it.key, it.value) })
        val calpro = listOf(LabSample(day(10), 300.0, true, 50.0), LabSample(day(200), 20.0, false, 50.0))
        val m = buildModel(body, emptyList(), emptyList(), 6, calpro, emptyList(), emptyList(), emptyList(), emptyList(), end)
        assertTrue(TrendMetric.RHR in m.metrics && TrendMetric.CALPRO in m.metrics)
        assertTrue(m.signals.any { it.id == "rhr" })
        assertTrue(m.signals.any { it.id == "calpro" })
        assertEquals(1, m.phases.size)
        assertEquals(TrendMetric.CALPRO, m.labStatuses.single().metric)
        assertNotNull(m.baselines[TrendMetric.RHR])
    }

    @Test fun robustZWeekly() {
        val mon = LocalDate.of(2026, 1, 5)
        fun wk(i: Int) = mon.plusWeeks(i.toLong())
        val data = (0..9).associate { wk(it) to (10.0 + (it % 3)) } + (wk(10) to 20.0)
        val c = robustZ(data, emptySet(), 90, 5, 0.1).getValue(wk(10))
        assertEquals(11.0, c.median, 1e-9)
        assertEquals(9.0 / 1.4826, c.z, 1e-6)
        assertTrue(robustZ((0..3).associate { wk(it) to 1.0 } + (wk(4) to 5.0), emptySet(), 90, 5, 0.1).isEmpty())
        val spiky = (0..9).associate { wk(it) to if (it in 5..7) 100.0 else 10.0 } + (wk(10) to 10.0)
        val without = robustZ(spiky, setOf(wk(5), wk(6), wk(7)), 90, 5, 0.1).getValue(wk(10))
        assertEquals(10.0, without.median, 1e-9)
        assertEquals(7, without.nBase)
        // lab values on ln scale
        val lab = (0..4).associate { wk(it) to 100.0 } + (wk(5) to 1000.0)
        assertEquals(kotlin.math.ln(10.0) / 0.3, robustZ(lab, emptySet(), 365, 3, 0.3, log = true).getValue(wk(5)).z, 1e-6)
    }

    @Test fun weeklyMeansNeedMinDays() {
        val mon = LocalDate.of(2026, 1, 5)
        val d = mapOf(mon to 1.0, mon.plusDays(1) to 2.0, mon.plusDays(2) to 3.0, mon.plusDays(5) to 6.0, mon.plusWeeks(1) to 9.0)
        val m = weeklyMeans(d, 3)
        assertEquals(1, m.size)
        assertEquals(3.0, m.getValue(mon), 1e-9)
    }

    @Test fun weeklyCellsOnlyInMeasurementWeekForLabs() {
        val weeks = weekAxis(end, SHOW_WEEKS)
        assertEquals(SHOW_WEEKS, weeks.size)
        assertEquals(weekOf(end), weeks.last())
        val labs = mapOf(TrendMetric.CALPRO to (0..4).map { LabSample(day(400 - it * 30), 100.0, false) } + LabSample(day(2), 1000.0, true))
        val cells = weeklyCells(series(30.0).let { mapOf(TrendMetric.RHR to it) }, labs, emptySet(), weeks)
        assertTrue(cells.getValue(TrendMetric.RHR).getValue(weekOf(day(1))).z > 3)
        val c = cells.getValue(TrendMetric.CALPRO)
        assertEquals(1, c.size)
        assertTrue(c.containsKey(weekOf(day(2))))
    }

    @Test fun trackOrderAndHidden() {
        val av = listOf("RHR", "HRV", "STEPS")
        assertEquals(av, orderTracks(emptyList(), emptySet(), av))
        assertEquals(listOf("STEPS", "RHR"), orderTracks(listOf("STEPS", "XYZ", "RHR"), setOf("HRV"), av))
        assertEquals(listOf("B", "A", "C"), moveItem(listOf("A", "B", "C"), 1, -1))
        assertEquals(listOf("A", "B", "C"), moveItem(listOf("A", "B", "C"), 0, -1))
    }

    @Test fun flareDaysAndFlareEvents() {
        val f = Flare("f1", day(10), null, 2, setOf(FlareKind.LABOR), "", 1L)
        val days = flareDays(listOf(f), end)
        assertTrue(day(10) in days && day(0) in days && day(59) in days && day(60) !in days)   // 49 days of lead time
        // baseline excludes the flare period: wearable values during the flare do not distort it
        val spiky = series(10.5) { k -> if (k in 10..20) 100.0 else 10.0 + k % 2 }
        val m = buildModel(BodyData(rhr = spiky.map { DayVal(it.key, it.value) }), emptyList(), emptyList(), 6,
            emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), end, flares = listOf(f))
        assertEquals(listOf(f), m.flares)
        val l = m.flareEvents.getValue(TrendMetric.RHR).single()
        assertTrue(l.values.keys.all { it in -7..2 })
        assertTrue(l.values.containsKey(-3))
    }

    @Test fun baselineNeedsSixFullWeeksAndFallsBack() {
        val short = series(10.5).filterKeys { it.isAfter(day(40)) }            // only ~4 baseline weeks
        assertNull(baselineAt(TrendMetric.RHR, short, day(7), emptySet()))
        val b = baselineAt(TrendMetric.RHR, series(10.5), day(7), emptySet())!!
        assertEquals(13, b.n)
        // long inflammation phase: the last 90 days are excluded, falls back to older weeks
        val long = (0..300).associate { day(it) to 10.0 + it % 2 }
        val excl = (7..100).map { day(it) }.toSet()
        assertNull(baselineAt(TrendMetric.RHR, long.filterKeys { it.isAfter(day(130)) }, day(7), excl))
        assertNotNull(baselineAt(TrendMetric.RHR, long, day(7), excl))
    }

    @Test fun weekBlocksAreNonOverlappingAndWeighted() {
        val d = (0..13).associate { day(it) to if (it < 7) 10.0 else 20.0 }
        assertEquals(listOf(10.0, 20.0), weekBlocks(d, day(0), emptySet(), 3, blocks = 2))
        val w = (0..6).associate { day(it) to if (it == 0) 100.0 else 0.0 }
        val wt = mapOf(day(0) to 3.0) + (1..6).associate { day(it) to 1.0 }
        assertEquals(100.0 / 3, weekBlocks(w, day(0), emptySet(), 3, wt).single(), 1e-9)   // 300 / 9
        assertEquals(100.0 / 7, weekBlocks(w, day(0), emptySet(), 3).single(), 1e-9)
    }

    @Test fun todayIsDroppedForCumulativeMetrics() {
        val zone = java.time.ZoneId.systemDefault()
        val e = listOf(1, 2).map { StoolEntry("i$it", end.atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), zone.id, 4, false, "", 1L) } +
            StoolEntry("y", day(1).atTime(8, 0).atZone(zone).toInstant().toEpochMilli(), zone.id, 4, false, "", 1L)
        val body = BodyData(steps = listOf(DayVal(day(1), 5000.0), DayVal(end, 300.0)), rhr = listOf(DayVal(end, 60.0)))
        val m = buildDaily(body, e, emptyList(), 6, emptyList(), end)
        assertFalse(m.getValue(TrendMetric.STEPS).containsKey(end))
        assertFalse(m.getValue(TrendMetric.STOOLS).containsKey(end))
        assertTrue(m.getValue(TrendMetric.RHR).containsKey(end))
        assertTrue(m.getValue(TrendMetric.HIGH_SHARE).containsKey(end))
    }

    @Test fun emptyZoneDoesNotBreakMorningHrv() {
        val r = HrvRecord(day(1).atTime(7, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(), "", 0,
            HrvStats(40.0, kotlin.math.ln(40.0), 48.0, 60.0, 1.0, 300, 290, 300.0), HrvType.MORGEN)
        assertEquals(1, buildDaily(null, emptyList(), emptyList(), 6, listOf(r), end).getValue(TrendMetric.HRV_MORNING).size)
    }

    @Test fun gapsBreakLinesAndPartialWeeksAreDots() {
        val pts = listOf(Pt(0.0, 1.0), Pt(1.0, 2.0), Pt(10.0, 3.0))
        val g = withGaps(pts, 1.5)
        assertEquals(4, g.size)
        assertTrue(g[2].y.isNaN())
        // gap in the daily series: a NaN separator in the line
        val d = (0..9).associate { day(60 - it) to 10.0 } + (0..9).associate { day(20 - it) to 10.0 }
        val t = buildTrack(TrendMetric.RHR, d, day(60), end, null, false)
        assertTrue(t.line.any { it.y.isNaN() })
        // weekly resolution: a week with only 1 day of data is not in the line, but shown as a dot
        val sparse = (0..120).associate { day(it) to 10.0 }.filterKeys { it.dayOfWeek != java.time.DayOfWeek.MONDAY || it.isBefore(day(8)) } -
            (0..30).map { day(it) }.filter { it.dayOfWeek != java.time.DayOfWeek.MONDAY }.toSet()
        val w = buildTrack(TrendMetric.RHR, sparse, day(119), end, null, false)
        assertEquals(Res.WEEK, w.res)
        assertTrue(w.dots.isNotEmpty())
    }

    @Test fun rollingMeanMinN() {
        val a = LocalDate.of(2026, 1, 5)
        val r = rollingMean(mapOf(a to 10.0, a.plusDays(1) to 20.0), a, a.plusDays(3), 7, 2)
        assertEquals(listOf(a.plusDays(1), a.plusDays(2), a.plusDays(3)), r.map { it.first })
    }

    @Test fun panIsLimitedToEarliestData() {
        val (e, s) = transformView(100.0, 50.0, 0.5, 0.9, 1.0, 1000.0, earliest = 60.0)
        assertEquals(50.0, s, 1e-9)
        assertEquals(110.0, e, 1e-9)   // from = earliest
    }

    @Test fun eventMeansPerOffset() {
        val l = listOf(EventLine(day(5), true, mapOf(0 to 2.0, -1 to 1.0)), EventLine(day(50), true, mapOf(0 to 4.0)))
        val m = eventMeans(l, true)
        assertEquals(3.0, m.getValue(0).first, 1e-9)
        assertEquals(2, m.getValue(0).second)
        assertEquals(1, m.getValue(-1).second)
    }

    @Test fun calproGroupsFollowConfiguredThreshold() {
        val cal = listOf(LabSample(day(150), 60.0, false), LabSample(day(140), 40.0, true), LabSample(day(10), 30.0, false))   // lab flag is ignored
        val long = (0..300).associate { day(it) to 10.0 + it % 2 }
        val body = BodyData(rhr = long.map { DayVal(it.key, it.value) })
        val m = buildModel(body, emptyList(), emptyList(), 6, cal, emptyList(), emptyList(), emptyList(), emptyList(), end)
        val g = m.events.getValue(TrendMetric.RHR).associate { it.date to it.high }
        assertEquals(true, g[day(150)])
        assertEquals(false, g[day(140)])
    }

    @Test fun normalCrpDoesNotEndCalprotectinPhase() {
        val d = LocalDate.of(2030, 3, 4)
        val calpro = listOf(LabSample(d, 800.0, true)); val crp = listOf(LabSample(d, 2.0, false), LabSample(d.plusDays(7), 1.0, false))
        assertEquals(d to d.plusDays(28), inflammationPhases(calpro, crp).single())
        assertTrue(d.plusDays(28) in inflammationDays(calpro, crp))
    }
}
