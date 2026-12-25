package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** Comparison logic of the OCR self-test with invented values (no real reports). */
class OcrSelfTestTest {
    private val day = LocalDate.of(2026, 1, 15)
    private fun matcher(): ParamMatcher {
        val dir = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
        return ParamMatcher.load(File(dir, "mapping.csv").readText(), File(dir, "loinc.csv").readText())
    }
    private fun series(name: String, v: Double, lo: Double?, hi: Double?, flag: String?) =
        LabSeries("k$name", name, null, "", emptyList(), listOf(LabPoint(day, v, null, fmt(v), lo, hi, flag)))
    private fun data() = LabData(listOf(
        series("Natrium", 139.0, 135.0, 145.0, "N"),
        series("Kalium", 3.2, 3.5, 5.0, "L"),
        series("Kreatinin", 0.9, null, 1.2, "N"),
    ), emptyList(), 0)

    @Test fun classifiesCorrectWrongMissedExtra() {
        val rows = listOf(
            ParsedRow("a", BefundRow(1, "Natrium", "139", "", "135 - 145", "mmol/l")),             // alles richtig
            ParsedRow("a", BefundRow(1, "Kalium", "3.2", "", "3.5 - 5.0", "mmol/l")),               // flag “−” not read
            ParsedRow("a", BefundRow(1, "Phantasieparameter", "5", "", "1 - 2", "xyz/l")),          // cannot be assigned
        )
        val c = OcrSelfTest.compare(rows, day, data(), matcher())
        assertTrue(c.filter { it.ziel == "Natrium" }.all { it.cls == Cls.OK })
        assertEquals(Cls.WRONG, c.single { it.ziel == "Kalium" && it.field == "flag" }.cls)
        assertEquals(Cls.OK, c.single { it.ziel == "Kalium" && it.field == "wert" }.cls)
        assertEquals(1, c.count { it.cls == Cls.EXTRA })
        assertEquals("Kreatinin", c.single { it.cls == Cls.MISSED }.ziel)
    }

    @Test fun decimalPointLossIsWrongValue() {
        val rows = listOf(ParsedRow("a", BefundRow(1, "Kalium", "32", "-", "3.5 - 5.0", "mmol/l")))
        val c = OcrSelfTest.compare(rows, day, data(), matcher())
        assertEquals(Cls.WRONG, c.single { it.field == "wert" }.cls)
        assertEquals(Cls.OK, c.single { it.field == "flag" }.cls)
    }

    @Test fun zeroLowerBoundIsIgnored() {
        val d = LabData(listOf(series("Kreatinin", 0.9, null, 1.2, "N")), emptyList(), 0)
        val c = OcrSelfTest.compare(listOf(ParsedRow("a", BefundRow(1, "Kreatinin", "0.9", "", "0 - 1.2", "mg/dl"))), day, d, matcher())
        assertEquals(Cls.OK, c.single { it.field == "referenz" }.cls)
    }

    @Test fun collectiveSheetComparesEachPageWithItsOwnDate() {
        val other = LocalDate.of(2026, 2, 20)
        val d = LabData(listOf(
            series("Natrium", 139.0, 135.0, 145.0, "N"),
            LabSeries("kKalium", "Kalium", null, "", emptyList(), listOf(LabPoint(other, 4.1, null, fmt(4.1), 3.5, 5.0, "N"))),
        ), emptyList(), 0)
        val rows = listOf(
            ParsedRow("a", BefundRow(1, "Natrium", "139", "", "135 - 145", "mmol/l"), "15.01.2026"),
            ParsedRow("a", BefundRow(2, "Kalium", "4.1", "", "3.5 - 5.0", "mmol/l"), "20.02.2026"),
            ParsedRow("a", BefundRow(3, "Kalium", "4.1", "", "3.5 - 5.0", "mmol/l"), ""),
        )
        val c = OcrSelfTest.compareAll(rows, null, d, matcher())
        assertTrue(c.filter { it.ziel == "Natrium" }.all { it.cls == Cls.OK && it.datum == "15.01.2026" })
        assertTrue(c.filter { it.ziel == "Kalium" && it.field != "zeile" }.all { it.cls == Cls.OK && it.datum == "20.02.2026" })
        assertEquals(1, c.count { it.cls == Cls.EXTRA && it.note.contains("Abnahmedatum") })
    }
}
