package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Equivalent units end up in one series (synthetic values). */
class EquivalentUnitsTest {
    private fun obs(code: String, date: String, v: Double, unit: String, lo: Double? = null, hi: Double? = null, cmp: String? = null): String {
        val rr = if (lo != null || hi != null)
            ""","referenceRange":[{${listOfNotNull(lo?.let { "\"low\":{\"value\":$it}" }, hi?.let { "\"high\":{\"value\":$it}" }).joinToString(",")}}]"""
        else ""
        val c = if (cmp != null) ""","comparator":"$cmp"""" else ""
        return """{"resourceType":"Observation","status":"final","code":{"coding":[{"system":"http://loinc.org","code":"$code"}],"text":"P$code"},
            "effectiveDateTime":"$date","valueQuantity":{"value":$v,"unit":"$unit"$c}$rr}"""
    }

    private fun parse(vararg o: String) = Fhir.parseAll(o.toList(), emptyList()).series

    @Test fun calprotectinMergesIntoDominantUnit() {
        val s = parse(
            obs("1", "2030-01-01", 50.0, "µg/g"), obs("1", "2030-02-01", 80.0, "µg/g"),
            obs("1", "2030-03-01", 120.0, "mg/kg", lo = 0.0, hi = 50.0, cmp = "<"),
        )
        assertEquals(1, s.size)
        assertEquals("µg/g", s[0].unit)
        assertEquals("loinc:1|µg/g", s[0].key)
        val p = s[0].points.last()
        assertEquals(120.0, p.value!!, 1e-9)
        assertEquals("<120", p.display)
        assertEquals(50.0, p.refHigh!!, 1e-9)
    }

    @Test fun mgPerDlVsMgPerLFactorTen() {
        val s = parse(obs("2", "2030-01-01", 5.0, "mg/L"), obs("2", "2030-02-01", 6.0, "mg/L"),
            obs("2", "2030-03-01", 0.7, "mg/dL", hi = 0.5))
        assertEquals(1, s.size)
        assertEquals("mg/L", s[0].unit)
        assertEquals("7", s[0].points.last().display)
        assertEquals(5.0, s[0].points.last().refHigh!!, 1e-9)
    }

    @Test fun tieTakesNewestUnit() {
        val s = parse(obs("3", "2030-01-01", 1.0, "µg/l"), obs("3", "2030-02-01", 2.0, "ng/ml"))
        assertEquals(1, s.size)
        assertEquals("ng/ml", s[0].unit)
        assertEquals(listOf("1", "2"), s[0].points.map { it.display })
    }

    @Test fun massVsMolStaySeparate() {
        val s = parse(obs("4", "2030-01-01", 90.0, "mg/dL"), obs("4", "2030-02-01", 5.0, "mmol/L"))
        assertEquals(2, s.size)
        assertEquals(setOf("mg/dL", "mmol/L"), s.map { it.unit }.toSet())
    }

    @Test fun unknownUnitStays() {
        val s = parse(obs("5", "2030-01-01", 1.0, "foo"), obs("5", "2030-02-01", 2.0, "mg/L"))
        assertEquals(2, s.size)
    }

    @Test fun differentCodesNotMerged() {
        assertEquals(2, parse(obs("6", "2030-01-01", 1.0, "mg/L"), obs("7", "2030-01-01", 1.0, "g/L")).size)
    }

    @Test fun enzymeUandIU() {
        val s = parse(obs("8", "2030-01-01", 30.0, "U/l"), obs("8", "2030-02-01", 31.0, "U/l"), obs("8", "2030-03-01", 32.0, "IU/l"))
        assertEquals(1, s.size)
        assertEquals("32", s[0].points.last().display)
    }

    @Test fun unitsEquivalentFunction() {
        assertTrue(Fhir.unitsEquivalent("µg/g", "mg/kg"))
        assertTrue(Fhir.unitsEquivalent("µg/l", "ng/ml"))
        assertTrue(Fhir.unitsEquivalent("U/l", "IU/l"))
        assertTrue(Fhir.unitsEquivalent("mg/dL", "mg/L"))
        assertFalse(Fhir.unitsEquivalent("mg/dL", "mmol/L"))
        assertFalse(Fhir.unitsEquivalent("foo", "foo2"))
        assertTrue(Fhir.unitsEquivalent("kat/l", "U/l"))  // strikt umrechenbar (Faktor 6e7)
    }
}
