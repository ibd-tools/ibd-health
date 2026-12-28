package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Synthetic values only. */
class BodyStatsTest {
    private fun d(day: Int, v: Double) = DayVal(LocalDate.of(2026, 3, day), v)

    @Test fun weekBucketsStartOnMonday() {
        // 2026-03-02 is a Monday
        assertEquals(LocalDate.of(2026, 3, 2), bucketStart(LocalDate.of(2026, 3, 8), Gran.WEEK))
        assertEquals(LocalDate.of(2026, 3, 9), bucketStart(LocalDate.of(2026, 3, 9), Gran.WEEK))
        assertEquals(LocalDate.of(2026, 3, 1), bucketStart(LocalDate.of(2026, 3, 20), Gran.MONTH))
    }

    @Test fun regroupSkipsMissingDays() {
        val days = listOf(d(2, 10.0), d(4, 20.0), d(9, 30.0))
        val w = regroup(days, Gran.WEEK, Agg.MEAN)
        assertEquals(2, w.size)
        assertEquals(15.0, w[0].v, 1e-9)
        assertEquals(30.0, w[1].v, 1e-9)
        assertEquals(30.0, regroup(days, Gran.MONTH, Agg.MAX)[0].v, 1e-9)
        assertEquals(10.0, regroup(days, Gran.MONTH, Agg.MIN)[0].v, 1e-9)
    }

    @Test fun weekDeltaNeedsBothWeeks() {
        assertNull(weekDelta(emptyList()))
        assertNull(weekDelta(listOf(d(10, 5.0))))
        val days = listOf(d(1, 4.0), d(3, 6.0), d(8, 10.0), d(10, 20.0))
        val (a, b) = weekDelta(days)!!
        assertEquals(15.0, a, 1e-9)
        assertEquals(5.0, b, 1e-9)
    }

    @Test fun sleepNightSumsStagesWithoutAwake() {
        val zone = ZoneId.of("UTC")
        val end = Instant.parse("2026-03-05T06:30:00Z")
        val s = SleepSess(end, 480.0, listOf(
            StageSeg(SleepStage.LIGHT, 240.0), StageSeg(SleepStage.DEEP, 120.0),
            StageSeg(SleepStage.AWAKE, 30.0), StageSeg(SleepStage.LIGHT, 60.0)))
        val n = sleepNights(listOf(s), zone).single()
        assertEquals(LocalDate.of(2026, 3, 5), n.date)
        assertEquals(420.0, n.totalMin, 1e-9)
        assertEquals(120.0, n.deepMin!!, 1e-9)
        assertEquals(300.0, n.lightMin!!, 1e-9)
        assertEquals(30.0, n.awakeMin!!, 1e-9)
    }

    @Test fun sleepWithoutStagesUsesDurationAndDropsShort() {
        val zone = ZoneId.of("UTC")
        val a = SleepSess(Instant.parse("2026-03-05T06:00:00Z"), 400.0, emptyList())
        val tiny = SleepSess(Instant.parse("2026-03-05T14:00:00Z"), 10.0, emptyList())
        val n = sleepNights(listOf(a, tiny), zone).single()
        assertEquals(400.0, n.totalMin, 1e-9)
        assertNull(n.deepMin) // no phases delivered: missing, not 0
    }

    @Test fun trendCompareRecentWithBaseline() {
        // 35 baseline days (10/12 alternating → 5 week blocks around 11), then 7 days with value 14
        val start = LocalDate.of(2026, 1, 1)
        val base = (0 until 35).map { DayVal(start.plusDays(it.toLong()), if (it % 2 == 0) 10.0 else 12.0) }
        val recent = (35 until 42).map { DayVal(start.plusDays(it.toLong()), 14.0) }
        val t = trendStats(base + recent, minScale = 0.5)!!
        assertEquals(14.0, t.recentMean, 1e-9)
        assertEquals(7, t.nRecent)
        assertEquals(35, t.nBase)
        assertEquals(11.0, t.baseMean, 0.2)
        assertEquals(29.0, t.pct!!, 2.0)
        assertEquals(0.5, t.baseSd!!, 1e-9)          // MAD tiny → lower bound
        assertTrue(t.sigmas!! > 5)
    }

