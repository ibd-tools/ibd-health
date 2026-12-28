package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

class TrendChangesTest {
    private val start = LocalDate.of(2025, 1, 6)

    private fun spec(values: List<Double>, stepDays: Long = 7, floor: Double = 0.5) = TrackSpec(
        id = "test",
        label = "Test",
        unit = "u",
        decimals = 1,
        lab = false,
        log = false,
        daily = values.mapIndexed { index, value -> start.plusDays(index * stepDays) to value }.toMap(),
        samples = emptyList(),
        baseline = null,
        minRecent = 1,
        custom = false,
        changeFloor = floor,
    )

    /** [values] rise steadily: one gradual change over nearly the whole time, no sudden one. */
    private fun assertGradual(values: List<Double>) {
        val c = detectTrendChanges(spec(values))
        assertEquals("$c", ChangePattern.GRADUAL, c.single().pattern)
        assertEquals("$c", values.last() - values.first(), c.single().delta, 0.25 * (values.last() - values.first()))
    }

    @Test fun gradualLinearTrendIsNotReportedAsLevelShift() {
        val values = (0 until 28).map { 10.0 + it * 0.4 + listOf(0.0, 0.1, -0.1, 0.0)[it % 4] }
        assertGradual(values)
    }

    @Test fun smoothCurvedTrendIsNotReportedAsAnAbruptShift() {
        val values = (0 until 36).map { 10.0 + it * 0.15 + it * it * 0.004 + listOf(0.0, 0.1, -0.1, 0.0)[it % 4] }
        assertGradual(values)
    }

    @Test fun aShareOfDaysNeverChangesByMoreThanAllDays() {
        val ramps = (4..30).map { n -> List(8) { 0.0 } + List(n) { 100.0 * (it + 1) / (n + 1) } + List(8) { 100.0 } }
        val found = ramps.flatMap { r ->
            val s = spec(r)
            detectTrendChanges(TrackSpec("BLOOD", "", "", 0, false, false, s.daily, emptyList(), null, 1, false, 5.0, unitRes = R.string.trends_core_unit_percent_days))
        }
        assertTrue(found.isNotEmpty())
        assertTrue("${found.map { it.delta }}", found.all { abs(it.delta) <= 100.0 })
    }

    @Test fun persistentShiftIsDetectedAfterSustainedNewLevel() {
        val values = List(12) { 10.0 } + List(12) { 15.0 }
        val changes = detectTrendChanges(spec(values))
        assertEquals("Unexpected candidates: $changes", 1, changes.size)
        val change = changes.single()
        assertEquals(ChangePattern.PERSISTENT_SHIFT, change.pattern)
        assertEquals(start.plusWeeks(12), change.from)
        assertEquals(start.plusWeeks(23), change.to)
        assertEquals(5.0, change.delta, 1e-12)
    }

    @Test fun singleOutliersAndShortPeaksAreNotReported() {
        assertTrue(detectTrendChanges(spec(List(10) { 10.0 } + 25.0 + List(10) { 10.0 })).isEmpty())
        for (weeks in 2..3) {
            val changes = detectTrendChanges(spec(List(12) { 10.0 } + List(weeks) { 16.0 } + List(12) { 10.0 }))
            assertTrue("$weeks weeks: $changes", changes.isEmpty())
        }
        // Two peaks of one week each within a month are no lasting change either
        val twice = detectTrendChanges(spec(List(12) { 10.0 } + listOf(16.0, 16.0, 10.0, 10.0, 16.0) + List(12) { 10.0 }))
        assertTrue("$twice", twice.all { it.to.toEpochDay() - it.from.toEpochDay() >= 21 })
    }

    @Test fun temporaryExcursionIsDistinguishedFromPersistentShift() {
        val values = List(10) { 10.0 } + List(4) { 16.0 } + List(10) { 10.0 }
        val changes = detectTrendChanges(spec(values))
        assertEquals("Unexpected candidates: $changes", 1, changes.size)
        val change = changes.single()
        assertEquals(ChangePattern.TEMPORARY_EXCURSION, change.pattern)
        assertEquals(start.plusWeeks(10), change.from)
        assertEquals(start.plusWeeks(13), change.to)
        assertEquals(6.0, change.delta, 1e-12)
    }

