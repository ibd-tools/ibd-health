package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** English-language reports. All values are invented. */
class EnglishImportTest {
    private val assets = File("src/main/assets")
    private val m = ParamMatcher.load(File(assets, "mapping.csv").readText(), File(assets, "loinc.csv").readText())
    private fun match(name: String, unit: String, ref: String = "", v: String = "1") = m.match(name, unit, ref, v)

    @Test fun tableNamesExistingParameters() {
        val ziele = m.zielNames.toSet()
        assertEquals(emptyList<String>(), EnglishTests.table.values.flatten().map { it.ziel }.distinct().filter { it !in ziele })
    }

    @Test fun usualRowsAreRecognised() {
        val rows = listOf(
            // UK
            "Haemoglobin|g/L|130 - 180|Hämoglobin|0.1", "White cell count|10*9/L|3.7 - 9.5|Leukozyten|1", "Platelet count|10*9/L|150 - 400|Thrombozyten|1",
            "Haematocrit|L/L|0.40 - 0.52|Hämatokrit|100", "Red cell count|10*12/L|4.30 - 5.75|Erythrozyten|1", "Neutrophil count|10*9/L|1.7 - 7.5|Neutrophile absolut|1",
            "Sodium|mmol/L|133 - 146|Natrium|1", "Potassium|mmol/L|3.5 - 5.3|Kalium|1", "Urea|mmol/L|2.5 - 7.8|Harnstoff|1", "Creatinine|umol/L|59 - 104|Kreatinin|0.01131",
            "Faecal calprotectin|ug/g|<50|Calprotectin|1", "Alanine aminotransferase|U/L|10 - 49|GPT (ALT)|1", "Total bilirubin|umol/L|<21|Bilirubin|0.05847",
            "HbA1c|mmol/mol|20 - 41|HbA1c (IFCC)|1", "Serum ferritin|ug/L|22 - 322|Ferritin|1",
            // US
            "Hemoglobin|g/dL|13.2-17.1|Hämoglobin|1", "WBC|K/uL|3.8-10.8|Leukozyten|1", "WBC|x10E3/uL|3.4-10.8|Leukozyten|1", "White Blood Cell Count|Thousand/uL|3.8-10.8|Leukozyten|1",
            "RBC|M/uL|4.20-5.80|Erythrozyten|1", "RBC|Million/uL|4.20-5.80|Erythrozyten|1", "Platelets|x10E3/uL|150-450|Thrombozyten|1", "Hct|%|38.5-50.0|Hämatokrit|1",
            "Neutrophils|%|40-74|Neutrophile Anteil|1", "Neutrophils (Absolute)|x10E3/uL|1.4-7.0|Neutrophile absolut|1", "Absolute Lymphocytes|cells/uL|850-3900|Lymphozyten absolut|0.001",
            "Hemoglobin A1c|% of total Hgb|<5.7|HbA1c|1", "Sodium|mEq/L|135-146|Natrium|1", "Creatinine, Serum|mg/dL|0.60-1.35|Kreatinin|1", "ALT (SGPT)|IU/L|0-44|GPT (ALT)|1",
            "Alkaline Phosphatase|IU/L|44-121|Alkalische Phosphatase|1", "Protein, Total|g/dL|6.1-8.1|Gesamteiweiß|10", "Calcium|mg/dL|8.6-10.3|Calcium|0.2495",
            "Vitamin D, 25-Hydroxy|ng/mL|30.0-100.0|25-OH-Vitamin D|2.496", "C-Reactive Protein, Quant|mg/L|0-10|?|1", "Cholesterol, Total|mg/dL|<200|Cholesterin gesamt|1",
            "eGFR|mL/min/1.73|>59|eGFR|1", "Iron, Serum|ug/dL|38-169|Eisen|1",
        )
        val bad = rows.mapNotNull { r ->
            val (n, u, ref, z, f) = r.split('|'); if (z == "?") return@mapNotNull null
            val x = match(n, u, ref); val ok = x.best?.ziel == z && kotlin.math.abs(x.best!!.faktor - f.toDouble()) < 1e-6 * f.toDouble() + 1e-9
            if (ok) null else "$r -> ${x.status} ${x.best?.ziel} ${x.best?.faktor} ${x.candidates.map { it.ziel }}"
        }
        assertEquals("", bad.joinToString("\n"))
    }

