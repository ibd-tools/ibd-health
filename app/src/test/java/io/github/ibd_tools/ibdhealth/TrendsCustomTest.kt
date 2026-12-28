package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Synthetic values. */
class TrendsCustomTest {
    private val today = LocalDate.of(2026, 6, 10)
    private fun day(k: Int) = today.minusDays(k.toLong())
    private val cfg = SignalConfig()

    @Test fun encodeDecodeRoundTrip() {
        val l = listOf(
            CustomDef("lab", "718-7", "Hämoglobin", "g/dL", true, -1),
            CustomDef("body", "spo2", "Sauerstoff\nsättigung", "%", false, 0),
        )
        val back = decodeCustom(encodeCustom(l))
        assertEquals(2, back.size)
        assertEquals(l[0], back[0])
        assertEquals("Sauerstoff sättigung", back[1].label)
        assertEquals("c:lab:718-7", back[0].id)
        assertTrue(decodeCustom("").isEmpty())
        assertTrue(decodeCustom("müll").isEmpty())
    }

    private fun bodyWith(last: Double): BodyData =
        BodyData(spo2 = (0..180).map { DayVal(day(it), if (it < 29) last else 96.0 + it % 2) })

    @Test fun bodyFieldAvailability() {
        assertTrue(BodyFields.available(null).isEmpty())
        assertEquals(listOf("spo2"), BodyFields.available(bodyWith(96.0)).map { it.key })
        val b = BodyData(sleep = listOf(SleepNight(day(1), 400.0, 60.0, 200.0, null, null)))
        assertEquals(listOf("sleep_deep", "sleep_light"), BodyFields.available(b).map { it.key })
    }

    @Test fun hrvFieldsAndPinchRoundTrip() {
        val b = BodyData(hrvNight = listOf(DayVal(day(1), 50.0)))
        assertEquals(listOf("hrv_night"), BodyFields.available(b).map { it.key })
        assertEquals(mapOf(day(1) to 50.0), BodyFields.byKey("hrv_night")!!.select(b))
        // a track's window change is transferred exactly to the parent view via (anchor 0, pan, zoom)
        val latest = today.toEpochDay() + 1.0
        val (end, span) = 5000.0 to 92.0
        val nwFrom = end - span + 30.0; val nwSpan = 46.0   // zoomed in
        val (e, s) = transformView(end, span, 0.0, (end - span - nwFrom) / nwSpan, span / nwSpan, Double.MAX_VALUE)
        assertEquals(nwSpan, s, 1e-9); assertEquals(nwFrom + nwSpan, e, 1e-9)
    }

    @Test fun bodySignalOnlyWhenEnabled() {
        val body = bodyWith(90.0)
        val off = buildCustom(listOf(CustomDef("body", "spo2", "SpO2", "%")), body, { null }, emptySet(), today, cfg)
        assertTrue(off.signals.isEmpty())
        assertEquals(1, off.specs.size)
        assertNotNull(off.rows[0].stat)
        assertTrue(off.rows[0].stat!!.z < -1.5)
        val low = buildCustom(listOf(CustomDef("body", "spo2", "SpO2", "%", false, -1)), body, { null }, emptySet(), today, cfg)
        assertEquals(1, low.signals.size)
        assertEquals("c:body:spo2", low.signals[0].trackId)
        assertTrue(low.rows[0].signal)
        val high = buildCustom(listOf(CustomDef("body", "spo2", "SpO2", "%", false, 1)), body, { null }, emptySet(), today, cfg)
        assertTrue(high.signals.isEmpty())
        // A single week is no signal
        val week = BodyData(spo2 = (0..180).map { DayVal(day(it), if (it < 8) 90.0 else 96.0 + it % 2) })
        assertTrue(buildCustom(listOf(CustomDef("body", "spo2", "SpO2", "%", false, -1)), week, { null }, emptySet(), today, cfg).signals.isEmpty())
    }

