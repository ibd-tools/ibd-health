package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Synthetic values only. */
class TrendsSignalsTest {
    private val today = LocalDate.of(2026, 6, 15)
    private fun day(k: Int) = today.minusDays(k.toLong())
    private val cfg = SignalConfig()
    private fun sig(
        daily: Map<TrendMetric, Map<LocalDate, Double>> = emptyMap(), labs: Map<TrendMetric, List<LabSample>> = emptyMap(),
        other: List<FlagLab> = emptyList(), sym: Map<LocalDate, Int> = emptyMap(), c: SignalConfig = cfg,
    ) = computeSignals(daily, labs, other, sym, emptySet(), today, c)

    private fun series(last: Double, base: (Int) -> Double = { 10.0 + it % 2 }): Map<LocalDate, Double> {
        val m = HashMap<LocalDate, Double>()
        for (k in 180 downTo 29) m[day(k)] = base(k)
        for (k in 28 downTo 0) m[day(k)] = last   // four full weeks
        return m
    }

    @Test fun calprotectinThresholdsAndFreshness() {
        val ok = sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 40.0, false))))
        assertTrue(ok.isEmpty())
        val mid = sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 120.0, true)))).single()
        assertFalse(mid.strong)
        assertTrue("120" in mid.text.args)
        assertTrue(sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 200.0, true)))).single().strong)
        assertTrue(sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(120), 200.0, true)))).single().weak)   // too old for an alert, only a reminder
        assertEquals(1, sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 60.0, true))), c = cfg.copy(calproHigh = 40.0)).size)
        assertTrue(sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 60.0, true))), c = cfg.copy(calproHigh = 80.0)).isEmpty())
    }

    @Test fun crpAboveReferenceOrDoubling() {
        val high = sig(labs = mapOf(TrendMetric.CRP to listOf(LabSample(day(5), 12.0, true)))).single()
        assertEquals(R.string.trends_signals_crp_above, high.text.res)
        val rise = sig(labs = mapOf(TrendMetric.CRP to listOf(LabSample(day(60), 2.5, false), LabSample(day(5), 6.0, false)))).single()
        assertEquals(R.string.trends_signals_crp_rise, rise.text.res)
        assertTrue(sig(labs = mapOf(TrendMetric.CRP to listOf(LabSample(day(60), 1.0, false), LabSample(day(5), 1.9, false)))).isEmpty())
        // doubling within the normal range (0.5 → 1.0 mg/l) is not a signal
        assertTrue(sig(labs = mapOf(TrendMetric.CRP to listOf(LabSample(day(60), 0.5, false), LabSample(day(5), 1.0, false)))).isEmpty())
        // previous value too old or censored
        assertTrue(sig(labs = mapOf(TrendMetric.CRP to listOf(LabSample(day(260), 2.5, false), LabSample(day(5), 6.0, false)))).isEmpty())
        assertTrue(sig(labs = mapOf(TrendMetric.CRP to listOf(LabSample(day(60), 2.5, false, censored = true), LabSample(day(5), 6.0, false)))).isEmpty())
    }

    @Test fun otherLabsUseDirection() {
        val leuk = FlagLab("Leukozyten", "G/l", true, listOf(LabSample(day(20), 14.0, true)))
        val alb = FlagLab("Albumin", "g/l", false, listOf(LabSample(day(20), 30.0, false, low = true)))
        val alb2 = FlagLab("Albumin", "g/l", false, listOf(LabSample(day(20), 30.0, true)))
        assertEquals(2, sig(other = listOf(leuk, alb)).size)
        assertTrue(sig(other = listOf(alb2)).isEmpty())
        // Low and not checked again: only a weak hint with its age, gone after a year
        fun hb(age: Int) = sig(other = listOf(FlagLab("Hb", "g/dl", false, listOf(LabSample(day(age), 9.0, false, low = true)))))
        assertTrue(hb(200).single().weak); assertEquals(R.string.trends_signals_lab_stale, hb(200).single().text.res); assertTrue(hb(366).isEmpty())
    }

    @Test fun wearableSignalsWithDirection() {
        val s = sig(daily = mapOf(
            TrendMetric.RHR to series(30.0),
            TrendMetric.HRV to series(-30.0),
            TrendMetric.STEPS to series(0.0) { 5000.0 + it % 2 * 100.0 },
        ))
        assertEquals(setOf("rhr", "hrv", "steps"), s.map { it.id }.toSet())
        assertTrue(s.single { it.id == "steps" }.weak)
        assertFalse(s.single { it.id == "rhr" }.weak)
        assertNotNull(s.single { it.id == "rhr" }.since)
        // a favourable deviation triggers nothing
        assertTrue(sig(daily = mapOf(TrendMetric.RHR to series(-30.0), TrendMetric.HRV to series(30.0))).isEmpty())
    }

    @Test fun nightlyHrvUntilTheMorningOneCanBeJudged() {
        val short = series(50.0).filterKeys { it.isAfter(day(70)) }   // ten weeks
        assertEquals(UiText(R.string.trends_signals_hrv_night_low), sig(daily = mapOf(TrendMetric.HRV to series(-30.0), TrendMetric.HRV_MORNING to short)).single().text.args[0])
        assertTrue(sig(daily = mapOf(TrendMetric.HRV to series(-30.0), TrendMetric.HRV_MORNING to series(10.5))).isEmpty())
    }

    @Test fun morningHrvPreferred() {
        val s = sig(daily = mapOf(TrendMetric.HRV to series(-30.0), TrendMetric.HRV_MORNING to series(-30.0)))
        assertEquals(UiText(R.string.trends_signals_hrv_morning_low), s.single().text.args[0])
        assertEquals(UiText(R.string.trends_signals_hrv_night_low), sig(daily = mapOf(TrendMetric.HRV to series(-30.0))).single().text.args[0])
    }

    private fun shift(vararg weeks: Double) = weekShift(HashMap(series(10.5)).also { m ->
        weeks.forEachIndexed { i, v -> for (k in 1..7) m[day((weeks.size - 1 - i) * 7 + k)] = v } }, null, emptySet(), today, 3, 0.5, 1)

    @Test fun onlyLastingShiftsOfWholeWeeksCount() {
        assertNull(shift(30.0)); assertNull(shift(10.5, 30.0, 10.5))
        val s = shift(13.0, 13.0, 13.0, 13.0, 13.0)!!
        assertEquals(13.0, s.recent, 1e-9); assertTrue(s.since.isAfter(day(36)) && s.since.isBefore(day(7)))
        assertNull(shift(13.0, 13.0, 13.0, 13.0, 10.0))   // back to normal ends it
        // Today is a Monday: its value does not count yet, and too short a history gives no statement
        assertNull(weekShift(series(10.5) + (today to 99.0), null, emptySet(), today, 3, 0.5, 1))
        assertNull(weekShift(series(30.0).filterKeys { it.isAfter(day(80)) }, null, emptySet(), today, 3, 0.5, 1))
    }

    @Test fun stableSeriesRarelySignal() {
        // Daily values with autocorrelation 0.5, half a year, checked once a week
        val r = java.util.Random(5); val runs = 200
        val hits = (0 until runs).count {
            var x = r.nextGaussian(); val d = HashMap<LocalDate, Double>()
            for (k in 7 * 60 downTo 1) { x = 0.5 * x + kotlin.math.sqrt(0.75) * r.nextGaussian(); d[day(k)] = 62 + 3 * x }
            (0..25).any { w -> weekShift(d, null, emptySet(), day(7 * w), 3, 1.0, 1) != null }
        }
        assertTrue("$hits of $runs", hits <= 0.16 * runs)
    }

    @Test fun mucusSignalLikeBlood() {
        val m = sig(daily = mapOf(TrendMetric.MUCUS to mapOf(day(3) to 100.0, day(20) to 100.0, day(1) to 0.0))).single()
        assertEquals(day(3), m.since)
        assertEquals(TrendMetric.MUCUS, m.metric)
        assertTrue(sig(daily = mapOf(TrendMetric.MUCUS to mapOf(day(20) to 100.0))).isEmpty())
    }

    @Test fun bloodAndSymptoms() {
        val blood = sig(daily = mapOf(TrendMetric.BLOOD to mapOf(day(3) to 100.0, day(20) to 100.0, day(1) to 0.0))).single()
        assertEquals(day(3), blood.since)
        assertTrue(sig(daily = mapOf(TrendMetric.BLOOD to mapOf(day(20) to 100.0))).isEmpty())
        val sym = sig(sym = mapOf(day(1) to 2, day(2) to 3, day(4) to 2, day(10) to 3)).single()
        assertEquals("symptoms", sym.id)
        assertTrue(sig(sym = mapOf(day(1) to 2, day(2) to 1, day(4) to 2)).isEmpty())
    }

    @Test fun multiple() {
        fun s(weak: Boolean) = Signal("x", null, UiText(0), null, weak)
        assertTrue(multipleSignals(listOf(s(false), s(false), s(false))))
        assertFalse(multipleSignals(listOf(s(false), s(false), s(true))))
        assertNull(null)
    }

    @Test fun singleOutlierDayDoesNotTrigger() {
        val d = HashMap(series(10.5)); d[day(1)] = 40.0
        assertTrue(sig(daily = mapOf(TrendMetric.RHR to d)).isEmpty())
    }

    @Test fun pooledShareUsesWeights() {
        val d = (0..120).associate { day(it) to if (it < 7) 100.0 else 0.0 }
        val w = (0..120).associate { day(it) to if (it in 1..6) 1.0 else 5.0 }
        val s = currentStatus(TrendMetric.HIGH_SHARE, d, today, emptySet(), w)!!
        assertEquals(100.0, s.recent, 1e-9)
        val d2 = d + (day(0) to 0.0)
        assertEquals(600.0 / 7, currentStatus(TrendMetric.HIGH_SHARE, d2, today, emptySet())!!.recent, 1e-9)
        assertEquals(600.0 / 11, currentStatus(TrendMetric.HIGH_SHARE, d2, today, emptySet(), w)!!.recent, 1e-9)
    }

    private fun loss(vararg w: Pair<Int, Double>) = weightLoss(w.associate { (k, v) -> day(k) to v }, today)

    @Test fun weightLossNeedsThreeWeeksAndIsConfirmed() {
        // One earlier and two newer values are enough, long before 6 months have passed
        val l = loss(40 to 74.0, 14 to 69.5, 2 to 69.0)!!
        assertEquals(day(40), l.since); assertEquals(74.0, l.from, 1e-9); assertEquals(69.5, l.to, 1e-9)
        assertNull(loss(40 to 74.0, 2 to 69.0))
        assertNull(loss(40 to 74.0, 14 to 73.8, 2 to 60.9))   // one low entry is no loss yet
        assertNull(loss(100 to 70.0, 80 to 90.0, 60 to 70.2, 14 to 69.8, 2 to 70.0))   // one high entry in between
        assertNull(loss(40 to 74.0, 14 to 73.0, 2 to 72.0))
    }

    @Test fun weightLossLimitsOfTime() {
        assertNull(loss(200 to 80.0, 100 to 73.0, 50 to 73.0, 2 to 73.0))   // lost more than 6 months ago, under 10 %
        assertNull(loss(150 to 80.0, 90 to 70.0, 61 to 70.0))               // latest value too old
        assertNull(loss(40 to 100.0, 14 to 95.0, 2 to 95.0))                // exactly 5 % is not more than 5 %
        assertNotNull(loss(120 to 80.0, 90 to 78.0, 60 to 76.0, 30 to 74.0, 2 to 73.0))   // slow and steady
    }

    @Test fun weightHintIsNeutral() {
        val s = sig(daily = mapOf(TrendMetric.WEIGHT to mapOf(day(40) to 74.0, day(14) to 69.5, day(2) to 69.0))).single()
        assertTrue(s.weak); assertFalse(s.strong); assertEquals(R.string.trends_signals_weight, s.text.res)
    }

    private fun wl(since: Int, until: Int, from: Double, to: Double) = WeightLoss(day(since), day(until), from, to)

    @Test fun weightAnswerHoldsForTheSameLossOnly() {
        val l = wl(60, 20, 80.0, 74.0); val n = WeightNote.answer(emptyList(), l, WeightNote.INTENDED) { "a" }
        assertEquals(WeightNote.INTENDED, WeightNote.of(listOf(n), l)?.kind)
        assertNotNull(WeightNote.of(listOf(n), wl(50, 2, 79.0, 73.0)))    // window moved on, slightly lower
        assertNull(WeightNote.of(listOf(n), wl(60, 2, 80.0, 70.0)))       // went on by more than 5 %: ask again
        assertNull(WeightNote.of(listOf(n), wl(10, 2, 80.0, 75.0)))       // a later loss
        assertNull(WeightNote.of(listOf(n.copy(deleted = true)), l))
        val changed = WeightNote.answer(listOf(n.copy(deleted = true)), l, WeightNote.UNINTENDED) { "b" }
        assertEquals("a", changed.id); assertFalse(changed.deleted); assertEquals(WeightNote.UNINTENDED, changed.kind)
    }

    @Test fun weightAnswerSurvivesBackupAndIsLimitedToThePeriod() {
        val n = WeightNote.answer(emptyList(), wl(60, 20, 80.0, 74.0), WeightNote.UNINTENDED) { "a" }
        assertTrue(WeightNote.LIST in ExtraLists.all); assertEquals("gewicht.json", WeightNote.LIST.file)
        assertEquals(listOf(n), WeightNote.LIST.fromBackup(WeightNote.LIST.toBackup(listOf(n))).entries)
        assertEquals(n.emptied(), WeightNote.fromJson(WeightNote.toJson(n.emptied())))
        assertEquals(listOf(n), WeightNote.within(listOf(n), day(30), today))
        assertTrue(WeightNote.within(listOf(n), day(10), today).isEmpty())
        assertTrue(WeightNote.within(listOf(n.copy(kind = "future"), n.copy(deleted = true)), day(30), today).isEmpty())
    }

    @Test fun highCalprotectinWithoutNewerValueStaysVisible() {
        fun at(age: Int, v: Double) = sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(age + 60), 45.0, false), LabSample(day(age), v, v > 50))))
        assertFalse(at(90, 580.0).single().weak)
        val s = at(95, 580.0).single()
        assertTrue(s.weak); assertEquals(R.string.trends_signals_lab_stale, s.text.res); assertEquals(95L, s.text.args.last())
        assertTrue(at(95, 45.0).isEmpty())
    }

    @Test fun slowWeightLossBeyondSixMonths() {
        // 70 kg to 61.5 kg in 11 months, less than 5 % of it in the last 6
        val l = weightLoss((0..11).associate { day(330 - it * 30) to 70.0 - it * (8.5 / 11) }.filterKeys { true } + mapOf(day(150) to 64.0, day(120) to 63.6, day(90) to 63.2, day(60) to 62.6, day(30) to 62.0, day(0) to 61.5, day(180) to 64.4), today)!!
        assertTrue(l.slow); assertTrue(l.percent > 10); assertEquals(70.0, l.from, 1e-9)
        assertFalse(loss(40 to 74.0, 14 to 69.5, 2 to 69.0)!!.slow)
        assertNull(loss(100 to 90.0, 93 to 75.0, 60 to 75.0, 30 to 75.0, 2 to 75.0))   // slip in the very first entry
        assertNull(loss(200 to 75.0, 180 to 90.0, 170 to 75.0, 60 to 75.0, 30 to 75.0, 2 to 75.0))   // first in the window, but not of all
        assertNotNull(loss(100 to 80.0, 70 to 75.0, 30 to 73.0, 2 to 73.0))   // fast, but over a month: real
        assertEquals(82.0, loss(600 to 74.0, 420 to 82.0, 240 to 73.0, 30 to 72.0, 2 to 71.0)!!.from, 1e-9)   // months apart: no slip
        assertNull(loss(800 to 90.0, 100 to 70.0, 50 to 70.0, 2 to 70.0))   // years ago
    }
}
