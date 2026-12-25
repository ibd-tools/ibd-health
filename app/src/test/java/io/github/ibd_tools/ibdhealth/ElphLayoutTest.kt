package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Synthetic page (invented values) with an electrophoresis block: rows, then a chart (many small OCR words
 * from axis labels and legend), below it more result rows (“Cholesterin, Gesamt-”). After the chart the names
 * are offset from the values differently than before it (separate print run).
 */
class ElphLayoutTest {
    private val H = 30f
    private fun w(t: String, l: Float, r: Float, y: Float, h: Float = H) = OcrWord(t, l, y - h / 2, r, y + h / 2)

    private fun header() = listOf(
        w("Ergebnis", 1110f, 1232f, 308f), w("Referenzbereich", 1424f, 1655f, 308f),
        w("Einheit", 1731f, 1827f, 308f), w("Material", 1915f, 2025f, 308f),
        w("Abnahme", 1123f, 1203f, 155f), w("05.03.26", 1213f, 1333f, 160f),
    )

    /** One result row; dy = offset of the value column from the name. */
    private fun row(name: List<String>, v: String, lo: String, hi: String, unit: String, y: Float, dy: Float): List<OcrWord> {
        val out = ArrayList<OcrWord>()
        var x = 411f
        for (t in name) { out += w(t, x, x + t.length * 14f, y); x += t.length * 14f + 12f }
        val yv = y + dy
        out += w(v, 1108f, 1108f + v.length * 14f, yv)
        out += w("(", 1425f, 1437f, yv); out += w(lo, 1499f, 1499f + lo.length * 14f, yv); out += w("-", 1566f, 1578f, yv)
        out += w(hi, 1604f, 1604f + hi.length * 14f, yv); out += w(")", 1710f, 1722f, yv)
        out += w(unit, 1722f, 1722f + unit.length * 14f, yv); out += w("S", 1917f, 1937f, yv)
        return out
    }

    /** Chart area: axis labels, legend and digits as many small words (height 9) in the name and value columns. */
    private fun plot(y0: Float, y1: Float): List<OcrWord> {
        val out = ArrayList<OcrWord>()
        var y = y0; var i = 0
        while (y < y1) {
            for (k in 0 until 6) out += w(listOf("Alb", "a1", "a2", "b1", "b2", "g")[k], 400f + k * 150f, 430f + k * 150f, y, 9f)
            out += w((i * 3).toString(), 1120f, 1150f, y + 2, 9f); out += w("%", 1300f, 1312f, y - 1, 9f)
            out += w("g/l", 1450f, 1480f, y + 1, 9f)
            y += 14f; i++
        }
        return out
    }

    private fun page(): List<OcrWord> {
        val ws = ArrayList<OcrWord>(header())
        ws += row(listOf("Fraktion", "A"), "60.1", "55.8", "66.1", "%", 353f, 4f)
        ws += row(listOf("Fraktion", "B"), "3.9", "2.9", "4.9", "%", 398f, 4f)
        ws += row(listOf("Fraktion", "C"), "9.5", "7.1", "11.8", "%", 443f, 4f)
        ws += plot(520f, 880f)
        ws += row(listOf("Cholesterin,", "Gesamt-"), "180", "0", "200", "mg/dl", 950f, -38f)
        ws += row(listOf("Testwert"), "12.3", "5", "20", "µg/l", 995f, -38f)
        return ws
    }

    @Test fun rowsBelowGraphicAreKept() {
        val p = BefundParser.parsePage(page(), 1)
        val names = p.rows.map { it.name }
        assertEquals(listOf("Fraktion A", "Fraktion B", "Fraktion C", "Cholesterin, Gesamt-", "Testwert"), names)
        assertEquals("180", p.rows[3].wert)
        assertEquals("mg/dl", p.rows[3].einheit)
        assertEquals("12.3", p.rows[4].wert)
    }

    @Test fun smallGraphicWordsDoNotChangeRowTolerance() {
        // Row with a slight slant between words (up to 12 px) despite hundreds of small chart words
        val ws = ArrayList(page())
        val i = ws.indexOfFirst { it.text == "180" }
        ws[i] = ws[i].let { OcrWord(it.text, it.left, it.top - 12f, it.right, it.bottom - 12f) }
        val p = BefundParser.parsePage(ws, 1)
        assertTrue(p.rows.any { it.name == "Cholesterin, Gesamt-" && it.wert == "180" })
    }
}
