package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class UcumTest {
    /** All distinct ucum values from assets/loinc.csv (as of writing). */
    private val repoUcum = listOf(
        "%", "10*12/L", "10*9/L", "U/L", "U/mL", "[IU]/L", "[IU]/mL", "fL", "g/L", "g/dL", "kU/L", "mL/min/{1.73_m2}", "mU/L",
        "m[IU]/L", "mg/L", "mg/dL", "mg/kg", "mm/h", "mmol/L", "mmol/mol", "ng/L", "ng/dL", "ng/mL", "pg", "pmol/L", "s",
        "ug/L", "ug/dL", "ug/g", "ug/mL", "umol/L", "{INR}", "{index}",
    )

    /** Rows as in loinc.csv: ucum;factor (factor lab→UCUM), excerpt inline. */
    private val rows = listOf("CRP;mg/L;1", "Calprotectin;mg/kg;1", "Ferritin;ug/L;1", "Hb;g/dL;1")

    @Test fun repoUnitsParseAndAreCanonical() {
        for (u in repoUcum) {
            val p = Ucum.parse(u)
            assertNotNull("parse $u", p)
            assertEquals("kanonisch $u", u, p!!.ucum)
        }
        assertEquals(4, rows.size)
    }

    @Test fun labSpellings() {
        val cases = mapOf(
            "mg/dl" to "mg/dL", "µg/l" to "ug/L", "ug/L" to "ug/L", "ng/mL" to "ng/mL", "mmol/l" to "mmol/L", "umol/L" to "umol/L",
            "U/l" to "U/L", "IU/mL" to "[IU]/mL", "[IU]/mL" to "[IU]/mL", "10*9/L" to "10*9/L", "10^9/l" to "10*9/L",
            "Mrd/l" to "10*9/L", "/nl" to "/nL", "/µl" to "/uL", "Mio./µl" to "10*6/uL", "g/dl" to "g/dL", "mm/h" to "mm/h",
            "%" to "%", "fl" to "fL", "pg" to "pg", "sec" to "s", "mmol/mol" to "mmol/mol", "kU/L" to "kU/L", "mU/mL" to "mU/mL",
            "U/g" to "U/g", "E/l" to "U/L", "Tsd/µl" to "10*3/uL", "mmHg" to "mm[Hg]",
        )
        for ((a, b) in cases) assertEquals(a, b, Ucum.toUcum(a))
        assertNull(Ucum.parse("furlong"))
        assertNull(Ucum.parse(""))
        assertNull(Ucum.parse("mg//dl"))
    }

    private fun near(exp: Double, act: Double?) { assertNotNull(act); assertEquals(exp, act!!, Math.abs(exp) * 1e-9) }

    @Test fun conversion() {
        near(0.01, Ucum.convertFactor("mg/dL", "g/L"))
        near(10.0, Ucum.convertFactor("g/dL", "g/L"))
        near(1.0, Ucum.convertFactor("µg/l", "ug/L"))
        near(1.0, Ucum.convertFactor("ng/mL", "ug/L"))
        near(1000.0, Ucum.convertFactor("ng/mL", "ng/L"))
        near(1000.0, Ucum.convertFactor("mmol/l", "umol/L"))
        near(1.0, Ucum.convertFactor("/nl", "10*9/L"))
        near(1.0, Ucum.convertFactor("Mrd/l", "G/L"))
        near(1.0, Ucum.convertFactor("Mio./µl", "10*12/L"))
        near(1000.0, Ucum.convertFactor("U/mL", "U/L"))
        near(0.001, Ucum.convertFactor("mU/mL", "U/mL"))
        near(0.01, Ucum.convertFactor("%", "1"))
        near(60.0, Ucum.convertFactor("min", "s"))
        near(1000.0, Ucum.convertFactor("g", "mg"))
        assertNull(Ucum.convertFactor("U/L", "[IU]/L"))
    }

    @Test fun dimensionMismatch() {
        assertNull(Ucum.convertFactor("mg/dL", "mmol/L"))
        assertTrue(Ucum.needsMolarMass("mg/dL", "mmol/L"))
        assertTrue(Ucum.needsMolarMass("umol/L", "ug/dL"))
        assertFalse(Ucum.needsMolarMass("mg/dL", "g/L"))
        assertFalse(Ucum.needsMolarMass("mg/dL", "U/L"))
        assertNull(Ucum.convertFactor("furlong", "g"))
    }

    @Test fun compatibility() {
        assertTrue(Ucum.compatible("U/l", "[IU]/L"))
        assertFalse(Ucum.compatible("U/l", "[IU]/L", lenient = false))
        assertTrue(Ucum.compatible("µg/dl", "mg/L"))
        assertFalse(Ucum.compatible("µg/dl", "mmol/L"))
        assertFalse(Ucum.compatible("mmol/L", "U/L"))
    }
}

/** BfArM-Tabelle (ucum, ucum_de, anzeige_de) als Zusatz-Nachschlageweg; Auszug inline. */
class UcumDeTableTest {
    private val csv = "ucum,ucum_de,anzeige_de\n" +
        "10*6/uL,10*6/uL,10^6/µl\n" +
        "ug/dL,ug/dL,µg/dl\n" +
        "g/L,g/L,g/l\n" +
        "mL/min/{1.73_m2},mL/min/{1,73_m2},ml/min/{1,73_m²}\n" +
        "%{Abbau},%{Abbau},%{Abbau}\n"

    @org.junit.After fun reset() { Ucum.setTable(null) }

    @Test fun withoutTableNothingChanges() {
        Ucum.setTable(null)
        assertNull(Ucum.displayDe("ug/dL"))
        assertNull(Ucum.parse("furlong"))
    }

    @Test fun displayDeLooksUpUcumAndCanonicalSpelling() {
        Ucum.setTable(csv)
        assertEquals("µg/dl", Ucum.displayDe("ug/dL"))
        assertEquals("g/l", Ucum.displayDe("g/L"))
        assertEquals("µg/dl", Ucum.displayDe("µg/dl"))   // via the canonical spelling
        assertNull(Ucum.displayDe("kg/m3"))
        assertNull(Ucum.displayDe(""))
    }

    @Test fun germanDisplayNamesParseWhenPragmaticParserFails() {
        val c = csv + "mmol/L,mmol/L,Millimol pro Liter\n"
        assertNull(Ucum.parse("Millimol pro Liter"))
        Ucum.setTable(c)
        assertEquals("mmol/L", Ucum.parse("Millimol pro Liter")?.ucum)
        assertEquals("mmol/L", Ucum.toUcum("millimol PRO liter"))   // fallback ignoring case
        assertTrue(Ucum.compatible("Millimol pro Liter", "mmol/L"))
        assertEquals("10*6/uL", Ucum.toUcum("Mio./µl"))   // weiterhin pragmatisch
        assertEquals("10*6/uL", Ucum.toUcum("10^6/µl"))   // display form of the list
        assertNull(Ucum.parse("furlong"))
    }

    @Test fun badTableIsIgnored() {
        Ucum.setTable("foo,bar\n1,2\n")
        assertNull(Ucum.displayDe("g/L"))
    }

    @Test fun hitSubtitleUsesGermanDisplay() {
        val e = CatalogEntry("2345-7", "Glucose", "MCnc", "Ser/Plas", ucum = "ug/dL", scale = "Qn")
        assertTrue(LoincSearch.hit(e).subtitle.contains("· ug/dL ·"))
        Ucum.setTable(csv)
        assertTrue(LoincSearch.hit(e).subtitle.contains("· µg/dl ·"))
    }
}
