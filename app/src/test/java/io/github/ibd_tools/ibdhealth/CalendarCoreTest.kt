package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test

class CalendarCoreTest {
    private fun e(key: String, start: Long, title: String = "Infusion") = CalendarCore.Entry(key, title, start)
    private fun k(event: Long, x: CalendarCore.Entry, calendar: Long = 1) = CalendarCore.Known(event, calendar, x)

    @Test fun onlyWhatChangedIsWritten() {
        val known = listOf(k(1, e("a", 100)), k(2, e("a", 200)), k(3, e("b", 150)))
        val same = CalendarCore.step(known, known.map { it.entry }, 50, 1)
        assertEquals(known, same.keep); assertEquals(0, same.change.size + same.add.size + same.remove.size)
        // One date moved, one gone, one new
        val s = CalendarCore.step(known, listOf(e("a", 120), e("a", 200), e("c", 300)), 50, 1)
        assertEquals(listOf(known[1]), s.keep); assertEquals(listOf(known[0] to e("a", 120)), s.change); assertEquals(listOf(e("c", 300)), s.add); assertEquals(listOf(known[2]), s.remove)
    }

    @Test fun pastEntriesStayAndAreNeverAdded() {
        val s = CalendarCore.step(listOf(k(1, e("a", 100))), listOf(e("a", 90), e("a", 200)), 150, 1)
        assertEquals(emptyList<Any>(), s.remove + s.change + s.keep); assertEquals(listOf(e("a", 200)), s.add)
    }

    @Test fun withdrawnPermissionIsNoticedOnlyWithAChosenCalendar() {
        assertEquals(listOf(true, false, false, false), listOf(1L to false, 1L to true, null to false, null to true).map { (c, ok) -> CalendarCore.blocked(c, ok) })
    }

    @Test fun anotherCalendarOrNone() {
        val a = k(1, e("a", 100))
        val moved = CalendarCore.step(listOf(a), listOf(a.entry), 50, 2); assertEquals(listOf(a), moved.remove); assertEquals(listOf(a.entry), moved.add)
        val off = CalendarCore.step(listOf(a), listOf(a.entry), 50, null); assertEquals(listOf(a), off.remove); assertEquals(0, off.add.size)
        assertEquals(listOf(a), CalendarCore.fromJson(CalendarCore.toJson(listOf(a)))); assertEquals(emptyList<Any>(), CalendarCore.fromJson(null))
    }
}