    @Test fun sparseMonthlySamplesCanSupportAChangePoint() {
        val values = List(4) { 10.0 } + List(4) { 16.0 }
        val change = detectTrendChanges(spec(values, stepDays = 30)).single()
        assertEquals(ChangePattern.PERSISTENT_SHIFT, change.pattern)
        assertEquals(weekOf(start.plusDays(120)), change.from)
    }

    @Test fun modelReportsFixedAndCustomBodyAndLabTracks() {
        val bodyValues = List(24) { index -> if (index < 12) 60.0 else 70.0 }
        val bodyDays = bodyValues.mapIndexed { index, value -> DayVal(start.plusWeeks(index.toLong()), value) }
        val labs = (0 until 8).map { index ->
            LabSample(start.plusDays(index * 30L), if (index < 4) 10.0 else 20.0, false)
        }
        val model = buildModel(
            body = BodyData(rhr = bodyDays, hrMean = bodyDays),
            stools = emptyList(),
            symptoms = emptyList(),
            threshold = 6,
            calpro = labs,
            crp = emptyList(),
            otherLabs = emptyList(),
            morning = emptyList(),
            therapies = emptyList(),
            today = start.plusWeeks(24),
            customs = listOf(
                CustomDef("body", "hr_mean", "Herzfrequenz Ø", "bpm"),
                CustomDef("lab", "custom", "Custom lab", "u", log = true),
            ),
            labOf = { if (it == "custom") "u" to labs else null },
        )
        val ids = model.changes.map { it.trackId }.toSet()
        assertTrue(ids.contains("RHR"))
        assertTrue(ids.contains("c:body:hr_mean"))
        assertTrue(ids.contains("CALPRO"))
        assertTrue(ids.contains("c:lab:custom"))
    }

    @Test fun moderateNoiseAndNoisyDriftDoNotTriggerIsolatedFalsePositives() {
        val noise = listOf(0.8, -0.9, 0.7, -0.6, 0.5, -0.8, 0.9, -0.7, 0.6, -0.5, 0.8, -0.9, 0.4, -0.6, 0.7, -0.8, 0.6, -0.5, 0.9, -0.7)
        val noisyFlat = noise.map { 10.0 + it }
        assertTrue("Unexpected candidates on noisy flat series: ${detectTrendChanges(spec(noisyFlat, floor = 0.5))}",
            detectTrendChanges(spec(noisyFlat, floor = 0.5)).isEmpty())

        val noisyDrift = noise.mapIndexed { i, n -> 10.0 + 0.35 * i + n * 0.6 }
        assertGradual(noisyDrift)
    }

    @Test fun outlierDoesNotDisturbThePersistentShift() {
        val values = List(8) { 10.0 } + 18.0 + List(8) { 10.0 } + List(12) { 15.0 }
        val changes = detectTrendChanges(spec(values, floor = 0.5))
        val change = changes.single()
        assertEquals(ChangePattern.PERSISTENT_SHIFT, change.pattern)
        assertEquals(start.plusWeeks(17), change.from)
        assertEquals(5.0, change.delta, 1e-12)
    }

    @Test fun censoredLabObservationsAreExcludedFromChangeDetection() {
        val samples = (0 until 12).map { i ->
            LabSample(start.plusWeeks(i.toLong()), 10.0, false)
        } + LabSample(start.plusWeeks(12), 5.0, false, censored = true) +
            (13 until 20).map { i -> LabSample(start.plusWeeks(i.toLong()), 10.0, false) }
        val labSpec = TrackSpec(
            id = "lab", label = "Lab", unit = "u", decimals = 1, lab = true, log = true,
            daily = emptyMap(), samples = samples, baseline = null, minRecent = 1, custom = false, changeFloor = 0.3,
        )
        assertTrue(detectTrendChanges(labSpec).isEmpty())
    }

