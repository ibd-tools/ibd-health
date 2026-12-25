package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ManualEntryTest {
    private fun pt(d: String, lab: String?, lo: Double?, hi: Double?) =
        LabPoint(LocalDate.parse(d), 1.0, null, "1", lo, hi, null, lab)
    private fun series(vararg p: LabPoint) = LabSeries("k", "Testwert", null, "mg/dl", emptyList(), p.toList())

    @Test fun refFormats() {
        assertEquals("1.5 - 10", ManualEntry.refString(pt("2024-01-01", null, 1.5, 10.0)))
        assertEquals("≤ 5", ManualEntry.refString(pt("2024-01-01", null, null, 5.0)))
        assertEquals("> 8", ManualEntry.refString(pt("2024-01-01", null, 8.0, null)))
        assertEquals("", ManualEntry.refString(pt("2024-01-01", null, null, null)))
        for (p in listOf(pt("2024-01-01", null, 1.5, 10.0), pt("2024-01-01", null, null, 5.0), pt("2024-01-01", null, 8.0, null)))
            assertNotNull(ManualEntry.refString(p), ParamMatcher.parseRef(ManualEntry.refString(p)))
    }

    @Test fun prefillPrefersSameLab() {
        val s = series(pt("2023-01-01", "Labor A", 1.0, 2.0), pt("2024-01-01", "Labor B", null, 9.0), pt("2024-06-01", "Labor B", null, null))
        assertEquals(ManualEntry.Prefill("mg/dl", "1 - 2", "Labor A"), ManualEntry.prefill(s, "labor a (Berlin)"))
        assertEquals(ManualEntry.Prefill("mg/dl", "≤ 9", "Labor B"), ManualEntry.prefill(s, "Labor B"))
        assertEquals(ManualEntry.Prefill("mg/dl", "≤ 9", "Labor B"), ManualEntry.prefill(s, "Anderes"))
        assertEquals(ManualEntry.Prefill("", "", null), ManualEntry.prefill(null, "x"))
        assertEquals(ManualEntry.Prefill("mg/dl", "", null), ManualEntry.prefill(series(pt("2024-01-01", null, null, null)), "x"))
    }

    @Test fun buildRowFlags() {
        val hi = ManualEntry.buildRow("Testwert", "12", "mg/dl", "1 - 10", "Labor A", "05.03.2024")
        assertEquals("+", hi.flag); assertTrue(hi.manuell); assertEquals(-1, hi.quelle); assertEquals(0, hi.seite)
        assertEquals("Testwert", hi.name); assertEquals("Testwert", hi.ziel); assertEquals("05.03.2024", hi.abnahme)
        assertEquals("-", ManualEntry.buildRow("T", "0.5", "", "1 - 10", "L", "05.03.2024").flag)
        assertEquals("", ManualEntry.buildRow("T", "5", "", "1 - 10", "L", "05.03.2024").flag)
        assertEquals("", ManualEntry.buildRow("T", "<5", "", "1 - 10", "L", "05.03.2024").flag)
        assertEquals("", ManualEntry.buildRow("T", "5", "", "", "L", "05.03.2024").flag)
    }

    @Test fun csvMarksManual() {
        val r = ManualEntry.buildRow("Testwert", "5", "mg/dl", "1 - 10", "L", "05.03.2024")
        val line = BefundParser.toCsv("05.03.2024", listOf(r)).lines()[1]
        assertEquals(
            listOf("05.03.2024", "0", "manuell", "Testwert", "5", "", "1 - 10", "mg/dl", "Testwert", "L"),
            line.split(",").take(10),
        )
        assertTrue(line.substringAfterLast(",").matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun validation() {
        val today = LocalDate.of(2026, 12, 15)
        fun v(w: String, d: String) = ManualEntry.validate(w, d, today)
        assertNull(v("5,2", "15.12.2026"))
        assertNull(v("<0.5", "01.01.2020"))
        assertNull(v("> 3", "01.01.2020"))
        assertNull(v("Negativ", "01.01.2020"))
        assertNotNull(v("", "01.01.2020"))
        assertNotNull(v("abc", "01.01.2020"))
        assertNotNull(v("5", "31.02.2020"))
        assertNotNull(v("5", "2020-01-01"))
        assertNotNull(v("5", "16.12.2026"))
    }

    @Test fun decimalCommaIsNormalisedForFlagAndStoredValue() {
        val hi = ManualEntry.buildRow("T", "12,5", "mg/dl", "1 - 10", "L", "05.03.2024")
        assertEquals("12.5", hi.wert); assertEquals("+", hi.flag)
        assertEquals("-", ManualEntry.buildRow("T", " 0,5 ", "", "1 - 10", "L", "05.03.2024").flag)
        val mid = ManualEntry.buildRow("T", "5,2", "", "1 - 10", "L", "05.03.2024")
        assertEquals("5.2", mid.wert); assertEquals("", mid.flag)
        assertEquals("<5.2", ManualEntry.buildRow("T", "<5,2", "", "1 - 10", "L", "05.03.2024").wert)
        assertEquals("negativ", ManualEntry.buildRow("T", "negativ", "", "", "L", "05.03.2024").wert)
        val line = BefundParser.toCsv("05.03.2024", listOf(mid)).lines()[1]
        assertEquals(
            listOf("05.03.2024", "0", "manuell", "T", "5.2", "", "1 - 10", "", "T", "L"),
            line.split(",").take(10),
        )
        assertTrue(line.substringAfterLast(",").matches(Regex("[0-9a-f]{64}")))
    }

    /** Shown as "≤ x", stored as before: otherwise a value entered with an older version would no longer count as the same. */
    @Test fun upperLimitIsStoredAsBefore() {
        for (typed in listOf("≤ 5", "≤5", "up to 5", "bis 5"))
            assertEquals("bis 5", ManualEntry.buildRow("T", "7", "", typed, "L", "05.03.2024").referenz)
        assertEquals("+", ManualEntry.buildRow("T", "7", "", "≤ 5", "L", "05.03.2024").flag)
        assertEquals("1 - 10", ManualEntry.buildRow("T", "7", "", "1 - 10", "L", "05.03.2024").referenz)
    }
}
