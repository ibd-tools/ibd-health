package io.github.ibd_tools.ibdhealth

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate

const val LOINC = "http://loinc.org"
const val OBS_CATEGORY = "http://terminology.hl7.org/CodeSystem/observation-category"
const val LOCAL_CATEGORY = FlavorIds.FHIR_BASE + "CodeSystem/kategorie"
/** Stands for "none"; internal key, also in saved packages. Shown with [categoryLabel]. */
const val NO_CATEGORY = "Ohne Kategorie"
fun categoryLabel(ctx: android.content.Context, c: String): String = if (c == NO_CATEGORY) ctx.getString(R.string.no_category) else ParamNames.category(c)

/** A measured value. Censored values ("<0.6") have value = limit and comparator = "<". */
data class LabPoint(
    val date: LocalDate,
    val value: Double?,          // null = not numeric (negativ, homozygot, …)
    val comparator: String?,     // "<", "<=", ">", ">="
    val display: String,
    val refLow: Double?,
    val refHigh: Double?,
    val flag: String?,           // the lab's interpretation: H, L, N, A, …
    val lab: String? = null,     // performing lab (FHIR performer.display), if exported
    val hcRef: HcRef? = null,    // Health Connect identity of the resource (null = unknown, e.g. computed)
    val own: Boolean = false,    // resource is in the viewer app's own data source (can be edited/deleted)
) : java.io.Serializable {
    val censored get() = comparator != null
    val hasRef get() = refLow != null || refHigh != null

    /** The lab's flag takes precedence; otherwise compare with the point's own reference range. */
    val abnormal: Boolean
        get() = when {
            flag != null -> flag != "N"
            value != null ->
                (refLow != null && isLow(value, comparator, refLow)) || (refHigh != null && isHigh(value, comparator, refHigh))
            else -> false
        }
}

data class LabObservation(
    val key: String,
    val name: String,
    val loinc: String?,
    val unit: String,
    val categories: List<String>,
    val point: LabPoint,
)

data class LabSeries(
    val key: String,
    val name: String,
    val loinc: String?,
    val unit: String,
    val categories: List<String>,
    val points: List<LabPoint>,  // sorted by date
) {
    val numeric get() = points.any { it.value != null }
    val latest get() = points.last()

    /** Most recent point with a reference range — fallback for points without their own. */
    val latestRef: LabPoint? get() = points.lastOrNull { it.hasRef }
}

private val POWER_OF_TEN = Regex("""10\*(\d+)""")
private val MICRO = Regex("""(?<![A-Za-z])u(?=(?:g|l|L|mol|kat|U|IU|m)(?![A-Za-z]))""")

/** Unit as printed on a report: "10*9/L" → "×10⁹/L", "ug/L" → "µg/L". For display only, never for keys, matching or storage. */
fun prettyUnit(u: String): String = u
    .replace(POWER_OF_TEN) { m -> "×10" + m.groupValues[1].map { "⁰¹²³⁴⁵⁶⁷⁸⁹"[it - '0'] }.joinToString("") }
    .replace(MICRO, "µ")
val LabSeries.shownUnit: String get() = prettyUnit(unit)

/** Display name of a series in the language of the app: never empty and never just the category. Logic and storage keep working with [LabSeries.name] or [storedName]. */
fun displayName(s: LabSeries, locale: java.util.Locale = java.util.Locale.getDefault()): String =
    if (hasOwnName(s)) ParamNames.label(s.name, locale) else substituteName(s, locale.language == "de")

/** Like [displayName], but independent of the language: for everything that is saved or compared. */
fun storedName(s: LabSeries): String = if (hasOwnName(s)) s.name else substituteName(s, true)

private fun hasOwnName(s: LabSeries): Boolean = s.name.trim().let { n -> n.isNotEmpty() && s.categories.none { it.trim().equals(n, ignoreCase = true) } }

private fun substituteName(s: LabSeries, german: Boolean): String {
    s.loinc?.takeIf { it.isNotBlank() }?.let { return "LOINC $it" }
    val code = s.key.removeSuffix("|" + s.unit).substringAfter(':').substringAfterLast('|').ifBlank { s.key }
    return if (german) "(ohne Namen, Code $code)" else "(no name, code $code)"
}

data class Therapy(
    val name: String,
    val start: LocalDate,
    val end: LocalDate?,         // null = ongoing
    val dosage: String,
    val longTerm: Boolean? = null,   // set by the user (false = acute); null = judge by the name
    val form: Route? = null,
) {
    /** Name and dosage. The dosage text from Health Connect often names the medication itself or is just its name. */
    val label: String get() = dosage.trim().let { if (it.contains(name.trim(), ignoreCase = true)) it else "$name $it".trim() }
}

