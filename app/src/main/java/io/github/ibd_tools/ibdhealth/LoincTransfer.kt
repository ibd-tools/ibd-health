package io.github.ibd_tools.ibdhealth

/**
 * Export/import of uncertain and manually assigned LOINC mappings as CSV (pure, without Android).
 * Purpose: the file can be checked externally and completed with correct LOINC codes.
 * Only parameter name, unit, status, LOINC code and catalog info are exported – no measured values.
 */
object LoincTransfer {
    const val FILE_NAME = "loinc_pruefung.csv"
    const val HEADER = "status,parameter,einheit,loinc,loinc_name,kandidaten,notiz"

    data class ExportOptions(
        val includeUnsure: Boolean = true,   // MEHRDEUTIG and KEINE
        val includeManual: Boolean = true,   // mappings confirmed by the user
        val includeStrong: Boolean = false,  // EINDEUTIG (not yet confirmed)
    )

    enum class RowAction { APPLY_NEW, APPLY_REPLACE, UNCHANGED, SKIP_EMPTY, INVALID, CONFLICT }

    data class ImportRow(
        val line: Int,
        val parameter: String,
        val unit: String,
        val code: String,
        val action: RowAction,
        val detail: UiText? = null,
        val previousCode: String = "",
        val inCatalog: Boolean = true,
    )

    data class ImportPreview(val rows: List<ImportRow>) {
        val toApply: List<ImportRow> get() = rows.filter { it.action == RowAction.APPLY_NEW || it.action == RowAction.APPLY_REPLACE }
        val unchangedCount: Int get() = rows.count { it.action == RowAction.UNCHANGED }
        val skippedEmptyCount: Int get() = rows.count { it.action == RowAction.SKIP_EMPTY }
        val problemRows: List<ImportRow> get() = rows.filter { it.action == RowAction.INVALID || it.action == RowAction.CONFLICT }
    }

