package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** Synthetic words in the geometry of a typical lab report (invented values, no patient data). */
class BefundParserTest {
    private val H = 30f
    private fun w(t: String, l: Float, r: Float, y: Float) = OcrWord(t, l, y - H / 2, r, y + H / 2)

    private fun sheet(): List<OcrWord> {
        val ws = mutableListOf(
            w("Ergebnis", 1110f, 1232f, 308f), w("Referenzbereich", 1424f, 1655f, 308f),
            w("Einheit", 1731f, 1827f, 308f), w("Material", 1915f, 2025f, 308f),
            w("Abnahme", 1123f, 1203f, 155f), w("05.03.26", 1213f, 1333f, 160f), w("9:22", 1352f, 1410f, 160f),
            w("Eingang", 1123f, 1190f, 190f), w("06.03.26", 1213f, 1333f, 195f),
            // Row with a reference in brackets
            w("Testwert", 411f, 505f, 353f), w("12.3", 1108f, 1160f, 355f), w("(", 1425f, 1437f, 356f), w("5", 1499f, 1533f, 356f),
            w("-", 1566f, 1578f, 356f), w("20", 1604f, 1655f, 356f), w(")", 1710f, 1722f, 356f), w("µg/l", 1722f, 1782f, 356f), w("S", 1917f, 1937f, 355f),
            // Heading without a value, and a text value without a reference
            w("Gruppe", 408f, 640f, 389f), w("(Analyse)", 650f, 865f, 389f),
            w("Variante", 405f, 640f, 425f), w("im", 650f, 680f, 425f), w("Testgen", 690f, 840f, 425f),
            w("nicht", 1106f, 1170f, 428f), w("nachg.", 1180f, 1275f, 428f), w("E", 1923f, 1940f, 428f),
        )
        // Comment line: running text spans the value and reference columns without a gap
        var x = 481f
        for (t in "Dies ist nur ein erfundener Beispieltext ohne jede Bedeutung für den Test".split(" ")) {
            ws += w(t, x, x + t.length * 13f, 534f); x += t.length * 13f + 12f
        }
        ws += listOf(
            w("Probe", 388f, 425f, 753f), w("<2", 1100f, 1133f, 757f), w("(", 1424f, 1436f, 761f), w("bis", 1493f, 1534f, 760f),
            w("7", 1607f, 1624f, 760f), w(")", 1716f, 1728f, 762f), w("mg/l", 1738f, 1799f, 762f), w("S", 1929f, 1949f, 762f),
            // Value with a checkbox (−) to its left
            w("Probe", 387f, 470f, 893f), w("C,", 480f, 505f, 893f), w("Zusatz-", 515f, 709f, 893f),
            w("—", 1018f, 1083f, 897f), w("3.4", 1100f, 1160f, 897f), w("(", 1424f, 1436f, 903f), w(">", 1516f, 1536f, 903f),
            w("8.0", 1606f, 1668f, 903f), w(")", 1716f, 1728f, 903f), w("µg/l", 1722f, 1782f, 903f), w("S", 1929f, 1949f, 903f),
            // Reference sub-line without a value
            w("Graubereich", 574f, 745f, 930f), w("(", 1424f, 1436f, 937f), w("20.0", 1475f, 1523f, 937f),
            w("-", 1570f, 1580f, 937f), w("29.0", 1600f, 1663f, 937f), w(")", 1716f, 1728f, 937f),
            // Value slightly further left (perspective)
            w("Probe", 356f, 420f, 1099f), w("D", 430f, 450f, 1099f), w("0.71", 1087f, 1151f, 1103f), w("(", 1425f, 1437f, 1106f), w("bis", 1497f, 1540f, 1106f),
            w("6.00", 1614f, 1680f, 1106f), w(")", 1730f, 1742f, 1106f), w("µg/l", 1745f, 1805f, 1106f), w("S", 1945f, 1965f, 1109f),
            w("Vorwert", 797f, 943f, 1173f), w("vom", 950f, 1000f, 1173f), w("01.01.25", 1010f, 1100f, 1173f), w("0.99", 1236f, 1287f, 1177f),
            w("LABOR", 100f, 180f, 1300f), w("MUSTER", 190f, 280f, 1300f), w("MVZ", 290f, 330f, 1300f), w("TELEFON:", 1100f, 1200f, 1300f), w("030", 1210f, 1260f, 1300f),
        )
        return ws
    }