    /** The rule above all others: never a silent wrong assignment. */
    @Test fun otherSpecimensAndQuantitiesAreNeverAssignedSilently() {
        val rows = listOf(
            "WBC|/HPF|0-5", "WBC|/uL|0-27", "RBC|/HPF|0-2", "Glucose|mg/dL|Negative", "Glucose||Negative", "Hemoglobin||Negative", "Protein|mg/dL|Negative", "Hemoglobin|mg/dL|0-15",
            "Creatinine|mg/dL|20-320", "Creatinine|mmol/L|3.5-24.5", "Creatinine, Urine|mg/dL|20-320", "Urine creatinine|mmol/L|", "Sodium|mmol/L|", "Potassium|mmol/L|25-125",
            "Albumin|mg/L|<20", "Calcium|mg/dL|0-30.0", "BUN|mg/dL|7-25", "Urea Nitrogen|mg/dL|7-25", "Plasma Hemoglobin|mg/dL|0-15", "Hemoglobin, Plasma|g/dL|13-17", "Hemoglobin, Stool||Negative",
            "Occult Blood||Negative", "T4|ug/dL|4.5-12.0", "Iron Binding Capacity|ug/dL|250-450", "Hs-CRP|mg/L|<1.0", "Immature Granulocytes|%|0-1", "Neutrophils||40-74",
            "Uric Acid|mg/24h|250-750", "HbA1c|mmol/mol|4.0-5.6", "Hemoglobin A1c|%|20-41", "Calprotectin|ng/mL|", "Protein, Urine|mg/dL|5-25", "Bilirubin, Direct|mg/dL|<0.3", "Phosphorus|mg/dL|20-150",
        )
        val silent = rows.mapNotNull { r -> val (n, u, ref) = r.split('|'); val x = match(n, u, ref)
            val locks = RowCheck.check(BefundRow(1, n, "1", "", ref, u), m, x) { null }.locks
            if (x.best == null || locks.isNotEmpty()) null else "$r -> ${x.best!!.ziel}" }
        assertEquals("", silent.joinToString("\n"))
    }

    @Test fun dateOrderIsNeverGuessed() {
        val today = LocalDate.of(2026, 6, 30)
        fun date(vararg w: String) = BefundParser.findDateInfo(w.mapIndexed { i, t -> OcrWord(t, 100f + 200 * i, 100f, 280f + 200 * i, 120f) }, today)
        assertEquals("14.03.2026" to false, date("Collected:", "03/14/2026"))
        assertEquals("14.03.2026" to false, date("Collected:", "14/03/2026"))
        assertEquals("04.03.2026" to false, date("Collected:", "4-Mar-2026"))
        assertEquals("04.03.2026" to false, date("Collected:", "2026-03-04"))
        assertEquals("05.05.2026" to false, date("Collected:", "05/05/2026"))
        assertEquals("" to false, date("Collected:", "03/04/2026"))
        assertEquals("14.03.2026" to false, date("DOB:", "02/01/1990", "Collected:", "14/03/2026"))
        assertEquals("" to false, date("DOB:", "14/03/1990"))
    }

    @Test fun commaGroupsAreConfirmedFirst() {
        val r = BefundRow(1, "Ferritin", "1.250", "", "30 - 400", "ng/mL", "1,250")
        val c = RowCheck.check(r, m, m.match(r.name, r.einheit, r.referenz, r.wert)) { null }
        assertTrue(RowCheck.Lock.THOUSANDS in c.locks); assertEquals("1250", c.proposal?.wert)
        // a German decimal comma stays one
        assertEquals(null, RowCheck.thousands("1.250", "0.270 - 4.200", "1,250", true))
        assertEquals(null, RowCheck.thousands("1.250", "30 - 400", "1,250"))
    }

