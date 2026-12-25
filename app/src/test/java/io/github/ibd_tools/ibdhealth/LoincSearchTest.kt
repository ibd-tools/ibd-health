package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic entries with made-up codes (valid check digit), no real LOINC data. */
class LoincSearchTest {
    private fun code(n: Int): String = (0..9).map { "$n-$it" }.first { loincValid(it) }
    private val cK = code(9100001)
    private val cKU = code(9100002)
    private val cHb = code(9100003)
    private val cTsh = code(9100004)
    private val cOrd = code(9100005)

    private val cat = listOf(
        CatalogEntry(cK, "Potassium", "SCnc", "Ser/Plas", "Potassium [Moles/volume] in Serum or Plasma", rank = 20, scale = "Qn", ucum = "mmol/L",
            deLong = "Kalium im Serum oder Plasma", deComponent = "Kalium", deSystem = "Serum/Plasma", deRelated = listOf("K+")),
        CatalogEntry(cKU, "Potassium", "SCnc", "Urine", "Potassium [Moles/volume] in Urine", scale = "Qn", ucum = "mmol/L",
            deLong = "Kalium im Urin", deComponent = "Kalium", deSystem = "Urin"),
        CatalogEntry(cHb, "Hemoglobin", "MCnc", "Bld", "Hemoglobin [Mass/volume] in Blood", rank = 5, scale = "Qn", ucum = "g/dL",
            deLong = "Hämoglobin im Blut", deComponent = "Hämoglobin", deSystem = "Blut"),
        CatalogEntry(cTsh, "Thyrotropin", "ACnc", "Ser/Plas", "Thyrotropin [Units/volume] in Serum or Plasma", rank = 30, scale = "Qn", ucum = "m[IU]/L;u[IU]/mL",
            deLong = "TSH im Serum oder Plasma", deComponent = "Thyreotropin", deRelated = listOf("TSH", "Thyreoidea-stimulierendes Hormon")),
        CatalogEntry(cOrd, "Hemoglobin", "Pr", "Urine", "Hemoglobin [Presence] in Urine by Test strip", scale = "Ord", deLong = "Hämoglobin im Urin, Teststreifen"),
    )

    @Test fun germanSearchFoldsUmlauts() {
        assertEquals(cHb, LoincSearch.search("Hämoglobin", cat).first().entry.code)
        assertEquals(cHb, LoincSearch.search("haemoglobin", cat).first().entry.code)
        assertEquals(cTsh, LoincSearch.search("TSH", cat).first().entry.code)
        assertEquals(cTsh, LoincSearch.search("thyreot", cat).first().entry.code)   // start of word
    }

    @Test fun crossFieldAndRank() {
        val h = LoincSearch.search("kalium serum", cat)
        assertEquals(cK, h.first().entry.code)
        val k = LoincSearch.search("kalium", cat)
        assertEquals(cK, k.first().entry.code)   // rank
        assertTrue(k.any { it.entry.code == cKU })
    }

    @Test fun filtersAndSubtitle() {
        val q = LoincSearch.search("hämoglobin", cat, Filters(onlyQuantitative = true))
        assertTrue(q.none { it.entry.code == cOrd })
        assertEquals(1, LoincSearch.search("", cat, Filters(system = "Urin", property = "Vorhandensein")).size)
        assertEquals(listOf(cHb, cK, cTsh), LoincSearch.search("", cat, Filters(onlyRanked = true)).map { it.entry.code })
        val h = LoincSearch.search("kalium", cat).first()
        assertEquals("Kalium im Serum oder Plasma", h.titleDe)
        assertEquals("Serum/Plasma · Stoffmengenkonzentration · mmol/L · Code $cK", h.subtitle)
        assertEquals("Urin", LoincSearch.systemDe("Urine"))
        assertEquals("Serum/Plasma", LoincSearch.systemDe("Ser/Plas"))
        assertEquals("Massenkonzentration", LoincSearch.propertyDe("MCnc"))
        assertEquals("quantitativ", LoincSearch.scaleDe("Qn"))
    }

