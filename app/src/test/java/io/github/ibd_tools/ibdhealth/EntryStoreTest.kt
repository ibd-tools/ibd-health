package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset

class EntryStoreTest {
    private class Mem : StoolIo { val m = HashMap<String, String>(); override fun read(name: String) = m[name]; override fun write(name: String, text: String) { m[name] = text } }
    private val day = 86_400_000L
    private fun d(s: String) = LocalDate.parse(s)
    private fun th(id: String, name: String, start: String, end: String? = null) = TherapyEntry(id, name, "10 mg", d(start), end?.let(::d), 0)

    @Test fun therapiesPersistAndMerge() {
        val io = Mem(); var now = 1000L; val c = TherapyEntry.core(io) { now }
        assertTrue(c.put(th("a", "Medikament A", "2030-01-05"))); now = 2000
        assertTrue(c.put(c.all().single().copy(end = d("2030-02-01"))))
        assertEquals(d("2030-02-01"), TherapyEntry.core(io) { now }.all().single().end)
        c.delete("a"); assertTrue(c.visible().isEmpty()); c.undoDelete("a"); assertEquals(1, c.visible().size)
        c.merge(listOf(th("a", "alt", "2030-01-05").copy(modified = 1), th("b", "Medikament B", "2030-03-01").copy(modified = 1)))
        assertEquals(listOf("Medikament B", "Medikament A"), c.visible().map { it.name })
    }

    @Test fun ownTherapyReplacesSameNameAndStart() {
        val hc = listOf(Therapy("Medikament A", d("2030-01-05"), null, "alt"), Therapy("Medikament A", d("2029-01-05"), null, ""))
        val r = TherapyEntry.combine(hc, listOf(th("x", " medikament a", "2030-01-05"), th("y", "weg", "2030-01-01").copy(deleted = true)))
        assertEquals(listOf("" to d("2029-01-05"), "10 mg" to d("2030-01-05")), r.map { it.dosage to it.start })
    }

    @Test fun documentsKeepOnlySafeFileNames() {
        val n = DocumentFiles.newName("pdf")
        val e = DocEntry("i", d("2030-01-05"), DocCategory.MRI, "t", "", listOf(n, "../x.pdf"), 7)
        assertEquals(e.copy(files = listOf(n)), DocEntry.fromJson(DocEntry.toJson(e)))
        assertEquals(DocCategory.OTHER, DocCategory.of("neu"))
    }

    @Test fun documentFilesExpireAfterThirtyDays() {
        val now = 1_900_000_000_000L; val (a, b, c, o, y) = List(5) { DocumentFiles.newName("jpg") }
        fun e(id: String, f: String, m: Long, del: Boolean) = DocEntry(id, d("2030-01-01"), DocCategory.OTHER, "", "", listOf(f), m, del)
        val l = listOf(e("1", a, now - 90 * day, false), e("2", b, now - 29 * day, true), e("3", c, now - 31 * day, true))
        val files = listOf(a, b, c, o).map { it to now - 100 * day } + (y to now - 1000) + ("fremd.txt" to 5L)
        assertEquals(setOf(c, o), DocumentFiles.expired(l, files, now).toSet())
    }

    @Test fun trashTouchesOnlyOwnOldFiles() {
        val now = 1_900_000_000_000L
        assertTrue(Trash.removable("befund_2030-01-05_2_s1.jpg", now - 31 * day, now))
        assertFalse(Trash.removable("befund_2030-01-05.csv", now - 30 * day, now))
        assertFalse(Trash.removable("befund_2030-01-05.csv", 0, now))
        assertFalse(Trash.removable("Urlaub.jpg", now - 400 * day, now)); assertFalse(Trash.removable(null, 1, now))
    }

    @Test fun autoBackupScheduleAndRetention() {
        val now = 1_900_000_000_000L
        assertTrue(AutoBackup.due(0, 7, now)); assertFalse(AutoBackup.due(now - 3 * day, 7, now)); assertTrue(AutoBackup.due(now - 7 * day, 7, now))
        assertTrue(AutoBackup.due(now + day, 7, now))   // clock was wrong
        fun f(day: String, id: String = "abc123") = "ibd-health-auto-$id-$day.ibdbackup"
        val own = listOf("2030-02-01", "2030-02-02", "2030-02-03", "2030-02-04", "2030-02-05", "2030-02-05_2").map(::f)
        val old = f("2030-01-20"); val older = f("2030-01-10")
        val others = own.map { it.replace("abc123", "ffffff") } + "ibd-health-2029-01-01.ibdbackup" + "x.txt"
        assertEquals(setOf(own[0], older), AutoBackup.surplus(own + old + older + others, "abc123", own.last()).toSet())   // last of January stays
        assertFalse(own[0] in AutoBackup.surplus(own, "abc123", own[0]))   // just written, clock was wrong
        val part = listOf("01", "02", "03").map { f("2030-02-$it-unvollstaendig") }
        assertEquals(listOf(part[0]), AutoBackup.surplus(part + own.takeLast(2), "abc123", part[2]))
    }

