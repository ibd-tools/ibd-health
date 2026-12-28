package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit

class DoseCoreTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun own(id: String, name: String, start: String, replaces: String = "", end: String? = null) = TherapyEntry(id, name, "", d(start), end?.let(::d), 1, replaces = replaces)
    private val hc = Therapy("Medikament A", d("2030-01-01"), null, "")
    private val key = TherapyEntry.key(hc.name, hc.start)
    private val weeks8 = Repeat(8, RepeatUnit.WEEKS)

    @Test fun dosesStayWithACorrectedMedication() {
        val only = Med.all(listOf(hc), emptyList()).single(); val p = DoseCore.newPlan(only, emptyList()); val doses = listOf(Dose("x", p.id, d("2030-02-01")))
        // Corrected by an own entry, later with another name and start
        val meds = Med.all(listOf(hc), listOf(own("id1", "Anderer Name", "2029-12-24", key)))
        assertEquals(1, meds.size); assertEquals(doses, DoseCore.log(meds.single(), meds, listOf(p), doses).doses)
        // Both devices create the same plan, with and without the correction
        assertEquals(p.id, DoseCore.newPlan(meds.single(), emptyList()).id); assertNotEquals(p.id, DoseCore.newPlan(only, listOf(p)).id)
        // The correction is deleted: back to the period in Health Connect
        val q = p.copy(refs = (meds.single().refs + p.refs).distinct())
        assertEquals(only, DoseCore.medOf(q, listOf(only)))
        // Own entry without counterpart, renamed
        val o = DoseCore.newPlan(Med.all(emptyList(), listOf(own("id2", "B", "2030-01-01"))).single(), emptyList())
        assertEquals("C", DoseCore.medOf(o, Med.all(listOf(hc), listOf(own("id2", "C", "2030-03-01"))))?.name)
    }

    @Test fun dosesWithoutMedicationAreNotLost() {
        val p = DosePlan("p", listOf("gone"), "Medikament A"); val doses = listOf(Dose("1", "p", d("2030-02-01")), Dose("2", "nowhere", d("2030-02-01")), Dose("3", "q", d("2030-02-01"), deleted = true))
        assertEquals(listOf("p", "nowhere"), DoseCore.orphans(Med.all(listOf(hc), emptyList()), listOf(p), doses))
    }

    private fun plan(every: Repeat = weeks8, perDay: Int = 1, induction: Induction? = null) = DosePlan("p", listOf(key), "Medikament A", every, true, listOf(LocalTime.of(8, 0)), perDay, induction = induction)
    private fun dose(id: String, date: String, point: Int? = null) = Dose(id, "p", d(date), point = point)
    private fun next(p: DosePlan, vararg l: Dose) = DoseCore.next(p, l.toList(), null)
    private val scheme = Induction(d("2030-01-01"), listOf(0, 2, 6), Route.IV)
    private val berlin = ZoneId.of("Europe/Berlin")

    @Test fun nextDoseOnlyFromOwnInterval() {
        assertEquals(DoseCore.Next(d("2028-04-25")), next(plan(), dose("1", "2028-02-29")))   // direct start with maintenance
        assertNull(next(plan(Repeat()), dose("1", "2030-02-01"))); assertNull(next(plan()))
        val l = listOf(dose("1", "2030-01-01"))
        assertNull(DoseCore.next(plan(), l, d("2030-02-25"))); assertEquals(d("2030-02-26"), DoseCore.next(plan(), l, d("2030-02-26"))?.date)
    }

    @Test fun inductionThenMaintenance() {
        val p = plan(induction = scheme)
        fun weeks(l: List<DoseCore.Next>) = l.map { ChronoUnit.WEEKS.between(scheme.start, it.date) }
        assertEquals(listOf(0L, 2L, 6L, 14L, 22L), weeks(DoseCore.preview(p, emptyList(), null, 5)))
        assertEquals(listOf(0, 2, 6, null, null), DoseCore.preview(p, emptyList(), null, 5).map { it.point })
        val done = listOf(dose("a", "2030-01-01", 0), dose("b", "2030-01-15", 2), dose("c", "2030-02-12", 6))
        assertEquals(DoseCore.Next(d("2030-02-12"), 6), DoseCore.next(p, done.take(2), null)); assertEquals(DoseCore.Next(d("2030-04-09")), DoseCore.next(p, done, null))
        assertEquals(listOf(14L, 22L), weeks(DoseCore.preview(p, done, null, 2)))
        assertEquals(listOf(6L, 14L), weeks(DoseCore.preview(p, done.take(2), d("2030-04-09"), 5)))
        assertNull(DoseCore.next(p.copy(every = Repeat()), done, null)); assertEquals(3, DoseCore.preview(p.copy(every = Repeat()), emptyList(), null, 9).size)
    }

    @Test fun postponedInductionDoseDoesNotMoveThePlan() {
        val p = plan(induction = scheme); val l = listOf(dose("a", "2030-01-01", 0), dose("b", "2030-01-20", 2))
        assertEquals(DoseCore.Next(d("2030-02-12"), 6), DoseCore.next(p, l, null))
        assertEquals(listOf("2030-01-01" to "2030-01-01", "2030-01-15" to "2030-01-20", "2030-02-12" to null), DoseCore.points(p, l).map { it.planned.toString() to it.given?.date?.toString() })
        // The last one postponed: maintenance counts from the actual dose
        assertEquals(DoseCore.Next(d("2030-04-12")), DoseCore.next(p, l + dose("c", "2030-02-15", 6), null))
        // A first dose later than the second planned date hides nothing
        assertEquals(DoseCore.Next(d("2030-01-15"), 2), next(p, dose("a", "2030-01-17", 0)))
    }

    @Test fun missedInductionDoseIsNotRecordedAndDoesNotBlock() {
        val p = plan(induction = scheme); val l = listOf(dose("a", "2030-01-01", 0), dose("c", "2030-02-12", 6))
        assertNull(DoseCore.points(p, l)[1].given); assertEquals(DoseCore.Next(d("2030-04-09")), DoseCore.next(p, l, null))
        // Later doses without a point pass over what is open; an extra dose in between does not
        assertEquals(DoseCore.Next(d("2030-05-28")), next(p, dose("a", "2030-01-01", 0), dose("x", "2030-04-02")))
        assertEquals(DoseCore.Next(d("2030-01-15"), 2), next(p, dose("a", "2030-01-01", 0), dose("x", "2030-01-04")))
    }

    @Test fun eachPointHasOneDose() {
        val p = plan(induction = scheme); val a = dose("a", "2030-01-02", 0)
        assertEquals(a, DoseCore.points(p, listOf(dose("z", "2030-01-03", 0), a))[0].given)
        assertEquals(0, DoseCore.propose(p, emptyList(), d("2030-01-02"))); assertNull(DoseCore.propose(p, listOf(a), d("2030-01-04")))
        assertEquals(2, DoseCore.propose(p, listOf(a), d("2030-01-20"))); assertEquals(6, DoseCore.propose(p, listOf(a), d("2030-02-20")))
        assertNull(DoseCore.propose(p, listOf(a), d("2030-04-05"))); assertNull(DoseCore.propose(plan(), emptyList(), d("2030-01-01")))
        assertEquals(6, DoseCore.propose(p.copy(every = Repeat()), listOf(a), d("2030-04-05")))
    }

    @Test fun oneTapTakesRouteAndPointFromThePlan() {
        val p = plan(induction = scheme).copy(route = Route.SC); val log = DoseCore.log("p", listOf(p), listOf(dose("a", "2030-01-01", 0)))
        val n = log.dated(Dose("n", "p", d("2030-01-16")), d("2030-01-16"))
        assertEquals(2 to Route.IV, n.point to n.route)
        assertEquals(Dose("n", "p", d("2030-04-10"), Route.SC, null), log.dated(n, d("2030-04-10")))   // date changed afterwards
        assertEquals(Dose("n", "x", d("2030-04-10")), DoseCore.log("x", emptyList(), emptyList()).dated(Dose("n", "x", d("2030-04-10")), d("2030-04-10")))
        assertEquals(listOf(1, 2, 1), listOf(p, plan(Repeat(1, RepeatUnit.DAYS), 2), plan(perDay = 2)).map { it.dayFull })
    }

    @Test fun schemeInputIsChecked() {
        assertEquals(listOf(0, 2, 6) to null, Induction.parse(" 0, 2;6 ")); assertEquals(listOf(0, 3, 10) to null, Induction.parse("0 3 10"))
        for ((t, e) in listOf("" to Induction.Problem.NUMBERS, "0,,2" to Induction.Problem.NUMBERS, "0, zwei" to Induction.Problem.NUMBERS, "0,-2" to Induction.Problem.NUMBERS, "0, 2.5" to Induction.Problem.NUMBERS,
            "0,2,2" to Induction.Problem.DOUBLE, "0,6,2" to Induction.Problem.ORDER, "2,6" to Induction.Problem.ZERO, "0,1000" to Induction.Problem.LONG, "0,99999999999" to Induction.Problem.LONG,
            (0..20).joinToString() to Induction.Problem.LONG)) assertEquals(t, e, Induction.parse(t).second)
    }

    @Test fun twoWeeksAcrossDaylightSaving() {
        val p = plan(Repeat(2, RepeatUnit.WEEKS)); val a = dose("1", "2030-03-20")
        val due = DoseCore.dues(listOf(p), listOf(a), emptyMap(), d("2030-03-21")).single()
        assertEquals("2030-04-03T08:00", due.at.toString()); assertFalse(due.daily)
        assertEquals((14 * 24 - 1) * 3_600_000L, due.millis(berlin) - d("2030-03-20").atTime(8, 0).atZone(berlin).toInstant().toEpochMilli())
    }

    @Test fun dailyRhythmNeedsNoLogAndNeverPilesUp() {
        val qd = plan(Repeat(1, RepeatUnit.DAYS)); val today = d("2030-03-31"); val never = emptyMap<String, Period>()
        fun at(p: DosePlan, l: List<Dose>, periods: Map<String, Period> = never) = DoseCore.dues(listOf(p), l, periods, today).also { x -> assertTrue(x.all { it.daily }) }.map { it.at.toString() }
        // The last entry is long ago, or there is none: still only today and tomorrow
        assertEquals(listOf("2030-03-31T08:00", "2030-04-01T08:00"), at(qd, emptyList())); assertEquals(at(qd, emptyList()), at(qd, listOf(dose("1", "2030-01-01"))))
        assertEquals(listOf("2030-04-01T08:00"), at(qd, listOf(dose("1", "2030-03-31"))))
        val bid = qd.copy(perDay = 2, times = listOf(LocalTime.of(20, 0), LocalTime.of(8, 0)))
        assertEquals(listOf("2030-03-31T08:00", "2030-03-31T20:00", "2030-04-01T08:00", "2030-04-01T20:00"), at(bid, emptyList()))
        assertEquals(listOf("2030-03-31T20:00", "2030-04-01T08:00", "2030-04-01T20:00"), at(bid, listOf(dose("1", "2030-03-31"))))
        // Only while the medication is taken
        assertEquals(listOf("2030-03-31T08:00"), at(qd, emptyList(), mapOf("p" to Period(d("2030-01-01"), today)))); assertEquals(listOf("2030-04-01T08:00"), at(qd, emptyList(), mapOf("p" to Period(d("2030-04-01"), null))))
        assertEquals(emptyList<String>(), at(qd, emptyList(), mapOf("p" to Period.GONE))); assertEquals(emptyList<Due>(), DoseCore.dues(listOf(qd.copy(remind = false)), emptyList(), never, today))
        // Device was off until the evening: one notification, not two
        val s = ReminderCore.step(DoseCore.dues(listOf(bid), emptyList(), never, today), today.atTime(21, 0).atZone(berlin).toInstant().toEpochMilli(), berlin, emptySet(), 0, false)
        assertEquals(listOf("2030-03-31T20:00"), s.notify.map { it.at.toString() }); assertEquals(d("2030-04-01").atTime(8, 0).atZone(berlin).toInstant().toEpochMilli(), s.alarm)
    }

    @Test fun dailyRhythmAfterAnInduction() {
        val p = plan(Repeat(1, RepeatUnit.DAYS), induction = scheme)
        assertEquals(listOf("2030-01-01T08:00"), DoseCore.dues(listOf(p), emptyList(), emptyMap(), d("2030-01-03")).map { it.at.toString() })
        assertTrue(DoseCore.byClock(p, emptyList(), d("2030-02-13")))   // nothing recorded, but the induction is over
    }

    @Test fun abbreviationsAndTimes() {
        val day = Repeat(1, RepeatUnit.DAYS)
        assertEquals(listOf("qd", "bid", "tid", "qid", "5×/d"), (1..5).map { plan(day, it).code })
        assertEquals(listOf("q8w", "qw", "q3d", ""), listOf(weeks8, Repeat(1, RepeatUnit.WEEKS), Repeat(3, RepeatUnit.DAYS), Repeat()).map { plan(it).code })
        assertEquals(listOf("09:00"), plan().copy(times = emptyList()).clock.map { it.toString() }); assertEquals(listOf("09:00", "15:00", "21:00"), plan(day, 3).clock.map { it.toString() })
    }

    @Test fun reminderEndsWithTheMedication() {
        val p = plan(); val doses = listOf(dose("1", "2030-01-01"), dose("2", "2029-11-01")); val today = d("2030-01-02")
        assertEquals(listOf("p|2030-02-26T08:00"), DoseCore.dues(listOf(p), doses, emptyMap(), today).map { it.token })
        val ended = DoseCore.periods(listOf(p), emptyList(), listOf(hc.copy(end = d("2030-02-01"))), emptyMap())
        assertEquals(emptyList<Due>(), DoseCore.dues(listOf(p), doses, ended, today))
        // Health Connect not readable: what was known stays; readable without the medication: gone
        val none = emptyMap<String, Period>()
        assertEquals(ended, DoseCore.periods(listOf(p), emptyList(), null, ended)); assertEquals(none, DoseCore.periods(listOf(p), emptyList(), null, none))
        assertEquals(mapOf("p" to Period.GONE), DoseCore.periods(listOf(p), emptyList(), emptyList(), none))
        assertEquals(mapOf("p" to Period.GONE), DoseCore.periods(listOf(p.copy(refs = listOf("id1"))), listOf(own("id1", "A", "2030-01-01").copy(deleted = true)), null, none))
        assertEquals(mapOf("p" to Period(hc.start, null)), DoseCore.periods(listOf(p), emptyList(), listOf(hc), ended))
    }

    @Test fun severalRecordsOfOneMedicationShareTheirDoses() {
        val l = listOf(hc.copy(end = d("2030-02-01")), hc.copy(dosage = "x")); val meds = Med.all(l, emptyList()); val p = DoseCore.newPlan(meds[1], emptyList())
        val doses = listOf(Dose("1", p.id, d("2030-01-01")))
        for (m in meds) assertEquals(doses, DoseCore.log(m, meds, listOf(p), doses).doses)
        assertEquals(mapOf(p.id to Period(hc.start, null)), DoseCore.periods(listOf(p), emptyList(), l, emptyMap()))
    }

    @Test fun storageAndMissingFields() {
        val p = DosePlan("p", listOf("a", key), "A", Repeat(1, RepeatUnit.DAYS), true, listOf(LocalTime.of(8, 30), LocalTime.of(20, 0)), 2, Route.SC, scheme, modified = 3); val g = Dose("g", "p", d("2030-01-01"), Route.SC, 0, modified = 4)
        assertEquals(p, DosePlan.fromJson(DosePlan.toJson(p))); assertEquals(p.emptied(), DosePlan.fromJson(DosePlan.toJson(p.emptied())))
        assertEquals(g, Dose.fromJson(Dose.toJson(g))); assertEquals(g.emptied(), Dose.fromJson(Dose.toJson(g.emptied())))
        assertEquals(DosePlan("x", emptyList(), ""), DosePlan.fromJson(JSONObject("{\"id\":\"x\"}")))
        assertEquals(Dose("x", "", d("2030-01-01")), Dose.fromJson(JSONObject("{\"id\":\"x\",\"date\":\"2030-01-01\"}")))
        // Values of a newer version: left out, never guessed
        val n = DosePlan.fromJson(JSONObject("{\"id\":\"x\",\"n\":2,\"u\":\"moon\",\"route\":\"patch\",\"pd\":0,\"times\":[\"late\"],\"ind\":{\"s\":\"2030-01-01\",\"w\":[0,5,3]}}"))
        assertEquals(DosePlan("x", emptyList(), ""), n)
        assertEquals(Dose("x", "", d("2030-01-01")), Dose.fromJson(JSONObject("{\"id\":\"x\",\"date\":\"2030-01-01\",\"route\":\"patch\",\"pt\":-3}")))
    }

    @Test fun onlyLevelsOfOneSubstanceCount() {
        for (n in listOf("Adalimumab-Spiegel", "Adalimumab (Monitoring)", "adaLIMUmab [Mass/volume] in Serum")) assertEquals(n, "adalimumab", DrugLevel.measured(n))
        for (n in listOf("Anti-Adalimumab-AK", "Adalimumab-Antikörper", "Adalimumab-Ak (TNF-alpha-Ak)", "Adalimumab Ab [Units/volume]", "CRP", "Adalimumab/Infliximab")) assertNull(n, DrugLevel.measured(n))
        assertEquals("ustekinumab", DrugLevel.substance("Stelara 90 mg")); assertNull(DrugLevel.substance("Humira oder Stelara"))
    }

    @Test fun daysSinceTheLastDose() {
        val meds = Med.all(emptyList(), listOf(own("a", "Humira", "2030-01-01"), own("b", "Stelara", "2030-01-01")))
        val plans = meds.map { DoseCore.newPlan(it, emptyList()) }
        val doses = listOf(Dose("1", plans[0].id, d("2030-01-01")), Dose("2", plans[0].id, d("2030-01-15")), Dose("3", plans[1].id, d("2030-01-20")), Dose("4", plans[0].id, d("2030-01-21"), deleted = true))
        val days = DrugLevel.doseDays("Adalimumab-Spiegel", meds, plans, doses)
        assertEquals(listOf(d("2030-01-01"), d("2030-01-15")), days); assertEquals(emptyList<LocalDate>(), DrugLevel.doseDays("CRP", meds, plans, doses))
        assertEquals(DrugLevel.Since(7, false), DrugLevel.since(d("2030-01-22"), days))
        assertEquals(DrugLevel.Since(14, true), DrugLevel.since(d("2030-01-15"), days))
        assertEquals(DrugLevel.Since(null, true), DrugLevel.since(d("2030-01-01"), days))
        assertNull(DrugLevel.since(d("2029-12-31"), days))
    }

    @Test fun twiceAWeekGoesByFixedDays() {
        val mo = DayOfWeek.MONDAY; val th = DayOfWeek.THURSDAY
        assertEquals(listOf(mo, th), DosePlan.spread(mo, 2).toList()); assertEquals(listOf(mo, DayOfWeek.WEDNESDAY, DayOfWeek.FRIDAY), DosePlan.spread(mo, 3).toList())
        assertEquals(7, DosePlan.spread(th, 7).size); assertEquals(emptySet<DayOfWeek>(), DosePlan.spread(mo, 0))
        val p = plan(DosePlan.WEEKLY).copy(days = setOf(th, mo)); val none = emptyMap<String, Period>()   // 7 January 2030 is a Monday
        fun at(l: List<Dose>, today: String, periods: Map<String, Period> = none) = DoseCore.dues(listOf(p), l, periods, d(today)).also { x -> assertTrue(x.all { it.daily }) }.map { it.at.toLocalDate().toString() }
        // Needs no log, a missed day never piles up, and a recorded one is not announced again
        assertEquals(listOf("2030-01-07", "2030-01-10"), at(emptyList(), "2030-01-07")); assertEquals(listOf("2030-01-10"), at(emptyList(), "2030-01-08"))
        assertEquals(listOf("2030-01-10"), at(listOf(dose("1", "2030-01-07")), "2030-01-07"))
        assertEquals(listOf("2030-02-04"), at(emptyList(), "2030-01-08", mapOf("p" to Period(d("2030-02-01"), null))))
        fun next(l: List<Dose>, today: String, start: String = "2029-01-01", end: String? = null) = DoseCore.nextWeekday(p, l, d(today), d(start), end?.let(::d))?.toString()
        assertEquals("2030-01-07", next(emptyList(), "2030-01-07")); assertEquals("2030-01-10", next(listOf(dose("1", "2030-01-07")), "2030-01-07"))
        assertEquals("2030-02-04", next(emptyList(), "2030-01-07", start = "2030-02-01")); assertNull(next(emptyList(), "2030-01-08", end = "2030-01-09"))
        assertNull(DoseCore.nextWeekday(plan(), emptyList(), d("2030-01-07"), d("2029-01-01"), null))
        assertEquals(p, DosePlan.fromJson(DosePlan.toJson(p)))
        assertEquals(emptySet<DayOfWeek>(), DosePlan.fromJson(DosePlan.toJson(p.copy(every = weeks8))).days)   // days only with a weekly rhythm
    }

    @Test fun endedMedicationsAreNotCurrent() {
        val m = Med(null, "A", d("2030-01-01"), d("2030-02-01"))
        assertTrue(m.current(d("2030-02-01"))); assertFalse(m.current(d("2030-02-02"))); assertTrue(m.copy(end = null).current(d("2040-01-01")))
    }

    @Test fun dosesBeforeTheEntryAreRecordedAsPlanned() {
        // Entered five weeks after the start: weeks 0 and 2 are open, week 6 is still to come
        val p = plan(induction = scheme); val today = d("2030-02-05")
        fun open(l: List<Dose>, q: DosePlan = p, day: LocalDate = today, end: String? = null) = DoseCore.open(q, l, scheme.start, end?.let(::d), day).map { it.date.toString() to it.point }
        assertEquals(listOf("2030-01-01" to 0, "2030-01-15" to 2), open(emptyList())); assertEquals(listOf("2030-01-15" to 2), open(listOf(dose("a", "2030-01-01", 0))))
        assertEquals(emptyList<Any>(), open(listOf(dose("a", "2030-01-01", 0), dose("b", "2030-01-15", 2)))); assertEquals(listOf("2030-01-01" to 0), open(emptyList(), end = "2030-01-10"))
        // Without an induction the rhythm counts from the start of the medication
        assertEquals(listOf("2030-01-01", "2030-02-26"), open(emptyList(), plan(), d("2030-03-01")).map { it.first })
        assertEquals(d("2030-04-23"), DoseCore.firstDate(plan(), scheme.start, d("2030-03-01"))); assertEquals(d("2030-02-26"), DoseCore.firstDate(plan(), scheme.start, d("2030-02-26")))
        assertEquals(d("2030-05-01"), DoseCore.firstDate(plan(), d("2030-05-01"), today)); assertEquals(emptyList<Any>(), open(emptyList(), plan(Repeat(1, RepeatUnit.DAYS))))
        // A reminder never looks back
        assertEquals("2030-02-26T08:00", DoseCore.dues(listOf(plan()), emptyList(), mapOf("p" to Period(scheme.start, null)), today).single().at.toString())
    }

    @Test fun dosesOutsideThePlanDoNotMoveIt() {
        val l = listOf(dose("a", "2030-01-01")); val more = l + dose("x", "2030-01-20").copy(extra = true)
        assertEquals(next(plan(), *l.toTypedArray()), next(plan(), *more.toTypedArray()))
        val p = plan(induction = scheme); assertEquals(DoseCore.Next(d("2030-01-15"), 2), next(p, dose("a", "2030-01-01", 0), dose("x", "2030-04-02").copy(extra = true)))
        assertNull(DoseCore.log("p", listOf(p), emptyList()).dated(dose("x", "2030-01-15", 2).copy(extra = true), d("2030-01-15")).point)
        val x = Dose("x", "p", d("2030-01-20"), extra = true); assertEquals(x, Dose.fromJson(Dose.toJson(x)))
        // Also through a backup, and then without moving the next date
        val back = DoseLog.doses.fromBackup(DoseLog.doses.toBackup(more)).entries.map { it as Dose }
        assertEquals(more, back); assertEquals(next(plan(), *l.toTypedArray()), next(plan(), *back.toTypedArray()))
    }

    @Test fun appointmentReplacesOnlyItsOwnDate() {
        val at = d("2030-01-17").atTime(10, 30); val p = plan(induction = scheme).copy(calendar = true, appointment = Appointment(d("2030-01-15"), at)); val a = dose("a", "2030-01-01", 0)
        assertEquals(DoseCore.Next(d("2030-01-17"), 2, LocalTime.of(10, 30), d("2030-01-15")), next(p, a))
        assertEquals("2030-01-17T10:30", DoseCore.dues(listOf(p), listOf(a), emptyMap(), d("2030-01-10")).single().at.toString())
        assertEquals(emptyList<Any>(), DoseCore.open(p, listOf(a), scheme.start, null, d("2030-01-16"))); assertEquals(1, DoseCore.open(p, listOf(a), scheme.start, null, d("2030-01-17")).size)
        assertEquals(DoseCore.Next(d("2030-02-12"), 6), next(p, a, dose("b", "2030-01-17", 2)))   // over
        val dates = DoseCore.upcoming(p, listOf(a), Period(scheme.start, null), d("2030-01-02")).map { it.date.toString() }
        assertEquals(listOf("2030-01-17", "2030-02-12", "2030-04-09", "2030-06-04", "2030-07-30"), dates)
        assertEquals(listOf("2030-01-17"), DoseCore.upcoming(p, listOf(a), Period(scheme.start, d("2030-02-01")), d("2030-01-02")).map { it.date.toString() })
        assertEquals(emptyList<Any>(), DoseCore.upcoming(p, listOf(a), Period.GONE, d("2030-01-02"))); assertEquals(emptyList<Any>(), DoseCore.upcoming(p.copy(calendar = false), listOf(a), null, d("2030-01-02")))
        // Moved to after its planned day, with no dose recorded yet: still there in between, and the dates after it stay on the grid
        val q = plan().copy(appointment = Appointment(d("2030-02-26"), d("2030-03-04").atTime(9, 0)))
        assertEquals(listOf("2030-03-04", "2030-04-23"), DoseCore.preview(q, emptyList(), null, 2, DoseCore.firstDate(q, scheme.start, d("2030-02-28"))).map { it.date.toString() })
        assertEquals(p, DosePlan.fromJson(DosePlan.toJson(p)))
    }

    @Test fun firstDoseAfterTheInductionInItsOwnWeek() {
        val i = Induction(d("2030-01-01"), listOf(0, 4, 8), Route.IV, 12); val p = plan(Repeat(8, RepeatUnit.WEEKS), induction = i)
        val all = listOf(dose("a", "2030-01-01", 0), dose("b", "2030-01-29", 4), dose("c", "2030-02-26", 8))
        // Week 12, then every 8 weeks; the whole series is known from the first dose on
        assertEquals(DoseCore.Next(d("2030-03-26")), next(p, *all.toTypedArray()))
        assertEquals(listOf("2030-01-29", "2030-02-26", "2030-03-26", "2030-05-21"), DoseCore.preview(p, all.take(1), null, 4).map { it.date.toString() })
        assertEquals(listOf("2030-03-26", "2030-05-21"), DoseCore.preview(p, all, null, 2).map { it.date.toString() })
        // From its dose on the rhythm counts, also if it was given early or late
        assertEquals(d("2030-05-23"), next(p, *(all + dose("e", "2030-03-28")).toTypedArray())!!.date)
        assertEquals(d("2030-05-14"), next(p, *(all + dose("e", "2030-03-19")).toTypedArray())!!.date)
        assertNull(DoseCore.propose(p, all, d("2030-03-25")))
        // Without the entry as before
        assertEquals(d("2030-04-23"), next(p.copy(induction = i.copy(then = null)), *all.toTypedArray())!!.date)
        assertEquals(i, Induction.read(Induction.write(i))); assertNull(Induction.read(Induction.write(i.copy(then = 8)))!!.then)
        // A weekly rhythm on fixed days starts with it, not before
        val w = plan(DosePlan.WEEKLY, induction = i).copy(days = setOf(java.time.DayOfWeek.MONDAY))
        assertEquals(false, DoseCore.byClock(w, all, d("2030-03-10"))); assertEquals(true, DoseCore.byClock(w, all, d("2030-03-27")))
        // … and is reminded of on its own date, a Tuesday
        fun due(p: DosePlan, l: List<Dose>, day: String) = DoseCore.dues(listOf(p), l, mapOf("p" to Period(i.start, null)), d(day)).map { it.at.toLocalDate().toString() }
        assertEquals(listOf("2030-03-26"), due(w, all, "2030-03-26")); assertEquals(listOf("2030-04-01"), due(w, all + dose("e", "2030-03-26"), "2030-03-26"))
        // Daily afterwards, begun a week early: nothing is open, it goes by the clock
        val daily = plan(Repeat(1, RepeatUnit.DAYS), induction = i); val early = all + dose("e", "2030-03-19")
        assertEquals(true, DoseCore.byClock(daily, early, d("2030-03-24"))); assertEquals(emptyList<Any>(), DoseCore.open(daily, early, i.start, null, d("2030-03-24")))
        // The last point entered twice, by two devices, is not the first dose after it
        val twice = all.dropLast(1) + dose("c", "2030-02-27", 8) + dose("c2", "2030-02-27", 8)
        assertEquals(d("2030-03-26"), next(p, *twice.toTypedArray())!!.date)
    }
}