    @Test fun noComparisonFromSingleDays() {
        val start = LocalDate.of(2026, 1, 1)
        val base = (0 until 35).map { DayVal(start.plusDays(it.toLong()), if (it % 2 == 0) 60.0 else 64.0) }
        fun recent(n: Int) = trendStats(base + (0 until n).map { DayVal(start.plusDays(41L - it), 70.0) }, minScale = 0.7)!!
        for (n in 1..3) recent(n).let { assertFalse(it.comparable); assertNull(it.sigmas); assertNull(it.pct); assertEquals(70.0, it.recentMean, 1e-9) }
        assertTrue(recent(4).comparable); assertTrue(recent(4).sigmas!! > 5)
        // The same without enough weeks for σ
        val short = base.take(6)
        fun few(n: Int) = trendStats(short + (0 until n).map { DayVal(start.plusDays(12L - it), 70.0) })!!
        assertFalse(few(2).comparable); assertNull(few(2).pct); assertTrue(few(4).comparable); assertTrue(few(4).pct!! > 5)
    }

    @Test fun completedDaysDropsToday() {
        val today = LocalDate.of(2026, 3, 10)
        assertEquals(listOf(9, 8), completedDays(listOf(d(9, 1.0), d(8, 1.0), d(10, 5.0)), today).map { it.date.dayOfMonth })
    }

    @Test fun trimDropsOldDays() {
        val x = trimBody(BodyData(rhr = listOf(d(1, 1.0), d(5, 2.0))), LocalDate.of(2026, 3, 3))
        assertEquals(1, x.rhr.size)
    }

    @Test fun nightHrvAveragesOnlySamplesInsideLongSleep() {
        val zone = ZoneId.of("UTC")
        val night = Instant.parse("2026-03-04T23:00:00Z") to Instant.parse("2026-03-05T07:00:00Z")
        val nap = Instant.parse("2026-03-05T14:00:00Z") to Instant.parse("2026-03-05T14:40:00Z")
        val acc = NightHrvAcc(listOf(night, nap), zone)
        acc.add(Instant.parse("2026-03-05T02:00:00Z"), 40.0)
        acc.add(Instant.parse("2026-03-05T04:00:00Z"), 60.0)
        acc.add(Instant.parse("2026-03-05T10:00:00Z"), 99.0)   // during the day
        acc.add(Instant.parse("2026-03-05T14:10:00Z"), 99.0)   // nap
        val r = acc.result().single()
        assertEquals(LocalDate.of(2026, 3, 5), r.date)
        assertEquals(50.0, r.v, 1e-9)
        val sd = acc.resultSd().single()
        assertEquals(LocalDate.of(2026, 3, 5), sd.date)
        assertEquals(kotlin.math.sqrt(200.0), sd.v, 1e-9)
    }

    @Test fun napIsNotAddedToNight() {
        val zone = ZoneId.of("UTC")
        val night = SleepSess(Instant.parse("2026-03-05T06:00:00Z"), 420.0, listOf(StageSeg(SleepStage.LIGHT, 300.0), StageSeg(SleepStage.DEEP, 100.0)))
        val nap = SleepSess(Instant.parse("2026-03-05T15:00:00Z"), 40.0, listOf(StageSeg(SleepStage.LIGHT, 40.0)))
        val n = sleepNights(listOf(night, nap), zone).single()
        assertEquals(400.0, n.totalMin, 1e-9)
    }

    @Test fun sleepingOnlyStagesGiveNoPhases() {
        val zone = ZoneId.of("UTC")
        val s = SleepSess(Instant.parse("2026-03-05T06:00:00Z"), 420.0, listOf(StageSeg(SleepStage.SLEEPING, 400.0), StageSeg(SleepStage.AWAKE, 20.0)))
        val n = sleepNights(listOf(s), zone).single()
        assertEquals(400.0, n.totalMin, 1e-9)
        assertNull(n.deepMin); assertNull(n.lightMin); assertNull(n.remMin)
        assertEquals(20.0, n.awakeMin!!, 1e-9)
    }

