package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Specific unit confusions (p/µ, N/l, di/dl …) in RowRepair with the real mapping. */
class RowRepairUnitTest {
    private val m: ParamMatcher by lazy {
        val dir = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
        ParamMatcher.load(File(dir, "mapping.csv").readText(), File(dir, "loinc.csv").readText())
    }
    private fun fix(name: String, wert: String, ref: String, unit: String): BefundRow =
        RowRepair.apply(listOf(BefundPage("", listOf(BefundRow(1, name, wert, "", ref, unit)), emptyList())), m).single().rows.single()

    @Test fun pgInsteadOfMicroGramIsRewritten() {
        val r = fix("Ferritin", "55", "20 - 250", "pg/l")
        assertEquals("ug/l", ParamMatcher.normUnit(r.einheit)); assertTrue(r.korrigiert.contains("Verwechslung")); assertEquals("55", r.wert)
        assertEquals("µg/dl", fix("Eisen", "120", "50 - 170", "pg/dl").einheit)
        assertEquals("µg/dl", fix("Eisen", "120", "50 - 170", "Hg/dl").einheit)
        assertEquals("µg/g", fix("Calprotectin (EIA)", "20", "< 50", "pg/g").einheit)
        assertEquals("mg/kg", fix("Calprotectin i.Stuhl", "20", "< 50", "pg/g").einheit)
        assertEquals("µg/g", fix("Calprotectin (EIA)", "20", "< 50", "g/g").einheit)
    }

    @Test fun trailingCharConfusionsAreRewritten() {
        assertEquals("U/l", fix("GOT (ASAT)", "25", "< 50", "U/N").einheit)
        assertEquals("mU/l", fix("TSH (basal)", "1.8", "0.27 - 4.20", "mU/N").einheit)
        assertEquals("ml/min", fix("GFR (Mann)", "95", "> 60", "m/min").einheit)
        assertEquals("mg/dl", fix("Kreatinin", "0.9", "< 1.2", "mg/di").einheit)
        assertEquals("g/dl", fix("Hämoglobin", "14.5", "13.5 - 17.5", "g/di").einheit)
        assertEquals("mg/dl", fix("Kreatinin", "0.9", "< 1.2", "mg/d").einheit)
    }

    @Test fun ownUnitsUnknownNamesAndScaleMismatchStayUntouched() {
        // the unit read is one of its own: never rewrite
        assertEquals("µg/l", fix("Ferritin", "55", "20 - 250", "µg/l").einheit)
        assertEquals("pg", fix("MCH", "29", "27 - 32", "pg").einheit)
        // unknown name: pg/l stays (pg and µg differ by 10^6, no guessing)
        assertEquals("pg/l", fix("Unbekannter Marker XY", "5", "1 - 9", "pg/l").einheit)
        assertEquals("mg/d", fix("Unbekannt24hUrin", "120", "50 - 200", "mg/d").einheit)
        // order of magnitude does not fit the mapping reference
        assertEquals("pg/l", fix("Ferritin", "5500000", "2000000 - 25000000", "pg/l").einheit)
    }

    @Test fun uPerLiterPrefersEnzymeUnitWhenParameterOwnsIt() {
        assertEquals("U/l", fix("GOT (ASAT)", "25", "< 50", "u/l").einheit)
        assertEquals("µg/l", fix("Cadmium (Vollblut)", "0.4", "< 1.0", "μ/l").einheit)
    }
}
