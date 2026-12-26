package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZonedDateTime
import java.time.ZoneId

class StoolDataTest {
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun ms(s: String) = ZonedDateTime.parse(s).toInstant().toEpochMilli()
    private fun st(id: String, t: Long, b: Int = 4, blood: Boolean = false, note: String = "", mod: Long = 1000, del: Boolean = false, mucus: Boolean = false) =
        StoolEntry(id, t, "Europe/Berlin", b, blood, note, mod, del, mucus)
    private fun sy(id: String, t: Long, c: String = "Bauchschmerz", i: Int = 1, note: String = "", mod: Long = 1000, del: Boolean = false) =
        SymptomEntry(id, t, "Europe/Berlin", c, i, note, mod, del)

    private val t0 = ms("2026-03-05T08:12:00+01:00[Europe/Berlin]")

    @Test fun csvRoundTripStools() {
        val l = listOf(
            st("a", t0, 6, true, "Notiz, mit Komma"),
            st("b", t0 + 3600_000, 3, false, "Zeile1\nZeile2 \"zitiert\"", 5000, true),
            st("c", t0 + 1, 1, false, "äöü ß"),
        )
        val text = StoolCsv.writeStools(l)
        assertTrue(text.startsWith(StoolCsv.STOOL_HEADER + "\n"))
        val p = StoolCsv.parseStools(text)
        assertEquals(0, p.skipped)
        assertEquals(l.sortedBy { it.time }, p.entries)
    }

    @Test fun csvRoundTripWithMucus() {
        val l = listOf(st("a", t0, 6, true, "x", mucus = true), st("b", t0 + 1, 3, false, mucus = true), st("c", t0 + 2, 2))
        val text = StoolCsv.writeStools(l)
        assertTrue(StoolCsv.STOOL_HEADER.contains(",geloescht,mucus,"))
        assertTrue(text.startsWith(StoolCsv.STOOL_HEADER + "\n"))
        assertEquals(l, StoolCsv.parseStools(text).entries)
    }

    @Test fun oldCsvWithoutMucusColumnParses() {
        val text = "id,zeit_iso8601_mit_zone,bristol,blut,notiz,geaendert,geloescht\n" +
            "a,2026-03-05T08:12:00+01:00[Europe/Berlin],5,1,n,10,0\n" +
            "b,2026-03-05T09:12:00+01:00[Europe/Berlin],4,0,,11\n"
        val p = StoolCsv.parseStools(text)
        assertEquals(0, p.skipped)
        assertEquals(listOf(false, false), p.entries.map { it.mucus })
        assertTrue(p.entries[0].blood)
    }

    @Test fun extraUnknownColumnsAreIgnored() {
        val text = "id,zeit_iso8601_mit_zone,bristol,blut,notiz,geaendert,geloescht,mucus,zukunft\n" +
            "a,2026-03-05T08:12:00+01:00[Europe/Berlin],5,0,,10,0,1,xyz\n"
        val p = StoolCsv.parseStools(text)
        assertEquals(0, p.skipped); assertTrue(p.entries.single().mucus)
    }

    @Test fun mucusEditWinsMergeByModified() {
        val old = st("a", t0, mod = 1000); val upd = old.copy(mucus = true, modified = 2000)
        assertTrue(mergeStools(listOf(old), listOf(upd), 3000).single().mucus)
        assertTrue(mergeStools(listOf(upd), listOf(old), 3000).single().mucus)
    }

    @Test fun csvRoundTripSymptoms() {
        val l = listOf(sy("x", t0, "Müdigkeit", 3, "a,b"), sy("y", t0 + 5, "Eigene \"Kat\"", 2, "", 7, true))
        val p = StoolCsv.parseSymptoms(StoolCsv.writeSymptoms(l))
        assertEquals(0, p.skipped)
        assertEquals(l, p.entries)
    }

    @Test fun timeFormatKeepsZoneAndInstant() {
        // DST changeover day: same offset text, but the region is preserved
        val t = ms("2026-03-29T03:30:00+02:00[Europe/Berlin]")
        val s = StoolCsv.formatTime(t, "Europe/Berlin")
        assertEquals("2026-03-29T03:30:00+02:00[Europe/Berlin]", s)
        assertEquals(t to "Europe/Berlin", StoolCsv.parseTime(s))
        assertEquals(t to "+02:00", StoolCsv.parseTime("2026-03-29T03:30:00+02:00"))
        assertEquals(ms("2026-01-01T12:00:00Z") to "Z", StoolCsv.parseTime("2026-01-01T12:00:00Z"))
        assertNull(StoolCsv.parseTime("gestern"))
    }

    @Test fun parserToleratesCrlfBomCommentsAndBlankLines() {
        val text = "﻿# BM\r\n${StoolCsv.STOOL_HEADER}\r\n\r\n" +
            "a,2026-03-05T08:12:00+01:00[Europe/Berlin],5,ja,\"x\r\ny\",100,0\r\n"
        val p = StoolCsv.parseStools(text)
        assertEquals(1, p.entries.size)
        assertEquals(0, p.skipped)
        val e = p.entries[0]
        assertTrue(e.blood); assertEquals("x\r\ny", e.note); assertEquals(5, e.bristol)
    }