    @Test fun trendWithoutEnoughBaselineHasNoSigma() {
        val start = LocalDate.of(2026, 1, 1)
        val base = (0 until 5).map { DayVal(start.plusDays(it.toLong()), 10.0 + it) }
        val recent = listOf(DayVal(start.plusDays(12), 20.0))
        val t = trendStats(base + recent)!!
        assertNull(t.baseSd)
        assertNull(t.sigmas)
        assertNull(trendStats(listOf(DayVal(start, 1.0))))
    }

    @Test fun cardsOnlyForAvailableData() {
        assertTrue(buildCards(BodyData()).isEmpty())
        val cards = buildCards(BodyData(rhr = listOf(d(1, 60.0)), steps = listOf(d(1, 5000.0))))
        assertEquals(listOf("rhr", "steps"), cards.map { it.id })
        assertTrue(cards[1].bar)
    }

    @Test fun heartRateAndRestingPulseBandsUseExpectedResolutions() {
        val days = listOf(d(2, 60.0), d(3, 62.0))
        val cards = buildCards(BodyData(hrMean = days, hrSd = listOf(d(2, 3.0)), rhr = days, rhrSd = listOf(d(2, 2.0))))
        val hr = cards.single { it.id == "hr" }
        assertTrue(hr.showDailySd)
        assertEquals(listOf(3.0), hr.dailySd.map { it.v })
        val rhr = cards.single { it.id == "rhr" }
        assertFalse(rhr.showDailySd)
        assertTrue(regroupSd(rhr.series.single().days, Gran.WEEK).isNotEmpty())
    }

    @Test fun mergeReplacesFromDateOn() {
        val old = BodyData(rhr = listOf(d(1, 50.0), d(2, 51.0), d(3, 52.0)))
        val fresh = BodyData(rhr = listOf(d(2, 60.0), d(4, 61.0)))
        val m = mergeBody(old, fresh, LocalDate.of(2026, 3, 2))
        assertEquals(listOf(50.0, 60.0, 61.0), m.rhr.map { it.v })
    }

    @Test fun cacheJsonRoundTrip() {
        val data = BodyData(
            hrMean = listOf(d(1, 61.5)), steps = listOf(d(1, 4000.0)), hrvNight = listOf(d(1, 42.0)),
            sleep = listOf(SleepNight(LocalDate.of(2026, 3, 1), 420.0, null, null, null, null),
                SleepNight(LocalDate.of(2026, 3, 2), 400.0, 80.0, 300.0, 0.0, 20.0)),
            hrvNightSd = listOf(d(1, 5.5)), hrSd = listOf(d(1, 4.5)))
        val c = BodyCached(data, LocalDate.of(2026, 3, 2), setOf("b", "a"), 0)
        val back = BodyCache.fromJson(BodyCache.toJson(c))!!
        assertEquals(data, back.data)
        assertEquals(c.loadedTo, back.loadedTo)
        assertEquals(setOf("a", "b"), back.perms)
        assertNull(back.data.sleep[0].deepMin)
        assertNull(BodyCache.fromJson("kaputt"))
    }

    @Test fun dailySdBandsMatchDatesOnly() {
        val b = dailySdBands(listOf(d(1, 50.0), d(2, 60.0)), listOf(d(2, 4.0), d(3, 5.0))).single()
        assertEquals(LocalDate.of(2026, 3, 2), b.date)
        assertEquals(60.0, b.mean, 1e-9)
        assertEquals(4.0, b.sd, 1e-9)
    }

