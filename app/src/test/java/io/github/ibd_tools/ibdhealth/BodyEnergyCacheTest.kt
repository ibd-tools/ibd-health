package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import tech.mmarca.healthcalculations.model.ActivityProgressPoint
import tech.mmarca.healthcalculations.model.HeartRateSample
import tech.mmarca.healthcalculations.model.HrvSample
import tech.mmarca.healthcalculations.model.SleepData
import java.time.Instant
import java.time.LocalDate

class BodyEnergyCacheTest {
    private val t0 = Instant.parse("2026-03-10T06:00:00Z")
    private val t1 = Instant.parse("2026-03-10T07:00:00Z")

    @Test
    fun shouldCacheEnergyRawReturnsFalseForEmptyOrHrvActivityOnly() {
        assertFalse(shouldCacheEnergyRaw(EnergyRaw(emptyList(), emptyList(), emptyList(), emptyList())))
        assertFalse(
            shouldCacheEnergyRaw(
                EnergyRaw(
                    hr = emptyList(),
                    sleeps = emptyList(),
                    hrv = listOf(HrvSample(t0, 48.0, "watch", "h1")),
                    activity = listOf(ActivityProgressPoint(t1, 1200L, null, null)),
                ),
            ),
        )
    }

    @Test
    fun shouldCacheEnergyRawReturnsTrueWhenHrOrSleepPresent() {
        assertTrue(
            shouldCacheEnergyRaw(
                EnergyRaw(
                    hr = listOf(HeartRateSample(t0, 64, "watch")),
                    sleeps = emptyList(),
                    hrv = emptyList(),
                    activity = emptyList(),
                ),
            ),
        )
        assertTrue(
            shouldCacheEnergyRaw(
                EnergyRaw(
                    hr = emptyList(),
                    sleeps = listOf(SleepData(id = "s1", startTime = t0, endTime = t1, durationMs = 3_600_000L, source = "watch", stages = emptyList())),
                    hrv = emptyList(),
                    activity = emptyList(),
                ),
            ),
        )
    }

    @Test
    fun isEnergyRawFreshChecksTtlAndClockSkewForToday() {
        val today = LocalDate.of(2026, 3, 10)
        val ttl = 5 * 60_000L
        val cachedAt = 1_000_000L

        assertTrue(isEnergyRawFresh(cachedAt, cachedAt, today, today, ttl))
        assertTrue(isEnergyRawFresh(cachedAt, cachedAt + ttl - 1, today, today, ttl))
        assertFalse(isEnergyRawFresh(cachedAt, cachedAt + ttl, today, today, ttl))
        assertFalse(isEnergyRawFresh(cachedAt, cachedAt + ttl + 10_000L, today, today, ttl))
        assertFalse(isEnergyRawFresh(cachedAt, cachedAt - 1L, today, today, ttl))
    }

    @Test
    fun isEnergyRawFreshAlwaysTrueForPastDates() {
        val today = LocalDate.of(2026, 3, 10)
        val yesterday = today.minusDays(1)
        val ttl = 5 * 60_000L
        val cachedAt = 1_000_000L

        assertTrue(isEnergyRawFresh(cachedAt, cachedAt + 10 * ttl, yesterday, today, ttl))
        assertTrue(isEnergyRawFresh(cachedAt, cachedAt - 5_000L, yesterday, today, ttl))
    }
}
