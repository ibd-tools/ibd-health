package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HrvCoreTest {
    private fun b(vararg v: Int) = ByteArray(v.size) { v[it].toByte() }

    @Test fun parse8BitHrWithTwoRr() {
        // Flags 0x10: 8-bit HR, RR present; 1024 -> 1000 ms, 512 -> 500 ms
        val p = HrvCore.parseHrm(b(0x10, 60, 0x00, 0x04, 0x00, 0x02))!!
        assertEquals(60, p.heartRate)
        assertEquals(listOf(1000.0, 500.0), p.rrMs)
    }

    @Test fun parse16BitHrWithEnergySkipsEnergy() {
        // Flags 0x19: 16-bit HR, energy, RR; HR 300 = 0x012C
        val p = HrvCore.parseHrm(b(0x19, 0x2C, 0x01, 0xAA, 0xBB, 0x00, 0x04))!!
        assertEquals(300, p.heartRate)
        assertEquals(listOf(1000.0), p.rrMs)
    }

    @Test fun parseWithoutRrFlagGivesNoRr() {
        assertTrue(HrvCore.parseHrm(b(0x00, 70, 0x00, 0x04))!!.rrMs.isEmpty())
    }

    @Test fun parseBrokenPackets() {
        assertNull(HrvCore.parseHrm(ByteArray(0)))
        assertNull(HrvCore.parseHrm(b(0x01, 5)))
        assertNull(HrvCore.parseHrm(b(0x00)))
    }

    @Test fun rmssdAndSdnnAlternating() {
        // 40 beats, alternating 800/850 ms: every difference ±50 -> RMSSD = 50; mean 825, SDNN = 25*sqrt(40/39)
        val rr = List(40) { if (it % 2 == 0) 800.0 else 850.0 }
        val s = HrvCore.compute(rr)!!
        assertEquals(50.0, s.rmssd, 1e-9)
        assertEquals(Math.log(50.0), s.lnRmssd, 1e-9)
        assertEquals(25.0 * Math.sqrt(40.0 / 39.0), s.sdnn, 1e-9)
        assertEquals(60000.0 / 825.0, s.meanHr, 1e-9)
        assertEquals(0.0, s.artifactPct, 0.0)
        assertFalse(s.repeatAdvised)
    }

    @Test fun artifactIsRemovedAndNoDifferenceAcrossGap() {
        val rr = MutableList(60) { if (it % 2 == 0) 800.0 else 850.0 }
        rr[30] = 1500.0   // outlier (extrasystole / dropout)
        val keep = HrvCore.keepMask(rr)
        assertFalse(keep[30]); assertEquals(59, keep.count { it })
        val s = HrvCore.compute(rr)!!
        // differences involving index 30 are dropped, all others are ±50
        assertEquals(50.0, s.rmssd, 1e-9)
        assertEquals(100.0 / 60, s.artifactPct, 1e-9)
    }

    @Test fun twentyPercentBoundary() {
        val base = List(10) { 1000.0 }
        assertTrue(HrvCore.keepMask(base.toMutableList().also { it[5] = 1190.0 })[5])
        assertFalse(HrvCore.keepMask(base.toMutableList().also { it[5] = 1250.0 })[5])
    }

    @Test fun physiologicalLimits() {
        val rr = MutableList(10) { 1000.0 }; rr[3] = 250.0
        assertFalse(HrvCore.keepMask(rr)[3])
    }

    @Test fun windowDiscardsFirstMinuteAndStopsAtTotal() {
        val rr = List(400) { 1000.0 }   // 1 beat/s
        val w = HrvCore.window(rr, 60, 180)
        assertEquals(120, w.size)
    }

    @Test fun tooFewBeatsGivesNull() {
        assertNull(HrvCore.compute(List(10) { 800.0 }))
    }

    @Test fun repeatAdvisedAbove5Percent() {
        val rr = MutableList(100) { if (it % 2 == 0) 800.0 else 850.0 }
        for (i in listOf(10, 30, 50, 70, 90, 20)) rr[i] = 1500.0
        assertTrue(HrvCore.compute(rr)!!.repeatAdvised)
    }

    @Test fun csvRoundTripAndMerge() {
        val s = HrvCore.compute(List(60) { if (it % 2 == 0) 800.0 else 850.0 })!!
        val r1 = HrvRecord(1_800_000_000_000L, "Europe/Berlin", 60, s)
        val r2 = HrvRecord(1_800_086_400_000L, "Europe/Berlin", 60, s)
        val (back, bad) = HrvCsv.parse(HrvCsv.write(listOf(r2, r1)))
        assertEquals(0, bad)
        assertEquals(listOf(r1.epochMs, r2.epochMs), back.map { it.epochMs })
        assertEquals(50.0, back[0].s.rmssd, 0.05)
        assertEquals(2, HrvCsv.merge(back, listOf(r1)).size)
        assertNotNull(HrvCsv.parse("datum,zeit\nmüll").second.takeIf { it == 1 })
    }

    @Test fun csvKeepsBothHoursWhenTheClocksGoBack() {
        val s = HrvCore.compute(List(60) { if (it % 2 == 0) 800.0 else 850.0 })!!
        val first = java.time.Instant.parse("2030-10-27T00:30:00Z").toEpochMilli()   // 02:30 summer time
        val rs = listOf(first, first + 3_600_000).map { HrvRecord(it, "Europe/Berlin", 60, s) }
        val text = HrvCsv.write(rs); val back = HrvCsv.parse(text).first
        assertEquals(rs.map { it.epochMs }, back.map { it.epochMs }); assertEquals(text, HrvCsv.write(back))
        assertEquals("02:30", java.time.Instant.ofEpochMilli(back[1].epochMs).atZone(java.time.ZoneId.of(back[1].zoneId)).toLocalTime().toString())
        // Older versions only accept their number of columns; the usual zone stays by name
        assertTrue(text.lines().drop(1).filter { it.isNotEmpty() }.all { it.split(',').size == 14 }); assertEquals("Europe/Berlin", back[0].zoneId)
    }

    @Test fun csvTypeAndOldFormat() {
        val s = HrvCore.compute(List(60) { if (it % 2 == 0) 800.0 else 850.0 })!!
        val spot = HrvRecord(1_800_000_000_000L, "Europe/Berlin", 60, s, HrvType.SPOT)
        assertEquals(HrvType.SPOT, HrvCsv.parse(HrvCsv.write(listOf(spot))).first[0].type)
        val old = "datum,zeit,zeitzone,dauer_s,verworfen_s,rmssd_ms,ln_rmssd,sdnn_ms,hf_mittel,artefakt_prozent,rr_anzahl\n" +
            "2027-01-15,09:00:00,Europe/Berlin,120,60,50.0,3.912,25.0,72.7,0.0,60\n"
        val (rs, bad) = HrvCsv.parse(old)
        assertEquals(0, bad); assertEquals(HrvType.MORGEN, rs[0].type)
    }

    @Test fun spotNeverEntersMorningSeries() {
        val s = HrvCore.compute(List(60) { if (it % 2 == 0) 800.0 else 850.0 })!!
        val day = 1_800_000_000_000L
        val rs = listOf(HrvRecord(day, "Europe/Berlin", 60, s), HrvRecord(day + 8 * 3600_000, "Europe/Berlin", 60, s.copy(rmssd = 10.0, lnRmssd = Math.log(10.0)), HrvType.SPOT))
        assertEquals(1, HrvSeries.morning(rs).size)
        assertEquals(Math.log(50.0), HrvSeries.morning(rs)[0].ln, 1e-9)
        assertEquals(1, HrvSeries.spots(rs).size)
    }

    @Test fun rollingMeanOverSevenCalendarDays() {
        val d = java.time.LocalDate.of(2027, 1, 1)
        val pts = listOf(0L to 4.0, 3L to 2.0, 9L to 6.0).map { HrvDayPoint(d.plusDays(it.first), it.second) }
        val r = HrvSeries.rolling(pts, 7)
        assertEquals(3.0, r[1].ln, 1e-9)   // days 0 and 3
        assertEquals(4.0, r[2].ln, 1e-9)   // day 9: window days 3 … 9 contains day 3 (2.0) and day 9 (6.0)
        val sd = HrvSeries.rollingSd(pts, 7)
        assertEquals(2, sd.size)           // day 0 has only 1 point → no SD
        assertEquals(d.plusDays(3).toEpochDay().toDouble(), sd[0].x, 1e-9)
        assertEquals(3.0 - kotlin.math.sqrt(2.0), sd[0].lo, 1e-9)
        assertEquals(3.0 + kotlin.math.sqrt(2.0), sd[0].hi, 1e-9)
    }

    @Test fun rollingWithMinN3SuppressesTooFewMorningPoints() {
        val d = java.time.LocalDate.of(2027, 1, 1)
        val two = listOf(0L to 4.05, 1L to 3.81).map { HrvDayPoint(d.plusDays(it.first), it.second) }
        assertEquals(0, HrvSeries.rolling(two, 7, minN = 3).size)
        assertEquals(0, HrvSeries.rollingSd(two, 7, minN = 3).size)

        val four = listOf(0L to 4.0, 1L to 3.8, 2L to 4.2, 3L to 4.0).map { HrvDayPoint(d.plusDays(it.first), it.second) }
        val r = HrvSeries.rolling(four, 7, minN = 3)
        val sd = HrvSeries.rollingSd(four, 7, minN = 3)
        assertEquals(2, r.size)
        assertEquals(2, sd.size)
        assertEquals(d.plusDays(2), r[0].day)
        assertEquals(4.0, r[0].ln, 1e-9)
        assertEquals(d.plusDays(3), r[1].day)
        assertEquals(4.0, r[1].ln, 1e-9)
        assertEquals(3.8, sd[0].lo, 1e-9)
        assertEquals(4.2, sd[0].hi, 1e-9)
    }

    @Test fun csvToleratesBomAndCrlf() {
        val csv = "\uFEFFdatum,zeit,zeitzone,dauer_s,verworfen_s,rmssd_ms,ln_rmssd,sdnn_ms,hf_mittel,artefakt_prozent,rr_anzahl,typ\r\n" +
            "2027-01-15,09:00:00,Europe/Berlin,120,60,50.0,3.912,25.0,72.7,0.0,60,spot\r\n"
        val (rs, bad) = HrvCsv.parse(csv)
        assertEquals(0, bad); assertEquals(1, rs.size); assertEquals(HrvType.SPOT, rs[0].type)
    }
}

