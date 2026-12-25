package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Page kind detection with synthetic words (no real documents). */
class PageKindTest {
    private val H = 30f
    private fun w(t: String, l: Float, y: Float) = OcrWord(t, l, y - H / 2, l + t.length * 14f, y + H / 2)

    /** Questionnaire: running text, question/answer lines with yes/no, date and phone number, but no result columns. */
    private fun questionnaire(): List<OcrWord> {
        val ws = ArrayList<OcrWord>()
        var y = 200f
        for (line in listOf(
            "Fragebogen zur Plasmaspende bitte vollstaendig ausfuellen",
            "Haben Sie in den letzten 4 Wochen Medikamente genommen ja nein",
            "Koerpergewicht 70 kg Groesse 180 cm",
            "Telefon 030/000 000 Datum 05.03.2026",
            "Unterschrift des Spenders",
        )) {
            var x = 100f
            for (t in line.split(" ")) { ws += w(t, x, y); x += t.length * 14f + 14f }
            y += 45f
        }
        return ws
    }

    private fun resultPageWithoutHeader(): List<OcrWord> = listOf(
        w("Testwert", 411f, 400f), w("12.3", 1108f, 402f), w("µg/l", 1722f, 403f),
        w("Probe", 411f, 445f), w("7", 1108f, 447f), w("mg/l", 1722f, 448f),
        w("Weitere", 411f, 490f), w("55", 1108f, 492f), w("U/l", 1722f, 493f),
    )

    @Test fun questionnaireIsNotALabReport() {
        val p = BefundParser.parsePage(questionnaire(), 3)
        assertEquals(PageKind.KEIN_BEFUND, p.kind)
        assertTrue(p.rows.isEmpty())
        assertTrue(p.warnings.single().contains("kein Laborbefund"))
    }

    /** Donation sheet with one Hb value (invented): the anchor must not overrule the page kind. */
    @Test fun donorFormWithHbStaysEmpty() {
        val dir = listOf("src/main/assets", "app/src/main/assets").map { java.io.File(it) }.first { it.isDirectory }
        val m = ParamMatcher.load(java.io.File(dir, "mapping.csv").readText(), java.io.File(dir, "loinc.csv").readText())
        val ws = questionnaire() + listOf(w("Hämoglobin", 100f, 500f), w("14,2", 700f, 500f), w("g/dl", 900f, 500f))
        val old = BefundParser.parseDocument(listOf(ws))
        val p = BefundParser.withAnchor(old, listOf(ws), AnchorParser(m)).single()
        assertEquals(PageKind.KEIN_BEFUND, p.kind)
        assertTrue(p.rows.isEmpty())
        assertTrue(p.warnings.single().contains("Spendebogen"))
        assertTrue(BefundParser.isDonorForm(ws))
        assertTrue(!BefundParser.isDonorForm(resultPageWithoutHeader()))
    }

