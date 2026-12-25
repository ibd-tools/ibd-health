package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.HrvSample
import tech.mmarca.healthcalculations.model.SleepData
import tech.mmarca.healthcalculations.model.SleepStage
import tech.mmarca.healthcalculations.preferences.BodyProfile
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Synthetic values only. */
class BodyEnergyAdaptTest {
    private val utc = ZoneId.of("UTC")
    private fun at(s: String) = Instant.parse(s)
    private fun night(start: String, end: String) = SleepData(
        id = start, startTime = at(start), endTime = at(end),
        durationMs = at(end).toEpochMilli() - at(start).toEpochMilli(), source = "x",
        stages = listOf(SleepStage(at(start), at(end), SleepStage.STAGE_LIGHT)),
    )

    @Test fun morningHrvFillsNightWithoutReadings() {
        val n = night("2026-03-09T23:00:00Z", "2026-03-10T07:00:00Z")
        val morning = HrvSample(at("2026-03-10T07:30:00Z"), 55.0, "polar", "m1")
        val out = withMorningHrv(listOf(n), emptyList(), listOf(morning))
        assertEquals(1, out.size)   // only the inserted sample, the morning list itself is not HC HRV
        val added = out.first { it.id.endsWith("#n") }
        assertEquals(55.0, added.rmssdMs, 1e-9)
        assertTrue(added.time.isBefore(n.endTime) && added.time.isAfter(n.startTime))
    }

    @Test fun daytimeHealthConnectReadingsAreNotUsedAsFallback() {
        val n = night("2026-03-09T23:00:00Z", "2026-03-10T07:00:00Z")
        val daytime = HrvSample(at("2026-03-10T07:30:00Z"), 30.0, "watch", "d1")
        assertEquals(1, withMorningHrv(listOf(n), listOf(daytime), emptyList()).size)
    }

    @Test fun morningSamplesKeepOnlyMorningType() {
        val st = HrvStats(50.0, 3.9, 60.0, 60.0, 1.0, 300, 290, 300.0)
        val m = HrvRecord(1_000_000L, "UTC", 0, st, HrvType.MORGEN)
        val s = HrvRecord(2_000_000L, "UTC", 0, st, HrvType.SPOT)
        assertEquals(1, morningSamples(listOf(m, s)).size)
    }

    @Test fun nocturnalReadingsAreNotReplaced() {
        val n = night("2026-03-09T23:00:00Z", "2026-03-10T07:00:00Z")
        val inNight = HrvSample(at("2026-03-10T03:00:00Z"), 40.0, "watch", "n1")
        val morning = HrvSample(at("2026-03-10T07:30:00Z"), 55.0, "polar", "m1")
        assertEquals(listOf("n1"), withMorningHrv(listOf(n), listOf(inNight), listOf(morning)).map { it.id })
    }

    @Test fun chainCarriesScoreAcrossDays() {
        val day = LocalDate.of(2026, 3, 10)
        val hr = (0 until 24 * 12 * 4).map { i ->
            HeartRateSample(at("2026-03-07T00:00:00Z").plusSeconds(i * 300L), 62, "x")
        }
        val raw = EnergyRaw(hr, listOf(night("2026-03-09T23:00:00Z", "2026-03-10T07:00:00Z")), emptyList(), emptyList())
        val t = bodyEnergyForDay(raw, day, utc, at("2026-03-11T00:00:00Z"), BodyProfile(birthYear = 1990), emptyList())
        assertEquals(day, t.date)
        assertTrue(t.points.size == 288)
        // Higher after the night than before the night
        val before = t.points.first { it.time == at("2026-03-10T00:00:00Z") }.score
        val after = t.points.first { it.time == at("2026-03-10T07:05:00Z") }.score
        assertTrue(after >= before)
    }
}
