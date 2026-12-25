package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests for export/import of the LOINC review file (synthetic codes with valid check digit). */
class LoincTransferTest {
    private fun code(n: Int): String = (0..9).map { "$n-$it" }.first { loincValid(it) }
    private val cK1 = code(9400001)
    private val cK2 = code(9400002)
    private val cHb = code(9400003)
    private val cOther = code(9400004)
    private val badCheck = "9400001-${(cK1.last().digitToInt() + 1) % 10}"

    private val cat = listOf(
        CatalogEntry(cK1, "Potassium", "SCnc", "Ser/Plas", "Potassium [Moles/volume] in Serum or Plasma", scale = "Qn", ucum = "mmol/L",
            deLong = "Kalium im Serum oder Plasma", deComponent = "Kalium", deSystem = "Serum/Plasma"),
        CatalogEntry(cK2, "Potassium", "SCnc", "Bld", "Potassium [Moles/volume] in Blood", scale = "Qn", ucum = "mmol/L",
            deLong = "Kalium im Blut", deComponent = "Kalium", deSystem = "Blut"),
        CatalogEntry(cHb, "Hemoglobin", "MCnc", "Bld", "Hemoglobin [Mass/volume] in Blood", scale = "Qn", ucum = "g/dL",
            deLong = "Hämoglobin im Blut", deComponent = "Hämoglobin", deSystem = "Blut"),
    )

    private fun sampleResult(): LoincReconcile.Result {
        val amb = LoincReconcile.itemFor("Kalium", "k:kalium", "mmol/L", cat)
        val strong = LoincReconcile.itemFor("Hämoglobin", "k:hb", "g/dL", cat)
        val none = LoincReconcile.itemFor("Zzzxqy", "k:zzz", "mg/L", cat)
        val assigned = listOf(LoincReconcile.Assigned("Name, mit \"Komma\"", "k:komma", "mg/L", cHb))
        return LoincReconcile.Result(mitLoinc = 1, ohneLoinc = 3, zugeordnet = 1, items = listOf(amb, strong, none), assigned = assigned)
    }

    @Test fun exportFiltersByOptionsAndQuotesFields() {
        val res = sampleResult()
        val defOpts = LoincTransfer.ExportOptions()
        val csv = LoincTransfer.exportCsv(res, cat, defOpts)
        assertTrue(csv.startsWith(LoincTransfer.HEADER + "\n"))
        assertTrue(csv.contains("mehrdeutig,Kalium,mmol/L"))
        assertTrue(csv.contains("zu_wenig_hinweise,Zzzxqy,mg/L"))
        assertTrue(csv.contains("manuell,\"Name, mit \"\"Komma\"\"\",mg/L,$cHb,Hämoglobin im Blut"))
        assertFalse(csv.contains("starker_kandidat,Hämoglobin"))
        assertEquals(3, LoincTransfer.countExportable(res, defOpts))

        val withStrong = LoincTransfer.ExportOptions(includeUnsure = true, includeManual = false, includeStrong = true)
        assertEquals(3, LoincTransfer.countExportable(res, withStrong))
        assertTrue(LoincTransfer.exportCsv(res, cat, withStrong).contains("starker_kandidat,Hämoglobin"))
    }

    @Test fun roundTripImportValidatesAndFlagsProblems() {
        val res = sampleResult()
        val csv = LoincTransfer.exportCsv(res, cat)
            .replace("mehrdeutig,Kalium,mmol/L,,", "mehrdeutig,Kalium,mmol/L,$cK1,")
            .replace("zu_wenig_hinweise,Zzzxqy,mg/L,,", "zu_wenig_hinweise,Zzzxqy,mg/L,$badCheck,")
        val existing = mapOf("Name, mit \"Komma\"" to cHb)
        val preview = LoincTransfer.parseImport(csv, existing, cat)
        assertEquals(1, preview.toApply.size)
        assertEquals("Kalium", preview.toApply[0].parameter)
        assertEquals(cK1, preview.toApply[0].code)
        assertEquals(LoincTransfer.RowAction.APPLY_NEW, preview.toApply[0].action)
        assertEquals(1, preview.unchangedCount)
        assertEquals(1, preview.problemRows.size)
        assertEquals(LoincTransfer.RowAction.INVALID, preview.problemRows[0].action)
    }

    @Test fun importSupportsSimpleCsvSemicolonsDuplicatesAndOutOfCatalog() {
        val simple = "parameter;loinc;einheit;geprueft_am\n" +
            "Kalium;$cK1;mmol/L;2026-12-19\n" +
            "NeuExtern;$cOther;mg/L;2026-12-19\n" +
            "Leer;;mg/L;\n" +
            "Konflikt;$cK1;mmol/L;\n" +
            "konflikt;$cK2;mmol/L;\n"
        val preview = LoincTransfer.parseImport(simple, mapOf("Kalium" to cK2), cat)
        val byParam = preview.rows.associateBy { it.parameter }
        assertEquals(LoincTransfer.RowAction.APPLY_REPLACE, byParam.getValue("Kalium").action)
        assertEquals(cK2, byParam.getValue("Kalium").previousCode)
        assertEquals(LoincTransfer.RowAction.APPLY_NEW, byParam.getValue("NeuExtern").action)
        assertFalse(byParam.getValue("NeuExtern").inCatalog)
        assertEquals(LoincTransfer.RowAction.SKIP_EMPTY, byParam.getValue("Leer").action)
        assertEquals(LoincTransfer.RowAction.CONFLICT, byParam.getValue("Konflikt").action)
        assertEquals(LoincTransfer.RowAction.CONFLICT, byParam.getValue("konflikt").action)

        val applied = LinkedHashMap<String, String>()
        val (n, errs) = LoincTransfer.applyPreview(preview) { p, c, _ -> applied[p] = c; null }
        assertEquals(2, n)
        assertTrue(errs.isEmpty())
        assertEquals(mapOf("Kalium" to cK1, "NeuExtern" to cOther), applied)
    }

    @Test fun importsDistinguishSameLabelByUnit() {
        val csv = "parameter,loinc,einheit\nHämoglobin,$cHb,g/dL\nHämoglobin,$cK1,mmol/L\n"
        val existing = listOf(
            LoincAssignment("Hämoglobin", cHb, "g/dL", "2026-01-01"),
            LoincAssignment("Hämoglobin", cK1, "mmol/L", "2026-01-01"),
        )
        val preview = LoincTransfer.parseImport(csv, existing)
        assertEquals(2, preview.unchangedCount)
        assertTrue(preview.problemRows.isEmpty())
    }
}