    private fun check(p: BefundPage) {
        assertEquals("05.03.2026", p.abnahme)
        assertEquals(
            listOf(
                BefundRow(1, "Testwert", "12.3", "", "5 - 20", "µg/l"),
                BefundRow(1, "Variante im Testgen", "nicht nachg.", "", "", ""),
                BefundRow(1, "Probe", "<2", "", "bis 7", "mg/l"),
                BefundRow(1, "Probe C, Zusatz-", "3.4", "-", "> 8.0", "µg/l"),
                BefundRow(1, "Probe D", "0.71", "", "bis 6.00", "µg/l"),
            ),
            p.rows,
        )
    }

    @Test fun parsesSheet() = check(BefundParser.parsePage(sheet(), 1))

    @Test fun parsesSkewedPhoto() {
        // Photo rotated by 3°: result, no lost row
        val a = Math.toRadians(3.0)
        val rot = sheet().map { o ->
            val cx = (o.left + o.right) / 2; val cy = (o.top + o.bottom) / 2
            val nx = (cx * cos(a) - cy * sin(a)).toFloat(); val ny = (cx * sin(a) + cy * cos(a)).toFloat()
            val hw = (o.right - o.left) / 2; val hh = (o.bottom - o.top) / 2
            OcrWord(o.text, nx - hw, ny - hh, nx + hw, ny + hh)
        }
        check(BefundParser.parsePage(rot, 1))
    }

    @Test fun bracketLookalikesAndFooterWithoutSpaces() {
        val ws = sheet().map { o ->
            when (o.text) { "(" -> o.copy(text = "["); ")" -> o.copy(text = "）"); "LABOR" -> o.copy(text = "LABORMUSTERMVZ"); else -> o }
        }.filter { it.text != "MUSTER" && it.text != "MVZ" }
        check(BefundParser.parsePage(ws, 1))
    }

    @Test fun flagLetters() {
        val ws = sheet().map { o -> if (o.text == "—") o.copy(text = "L") else o }
        check(BefundParser.parsePage(ws, 1))
    }

    @Test fun pageWithoutHeaderInheritsColumns() {
        val p1 = sheet()
        val p2 = listOf(
            w("Weitere", 411f, 505f, 400f), w("55", 1108f, 1142f, 402f), w("(", 1425f, 1437f, 403f), w("10", 1499f, 1533f, 403f),
            w("-", 1566f, 1578f, 403f), w("90", 1604f, 1655f, 403f), w(")", 1710f, 1722f, 403f), w("mg/l", 1722f, 1782f, 403f), w("S", 1917f, 1937f, 402f),
        )
        val pages = BefundParser.parseDocument(listOf(p1, p2))
        assertEquals(listOf(BefundRow(2, "Weitere", "55", "", "10 - 90", "mg/l")), pages[1].rows)
    }

    @Test fun valueNormalisation() {
        assertEquals("12.3", BefundParser.normValue("1 2,3"))
        assertEquals("10", BefundParser.normValue("1O"))
        assertEquals("1.5", BefundParser.normValue("l,5"))
        assertEquals("<2", BefundParser.normValue("<2"))
        assertEquals("negativ", BefundParser.normValue("negativ"))
        assertEquals("1:1000", BefundParser.normValue("1:1000"))
        assertEquals("Ill", BefundParser.normValue("Ill"))
    }

    @Test fun farOutsideWarns() {
        assertEquals(true, BefundParser.flagWarning(BefundRow(1, "x", "300", "+", "5 - 20", "")) != null)
        assertNull(BefundParser.flagWarning(BefundRow(1, "x", "25", "+", "5 - 20", "")))
    }

