package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class StoolStatsTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private var n = 0
    private fun at(date: String, time: String = "12:00", zone: String = "Europe/Berlin") =
        ZonedDateTime.of(LocalDate.parse(date), java.time.LocalTime.parse(time), ZoneId.of(zone)).toInstant().toEpochMilli() to zone
    private fun st(date: String, b: Int, time: String = "12:00", blood: Boolean = false, zone: String = "Europe/Berlin", del: Boolean = false, mucus: Boolean = false): StoolEntry {
        val (t, z) = at(date, time, zone); return StoolEntry("s${n++}", t, z, b, blood, "", 1, del, mucus)
    }
    private fun sy(date: String, cat: String, i: Int = 1, del: Boolean = false): SymptomEntry {
        val (t, z) = at(date); return SymptomEntry("y${n++}", t, z, cat, i, "", 1, del)
    }
    private fun agg(stools: List<StoolEntry>, p: StoolPeriod, today: String, th: Int = 6, count: Int = 1, sym: List<SymptomEntry> = emptyList()) =
        StoolStats.aggregate(stools, sym, p, LocalDate.parse(today), th, count, berlin)

    @Test fun perDayCountsAndThreshold() {
        val m = StoolStats.perDay(listOf(st("2026-03-02", 3), st("2026-03-02", 6, "18:00", blood = true), st("2026-03-02", 7, "20:00")), 6, berlin)
        val d = m[LocalDate.parse("2026-03-02")]!!
        assertEquals(3, d.stools); assertEquals(16, d.bristolSum); assertEquals(2, d.high); assertTrue(d.blood)
        assertEquals(1, m.size)
    }

    @Test fun dayWithoutEntryIsNotZero() {
        // Mon, Wed, Fri recorded (not Tue, Thu): 3 days, not 5; mean over recorded days
        val l = listOf(st("2026-03-02", 4), st("2026-03-02", 4, "15:00"), st("2026-03-04", 6), st("2026-03-06", 2))
        val w = agg(l, StoolPeriod.WEEK, "2026-03-08")[0]
        assertEquals(3, w.recordedDays); assertEquals(7, w.totalDays); assertEquals(UiText(R.string.stool_stats_days, 3, 7), w.daysLabel)
        assertEquals(4, w.stoolCount)
        assertEquals(4.0 / 3, w.stoolsPerRecordedDay!!, 1e-9)    // not 4/7, not 4/5
        assertEquals(1.0 / 3, w.highPerRecordedDay!!, 1e-9)
        assertEquals(kotlin.math.sqrt(1.0 / 3), w.sdStoolsPerRecordedDay!!, 1e-9)
        assertEquals(kotlin.math.sqrt(1.0 / 3), w.sdHighPerRecordedDay!!, 1e-9)
        assertEquals(4.0, w.meanBristol!!, 1e-9)
    }

    @Test fun emptyPeriodHasNoValuesAtAll() {
        val w = agg(listOf(st("2026-03-02", 4)), StoolPeriod.WEEK, "2026-03-15", count = 2)
        assertEquals(2, w.size)
        val empty = w[1]   // 09.–15.03.
        assertEquals(0, empty.recordedDays); assertEquals(UiText(R.string.stool_stats_days, 0, 7), empty.daysLabel)
        assertNull(empty.meanBristol); assertNull(empty.sdBristol); assertNull(empty.stoolsPerRecordedDay); assertNull(empty.highPerRecordedDay)
        assertEquals(0, empty.bloodDays)
    }

    @Test fun sdIsSampleSdAndNullForSingle() {
        val w = agg(listOf(st("2026-03-02", 2), st("2026-03-03", 4), st("2026-03-04", 6)), StoolPeriod.WEEK, "2026-03-08")[0]
        assertEquals(4.0, w.meanBristol!!, 1e-9)
        assertEquals(2.0, w.sdBristol!!, 1e-9)
        val one = agg(listOf(st("2026-03-02", 5)), StoolPeriod.WEEK, "2026-03-08")[0]
        assertNull(one.sdBristol); assertEquals(5.0, one.meanBristol!!, 1e-9)
    }

    @Test fun tombstonesExcluded() {
        val l = listOf(st("2026-03-02", 7, del = true), st("2026-03-03", 3, blood = true, del = true), st("2026-03-04", 4))
        val w = agg(l, StoolPeriod.WEEK, "2026-03-08")[0]
        assertEquals(1, w.recordedDays); assertEquals(1, w.stoolCount); assertEquals(0, w.bloodDays); assertEquals(4.0, w.meanBristol!!, 1e-9)
        val onlyDeleted = agg(listOf(st("2026-03-02", 7, del = true)), StoolPeriod.DAY, "2026-03-02")[0]
        assertEquals(0, onlyDeleted.recordedDays); assertNull(onlyDeleted.meanBristol)
        val s = agg(emptyList(), StoolPeriod.WEEK, "2026-03-08", sym = listOf(sy("2026-03-03", "Fieber", del = true)))[0]
        assertTrue(s.symptoms.isEmpty()); assertEquals(0, s.symptomDays)
    }

    @Test fun bloodDaysCountDaysNotStools() {
        val l = listOf(st("2026-03-02", 4, blood = true), st("2026-03-02", 5, "18:00", blood = true), st("2026-03-03", 5), st("2026-03-05", 6, blood = true))
        assertEquals(2, agg(l, StoolPeriod.WEEK, "2026-03-08")[0].bloodDays)
    }

    @Test fun mucusDaysCountDaysNotStools() {
        val l = listOf(st("2026-03-02", 4, mucus = true), st("2026-03-02", 5, "18:00", mucus = true), st("2026-03-03", 5), st("2026-03-05", 6, blood = true, mucus = true),
            st("2026-03-06", 6, mucus = true, del = true))
        val s = agg(l, StoolPeriod.WEEK, "2026-03-08")[0]
        assertEquals(2, s.mucusDays); assertEquals(1, s.bloodDays)
        assertTrue(StoolStats.perDay(l, 6, berlin)[LocalDate.parse("2026-03-02")]!!.mucus)
    }

    @Test fun weekIsMondayToSundayAndCurrentPeriodIsClippedToToday() {
        // 2026-03-04 is a Wednesday
        val l = listOf(st("2026-03-01", 4), st("2026-03-02", 4))       // Sunday (previous week) and Monday
        val ws = agg(l, StoolPeriod.WEEK, "2026-03-04", count = 2)
        assertEquals(LocalDate.parse("2026-02-23"), ws[0].start); assertEquals(LocalDate.parse("2026-03-01"), ws[0].end)
        assertEquals(1, ws[0].recordedDays); assertEquals(7, ws[0].totalDays)
        assertEquals(LocalDate.parse("2026-03-02"), ws[1].start)
        assertEquals(1, ws[1].recordedDays); assertEquals(3, ws[1].totalDays); assertEquals(UiText(R.string.stool_stats_days, 1, 3), ws[1].daysLabel)
    }

    @Test fun monthBucketsIncludingFebruaryAndYearWrap() {
        val ms = agg(listOf(st("2026-02-10", 4), st("2026-01-31", 5)), StoolPeriod.MONTH, "2026-02-28", count = 3)
        assertEquals(listOf("2025-12-01", "2026-01-01", "2026-02-01"), ms.map { it.start.toString() })
        assertEquals(31, ms[0].totalDays); assertEquals(31, ms[1].totalDays); assertEquals(28, ms[2].totalDays)
        assertEquals(UiText(R.string.stool_stats_days, 1, 31), ms[1].daysLabel); assertEquals(UiText(R.string.stool_stats_days, 1, 28), ms[2].daysLabel)
    }

    @Test fun dayPeriodBuckets() {
        val ds = agg(listOf(st("2026-03-02", 4), st("2026-03-02", 6, "20:00")), StoolPeriod.DAY, "2026-03-03", count = 3)
        assertEquals(listOf("2026-03-01", "2026-03-02", "2026-03-03"), ds.map { it.start.toString() })
        assertEquals(listOf(0, 1, 0), ds.map { it.recordedDays })
        assertEquals(2.0, ds[1].stoolsPerRecordedDay!!, 1e-9); assertEquals(1.0, ds[1].highPerRecordedDay!!, 1e-9)
        assertEquals(UiText(R.string.stool_stats_days, 1, 1), ds[1].daysLabel)
        assertNull(ds[0].stoolsPerRecordedDay)
    }

    @Test fun dstSpringForwardDayIsOneDayWithAllEntries() {
        // 29.03.2026: 02:00 -> 03:00 (23-hour day)
        val l = listOf(st("2026-03-29", 4, "00:30"), st("2026-03-29", 5, "03:30"), st("2026-03-29", 6, "23:59"), st("2026-03-30", 4, "00:00"))
        val d = StoolStats.perDay(l, 6, berlin)
        assertEquals(3, d[LocalDate.parse("2026-03-29")]!!.stools)
        assertEquals(1, d[LocalDate.parse("2026-03-30")]!!.stools)
        assertEquals(2, d.size)
    }

    @Test fun dstFallBackDayWithRepeatedHour() {
        // 25.10.2026: 03:00 -> 02:00; two entries in the repeated hour, 02:30
        val z = ZoneId.of("Europe/Berlin")
        val base = ZonedDateTime.of(LocalDate.parse("2026-10-25"), java.time.LocalTime.of(2, 30), z)
        val e1 = StoolEntry("a", base.withEarlierOffsetAtOverlap().toInstant().toEpochMilli(), z.id, 4, false, "", 1)
        val e2 = StoolEntry("b", base.withLaterOffsetAtOverlap().toInstant().toEpochMilli(), z.id, 5, false, "", 1)
        assertTrue(e1.time != e2.time)
        val d = StoolStats.perDay(listOf(e1, e2), 6, berlin)
        assertEquals(2, d[LocalDate.parse("2026-10-25")]!!.stools); assertEquals(1, d.size)
    }

    @Test fun localDateUsesEntryZoneNotDeviceZone() {
        // 23:30 in Tokyo on 5.3. = 15:30 UTC = 16:30 Berlin on the same day; 00:30 Tokyo on 6.3. = 16:30 UTC on 5.3.
        val (t, z) = at("2026-03-06", "00:30", "Asia/Tokyo")
        assertEquals(LocalDate.parse("2026-03-06"), StoolStats.localDate(t, z, berlin))
        assertEquals(LocalDate.parse("2026-03-05"), StoolStats.localDate(t, "", berlin))   // without zone: device zone
        assertEquals(LocalDate.parse("2026-03-05"), StoolStats.localDate(t, "Unsinn", berlin))
        val l = listOf(StoolEntry("a", t, z, 4, false, "", 1))
        assertEquals(LocalDate.parse("2026-03-06"), StoolStats.perDay(l, 6, berlin).keys.single())
    }

    @Test fun symptomAggregation() {
        val s = listOf(sy("2026-03-02", "Fieber", 1), sy("2026-03-02", "Fieber", 3), sy("2026-03-04", "Müdigkeit", 2), sy("2026-03-04", "Fieber", 2))
        val w = agg(emptyList(), StoolPeriod.WEEK, "2026-03-08", sym = s)[0]
        assertEquals(2, w.symptomDays)
        assertEquals(SymptomAgg(3, 3), w.symptoms["Fieber"]); assertEquals(SymptomAgg(1, 2), w.symptoms["Müdigkeit"])
        assertEquals(0, w.recordedDays)   // symptoms only: not a BM day
        assertNotNull(w.symptoms)
    }

    @Test fun thresholdIsConfigurable() {
        val l = listOf(st("2026-03-02", 5), st("2026-03-02", 6), st("2026-03-02", 7))
        assertEquals(3.0, agg(l, StoolPeriod.DAY, "2026-03-02", th = 5)[0].highPerRecordedDay!!, 1e-9)
        assertEquals(1.0, agg(l, StoolPeriod.DAY, "2026-03-02", th = 7)[0].highPerRecordedDay!!, 1e-9)
    }
}
