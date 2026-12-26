package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import androidx.documentfile.provider.DocumentFile
import org.json.JSONArray
import org.json.JSONObject

private fun assignmentUnitsMatch(assigned: String, observed: String): Boolean {
    if (assigned.isBlank() || observed.isBlank()) return assigned.isBlank() && observed.isBlank()
    return ParamMatcher.normUnit(assigned) == ParamMatcher.normUnit(observed) || Fhir.unitsEquivalent(assigned, observed)
}

/**
 * Reconciliation of parameters without a LOINC code against the local catalog (pure, testable without Android).
 * Suggestions are unconfirmed; a code only counts once the user has accepted it.
 */
object LoincReconcile {
    enum class Kind { MEHRDEUTIG, EINDEUTIG, KEINE }

    /** Compatibility of the series unit with the code's UCUM example units (LOINC has no fixed unit per code). */
    enum class UnitFit { PASST, PASST_NICHT, MOLMASSE, UNBEKANNT }

    enum class ReasonDimension { NAME, SYSTEM, PROPERTY, SCALE, METHOD, UNIT }
    enum class ReasonStatus { MATCH, MISMATCH, UNKNOWN }

    /** Explainable per-aspect assessment of a suggestion based on already available catalog and series data. */
    data class MatchReason(val dimension: ReasonDimension, val status: ReasonStatus, val label: UiText, val detail: UiText)

    data class Candidate(
        val entry: CatalogEntry, val score: Double, val fit: UnitFit, val hit: Hit,
        val reasons: List<MatchReason> = emptyList(),
    )

    data class Item(val name: String, val key: String, val unit: String, val kind: Kind, val candidates: List<Candidate>)

    /** Parameter assigned by the user ([code] = currently assigned code). */
    data class Assigned(
        val name: String, val key: String, val unit: String, val code: String,
        val aliases: List<String> = emptyList(),
        val assignmentName: String = name,
        val assignmentUnit: String = unit,
    )

    /**
     * [mitLoinc] = FHIR code or assigned by the user; [zugeordnet] = of these, by the user; [items] = still open parameters, sorted;
     * [assigned] = those assigned by the user (only them, not the FHIR codes), sorted by name.
     */
    data class Result(val mitLoinc: Int, val ohneLoinc: Int, val zugeordnet: Int, val items: List<Item>, val assigned: List<Assigned> = emptyList())

    const val STRONG = 0.6
    const val GAP = 0.15

    /** Version of the suggestion algorithm (search, weights, unit fit); increase on every change, which invalidates the persistent cache. */
    const val CACHE_VERSION = 4

    fun isDerived(s: LabSeries): Boolean = s.key.startsWith("derived:")

    /** Resolve only a unique label+unit assignment; missing unit context or collisions abstain. */
    fun assignmentFor(name: String, unit: String, assignments: List<LoincAssignment>): LoincAssignment? {
        val n = ParamMatcher.normName(name)
        if (n.isEmpty()) return null
        val matches = assignments.filter { a ->
            loincValid(a.code) && assignmentUnitsMatch(a.unit, unit) &&
                (ParamMatcher.normName(a.name) == n || a.aliases.any { ParamMatcher.normName(it) == n })
        }
        return matches.singleOrNull()
    }

    /** normName of the parameters in loinc.csv without code, with export=0 and without suggestion (calculated or text values, intentionally without code). */
    fun byDesignNames(loincCsv: String): Set<String> {
        val rows = ParamMatcher.parseCsv(loincCsv)
        if (rows.size < 2) return emptySet()
        val ix = rows.first().withIndex().associate { it.value.trim() to it.index }
        fun g(r: List<String>, k: String) = ix[k]?.let { r.getOrNull(it) }?.trim().orEmpty()
        return rows.drop(1).filter { g(it, "loinc").isEmpty() && g(it, "loinc_vorschlag").isEmpty() && g(it, "export") == "0" }
            .map { ParamMatcher.normName(g(it, "parameter")) }.filter { it.isNotEmpty() }.toSet()
    }