    /** Words of a table: columns at fixed positions, a cell is split at blanks as text recognition does it. */
    private fun page(vararg lines: String): List<OcrWord> = lines.flatMapIndexed { i, l ->
        l.split('|').flatMapIndexed { c, cell ->
            var x = floatArrayOf(60f, 700f, 860f, 960f, 1250f)[c]
            cell.trim().split(' ').filter { it.isNotEmpty() }.map { w -> OcrWord(w, x, 100f + 40 * i, x + 12f * w.length, 120f + 40 * i).also { x += 12f * w.length + 10f } }
        }
    }
    /** The way the import goes: column parser, then line parser, with the anchor parser as cross-check. */
    private fun read(vararg lines: String): BefundPage {
        val w = listOf(page(*lines)); val old = BefundParser.parseDocument(w); val anchor = AnchorParser(m)
        return BefundOcr.finish(ExperimentalRowAssociation.withLinePrimary(old, w, anchor), BefundParser.withAnchor(old, w, anchor), emptyList(), emptySet(), m).single()
    }

    @Test fun readsUsReport() {
        val p = read("Example Laboratory", "Collected: 03/14/2026", "Test|Result|Flag|Reference Range|Units", "WBC|6.4||3.8 - 10.8|K/uL", "Hemoglobin|12.1|L|13.2 - 17.1|g/dL",
            "Platelet Count|455|H|140 - 400|K/uL", "Creatinine|0.92||0.60 - 1.35|mg/dL", "C-Reactive Protein|12.4|H|<8.0|mg/L", "Hepatitis B Surface Antigen|Negative||Negative|")
        val got = p.rows.map { "${it.name}|${it.wert}|${it.flag}|${it.einheit}|${m.match(it.name, it.einheit, it.referenz, it.wert).best?.ziel}" }
        assertEquals("14.03.2026", p.abnahme)
        assertEquals(listOf("WBC|6.4||K/uL|Leukozyten", "Hemoglobin|12.1|-|g/dL|Hämoglobin", "Platelet Count|455|+|K/uL|Thrombozyten", "Creatinine|0.92||mg/dL|Kreatinin",
            "C-Reactive Protein|12.4|+|mg/L|CRP"), got.take(5))
        assertEquals("Negative", p.rows.single { it.name.startsWith("Hepatitis") }.wert)
    }

    @Test fun readsUkReport() {
        val p = read("Date of birth: 02/01/1990", "Sample collected: 14/03/2026", "Test|Result|Units|Reference range", "Haemoglobin|121|g/L|(130 - 180)", "White cell count|6.4|10*9/L|(3.7 - 9.5)",
            "Platelet count|455|10*9/L|(150 - 400)", "Sodium|139|mmol/L|(133 - 146)", "Faecal calprotectin|310|ug/g|(<50)")
        assertEquals("14.03.2026", p.abnahme)
        assertEquals(listOf("Haemoglobin|121|Hämoglobin", "White cell count|6.4|Leukozyten", "Platelet count|455|Thrombozyten", "Sodium|139|Natrium", "Faecal calprotectin|310|Calprotectin"),
            p.rows.map { "${it.name}|${it.wert}|${m.match(it.name, it.einheit, it.referenz, it.wert).best?.ziel}" })
        assertTrue(p.rows.all { RowCheck.target(it, m).entry != null })
    }

    /** High/Low as a word in a last column of its own, after unit and reference range. */
    @Test fun readsFlagWordInLastColumn() {
        val p = read("Collected: 14 Nov 2026", "Test|Result|Unit|Reference Range|Flag", "Haemoglobin|11.4|g/dL|12.0 - 15.6|Low", "White Blood Cell Count|11.8|10^9/L|4.0 - 10.0|High",
            "Platelet Count|412|10^9/L|150 - 400|HIGH", "Albumin|38|g/L|35 - 52|", "C-Reactive Protein|18.2|mg/L|< 5.0|High")
        assertEquals(listOf("Haemoglobin|11.4|-|12.0 - 15.6", "White Blood Cell Count|11.8|+|4.0 - 10.0", "Platelet Count|412|+|150 - 400", "Albumin|38||35 - 52", "C-Reactive Protein|18.2|+|< 5.0"),
            p.rows.map { "${it.name}|${it.wert}|${it.flag}|${it.referenz}" })
    }
}
