package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** General table recognition for other laboratories, with invented values. */
class GenericParserTest {
    private fun w(t: String, x: Float, y: Float) = OcrWord(t, x, y, x + 12f * t.length, y + 20f)

    private fun page(): List<OcrWord> = listOf(
        w("Untersuchung", 40f, 500f), w("Ergebnis", 600f, 500f), w("Einheit", 900f, 500f), w("Normalwert", 1200f, 500f),
        // Row 1: name | value | unit | reference
        w("Phantasiewert", 40f, 560f), w("12.5", 600f, 560f), w("mg/dl", 900f, 560f), w("(10", 1200f, 560f), w("-", 1250f, 560f), w("20)", 1270f, 560f),
        // Row 2: value with flag and operator, reference with a dash error and leader characters
        w("Testgroesse", 40f, 620f), w("+", 560f, 620f), w("<3.0", 600f, 620f), w("U/l", 900f, 620f), w("|5-9", 1200f, 620f),
        // Row 3: reference on the following line
        w("Beispielmarker", 40f, 680f), w("77", 600f, 680f), w("ug/l", 900f, 680f),
        w("<", 1200f, 710f), w("50", 1240f, 710f),
        // Junk: date as value, running text, value without unit/reference
        w("Ausgangsdatum", 40f, 800f), w("04.04.24", 600f, 800f), w("Endbefund", 900f, 800f),
        w("Dieser", 40f, 860f), w("Befund", 120f, 860f), w("wurde", 200f, 860f), w("validiert", 600f, 860f), w("Seite", 900f, 860f), w("1", 960f, 860f),
        w("Leerzeile", 40f, 920f), w("5", 600f, 920f),
    )

    @Test fun readsRowsWithOwnColumnOrder() {
        val p = BefundParser.parsePage(page(), 1)
        val rows = p.rows.associateBy { it.name }
        assertEquals(3, p.rows.size)
        assertEquals(listOf("12.5", "mg/dl", "10 - 20", ""), rows["Phantasiewert"]!!.let { listOf(it.wert, it.einheit, it.referenz, it.flag) })
        assertEquals(listOf("<3.0", "U/l", "5 - 9", "+"), rows["Testgroesse"]!!.let { listOf(it.wert, it.einheit, it.referenz, it.flag) })
        assertEquals("< 50", rows["Beispielmarker"]!!.referenz)
        assertTrue(p.generic != null && p.columns == null)
    }

    @Test fun pageWithoutHeaderInheritsGenericModel() {
        val cont = page().filter { it.cy > 540f }.map { it.copy(top = it.top - 300f, bottom = it.bottom - 300f) }
        val pages = BefundParser.parseDocument(listOf(page(), cont))
        assertEquals(3, pages[1].rows.size)
    }

    @Test fun unitGluedToValueIsSplit() {
        val ws = listOf(w("Ergebnis", 600f, 500f), w("Referenzbereich", 900f, 500f),
            w("Erfundenwert", 40f, 560f), w("4.1", 600f, 560f), w("mmol/l", 650f, 560f), w("3.5", 900f, 560f), w("-", 950f, 560f), w("5.0", 970f, 560f))
        val r = BefundParser.parsePage(ws, 1).rows.single()
        assertEquals("4.1", r.wert); assertEquals("mmol/l", r.einheit); assertEquals("3.5 - 5.0", r.referenz)
    }

    @Test fun valueOkRejectsSentencesAndDates() {
        assertTrue(GenericParser.valueOk("<0.03")); assertTrue(GenericParser.valueOk("1:320")); assertTrue(GenericParser.valueOk("nicht nachweisbar"))
        assertTrue(!GenericParser.valueOk("04.04.24")); assertTrue(!GenericParser.valueOk("unter 60 ml entspricht einer signifikanten"))
    }
}

/** Short sheet without a header row, invented values. */
class InlineLayoutTest {
    private fun w(t: String, x: Float, y: Float) = OcrWord(t, x, y, x + 12f * t.length, y + 20f)
    @Test fun readsNameValueParenthesisRef() {
        val ws = listOf(
            w("Abnahme", 700f, 100f), w("17.02.26", 800f, 100f),
            w("Testprotein", 40f, 300f), w("(EIA)", 200f, 300f), w("+", 560f, 300f), w("73", 620f, 300f), w("(", 900f, 300f), w("<", 960f, 300f), w("50", 1000f, 300f), w(")", 1060f, 300f), w("µg/g", 1080f, 300f),
            w("Nur", 100f, 340f), w("ein", 160f, 340f), w("Text", 240f, 340f), w("Beispiel", 300f, 340f), w("(", 900f, 340f), w("<", 960f, 340f), w("50", 1000f, 340f), w(")", 1060f, 340f),
            w("Zweite", 100f, 380f), w("Beispiel", 300f, 380f), w("Zeile", 420f, 380f), w("(", 900f, 380f), w("50", 940f, 380f), w("-", 980f, 380f), w("100", 1000f, 380f), w(")", 1060f, 380f),
        )
        val p = BefundParser.parsePage(ws, 1)
        val r = p.rows.single()
        assertEquals(listOf("Testprotein (EIA)", "73", "+", "< 50", "µg/g"), listOf(r.name, r.wert, r.flag, r.referenz, r.einheit))
        assertEquals("17.02.2026", p.abnahme)
    }
}

/** Rows without a header and with typical reading errors (checkbox at the value, bracket at the unit, lost “<”), invented values. */
class LineParserTest {
    private fun w(t: String, x: Float, y: Float) = OcrWord(t, x, y, x + 14f * t.length, y + 30f)
    @Test fun toleratesFusedTokensAndSkew() {
        // slightly slanted: y grows to the right by 1 px per 50 px
        fun s(t: String, x: Float, y: Float) = w(t, x, y + x / 50f)
        val ws = listOf(
            s("Patient", 300f, 1300f), s("Abnahme", 1100f, 1350f), s("01.02.2414:00", 1240f, 1350f),
            s("Geb.-Dat.01.01.1990(m)34Jahre", 320f, 1370f),
            s("Testprotein", 310f, 1630f), s("(EIA)", 520f, 1630f), s("+73", 1040f, 1630f), s("50", 1640f, 1630f), s(")μg/g", 1740f, 1630f),
            s("Nur", 520f, 1680f), s("ein", 600f, 1680f), s("Text", 720f, 1680f), s("Beispiel", 780f, 1680f), s("50", 1640f, 1680f),
            s("Beispiel", 520f, 1720f), s("Zeile", 700f, 1720f), s("50", 1530f, 1720f), s("100", 1640f, 1720f),
            s("Seite", 1760f, 1460f), s("1", 1840f, 1460f),
        )
        val p = BefundParser.parsePage(ws, 1)
        val r = p.rows.single()
        assertEquals(listOf("Testprotein (EIA)", "73", "+", "50", "μg/g"), listOf(r.name, r.wert, r.flag, r.referenz, r.einheit))
        assertEquals("01.02.2024", p.abnahme)
    }
    @Test fun skewEstimate() {
        val ws = (0 until 10).flatMap { row -> (0 until 6).map { c -> OcrWord("w", c * 200f, row * 60f + c * 200f * 0.0524f, c * 200f + 80f, row * 60f + c * 200f * 0.0524f + 20f) } }
        assertEquals(3.0, LineParser.skew(ws), 0.5)
    }
}
