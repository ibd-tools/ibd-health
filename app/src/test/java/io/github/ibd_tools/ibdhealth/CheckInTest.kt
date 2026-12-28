package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** The daily check-in: when it asks, for which day, and what it saves. All values are invented. */
class CheckInTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val berlin = ZoneId.of("Europe/Berlin"); private val evening = CheckIn.DEFAULT_TIME; private val morning = LocalTime.of(8, 0)
    private fun ms(s: String, z: ZoneId = berlin) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()

    /** The device state between two looks, like [Reminders.update] keeps it. */
    private inner class Device(var time: LocalTime? = evening, var zone: ZoneId = berlin) {
        var told = emptySet<String>(); var alarm = 0L; var settled = emptySet<LocalDate>(); var shown = emptySet<String>()
        /** Returns the days asked about now. */
        fun look(at: String, quiet: Boolean = false): List<String> = look(ms(at, zone), quiet)
        fun look(now: Long, quiet: Boolean = false): List<String> {
            val local = LocalDateTime.ofInstant(java.time.Instant.ofEpochMilli(now), zone)
            val s = ReminderCore.step(time?.let { CheckIn.dues(it, local, settled) }.orEmpty(), now, zone, told, alarm, quiet)
            told = s.told; alarm = s.alarm; shown = shown.filterTo(HashSet()) { it in s.past } + s.notify.map { it.id }
            return s.notify.map { it.day.toString() }
        }
        fun fire() = look(alarm)
    }

    @Test fun beforeNoonTheDayBefore() {
        assertEquals(d("2030-01-10"), CheckIn.dayAt(LocalDateTime.parse("2030-01-10T12:00"))); assertEquals(d("2030-01-09"), CheckIn.dayAt(LocalDateTime.parse("2030-01-10T11:59")))
        assertEquals(d("2029-12-31"), CheckIn.dayAt(LocalDateTime.parse("2030-01-01T00:00")))
        assertEquals(evening, CheckIn.time("nonsense")); assertEquals(evening, CheckIn.time(null)); assertEquals(LocalTime.of(7, 5), CheckIn.time("07:05"))
    }

    @Test fun oncePerDayDayAfterDay() {
        val p = Device(); assertEquals(emptyList<String>(), p.look("2030-01-10T18:00")); assertEquals(ms("2030-01-10T20:30"), p.alarm)
        assertEquals(listOf("2030-01-10"), p.look("2030-01-10T20:41")); assertEquals(emptyList<String>(), p.look("2030-01-10T20:42"))
        // The notification stays over midnight and goes when the next one comes
        assertEquals(emptyList<String>(), p.look("2030-01-11T07:00")); assertEquals(setOf("check_in:2030-01-10"), p.shown)
        assertEquals(listOf("2030-01-11"), p.fire()); assertEquals(setOf("check_in:2030-01-11"), p.shown)
        val m = Device(morning); m.look("2030-01-10T07:00"); assertEquals(listOf("2030-01-09"), m.fire()); assertEquals(listOf("2030-01-10"), m.fire())
    }

    @Test fun lateAlarmAfterMidnightStillAsksAboutTheRightDay() {
        val p = Device(LocalTime.of(23, 55)); p.look("2030-01-10T18:00"); assertEquals(listOf("2030-01-10"), p.look("2030-01-11T00:06"))
    }

    @Test fun oldDaysAreNotCaughtUp() {
        val p = Device(); p.look("2030-01-10T18:00")
        // Off for days, then in the morning; off only for the evening
        assertEquals(emptyList<String>(), p.look("2030-01-14T08:00")); assertEquals(ms("2030-01-14T20:30"), p.alarm)
        assertEquals(listOf("2030-01-14"), p.look("2030-01-14T23:10")); assertEquals(emptyList<String>(), p.look("2030-01-15T00:10"))
    }

    @Test fun settledDaysStaySilentAndAreNotAskedAgain() {
        val p = Device(); p.settled = setOf(d("2030-01-10")); p.look("2030-01-10T18:00"); assertEquals(emptyList<String>(), p.fire()); assertTrue(p.shown.isEmpty())
        // The mark is taken back afterwards: the moment has passed
        p.settled = emptySet(); assertEquals(emptyList<String>(), p.look("2030-01-10T21:00"))
        assertEquals(listOf("2030-01-11"), p.fire()); p.settled = setOf(d("2030-01-11")); p.look("2030-01-11T20:35", true); assertTrue(p.shown.isEmpty())
        p.settled = emptySet(); assertEquals(emptyList<String>(), p.look("2030-01-11T20:36"))
        // Taken back before the time: it is asked
        p.settled = setOf(d("2030-01-12")); p.look("2030-01-12T10:00", true); p.settled = emptySet(); assertEquals(listOf("2030-01-12"), p.fire())
    }

    @Test fun changingTheTime() {
        val p = Device(); p.look("2030-01-10T18:00")
        p.time = LocalTime.of(20, 31); p.look("2030-01-10T20:29", true); assertEquals(ms("2030-01-10T20:31"), p.alarm); assertEquals(listOf("2030-01-10"), p.fire())
        // Later on the same evening: this day has been asked about
        p.time = LocalTime.of(21, 0); p.look("2030-01-10T20:35", true); assertEquals(emptyList<String>(), p.look("2030-01-10T21:00"))
        // To the next morning: that would be the same day again
        p.time = morning; p.look("2030-01-10T21:10", true); assertEquals(emptyList<String>(), p.look("2030-01-11T08:00")); assertEquals(listOf("2030-01-11"), p.look("2030-01-12T08:00"))
        // To a time that has just passed, or switched on after it: nothing until the next one
        p.time = LocalTime.of(20, 0); p.look("2030-01-12T20:10", true); assertEquals(emptyList<String>(), p.look("2030-01-12T20:11")); assertEquals(listOf("2030-01-13"), p.fire())
        // Off: nothing stays; on again: still only once
        p.time = null; p.look("2030-01-13T20:05", true); assertTrue(p.shown.isEmpty()); assertEquals(0L, p.alarm)
        p.time = LocalTime.of(20, 0); assertEquals(emptyList<String>(), p.look("2030-01-13T20:06", true)); assertEquals(emptyList<String>(), p.look("2030-01-13T20:07"))
    }

    @Test fun travellingDoesNotRepeatADay() {
        val p = Device(); p.look("2030-01-10T18:00"); p.fire()
        p.zone = ZoneId.of("America/New_York"); assertEquals(emptyList<String>(), p.look(ms("2030-01-10T20:40"))); assertEquals(emptyList<String>(), p.look("2030-01-10T20:30")); assertEquals(listOf("2030-01-11"), p.fire())
        // From the small hours back into the evening before
        val q = Device(); q.look("2030-01-10T18:00"); q.fire(); q.look("2030-01-11T03:30"); q.zone = ZoneId.of("America/New_York"); assertEquals(emptyList<String>(), q.look(ms("2030-01-11T03:31")))
        // East: the time has already passed there, shortly or long ago
        val e = Device(); e.look("2030-01-10T10:00"); e.zone = ZoneId.of("Asia/Tokyo"); assertEquals(listOf("2030-01-10"), e.look("2030-01-10T22:00"))
        val f = Device(); f.look("2030-01-10T10:00"); f.zone = ZoneId.of("Asia/Tokyo"); assertEquals(emptyList<String>(), f.look("2030-01-11T03:00"))
    }

    @Test fun daylightSaving() {
        // 02:30 does not exist on 31 March and exists twice on 27 October
        val s = Device(LocalTime.of(2, 30)); s.look("2030-03-30T20:00"); assertEquals(ms("2030-03-31T03:30"), s.alarm); assertEquals(listOf("2030-03-30"), s.fire()); assertEquals(listOf("2030-03-31"), s.fire())
        val a = Device(LocalTime.of(2, 30)); a.look("2030-10-26T20:00"); assertEquals(listOf("2030-10-26"), a.fire()); assertEquals(emptyList<String>(), a.look(ms("2030-10-27T02:30") + 3_600_000)); assertEquals(listOf("2030-10-27"), a.fire())
        val p = Device(); p.look("2030-03-30T20:00"); p.fire(); assertEquals(23 * 3_600_000L, p.alarm - ms("2030-03-30T20:30")); assertEquals(listOf("2030-03-31"), p.fire())
    }

    @Test fun otherRemindersAreUntouched() {
        val now = ms("2030-01-20T09:00"); val old = Due("r", "Termin", LocalDateTime.parse("2030-01-10T09:00"))
        assertEquals("r|2030-01-10T09:00", old.token)
        val s = ReminderCore.step(listOf(old) + CheckIn.dues(evening, LocalDateTime.parse("2030-01-20T09:00"), emptySet()), now, berlin, emptySet(), 0, false)
        assertEquals(listOf("r"), s.notify.map { it.id })
        assertTrue(CheckIn.dues(evening, LocalDateTime.parse("2030-01-20T21:00"), emptySet()).all { it.daily && !it.dose })
        assertNull(ReminderCore.shownTitle(CheckIn.dues(evening, LocalDateTime.parse("2030-01-20T21:00"), emptySet()).first(), true))
    }

    @Test fun onlyDaysThatCouldHaveBeenAskedAboutAreAccepted() {
        val today = d("2030-01-10")
        for (ok in listOf("2030-01-08", "2030-01-09", "2030-01-10")) assertEquals(d(ok), CheckIn.accepted(d(ok).toEpochDay(), today))
        for (bad in listOf(d("2030-01-07").toEpochDay(), d("2030-01-11").toEpochDay(), 0L, Long.MIN_VALUE, Long.MAX_VALUE)) assertNull(CheckIn.accepted(bad, today))
    }

    // ---- Form

    private val day = d("2030-01-10"); private val zone = ZoneId.systemDefault(); private val all = StoolDefaults.SYMPTOM_CATEGORIES + "Schwindel"
    private var n = 0
    private fun at(date: LocalDate, h: Int = 9) = date.atTime(h, 0).atZone(zone).toInstant().toEpochMilli()
    private fun sy(c: String, i: Int, date: LocalDate = day, h: Int = 9) = SymptomEntry("y${n++}", at(date, h), zone.id, c, i, "note", 1)

    /** Diary in memory, saved to in the same way as in the app. */
    private inner class Diary : CheckInStore {
        private val files = HashMap<String, String>(); private val io = object : StoolIo { override fun read(name: String) = files[name]; override fun write(name: String, text: String) { files[name] = text } }
        val core = StoolCore(io, { 100 }); val fatigue = Fatigue.LIST.core(io) { 100 }; val marks = DayMark.LIST.core(io) { 100 }; var calls = 0
        override fun addSymptom(category: String, intensity: Int): () -> Unit { calls++; val e = core.addSymptom(category, intensity, time = at(day, 12), zoneId = zone.id); return { core.deleteSymptom(e.id) } }
        override fun updateSymptom(old: SymptomEntry, intensity: Int): () -> Unit { calls++; core.updateSymptom(old.copy(intensity = intensity)); return { core.updateSymptom(old) } }
        override fun deleteSymptom(e: SymptomEntry): () -> Unit { calls++; core.deleteSymptom(e.id); return { core.undoDeleteSymptom(e.id) } }
        override fun setFatigue(level: Int?): () -> Unit {
            calls++; val old = fatigue.visible().firstOrNull { it.day == day }
            fun put(e: FatigueEntry?) { if (e == null) fatigue.delete(Fatigue.id(day)) else fatigue.put(e) }
            put(level?.let { Fatigue.of(day, it) }); return { put(old) }
        }
        override fun setFree(on: Boolean): () -> Unit { calls++; marks.put(DayMark("m", day, DayMark.SYMPTOM_FREE, 0, !on)); return { marks.put(DayMark("m", day, DayMark.SYMPTOM_FREE, 0, on)) } }
        fun answers(stools: List<StoolEntry> = emptyList()) = CheckIn.recorded(day, all, core.symptoms(), fatigue.visible(), marks.visible(), stools)
        fun save(after: Answers, before: Answers = answers()) = CheckIn.save(before, after, CheckIn.entriesOf(day, core.symptoms()), this)
        fun content() = core.symptoms().map { it.copy(modified = 0) }.toSet() to answers()
    }

    @Test fun unchangedAnswersSaveNothing() {
        val x = Diary(); assertTrue(x.answers().blank); x.save(x.answers()); assertEquals(0, x.calls)
        x.core.mergeSymptoms(listOf(sy("Bauchschmerz", 2), sy("Bauchschmerz", 1, h = 15), sy("Blood", 1), sy("Übelkeit", 3, day.minusDays(1))))
        x.fatigue.put(Fatigue.of(day, 0)); val a = x.answers()
        assertEquals(Answers(mapOf("Bauchschmerz" to 2, "Blut" to 1), 0), a); assertTrue(x.save(a).isEmpty()); assertEquals(0, x.calls)
    }

    @Test fun answersAreSavedAndTakenBack() {
        val x = Diary(); x.core.mergeSymptoms(listOf(sy("Bauchschmerz", 1), sy("Fieber", 2), sy("Schwindel", 1), sy("Schwindel", 3, h = 11), sy("Übelkeit", 3), sy("Übelkeit", 1, h = 14)))
        x.fatigue.put(Fatigue.of(day, 2)); val before = x.content()
        val after = Answers(mapOf("Bauchschmerz" to 3, "Schwindel" to 2, "Schleim" to 1), 4)
        val undo = x.save(after); assertEquals(after, x.answers())
        // Changed entries keep their time and note; the weaker one stays as it was
        assertEquals(listOf(at(day) to "note"), x.core.symptoms().filter { it.category == "Bauchschmerz" }.map { it.time to it.note })
        assertEquals(listOf(1, 2), x.core.symptoms().filter { it.category == "Schwindel" }.map { it.intensity }.sorted())
        undo.forEach { it() }; assertEquals(before, x.content())
    }

    @Test fun fatigueNotAnsweredIsNotZero() {
        val x = Diary(); x.save(Answers(mapOf("Bauchschmerz" to 1))); assertNull(x.answers().fatigue); assertTrue(x.fatigue.all().isEmpty())
        val undo = x.save(x.answers().copy(fatigue = 0)); assertEquals(0, x.answers().fatigue); undo.forEach { it() }; assertNull(x.answers().fatigue)
        x.save(x.answers().copy(fatigue = 3)); x.save(x.answers().copy(fatigue = null)); assertNull(x.answers().fatigue)
    }

    @Test fun symptomFreeWithOneTapAndBack() {
        val x = Diary(); val undo = x.save(Answers(free = true)); assertTrue(x.answers().free); assertTrue(x.core.allSymptoms().isEmpty())
        x.save(Answers(mapOf("Blut" to 1), free = false)); assertFalse(x.answers().free); assertTrue(x.marks.visible().isEmpty())
        val y = Diary(); y.save(Answers(free = true)).forEach { it() }; assertTrue(y.answers().blank); undo.size
    }

    @Test fun findingsOfABowelMovementAreNotTouched() {
        val s = listOf(StoolEntry("s", at(day), zone.id, 6, true, "", 1)); val x = Diary()
        assertTrue(CheckIn.blocked(day, s, emptyList())); assertFalse(CheckIn.blocked(day.plusDays(1), s, emptyList()))
        // Not an answer of the form: it is shown next to it, and saving copies nothing
        assertTrue(x.answers(s).blank); assertTrue(x.save(x.answers(s), x.answers(s)).isEmpty())
        x.marks.put(DayMark("m", day, DayMark.SYMPTOM_FREE, 0)); assertFalse(x.answers(s).free); assertTrue(x.answers().free)
    }

    @Test fun oldFatigueEntriesAreLeftAlone() {
        val x = Diary(); x.core.mergeSymptoms(listOf(sy(Fatigue.CATEGORY, 3))); assertTrue(x.answers().blank); assertTrue(CheckIn.blocked(day, emptyList(), x.core.symptoms()))
        x.save(Answers(fatigue = 1)); assertEquals(listOf(3), x.core.symptoms().map { it.intensity }); assertEquals(1, x.answers().fatigue)
    }

    @Test fun shortListAndChoice() {
        val l = listOf(sy("Fieber", 1, day.minusDays(40)), sy("Schwindel", 1, day.minusDays(2)), sy("Übelkeit", 1, day.minusDays(3)), sy(Fatigue.CATEGORY, 2), sy("Blood", 1), sy("Weg", 1))
        assertEquals(listOf("Bauchschmerz", "Übelkeit", "Müdigkeit", "Blut", "Schleim", "Schwindel"), CheckIn.direct(all, null, l, day))
        assertEquals(listOf("Bauchschmerz", "Müdigkeit", "Blut", "Schleim"), CheckIn.direct(all, null, emptyList(), day))
        assertEquals(listOf("Fieber", "Schwindel"), CheckIn.direct(all, listOf("Schwindel", "Fieber", "Gelöscht"), l, day)); assertEquals(emptyList<String>(), CheckIn.direct(all, emptyList(), l, day))
        assertEquals(listOf("A b", "C"), CheckIn.names("A b\n\nC\nC"))
    }

    @Test fun timeOfANewEntry() {
        val now = LocalDateTime.parse("2030-01-11T00:20")
        assertEquals(day, StoolStats.localDate(CheckIn.entryTime(day, now, berlin), berlin.id)); assertEquals(ms("2030-01-11T00:20"), CheckIn.entryTime(day.plusDays(1), now, berlin))
        assertEquals(d("2030-03-31"), StoolStats.localDate(CheckIn.entryTime(d("2030-03-31"), now, berlin), berlin.id))
    }

    @Test fun settingsSurviveTheBackup() {
        val p = mapOf("ui" to mapOf(CheckInPrefs.K_ON to true, CheckInPrefs.K_TIME to "07:15", CheckInPrefs.K_SYMPTOMS to "Bauchschmerz\nSchwindel"))
        assertEquals(p to emptyList<String>(), PrefSchema.check(Backup.decode(Backup.encode(Backup.Data(prefs = p), "app", 1)).data.prefs))
    }
}