data class LabData(
    val series: List<LabSeries>,
    val therapies: List<Therapy>,
    val skipped: Int,            // resources that could not be read
    val diagnostics: String = "",
)

fun JSONArray?.objects(): List<JSONObject> =
    if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONObject.str(name: String): String? =
    if (has(name) && !isNull(name)) optString(name).takeIf { it.isNotEmpty() } else null

private fun JSONObject.dbl(name: String): Double? =
    if (has(name) && !isNull(name)) optDouble(name).takeIf { !it.isNaN() } else null

private val PLAIN_NUMBER = Regex("""^[<>≤≥=]{0,2}\s*[-−]?\d+\.\d+$""")
/** A number as it is written in the language of the app (German: decimal comma). For display only: keys, storage and exports keep the point. */
fun shownNumber(s: String, locale: java.util.Locale = java.util.Locale.getDefault()): String =
    if (locale.language == "de" && PLAIN_NUMBER.matches(s.trim())) s.replace('.', ',') else s
val LabPoint.shown: String get() = shownNumber(display)
fun fmtShown(v: Double): String = shownNumber(fmt(v))

fun fmt(v: Double): String = BigDecimal.valueOf(v).stripTrailingZeros().toPlainString()

object Fhir {

    /** A resource read from Health Connect with identity: [ref] (source + FHIR ID) and whether it comes from our own source. */
    data class HcResource(val json: String, val ref: HcRef? = null, val own: Boolean = false)

    /**
     * Same FHIR ID (type/ID) from several sources: only one version. Rank: own source (2) before resource with
     * SOURCE_TAG (1) before others (0); on a tie the first wins. Resources without a readable ID are all kept.
     * FHIR IDs are only unique per source: if none of the versions comes from this app, those of different sources are
     * unrelated results (two hospitals may both use “1”) and all are kept.
     */
    fun dedupe(list: List<HcResource>): List<HcResource> {
        val byKey = LinkedHashMap<String, HcResource>(); val ranked = HashSet<String>()
        fun rank(r: HcResource) = if (r.own) 2 else if (FhirBuild.SOURCE_TAG in r.json) 1 else 0
        for ((i, r) in list.withIndex()) {
            val o = runCatching { JSONObject(r.json) }.getOrNull()
            val id = o?.optString("id").orEmpty()
            val base = if (o == null || id.isEmpty()) "#$i" else o.optString("resourceType") + "/" + id
            val rank = rank(r)
            if (rank > 0) ranked += base
            val key = if (rank > 0) base else base + "\n" + r.ref?.sourceId.orEmpty()
            val prev = byKey[key]
            if (prev == null || rank > rank(prev)) byKey[key] = r
        }
        return byKey.filterKeys { '\n' !in it || it.substringBeforeLast('\n') !in ranked }.values.toList()
    }

    /** "2024-01-15", "2024-01-15T08:15:00+01:00" → date; partial dates ("2024-03") → first of the month. */
    fun date(s: String?): LocalDate? {
        if (s == null) return null
        return runCatching {
            when {
                s.length >= 10 -> LocalDate.parse(s.substring(0, 10))
                s.length == 7 -> LocalDate.parse("$s-01")
                s.length == 4 -> LocalDate.parse("$s-01-01")
                else -> null
            }
        }.getOrNull()
    }

    private fun conceptText(c: JSONObject?): String? {
        if (c == null) return null
        val coding = c.optJSONArray("coding").objects().firstOrNull()
        return c.str("text") ?: coding?.str("display") ?: coding?.str("code")
    }

