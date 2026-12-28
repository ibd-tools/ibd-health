package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FlareDataTest {
    private val d = LocalDate.of(2026, 3, 5)
    private fun f(id: String, s: LocalDate = d, e: LocalDate? = d.plusDays(9), sev: Int = 2, k: Set<FlareKind> = setOf(FlareKind.LABOR),
                  note: String = "", mod: Long = 1000, del: Boolean = false) = Flare(id, s, e, sev, k, note, mod, del)

    private class MemIo : StoolIo {
        val m = HashMap<String, String>()
        override fun read(name: String) = m[name]
        override fun write(name: String, text: String) { m[name] = text }
    }

    @Test fun csvRoundTripWithQuotesAndOpenEnd() {
        val l = listOf(
            f("a", note = "Komma, \"Zitat\"\nZeile 2"),
            f("b", d.plusDays(30), null, 3, setOf(FlareKind.ENDOSKOPISCH), "äöü", 5000, true),
            f("c", d.minusDays(100), d.minusDays(90), 1, setOf(FlareKind.SYMPTOMATISCH)),
        )
        val text = FlareCsv.write(l)
        assertTrue(text.startsWith(FlareCsv.HEADER + "\n"))
        val p = FlareCsv.parse(text)
        assertEquals(0, p.skipped)
        assertEquals(l.sortedBy { it.start }, p.entries)
        assertNull(p.entries.first { it.id == "b" }.end)
        assertTrue(text.contains(",endoskopisch,"))
    }

    @Test fun parseSkipsBadRowsAndSwapsReversed() {
        val text = FlareCsv.HEADER + "\nx,2026-03-10,2026-03-01,2,labor,,10,0\nbad,nodate,,2,labor,,10,0\ny,2026-03-01,,9,labor,,10,0\nz,2026-03-01,,1,unbekannt,,10,0\n"
        val p = FlareCsv.parse(text)
        assertEquals(3, p.skipped)
        assertEquals(LocalDate.of(2026, 3, 1), p.entries.single().start)
        assertEquals(LocalDate.of(2026, 3, 10), p.entries.single().end)
    }

    @Test fun mergeLatestModifiedAndTombstones() {
        val now = 1_000_000_000_000L
        val local = listOf(f("a", mod = now - 10), f("b", mod = now - 10), f("old", mod = now - 100 * 86_400_000L, del = true))
        val csv = listOf(f("a", sev = 3, mod = now - 5), f("b", sev = 1, mod = now - 20), f("n", mod = now - 1))
        val m = mergeFlares(local, csv, now)
        assertEquals(listOf("a", "b", "n"), m.filter { !it.deleted }.map { it.id }.sorted())
        assertTrue(m.first { it.id == "old" }.isEmptied)
        assertEquals(3, m.first { it.id == "a" }.severity)
        assertEquals(2, m.first { it.id == "b" }.severity)
        val del = mergeFlares(listOf(f("a", mod = 10)), listOf(f("a", mod = 20, del = true)), now)
        assertTrue(del.isEmpty() || del.single().deleted)
        val del2 = mergeFlares(listOf(f("a", mod = now - 10)), listOf(f("a", mod = now - 5, del = true)), now)
        assertTrue(del2.single().deleted)
    }

    @Test fun validationSwapsAndClosed() {
        val r = f("r", s = d, e = d.minusDays(3)).normalized()
        assertEquals(d.minusDays(3), r.start); assertEquals(d, r.end)
        val open = f("o", e = null)
        assertTrue(open.isOpen)
        val today = d.plusDays(4)
        assertEquals(today, open.closed(today).end)
        assertEquals(5, open.days(today))
        assertEquals(d, open.closed(d.minusDays(2)).end)   // start in the future
        assertEquals(10, f("x").days(today))
        assertTrue(open.contains(today, today)); assertFalse(open.contains(today.plusDays(1), today))
    }

    @Test fun periodsSortedNoDeletedOverlapAllowed() {
        val l = listOf(f("b", d.plusDays(2), d.plusDays(20)), f("a", d, d.plusDays(10)), f("x", d.minusDays(5), del = true))
        assertEquals(listOf("a", "b"), periodsOf(l).map { it.id })
    }

    @Test fun coreStoresDeletesUndoesAndEnds() {
        var t = 1000L
        val io = MemIo()
        val c = FlareCore(io, { t })
        val a = c.add(d, null, 2, setOf(FlareKind.LABOR), "n", "id1")!!
        assertEquals(1, c.periods().size)
        t = 500  // clock goes back: modified stays strictly increasing
        assertNull(c.endFlare("id1", d.minusDays(2)))      // end before start: rejected
        assertNull(c.periods().single().end)
        val e = c.endFlare("id1", d.plusDays(2))!!
        assertEquals(d, e.start); assertEquals(d.plusDays(2), e.end)
        assertTrue(e.modified > a.modified)
        assertTrue(c.delete("id1")); assertTrue(c.periods().isEmpty()); assertEquals(1, c.all().size)
        assertTrue(c.undoDelete("id1")); assertEquals(1, c.periods().size)
        val c2 = FlareCore(io, { t })
        assertEquals(c.periods(), c2.periods())
    }

    @Test fun endBeforeStartRejectedOnAddAndUpdate() {
        val io = MemIo()
        val c = FlareCore(io, { 1000 })
        assertNull(c.add(d, d.minusDays(1), 2, setOf(FlareKind.LABOR), "", "x"))
        assertTrue(c.all().isEmpty()); assertTrue(io.m.isEmpty())
        val a = c.add(d, d.plusDays(1), 2, setOf(FlareKind.LABOR), "", "a")!!
        assertNull(c.update(a.copy(end = d.minusDays(5))))
        assertEquals(d.plusDays(1), c.periods().single().end)
        assertEquals(R.string.flare_data_end_before_start, FlareDefaults.validate(d, d.minusDays(1)))
        assertNull(FlareDefaults.validate(d, d)); assertNull(FlareDefaults.validate(d, null))
    }

    @Test fun runningDecidesEnd() {
        assertNull(FlareDefaults.resolveEnd(true, d))
        assertEquals(d, FlareDefaults.resolveEnd(false, d))
    }

    @Test fun corruptFlareFileBackedUpAndNotOverwritten() {
        val io = MemIo(); io.m["schuebe.json"] = "{kaputt"
        val c = FlareCore(io, { 1000 })
        assertTrue(c.periods().isEmpty()); assertNotNull(c.loadError)
        assertEquals("{kaputt", io.m[io.m.keys.single { it.startsWith("schuebe.json.defekt-") }])
        val good = FlareCore.toJson(f("g")); val io2 = MemIo()
        io2.m["schuebe.json"] = """{"v":1,"entries":[$good,{"id":"q"}]}"""
        val c2 = FlareCore(io2, { 1000 })
        assertEquals(listOf("g"), c2.periods().map { it.id })
        assertTrue(io2.m.keys.any { it.startsWith("schuebe.json.defekt-") })
    }

    @Test fun severalKindsAndFilesOfOtherVersions() {
        val both = f("a", k = setOf(FlareKind.ENDOSKOPISCH, FlareKind.LABOR))
        assertEquals(both, FlareCsv.parse(FlareCsv.write(listOf(both))).entries.single()); assertEquals(both, FlareCore.fromJson(FlareCore.toJson(both)))
        // Versions with a single kind find a valid one in the old place, and what they write is still read
        assertEquals("labor", FlareCore.toJson(both).getString("k")); assertTrue(FlareCsv.write(listOf(both)).contains(",labor,,1000,0,labor+endoskopisch"))
        assertEquals(setOf(FlareKind.ENDOSKOPISCH), FlareCsv.parse("a,2026-03-01,,1,endoskopisch,,10,0\n").entries.single().kinds)
        assertEquals(setOf(FlareKind.ENDOSKOPISCH), FlareCore.fromJson(FlareCore.toJson(both).put("k", "endoskopisch").apply { remove("ks") }).kinds)
        assertEquals(setOf(FlareKind.LABOR), FlareKind.fromTokens("neu+labor"))
    }

    @Test fun histologyAndImagingLeaveAKnownKindForOlderVersions() {
        val both = f("a", k = setOf(FlareKind.BILDGEBUNG, FlareKind.HISTOLOGISCH)); val csv = FlareCsv.write(listOf(both))
        assertEquals(both, FlareCsv.parse(csv).entries.single()); assertEquals(both, FlareCore.fromJson(FlareCore.toJson(both)))
        assertTrue(csv.contains(",endoskopisch,,1000,0,histologisch+bildgebung")); assertEquals("endoskopisch", FlareCore.toJson(both).getString("k"))
        assertEquals("labor", FlareKind.legacy(setOf(FlareKind.BILDGEBUNG, FlareKind.LABOR)))
        // Only kinds of a later version: the flare stays, with the kind from the old place
        val later = csv.replace("histologisch+bildgebung", "neu+neuer")
        assertEquals(setOf(FlareKind.ENDOSKOPISCH), FlareCsv.parse(later).entries.single().kinds)
    }
}