    fun unitFit(userUnit: String, e: CatalogEntry): UnitFit {
        val u = Ucum.parse(userUnit) ?: return UnitFit.UNBEKANNT
        val raw = e.ucum.ifEmpty { e.exampleUnits }
        val eu = raw.split(';').mapNotNull { Ucum.parse(it.trim()) }
        if (eu.isEmpty()) return UnitFit.UNBEKANNT
        if (eu.any { it.dims == u.dims || Ucum.compatible(it.ucum, u.ucum) }) return UnitFit.PASST
        if (eu.any { Ucum.needsMolarMass(it.ucum, u.ucum) }) return UnitFit.MOLMASSE
        return UnitFit.PASST_NICHT
    }

    private val QUERY_SPECIMEN_WORDS = mapOf(
        "urin" to "urine", "urine" to "urine",
        "serum" to "ser", "ser" to "ser",
        "plasma" to "plas", "plas" to "plas",
        "blut" to "bld", "vollblut" to "bld", "blood" to "bld", "wb" to "bld",
        "liquor" to "csf", "csf" to "csf",
        "stuhl" to "stool", "stool" to "stool", "faeces" to "stool", "feces" to "stool",
        "speichel" to "sal", "saliva" to "sal",
    )

    private fun wordTokens(s: String): Set<String> {
        val f = LoincCatalog.fold(s)
        val out = LinkedHashSet<String>()
        var st = -1
        for (i in 0..f.length) {
            val alnum = i < f.length && f[i].isLetterOrDigit()
            if (alnum) { if (st < 0) st = i } else if (st >= 0) { out += f.substring(st, i); st = -1 }
        }
        return out
    }

    private fun systemTags(system: String): Set<String> {
        val s = system.substringBefore('^').lowercase()
        val parts = s.split('/', '+', ' ', '-', '.')
        val out = LinkedHashSet<String>()
        for (p in parts) when (p) {
            "ser", "serum" -> out += "ser"
            "plas", "plasma" -> out += "plas"
            "bld", "bldv", "blda", "bldc", "bldmv", "blood", "wb" -> out += "bld"
            "urine", "ur" -> out += "urine"
            "csf" -> out += "csf"
            "stool" -> out += "stool"
            "sal", "saliva" -> out += "sal"
        }
        return out
    }