    private fun csvField(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private fun candidateSummary(c: LoincReconcile.Candidate): String {
        val e = c.entry
        val dims = listOfNotNull(
            e.system.takeIf { it.isNotBlank() },
            e.property.takeIf { it.isNotBlank() },
            e.scale.takeIf { it.isNotBlank() },
            e.ucum.ifEmpty { e.exampleUnits }.split(';').firstOrNull { it.isNotBlank() }?.trim(),
        ).joinToString(", ")
        return if (dims.isEmpty()) "${e.code} ${c.hit.titleDe}" else "${e.code} ${c.hit.titleDe} ($dims)"
    }

    /** Dimension names as written into the CSV column "notiz" (file content, stays German). */
    private fun csvDimension(d: LoincReconcile.ReasonDimension): String = when (d) {
        LoincReconcile.ReasonDimension.NAME -> "Name"
        LoincReconcile.ReasonDimension.SYSTEM -> "Material"
        LoincReconcile.ReasonDimension.PROPERTY -> "Größe"
        LoincReconcile.ReasonDimension.SCALE -> "Skala"
        LoincReconcile.ReasonDimension.METHOD -> "Methode"
        LoincReconcile.ReasonDimension.UNIT -> "Einheit (Hinweis)"
    }

    private fun noteFor(item: LoincReconcile.Item): String {
        val parts = ArrayList<String>()
        when (item.kind) {
            LoincReconcile.Kind.MEHRDEUTIG -> parts += "mehrere Kandidaten"
            LoincReconcile.Kind.KEINE -> parts += if (item.candidates.isEmpty()) "kein Katalogtreffer" else "zu wenig Hinweise / Abweichung"
            LoincReconcile.Kind.EINDEUTIG -> parts += "starker Kandidat, noch unbestätigt"
        }
        val top = item.candidates.firstOrNull()
        if (top != null) {
            val mm = top.reasons.filter { it.status == LoincReconcile.ReasonStatus.MISMATCH }.map { csvDimension(it.dimension) }
            if (mm.isNotEmpty()) parts += "Abweichung: ${mm.joinToString(", ")}"
        }
        return parts.joinToString("; ")
    }

    private fun kindStatus(k: LoincReconcile.Kind): String = when (k) {
        LoincReconcile.Kind.MEHRDEUTIG -> "mehrdeutig"
        LoincReconcile.Kind.KEINE -> "zu_wenig_hinweise"
        LoincReconcile.Kind.EINDEUTIG -> "starker_kandidat"
    }

    /** Builds the export CSV from open/uncertain and/or manual mappings (no measured values). */
    fun exportCsv(
        result: LoincReconcile.Result,
        catalog: List<CatalogEntry> = emptyList(),
        options: ExportOptions = ExportOptions(),
    ): String {
        val byCode = HashMap<String, CatalogEntry>(catalog.size * 2).also { m -> catalog.forEach { m.putIfAbsent(it.code, it) } }
        val sb = StringBuilder(HEADER).append('\n')
        fun row(fields: List<String>) {
            sb.append(fields.joinToString(",") { csvField(it) }).append('\n')
        }
        for (item in result.items) {
            val include = when (item.kind) {
                LoincReconcile.Kind.MEHRDEUTIG, LoincReconcile.Kind.KEINE -> options.includeUnsure
                LoincReconcile.Kind.EINDEUTIG -> options.includeStrong
            }
            if (!include) continue
            val cands = item.candidates.take(3).joinToString("; ") { candidateSummary(it) }
            row(listOf(kindStatus(item.kind), item.name, item.unit, "", "", cands, noteFor(item)))
        }
        if (options.includeManual) {
            for (a in result.assigned) {
                val title = byCode[a.code]?.let { LoincSearch.hit(it).titleDe }.orEmpty()
                row(listOf("manuell", a.name, a.unit, a.code, title, "", ""))
            }
        }
        return sb.toString()
    }

    /** Counts how many rows would be exported with the selected options. */
    fun countExportable(result: LoincReconcile.Result, options: ExportOptions): Int {
        val open = result.items.count {
            when (it.kind) {
                LoincReconcile.Kind.MEHRDEUTIG, LoincReconcile.Kind.KEINE -> options.includeUnsure
                LoincReconcile.Kind.EINDEUTIG -> options.includeStrong
            }
        }
        val man = if (options.includeManual) result.assigned.size else 0
        return open + man
    }

    private fun parseDelimited(text: String): List<List<String>> {
        val clean = text.trimStart('\uFEFF')
        val firstLine = clean.lineSequence().firstOrNull().orEmpty()
        // In German-speaking countries, spreadsheet apps often save CSV with semicolons
        val delim = LoincCatalog.detectDelimiter(firstLine)
        if (delim == ',') return ParamMatcher.parseCsv(clean)
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val f = StringBuilder()
        var q = false
        var i = 0
        while (i < clean.length) {
            val c = clean[i]
            when {
                q && c == '"' && i + 1 < clean.length && clean[i + 1] == '"' -> { f.append('"'); i++ }
                c == '"' -> q = !q
                !q && c == delim -> { row += f.toString(); f.setLength(0) }
                !q && (c == '\n' || c == '\r') -> {
                    if (c == '\r' && i + 1 < clean.length && clean[i + 1] == '\n') i++
                    row += f.toString(); f.setLength(0)
                    if (row.any { it.isNotEmpty() }) rows += row
                    row = ArrayList()
                }
                else -> f.append(c)
            }
            i++
        }
        if (f.isNotEmpty() || row.isNotEmpty()) { row += f.toString(); rows += row }
        return rows
    }

    /**
     * Reads a returned review CSV (or a `loinc_zuordnung.csv`) and checks every row against
     * LOINC check digit, duplicate parameters and existing mappings. Saves nothing itself.
     */
    fun parseImport(
        csvText: String,
        existing: Map<String, String>,
        catalog: List<CatalogEntry> = emptyList(),
    ): ImportPreview = parseImportInternal(csvText, catalog) { name, _ ->
        existing.entries.firstOrNull { ParamMatcher.normName(it.key) == ParamMatcher.normName(name) && loincValid(it.value.trim()) }
            ?.value?.trim()
    }

    fun parseImport(
        csvText: String,
        existing: List<LoincAssignment>,
        catalog: List<CatalogEntry> = emptyList(),
    ): ImportPreview = parseImportInternal(csvText, catalog) { name, unit ->
        LoincReconcile.assignmentFor(name, unit, existing)?.code
    }

    private fun parseImportInternal(
        csvText: String,
        catalog: List<CatalogEntry>,
        existingCode: (name: String, unit: String) -> String?,
    ): ImportPreview {
        val table = parseDelimited(csvText)
        if (table.size < 2) return ImportPreview(emptyList())
        val ix = table.first().withIndex().associate { it.value.trim().trimStart('\uFEFF').lowercase() to it.index }
        fun col(vararg names: String): Int = names.firstNotNullOfOrNull { ix[it] } ?: -1
        val cParam = col("parameter", "name")
        val cCode = col("loinc", "code")
        val cUnit = col("einheit", "unit")
        if (cParam < 0 || cCode < 0) {
            return ImportPreview(listOf(ImportRow(1, "", "", "", RowAction.INVALID, UiText(R.string.loinc_transfer_columns_missing))))
        }
        val catCodes = if (catalog.isEmpty()) null else catalog.map { it.code }.toHashSet()
        val rawRows = table.drop(1).mapIndexed { i, r ->
            fun g(ci: Int) = if (ci >= 0) r.getOrNull(ci)?.trim().orEmpty() else ""
            Triple(i + 2, g(cParam), g(cUnit) to g(cCode))
        }.filter { it.second.isNotBlank() || it.third.second.isNotBlank() }

        // Mark duplicate parameters with non-empty codes (never silently pick one)
        fun identity(name: String, unit: String) = ParamMatcher.normName(name) to ParamMatcher.normUnit(unit)
        val seenByNorm = rawRows.filter { it.second.isNotBlank() && it.third.second.isNotBlank() }
            .groupBy { identity(it.second, it.third.first) }
        val dupNorms = seenByNorm.filterValues { l -> l.map { it.third.second }.distinct().size > 1 }.keys
        val seenOnce = HashSet<Pair<String, String>>()
        val out = ArrayList<ImportRow>(rawRows.size)
        for ((line, param, uc) in rawRows) {
            val (unit, code) = uc
            if (param.isBlank()) {
                out += ImportRow(line, "", unit, code, RowAction.INVALID, UiText(R.string.loinc_transfer_name_missing))
                continue
            }
            if (code.isBlank()) {
                out += ImportRow(line, param, unit, "", RowAction.SKIP_EMPTY, UiText(R.string.loinc_transfer_no_code))
                continue
            }
            val n = identity(param, unit)
            if (n.first.isEmpty()) {
                out += ImportRow(line, param, unit, code, RowAction.INVALID, UiText(R.string.loinc_transfer_name_invalid))
                continue
            }
            if (n in dupNorms) {
                out += ImportRow(line, param, unit, code, RowAction.CONFLICT, UiText(R.string.loinc_transfer_conflict))
                continue
            }
            if (!seenOnce.add(n)) {
                out += ImportRow(line, param, unit, code, RowAction.SKIP_EMPTY, UiText(R.string.loinc_transfer_duplicate))
                continue
            }
            if (!loincValid(code)) {
                out += ImportRow(line, param, unit, code, RowAction.INVALID, UiText(R.string.loinc_transfer_code_invalid))
                continue
            }
            val inCat = catCodes == null || code in catCodes
            val prev = existingCode(param, unit).orEmpty()
            val warn = if (inCat) null else UiText(R.string.loinc_transfer_not_in_catalog)
            out += when {
                prev == code -> ImportRow(line, param, unit, code, RowAction.UNCHANGED, warn, prev, inCat)
                prev.isEmpty() -> ImportRow(line, param, unit, code, RowAction.APPLY_NEW, warn, "", inCat)
                else -> ImportRow(line, param, unit, code, RowAction.APPLY_REPLACE, warn, prev, inCat)
            }
        }
        return ImportPreview(out)
    }

    /** Applies all approved rows of a preview to [store]; returns (applied, error text?). */
    fun applyPreview(preview: ImportPreview, assign: (name: String, code: String, unit: String) -> UiText?): Pair<Int, List<UiText>> {
        var applied = 0
        val errors = ArrayList<UiText>()
        for (r in preview.toApply) {
            val err = assign(r.parameter, r.code, r.unit)
            if (err == null) applied++ else errors += UiText(R.string.loinc_transfer_row_error, r.parameter, err)
        }
        return applied to errors
    }
}