    @Test fun cumulativeDropsToday() {
        val b = BodyData(distanceKm = (0..60).map { DayVal(day(it), if (it == 0) 0.1 else 5.0) })
        val r = buildCustom(listOf(CustomDef("body", "dist", "Strecke", "km")), b, { null }, emptySet(), today, cfg)
        assertFalse(r.specs[0].daily.containsKey(today))
    }

    @Test fun missingBodyDataSkipped() {
        val r = buildCustom(listOf(CustomDef("body", "spo2", "x", "%"), CustomDef("body", "unbekannt", "y", "")), null, { null }, emptySet(), today, cfg)
        assertTrue(r.specs.isEmpty())
    }

    private fun samples() = listOf(
        LabSample(day(300), 14.0, false, 17.0, false),
        LabSample(day(120), 13.5, false, 17.0, false),
        LabSample(day(10), 11.0, false, 17.0, true),
    )

    @Test fun labSignalLow() {
        val labOf = { k: String -> if (k == "718-7") "g/dL" to samples() else null }
        val r = buildCustom(listOf(CustomDef("lab", "718-7", "Hb", "g/dL", false, -1)), null, labOf, emptySet(), today, cfg)
        assertEquals(1, r.signals.size)
        assertTrue(r.rows[0].signal)
        val spec = r.specs[0]
        assertTrue(spec.lab)
        val t = trackOf(spec, day(400), today, false)
        assertEquals(3, t.dots.size)
        assertEquals(listOf(false, false, true), t.flags)
        val none = buildCustom(listOf(CustomDef("lab", "718-7", "Hb", "g/dL", false, 0)), null, labOf, emptySet(), today, cfg)
        assertTrue(none.signals.isEmpty())
        val wrongDir = buildCustom(listOf(CustomDef("lab", "718-7", "Hb", "g/dL", false, 1)), null, labOf, emptySet(), today, cfg)
        assertTrue(wrongDir.signals.isEmpty())
    }

    @Test fun labLogScaleAndOldMeasurement() {
        val labOf = { _: String -> "x" to samples() }
        val lin = buildCustom(listOf(CustomDef("lab", "a", "A", "x", false)), null, labOf, emptySet(), today, cfg).specs[0]
        val lg = buildCustom(listOf(CustomDef("lab", "a", "A", "x", true)), null, labOf, emptySet(), today, cfg).specs[0]
        val tl = trackOf(lin, day(400), today, false); val tg = trackOf(lg, day(400), today, false)
        assertFalse(tl.log); assertTrue(tg.log)
        assertEquals(14.0, tl.dots.maxOf { it.y }, 1e-9)
        assertEquals(Math.log(14.0), tg.dots.maxOf { it.y }, 1e-9)
        val old = listOf(LabSample(day(400), 5.0, false, 6.0, false))
        val r = buildCustom(listOf(CustomDef("lab", "a", "A", "x", false, 1)), null, { "x" to old }, emptySet(), today, cfg)
        assertTrue(r.signals.isEmpty())
    }

    @Test fun unknownLabSkipped() {
        val r = buildCustom(listOf(CustomDef("lab", "nope", "n", "")), null, { null }, emptySet(), today, cfg)
        assertTrue(r.specs.isEmpty()); assertNull(r.rows.firstOrNull())
    }

    @Test fun sdBandForWeeklyMeans() {
        val daily = (0..200).associate { day(it) to (if (it % 2 == 0) 40.0 else 60.0) }
        val t = buildTrackN(3, daily, day(200), today, null, false)   // 200 days -> weekly resolution
        assertEquals(Res.WEEK, t.res)
        assertTrue(t.sdBand.isNotEmpty())
        val p = t.sdBand.first()
        assertTrue(p.hi > p.lo)
        assertEquals(50.0, (p.hi + p.lo) / 2, 3.0)
        val dayTrack = buildTrackN(3, daily, day(30), today, null, false)
        assertEquals(Res.DAY, dayTrack.res)
        assertTrue(dayTrack.sdBand.isNotEmpty())
        assertTrue(dayTrack.sdBand.all { it.hi > it.lo })
    }
}
