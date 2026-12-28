package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class ReminderCoreTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun ms(s: String, z: ZoneId = berlin) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
    private fun due(id: String, at: String) = Due(id, "Termin", LocalDateTime.parse(at))

    @Test fun endOfMonthComesBackAfterShortMonths() {
        var r = Reminder("a", "Rezept", d("2030-01-31"), LocalTime.of(9, 0), Repeat(1, RepeatUnit.MONTHS)); val seen = ArrayList<String>()
        repeat(4) { r = r.done(r.date); seen += r.date.toString() }
        assertEquals(listOf("2030-02-28", "2030-03-31", "2030-04-30", "2030-05-31"), seen)
    }

    @Test fun changeOfDoseIsAnOrdinaryReminder() {
        val r = DoseChange.edited(null, "m", "Example", d("2030-03-01"))!!
        assertEquals("dose-change:m", r.id); assertEquals(d("2030-03-01"), DoseChange.date(r)); assertFalse(r.repeat.on)
        assertNull(DoseChange.edited(null, "m", "Example", null)); assertNull(DoseChange.edited(r, "m", "Example", r.date))   // nothing to store
        val own = r.copy(time = LocalTime.of(20, 0), calendar = true)
        assertEquals(own.copy(date = d("2030-04-01"), anchor = d("2030-04-01")), DoseChange.edited(own, "m", "Example", d("2030-04-01")))
        val done = r.done(d("2030-03-01"))
        assertNull(DoseChange.date(done)); assertNull(DoseChange.edited(done, "m", "Example", null))
        assertEquals(d("2030-09-01"), DoseChange.date(DoseChange.edited(done, "m", "Example", d("2030-09-01"))))
        assertEquals(d("2030-03-01"), DoseChange.date(DoseChange.edited(done, "m", "Example", d("2030-03-01"))))   // the same day again
    }

    @Test fun leapDayComesBack() {
        val y = Repeat(1, RepeatUnit.YEARS)
        assertEquals(d("2029-02-28"), y.nextAfter(d("2028-02-29"), d("2028-02-29")))
        assertEquals(d("2032-02-29"), y.nextAfter(d("2028-02-29"), d("2031-02-28")))
        assertEquals(d("2028-02-29"), Repeat(1, RepeatUnit.DAYS).nextAfter(d("2028-02-28"), d("2028-02-28")))
        assertEquals(d("2028-03-06"), Repeat(2, RepeatUnit.WEEKS).nextAfter(d("2028-02-21"), d("2028-02-21")))
    }

    @Test fun doneKeepsTheRhythmAndSkipsMissedDates() {
        val r = Reminder("a", "Blut", d("2030-01-10"), LocalTime.of(9, 0), Repeat(2, RepeatUnit.WEEKS))
        assertEquals(d("2030-01-24"), r.done(d("2030-01-08")).date)
        assertEquals(d("2030-02-21"), r.done(d("2030-02-07")).date)   // on a date of the series: the one after
        assertEquals(d("2030-02-07"), r.done(d("2030-02-07")).lastDone); assertFalse(r.done(d("2030-02-07")).finished)
        // Another date starts the series anew, another title does not
        assertEquals(d("2030-01-30"), r.edited("Blut", d("2030-01-30"), r.time, r.repeat).anchor); assertEquals(d("2030-01-10"), r.done(d("2030-01-10")).edited("Neu", d("2030-01-24"), r.time, r.repeat).anchor)
        val f = r.copy(repeat = Repeat()).done(d("2030-01-10"))
        assertTrue(f.finished); assertEquals(emptyList<Due>(), ReminderCore.dues(listOf(f)))
        assertTrue(f.edited("Neu", f.date, f.time, f.repeat).finished); assertFalse(f.edited("Neu", d("2030-05-01"), f.time, f.repeat).finished)
    }

    @Test fun daylightSavingKeepsTheLocalTime() {
        assertEquals(ms("2030-03-31T03:30"), due("a", "2030-03-31T02:30").millis(berlin))   // 02:30 does not exist
        assertEquals(LocalDateTime.parse("2030-10-27T00:30").toInstant(java.time.ZoneOffset.UTC).toEpochMilli(), due("a", "2030-10-27T02:30").millis(berlin))   // twice: the first
        assertEquals(23 * 3_600_000L, due("a", "2030-03-31T09:00").millis(berlin) - due("a", "2030-03-30T09:00").millis(berlin))
    }

    @Test fun eachAppointmentIsToldOnce() {
        val l = listOf(due("a", "2030-01-10T09:00"), due("b", "2030-01-12T09:00")); val now = ms("2030-01-10T09:20")
        val s = ReminderCore.step(l, now, berlin, emptySet(), ms("2030-01-10T09:00"), false)
        assertEquals(listOf("a"), s.notify.map { it.id }); assertEquals(ms("2030-01-12T09:00"), s.alarm); assertEquals(setOf("a"), s.past)
        assertEquals(emptyList<Due>(), ReminderCore.step(l, now + 1000, berlin, s.told, s.alarm, false).notify)
        // Flying west makes 9:00 future again; it is not told a second time
        val ny = ZoneId.of("America/New_York"); val w = ReminderCore.step(l, now, ny, s.told, s.alarm, false)
        assertEquals(ms("2030-01-10T09:00", ny), w.alarm)
        assertEquals(emptyList<Due>(), ReminderCore.step(l, w.alarm, ny, w.told, w.alarm, false).notify)
        // Restart after both were missed: only the new one
        assertEquals(listOf("b"), ReminderCore.step(l, ms("2030-02-01T09:00"), berlin, s.told, s.alarm, false).notify.map { it.id })
        assertEquals(0L, ReminderCore.step(l, ms("2030-02-01T09:00"), berlin, s.told, s.alarm, false).alarm)
        assertEquals(emptySet<String>(), ReminderCore.step(emptyList(), now, berlin, s.told, 0, false).told)
        assertEquals(s.told, ReminderCore.step(emptyList(), now, berlin, s.told, 0, false, complete = false).told)
    }

    @Test fun restoredOldRemindersStayQuietButThePendingOneIsTold() {
        val l = listOf(due("old", "2029-05-01T09:00"), due("now", "2030-01-10T09:00")); val now = ms("2030-01-10T09:05")
        val s = ReminderCore.step(l, now, berlin, emptySet(), ms("2030-01-10T09:00"), true)
        assertEquals(listOf("now"), s.notify.map { it.id }); assertEquals(2, s.told.size)
        assertEquals(emptyList<Due>(), ReminderCore.step(l, now, berlin, emptySet(), 0, true).notify)
        assertEquals(emptyList<Due>(), ReminderCore.step(l, now, berlin, emptySet(), now + 1, true).notify)
    }

    @Test fun storageAndMissingFields() {
        val r = Reminder("a", "Ultraschall", d("2030-01-31"), LocalTime.of(7, 5), Repeat(6, RepeatUnit.MONTHS), d("2029-07-31"), d("2029-08-02"), false, calendar = true, modified = 5)
        assertEquals(r, Reminder.fromJson(Reminder.toJson(r))); assertEquals(r.emptied(), Reminder.fromJson(Reminder.toJson(r.emptied())))
        val o = Reminder.fromJson(JSONObject("{\"id\":\"x\",\"date\":\"2030-01-05\"}"))
        assertEquals(Reminder("x", "", d("2030-01-05"), Reminder.DEFAULT_TIME), o)
        assertFalse(Repeat.read(JSONObject("{\"n\":3,\"u\":\"quarter\"}")).on)
        assertEquals(Repeat(0, RepeatUnit.DAYS), Repeat.parse(" ", RepeatUnit.DAYS)); assertNull(Repeat.parse("0", RepeatUnit.DAYS)); assertNull(Repeat.parse("x", RepeatUnit.DAYS))
    }

    @Test fun appLockKeepsTheTitleOutOfNotifications() {
        val d = Due("a", "Examplemab", java.time.LocalDateTime.of(2030, 1, 2, 9, 0), dose = true)
        assertEquals("Examplemab", ReminderCore.shownTitle(d, false)); assertEquals(null, ReminderCore.shownTitle(d, true))
    }
}