    @Test fun codeSearch() {
        assertEquals(cK, LoincSearch.search(cK, cat).first().entry.code)
    }

    @Test fun suggestUsesUnitDimension() {
        val two = listOf(
            CatalogEntry(cK, "Potassium", "SCnc", "Ser/Plas", "Potassium [Moles/volume]", ucum = "mmol/L", scale = "Qn", deComponent = "Kalium"),
            CatalogEntry(cKU, "Potassium", "MCnc", "Ser/Plas", "Potassium [Mass/volume]", ucum = "mg/dL", scale = "Qn", deComponent = "Kalium"),
        )
        assertEquals(cK, LoincCatalog.suggest("Kalium", "mmol/l", two).first().code)
        assertEquals(cKU, LoincCatalog.suggest("Kalium", "mg/dl", two).first().code)
        assertEquals(cTsh, LoincCatalog.suggest("TSH", "mU/l", cat).first().code)
    }

    @Test fun mergeAppListWins() {
        val app = listOf(CatalogEntry(cHb, component = "Hämoglobin", longName = "Hämoglobin", source = "App-Liste"))
        val m = LoincCatalog.merge(app, cat)
        val e = m.first { it.code == cHb }
        assertEquals("App-Liste", e.source)
        assertEquals("g/dL", e.ucum)
        assertEquals("Hämoglobin im Blut", e.deLong)
        assertEquals(cat.size, m.size)
    }

    @Test fun tsvParse() {
        val t = "LOINC_NUM\tCOMPONENT\tPROPERTY\tSYSTEM\tSCALE_TYP\tCLASS\tLONG_COMMON_NAME\tEXAMPLE_UCUM_UNITS\tCOMMON_TEST_RANK\tdeDE15_LONG_COMMON_NAME\tdeDE15_COMPONENT\tdeDE15_SYSTEM\tdeDE15_RELATEDNAMES2\tSHORTNAME\tRELATEDNAMES2\n" +
            "$cK\tPotassium\tSCnc\tSer/Plas\tQn\tCHEM\tPotassium in Serum\tmmol/L\t20\tKalium im Serum\tKalium\tSerum/Plasma\tK+;Kalium (K)\tPotassium SerPl\tK; Potas\n"
        val l = LoincCatalog.parseTsv(t.reader())
        assertEquals(1, l.size)
        assertEquals(20, l[0].rank)
        assertEquals(listOf("K+", "Kalium (K)"), l[0].deRelated)
        assertEquals("mmol/L", l[0].ucum)
        assertEquals("Qn", l[0].scale)
        assertEquals("Potassium in Serum", l[0].longName)
        assertEquals("Potassium SerPl", l[0].shortName)
        assertEquals(listOf("K", "Potas"), l[0].synonyms)
        assertEquals("Kalium im Serum", l[0].deLong)
        assertEquals("Kalium", l[0].deComponent)
        assertEquals("Serum/Plasma", l[0].deSystem)
    }

    @Test fun englishFallbackAndUnitPreferenceNeverDrops() {
        val a = CatalogEntry(cK, "Potassium", "SCnc", "Ser/Plas", "Potassium [Moles/volume] in Serum", scale = "Qn", ucum = "mmol/L")
        val b = CatalogEntry(cHb, "Hemoglobin", "MCnc", "Bld", "Hemoglobin [Mass/volume] in Blood", scale = "Qn", ucum = "g/dL", deLong = "Hämoglobin im Blut")
        val ha = LoincSearch.hit(a); val hb = LoincSearch.hit(b)
        assertTrue(ha.english); assertEquals("Potassium [Moles/volume] in Serum", ha.titleDe)
        assertTrue(!hb.english)
        val r = LoincSearch.preferUnit(listOf(ha, hb), "mg/L")
        assertEquals(listOf(cHb, cK), r.map { it.entry.code })   // mg/L fits g/dL, mmol needs molar mass; nothing is dropped
        assertEquals(2, LoincSearch.preferUnit(listOf(ha, hb), "U/L").size)
    }
}