    /** Explains per dimension why a candidate matches, deviates or cannot be checked. The unit explicitly counts only as a hint. */
    fun matchReasons(name: String, unit: String, e: CatalogEntry, fit: UnitFit = unitFit(unit, e)): List<MatchReason> {
        val out = ArrayList<MatchReason>(6)

        // 1. Name / component / synonym
        val primary = listOf(e.deComponent, e.deLong, e.component, e.longName, e.shortName)
            .maxOfOrNull { LoincCatalog.textScore(name, it) } ?: 0.0
        val syn = (e.deRelated + e.synonyms).take(24).maxOfOrNull { LoincCatalog.textScore(name, it) } ?: 0.0
        val tok = LoincMatch.score(LoincMatch.Query(name), e, allowInfix = false)
        out += when {
            primary >= 0.99 -> MatchReason(ReasonDimension.NAME, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_name), UiText(R.string.loinc_reconcile_name_direct))
            primary >= 0.85 -> MatchReason(ReasonDimension.NAME, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_name), UiText(R.string.loinc_reconcile_name_similar))
            syn >= 0.85 -> MatchReason(ReasonDimension.NAME, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_synonym), UiText(R.string.loinc_reconcile_name_via_synonym))
            tok >= 0.85 -> MatchReason(ReasonDimension.NAME, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_name_synonym), UiText(R.string.loinc_reconcile_name_via_terms))
            maxOf(primary, syn) >= 0.5 -> MatchReason(ReasonDimension.NAME, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_name), UiText(R.string.loinc_reconcile_name_partial))
            else -> MatchReason(ReasonDimension.NAME, ReasonStatus.MISMATCH, UiText(R.string.loinc_reconcile_label_name), UiText(R.string.loinc_reconcile_name_low))
        }

        // 2. Specimen / system
        val sysLabel = e.deSystem.ifEmpty { LoincSearch.systemDe(e.system) }
        val qSpecs = wordTokens(name).mapNotNull { QUERY_SPECIMEN_WORDS[it] }.toSet()
        val eSpecs = systemTags(e.system)
        out += when {
            e.system.isBlank() && sysLabel.isBlank() -> MatchReason(ReasonDimension.SYSTEM, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_material), UiText(R.string.loinc_reconcile_unknown_in_catalog))
            qSpecs.isEmpty() -> MatchReason(ReasonDimension.SYSTEM, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_material), UiText(R.string.loinc_reconcile_system_no_info, sysLabel))
            eSpecs.isEmpty() -> MatchReason(ReasonDimension.SYSTEM, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_material), UiText(R.string.loinc_reconcile_system_not_comparable, sysLabel))
            qSpecs.any { it in eSpecs } -> MatchReason(ReasonDimension.SYSTEM, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_material), UiText(R.string.loinc_reconcile_system_match, sysLabel))
            else -> MatchReason(ReasonDimension.SYSTEM, ReasonStatus.MISMATCH, UiText(R.string.loinc_reconcile_label_material), UiText(R.string.loinc_reconcile_system_mismatch, sysLabel))
        }

        // 3. Quantity / property
        val propDe = LoincSearch.propertyDe(e.property)
        val expectedProps = LoincCatalog.propertiesForUnit(unit)
        out += when {
            e.property.isBlank() -> MatchReason(ReasonDimension.PROPERTY, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_property), UiText(R.string.loinc_reconcile_unknown_in_catalog))
            expectedProps.isEmpty() -> MatchReason(ReasonDimension.PROPERTY, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_property), UiText(R.string.loinc_reconcile_value_not_checkable, propDe))
            e.property in expectedProps -> MatchReason(ReasonDimension.PROPERTY, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_property), UiText(R.string.loinc_reconcile_property_match, propDe))
            else -> MatchReason(ReasonDimension.PROPERTY, ReasonStatus.MISMATCH, UiText(R.string.loinc_reconcile_label_property), UiText(R.string.loinc_reconcile_property_mismatch, propDe))
        }

        // 4. Scale
        val scaleDe = LoincSearch.scaleDe(e.scale)
        val hasQuantUnit = unit.isNotBlank() && Ucum.parse(unit) != null
        out += when {
            e.scale.isBlank() -> MatchReason(ReasonDimension.SCALE, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_scale), UiText(R.string.loinc_reconcile_unknown_in_catalog))
            !hasQuantUnit -> MatchReason(ReasonDimension.SCALE, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_scale), UiText(R.string.loinc_reconcile_value_not_checkable, scaleDe))
            e.scale == "Qn" || e.scale == "Qnt" -> MatchReason(ReasonDimension.SCALE, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_scale), UiText(R.string.loinc_reconcile_quantitative))
            e.scale in setOf("Ord", "Nom", "Nar") -> MatchReason(ReasonDimension.SCALE, ReasonStatus.MISMATCH, UiText(R.string.loinc_reconcile_label_scale), UiText(R.string.loinc_reconcile_scale_unit_present, scaleDe))
            else -> MatchReason(ReasonDimension.SCALE, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_scale), UiText(R.string.loinc_reconcile_scale_ambiguous, scaleDe))
        }

        // 5. Method (not present as a structured field in the catalog)
        out += MatchReason(ReasonDimension.METHOD, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_method), UiText(R.string.loinc_reconcile_method_missing))

        // 6. Unit (supporting hint only, no fixed LOINC requirement)
        val userNorm = ParamMatcher.normUnit(unit)
        val exampleNorms = e.ucum.ifEmpty { e.exampleUnits }.split(';').map { ParamMatcher.normUnit(it.trim()) }.filter { it.isNotEmpty() }
        out += when (fit) {
            UnitFit.PASST -> MatchReason(
                ReasonDimension.UNIT, ReasonStatus.MATCH, UiText(R.string.loinc_reconcile_label_unit),
                UiText(if (userNorm.isNotEmpty() && userNorm in exampleNorms) R.string.loinc_reconcile_unit_example else R.string.loinc_reconcile_unit_convertible),
            )
            UnitFit.MOLMASSE -> MatchReason(ReasonDimension.UNIT, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_unit), UiText(R.string.loinc_reconcile_unit_molar))
            UnitFit.PASST_NICHT -> MatchReason(ReasonDimension.UNIT, ReasonStatus.MISMATCH, UiText(R.string.loinc_reconcile_label_unit), UiText(R.string.loinc_reconcile_unit_deviates))
            UnitFit.UNBEKANNT -> MatchReason(ReasonDimension.UNIT, ReasonStatus.UNKNOWN, UiText(R.string.loinc_reconcile_label_unit), UiText(R.string.loinc_reconcile_unit_not_checkable))
        }
        return out
    }

    fun hasDimensionMismatch(c: Candidate): Boolean = c.reasons.any { it.status == ReasonStatus.MISMATCH }

    /** Compact representation of a series' latest observation for the manual reconciliation. */
    data class ObservationSummary(
        val valueWithUnit: String,
        val dateText: String,
        val reference: String?,
        /** Date of [reference] if it stems from an older measurement than the latest one. */
        val referenceDate: String?,
        val flag: String?,
        val lab: String?,
        val categories: String?,
        val count: Int,
    )

    /** Formats a reference range from [LabPoint] (null if no range is known). */
    fun formatReference(p: LabPoint): String? = when {
        p.refLow != null && p.refHigh != null -> "${fmtShown(p.refLow)}–${fmtShown(p.refHigh)}"
        p.refHigh != null -> "≤ ${fmtShown(p.refHigh)}"
        p.refLow != null -> "≥ ${fmtShown(p.refLow)}"
        else -> null
    }

    /** Summarizes the most recent measurement (plus the most recent known reference range) of a series. */
    fun observationSummary(s: LabSeries): ObservationSummary? {
        if (s.points.isEmpty()) return null
        val last = s.latest
        val refPt = if (last.hasRef) last else s.latestRef
        val refText = refPt?.let(::formatReference)
        val refDate = if (refText == null || refPt === last || refPt.date == last.date) null else refPt.date.format(DATE_SHORT)
        val cats = s.categories.filter { it.isNotBlank() && it != NO_CATEGORY }.takeIf { it.isNotEmpty() }?.joinToString(", ")
        return ObservationSummary(
            valueWithUnit = listOf(last.shown, s.unit).filter { it.isNotBlank() }.joinToString(" "),
            dateText = last.date.format(DATE_SHORT),
            reference = refText,
            referenceDate = refDate,
            flag = last.flag?.takeIf { it.isNotBlank() && it != "N" },
            lab = last.lab?.takeIf { it.isNotBlank() },
            categories = cats,
            count = s.points.size,
        )
    }

    /** Structured catalog fields of a LOINC entry for direct comparison with the latest measurement. */
    data class LoincDetails(
        val code: String,
        val englishName: String?,
        val system: String?,
        val property: String?,
        val scale: String?,
        val clazz: String?,
        val units: String?,
    )

    fun loincDetails(e: CatalogEntry, titleDe: String = ""): LoincDetails {
        val sysDe = e.deSystem.ifEmpty { LoincSearch.systemDe(e.system) }
        val system = when {
            sysDe.isNotBlank() && e.system.isNotBlank() && !sysDe.equals(e.system, ignoreCase = true) -> "$sysDe (${e.system})"
            sysDe.isNotBlank() -> sysDe
            e.system.isNotBlank() -> e.system
            else -> null
        }
        val propDe = if (e.property.isNotBlank()) LoincSearch.propertyDe(e.property) else ""
        val property = when {
            propDe.isNotBlank() && !propDe.equals(e.property, ignoreCase = true) -> "$propDe (${e.property})"
            e.property.isNotBlank() -> e.property
            else -> null
        }
        val scaleDe = if (e.scale.isNotBlank()) LoincSearch.scaleDe(e.scale) else ""
        val scale = when {
            scaleDe.isNotBlank() && !scaleDe.equals(e.scale, ignoreCase = true) -> "$scaleDe (${e.scale})"
            e.scale.isNotBlank() -> e.scale
            else -> null
        }
        val units = e.ucum.ifEmpty { e.exampleUnits }
            .split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { Ucum.displayDe(it) ?: it }
            .distinct()
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" · ")
        val en = e.longName.takeIf { it.isNotBlank() && it != titleDe }
        return LoincDetails(
            code = e.code,
            englishName = en,
            system = system,
            property = property,
            scale = scale,
            clazz = e.clazz.takeIf { it.isNotBlank() },
            units = units,
        )
    }

    /** Finds a matching series for a manual assignment (name + compatible unit). */
    fun seriesForAssignment(name: String, unit: String, series: List<LabSeries>): LabSeries? {
        val n = ParamMatcher.normName(name)
        if (n.isEmpty()) return null
        return series.firstOrNull { !isDerived(it) && ParamMatcher.normName(it.name) == n && assignmentUnitsMatch(unit, it.unit) }
    }

    private fun kindOf(strong: List<Candidate>): Kind = when {
        strong.isEmpty() -> Kind.KEINE
        strong.size >= 2 && strong[0].score - strong[1].score < GAP -> Kind.MEHRDEUTIG
        hasDimensionMismatch(strong[0]) -> if (strong.size >= 2) Kind.MEHRDEUTIG else Kind.KEINE
        else -> Kind.EINDEUTIG
    }

    /** Expensive part (catalog search per open series). Assigned series are never computed. */
    class Prepared internal constructor(
        private val mitFhir: Int, private val pending: List<Item>, private val nonFhir: List<Triple<String, String, String>>,
    ) {
        /** Counts and filters by the assignments (name or normName → code); only valid codes count. */
        fun resolve(assignments: Map<String, String>): Result {
            val a = assignments.entries.filter { loincValid(it.value) }.associate { ParamMatcher.normName(it.key) to it.value }
            val open = pending.filter { ParamMatcher.normName(it.name) !in a }
            val assigned = nonFhir.filter { ParamMatcher.normName(it.first) in a }
                .map { Assigned(it.first, it.second, it.third, a.getValue(ParamMatcher.normName(it.first))) }
                .sortedBy { it.name.lowercase() }
            return Result(mitFhir + assigned.size, open.size, assigned.size, open, assigned)
        }

        fun resolveRecords(assignments: List<LoincAssignment>): Result {
            val matched = nonFhir.mapNotNull { (name, key, unit) ->
                assignmentFor(name, unit, assignments)?.let {
                    Assigned(name, key, unit, it.code, it.aliases, it.name, it.unit)
                }
            }
            val matchedKeys = matched.map { it.key }.toHashSet()
            val open = pending.filter { it.key !in matchedKeys }
            return Result(mitFhir + matched.size, open.size, matched.size, open, matched.sortedBy { it.name.lowercase() })
        }
    }

    /** Suggestions for a single series (e.g. when changing an assignment). */
    fun itemFor(name: String, key: String, unit: String, catalog: List<CatalogEntry>, byCode: Map<String, CatalogEntry>? = null): Item {
        val bc = byCode ?: HashMap<String, CatalogEntry>(catalog.size * 2).also { m -> catalog.forEach { m.putIfAbsent(it.code, it) } }
        val directCands = LoincCatalog.suggest(name, unit, catalog, 5).mapNotNull { g ->
            bc[g.code]?.let { e ->
                val fit = unitFit(unit, e)
                Candidate(e, g.score, fit, LoincSearch.hit(e, g.score), matchReasons(name, unit, e, fit))
            }
        }
        val directKind = kindOf(directCands.filter { it.score >= STRONG })
        if (directKind == Kind.EINDEUTIG) return Item(name, key, unit, directKind, directCands)

        val aliasHits = GermanLabAliases.suggest(name, unit, catalog, 5)
        if (aliasHits.isEmpty()) return Item(name, key, unit, directKind, directCands)

        val mergedByCode = LinkedHashMap<String, Candidate>()
        for (c in directCands) mergedByCode[c.entry.code] = c
        val aliasBestCodes = HashSet<String>()
        for (g in aliasHits) {
            val e = bc[g.code] ?: continue
            val prev = mergedByCode[g.code]
            if (prev == null || g.score > prev.score) {
                val fit = unitFit(unit, e)
                mergedByCode[g.code] = Candidate(e, g.score, fit, LoincSearch.hit(e, g.score), matchReasons(name, unit, e, fit))
                aliasBestCodes += g.code
            }
        }
        val merged = mergedByCode.values
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.entry.code })
            .take(5)
        val rawMergedKind = kindOf(merged.filter { it.score >= STRONG })
        val mergedKind = if (rawMergedKind == Kind.EINDEUTIG && merged.firstOrNull()?.entry?.code in aliasBestCodes) {
            Kind.MEHRDEUTIG
        } else {
            rawMergedKind
        }
        return Item(name, key, unit, mergedKind, merged)
    }

    /**
     * Computes suggestions only for OPEN series (without FHIR code and without a valid assignment in [assignments]).
     * [cache] (key key|name|unit) avoids recomputation when assignments change.
     */
    fun prepare(
        series: List<LabSeries>, catalog: List<CatalogEntry>, byDesign: Set<String> = emptySet(),
        assignments: Map<String, String> = emptyMap(), cache: MutableMap<String, Item>? = null,
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): Prepared {
        val byCode = HashMap<String, CatalogEntry>(catalog.size * 2).also { m -> catalog.forEach { m.putIfAbsent(it.code, it) } }
        val a = assignments.entries.filter { loincValid(it.value) }.map { ParamMatcher.normName(it.key) }.toSet()
        val relevant = series.filter { !isDerived(it) && ParamMatcher.normName(it.name) !in byDesign }
        val withCode = relevant.count { !it.loinc.isNullOrBlank() }
        val nonFhir = relevant.filter { it.loinc.isNullOrBlank() }
        val todo = nonFhir.filter { ParamMatcher.normName(it.name) !in a }
        val items = ArrayList<Item>(todo.size)
        todo.forEachIndexed { i, s ->
            progress(i, todo.size)
            val ck = "${s.key}|${s.name}|${s.unit}"
            val item = cache?.get(ck) ?: itemFor(s.name, s.key, s.unit, catalog, byCode).also { cache?.put(ck, it) }
            items += item
        }
        progress(todo.size, todo.size)
        val sorted = items.sortedWith(compareBy<Item> { it.kind.ordinal }.thenBy { it.name.lowercase() })
        return Prepared(withCode, sorted, nonFhir.map { Triple(it.name, it.key, it.unit) })
    }

    fun prepareRecords(
        series: List<LabSeries>, catalog: List<CatalogEntry>, byDesign: Set<String>,
        assignments: List<LoincAssignment>, cache: MutableMap<String, Item>? = null,
        progress: (Int, Int) -> Unit = { _, _ -> },
    ): Prepared {
        val byCode = HashMap<String, CatalogEntry>(catalog.size * 2).also { m -> catalog.forEach { m.putIfAbsent(it.code, it) } }
        val relevant = series.filter { !isDerived(it) && ParamMatcher.normName(it.name) !in byDesign }
        val withCode = relevant.count { !it.loinc.isNullOrBlank() }
        val nonFhir = relevant.filter { it.loinc.isNullOrBlank() }
        val todo = nonFhir.filter { assignmentFor(it.name, it.unit, assignments) == null }
        val items = ArrayList<Item>(todo.size)
        todo.forEachIndexed { i, s ->
            progress(i, todo.size)
            val ck = "${s.key}|${s.name}|${s.unit}"
            val item = cache?.get(ck) ?: itemFor(s.name, s.key, s.unit, catalog, byCode).also { cache?.put(ck, it) }
            items += item
        }
        progress(todo.size, todo.size)
        val sorted = items.sortedWith(compareBy<Item> { it.kind.ordinal }.thenBy { it.name.lowercase() })
        return Prepared(withCode, sorted, nonFhir.map { Triple(it.name, it.key, it.unit) })
    }

    fun analyse(
        series: List<LabSeries>, catalog: List<CatalogEntry>, assignments: Map<String, String>,
        byDesign: Set<String> = emptySet(),
    ): Result = prepare(series, catalog, byDesign, assignments).resolve(assignments)

    /** Counting only (without catalog), for the settings: (with, without, of these assigned). */
    fun counts(series: List<LabSeries>, assignments: Map<String, String>, byDesign: Set<String> = emptySet()): Triple<Int, Int, Int> {
        val a = assignments.entries.filter { loincValid(it.value) }.associate { ParamMatcher.normName(it.key) to it.value }
        val rel = series.filter { !isDerived(it) && ParamMatcher.normName(it.name) !in byDesign }
        val fhir = rel.count { !it.loinc.isNullOrBlank() }
        val todo = rel.filter { it.loinc.isNullOrBlank() }
        val assigned = todo.count { ParamMatcher.normName(it.name) in a }
        return Triple(fhir + assigned, todo.size - assigned, assigned)
    }

    fun countsRecords(series: List<LabSeries>, assignments: List<LoincAssignment>, byDesign: Set<String> = emptySet()): Triple<Int, Int, Int> {
        val rel = series.filter { !isDerived(it) && ParamMatcher.normName(it.name) !in byDesign }
        val fhir = rel.count { !it.loinc.isNullOrBlank() }
        val todo = rel.filter { it.loinc.isNullOrBlank() }
        val assigned = todo.count { assignmentFor(it.name, it.unit, assignments) != null }
        return Triple(fhir + assigned, todo.size - assigned, assigned)
    }

    /** Sets the assigned code on series without FHIR code (for list, search and detail). */
    fun overlay(series: List<LabSeries>, assignments: List<LoincAssignment>): List<LabSeries> {
        if (assignments.isEmpty()) return series
        return series.map { s ->
            if (!s.loinc.isNullOrBlank() || isDerived(s)) s
            else assignmentFor(s.name, s.unit, assignments)?.let { s.copy(loinc = it.code) } ?: s
        }
    }
}

