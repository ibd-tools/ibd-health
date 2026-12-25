package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportBlocksTest {
    private fun row(name: String = "Testwert", wert: String = "1", date: String = "03.01.2026", lab: String = "Labor A", guessed: Boolean = false) =
        BefundRow(1, name, wert, "", "", "", abnahme = date, labor = lab, datumGeraten = guessed)

    @Test fun completeRowsAreNotBlocked() {
        assertTrue(ImportBlocks.of(listOf(row(), row())).isEmpty())
    }

    @Test fun namesRowForEmptyNameAndValue() {
        val b = ImportBlocks.of(listOf(row(), row(wert = " "), row(name = "")))
        assertEquals(listOf(2), b[ImportBlocks.Kind.VALUE])
        assertEquals(listOf(3), b[ImportBlocks.Kind.NAME])
    }

    @Test fun namesReportForDateAndLab() {
        val b = ImportBlocks.of(listOf(row(), row(date = "3.1.2026"), row(lab = ""), row(lab = "Labor B", guessed = true)))
        assertEquals(listOf(2), b[ImportBlocks.Kind.DATE])
        assertEquals(listOf(3), b[ImportBlocks.Kind.LAB])
        assertEquals(listOf(4), b[ImportBlocks.Kind.DATE_GUESSED])
    }

    @Test fun countsBackupEntriesThatHealthConnectLacks() {
        val a = """{"id":"a"}"""; val b = """{"id":"b"}"""
        assertEquals(2, BackupRestore.missingIn(listOf(a, b), emptyList()))
        assertEquals(1, BackupRestore.missingIn(listOf(a, b), listOf(a)))
        assertEquals(0, BackupRestore.missingIn(listOf(a), listOf(b, a)))
    }

    @Test fun parserTextsFallBackToGermanAndFollowTheResolver() {
        assertEquals("Seite 2: x", ParserText.page(2, "x"))
        assertEquals("Texterkennung unsicher (40 %)", ParserText.of(ParserText.Msg.LOW_CONFIDENCE, 40))
        ParserText.resolve = { res, args -> "$res:${args.size}" }
        try { assertEquals("${ParserText.Msg.PAGE.res}:2", ParserText.page(2, "x")) } finally { ParserText.resolve = null }
    }
}
