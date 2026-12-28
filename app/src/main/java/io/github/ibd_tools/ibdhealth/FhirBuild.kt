package io.github.ibd_tools.ibdhealth

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.Normalizer

/** Row from loinc.csv: LOINC (verified only), UCUM unit of the table, factor table→UCUM, export flag. */
data class LoincInfo(
    val loinc: String,
    val ucum: String,
    val faktor: Double,
    val export: Boolean,
    val categories: List<String> = emptyList(),
)

/**
 * Builds from a reviewed report row a FHIR Observation with a deterministic ID,
 * so that repeated imports do not create duplicates.
 * meta.source marks resources from the app; when reading, the app version wins for the same ID.
 */
object FhirBuild {
    const val SOURCE_TAG = "urn:laborviewer:befund-import"
    private const val UCUM = "http://unitsofmeasure.org"
    private const val SNOMED = "http://snomed.info/sct"
    private const val LOCAL = FlavorIds.FHIR_BASE + "CodeSystem/parameter"
    private const val CAT = "http://terminology.hl7.org/CodeSystem/observation-category"
    private const val LOCAL_CAT = FlavorIds.FHIR_BASE + "CodeSystem/kategorie"
    private const val INTERP = "http://terminology.hl7.org/CodeSystem/v3-ObservationInterpretation"
    private val NEG = setOf("neg", "negativ", "negative", "nicht reaktiv", "nicht nachgewiesen", "nicht nachg.")
    private val POS = setOf("pos", "positiv", "positive", "reaktiv")

    /** [NEG] as [ParamMatcher.parseRef] returns text references (without spaces). */
    private val NEG_REF = NEG.map { it.replace(" ", "") }.toSet()

    fun slug(s: String): String {
        val t = s.lowercase().replace("ß", "ss").replace("ä", "ae").replace("ö", "oe").replace("ü", "ue")
        val a = Normalizer.normalize(t, Normalizer.Form.NFKD).filter { it.code < 128 }
        return a.replace(Regex("[^a-z0-9]+"), "-").trim('-')
    }

    fun rnd(v: Double, sig: Int = 6): Double = BigDecimal(v).round(MathContext(sig, RoundingMode.HALF_EVEN)).toDouble()

    private sealed interface V
    private data class Qty(val comparator: String?, val value: Double) : V
    private data class Concept(val neg: Boolean) : V
    private data class Str(val text: String) : V

    fun isNumeric(raw: String): Boolean = parseValue(raw) is Qty