// ---- User assignments ----------------------------------------------------------------------------------------------

/**
 * The stored assignment key is normalized name plus normalized unit. Lookup also permits a convertible unit, but
 * abstains if that makes more than one assignment match. A missing unit matches only another missing unit; absent
 * specimen/method/laboratory provenance is never guessed. The source label remains [name], and [aliases] hold
 * additional local labels. Older JSON rows without aliases load as an empty list.
 */
data class LoincAssignment(
    val name: String, val code: String, val unit: String, val date: String,
    val aliases: List<String> = emptyList(),
)

/** Core of the assignments (JSON under the key "loinc_assign"), testable without Android using an in-memory PrefsStore. */
class LoincAssignmentCore(private val store: PrefsStore) {
    companion object {
        const val KEY = "loinc_assign"
        const val CSV_HEADER = "parameter,loinc,einheit,geprueft_am,aliase"
    }

    fun all(): List<LoincAssignment> {
        val s = store.getString(KEY) ?: return emptyList()
        return try {
            val a = JSONArray(s)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val aliases = o.optJSONArray("aliases")?.let { a -> (0 until a.length()).map { a.optString(it) } }.orEmpty()
                LoincAssignment(o.optString("name"), o.optString("code"), o.optString("unit"), o.optString("date"), aliases)
            }.filter { it.name.isNotBlank() && loincValid(it.code) }
        } catch (_: Exception) { emptyList() }
    }

    private fun save(l: List<LoincAssignment>) {
        if (l.isEmpty()) { store.remove(KEY); return }
        val a = JSONArray()
        l.forEach {
            a.put(JSONObject().put("name", it.name).put("code", it.code).put("unit", it.unit).put("date", it.date)
                .put("aliases", JSONArray(it.aliases)))
        }
        store.putString(KEY, a.toString())
    }

    /** Error text or null. Only codes with a valid check digit; a new assignment replaces the old one of the same parameter. */
    fun assign(name: String, code: String, unit: String, today: String = java.time.LocalDate.now().toString()): UiText? {
        val n = ParamMatcher.normName(name)
        if (n.isEmpty()) return UiText(R.string.loinc_reconcile_name_missing)
        val c = code.trim()
        if (!loincValid(c)) return UiText(R.string.loinc_reconcile_code_invalid)
        val u = unit.trim()
        val previous = all().firstOrNull { sameAssignmentIdentity(it.name, it.unit, name, u) }
        save(all().filterNot { sameAssignmentIdentity(it.name, it.unit, name, u) } +
            LoincAssignment(name.trim(), c, u, today, previous?.aliases.orEmpty()))
        return null
    }

    fun remove(name: String) {
        val n = ParamMatcher.normName(name)
        save(all().filterNot { ParamMatcher.normName(it.name) == n })
    }

    fun remove(name: String, unit: String) {
        save(all().filterNot { sameAssignmentIdentity(it.name, it.unit, name, unit) })
    }

    fun addAlias(name: String, unit: String, alias: String): UiText? {
        val a = alias.trim()
        val n = ParamMatcher.normName(a)
        if (n.isEmpty()) return UiText(R.string.loinc_reconcile_alias_missing)
        val list = all().toMutableList()
        val i = list.indexOfFirst { sameAssignmentIdentity(it.name, it.unit, name, unit) }
        if (i < 0) return UiText(R.string.loinc_reconcile_assignment_not_found)
        val current = list[i]
        if (n == ParamMatcher.normName(current.name) || current.aliases.any { ParamMatcher.normName(it) == n })
            return UiText(R.string.loinc_reconcile_label_exists)
        if (list.withIndex().any { (j, other) ->
                j != i && assignmentUnitsMatch(other.unit, current.unit) &&
                    (ParamMatcher.normName(other.name) == n || other.aliases.any { ParamMatcher.normName(it) == n })
            }) return UiText(R.string.loinc_reconcile_alias_taken)
        list[i] = current.copy(aliases = current.aliases + a)
        save(list)
        return null
    }

    fun removeAlias(name: String, unit: String, alias: String) {
        val n = ParamMatcher.normName(alias)
        save(all().map { a ->
            if (sameAssignmentIdentity(a.name, a.unit, name, unit)) a.copy(aliases = a.aliases.filterNot { ParamMatcher.normName(it) == n })
            else a
        })
    }

    private fun sameAssignmentIdentity(nameA: String, unitA: String, nameB: String, unitB: String): Boolean =
        ParamMatcher.normName(nameA) == ParamMatcher.normName(nameB) &&
            ParamMatcher.normUnit(unitA) == ParamMatcher.normUnit(unitB)

    fun csv(): String = toLoincCsv(all())
}