    @Test fun recentTrendChangesFiltersOutStalePatterns() {
        val today = LocalDate.of(2026, 12, 20)
        val oldTemp = TrendChange("SLEEP", "Schlaf", "h/Nacht", false, ChangePattern.TEMPORARY_EXCURSION, today.minusMonths(14), today.minusMonths(12), -1.5)
        val recentTemp = TrendChange("SLEEP", "Schlaf", "h/Nacht", false, ChangePattern.TEMPORARY_EXCURSION, today.minusDays(80), today.minusDays(30), -1.2)
        val oldShift = TrendChange("HRV", "HRV", "ms", false, ChangePattern.PERSISTENT_SHIFT, today.minusDays(250), today, -10.0)
        val recentShift = TrendChange("HRV", "HRV", "ms", false, ChangePattern.PERSISTENT_SHIFT, today.minusDays(60), today, -10.0)
        val kept = recentTrendChanges(listOf(oldTemp, recentTemp, oldShift, recentShift), today)
        assertEquals(listOf(recentTemp, recentShift), kept)
    }

    @Test fun singleLongNightIsNoChange() {
        val nights = (0 until 21).map { i ->
            val factor = if (i == 10) 2.5 else 1.0
            SleepNight(
                date = start.plusWeeks(i.toLong()),
                totalMin = 420.0 * factor,
                deepMin = 90.0 * factor,
                lightMin = 220.0 * factor,
                remMin = 90.0 * factor,
                awakeMin = 20.0 * factor,
            )
        }
        val model = buildModel(
            body = BodyData(sleep = nights),
            stools = emptyList(),
            symptoms = emptyList(),
            threshold = 6,
            calpro = emptyList(),
            crp = emptyList(),
            otherLabs = emptyList(),
            morning = emptyList(),
            therapies = emptyList(),
            today = start.plusWeeks(21),
            customs = listOf(
                CustomDef("body", "sleep_deep", "Tiefschlaf", "h"),
                CustomDef("body", "sleep_light", "Leichtschlaf", "h"),
                CustomDef("body", "sleep_rem", "REM-Schlaf", "h"),
                CustomDef("body", "sleep_awake", "Wachzeit im Schlaf", "h"),
            ),
        )
        assertTrue("${model.changes}", model.changes.isEmpty())
    }

    @Test fun multiStepStaircaseDetectsBothPersistentShifts() {
        val rng = Random(42L)
        val values = (0 until 78).map { i ->
            val base = when {
                i < 26 -> 10.0
                i < 52 -> 14.0
                else -> 18.0
            }
            base + rng.nextGaussian() * 0.5
        }
        val shifts = detectTrendChanges(spec(values)).filter { it.pattern == ChangePattern.PERSISTENT_SHIFT }
        assertEquals("Expected 2 staircase shifts, got: $shifts", 2, shifts.size)
        val week0 = ChronoUnit.DAYS.between(start, shifts[0].from) / 7
        val week1 = ChronoUnit.DAYS.between(start, shifts[1].from) / 7
        assertTrue("First shift week $week0 out of range", abs(week0 - 26) <= 4)
        assertTrue("Second shift week $week1 out of range", abs(week1 - 52) <= 4)
        assertTrue("Unexpected first shift delta: ${shifts[0].delta}", shifts[0].delta in 2.5..5.5)
        assertTrue("Unexpected second shift delta: ${shifts[1].delta}", shifts[1].delta in 2.5..5.5)
    }

    @Test fun strongAnnualSeasonalityDoesNotTriggerFalsePersistentShift() {
        val jitter = listOf(0.15, -0.20, 0.10, -0.05)
        val values = (0 until 104).map { i ->
            10.0 + 2.0 * sin(2.0 * PI * i / 52.0) + jitter[i % jitter.size]
        }
        val changes = detectTrendChanges(spec(values))
        assertTrue("Unexpected persistent shifts: $changes", changes.none { it.pattern == ChangePattern.PERSISTENT_SHIFT })
        assertTrue("Expected no changes on pure seasonal series, got: $changes", changes.isEmpty())
    }

    @Test fun strongAnnualSeasonalityStillDetectsRealPersistentShift() {
        val jitter = listOf(0.4, -0.4, 0.3, -0.3)
        val values = (0 until 104).map { i ->
            10.0 + 2.0 * sin(2.0 * PI * i / 52.0) + (if (i >= 52) 5.0 else 0.0) + jitter[i % jitter.size]
        }
        val shifts = detectTrendChanges(spec(values)).filter { it.pattern == ChangePattern.PERSISTENT_SHIFT }
        assertEquals("Expected 1 persistent shift, got: $shifts", 1, shifts.size)
        val shift = shifts.single()
        val week = ChronoUnit.DAYS.between(start, shift.from) / 7
        assertTrue("Shift week $week out of range", abs(week - 52) <= 4)
        assertTrue("Expected positive shift delta > 3.0, got ${shift.delta}", shift.delta > 3.0)
    }

