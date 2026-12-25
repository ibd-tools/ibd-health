package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import kotlin.math.abs

/** Synthetic examples in the format of fhir_export.py (no real values). */
class FhirTest {
    private fun obs(id: String, date: String, value: String, extra: String = "", cats: String = "") = """
        {"resourceType":"Observation","id":"$id","status":"final",
         "category":[{"coding":[{"system":"$OBS_CATEGORY","code":"laboratory"}]}$cats],
         "code":{"coding":[{"system":"$LOINC","code":"1988-5"}],"text":"CRP"},
         "effectiveDateTime":"$date", $value $extra}
    """.trimIndent()

    private val cat = """,{"coding":[{"system":"$LOCAL_CATEGORY","code":"entzuendung","display":"Entzündung"}],"text":"Entzündung"}"""

    @Test fun quantityWithRangeAndFlag() {
        val o = Fhir.observation(obs("a", "2026-03-05",
            """"valueQuantity":{"value":8.0,"unit":"mg/L","system":"http://unitsofmeasure.org","code":"mg/L"}""",
            ""","referenceRange":[{"high":{"value":5}}],"interpretation":[{"coding":[{"code":"H"}]}]""", cat))!!
        assertEquals("CRP", o.name)
        assertEquals("1988-5", o.loinc)
        assertEquals(listOf("Entzündung"), o.categories)
        assertEquals(8.0, o.point.value!!, 1e-9)
        assertNull(o.point.refLow)
        assertEquals(5.0, o.point.refHigh!!, 1e-9)
        assertTrue(o.point.abnormal)
        assertEquals(LocalDate.of(2026, 3, 5), o.point.date)
    }

    @Test fun censoredValue() {
        val o = Fhir.observation(obs("b", "2026-03-06",
            """"valueQuantity":{"value":0.6,"comparator":"<","unit":"mg/L"}"""))!!
        assertEquals("<", o.point.comparator)
        assertEquals("<0.6", o.point.display)
        assertFalse(o.point.abnormal)
        assertEquals(listOf<String>(), o.categories)
    }

    @Test fun codedAndStringValues() {
        val neg = Fhir.observation(obs("c", "2026-03-07",
            """"valueCodeableConcept":{"coding":[{"system":"http://snomed.info/sct","code":"260385009","display":"Negative"}],"text":"negativ"}"""))!!
        assertNull(neg.point.value)
        assertEquals("negativ", neg.point.display)
        val str = Fhir.observation(obs("d", "2026-03-08", """"valueString":"Freitext""""))!!
        assertEquals("Freitext", str.point.display)
    }

    @Test fun groupingDeduplicatesAndUnitsSplit() {
        val a = Fhir.observation(obs("a", "2026-01-01", """"valueQuantity":{"value":2,"unit":"mg/L"}"""))!!
        val dup = Fhir.observation(obs("a2", "2026-01-01", """"valueQuantity":{"value":2,"unit":"mg/L"}""",
            ""","referenceRange":[{"high":{"value":5}}]""", cat))!!
        val b = Fhir.observation(obs("b", "2026-02-01", """"valueQuantity":{"value":3,"unit":"mg/L"}"""))!!
        val other = Fhir.observation(obs("c", "2026-02-01", """"valueQuantity":{"value":30,"unit":"mg/dL"}"""))!!
        val g = Fhir.group(listOf(b, a, dup, other))
        assertEquals(2, g.size)
        val mgl = g.first { it.unit == "mg/L" }
        assertEquals(2, mgl.points.size)                       // duplicate merged …
        assertEquals(5.0, mgl.points[0].refHigh!!, 1e-9)       // … with the more informative point
        assertEquals(listOf("Entzündung"), mgl.categories)
        assertEquals(mgl.points[0], mgl.latestRef)
    }

    @Test fun medicationStatement() {
        val t = Fhir.medicationStatement("""
            {"resourceType":"MedicationStatement","id":"v","status":"active",
             "medicationCodeableConcept":{"text":"Ustekinumab"},"subject":{"display":"Patient"},
             "effectivePeriod":{"start":"2026-03-05"},"dosage":[{"text":"Ustekinumab"}]}""")!!
        assertEquals("Ustekinumab", t.name)
        assertNull(t.end)
        assertNull(Fhir.medicationStatement("""{"resourceType":"Medication","id":"x"}"""))
    }

    @Test fun presetsResolve() {
        val s = listOf("CRP", "Calprotectin", "Neutrophile absolut", "Neutrophile").map {
            LabSeries(it, it, null, "", listOf(if (it.startsWith("N")) "Differentialblutbild" else "Entzündung"),
                listOf(LabPoint(LocalDate.of(2026, 1, 1), 1.0, null, "1", null, null, null)))
        }
        assertEquals("Neutrophile absolut", Presets.find("Neutrophile absolut", s)!!.name)
        assertEquals("Neutrophile", Presets.find("neutrophile", s)!!.name)   // exact before substring
        assertNull(Presets.find("Neutro", s))                                 // not unique
        val routine = Presets.resolve(Presets.DEFAULT.first { it.id == "routine" }, s)
        assertEquals(listOf("CRP", "Calprotectin", "Neutrophile absolut", "Neutrophile"), routine.map { it.name })
    }

    @Test fun ticks() {
        val (t, step) = niceTicks(0.0, 9.3, 5)
        assertEquals(2.0, step, 1e-12)
        assertEquals(listOf(0.0, 2.0, 4.0, 6.0, 8.0), t)
        assertEquals("0.5", tickLabel(0.5, 0.5))
    }

    @Test fun panAndZoomStayInside() {
        val full = DateRange(LocalDate.of(2024, 1, 1), LocalDate.of(2026, 12, 31))
        val r = DateRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        assertEquals(full.end, r.panBy(100, full).end)                       // bounded on the right
        assertEquals(r.days, r.panBy(100, full).days)                         // length stays
        assertEquals(LocalDate.of(2025, 12, 1), r.panBy(-31, full).start)
        val z = r.zoomBy(2f, 0.5f, full)
        assertTrue(abs(z.days - r.days / 2) <= 1)
        assertTrue(abs((z.start.toEpochDay() + z.end.toEpochDay()) / 2 - (r.start.toEpochDay() + r.end.toEpochDay()) / 2) <= 1)
        assertEquals(full, r.zoomBy(0.01f, 0.5f, full))                       // fully zoomed out = everything
        assertEquals(DateRange.MIN_DAYS, r.zoomBy(1000f, 0.3f, full).days)    // minimum span
    }
}
