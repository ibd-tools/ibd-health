package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoincBackfillTest {
    private fun obs(id: String, text: String, vararg codings: Pair<String, String>): String {
        val c = org.json.JSONArray()
        for ((s, code) in codings) c.put(JSONObject().put("system", s).put("code", code).put("display", text))
        return JSONObject().put("resourceType", "Observation").put("id", id)
            .put("meta", JSONObject().put("source", FhirBuild.SOURCE_TAG))
            .put("code", JSONObject().put("coding", c).put("text", text))
            .put("valueString", "x").toString()
    }
    private val local = FlavorIds.FHIR_BASE + "CodeSystem/parameter"

    @Test fun plansOnlyUnassignedLocalOnes() {
        val res = listOf(
            obs("zink-20240101", "Zink", local to "zink"),
            obs("zink-20240201", "ZINK", local to "zink"),
            obs("crp-20240101", "CRP", "http://loinc.org" to "1988-5"),
            obs("eisen-20240101", "Eisen", local to "eisen"),
            "kaputt",
        )
        val p = LoincBackfill.plan(res, mapOf("Zink" to "2345-7", "CRP" to "1988-5", "Ungueltig" to "123"))
        assertEquals(2, p.count); assertEquals(1, p.params); assertEquals(mapOf("Zink" to 2), p.perParam)
        val o = JSONObject(p.updates[0].json)
        assertEquals("zink-20240101", o.getString("id"))
        val cod = o.getJSONObject("code").getJSONArray("coding")
        assertEquals(2, cod.length())
        assertEquals("http://loinc.org", cod.getJSONObject(0).getString("system"))
        assertEquals("2345-7", cod.getJSONObject(0).getString("code"))
        assertEquals("Zink", cod.getJSONObject(0).getString("display"))
        assertEquals(local, cod.getJSONObject(1).getString("system"))
        assertEquals("x", o.getString("valueString"))
        assertEquals(FhirBuild.SOURCE_TAG, o.getJSONObject("meta").getString("source"))
    }

    @Test fun emptyWithoutAssignments() {
        assertTrue(LoincBackfill.plan(listOf(obs("a-1", "Zink", local to "zink")), emptyMap()).updates.isEmpty())
    }

    @Test fun recordBackfillRequiresMatchingUnitAndSupportsAliases() {
        fun quantityObservation(id: String, name: String, unit: String): String =
            JSONObject(obs(id, name, local to name.lowercase())).apply {
                remove("valueString")
                put("valueQuantity", JSONObject().put("value", 1).put("unit", unit))
            }.toString()

        val resources = listOf(
            quantityObservation("zn-good", "Zn", "mg/dL"),
            quantityObservation("zn-wrong-unit", "Zn", "mmol/L"),
            obs("zn-no-unit", "Zn", local to "zn"),
        )
        val assignments = listOf(LoincAssignment("Zink", "2345-7", "mg/dL", "d", listOf("Zn")))
        val plan = LoincBackfill.planRecords(resources, assignments)
        assertEquals(1, plan.count)
        assertEquals("zn-good", plan.updates.single().id)
        assertEquals("Zink", plan.updates.single().param)
    }
}
