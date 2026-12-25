package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Combined PDF: date and laboratory per page, blocks per (laboratory, collection). Invented values. */
class ImportGroupsTest {
    private fun row(n: String) = BefundRow(1, n, "1", "", "1 - 2", "mg/dl")
    private fun page(ab: String, lab: String, vararg names: String) = BefundPage(ab, names.map(::row), emptyList(), labor = lab)

    @Test fun pagesKeepOwnDateAndLabAndInherit() {
        val pages = listOf(
            page("05.03.2026", "Labor Eins", "A", "B"),
            page("", "", "C"),                                   // following page without a header → inherits, marked
            page("06.04.2026", "Labor Zwei", "D"),
        )
        val rows = ImportGroups.assign(listOf(pages), "Labor Drei") { emptyList() }
        assertEquals(listOf("05.03.2026", "05.03.2026", "05.03.2026", "06.04.2026"), rows.map { it.abnahme })
        assertEquals("Labor Eins", rows[2].labor); assertTrue(rows[2].kopfGeerbt); assertFalse(rows[0].kopfGeerbt)
        assertEquals(listOf(0..2, 3..3), ImportGroups.blocks(rows))
        assertEquals(2, ImportGroups.groups(rows).size)
    }

    @Test fun defaultLabWhenNothingDetectedAndSeparateFilesDoNotInherit() {
        val rows = ImportGroups.assign(listOf(listOf(page("17.02.2026", "", "X")), listOf(page("", "", "Y"))), "Labor Drei") { emptyList() }
        assertEquals("Labor Drei", rows[0].labor)
        assertEquals("", rows[1].abnahme)                      // other file: no date inherited
        assertEquals(1, rows[1].quelle)
    }

    @Test fun derivedRowsFollowTheirBlock() {
        val pages = listOf(page("01.01.2026", "L1", "A"), page("02.01.2026", "L1", "B"))
        val rows = ImportGroups.assign(listOf(pages), "L") { part -> listOf(row("abgeleitet " + part.first().name)) }
        assertEquals(listOf("A", "abgeleitet A", "B", "abgeleitet B"), rows.map { it.name })
        assertEquals("02.01.2026", rows[3].abnahme)
    }

    @Test fun labDetection() {
        fun w(vararg t: String) = t.mapIndexed { i, s -> OcrWord(s, i * 100f, 0f, i * 100f + 80f, 20f) }
        assertEquals("synlab", LabDetect.detect(w("SYNLAB", "MVZ", "Musterstadt")))
        assertEquals("LADR", LabDetect.detect(w("LADR", "/", "MVZ", "Musterstadt")))
        assertEquals("", LabDetect.detect(w("Sehr", "geehrter", "Herr")))
    }
}