    @Test fun lockOnEveryReturn() {
        val s = LockState(); assertTrue(s.mustUnlock(0)); s.left(10); assertTrue(s.mustUnlock(20))
        s.unlock(); assertFalse(s.mustUnlock(100)); s.left(1000); assertFalse(s.mustUnlock(1500)); s.left(2000); assertTrue(s.mustUnlock(5000))
        // Waiting for a file picker: up to a minute, and only for this one absence
        s.unlock(); s.awaitResult(); s.left(10_000); assertFalse(s.mustUnlock(70_000)); s.left(71_000); assertTrue(s.mustUnlock(75_000))
        s.unlock(); s.awaitResult(); s.left(80_000); assertTrue(s.mustUnlock(140_001))
    }

    @Test fun draftRoundTrip() {
        val r = BefundRow(1, "Ferritin", "55", "+", "20 - 50", "ng/ml", "5S", "Ferritin", "k", "b", "05.03.2030", "Labor A", 0, true, true, "56", true)
        val x = ImportDraftJson.Draft(9, listOf(r), listOf(ImportDraftJson.Source("1_0", "application/pdf")))
        assertEquals(x, ImportDraftJson.read(ImportDraftJson.write(x)))
    }

    @Test fun doctorSummaryCountsOnlyThePeriod() {
        val from = d("2030-01-01"); val to = d("2030-02-28")
        fun t(s: String) = d(s).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        fun st(s: String, b: Int, blood: Boolean = false, del: Boolean = false) = StoolEntry("$s$b$del", t(s), "UTC", b, blood, "", 1, del)
        val m = DoctorSummary.stools(listOf(st("2030-01-02", 4), st("2030-01-02", 6, true), st("2030-01-03", 7, true), st("2030-01-04", 7, del = true), st("2029-12-31", 7)), from, to).single()
        assertEquals(DoctorSummary.StoolMonth(YearMonth.of(2030, 1), 2, 3, 2, 2), m); assertEquals(1.5, m.perDay!!, 1e-9)
        fun p(s: String, v: Double, f: String? = null) = LabPoint(d(s), v, null, "$v", null, 5.0, f)
        val crp = LabSeries("c", "CRP", null, "mg/l", emptyList(), listOf(p("2029-01-01", 9.0), p("2030-01-05", 2.0)))
        val other = LabSeries("n", "Natrium", null, "mmol/l", emptyList(), listOf(p("2030-01-05", 2.0)))
        val high = LabSeries("k", "Kalium", null, "mmol/l", emptyList(), listOf(p("2030-01-05", 9.0)))
        val keys = DoctorSummary.preselect(listOf(crp, other, high), from, to); assertEquals(setOf("c", "k"), keys)
        val row = DoctorSummary.labs(listOf(crp, other), keys, from, to).single(); assertEquals("≤ 5", row.ref); assertEquals(1, row.points.size)
        val open = Flare("f", d("2029-06-01"), null, 2, setOf(FlareKind.LABOR), "", 1)
        assertEquals(listOf(open), DoctorSummary.flares(listOf(open, open.copy(id = "g", end = d("2029-07-01"))), from, to))
    }

    @Test fun longTermChoiceIsKept() {
        val e = th("a", "Mittel X", "2030-01-05")
        for (v in listOf(null, true, false)) {
            val r = TherapyEntry.fromJson(TherapyEntry.toJson(e.copy(longTerm = v)))
            assertEquals(v, r.longTerm); assertEquals(v, TherapyEntry.combine(emptyList(), listOf(r)).single().longTerm)
        }
    }

    @Test fun formIsKeptAndSeparatesEntriesOfTheSameSubstance() {
        val oral = th("a", "Mittel X", "2030-01-05").copy(form = Route.ORAL, longTerm = true)
        val rectal = oral.copy(id = "b", form = Route.SUPPOSITORY, longTerm = false)
        val both = TherapyEntry.combine(emptyList(), listOf(oral, rectal).map { TherapyEntry.fromJson(TherapyEntry.toJson(it)) })
        assertEquals(listOf(Route.ORAL to true, Route.SUPPOSITORY to false), both.map { it.form to it.longTerm })
        assertEquals(null, TherapyEntry.fromJson(TherapyEntry.toJson(oral.copy(form = null))).form)
        assertEquals(Route.entries, Route.entries.map { Route.of(it.token) })
        assertEquals(false, Stats.isMaintenanceName("Mesalazin"))   // never long-term on its own, only if the user says so
    }
}
