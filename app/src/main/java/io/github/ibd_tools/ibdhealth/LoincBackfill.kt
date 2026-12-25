package io.github.ibd_tools.ibdhealth

import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure (no Android): plan of which of our own observations in Health Connect get the user-confirmed LOINC code
 * added afterwards. Only observations without a LOINC coding whose code.text or display matches an
 * assigned parameter name (ParamMatcher.normName). Everything else stays unchanged; the ID stays the same,
 * so that an upsert in our own data source replaces the resource.
 */
object LoincBackfill {
    const val LOINC = "http://loinc.org"

    data class Update(val id: String, val param: String, val code: String, val json: String)
    /** [perParam]: display name of the parameter → count; [updates] only the resources to be changed. */
    data class Plan(val updates: List<Update>, val perParam: Map<String, Int>) {
        val count: Int get() = updates.size
        val params: Int get() = perParam.size
    }

    fun plan(resources: List<String>, assignments: Map<String, String>): Plan {
        val a = HashMap<String, Pair<String, String>>()   // Legacy name-only assignments.
        for ((n, c) in assignments) {
            val k = ParamMatcher.normName(n)
            if (k.isNotEmpty() && loincValid(c.trim())) a[k] = n.trim() to c.trim()
        }
        if (a.isEmpty()) return Plan(emptyList(), emptyMap())
        return planMatching(resources) { name, _ -> a[ParamMatcher.normName(name)] }
    }

    fun planRecords(resources: List<String>, assignments: List<LoincAssignment>): Plan =
        planMatching(resources) { name, unit ->
            LoincReconcile.assignmentFor(name, unit, assignments)?.let { it.name to it.code }
        }

    private fun planMatching(
        resources: List<String>,
        match: (name: String, unit: String) -> Pair<String, String>?,
    ): Plan {
        val updates = ArrayList<Update>()
        val per = java.util.TreeMap<String, Int>(String.CASE_INSENSITIVE_ORDER)
        for (s in resources) {
            val o = runCatching { JSONObject(s) }.getOrNull() ?: continue
            if (o.optString("resourceType") != "Observation") continue
            val id = o.optString("id")
            if (id.isEmpty()) continue
            val code = o.optJSONObject("code") ?: continue
            val coding = code.optJSONArray("coding") ?: JSONArray()
            var hasLoinc = false
            val names = ArrayList<String>()
            code.optString("text").takeIf { it.isNotBlank() }?.let { names += it }
            for (i in 0 until coding.length()) {
                val c = coding.optJSONObject(i) ?: continue
                if (c.optString("system") == LOINC) hasLoinc = true
                else c.optString("display").takeIf { it.isNotBlank() }?.let { names += it }
            }
            if (hasLoinc) continue
            val quantity = o.optJSONObject("valueQuantity")
            val unit = quantity?.optString("unit")?.takeIf { it.isNotBlank() }
                ?: quantity?.optString("code")?.takeIf { it.isNotBlank() }.orEmpty()
            val hits = names.mapNotNull { match(it, unit) }.distinct()
            val hit = hits.singleOrNull() ?: continue
            val newCoding = JSONArray().put(JSONObject().put("system", LOINC).put("code", hit.second).put("display", hit.first))
            for (i in 0 until coding.length()) newCoding.put(coding.get(i))
            code.put("coding", newCoding)
            updates += Update(id, hit.first, hit.second, o.toString())
            per[hit.first] = (per[hit.first] ?: 0) + 1
        }
        return Plan(updates, LinkedHashMap(per))
    }
}