    fun observation(json: String, hcRef: HcRef? = null, own: Boolean = false): LabObservation? {
        val o = JSONObject(json)
        if (o.optString("resourceType") != "Observation") return null
        if (o.str("status") == "entered-in-error") return null
        val date = date(o.str("effectiveDateTime"))
            ?: date(o.optJSONObject("effectivePeriod")?.str("start"))
            ?: date(o.str("effectiveInstant"))
            ?: date(o.str("issued"))
            ?: return null

        val code = o.optJSONObject("code") ?: return null
        val codings = code.optJSONArray("coding").objects()
        val loinc = codings.firstOrNull { it.str("system") == LOINC }?.str("code")
        val first = codings.firstOrNull()
        val name = conceptText(code) ?: return null

        var value: Double? = null
        var comparator: String? = null
        var unit = ""
        val display: String
        val q = o.optJSONObject("valueQuantity")
        when {
            q != null && q.dbl("value") != null -> {
                value = q.dbl("value")
                comparator = q.str("comparator")
                unit = q.str("unit") ?: q.str("code") ?: ""
                display = (comparator ?: "") + fmt(value!!)
            }
            o.has("valueCodeableConcept") -> display = conceptText(o.optJSONObject("valueCodeableConcept")) ?: return null
            o.has("valueString") -> display = o.optString("valueString")
            o.has("valueInteger") -> { value = o.optInt("valueInteger").toDouble(); display = fmt(value) }
            o.has("valueBoolean") -> display = if (o.optBoolean("valueBoolean")) "ja" else "nein"
            else -> return null
        }

        val rr = o.optJSONArray("referenceRange").objects().firstOrNull()
        val refLow = rr?.optJSONObject("low")?.dbl("value")
        val refHigh = rr?.optJSONObject("high")?.dbl("value")
        val flag = o.optJSONArray("interpretation").objects().firstOrNull()
            ?.optJSONArray("coding").objects().firstOrNull()?.str("code")

        // All categories except the default „laboratory“ (or other HL7 categories)
        val categories = o.optJSONArray("category").objects().mapNotNull { c ->
            val cs = c.optJSONArray("coding").objects()
            if (cs.any { it.str("system") == OBS_CATEGORY }) null else conceptText(c)
        }.distinct()

        // Grouping key: code + unit (same LOINC in a different unit = different curve)
        val codeKey = loinc?.let { "loinc:$it" }
            ?: first?.let { "${it.str("system")}|${it.str("code")}" }
            ?: "text:$name"
        return LabObservation(
            key = "$codeKey|$unit",
            name = name,
            loinc = loinc,
            unit = unit,
            categories = categories,
            point = LabPoint(date, value, comparator, display, refLow, refHigh, flag,
                lab = o.optJSONArray("performer").objects().firstOrNull()?.str("display"),
                hcRef = hcRef, own = own),
        )
    }

    fun medicationStatement(json: String): Therapy? {
        val o = JSONObject(json)
        if (o.optString("resourceType") != "MedicationStatement") return null
        if (o.str("status") == "entered-in-error") return null
        val name = conceptText(o.optJSONObject("medicationCodeableConcept"))
            ?: o.optJSONObject("medicationReference")?.str("display")
            ?: return null
        val period = o.optJSONObject("effectivePeriod")
        val start = date(period?.str("start")) ?: date(o.str("effectiveDateTime")) ?: return null
        val end = date(period?.str("end"))
        val dosage = o.optJSONArray("dosage").objects().firstOrNull()?.str("text") ?: name
        return Therapy(name, start, end, dosage)
    }

    /**
     * Groups single values into time series. Duplicate values (same parameter, day and value,
     * e.g. because two apps imported the same export) are merged.
     */
    fun group(observations: List<LabObservation>): List<LabSeries> =
        observations.groupBy { it.key }.map { (key, obs) ->
            val sorted = obs.sortedBy { it.point.date }
            val points = sorted
                .groupBy { it.point.date to it.point.display }
                .map { (_, same) ->
                    // for duplicates, keep the point with more information
                    same.maxBy { (if (it.point.hasRef) 2 else 0) + (if (it.point.flag != null) 1 else 0) }.point
                }
                .sortedBy { it.date }
            val newest = sorted.last()
            LabSeries(
                key = key,
                name = newest.name,
                loinc = newest.loinc,
                unit = newest.unit,
                categories = obs.flatMap { it.categories }.distinct().ifEmpty { listOf(NO_CATEGORY) },
                points = points,
            )
        }.sortedBy { it.name.lowercase() }

    fun parseAll(labJson: List<String>, medJson: List<String>): LabData =
        parseResources(labJson.map { HcResource(it) }, medJson.map { HcResource(it) })

    /** Like [parseAll], but with a Health Connect identity per resource (LabPoint.hcRef / LabPoint.own). No deduplication (see [dedupe]). */
    fun parseResources(labs: List<HcResource>, meds: List<HcResource>): LabData {
        var skipped = 0
        val obs = labs.mapNotNull { r ->
            runCatching { observation(r.json, r.ref, r.own) }.getOrNull().also { if (it == null) skipped++ }
        }
        // Medications also contains Medication/MedicationRequest; only MedicationStatement are time periods
        val therapies = meds.mapNotNull { r -> runCatching { medicationStatement(r.json) }.getOrNull() }
            .distinct().sortedBy { it.start }
        val series = SeriesMerge.merge(group(canonicalizeUnits(obs)))
        return LabData((series + derived(series)).sortedBy { it.name.lowercase() }, therapies, skipped)
    }

