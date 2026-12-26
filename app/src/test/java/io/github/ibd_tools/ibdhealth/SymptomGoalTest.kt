package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class SymptomGoalTest {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.of(2030, 1, 20)
    private fun ms(back: Int) = today.minusDays(back.toLong()).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
    private var n = 0
    private fun st(back: Int, b: Int = 4, blood: Boolean = false, x: StoolExtras = StoolExtras()) = StoolEntry("a${n++}", ms(back), zone.id, b, blood, "", 1, extras = x)
    private fun sy(back: Int, c: String = "Bauchschmerz", i: Int = 1) = SymptomEntry("b${n++}", ms(back), zone.id, c, i, "", 1)

    @Test fun meansOverRecordedDaysWithoutToday() {
        // Today and the eighth day back do not count
        val stools = listOf(st(0, 7), st(1, 6), st(1, 7), st(2), st(3, 5), st(7, 6), st(8, 7, true))
        val symptoms = listOf(sy(0, i = 3), sy(1, i = 1), sy(1, i = 3), sy(4, "Fieber", 2), sy(8, i = 3))
        val f = SymptomGoal.of(stools, symptoms, DayMarks(noStool = setOf(today.minusDays(5))), today)
        assertEquals(3.0 / 5, f.pain!!, 1e-9)              // strongest per day, over days 1, 2, 3, 4, 7
        assertEquals(3.0 / 5, f.loosePerDay!!, 1e-9)       // Bristol 6 and 7 only, over days 1, 2, 3, 5, 7
        assertEquals(5.0 / 5, f.stoolsPerDay!!, 1e-9); assertEquals(0, f.bloodDays)
    }

    @Test fun tooFewDaysGiveNoFigureButBloodIsShown() {
        val few = listOf(st(1), st(2), st(3))
        assertEquals(SymptomGoal.Figures(null, null, null, null), SymptomGoal.of(few, emptyList(), DayMarks.NONE, today))
        assertEquals(1, SymptomGoal.of(few, listOf(sy(2, "Blut")), DayMarks.NONE, today).bloodDays)
    }

    @Test fun tickedAdditionsStartWithTheFirstTick() {
        val stools = listOf(st(6), st(5, x = StoolExtras(night = true)), st(4), st(3, x = StoolExtras(night = true)))
        val d = buildDaily(null, stools, emptyList(), 6, emptyList(), today)
        assertEquals(listOf(100.0, 0.0, 100.0), d.getValue(TrendMetric.NIGHT).values.toList())
        assertFalse(TrendMetric.URGENT in d); assertFalse(TrendMetric.LATE in d)
    }

    @Test fun strongestSymptomNotTheSumAndWeeklyWeight() {
        val body = BodyData(weight = (0..12).map { DayVal(today.minusDays(7L * it), 70.0) })
        val d = buildDaily(body, emptyList(), listOf(sy(2, i = 2), sy(2, "Fieber", 1), sy(2, "Übelkeit", 2)), 6, emptyList(), today)
        assertEquals(2.0, d.getValue(TrendMetric.SYMPTOMS).values.single(), 0.0)
        val w = d.getValue(TrendMetric.WEIGHT)
        assertEquals(70.0, currentStatus(TrendMetric.WEIGHT, w, today, emptySet())!!.recent, 0.0)
        // One value a week still gives a line in the long view
        assertEquals(13, buildTrack(TrendMetric.WEIGHT, w, today.minusDays(200), today, null, false).line.count { !it.y.isNaN() })
        assertNull(buildDaily(BodyData(), emptyList(), emptyList(), 6, emptyList(), today)[TrendMetric.WEIGHT])
    }
}