    @Test fun missingHeaderGivesWarning() {
        val p = BefundParser.parsePage(listOf(w("Irgendwas", 10f, 90f, 10f)), 2)
        assertEquals(0, p.rows.size)
        assertEquals(1, p.warnings.size)
    }

    @Test fun flagCheck() {
        assertEquals("-", BefundParser.expectedFlag("3.4", "> 8.0"))
        assertEquals("+", BefundParser.expectedFlag("9", "bis 5"))
        assertEquals("", BefundParser.expectedFlag("12", "5 - 20"))
        assertNull(BefundParser.expectedFlag("<1", "bis 5"))
        assertNull(BefundParser.expectedFlag("negativ", "negativ"))
        assertNull(BefundParser.flagWarning(BefundRow(1, "x", "3.4", "-", "> 8.0", "")))
        // Decimal point lost while reading: 34 instead of 3.4 with “-” → warning
        assertEquals(true, BefundParser.flagWarning(BefundRow(1, "x", "34", "-", "> 8.0", "")) != null)
    }

    @Test fun csvAndDate() {
        assertEquals("05.03.2026", BefundParser.normDate("5.3.26"))
        val csv = BefundParser.toCsv("05.03.2026", listOf(BefundRow(1, "CRP, quant.", "<1", "", "bis 5", "mg/l")))
        assertTrue(csv.startsWith("abnahme,seite,abschnitt,name,wert,flag,referenz,einheit,ziel,laboratory,report_id\n"))
        assertTrue(csv.contains("05.03.2026,1,,\"CRP, quant.\",<1,,bis 5,mg/l,,,"))
    }

    /** Collection date: future, invalid days and dates before the date of birth are dropped; otherwise empty (invented data). */
    @Test fun implausibleDatesAreDropped() {
        val today = java.time.LocalDate.of(2026, 12, 16)
        fun page(vararg t: Pair<String, Float>) = t.map { (s, x) -> w(s, x, x + s.length * 14f, 160f) }
        assertEquals("", BefundParser.findDate(page("Abnahme" to 100f, "05.03.2027" to 300f), today))
        assertEquals("", BefundParser.findDate(page("Abnahme" to 100f, "31.02.2026" to 300f), today))
        assertEquals("05.03.2026", BefundParser.findDate(page("Abnahme" to 100f, "05.03.2027" to 300f, "05.03.2026" to 600f), today))
        // Date of birth to the right of “Geb.”, a collection before it is implausible
        val ws = listOf(w("Geb.", 100f, 160f, 100f), w("10.10.1990", 170f, 330f, 100f), w("Abnahme", 100f, 200f, 160f), w("01.01.1980", 300f, 460f, 160f))
        assertEquals("", BefundParser.findDate(ws, today))
    }

    /** A birthday printed without a label is no collection date once the profile knows it. */
    @Test fun knownDateOfBirthIsNeverTheReportDate() {
        val today = java.time.LocalDate.of(2026, 7, 1)
        fun page(vararg w: String) = w.mapIndexed { i, t -> OcrWord(t, 100f + 200 * i, 100f, 280f + 200 * i, 120f) }
        try {
            BefundParser.knownBirth = null
            assertEquals("01.02.1990", BefundParser.findDate(page("Beispiel", "01.02.1990"), today))
            BefundParser.knownBirth = java.time.LocalDate.of(1990, 2, 1)
            assertEquals("", BefundParser.findDate(page("Beispiel", "01.02.1990"), today))
            assertEquals("05.03.2026", BefundParser.findDate(page("Beispiel", "01.02.1990", "05.03.2026"), today))
            BefundParser.knownBirth = java.time.LocalDate.of(1925, 2, 1)
            assertEquals("", BefundParser.findDate(page("Beispiel", "01.02.25"), today))
            assertEquals("01.02.2025", BefundParser.findDate(page("Beispiel", "01.02.2025"), today))
        } finally { BefundParser.knownBirth = null }
    }
}
