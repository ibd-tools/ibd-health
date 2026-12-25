package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

/** Day marks, additions to a bowel movement and the week block of the PDF. All values are invented. */
class DiaryTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun t(day: String) = d(day).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private var n = 0
    private fun st(day: String, b: Int = 4, blood: Boolean = false, x: StoolExtras = StoolExtras(), del: Boolean = false) =
        StoolEntry("s${n++}", t(day), "UTC", b, blood, "", 1, del, extras = x)
    private fun sy(day: String, c: String = "Bauchschmerz", i: Int = 1, del: Boolean = false) = SymptomEntry("y${n++}", t(day), "UTC", c, i, "", 1, del)
    private fun mark(day: String, kind: String = DayMark.NO_STOOL, del: Boolean = false) = DayMark("m${n++}", d(day), kind, 1, del)
    private val some = StoolExtras(night = true, urgent = false)

    private class Mem : StoolIo {
        val files = HashMap<String, String>()
        override fun read(name: String) = files[name]
        override fun write(name: String, text: String) { files[name] = text }
    }

    // ---- Day marks

    @Test fun entryOfTheSameDayOutweighsOnlyTheMatchingMark() {
        val marks = listOf("2030-01-01", "2030-01-02", "2030-01-03").flatMap { listOf(mark(it), mark(it, DayMark.SYMPTOM_FREE)) } +
            mark("2030-01-04", del = true) + mark("2030-01-05", "future")
        val m = DayMarks.of(marks, listOf(st("2030-01-01"), st("2030-01-03", del = true)), listOf(sy("2030-01-02")))
        assertEquals(setOf(d("2030-01-02"), d("2030-01-03")), m.noStool)
        assertEquals(setOf(d("2030-01-01"), d("2030-01-03")), m.symptomFree)
    }

    @Test fun marksSurviveStorageAndBackupAndCanBeEmptied() {
        val io = Mem(); val c = DayMark.LIST.core(io) { 5 }
        c.put(mark("2030-01-02")); c.put(mark("2030-01-03", "future"))
        assertEquals(c.all(), DayMark.LIST.core(io).all())
        assertEquals(c.all(), DayMark.LIST.fromBackup(DayMark.LIST.toBackup(c.all())).entries)
        assertTrue(mark("2030-01-02", del = true).emptied().isEmptied)
        assertEquals(mark("2030-01-02").copy(id = "q", kind = "", modified = 3), DayMark.fromJson(org.json.JSONObject("""{"id":"q","day":"2030-01-02","m":3}""")))
        assertTrue(DayMark.LIST in ExtraLists.all); assertEquals("tage.json", DayMark.LIST.file)
    }

    @Test fun zeroDaysCountPerDayButNotInShares() {
        val stools = (7..10).flatMap { listOf(st("2030-01-%02d".format(it), 4), st("2030-01-%02d".format(it), 6)) }
        val marks = DayMarks(setOf(d("2030-01-11"), d("2030-01-12"), d("2030-01-13")), setOf(d("2030-01-11")))
        val w = StoolStats.aggregate(stools, emptyList(), StoolPeriod.WEEK, d("2030-01-13"), 6, 1, ZoneOffset.UTC, marks).single()
        assertEquals(7, w.recordedDays); assertEquals(8.0 / 7, w.stoolsPerRecordedDay!!, 1e-9); assertEquals(4.0 / 7, w.highPerRecordedDay!!, 1e-9)
        assertEquals(5.0, w.meanBristol!!, 1e-9); assertEquals(1, w.symptomFreeDays)
        val only = StoolStats.aggregate(emptyList(), emptyList(), StoolPeriod.DAY, d("2030-01-13"), 6, 1, ZoneOffset.UTC, marks).single()
        assertEquals(1, only.recordedDays); assertEquals(0.0, only.stoolsPerRecordedDay!!, 0.0); assertNull(only.meanBristol)

        val daily = buildDaily(null, stools, emptyList(), 6, emptyList(), d("2030-02-01"), marks); val zero = d("2030-01-12")
        assertEquals(0.0, daily.getValue(TrendMetric.STOOLS).getValue(zero), 0.0)
        assertFalse(zero in daily.getValue(TrendMetric.HIGH_SHARE)); assertFalse(zero in daily.getValue(TrendMetric.BRISTOL))
        // "No bowel movement" says nothing about symptoms, "symptom-free" does
        assertFalse(zero in daily.getValue(TrendMetric.SYMPTOMS)); assertEquals(0.0, daily.getValue(TrendMetric.SYMPTOMS).getValue(d("2030-01-11")), 0.0)
        // Days without entry and mark never become 0
        assertFalse(d("2030-01-14") in daily.getValue(TrendMetric.STOOLS))
    }

    // ---- Additions

    @Test fun additionsSurviveJsonCsvAndBackup() {
        val l = listOf(st("2030-01-01", x = some), st("2030-01-02", x = StoolExtras(false, true, true)), st("2030-01-03"))
        assertEquals(l, l.map { StoolCore.stoolFromJson(StoolCore.stoolToJson(it)) })
        assertFalse(StoolCore.stoolToJson(l[2]).has("night"))
        assertEquals(l, StoolCsv.parseStools(StoolCsv.writeStools(l)).entries)
        val restored = StoolCore(Mem(), { 9 })
        restored.mergeStools(Backup.decode(Backup.encode(Backup.Data(stools = l), "app", 1)).data.stools)
        assertEquals(l, restored.allStools())
    }

    /** What a version without the additions writes: the first eight columns. */
    private fun oldFile(l: List<StoolEntry>) = StoolCsv.writeStools(l).lines().joinToString("\n") { r -> r.split(",").take(8).joinToString(",") }

    @Test fun fileOfAnOlderVersionDoesNotEraseAdditions() {
        val core = StoolCore(Mem(), { 9 }); val e = core.addStool(4, time = t("2030-01-01"), zoneId = "UTC", id = "a", extras = some)
        // Unchanged there, then changed there
        core.mergeStools(StoolCsv.parseStools(oldFile(listOf(e)), core.allStools()).entries); assertEquals(some, core.stools().single().extras)
        core.mergeStools(StoolCsv.parseStools(oldFile(listOf(e.copy(bristol = 6, modified = 20))), core.allStools()).entries)
        assertEquals(6, core.stools().single().bristol); assertEquals(some, core.stools().single().extras)
        // A current version may clear them
        core.mergeStools(StoolCsv.parseStools(StoolCsv.writeStools(listOf(e.copy(extras = StoolExtras(), modified = 30))), core.allStools()).entries)
        assertEquals(StoolExtras(), core.stools().single().extras)
    }

    @Test fun additionsReachADeviceThatFirstSawTheOlderFile() {
        val e = st("2030-01-01", x = some); val bare = e.copy(extras = StoolExtras())
        assertEquals(e, mergeStools(listOf(bare), listOf(e), 9).single())
        assertEquals(e, mergeStools(listOf(e), listOf(bare), 9).single())
        assertEquals(bare.copy(modified = 2), mergeStools(listOf(bare.copy(modified = 2)), listOf(e), 9).single())
    }

    // ---- PDF

    @Test fun weekCountsOnlyItsDays() {
        val stools = listOf(st("2030-01-01", 7), st("2030-01-02", 6, true, some), st("2030-01-02", 4, true), st("2030-01-08", 7, x = StoolExtras(night = false)), st("2030-01-09", 7))
        val symptoms = listOf(sy("2030-01-02", i = 1), sy("2030-01-02", i = 3), sy("2030-01-03", i = 1), sy("2030-01-04", "Fieber", 2), sy("2030-01-09", i = 2))
        val marks = DayMarks(setOf(d("2030-01-05"), d("2030-01-01")), setOf(d("2030-01-05")))
        val w = WeekSummary.week(stools, symptoms, marks, d("2030-01-08"))
        assertEquals(WeekSummary.Week(d("2030-01-02"), d("2030-01-08"), 3, 3, 2, 1, 1, 0, 0, 4, listOf(1, 0, 1), 1), w)
        assertEquals(1.0, w.perDay!!, 1e-9)
        assertNull(WeekSummary.week(emptyList(), emptyList(), DayMarks.NONE, d("2030-01-08")).perDay)
        assertEquals("Bauchschmerz", WeekSummary.PAIN)
        assertTrue(Sources.GROUPS.flatMap { it.refs }.any { it.citation == R.string.sources_ref_lewis })
    }

    @Test fun monthsIncludeMarkedDaysAndAdditions() {
        val m = DoctorSummary.stools(listOf(st("2030-01-02", 6, x = some), st("2030-01-02", 4)), d("2030-01-01"), d("2030-02-28"), setOf(d("2030-01-03"), d("2030-02-01"), d("2030-03-01")))
        assertEquals(listOf(DoctorSummary.StoolMonth(YearMonth.of(2030, 1), 2, 2, 0, 1, 1), DoctorSummary.StoolMonth(YearMonth.of(2030, 2), 1, 0, 0, 0)), m)
        assertEquals(listOf(1.0, 0.0), m.map { it.perDay })
    }
}
