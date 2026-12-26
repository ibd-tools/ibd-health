package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ValueEditTest {
    private fun pt(d: String, disp: String, own: Boolean = false, ref: HcRef? = null) =
        LabPoint(LocalDate.parse(d), disp.toDoubleOrNull(), null, disp, null, null, null, hcRef = ref, own = own)

    private fun ser(name: String, cats: List<String> = listOf("Lipide"), loinc: String? = null, key: String = "text:x|mg/dl", pts: List<LabPoint> = emptyList()) =
        LabSeries(key, name, loinc, "mg/dl", cats, pts)

    @Test fun displayNameNormal() = assertEquals("CRP", displayName(ser("CRP")))

    @Test fun displayNameCategoryFallsBack() {
        assertEquals("LOINC 1988-5", displayName(ser("Lipide", loinc = "1988-5")))
        assertEquals("LOINC 1988-5", displayName(ser("  ", loinc = "1988-5")))
        assertEquals("(ohne Namen, Code 10.12)", displayName(ser("lipide", key = "http://x|10.12|mg/dl"), java.util.Locale.GERMAN))
        assertEquals("(ohne Namen, Code abc)", displayName(ser("", key = "text:abc|mg/dl"), java.util.Locale.GERMAN))
    }

    @Test fun hiddenFilter() {
        val a = pt("2024-01-01", "5"); val b = pt("2024-02-01", "6")
        val s = ser("CRP", pts = listOf(a, b))
        val hide = setOf(ValueEdit.pointKey(s.key, a))
        assertEquals("text:x|mg/dl|@1704067200|5.0", ValueEdit.pointKey(s.key, a))
        // old keys (seriesKey|isoDate|display) are still honoured
        val legacy = setOf("text:x|mg/dl|2024-01-01|5")
        assertEquals(listOf(b), ValueEdit.filterHidden(listOf(s), legacy).single().points)
        assertEquals("CRP · 2024-01-01 · 5", ValueEdit.hiddenLabel("text:x|mg/dl|2024-01-01|5", mapOf(s.key to s)))
        assertEquals(listOf(b), ValueEdit.filterHidden(listOf(s), hide).single().points)
        assertTrue(ValueEdit.filterHidden(listOf(s), hide + ValueEdit.pointKey(s.key, b)).isEmpty())
        assertEquals(listOf(s), ValueEdit.filterHidden(listOf(s), emptySet()))
        assertEquals("CRP · 2024-01-01 · 5.0", ValueEdit.hiddenLabel(ValueEdit.pointKey(s.key, a), mapOf(s.key to s)))
    }

    private fun obs(id: String, tag: Boolean = false) =
        """{"resourceType":"Observation","id":"$id",${if (tag) """"meta":{"source":"${FhirBuild.SOURCE_TAG}"},""" else ""}"status":"final",
        "code":{"coding":[{"system":"$LOINC","code":"1988-5"}],"text":"CRP"},"effectiveDateTime":"2024-01-01",
        "valueQuantity":{"value":5,"unit":"mg/L"}}"""

    @Test fun dedupeOwnWinsWithItsRef() {
        val foreign = Fhir.HcResource(obs("a"), HcRef("a", "srcF"), false)
        val own = Fhir.HcResource(obs("a"), HcRef("a", "srcO"), true)
        for (list in listOf(listOf(foreign, own), listOf(own, foreign))) {
            val r = Fhir.dedupe(list).single()
            assertEquals("srcO", r.ref!!.sourceId); assertTrue(r.own)
        }
        val tagged = Fhir.HcResource(obs("b", true), HcRef("b", "s1"), false)
        val plain = Fhir.HcResource(obs("b"), HcRef("b", "s2"), false)
        assertEquals("s1", Fhir.dedupe(listOf(plain, tagged)).single().ref!!.sourceId)
        assertEquals(2, Fhir.dedupe(listOf(foreign, Fhir.HcResource(obs("c")))).size)
    }

    /** FHIR IDs are unique per source only: two foreign sources may both use “1” for different results. */
    @Test fun dedupeKeepsSameIdOfUnrelatedSources() {
        val a = Fhir.HcResource(obs("1"), HcRef("1", "hospitalA")); val b = Fhir.HcResource(obs("1"), HcRef("1", "hospitalB"))
        assertEquals(listOf(a, b), Fhir.dedupe(listOf(a, b)))
        assertEquals(1, Fhir.dedupe(listOf(a, a.copy())).size)
        val own = Fhir.HcResource(obs("1"), HcRef("1", "srcO"), true)
        assertEquals(listOf(own), Fhir.dedupe(listOf(a, b, own)))
        assertEquals(listOf(own), Fhir.dedupe(listOf(own, a, b)))
    }

    @Test fun parseResourcesCarriesRef() {
        val d = Fhir.parseResources(listOf(Fhir.HcResource(obs("a"), HcRef("a", "s"), true)), emptyList())
        val p = d.series.single().points.single()
        assertEquals(HcRef("a", "s"), p.hcRef); assertTrue(p.own)
        val legacy = Fhir.parseAll(listOf(obs("a")), emptyList()).series.single().points.single()
        assertNull(legacy.hcRef); assertFalse(legacy.own)
    }

    @Test fun collisionDetected() {
        val old = HcRef("a-20240101", "s")
        val s = ser("CRP", pts = listOf(pt("2024-02-01", "6", true, HcRef("a-20240201", "s"))))
        assertEquals(null, ValueEdit.collision(listOf(s), old, "a-20240101"))
        assertTrue(ValueEdit.collision(listOf(s), old, "a-20240201") != null)
    }

    @Test fun pointKeyIgnoresDisplayFormatting() {
        val a = LabPoint(LocalDate.parse("2024-01-01"), 5.123456, null, "5,12", null, null, null)
        val b = a.copy(display = "5.12")
        assertEquals(ValueEdit.pointKey("k", a), ValueEdit.pointKey("k", b))
        assertTrue(ValueEdit.pointKey("k", a) != ValueEdit.pointKey("k", a.copy(value = 5.12)))
        val c = a.copy(value = 5.0, comparator = "<")
        assertTrue(ValueEdit.pointKey("k", a.copy(value = 5.0)) != ValueEdit.pointKey("k", c))
    }

    @Test fun deleteResultNote() {
        assertEquals(null, HcDeleteResult(2, 2, 0).note())
        assertEquals(UiText(R.string.import_log_core_note_skipped, 1, 3, 2), HcDeleteResult(3, 1, 2).note())
        assertFalse(HcDeleteResult(1, 0, 1).complete)
    }
}
