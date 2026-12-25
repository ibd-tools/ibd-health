package io.github.ibd_tools.ibdhealth

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.TreeMap

/** Same inputs as fhir_export.observation() (Python); the expectation is its output, generated with made-up values. */
class FhirBuildTest {
    private fun canon(x: Any?): Any? = when (x) {
        is JSONObject -> TreeMap<String, Any?>().also { m -> x.keys().forEach { k -> m[k] = canon(x.get(k)) } }
        is JSONArray -> (0 until x.length()).map { canon(x.get(it)) }
        is Number -> x.toDouble()
        else -> x
    }

    private fun check(expected: String, row: BefundRow, ziel: String, faktor: Double, info: LoincInfo, kat: List<String>, lab: String) {
        val entry = MapEntry("x", "", ziel, faktor, "", null)
        val o = FhirBuild.observation(row, "2026-03-05", entry, info, kat, lab)!!
        o.remove("meta")
        assertEquals(canon(JSONObject(expected.replace("https://example.org/base/", FlavorIds.FHIR_BASE))), canon(o))
    }

    private fun row(wert: String, flag: String, ref: String) = BefundRow(1, "x", wert, flag, ref, "")

    @Test fun rangeNormal() = check(G0, row("12.3", "", "5 - 20"), "Testparameter", 1.0, LoincInfo("1988-5", "mg/L", 1.0, true), listOf("Entzündung"), "Labor Eins")
    @Test fun censoredLocalCodeLabSuffix() = check(G1, row("<2", "", "bis 7"), "Testparameter B", 1.0, LoincInfo("", "mg/L", 1.0, true), emptyList(), "Labor Eins / Laborgemeinschaft X")
    @Test fun conversionAndLow() = check(G2, row("3.4", "-", "> 8.0"), "Testparameter C", 10.0, LoincInfo("9999-9", "umol/L", 0.5, true), listOf("Blutbild", "Eisen"), "Labor Eins")
    @Test fun negative() = check(G3, row("negativ", "", ""), "Testparameter D", 1.0, LoincInfo("1111-1", "", 1.0, true), emptyList(), "")
    @Test fun positiveWithReference() = check(G4, row("positiv", "+", "bis 6"), "Testparameter E", 1.0, LoincInfo("2222-2", "[IU]/mL", 1.0, true), emptyList(), "")
    @Test fun customParameterCategoryIsIncluded() {
        val info = LoincInfo("1988-5", "mg/L", 1.0, true, listOf("Vitamine"))
        val entry = MapEntry("25-OH Vitamin D", "mg/L", "Vitamin D", 1.0, "", null)
        val observation = FhirBuild.observation(row("12.3", "", ""), "2026-03-05", entry, info, info.categories, "")!!

        assertEquals("Vitamine", observation.getJSONArray("category").getJSONObject(1).getString("text"))
    }
    private fun code(wert: String, flag: String, ref: String): String? =
        FhirBuild.observation(row(wert, flag, ref), "2026-03-05", MapEntry("x", "", "P", 1.0, "", null), LoincInfo("", "mg/L", 1.0, true), emptyList(), "")!!
            .optJSONArray("interpretation")?.getJSONObject(0)?.getJSONArray("coding")?.getJSONObject(0)?.getString("code")

    /** “Normal” only with a basis: never for a positive finding, a value without a range or an undecidable limit. */
    @Test fun normalIsNeverGuessed() {
        assertEquals("A", code("positiv", "", "negativ"))
        assertEquals("A", code("reaktiv", "", "nicht reaktiv"))
        assertEquals("N", code("negativ", "", "negativ"))
        assertEquals(null, code("positiv", "", ""))
        assertEquals(null, code("12.3", "", ""))
        assertEquals(null, code("siehe Text", "", "5 - 20"))
        assertEquals("H", code(">200", "", "bis 50"))
        assertEquals("H", code("> 50", "", "5 - 50"))
        assertEquals(null, code(">10", "", "5 - 50"))
        assertEquals("N", code(">90", "", "> 60"))
        assertEquals("L", code("<2", "", "5 - 20"))
        assertEquals(null, code("<10", "", "5 - 20"))
        assertEquals("N", code("<2", "", "bis 7"))
        assertEquals("H", code("12.3", "+", ""))
    }

    @Test fun slugLikePython() {
        assertEquals("kreatinin-jaffe", FhirBuild.slug("Kreatinin (Jaffé)"))
        assertEquals("gluecose-bluemen", FhirBuild.slug("Glücose Blümen"))
    }