    private fun parseValue(raw: String): V? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        Regex("""^([<>]=?|[≤≥])?\s*(\d*[.,]?\d+)$""").find(s)?.let { m ->
            return Qty(m.groupValues[1].replace("≤", "<=").replace("≥", ">=").ifEmpty { null }, m.groupValues[2].replace(',', '.').toDouble())
        }
        val low = s.lowercase()
        return when {
            low in NEG -> Concept(true)
            low in POS -> Concept(false)
            else -> Str(s)
        }
    }

    private fun quantity(v: Double, unit: String, sig: Int): JSONObject = JSONObject().put("value", rnd(v, sig)).also {
        if (unit.isNotEmpty()) it.put("unit", unit).put("system", UCUM).put("code", unit)
    }

    private fun performerOf(o: JSONObject): String =
        o.optJSONArray("performer")?.optJSONObject(0)?.optString("display").orEmpty().trim()

    private fun valueSig(o: JSONObject): String = when {
        o.has("valueQuantity") -> o.getJSONObject("valueQuantity").let { "${it.optString("comparator")}${it.optDouble("value")}|${it.optString("unit")}" }
        o.has("valueCodeableConcept") -> o.getJSONObject("valueCodeableConcept").optString("text")
        else -> o.optString("valueString")
    }

    /**
     * Resource IDs that collide (ID = parameter + date): twice in the batch [newJsons] with a different value/lab,
     * or already in [existingJsons] (own source) with a different lab. Same lab = update, not a collision.
     * Unreadable JSON is ignored.
     */
    fun collisions(newJsons: List<String>, existingJsons: List<String>): Set<String> {
        fun parse(j: String) = try { JSONObject(j) } catch (e: Exception) { null }
        val out = LinkedHashSet<String>()
        val seen = HashMap<String, JSONObject>()
        for (o in newJsons.mapNotNull { parse(it) }) {
            val id = o.optString("id")
            if (id.isEmpty()) continue
            val prev = seen[id]
            if (prev != null && (valueSig(prev) != valueSig(o) || performerOf(prev) != performerOf(o))) out += id
            seen[id] = o
        }
        val existing = existingJsons.mapNotNull { parse(it) }.associateBy { it.optString("id") }
        for ((id, o) in seen) {
            val e = existing[id] ?: continue
            val a = performerOf(e); val b = performerOf(o)
            if (a.isNotEmpty() && b.isNotEmpty() && a != b) out += id
        }
        return out
    }

    private fun parsed(j: String): JSONObject? = try { JSONObject(j) } catch (e: Exception) { null }

    /** Same parameter and day already stored by this app, but with another value. [old] and [new] are display texts. */
    data class Change(val id: String, val old: String, val new: String)

    private fun text(o: JSONObject): String = when {
        o.has("valueQuantity") -> o.getJSONObject("valueQuantity").let { "${it.optString("comparator")}${fmt(it.optDouble("value"))} ${it.optString("unit")}".trim() }
        o.has("valueCodeableConcept") -> o.getJSONObject("valueCodeableConcept").optString("text")
        else -> o.optString("valueString")
    }

    fun changes(newJsons: List<String>, existingJsons: List<String>): List<Change> {
        val existing = existingJsons.mapNotNull { parsed(it) }.associateBy { it.optString("id") }
        return newJsons.mapNotNull { parsed(it) }.mapNotNull { o ->
            val e = existing[o.optString("id")] ?: return@mapNotNull null
            if (valueSig(e) == valueSig(o)) null
            else Change(o.optString("id"), "${e.optJSONObject("code")?.optString("text").orEmpty()} ${e.optString("effectiveDateTime").take(10)}: ${text(e)}", text(o))
        }.distinctBy { it.id }
    }

    /** The resource under a free ID (“crp-20260305-2”), to keep a second measurement of the same day. */
    fun withFreeId(json: String, taken: Set<String>): String {
        val o = JSONObject(json); val id = o.getString("id")
        var k = 2; while ("$id-$k" in taken) k++
        return o.put("id", "$id-$k").toString()
    }

    /** dateIso: YYYY-MM-DD. kategorien: categories of the parameter from the app (empty = only “laboratory”). */
    fun observation(
        row: BefundRow, dateIso: String, entry: MapEntry, info: LoincInfo,
        kategorien: List<String>, lab: String,
    ): JSONObject? {
        val v = parseValue(row.wert) ?: return null
        val param = entry.ziel
        val coding = JSONArray().put(
            if (info.loinc.isNotEmpty()) JSONObject().put("system", "http://loinc.org").put("code", info.loinc)
            else JSONObject().put("system", LOCAL).put("code", slug(param)).put("display", param))
        val cats = JSONArray().put(JSONObject().put("coding", JSONArray().put(
            JSONObject().put("system", CAT).put("code", "laboratory").put("display", "Laboratory"))))
        for (k in kategorien.map { it.trim() }.filter { it.isNotEmpty() }) {
            cats.put(JSONObject().put("coding", JSONArray().put(
                JSONObject().put("system", LOCAL_CAT).put("code", slug(k)).put("display", k))).put("text", k))
        }
        val obs = JSONObject()
            .put("resourceType", "Observation")
            .put("id", slug(param).take(50) + "-" + dateIso.replace("-", ""))
            .put("meta", JSONObject().put("source", SOURCE_TAG))
            .put("status", "final")
            .put("category", cats)
            .put("code", JSONObject().put("coding", coding).put("text", param))
            .put("effectiveDateTime", dateIso)
        val labClean = lab.replace(Regex("""\s*\(.*\)\s*$"""), "").split(" / ")[0].trim()
        if (labClean.isNotEmpty()) obs.put("performer", JSONArray().put(JSONObject().put("display", labClean)))

        val f = info.faktor
        val fLab = entry.faktor
        val ref = ParamMatcher.parseRef(row.referenz)
        val numRef = ref != null && ref.kind in setOf("range", "max", "min")
        when (v) {
            is Qty -> {
                val table = v.value * fLab
                val q = quantity(table * f, info.ucum, if (f == 1.0) 6 else 3)
                v.comparator?.let { q.put("comparator", it) }
                obs.put("valueQuantity", q)
            }
            is Concept -> obs.put("valueCodeableConcept", JSONObject()
                .put("coding", JSONArray().put(
                    if (v.neg) JSONObject().put("system", SNOMED).put("code", "260385009").put("display", "Negative")
                    else JSONObject().put("system", SNOMED).put("code", "10828004").put("display", "Positive")))
                .put("text", row.wert.trim()))
            is Str -> obs.put("valueString", v.text)
        }
        // Reference and flag for all value types: also NEG/POS and text values
        if (numRef && ref != null) {
            val rr = JSONObject()
            ref.lo?.let { rr.put("low", quantity(it * fLab * f, info.ucum, if (fLab * f == 1.0) 6 else 4)) }
            ref.hi?.let { rr.put("high", quantity(it * fLab * f, info.ucum, if (fLab * f == 1.0) 6 else 4)) }
            obs.put("referenceRange", JSONArray().put(rr))
        }
        interpretation(row.flag, v, ref)?.let { (c, d) ->
            obs.put("interpretation", JSONArray().put(JSONObject().put("coding", JSONArray().put(
                JSONObject().put("system", INTERP).put("code", c).put("display", d)))))
        }
        return obs
    }

    /** Interpretation code: the lab's flag first, otherwise value against reference. Null if undecidable or if the flag contradicts them, so that nothing is claimed without a basis. */
    private fun interpretation(flag: String, v: V, ref: Ref?): Pair<String, String>? {
        val high = "H" to "High"; val low = "L" to "Low"; val normal = "N" to "Normal"
        val lo = ref?.lo; val hi = ref?.hi
        val own = when (v) {
            is Concept -> if (v.neg) normal else if (ref?.text in NEG_REF) "A" to "Abnormal" else null
            is Str -> null
            is Qty -> when {
                lo == null && hi == null -> null
                v.comparator == null -> if (lo != null && v.value < lo) low else if (hi != null && v.value > hi) high else normal
                v.comparator.startsWith(">") -> if (hi != null) high.takeIf { v.value >= hi } else normal.takeIf { v.value >= lo!! }
                else -> if (lo != null) low.takeIf { v.value <= lo } else normal.takeIf { v.value <= hi!! }
            }
        }
        val printed = when (flag) { "+" -> high; "-" -> low; else -> return own }
        // On the limit itself a flag is no contradiction (“5.0 +” with “< 5.0”)
        val onLimit = v is Qty && v.value == (if (flag == "+") hi else lo)
        return printed.takeIf { v !is Qty || own == null || own == printed || (own == normal && onLimit) }
    }
}