    /** Dimension key for grouping equivalent units (U ≈ IU, but never kat). */
    private fun unitDimKey(u: UcumUnit): List<Int> = if (u.ucum.contains("kat")) u.dims else Ucum.lenientDimsOf(u)

    /**
     * Conversion factor from → to if the units can be converted into each other without a molar mass
     * (same dimension; additionally U ≙ IU as usual for enzymes). Otherwise null.
     */
    fun unitFactor(from: String, to: String): Double? {
        Ucum.convertFactor(from, to)?.let { return it }
        val a = Ucum.parse(from) ?: return null
        val b = Ucum.parse(to) ?: return null
        if (a.ucum.contains("kat") || b.ucum.contains("kat")) return null
        if (Ucum.lenientDimsOf(a) != Ucum.lenientDimsOf(b)) return null
        return Ucum.lenientFactorOf(a) / Ucum.lenientFactorOf(b)
    }

    /** True if two units measure the same quantity in a different notation/scale (µg/g ↔ mg/kg, µg/l ↔ ng/ml, U/l ↔ IU/l, mg/dl ↔ mg/l). Mass ↔ amount of substance: false. */
    fun unitsEquivalent(a: String, b: String): Boolean = unitFactor(a, b) != null

    /**
     * Observations of the same code with convertible units get the unit of the most frequent
     * (on a tie: most recent) observation; values and reference limits are converted.
     * Non-convertible or unknown units remain separate series.
     */
    fun canonicalizeUnits(obs: List<LabObservation>): List<LabObservation> {
        val out = ArrayList(obs)
        val byCode = obs.indices.groupBy { obs[it].key.removeSuffix("|" + obs[it].unit) }
        for ((codeKey, idxs) in byCode) {
            if (idxs.map { obs[it].unit }.distinct().size < 2) continue
            val byDim = idxs.filter { Ucum.parse(obs[it].unit) != null }
                .groupBy { unitDimKey(Ucum.parse(obs[it].unit)!!) }
            for (cluster in byDim.values) {
                val units = cluster.map { obs[it].unit }.distinct()
                if (units.size < 2) continue
                val chosen = units.maxWith(
                    compareBy<String>({ u -> cluster.count { obs[it].unit == u } },
                        { u -> cluster.filter { obs[it].unit == u }.maxOf { obs[it].point.date } })
                )
                for (i in cluster) {
                    val o = obs[i]
                    if (o.unit == chosen) continue
                    val f = unitFactor(o.unit, chosen) ?: continue
                    fun cv(v: Double?) = v?.let { BigDecimal.valueOf(it * f).round(java.math.MathContext(12)).toDouble() }
                    val p = o.point
                    val v = cv(p.value)
                    out[i] = o.copy(
                        key = "$codeKey|$chosen",
                        unit = chosen,
                        point = p.copy(
                            value = v,
                            display = if (v != null) (p.comparator ?: "") + fmt(v) else p.display,
                            refLow = cv(p.refLow),
                            refHigh = cv(p.refHigh),
                        ),
                    )
                }
            }
        }
        return out
    }

    /** Ratios computed in the viewer (not stored in Health Connect, since they are not measurements). */
    private val DERIVED = listOf(
        Triple("NLR", "Neutrophile absolut" to "Lymphozyten absolut", listOf("Differentialblutbild", "Entzündung")),
        Triple("PLR", "Thrombozyten" to "Lymphozyten absolut", listOf("Differentialblutbild", "Entzündung")),
        Triple("LMR", "Lymphozyten absolut" to "Monozyten absolut", listOf("Differentialblutbild", "Entzündung")),
        Triple("LDL/HDL-Quotient", "LDL-Cholesterin" to "HDL-Cholesterin", listOf("Lipide")),
    )

    fun derived(series: List<LabSeries>): List<LabSeries> = DERIVED.mapNotNull { (name, inputs, cats) ->
        val a = series.firstOrNull { it.name == inputs.first } ?: return@mapNotNull null
        val b = series.firstOrNull { it.name == inputs.second } ?: return@mapNotNull null
        val bByDate = b.points.filter { it.value != null && it.comparator == null }.associateBy { it.date }
        val pts = a.points.filter { it.value != null && it.comparator == null }.mapNotNull { pa ->
            val pb = bByDate[pa.date] ?: return@mapNotNull null
            if (pb.value!! <= 0) return@mapNotNull null
            val v = pa.value!! / pb.value
            LabPoint(pa.date, v, null, fmt(BigDecimal.valueOf(v).round(java.math.MathContext(3)).toDouble()),
                null, null, null)
        }
        if (pts.isEmpty()) null
        else LabSeries("derived:$name", "$name (berechnet)", null, "", cats, pts.sortedBy { it.date })
    }
}
