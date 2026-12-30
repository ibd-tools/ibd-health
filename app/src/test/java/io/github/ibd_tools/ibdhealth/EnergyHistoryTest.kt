package io.github.ibd_tools.ibdhealth

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.HrvSample
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.healthcalculations.model.SleepStage
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.healthcalculations.preferences.BodyProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Synthetic values only. */
class EnergyHistoryTest {
    private val utc = ZoneId.of("UTC")
    private val d0 = LocalDate.of(2026, 3, 1)
    private val profile = BodyProfile(birthYear = 1990, sex = BiologicalSex.FEMALE)
    private fun at(d: LocalDate, h: Int, m: Int = 0): Instant = d.atTime(h, m).toInstant(java.time.ZoneOffset.UTC)

    private fun raw(n: Int, skip: Int = -1): EnergyRaw {
        val hr = ArrayList<HeartRateSample>(); val sleeps = ArrayList<SleepData>(); val hrv = ArrayList<HrvSample>()
        for (i in 0 until n) {
            val d = d0.plusDays(i.toLong())
            if (i == skip) { hr += HeartRateSample(at(d, 12), 70, "x"); continue }
            for (m in 0 until 1440 step 5) hr += HeartRateSample(at(d, m / 60, m % 60), if (m < 420) 52L else 65L + (i * 7 + m / 60 * 5) % 50, "x")
            val up = 4 + i % 4   // nights of different length, so that the days differ
            sleeps += SleepData("s$i", at(d, 0), at(d, up), up * 3_600_000L, "x", stages = listOf(SleepStage(at(d, 0), at(d, up), SleepStage.STAGE_LIGHT)))
            for (h in 0..6) hrv += HrvSample(at(d, h, 30), 40.0 + (i * 13) % 25, "x", "h$i-$h")
        }
        return EnergyRaw(hr, sleeps, hrv, emptyList())
    }

    @Test fun `same numbers as the view of a single day`() = runBlocking {
        val r = raw(20); val now = at(d0.plusDays(30), 0)
        val rhr = (0L..19L).map { DayVal(d0.plusDays(it), 55.0 + it % 4) }
        val days = (4L..19L).map { d0.plusDays(it) }
        val got = energyDays(r, days, utc, now, profile, rhr, emptyList())
        for (d in days) {
            val t = bodyEnergyForDay(r, d, utc, now, profile, rhr)
            assertEquals(EnergyDay(d, t.points.minOf { it.score }, t.points.maxOf { it.score }, t.charged, t.drained), got[d])
        }
        assertTrue(got.values.map { it!!.max }.distinct().size > 1)
    }

    @Test fun `a day with little data is left out`() = runBlocking {
        val got = energyDays(raw(10, skip = 6), listOf(d0.plusDays(5), d0.plusDays(6)), utc, at(d0.plusDays(30), 0), profile, emptyList(), emptyList())
        assertEquals(d0.plusDays(5), got[d0.plusDays(5)]!!.date)
        assertNull(got[d0.plusDays(6)])
    }

    @Test fun `the first day after a gap is left out`() = runBlocking {
        val got = energyDays(raw(3), listOf(d0, d0.plusDays(1)), utc, at(d0.plusDays(30), 0), profile, emptyList(), emptyList())
        assertNull(got[d0])
        assertEquals(d0.plusDays(1), got[d0.plusDays(1)]!!.date)
    }

    @Test fun `only days that depend on a change are calculated again`() {
        val hr = (0L..9L).map { DayVal(d0.plusDays(it), 60.0) }
        val a = energySignatures(BodyData(hrMean = hr), emptyList(), profile, utc)
        val b = energySignatures(BodyData(hrMean = hr.map { if (it.date == d0.plusDays(4)) it.copy(v = 61.0) else it }), emptyList(), profile, utc)
        assertEquals((4L..7L).map { d0.plusDays(it) }.toSet(), a.keys.filter { a[it] != b[it] }.toSet())
        val c = energySignatures(BodyData(hrMean = hr), emptyList(), profile.copy(birthYear = 1980), utc)
        for (d in a.keys) assertNotEquals(a[d], c[d])
    }

    @Test fun `blocks run from the newest day back`() {
        val due = (0L..40L).map { d0.plusDays(it) }.toSet()
        val first = nextEnergyBlock(due, 28)
        assertEquals(d0.plusDays(13), first.first()); assertEquals(d0.plusDays(40), first.last())
        assertEquals(13, nextEnergyBlock(due - first.toSet(), 28).size)
        assertTrue(nextEnergyBlock(emptySet(), 28).isEmpty())
    }

    @Test fun `file keeps days with and without a result`() {
        val m = mapOf(d0 to StoredEnergyDay(-5, EnergyDay(d0, 12, 88, 60, 71)), d0.plusDays(1) to StoredEnergyDay(7, null))
        assertEquals(m, EnergyHistory.fromJson(EnergyHistory.toJson(m)))
        assertNull(EnergyHistory.fromJson("broken"))
    }

    @Test fun `bands for all three series, only by week and month and never outside the scale`() {
        val monday = LocalDate.of(2026, 3, 2)
        val days = listOf(100, 90, 95).mapIndexed { i, m -> EnergyDay(monday.plusDays(i.toLong()), if (i == 0) 9 else 0, m, 50, 120 + 10 * i) }
        assertTrue(energyBands(days, Gran.DAY).all { it.isEmpty() })
        val (max, min, used) = energyBands(days, Gran.WEEK).map { it.single() }
        assertEquals(95.0, max.mean, 1e-9); assertEquals(5.0, max.sd, 1e-9); assertEquals(90.0, max.lo, 1e-9); assertEquals(100.0, max.hi, 1e-9)
        assertEquals(3.0, min.mean, 1e-9); assertEquals(0.0, min.lo, 1e-9); assertTrue(min.hi > 8)
        assertEquals(140.0, used.hi, 1e-9)
        assertEquals(1, energyBands(days, Gran.MONTH)[2].size)
        assertTrue(energyBands(days.take(1), Gran.WEEK).all { it.isEmpty() })
    }
}