    @Test fun dailyLatestPicksLatestTimestampPerDay() {
        val zone = ZoneId.of("Europe/Berlin")
        val samples = listOf(
            Instant.parse("2026-03-01T22:30:00Z") to 58.0, // 23:30 CET on 01.03.
            Instant.parse("2026-03-02T14:00:00Z") to 61.0, // 15:00 CET on 02.03.
            Instant.parse("2026-03-02T05:00:00Z") to 54.0, // 06:00 CET on 02.03. (earlier, unsorted)
            Instant.parse("2026-03-01T23:30:00Z") to 59.0, // 00:30 CET on 02.03. (next day due to time zone)
            Instant.parse("2026-03-01T08:00:00Z") to 55.0, // 09:00 CET on 01.03.
        )
        val res = dailyLatest(samples, zone)
        assertEquals(
            listOf(
                DayVal(LocalDate.of(2026, 3, 1), 58.0),
                DayVal(LocalDate.of(2026, 3, 2), 61.0),
            ),
            res,
        )
    }

    @Test fun cacheRejectsLegacyVersion3() {
        val data = BodyData(rhr = listOf(d(1, 58.0)))
        val c = BodyCached(data, LocalDate.of(2026, 3, 1), setOf("a"), 0)
        val jsonV4 = BodyCache.toJson(c)
        assertTrue(BodyCache.fromJson(jsonV4) != null)
        val jsonV3 = jsonV4.replace("\"v\":4", "\"v\":3")
        assertNull(BodyCache.fromJson(jsonV3))
    }

    @Test fun weightHasItsOwnCardAndSurvivesTheCache() {
        val w = listOf(DayVal(LocalDate.of(2030, 1, 1), 70.5), DayVal(LocalDate.of(2030, 1, 20), 71.0))
        val data = BodyData(weight = w)
        assertEquals(listOf("weight"), buildCards(data).map { it.id })
        val back = BodyCache.fromJson(BodyCache.toJson(BodyCached(data, LocalDate.of(2030, 1, 20), setOf("p"), 0)))!!
        assertEquals(w, back.data.weight)
        assertEquals(w.drop(1), trimBody(data, LocalDate.of(2030, 1, 2)).weight)
        assertEquals(w, mergeBody(BodyData(weight = w.take(1)), BodyData(weight = w.drop(1)), LocalDate.of(2030, 1, 10)).weight)
        // Rare values: the first view is wide enough for them, daily ones keep the week
        assertEquals(20.0, sevenValues(w.map { it.date }), 0.0)
        assertEquals(7.0, sevenValues((1..30).map { LocalDate.of(2030, 1, it) }), 0.0)
    }

    @Test fun aTapOpensTheNearestReport() {
        fun doc(id: String, day: Int) = DocEntry(id, LocalDate.of(2030, 1, day), DocCategory.OTHER, "", "", emptyList(), 1)
        val m = ChartMarks(emptyList(), listOf(doc("a", 1), doc("b", 5)), LocalDate.of(2030, 1, 31)) {}
        val x = { d: LocalDate -> d.dayOfMonth * 10f }
        assertEquals("a", m.reportAt(18f, 20f, x)?.id); assertEquals("b", m.reportAt(45f, 20f, x)?.id); assertEquals(null, m.reportAt(90f, 20f, x))
    }

    @Test fun fullReadOnceAWeek() {
        val day = LocalDate.of(2026, 3, 10)
        assertFalse(BodyCache.fullReadDue(day, day)); assertFalse(BodyCache.fullReadDue(day.minusDays(6), day))
        assertTrue(BodyCache.fullReadDue(day.minusDays(7), day)); assertTrue(BodyCache.fullReadDue(day.plusDays(1), day))
        val json = BodyCache.toJson(BodyCached(BodyData(), day, setOf("a"), 0, day))
        assertEquals(day, BodyCache.fromJson(json)!!.fullOn)
        // A file from version 1.0 has no such day: still readable, and everything is read once
        val old = org.json.JSONObject(json).apply { remove("fullOn") }.toString()
        assertTrue(BodyCache.fullReadDue(BodyCache.fromJson(old)!!.fullOn, day))
    }
}
