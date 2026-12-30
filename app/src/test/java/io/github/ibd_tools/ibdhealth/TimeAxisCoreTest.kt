package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeAxisCoreTest {
    private val domain = TimeWindow(1000.0, 2000.0)

    @Test fun clampKeepsWindowInsideDomain() {
        val w = TimeAxis.clampWindow(TimeWindow(900.0, 1100.0), domain, 7.0)
        assertEquals(1000.0, w.from, 1e-9); assertEquals(1200.0, w.to, 1e-9)
        val w2 = TimeAxis.clampWindow(TimeWindow(1900.0, 2100.0), domain, 7.0)
        assertEquals(1800.0, w2.from, 1e-9); assertEquals(2000.0, w2.to, 1e-9)
    }

    @Test fun clampEnforcesMinAndMaxSpan() {
        assertEquals(7.0, TimeAxis.clampWindow(TimeWindow(1100.0, 1101.0), domain, 7.0).span, 1e-9)
        assertEquals(300.0, TimeAxis.clampWindow(TimeWindow(1000.0, 2000.0), domain, 7.0, 300.0).span, 1e-9)
        // domain shorter than minSpan
        val small = TimeWindow(10.0, 15.0)
        val w = TimeAxis.clampWindow(TimeWindow(10.0, 12.0), small, 30.0)
        assertEquals(5.0, w.span, 1e-9); assertEquals(10.0, w.from, 1e-9)
    }

    @Test fun panMovesByFractionAndStopsAtEdges() {
        val w = TimeWindow(1100.0, 1200.0)
        val p = TimeAxis.pan(w, 0.5, domain)
        assertEquals(1150.0, p.from, 1e-9); assertEquals(100.0, p.span, 1e-9)
        val left = TimeAxis.pan(w, -10.0, domain)
        assertEquals(1000.0, left.from, 1e-9); assertEquals(100.0, left.span, 1e-9)
        val right = TimeAxis.pan(w, 100.0, domain)
        assertEquals(2000.0, right.to, 1e-9); assertEquals(100.0, right.span, 1e-9)
    }

    @Test fun zoomAboutKeepsCenterFixed() {
        val w = TimeWindow(1400.0, 1600.0)
        for (c in listOf(0.0, 0.25, 0.5, 0.8, 1.0)) {
            val anchor = w.from + c * w.span
            val z = TimeAxis.zoomAbout(w, c, 2.0, domain, 7.0)
            assertEquals(100.0, z.span, 1e-9)
            assertEquals(anchor, z.from + c * z.span, 1e-9)
            val o = TimeAxis.zoomAbout(w, c, 0.5, domain, 7.0)
            assertEquals(400.0, o.span, 1e-9)
            assertEquals(anchor, o.from + c * o.span, 1e-9)
        }
    }

    @Test fun zoomRespectsLimits() {
        val w = TimeWindow(1400.0, 1600.0)
        assertEquals(7.0, TimeAxis.zoomAbout(w, 0.5, 1000.0, domain, 7.0).span, 1e-9)
        val out = TimeAxis.zoomAbout(w, 0.5, 0.0001, domain, 7.0)
        assertEquals(domain, out)
        assertEquals(250.0, TimeAxis.zoomAbout(w, 0.5, 0.1, domain, 7.0, 250.0).span, 1e-9)
        // at the edge: stays inside the domain
        val edge = TimeAxis.zoomAbout(TimeWindow(1000.0, 1200.0), 0.0, 0.5, domain, 7.0)
        assertEquals(1000.0, edge.from, 1e-9); assertEquals(400.0, edge.span, 1e-9)
    }

    @Test fun pixelMappingRoundTrips() {
        val w = TimeWindow(100.0, 200.0)
        assertEquals(50f, TimeAxis.toPx(100.0, w, 50f, 400f), 1e-3f)
        assertEquals(450f, TimeAxis.toPx(200.0, w, 50f, 400f), 1e-3f)
        assertEquals(150.0, TimeAxis.fromPx(250f, w, 50f, 400f), 1e-6)
        assertEquals(137.0, TimeAxis.fromPx(TimeAxis.toPx(137.0, w, 50f, 400f), w, 50f, 400f), 1e-3)
    }

    @Test fun dateTicksAreMonotonicWithinWindowAndBounded() {
        val start = LocalDate.of(2024, 1, 3).toEpochDay().toDouble()
        for (span in listOf(5.0, 14.0, 30.0, 49.0, 90.0, 200.0, 365.0, 800.0, 2000.0, 8000.0)) {
            for (target in listOf(3, 6, 8)) {
                val w = TimeWindow(start + 0.37, start + 0.37 + span)
                val t = TimeAxis.dateTicks(w, target)
                assertTrue("span=$span target=$target n=${t.size}", t.size <= target + 1)
                assertTrue(t.isNotEmpty() || span < 3)
                for (i in t.indices) {
                    assertTrue(t[i].x in w.from..w.to)
                    assertTrue(t[i].label.isNotEmpty())
                    if (i > 0) assertTrue(t[i].x > t[i - 1].x)
                }
            }
        }
    }

    @Test fun dateTicksKindsAndLabels() {
        val from = LocalDate.of(2024, 1, 1).toEpochDay().toDouble()
        // weeks: Mondays
        val weekly = TimeAxis.dateTicks(TimeWindow(from, from + 40), 8)
        assertTrue(weekly.all { LocalDate.ofEpochDay(it.x.toLong()).dayOfWeek == java.time.DayOfWeek.MONDAY })
        // 14 days: Mondays 14 apart
        val fortnight = TimeAxis.dateTicks(TimeWindow(from, from + 80), 6)
        assertTrue(fortnight.zipWithNext().all { (a, b) -> b.x - a.x == 14.0 })
        // years
        val years = TimeAxis.dateTicks(TimeWindow(from, from + 365 * 4), 6)
        assertEquals(listOf("2024", "2025", "2026", "2027"), years.map { it.label })
        assertTrue(years.all { it.major })
        // months: first of each month
        val months = TimeAxis.dateTicks(TimeWindow(from + 3, from + 150), 6)
        assertTrue(months.all { LocalDate.ofEpochDay(it.x.toLong()).dayOfMonth == 1 })
        // days: "d.M."
        val days = TimeAxis.dateTicks(TimeWindow(from, from + 4), 6)
        assertEquals("1.1.", days.first().label)
        assertTrue(days.first().major)
    }

    @Test fun dateTicksDegenerateInputs() {
        assertTrue(TimeAxis.dateTicks(TimeWindow(5.0, 5.0), 5).isEmpty())
        assertTrue(TimeAxis.dateTicks(TimeWindow(0.0, 10.0), 0).isEmpty())
    }

    @Test fun niceTicksAndLabels() {
        val (t, step) = TimeAxis.niceTicks(0.0, 10.0, 5)
        assertEquals(2.0, step, 1e-9)
        assertEquals(listOf(0.0, 2.0, 4.0, 6.0, 8.0, 10.0), t)
        assertEquals("0.5", TimeAxis.tickLabel(0.5, 0.5))
        assertEquals("4", TimeAxis.tickLabel(4.0, 2.0))
        val (one, s1) = TimeAxis.niceTicks(3.0, 3.0, 5)
        assertEquals(listOf(3.0), one); assertEquals(1.0, s1, 1e-9)
    }

    @Test fun splitAtGapsDoesNotBridgeMissingDays() {
        val pts = listOf(1.0, 2.0, 3.0, 5.0, 6.0, 9.0).map { TimePt(it, it * 10) }
        val s = TimeAxis.splitAtGaps(pts, 1.0)
        assertEquals(listOf(listOf(1.0, 2.0, 3.0), listOf(5.0, 6.0), listOf(9.0)), s.map { seg -> seg.map { it.x } })
        // no points invented, all original values preserved
        assertEquals(pts, s.flatten())
        // a larger tolerance joins segments
        assertEquals(2, TimeAxis.splitAtGaps(pts, 2.0).size)
        assertEquals(1, TimeAxis.splitAtGaps(pts, 3.0).size)
        assertTrue(TimeAxis.splitAtGaps(emptyList(), 1.0).isEmpty())
    }

    @Test fun splitAtGapsSortsAndBreaksOnNaN() {
        val pts = listOf(TimePt(3.0, 1.0), TimePt(1.0, 1.0), TimePt(2.0, Double.NaN), TimePt(4.0, 1.0))
        val s = TimeAxis.splitAtGaps(pts, 1.0)
        assertEquals(listOf(listOf(1.0), listOf(3.0, 4.0)), s.map { seg -> seg.map { it.x } })
    }

    @Test fun segmentsMatchSplit() {
        assertEquals(listOf(0..2, 3..4, 5..5), TimeAxis.segments(listOf(1.0, 2.0, 3.0, 5.0, 6.0, 9.0), 1.0))
        assertTrue(TimeAxis.segments(emptyList(), 1.0).isEmpty())
    }

    @Test fun movingAverageIsTrailingOverRecordedDaysOnly() {
        // days 1,2,3 and 10 (gap 4..9): 7-day window = (x-7, x]
        val pts = listOf(TimePt(1.0, 10.0), TimePt(2.0, 20.0), TimePt(3.0, 30.0), TimePt(10.0, 100.0))
        val ma = TimeAxis.movingAverage(pts, 7.0)
        assertEquals(4, ma.size)
        assertEquals(10.0, ma[0].y, 1e-9)
        assertEquals(15.0, ma[1].y, 1e-9)
        assertEquals(20.0, ma[2].y, 1e-9)
        // day 10: days 1,2,3 are outside (3 <= 10-7) -> only its own value, the gap does not count as 0
        assertEquals(100.0, ma[3].y, 1e-9)
        assertEquals(pts.map { it.x }, ma.map { it.x })
    }

    @Test fun movingAverageWindowBoundary() {
        val pts = (1..8).map { TimePt(it.toDouble(), it.toDouble()) }
        val ma = TimeAxis.movingAverage(pts, 7.0)
        // day 8: window (1, 8] = days 2..8, mean 5
        assertEquals(5.0, ma.last().y, 1e-9)
        assertEquals(1.0, TimeAxis.movingAverage(listOf(TimePt(1.0, 1.0), TimePt(2.0, 5.0)), 0.0).first().y, 1e-9)
    }

    @Test fun visibleRangePadsAndHandlesEmptyAndDegenerate() {
        val pts = listOf(TimePt(1.0, 10.0), TimePt(5.0, 20.0), TimePt(50.0, 1000.0))
        val r = TimeAxis.visibleRange(pts, TimeWindow(0.0, 10.0), marginDays = 0.0)!!
        assertEquals(10.0 - 0.8, r.first, 1e-9); assertEquals(20.0 + 0.8, r.second, 1e-9)
        assertNull(TimeAxis.visibleRange(pts, TimeWindow(20.0, 30.0), marginDays = 0.0))
        val flat = TimeAxis.visibleRange(listOf(TimePt(1.0, 0.0)), TimeWindow(0.0, 2.0))!!
        assertTrue(flat.first < 0 + 1e-9 && flat.second > 0)
        assertTrue(flat.second > flat.first)
        // non-negative values: the lower bound does not drop below 0
        val nn = TimeAxis.yRangeFor(listOf(0.1, 10.0))!!
        assertEquals(0.0, nn.first, 1e-9)
        val neg = TimeAxis.yRangeFor(listOf(-5.0, 10.0))!!
        assertTrue(neg.first < -5.0)
        assertNotNull(TimeAxis.nearestX(listOf(1.0, 4.0), 3.0)); assertEquals(4.0, TimeAxis.nearestX(listOf(1.0, 4.0), 3.0)!!, 0.0)
    }

    @Test fun logAxisHasRoundValues() {
        fun ticks(lo: Double, hi: Double, smallest: Double = 0.0) = TimeAxis.logTicks(kotlin.math.ln(lo), kotlin.math.ln(hi), 4, smallest).map { Math.round(kotlin.math.exp(it) * 1000) / 1000.0 }
        assertEquals(listOf(30.0, 100.0, 300.0), ticks(20.0, 900.0))
        assertEquals(listOf(50.0, 100.0, 200.0), ticks(40.0, 300.0))
        assertEquals(listOf(1.0, 10.0, 100.0, 1000.0), ticks(0.8, 2000.0))
        assertTrue(ticks(41.0, 47.0).size >= 2)                       // narrow range: evenly spaced
        assertTrue(ticks(0.2, 900.0, smallest = 1.0).all { it >= 1 })   // never a label that would read 0
    }
}