private fun lcField(s: String): String =
    if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

fun toLoincCsv(list: List<LoincAssignment>): String {
    val sb = StringBuilder(LoincAssignmentCore.CSV_HEADER).append('\n')
    list.forEach {
        val aliases = JSONArray(it.aliases).toString()
        sb.append(listOf(it.name, it.code, it.unit, it.date, aliases).joinToString(",") { f -> lcField(f) }).append('\n')
    }
    return sb.toString()
}

/** Writes (overwrites) befunde/loinc_zuordnung.csv in the selected sync folder. */
fun writeLoincAssignmentCsv(ctx: Context, tree: Uri, list: List<LoincAssignment>) {
    val root = DocumentFile.fromTreeUri(ctx, tree) ?: error(ctx.getString(R.string.loinc_reconcile_folder_unreadable))
    val dir = root.findFile("befunde")?.takeIf { it.isDirectory } ?: root.createDirectory("befunde")
        ?: error(ctx.getString(R.string.loinc_reconcile_folder_not_creatable))
    val f = dir.findFile("loinc_zuordnung.csv") ?: dir.createFile("text/csv", "loinc_zuordnung.csv")
        ?: error(ctx.getString(R.string.loinc_reconcile_file_not_creatable))
    ctx.contentResolver.openOutputStream(f.uri, "wt")?.use { it.write(toLoincCsv(list).toByteArray(Charsets.UTF_8)) }
        ?: error(ctx.getString(R.string.loinc_reconcile_file_not_writable))
}

