package io.github.ibd_tools.ibdhealth

import android.content.Context

/** Builds the ParamMatcher like ImportUi (assets mapping.csv + loinc.csv) and adds custom parameters. */
object MatcherFactory {
    fun create(
        ctx: Context,
        extra: List<UserParam> = UserParamStore(ctx).all(),
        assignments: List<LoincAssignment> = LoincAssignmentStore(ctx).all(),
    ): ParamMatcher {
        fun asset(n: String) = ctx.assets.open(n).bufferedReader(Charsets.UTF_8).use { it.readText() }
        Ucum.loadTable(ctx)
        val loincCsv = asset("loinc.csv")
        LoincSuggestSource.csv = loincCsv
        val base = ParamMatcher.load(MappingExtra.mappingCsv(ctx), loincCsv)
        return withAssignmentRecords(withUserParams(base, extra), assignments)
    }

    /**
     * Purely testable: confirmed user assignments (parameter name → LOINC with valid check digit) fill missing codes.
     * An existing code from loinc.csv (or a custom parameter) is never overwritten; loinc_vorschlag plays no role.
     * UCUM: an existing unit from the table is kept (matches the factor), otherwise Ucum.toUcum of the entry's unit.
     */
    fun withAssignments(base: ParamMatcher, assignments: Map<String, String>): ParamMatcher {
        if (assignments.isEmpty()) return base
        val byName = HashMap<String, String>()
        for ((n, c) in assignments) {
            val k = ParamMatcher.normName(n)
            if (k.isNotEmpty() && loincValid(c.trim())) byName[k] = c.trim()
        }
        if (byName.isEmpty()) return base
        val info = HashMap<String, LoincInfo>()
        var changed = false
        for (z in base.zielNames) {
            val cur = base.info(z)
            val code = byName[ParamMatcher.normName(z)]
            if (code != null && (cur == null || cur.loinc.isEmpty())) {
                val e = base.mapping.filter { it.ziel == z }.let { l -> l.firstOrNull { it.faktor == 1.0 } ?: l.firstOrNull() }
                val ucum = cur?.ucum?.takeIf { it.isNotBlank() } ?: e?.labUnit?.let { Ucum.toUcum(it) ?: it } ?: ""
                info[z] = LoincInfo(code, ucum, cur?.faktor ?: 1.0, true, cur?.categories.orEmpty())
                changed = true
            } else if (cur != null) info[z] = cur
        }
        return if (changed) ParamMatcher(base.mapping, info) else base
    }

    /** Applies confirmed name+unit assignments and aliases without discarding measurement context. */
    fun withAssignmentRecords(base: ParamMatcher, assignments: List<LoincAssignment>): ParamMatcher {
        if (assignments.isEmpty()) return base
        val info = HashMap<String, LoincInfo>()
        var changed = false
        for (z in base.zielNames) {
            val cur = base.info(z)
            if (cur != null && cur.loinc.isNotEmpty()) {
                info[z] = cur
                continue
            }
            val entries = base.mapping.filter { it.ziel == z }
            val sourceUnit = entries.firstOrNull { it.faktor == 1.0 }?.labUnit ?: entries.firstOrNull()?.labUnit.orEmpty()
            val resolved = entries.map { entry ->
                entry.labUnit.takeIf { it.isNotBlank() }?.let { LoincReconcile.assignmentFor(z, it, assignments) }
            }
            val assignment = resolved.firstOrNull()?.takeIf { first -> resolved.size == entries.size && resolved.all { it == first } }
            if (assignment != null && sourceUnit.isNotBlank()) {
                val ucum = cur?.ucum?.takeIf { it.isNotBlank() } ?: Ucum.toUcum(sourceUnit) ?: sourceUnit
                info[z] = LoincInfo(assignment.code, ucum, cur?.faktor ?: 1.0, true, cur?.categories.orEmpty())
                changed = true
            } else if (cur != null) info[z] = cur
        }
        return if (changed) ParamMatcher(base.mapping, info) else base
    }

    /** Pure (testable without Android): append custom parameters to a loaded mapping. */
    fun withUserParams(base: ParamMatcher, extra: List<UserParam>): ParamMatcher {
        if (extra.isEmpty()) return base
        val known = base.mapping.map { ParamMatcher.normName(it.ziel) }.toMutableSet()
        val entries = base.mapping.toMutableList()
        val info = HashMap<String, LoincInfo>()
        base.zielNames.forEach { z -> base.info(z)?.let { info[z] = it } }
        for (p in extra) {
            if (!known.add(ParamMatcher.normName(p.name))) continue
            if (p.sources.isEmpty()) {
                entries += MapEntry(p.name, p.unit, p.name, 1.0, p.referenz, ParamMatcher.parseRef(p.referenz))
            } else {
                p.sources.forEach { source ->
                    entries += MapEntry(
                        source.name,
                        source.unit,
                        p.name,
                        1.0,
                        source.reference,
                        ParamMatcher.parseRef(source.reference),
                        source.laboratory,
                    )
                }
            }
            val ok = p.loincVerified && p.loinc.isNotEmpty()
            info[p.name] = LoincInfo(
                if (ok) p.loinc else "",
                p.unit,
                1.0,
                ok,
                p.category.split(';').map(String::trim).filter(String::isNotEmpty).distinct(),
            )
        }
        return ParamMatcher(entries, info)
    }
}
