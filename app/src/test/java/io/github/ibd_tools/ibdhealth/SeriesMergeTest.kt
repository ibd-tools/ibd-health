package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SeriesMergeTest {
    private fun p(d: String, v: Double, lo: Double? = null, hi: Double? = null, flag: String? = null) =
        LabPoint(LocalDate.parse(d), v, null, fmt(v), lo, hi, flag)

    private fun s(key: String, unit: String, cats: List<String>, loinc: String?, vararg pts: LabPoint, name: String = "Alpha-2-Globulin") =
        LabSeries(key, name, loinc, unit, cats, pts.toList())

    private val old = "https://x/CodeSystem/parameter|elektrophorese-alpha-2-globulin|%"
    private val new = "loinc:2865-2|%"

    @Test fun mergesHistoryWithSinglePoint() {
        val a = s(old, "%", listOf("Elektrophorese"), null, p("2030-01-01", 7.0), p("2030-02-01", 8.0))
        val b = s(new, "%", listOf("Protein"), "2865-2", p("2030-03-01", 9.0))
        val r = SeriesMerge.merge(listOf(a, b))
        assertEquals(1, r.size)
        val m = r[0]
        assertEquals(old, m.key)
        assertEquals("2865-2", m.loinc)
        assertEquals(listOf("Elektrophorese", "Protein"), m.categories)
        assertEquals(listOf(7.0, 8.0, 9.0), m.points.map { it.value })
    }

    @Test fun tieKeepsLoincKey() {
        val a = s(old, "%", listOf("A"), null, p("2030-01-01", 7.0))
        val b = s(new, "%", listOf("A"), "2865-2", p("2030-03-01", 9.0))
        assertEquals(new, SeriesMerge.merge(listOf(a, b))[0].key)
    }

    @Test fun duplicateDateKeepsPointWithRef() {
        val a = s(old, "%", listOf("A"), null, p("2030-01-01", 7.0), p("2030-02-01", 8.0))
        val b = s(new, "%", listOf("A"), "1", p("2030-02-01", 8.0, 5.0, 9.0, "N"))
        val m = SeriesMerge.merge(listOf(a, b))[0]
        assertEquals(2, m.points.size)
        assertEquals(5.0, m.points[1].refLow!!, 0.0)
    }

    @Test fun differentUnitNotMerged() {
        val a = s(old, "%", listOf("A"), null, p("2030-01-01", 7.0))
        val b = s(new, "g/l", listOf("A"), "1", p("2030-03-01", 9.0))
        assertEquals(2, SeriesMerge.merge(listOf(a, b)).size)
    }

    @Test fun mgDlMergedWithConversionToNewestUnit() {
        val a = s("k1", "mg/dl", listOf("A"), null, p("2030-01-01", 10.0, 5.0, 20.0), name = "Foo")
        val b = s("loinc:9|mg/l", "mg/l", listOf("A"), "9", p("2030-03-01", 120.0), name = "Foo")
        val m = SeriesMerge.merge(listOf(a, b)).single()
        assertEquals("mg/l", m.unit)
        assertEquals(100.0, m.points[0].value!!, 1e-9)
        assertEquals(50.0, m.points[0].refLow!!, 1e-9)
        assertEquals("100", m.points[0].display)
    }

    @Test fun derivedAndOtherNamesUntouched() {
        val a = s("derived:NLR", "", listOf("A"), null, p("2030-01-01", 2.0), name = "NLR (berechnet)")
        val b = s("x", "", listOf("A"), null, p("2030-01-01", 2.0), name = "NLR")
        val c = s("y", "%", listOf("A"), null, p("2030-01-01", 2.0), name = "Other")
        assertEquals(3, SeriesMerge.merge(listOf(a, b, c)).size)
        assertNull(SeriesMerge.merge(listOf(a)).single().loinc)
    }

    @Test fun tiePrefersOwnPoint() {
        val foreign = p("2030-02-01", 8.0, 5.0, 9.0, "N")
        val own = foreign.copy(own = true, hcRef = HcRef("r1", "src"))
        val a = s(old, "%", listOf("A"), null, foreign)
        val b = s(new, "%", listOf("A"), "1", own)
        for (list in listOf(listOf(a, b), listOf(b, a))) {
            val m = SeriesMerge.merge(list)[0].points.single()
            assertEquals(true, m.own); assertEquals(HcRef("r1", "src"), m.hcRef)
        }
    }

    @Test fun foreignWithRefStillBeatsOwnWithout() {
        val foreign = p("2030-02-01", 8.0, 5.0, 9.0, "N")
        val own = p("2030-02-01", 8.0).copy(own = true, hcRef = HcRef("r1", "src"))
        val m = SeriesMerge.merge(listOf(s(old, "%", listOf("A"), null, own), s(new, "%", listOf("A"), "1", foreign)))[0]
        assertEquals(5.0, m.points.single().refLow!!, 0.0)
    }
}