    @Test fun invalidRowsAreSkippedAndCounted() {
        val text = StoolCsv.STOOL_HEADER + "\n" +
            "a,2026-03-05T08:12:00+01:00,9,0,,1,0\n" +        // Bristol 9
            "b,kaputt,4,0,,1,0\n" +                            // time
            "c,2026-03-05T08:12:00+01:00,4,0,,abc,0\n" +       // modified
            "d,2026-03-05T08:12:00+01:00\n" +                  // too short
            "e,2026-03-05T08:12:00+01:00,4,0,,1,0\n"
        val p = StoolCsv.parseStools(text)
        assertEquals(listOf("e"), p.entries.map { it.id })
        assertEquals(4, p.skipped)
        val q = StoolCsv.parseSymptoms(StoolCsv.SYMPTOM_HEADER + "\nf,2026-03-05T08:12:00+01:00,Fieber,4,,1,0\n")
        assertEquals(1, q.skipped)
    }

    @Test fun emptyTextParsesToNothing() {
        assertEquals(0, StoolCsv.parseStools("").entries.size)
        assertEquals(0, StoolCsv.parseStools(StoolCsv.STOOL_HEADER + "\n").skipped)
    }

    @Test fun mergeLargerModifiedWins() {
        val local = listOf(st("a", t0, 4, mod = 10), st("b", t0 + 1, 5, mod = 50))
        val csv = listOf(st("a", t0, 6, mod = 20), st("b", t0 + 1, 2, mod = 40), st("c", t0 + 2, 3, mod = 5))
        val m = mergeStools(local, csv, now = 100)
        assertEquals(listOf(6, 5, 3), m.map { it.bristol })
        assertEquals(listOf("a", "b", "c"), m.map { it.id })
    }

    @Test fun mergeTieKeepsLocal() {
        val m = mergeStools(listOf(st("a", t0, 4, mod = 10)), listOf(st("a", t0, 6, mod = 10)), now = 100)
        assertEquals(4, m[0].bristol)
    }

    @Test fun tombstoneWinsOverOlderEditAndLosesToNewerEdit() {
        val del = st("a", t0, 4, mod = 200, del = true)
        assertTrue(mergeStools(listOf(st("a", t0, 4, mod = 100)), listOf(del), now = 300)[0].deleted)
        assertFalse(mergeStools(listOf(del), listOf(st("a", t0, 4, mod = 250)), now = 300)[0].deleted)
    }

    @Test fun tombstonesLoseTheirContentAfter30Days() {
        val day = 86_400_000L
        val now = 1_000 * day
        val old = st("old", t0, mod = now - 31 * day, del = true)
        val young = st("young", t0 + 1, mod = now - 29 * day, del = true)
        val oldLive = st("live", t0 + 2, mod = now - 400 * day)
        val m = mergeStools(listOf(old, young, oldLive), emptyList(), now)
        assertEquals(setOf("old", "young", "live"), m.map { it.id }.toSet())
        val gone = m.first { it.id == "old" }
        assertEquals(old.emptied(), gone); assertTrue(gone.isEmptied); assertFalse(m.first { it.id == "young" }.isEmptied)
        // Survives the CSV, and a device that was off for long does not bring the entry back
        assertEquals(gone, StoolCsv.parseStools(StoolCsv.writeStools(listOf(gone))).entries.single())
        assertTrue(mergeStools(m, listOf(old.copy(deleted = false, modified = old.modified - 1)), now).first { it.id == "old" }.isEmptied)
    }

    @Test fun mergeSymptomsWorksToo() {
        val m = mergeSymptoms(listOf(sy("a", t0, mod = 1)), listOf(sy("a", t0, "Fieber", 2, mod = 2), sy("b", t0 - 5, mod = 1)), now = 10)
        assertEquals(listOf("b", "a"), m.map { it.id })
        assertEquals("Fieber", m[1].category)
    }

    @Test fun defaultCategories() {
        assertEquals(listOf("Bauchschmerz", "Blähungen", "Stuhldrang", "Übelkeit", "Müdigkeit", "Gelenkschmerz", "Fieber", "Blut", "Schleim"),
            StoolDefaults.SYMPTOM_CATEGORIES)
        assertEquals(7, BristolHelp.TYPES.distinct().size)
        // Every built-in category has a text in the app's language; own ones are shown as typed
        assertEquals(StoolDefaults.SYMPTOM_CATEGORIES.size, StoolDefaults.SYMPTOM_CATEGORIES.mapNotNull(StoolDefaults::labelRes).distinct().size)
        assertEquals(null, StoolDefaults.labelRes("Kopfschmerz"))
        assertNotNull(zoneOrDefault("Quatsch/Zone"))
    }
}
