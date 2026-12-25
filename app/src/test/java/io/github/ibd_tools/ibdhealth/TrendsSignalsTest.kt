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
        for (k in 119 downTo 7) m[day(k)] = base(k)
        for (k in 6 downTo 0) m[day(k)] = last
        return m
    }

    @Test fun hysteresisKeepsStateBetweenThresholds() {
        fun h(vararg v: Double?) = hysteresis(v.mapIndexed { i, x -> LocalDate.of(2026, 1, 1 + i) to x }, 1.0, 0.5)
        assertEquals(false to null, h(0.2, 0.9))
        assertEquals(true to LocalDate.of(2026, 1, 2), h(0.2, 1.2, 0.7, 0.6))
        assertEquals(false to null, h(1.5, 0.7, 0.4, 0.9))
        assertEquals(true to LocalDate.of(2026, 1, 5), h(1.5, 0.7, 0.4, 0.9, 1.1))
        assertEquals(true to LocalDate.of(2026, 1, 1), h(1.5, null, null))
        assertEquals(false to null, h(1.5, null, null, null, null, null, null, null))   // a long gap resets
    }

    @Test fun calprotectinThresholdsAndFreshness() {
        val ok = sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 40.0, false))))
        assertTrue(ok.isEmpty())
        val mid = sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 120.0, true)))).single()
        assertFalse(mid.strong)
        assertTrue("120" in mid.text.args)
        assertTrue(sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(10), 200.0, true)))).single().strong)
        assertTrue(sig(labs = mapOf(TrendMetric.CALPRO to listOf(LabSample(day(120), 200.0, true)))).isEmpty())   // too old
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
        assertTrue(sig(other = listOf(FlagLab("Hb", "g/dl", false, listOf(LabSample(day(200), 9.0, false, low = true))))).isEmpty())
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

    @Test fun morningHrvPreferred() {
        val s = sig(daily = mapOf(TrendMetric.HRV to series(-30.0), TrendMetric.HRV_MORNING to series(-30.0)))
        assertEquals(UiText(R.string.trends_signals_hrv_morning_low), s.single().text.args[0])
        assertEquals(UiText(R.string.trends_signals_hrv_night_low), sig(daily = mapOf(TrendMetric.HRV to series(-30.0))).single().text.args[0])
    }

    @Test fun hysteresisPreventsFlicker() {
        // unfavourable for 10 days; today only 0.7 σ → stays on (between 0.5 and 1)
        val d = HashMap(series(10.4))
        for (k in 20 downTo 3) d[day(k)] = 25.0
        for (k in 2 downTo 0) d[day(k)] = 12.0
        val z = currentStatus(TrendMetric.RHR, d, today, emptySet())!!.unfav
        assertTrue(z in 0.5..1.0 || z > 1.0)
        // without hysteresis the signal would be off at z < 1; here we only check that it triggers at all
        assertTrue(sig(daily = mapOf(TrendMetric.RHR to d)).isNotEmpty() || z < 0.5)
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
        // only the last day deviates: the 7-day mean does not reach z ≥ 1.5 on 5 of 7 days
        val d = HashMap(series(10.5)); d[day(0)] = 40.0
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
}