private class LoincAssignPrefs(context: Context) : PrefsStore {
    private val sp = context.applicationContext.getSharedPreferences("loinc_assign_store", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = sp.getString(key, null)
    override fun putString(key: String, value: String) { sp.edit().putString(key, value).apply() }
    override fun remove(key: String) { sp.edit().remove(key).apply() }
}

/** Compose-observable store of the assignments. */
class LoincAssignmentStore(private val context: Context) {
    private val core = LoincAssignmentCore(LoincAssignPrefs(context))
    private val list = mutableStateListOf<LoincAssignment>().also { it.addAll(core.all()) }

    fun all(): List<LoincAssignment> = list.toList()
    /** Legacy name-only view; ambiguous names are deliberately omitted because it cannot encode unit context. */
    fun map(): Map<String, String> = list.groupBy { ParamMatcher.normName(it.name) }
        .filterValues { it.size == 1 }.values.flatten().associate { it.name to it.code }

    private fun reload() { list.clear(); list.addAll(core.all()) }

    /** Error text or null. */
    fun assign(name: String, code: String, unit: String): UiText? { val e = core.assign(name, code, unit); if (e == null) reload(); return e }
    fun remove(name: String) { core.remove(name); reload() }
    fun remove(name: String, unit: String) { core.remove(name, unit); reload() }
    fun addAlias(name: String, unit: String, alias: String): UiText? {
        val e = core.addAlias(name, unit, alias)
        if (e == null) reload()
        return e
    }
    fun removeAlias(name: String, unit: String, alias: String) { core.removeAlias(name, unit, alias); reload() }

    /**
     * Writes the CSV to the sync folder (setting "tree" as in ImportUi). Returns: null = written,
     * otherwise a message (no folder selected or error). Call on a background thread.
     */
    fun writeCsv(): String? {
        val t = context.getSharedPreferences("import", Context.MODE_PRIVATE).getString("tree", null)
            ?: return context.getString(R.string.loinc_reconcile_no_sync_folder)
        return try { writeLoincAssignmentCsv(context, Uri.parse(t), all()); null }
        catch (e: Exception) { context.getString(R.string.loinc_reconcile_csv_not_written, e.message.toString()) }
    }
}
