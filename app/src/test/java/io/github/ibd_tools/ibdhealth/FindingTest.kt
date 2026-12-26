package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/** Blood and mucus count the same, whether ticked on a bowel movement or recorded as a symptom. */
class FindingTest {
    private val zone = ZoneId.systemDefault()
    private fun d(day: Int) = LocalDate.of(2030, 1, day)
    private fun ms(day: Int) = d(day).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
    private fun st(day: Int, blood: Boolean = false, mucus: Boolean = false) = StoolEntry("st$day", ms(day), zone.id, 4, blood, "", 1, mucus = mucus)
    private fun sy(day: Int, c: String, i: Int = 1, del: Boolean = false) = SymptomEntry("sy$day$c", ms(day), zone.id, c, i, "", 1, del)

    @Test fun recognisesOldOwnCategories() {
        assertEquals(listOf(Finding.BLOOD, Finding.BLOOD, Finding.MUCUS, Finding.MUCUS), listOf("Blut", " blood", "SCHLEIM", "Mucus").map(Finding::of))
        assertNull(Finding.of("Blutdruck")); assertNull(Finding.of("Bauchschmerz"))
    }

    @Test fun bothWaysGiveTheSameFigures() {
        // Day 7: only on the bowel movement, day 8: only as a symptom, day 9: both, day 10: deleted
        val stools = listOf(st(7, mucus = true), st(8), st(9, mucus = true), st(10))
        val symptoms = listOf(sy(8, "Schleim", 3), sy(9, "Schleim", 2), sy(10, "Schleim", 3, del = true))
        val w = StoolStats.aggregate(stools, symptoms, StoolPeriod.WEEK, d(13), 6, 1).single()
        assertEquals(3, w.mucusDays); assertEquals(0, w.bloodDays); assertEquals(3, w.symptomDays); assertEquals(emptyMap<String, SymptomAgg>(), w.symptoms)
        val daily = buildDaily(null, stools, symptoms, 6, emptyList(), d(20))
        assertEquals(listOf(100.0, 100.0, 100.0, 0.0), (7..10).map { daily.getValue(TrendMetric.MUCUS).getValue(d(it)) })
        // Not counted a second time as symptom load
        assertEquals(setOf(0.0), daily.getValue(TrendMetric.SYMPTOMS).values.toSet()); assertEquals(emptyMap<LocalDate, Int>(), symptomMax(symptoms))
    }

    @Test fun bloodWithoutBowelMovementLeavesStoolFiguresAlone() {
        val stools = listOf(st(7)); val symptoms = listOf(sy(8, "Blut", 2))
        val w = StoolStats.aggregate(stools, symptoms, StoolPeriod.WEEK, d(13), 6, 1).single()
        assertEquals(1, w.bloodDays); assertEquals(1, w.recordedDays); assertEquals(1, w.stoolCount); assertEquals(1.0, w.stoolsPerRecordedDay!!, 0.0)
        val daily = buildDaily(null, stools, symptoms, 6, emptyList(), d(20))
        assertEquals(100.0, daily.getValue(TrendMetric.BLOOD).getValue(d(8)), 0.0); assertFalse(d(8) in daily.getValue(TrendMetric.STOOLS))
    }

    @Test fun symptomFreeEndsEitherWay() {
        val free = (7..9).map { DayMark("m$it", d(it), DayMark.SYMPTOM_FREE, 1) }
        assertEquals(setOf(d(9)), DayMarks.of(free, listOf(st(7, blood = true), st(9)), listOf(sy(8, "Blut"))).symptomFree)
    }

    @Test fun summaryForVisit() {
        val stools = listOf(st(7, blood = true, mucus = true)); val symptoms = listOf(sy(7, "Blut", 1), sy(8, "Blut", 3), sy(8, "Fieber", 2))
        assertEquals(listOf(DoctorSummary.SymptomRow("Blut", 2, 2.0), DoctorSummary.SymptomRow("Fieber", 1, 2.0), DoctorSummary.SymptomRow("Schleim", 1, null)),
            DoctorSummary.symptoms(symptoms, d(1), d(31), stools))
        assertEquals(2, DoctorSummary.stools(stools, d(1), d(31), symptoms = symptoms).single().bloodDays)
        // A month with blood but no bowel movement recorded is not lost
        val only = DoctorSummary.stools(emptyList(), d(1), d(31), symptoms = symptoms).single()
        assertEquals(2, only.bloodDays); assertNull(only.perDay)
        val w = WeekSummary.week(stools, symptoms, DayMarks.NONE, d(8))
        assertEquals(2, w.bloodDays); assertEquals(2, w.symptomDays); assertEquals(1, w.stoolDays)
    }
}