class HrvFreqTest {
    /** RR = 1000 + A·sin(2π f t) ms, beats by time of the beats (t from cumulative RR). */
    private fun synth(f: Double, a: Double, seconds: Double): List<Double> {
        val rr = ArrayList<Double>(); var t = 0.0
        while (t < seconds) { val r = 1000.0 + a * Math.sin(2 * Math.PI * f * t); rr += r; t += r / 1000.0 }
        return rr
    }
    private fun keepAll(rr: List<Double>) = BooleanArray(rr.size) { true }

    @Test fun breathingRateFromDominantFrequency() {
        val rr = synth(0.25, 50.0, 90.0)
        val b = HrvFreq.breathing(rr, keepAll(rr))!!
        assertEquals(15.0, b.perMin, 0.8); assertTrue(b.reliable)
    }

    @Test fun gapsFromRemovedBeatsDoNotBreakIt() {
        val rr = synth(0.25, 50.0, 180.0)
        val keep = BooleanArray(rr.size) { it % 11 != 5 }
        assertEquals(15.0, HrvFreq.breathing(rr, keep)!!.perMin, 0.8)
    }

    @Test fun csvKeepsLfHfOfOlderVersions() {
        val s = HrvCore.compute(synth(0.25, 50.0, 200.0))!!
        assertNull(s.lf); assertNull(s.hf)   // no longer calculated
        fun back(x: HrvStats) = HrvCsv.parse(HrvCsv.write(listOf(HrvRecord(1_800_000_000_000L, "Europe/Berlin", 60, x)))).first.single().s
        assertNull(back(s).hf)
        val old = back(s.copy(lf = 812.5, hf = 1250.0)); assertEquals(812.5, old.lf!!, 0.1); assertEquals(1250.0, old.hf!!, 0.1)
    }

    @Test fun slowBreathingIsFlagged() {
        val rr = synth(0.10, 50.0, 120.0)
        val b = HrvFreq.breathing(rr, keepAll(rr))!!
        assertFalse(b.reliable); assertEquals(UiText(R.string.hrv_freq_breathing_below), b.label())
    }
}
