package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StoolAxisTest {
    private fun stat(d: LocalDate) = PeriodStat(start = d, end = d, totalDays = 1, recordedDays = 1, stoolCount = 1,
        meanBristol = 2.0, sdBristol = null, stoolsPerRecordedDay = 1.0, highPerRecordedDay = 0.0,
        bloodDays = 0, symptomDays = 0, symptoms = emptyMap())

    @Test fun singleDaySitsAtRightEdgeNotCentre() {
        val today = LocalDate.of(2026, 12, 16)
        val ax = StoolXAxis(listOf(stat(today)), StoolPeriod.DAY, today)
        val x = ax.x(0, 0f, 100f)
        assertTrue("x=$x", x > 90f)
    }

    @Test fun olderSingleDaySitsLeftOfNewer() {
        val today = LocalDate.of(2026, 12, 16)
        val ax = StoolXAxis(listOf(stat(today.minusDays(5)), stat(today)), StoolPeriod.DAY, today)
        assertTrue(ax.x(0, 0f, 100f) < ax.x(1, 0f, 100f))
        assertEquals(true, ax.x(1, 0f, 100f) <= 100f)
    }
}