    @Test fun strongAr1AutocorrelationKeepsFalseShiftRateLow() {
        val rng = Random(2026L)
        val rho = 0.7
        val epsStd = sqrt(1.0 - rho * rho)
        var falseShiftTrials = 0
        repeat(50) {
            val values = DoubleArray(52)
            values[0] = rng.nextGaussian()
            for (i in 1 until 52) {
                values[i] = rho * values[i - 1] + rng.nextGaussian() * epsStd
            }
            val changes = detectTrendChanges(spec(values.toList(), floor = 1.0))
            if (changes.any { it.pattern == ChangePattern.PERSISTENT_SHIFT }) {
                falseShiftTrials++
            }
        }
        assertTrue("Too many false AR(1) shift trials: $falseShiftTrials / 50", falseShiftTrials <= 3)
    }

    @Test fun sparseIrregularMultiYearSeriesDoesNotFalseTriggerSeasonality() {
        val values = (0 until 80).map { i -> if (i < 40) 10.0 else 16.0 }
        val changes = detectTrendChanges(spec(values, stepDays = 20, floor = 0.5))
        assertEquals("Expected single shift, got: $changes", 1, changes.size)
        val shift = changes.single()
        assertEquals(ChangePattern.PERSISTENT_SHIFT, shift.pattern)
        assertEquals(weekOf(start.plusDays(40L * 20L)), shift.from)
        assertEquals(6.0, shift.delta, 1e-12)
    }

    /** One year of daily values with SD 3 and autocorrelation 0.5, higher by [add] from day [from] until [to]. */
    private fun year(rng: Random, add: Double, from: Int, to: Int = 364): TrackSpec {
        var e = rng.nextGaussian()
        val v = (0 until 364).map { d -> e = 0.5 * e + sqrt(0.75) * rng.nextGaussian(); 60 + 3 * e + if (d in from until to) add else 0.0 }
        return spec(v, stepDays = 1, floor = 1.5)
    }

    @Test fun clearChangesAreFoundAndStableSeriesStaySilent() {
        val rng = Random(7L); val n = 200
        fun share(add: Double, from: Int, to: Int = 364, p: ChangePattern? = null) =
            (0 until n).count { detectTrendChanges(year(rng, add, from, to)).any { p == null || it.pattern == p } }.toDouble() / n
        val none = share(0.0, 0); val half = share(4.5, 182, p = ChangePattern.PERSISTENT_SHIFT); val quarter = share(4.5, 273); val past = share(6.0, 140, 196, ChangePattern.TEMPORARY_EXCURSION)
        val all = "none $none, half a year $half, quarter $quarter, eight weeks in the past $past"
        assertTrue(all, none <= 0.04); assertTrue(all, half >= 0.85); assertTrue(all, quarter >= 0.8); assertTrue(all, past >= 0.7)
    }

    @Test fun fiveYearWeeklySeriesCompletesQuickly() {
        val rng = Random(12345L)
        val noiseOnly = (0 until 260).map { rng.nextGaussian() }
        val staircase = (0 until 260).map { i ->
            val base = when {
                i < 86 -> 10.0
                i < 173 -> 15.0
                else -> 20.0
            }
            base + rng.nextGaussian() * 0.5
        }
        val t0 = System.nanoTime()
        val noiseChanges = detectTrendChanges(spec(noiseOnly, floor = 1.0))
        val staircaseChanges = detectTrendChanges(spec(staircase, floor = 0.5))
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000.0
        assertTrue("260-week series took too long: ${elapsedMs} ms", elapsedMs < 10000.0)
        assertTrue(noiseChanges.size <= 260)
        val shifts = staircaseChanges.filter { it.pattern == ChangePattern.PERSISTENT_SHIFT }
        assertEquals("Expected 2 shifts in 260-week staircase, got: $shifts", 2, shifts.size)
    }
}