    /** Serology table (invented values): censored value with “<” left of the data start, qualitative result with a flag,
     *  flagged value far above the limit without a decimal correction. */
    @Test fun serologyRows() {
        val dir = listOf("src/main/assets", "app/src/main/assets").map { java.io.File(it) }.first { it.isDirectory }
        val m = ParamMatcher.load(java.io.File(dir, "mapping.csv").readText(), java.io.File(dir, "loinc.csv").readText())
        fun t(s: String, x: Float, y: Float) = s.split(" ").fold(x to listOf<OcrWord>()) { (xx, l), tok -> (xx + 14f * (tok.length + 1)) to (l + w(tok, xx, y)) }.second
        val ws = t("Ergebnis", 700f, 340f) + t("Referenzbereich", 1000f, 340f) + t("Einheit", 1330f, 340f) + t("Material", 1500f, 340f) +
            t("Calprotectin (EIA)", 120f, 420f) + w("<", 682f, 420f) + w("5.0", 703f, 420f) + t("( < 50 )", 1005f, 420f) + w("µg/g", 1337f, 420f) + w("S", 1508f, 420f) +
            t("Hepatitis C-Ak (LIA)", 120f, 470f) + w("+", 620f, 470f) + w("positiv", 703f, 470f) + w("negativ", 1005f, 470f) + w("S", 1508f, 470f) +
            t("Ak g. Myeloperoxidase (EIA)", 120f, 520f) + w("79", 703f, 520f) + w("+", 874f, 520f) + t("( < 20 )", 1005f, 520f) + w("U/ml", 1337f, 520f) + w("S", 1508f, 520f) +
            t("Hepatitis A-IgG-Ak (LIA)", 120f, 570f) + w("negativ", 703f, 570f) + w("negativ", 1005f, 570f) + w("S", 1508f, 570f) +
            t("HIV 1/2-Antikörper + Antigen", 120f, 620f) + t("nicht reaktiv", 703f, 620f) + w("nichtreaktiv", 1005f, 620f) + w("S", 1508f, 620f)
        val rows = AnchorParser(m).parse(ws, 1).associateBy { it.name }
        assertEquals("<5.0", rows["Calprotectin (EIA)"]?.wert)
        assertEquals("< 50", rows["Calprotectin (EIA)"]?.referenz)
        assertEquals("positiv", rows["Hepatitis C-Ak (LIA)"]?.wert)
        assertEquals("+", rows["Hepatitis C-Ak (LIA)"]?.flag)
        assertEquals("79", rows["Ak g. Myeloperoxidase (EIA)"]?.wert)
        assertEquals("+", rows["Ak g. Myeloperoxidase (EIA)"]?.flag)
        assertEquals("negativ", rows["Hepatitis A-IgG-Ak (LIA)"]?.wert)
        assertEquals("nicht reaktiv", rows["HIV 1/2-Antikörper + Antigen"]?.wert)
    }

    @Test fun coverLetterIsNotALabReport() {
        val ws = ArrayList<OcrWord>(); var y = 100f
        for (line in listOf("Sehr geehrte Frau Muster", "anbei erhalten Sie den Befundbericht vom 05.03.2026", "Mit freundlichen Gruessen")) {
            var x = 100f
            for (t in line.split(" ")) { ws += w(t, x, y); x += t.length * 14f + 14f }
            y += 45f
        }
        assertEquals(PageKind.KEIN_BEFUND, BefundParser.classify(ws))
    }

    @Test fun headerWithResultColumnsIsALabReport() {
        val ws = listOf(w("Ergebnis", 1110f, 308f), w("Referenzbereich", 1424f, 308f), w("Einheit", 1731f, 308f))
        assertEquals(PageKind.BEFUND, BefundParser.classify(ws))
    }

    @Test fun rowsOfNameNumberUnitWithoutHeaderAreALabReport() {
        assertEquals(PageKind.BEFUND, BefundParser.classify(resultPageWithoutHeader()))
        // two rows are not enough without a column model, but they are on a following page with a model
        val two = resultPageWithoutHeader().take(6)
        assertEquals(PageKind.KEIN_BEFUND, BefundParser.classify(two))
        assertEquals(PageKind.BEFUND, BefundParser.classify(two, hasModel = true))
    }

    @Test fun documentSkipsNonLabPageAndForceReparses() {
        val head = listOf(
            w("Ergebnis", 1110f, 308f), w("Referenzbereich", 1424f, 308f), w("Einheit", 1731f, 308f), w("Material", 1915f, 308f),
            w("Testwert", 411f, 353f), w("12.3", 1108f, 355f), w("(", 1425f, 356f), w("5", 1499f, 356f), w("-", 1566f, 356f),
            w("20", 1604f, 356f), w(")", 1710f, 356f), w("µg/l", 1722f, 356f),
        )
        val pages = BefundParser.parseDocument(listOf(head, questionnaire()))
        assertEquals(PageKind.BEFUND, pages[0].kind)
        assertEquals(1, pages[0].rows.size)
        assertEquals(PageKind.KEIN_BEFUND, pages[1].kind)
        assertEquals(emptyList<BefundRow>(), pages[1].rows)
        // forced: the page is read with the column model of the first page (here without matching rows, but without the classification lock)
        val forced = BefundParser.parseDocument(listOf(head, questionnaire()), force = setOf(1))
        assertEquals(PageKind.BEFUND, forced[1].kind)
    }
}
