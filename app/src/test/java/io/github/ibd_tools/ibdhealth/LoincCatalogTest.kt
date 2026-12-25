package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic catalog: made-up codes (only the check digit is generated with loincValid), no real LOINC data. */
class LoincCatalogTest {
    private fun code(n: Int): String = (0..9).map { "$n-$it" }.first { loincValid(it) }
    private val cZink = code(9000001)
    private val cFerr = code(9000002)
    private val cHb = code(9000003)
    private val bad = "9000004-" + (0..9).first { !loincValid("9000004-$it") }

    private val csv = "LOINC_NUM,COMPONENT,PROPERTY,SYSTEM,LONG_COMMON_NAME,SHORTNAME,EXAMPLE_UNITS,COMMON_TEST_RANK\n" +
        "$cZink,Zinc,MCnc,Ser/Plas,\"Zinc [Mass/volume] in Serum or Plasma\",Zinc SerPl-mCnc,ug/dL,120\n" +
        "$cFerr,Ferritin,MCnc,Ser/Plas,Ferritin [Mass/volume] in Serum or Plasma,Ferritin SerPl-mCnc,ng/mL,\n" +
        "$cHb,Hemoglobin,MCnc,Bld,Hemoglobin [Mass/volume] in Blood,Hgb Bld-mCnc,g/dL,5\n" +
        "$bad,Zinc,MCnc,Urine,Zinc [Mass/volume] in Urine,Zn U,ug/dL,\n"

    @Test fun parseByHeaderCommaAndSemicolon() {
        val a = LoincCatalog.parse(csv)
        assertEquals(4, a.size)
        assertEquals("Zinc [Mass/volume] in Serum or Plasma", a[0].longName)
        assertEquals(120, a[0].rank)
        assertEquals(null, a[1].rank)
        val semi = "SHORTNAME;loinc_num;Long_Common_Name;PROPERTY\n\"x;y\";$cZink;\"Zinc \"\"Zn\"\" in\nSerum\";MCnc\n"
        val b = LoincCatalog.parse(semi)
        assertEquals(1, b.size)
        assertEquals(cZink, b[0].code)
        assertEquals("Zinc \"Zn\" in\nSerum", b[0].longName)
        assertEquals("x;y", b[0].shortName)
        assertTrue(LoincCatalog.parse("a,b\n1,2\n").isEmpty())
    }

    @Test fun suggestRanksAndDropsInvalidChecksum() {
        val cat = LoincCatalog.parse(csv)
        assertFalse(loincValid(bad))
        val s2 = LoincCatalog.suggest("Zinc", "µg/dl", cat)
        assertEquals(cZink, s2.first().code)
        assertFalse(s2.any { it.code == bad })
        assertEquals("Katalog", s2.first().source)
    }

    @Test fun germanSynonymAndUnitBoost() {
        val cat = listOf(
            CatalogEntry(cFerr, "Ferritin", "MCnc", "Ser/Plas", "Ferritin [Mass/volume] in Serum or Plasma"),
            CatalogEntry(cHb, "Hemoglobin", "MCnc", "Bld", "Hemoglobin [Mass/volume] in Blood", synonyms = listOf("Hämoglobin", "Hb")),
        )
        assertEquals(cHb, LoincCatalog.suggest("Hämoglobin", "g/dl", cat).first().code)
        assertEquals(cFerr, LoincCatalog.suggest("Ferritn", "ng/ml", cat).first().code)   // typo via edit distance
        assertTrue(LoincCatalog.suggest("Quarkzahl", "mg/dl", cat).isEmpty())
        val two = listOf(
            CatalogEntry(cZink, "Zinc", "SCnc", "Ser/Plas", "Zinc [Moles/volume] in Serum or Plasma"),
            CatalogEntry(cFerr, "Zinc", "MCnc", "Ser/Plas", "Zinc [Mass/volume] in Serum or Plasma"),
        )
        assertEquals(cFerr, LoincCatalog.suggest("Zinc", "µg/l", two).first().code)
        assertEquals(cZink, LoincCatalog.suggest("Zinc", "µmol/l", two).first().code)
        assertEquals(1, LoincCatalog.suggest("Zinc", "", two, max = 1).size)
    }

    @Test fun propertyMapping() {
        assertEquals(setOf("MCnc"), LoincCatalog.propertiesForUnit("mg/dl"))
        assertEquals(setOf("SCnc"), LoincCatalog.propertiesForUnit("µmol/l"))
        assertTrue("MFr" in LoincCatalog.propertiesForUnit("%"))
        assertTrue("CCnc" in LoincCatalog.propertiesForUnit("U/l"))
        assertTrue("NCnc" in LoincCatalog.propertiesForUnit("10*9/L"))
        assertTrue(LoincCatalog.propertiesForUnit("furlong").isEmpty())
    }

    @Test fun bundledWithSynonyms() {
        val l = "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\nHämoglobin,$cHb,,g/dL,1,1,x\nX,,$cZink,mg/L,1,0,\n"
        val m = "lab_name,lab_unit,ziel,faktor,lab_ref\nHb,g/dl,Hämoglobin,1,\n"
        val e = LoincCatalog.fromBundled(l, m)
        assertEquals(2, e.size)
        assertEquals(listOf("Hb"), e[0].synonyms)
        assertEquals(cZink, e[1].code)
        assertEquals(cHb, LoincCatalog.suggest("Hb", "g/dl", e).first().code)
    }

    // ---- suggestCategories ----

    private fun ser(name: String, unit: String, cats: List<String>, loinc: String? = null) =
        LabSeries(name, name, loinc, unit, cats, emptyList())

    private val series = listOf(
        ser("Zink", "µg/dl", listOf("Spurenelemente"), cZink),
        ser("Selen", "µg/l", listOf("Spurenelemente; Mineralstoffe")),
        ser("Eisen", "µg/dl", listOf("Eisenstoffwechsel")),
        ser("Kupfer", "µg/dl", listOf("Spurenelemente")),
        ser("Vitamin D", "ng/ml", listOf("Vitamine")),
        ser("Vitamin B12", "ng/ml", listOf("Vitamine")),
    )

    @Test fun categoriesByLoincFirst() {
        assertEquals(listOf("Spurenelemente"), suggestCategories("Egal", "mg", cZink, series).take(1))
    }

    @Test fun categoriesBySimilarNameAndUnit() {
        assertEquals("Vitamine", suggestCategories("Vitamin K", "ng/ml", null, series).first())
    }

    @Test fun categoriesByUnitFrequencyAndLimit() {
        val r = suggestCategories("Unbekannt", "µg/dl", null, series, max = 2)
        assertEquals(listOf("Spurenelemente", "Eisenstoffwechsel"), r)
        assertTrue(suggestCategories("Unbekannt", "", null, series).isEmpty())
        assertTrue(suggestCategories("x", "mg", null, emptyList()).isEmpty())
    }

    @Test fun allCategoriesSplitsSemicolons() {
        val c = allCategories(series)
        assertTrue("Mineralstoffe" in c)
        assertEquals(c.sorted(), c)
        assertEquals(c.distinct(), c)
    }
}