    private companion object {
        const val G0 = """{"resourceType": "Observation", "id": "testparameter-20260305", "status": "final", "category": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/observation-category", "code": "laboratory", "display": "Laboratory"}]}, {"coding": [{"system": "https://example.org/base/CodeSystem/kategorie", "code": "entzuendung", "display": "Entzündung"}], "text": "Entzündung"}], "code": {"coding": [{"system": "http://loinc.org", "code": "1988-5"}], "text": "Testparameter"}, "effectiveDateTime": "2026-03-05", "performer": [{"display": "Labor Eins"}], "valueQuantity": {"value": 12.3, "unit": "mg/L", "system": "http://unitsofmeasure.org", "code": "mg/L"}, "referenceRange": [{"low": {"value": 5.0, "unit": "mg/L", "system": "http://unitsofmeasure.org", "code": "mg/L"}, "high": {"value": 20.0, "unit": "mg/L", "system": "http://unitsofmeasure.org", "code": "mg/L"}}], "interpretation": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation", "code": "N", "display": "Normal"}]}]}"""
        const val G1 = """{"resourceType": "Observation", "id": "testparameter-b-20260305", "status": "final", "category": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/observation-category", "code": "laboratory", "display": "Laboratory"}]}], "code": {"coding": [{"system": "https://example.org/base/CodeSystem/parameter", "code": "testparameter-b", "display": "Testparameter B"}], "text": "Testparameter B"}, "effectiveDateTime": "2026-03-05", "performer": [{"display": "Labor Eins"}], "valueQuantity": {"value": 2.0, "comparator": "<", "unit": "mg/L", "system": "http://unitsofmeasure.org", "code": "mg/L"}, "referenceRange": [{"high": {"value": 7.0, "unit": "mg/L", "system": "http://unitsofmeasure.org", "code": "mg/L"}}], "interpretation": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation", "code": "N", "display": "Normal"}]}]}"""
        const val G2 = """{"resourceType": "Observation", "id": "testparameter-c-20260305", "status": "final", "category": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/observation-category", "code": "laboratory", "display": "Laboratory"}]}, {"coding": [{"system": "https://example.org/base/CodeSystem/kategorie", "code": "blutbild", "display": "Blutbild"}], "text": "Blutbild"}, {"coding": [{"system": "https://example.org/base/CodeSystem/kategorie", "code": "eisen", "display": "Eisen"}], "text": "Eisen"}], "code": {"coding": [{"system": "http://loinc.org", "code": "9999-9"}], "text": "Testparameter C"}, "effectiveDateTime": "2026-03-05", "performer": [{"display": "Labor Eins"}], "valueQuantity": {"value": 17.0, "unit": "umol/L", "system": "http://unitsofmeasure.org", "code": "umol/L"}, "referenceRange": [{"low": {"value": 40.0, "unit": "umol/L", "system": "http://unitsofmeasure.org", "code": "umol/L"}}], "interpretation": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation", "code": "L", "display": "Low"}]}]}"""
        const val G3 = """{"resourceType": "Observation", "id": "testparameter-d-20260305", "status": "final", "category": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/observation-category", "code": "laboratory", "display": "Laboratory"}]}], "code": {"coding": [{"system": "http://loinc.org", "code": "1111-1"}], "text": "Testparameter D"}, "effectiveDateTime": "2026-03-05", "valueCodeableConcept": {"coding": [{"system": "http://snomed.info/sct", "code": "260385009", "display": "Negative"}], "text": "negativ"}, "interpretation": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation", "code": "N", "display": "Normal"}]}]}"""
        const val G4 = """{"resourceType": "Observation", "id": "testparameter-e-20260305", "status": "final", "category": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/observation-category", "code": "laboratory", "display": "Laboratory"}]}], "code": {"coding": [{"system": "http://loinc.org", "code": "2222-2"}], "text": "Testparameter E"}, "effectiveDateTime": "2026-03-05", "valueCodeableConcept": {"coding": [{"system": "http://snomed.info/sct", "code": "10828004", "display": "Positive"}], "text": "positiv"}, "referenceRange": [{"high": {"value": 6.0, "unit": "[IU]/mL", "system": "http://unitsofmeasure.org", "code": "[IU]/mL"}}], "interpretation": [{"coding": [{"system": "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation", "code": "H", "display": "High"}]}]}"""
    }

    private fun o(id: String, lab: String?, v: Double) = JSONObject().put("id", id).also {
        if (lab != null) it.put("performer", JSONArray().put(JSONObject().put("display", lab)))
        it.put("valueQuantity", JSONObject().put("value", v).put("unit", "mg/L"))
    }.toString()

    @Test fun collisionsOtherLabSameDay() {
        val ex = listOf(o("p-20260305", "Labor A", 1.0))
        assertEquals(setOf("p-20260305"), FhirBuild.collisions(listOf(o("p-20260305", "Labor B", 2.0)), ex))
        // same lab = update; different day; missing lab: no collision
        assertEquals(emptySet<String>(), FhirBuild.collisions(listOf(o("p-20260305", "Labor A", 2.0), o("p-20260306", "Labor B", 2.0), o("q", null, 1.0)), ex))
    }

    @Test fun collisionsWithinBatch() {
        assertEquals(setOf("a-1"), FhirBuild.collisions(listOf(o("a-1", "L", 1.0), o("a-1", "L", 2.0)), emptyList()))
        assertEquals(emptySet<String>(), FhirBuild.collisions(listOf(o("a-1", "L", 1.0), o("a-1", "L", 1.0)), emptyList()))
    }
}
