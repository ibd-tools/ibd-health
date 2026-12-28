package io.github.ibd_tools.ibdhealth

import java.text.Normalizer

/** Reference range range/max/min or text ("?"). */
data class Ref(val kind: String, val lo: Double?, val hi: Double?, val text: String? = null)

data class MapEntry(
    val labName: String,
    val labUnit: String,
    val ziel: String,
    val faktor: Double,
    val labRef: String,
    val ref: Ref?,
    val laboratory: String = "",
)

/** UNSICHER: unknown name, only unit + reference range fit one parameter; [MatchResult.best] stays null until the user confirms. */
enum class MatchStatus { BEKANNT, REFERENZ, MEHRDEUTIG, UNSICHER, NEU, HINWEIS }

/** Why a row is only [MatchStatus.UNSICHER]: the question on the import screen says what is missing. */
enum class Unsure { NAME, NO_UNIT, OTHER_UNIT, NO_RANGE, OTHER_RANGE, OTHER_TEST }

data class MatchResult(
    val status: MatchStatus,
    val best: MapEntry? = null,
    val candidates: List<MapEntry> = emptyList(),   // for MEHRDEUTIG and UNSICHER (exactly one)
    val note: String? = null,
    val unsure: Unsure? = null,
)

/**
 * Maps report names to parameters: first name + unit, then a fingerprint of unit and
 * reference range; the name decides only on collisions. The mapping is stored as mapping.csv in the assets
 * (no health data).
 */
class ParamMatcher(val mapping: List<MapEntry>, private val infoByZiel: Map<String, LoincInfo>) {
    private val loincByZiel: Map<String, String> = infoByZiel.filter { it.value.loinc.isNotEmpty() }.mapValues { it.value.loinc }

    fun info(ziel: String): LoincInfo? = infoByZiel[ziel]
    private fun forLaboratory(entries: List<MapEntry>, laboratory: String): List<MapEntry> {
        val labKey = LabDetect.labKey(laboratory)
        if (labKey.isEmpty()) return entries.filter { it.laboratory.isBlank() }
        val exact = entries.filter { it.laboratory.isNotBlank() && LabDetect.labKey(it.laboratory) == labKey }
        return exact.ifEmpty { entries.filter { it.laboratory.isBlank() } }
    }

    /**
     * Conversion for a row that belongs to [ziel]. An unknown unit is converted only if it measures the same quantity (µg/ml → mg/l);
     * otherwise null: the factor of another unit would give a wrong value. For [numeric] = false (“positiv”) the unit does not matter.
     */
    fun entryFor(ziel: String, name: String, unit: String, laboratory: String = "", numeric: Boolean = true): MapEntry? =
        entryAsPrinted(ziel, name, unit, laboratory, numeric)
            ?: EnglishTests.unit(unit, ziel)?.let { entryAsPrinted(ziel, name, it, laboratory, numeric) }?.copy(labUnit = unit)
            ?: CHARGE[ziel]?.takeIf { normUnit(unit) in EQUIVALENTS }?.let { z ->
                entryAsPrinted(ziel, name, "mmol/l", laboratory, numeric)?.let { it.copy(labUnit = unit, faktor = it.faktor / z, labRef = "", ref = null) }
            }

    private fun entryAsPrinted(ziel: String, name: String, unit: String, laboratory: String, numeric: Boolean): MapEntry? {
        val candidates = mapping.filter { it.ziel == ziel }
        val exact = candidates.filter {
            normName(it.labName) == normName(name) && normUnit(it.labUnit) == normUnit(unit)
        }
        forLaboratory(exact, laboratory).firstOrNull()?.let { return it }
        val plain = candidates.filter {
            normName(it.labName) == normName(plainName(name)) && normUnit(it.labUnit) == normUnit(unit)
        }
        forLaboratory(plain, laboratory).firstOrNull()?.let { return it }
        val sameUnit = candidates.filter { normUnit(it.labUnit) == normUnit(unit) }
        forLaboratory(sameUnit, laboratory).firstOrNull()?.let { return it }
        val any = forLaboratory(candidates, laboratory).ifEmpty { candidates }
        if (!numeric) return any.firstOrNull()
        if (unit.isBlank() || ziel in RATIOS) return null
        for (c in any) if (c.labUnit.isNotBlank()) Ucum.convertFactor(unit, c.labUnit)?.let { return c.copy(labUnit = unit, faktor = c.faktor * it, labRef = "", ref = null) }
        val i = info(ziel) ?: return null
        val f = if (i.ucum.isBlank() || i.faktor == 0.0) null else Ucum.convertFactor(unit, i.ucum)
        return f?.let { MapEntry(name, unit, ziel, it / i.faktor, "", null) }
    }

    /** Units in which [ziel] can be entered; empty for tests without a unit. */
    fun unitsFor(ziel: String): List<String> =
        if (ziel in withoutNames) listOf(info(ziel)!!.ucum) else mapping.filter { it.ziel == ziel && it.labUnit.isNotBlank() }.map { it.labUnit }.distinctBy { normUnit(it) }

    private val entriesByZiel: Map<String, List<MapEntry>> = mapping.groupBy { it.ziel }
    private val entriesByName: Map<String, List<MapEntry>> = mapping.groupBy { normName(it.labName) }
    private val units: Set<String> = mapping.map { normUnit(it.labUnit) }.filter { it.isNotEmpty() }.toSet()
    /** Parameters of the app without a row in the table of names: known by [EnglishTests] and their unit only. */
    private val withoutNames: Set<String> = EnglishTests.table.values.flatten().map { it.ziel }
        .filter { it !in entriesByZiel && infoByZiel[it]?.run { loinc.isNotEmpty() && ucum.isNotBlank() } == true }.toSet()
    private fun entries(ziel: String): List<MapEntry> = entriesByZiel[ziel]
        ?: info(ziel)?.takeIf { ziel in withoutNames }?.let { listOf(MapEntry(ziel, it.ucum, ziel, 1 / it.faktor, "", null)) }.orEmpty()

    fun knowsName(name: String): Boolean = normName(name) in entriesByName || normName(plainName(name)) in entriesByName || EnglishTests.find(name).any { entries(it.ziel).isNotEmpty() }
    fun knowsUnit(unit: String): Boolean = normUnit(unit) in units || EnglishTests.unit(unit, "") != null || Ucum.parse(unit) != null

    /** Known ranges (low to high) of a test under this name and unit. */
    fun rangesFor(ziel: String, name: String, unit: String): List<Pair<Double, Double>> {
        val all = mapping.filter { it.ziel == ziel && normUnit(it.labUnit) == normUnit(unit) }
        return (all.filter { normName(it.labName) == normName(name) }.ifEmpty { all }).mapNotNull { e ->
            e.ref?.takeIf { it.kind == "range" }?.let { r -> r.lo?.let { lo -> r.hi?.let { hi -> lo to hi } } } }
    }

    private val byKey: Map<Pair<String, String>, List<MapEntry>> =
        mapping.groupBy { normName(it.labName) to normUnit(it.labUnit) }

    val zielNames: List<String> = (mapping.map { it.ziel } + withoutNames).distinct().sorted()

    fun loinc(ziel: String): String? = loincByZiel[ziel]

    /** Other parameters with the same LOINC (e.g. calculated or molar variants). */
    fun sameLoinc(ziel: String): List<String> {
        val l = loincByZiel[ziel] ?: return emptyList()
        return loincByZiel.filter { it.value == l && it.key != ziel }.keys.sorted()
    }

    fun match(name: String, unit: String, referenz: String, wert: String, laboratory: String = ""): MatchResult {
        val ref = parseRef(referenz)
        var cands = forLaboratory(byKey[normName(name) to normUnit(unit)] ?: byKey[normName(plainName(name)) to normUnit(unit)].orEmpty(), laboratory)
        // “Gpt/l” is another spelling of a unit the table has as “10^9/l”, “G/l” or “/nl”
        if (cands.isEmpty()) EnglishTests.perLitre(unit)?.let { u ->
            cands = forLaboratory((entriesByName[normName(name)] ?: entriesByName[normName(plainName(name))]).orEmpty()
                .filter { e -> Ucum.convertFactor(u, e.labUnit)?.let { kotlin.math.abs(it - 1) < 1e-9 } == true }, laboratory)
        }
        val sameUnits = cands.map { normUnit(it.labUnit) }.toSet() + normUnit(unit)
        // Rows without unit and reference with text as value are notes, not measurements
        if (unit.isBlank() && referenz.isBlank() && parseNum(wert) == null && cands.isEmpty() && EnglishTests.find(name).isEmpty() && !QUALITATIV.contains(wert.trim().lowercase()))
            return MatchResult(MatchStatus.HINWEIS)
        if (cands.isEmpty()) matchEnglish(name, unit, ref, wert, laboratory)?.let { return it }
        val byName = cands.firstOrNull { it.ref == ref } ?: cands.firstOrNull { it.ref == null || ref == null } ?: cands.firstOrNull()
        var fp = forLaboratory(
            mapping.filter { it.ref != null && ref != null && it.ref == ref && normUnit(it.labUnit) in sameUnits },
            laboratory,
        )
        if (byName != null && (byName.ref == null || ref == null || byName.ref == ref)) return MatchResult(MatchStatus.BEKANNT, byName)
        // Known name, but the range belongs to another parameter: either the lab uses that range for this test too (e.g.
        // “< 1.1 mg/dl” for creatinine and bilirubin) or the name slipped by one line. Neither wins, the user decides.
        val nameZiel = cands.map { it.ziel }.toSet().singleOrNull()
        if (nameZiel != null && byName != null) {
            val same = fp.filter { it.ziel == nameZiel }
            if (same.isEmpty() && fp.isNotEmpty())
                return MatchResult(MatchStatus.MEHRDEUTIG, candidates = (listOf(byName) + fp).distinctBy { it.ziel })
            fp = same
        }
        if (fp.size > 1 && fp.map { it.ziel to it.faktor }.toSet().size == 1) fp = listOf(fp.firstOrNull { it === byName } ?: fp[0])
        // Range and unit alone are no proof: a test missing from the table often shares both with a known one
        if (fp.size == 1 && byName == null) return MatchResult(MatchStatus.UNSICHER, candidates = fp, unsure = Unsure.NAME)
        if (fp.size == 1) {
            val note = if (byName !== fp[0]) ParserText.of(ParserText.Msg.NAME_ALIAS, name, fp[0].labName) else null
            return MatchResult(MatchStatus.BEKANNT, fp[0], note = note)
        }
        if (fp.size > 1) {
            val hit = fp.firstOrNull { it === byName }
            if (hit != null) return MatchResult(MatchStatus.BEKANNT, hit)
            return MatchResult(MatchStatus.MEHRDEUTIG, candidates = fp.distinctBy { it.ziel })
        }
        // “negative” as the reference of a measured quantity: a test strip (urine) with the same name
        if (byName?.ref != null && byName.ref.kind != "?" && ref?.kind == "?" && ref.text in QUALITATIV) return MatchResult(MatchStatus.UNSICHER, candidates = listOf(byName), unsure = Unsure.OTHER_TEST)
        if (byName != null) return MatchResult(MatchStatus.REFERENZ, byName,
            note = ParserText.of(ParserText.Msg.REF_DIFFERS, referenz.trim(), byName.labRef))
        return MatchResult(MatchStatus.NEU)
    }

    /**
     * Name of an English-language report ([EnglishTests]). Accepted without a question only if the unit measures the same quantity and the
     * printed range resembles a known one; a name that is also used for urine or stool needs a range. null: not an English name, or the
     * unit belongs to another quantity.
     */
    private fun matchEnglish(name: String, unit: String, ref: Ref?, wert: String, laboratory: String): MatchResult? {
        val hits = EnglishTests.find(name).filter { h -> entries(h.ziel).isNotEmpty() }
        if (hits.isEmpty()) return null
        val numeric = parseNum((MisreadRows.corrected(wert) ?: wert.trim()).trimStart('<', '>', '=', '≤', '≥')) != null
        fun printed(h: EnglishTests.Hit, u: String) = entries(h.ziel).any { normUnit(it.labUnit) == normUnit(u) }
        // A name such as “Neutrophils” stands for share and count: the unit decides
        val same = hits.filter { h -> printed(h, unit) || EnglishTests.unit(unit, h.ziel)?.let { printed(h, it) } == true }
        val fits = same.ifEmpty { hits.filter { it.ziel !in RATIOS } }.mapNotNull { h -> entryFor(h.ziel, name, unit, laboratory)?.let { h to it } }
        if (fits.isEmpty()) {
            // Unreadable or missing unit: ask. A readable unit of another quantity: not this test
            if (unit.isNotBlank() && Ucum.parse(unit) != null) return null
            val c = hits.map { entries(it.ziel).first() }
            return MatchResult(if (c.size == 1) MatchStatus.UNSICHER else MatchStatus.MEHRDEUTIG, candidates = c, unsure = if (unit.isBlank()) Unsure.NO_UNIT else Unsure.OTHER_UNIT)
        }
        if (fits.size > 1) return MatchResult(MatchStatus.MEHRDEUTIG, candidates = fits.map { it.second })
        val (hit, entry) = fits.single()
        fun ask(why: Unsure) = MatchResult(MatchStatus.UNSICHER, candidates = listOf(entry), unsure = why)
        val known = entries(hit.ziel).filter { it.ref != null && it.ref.kind != "?" }.map { it.ref!! to it.faktor }
        if (known.isNotEmpty() && !numeric) return ask(Unsure.OTHER_TEST)                                    // “negative” for a measured quantity: test strip
        if (ref == null) return if (hit.ambiguous) ask(Unsure.NO_RANGE) else if (same.isEmpty() && hit.ziel !in withoutNames) ask(Unsure.OTHER_UNIT) else MatchResult(MatchStatus.BEKANNT, entry)
        if (ref.kind == "?") return ask(if (ref.text in QUALITATIV) Unsure.OTHER_TEST else Unsure.NO_RANGE)
        return when (EnglishTests.plausible(ref, entry.faktor, known)) {
            true -> MatchResult(MatchStatus.BEKANNT, entry)
            false -> ask(Unsure.OTHER_RANGE)
            null -> if (hit.ambiguous || known.isNotEmpty()) ask(Unsure.OTHER_TEST) else MatchResult(MatchStatus.BEKANNT, entry)
        }
    }

    companion object {
        /** Charges per ion: a value in meq/l is divided by them to get mmol/l. Phosphate has no fixed charge and is left out. */
        private val CHARGE = mapOf("Natrium" to 1, "Kalium" to 1, "Chlorid" to 1, "Calcium" to 2, "Magnesium" to 2)
        private val EQUIVALENTS = setOf("meq/l", "mval/l")
        /** % and mmol/mol are both plain ratios for [Ucum], but not convertible for HbA1c by a factor. */
        val RATIOS = setOf("HbA1c", "HbA1c (IFCC)")
        private val QUALITATIV = setOf("neg", "negativ", "negative", "not detected", "nicht nachgewiesen",
            "nicht reaktiv", "pos", "positiv", "positive", "detected", "reaktiv")

        fun normName(s: String): String {
            val t = Normalizer.normalize(s.lowercase().replace("ß", "ss"), Normalizer.Form.NFKD)
            return t.filter { it.code < 128 && it.isLetterOrDigit() }
        }

        private val SPECIMEN_OR_METHOD = Regex("""\s*\(\s*(?:P|S|B|EDTA|EIA|LIA|CLIA|ELISA)\s*\)\s*$""")
        private val BLOOD_PREFIX = Regex("""^B-(?=\p{Lu})""")

        /** Name without a trailing blood specimen or method marker (“Kalium (P)”, “… (EIA)”) and without the “B-” prefix. Urine and stool stay: other tests. */
        fun plainName(s: String): String {
            var t = s.trim().replace(BLOOD_PREFIX, "")
            while (true) { val n = t.replace(SPECIMEN_OR_METHOD, ""); if (n == t || n.isBlank()) return t; t = n }
        }

        fun normUnit(s: String): String {
            val t = s.lowercase().replace('µ', 'u').replace('μ', 'u').filter { !it.isWhitespace() && it != '.' && it != '(' && it != ')' }
            return if (t == "s") "sec" else t
        }

        fun parseNum(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

        private val MIXED = Regex("""(?<![\d.,])\d{1,3}(?:,\d{3})+(?=\.\d+(?![\d.,]))|(?<![\d.,])\d{1,3}(?:\.\d{3})+(?=,\d+(?![\d.,]))""")
        /** Drops the thousands separators where both signs are printed and the reading is therefore certain: “1,250.5” → “1250.5”, “1.250,5” → “1250,5”. */
        fun ungroup(s: String): String = MIXED.replace(s) { it.value.filter(Char::isDigit) }

        private const val RN = """\d+(?:[.,]\d+)?"""

        /**
         * Preliminary step for reference texts (without comma→dot): word forms to signs (“unter” → “<”, “über” → “>”),
         * dashes → “-”, “a bis b” → “a - b”, OCR confusions in numbers (O→0, l/I/|→1) and
         * spaces around decimal separators.
         */
        fun prepRef(s: String?): String {
            var t = ungroup((s ?: "").trim())
            t = t.replace(Regex("""[\u2010-\u2015\u2212]"""), "-")
            t = t.replace(Regex("""^(?:unter|kleiner)\b\.?\s*""", RegexOption.IGNORE_CASE), "< ")
            t = t.replace(Regex("""^(?:über|ueber|größer|groesser)\b\.?\s*""", RegexOption.IGNORE_CASE), "> ")
            t = t.replace(Regex("""^(?:=<)"""), "<=").replace(Regex("""^(?:=>)"""), ">=")
            t = t.replace(Regex("""(?<=[\d.,])[Oo]|[Oo](?=[.,]?\d)"""), "0")
            t = t.replace(Regex("""[lI|](?=\d)|(?<=\d)[lI|](?=[.,]\d)|(?<![A-Za-z])[lI|](?=[.,]\d)"""), "1")
            t = t.replace(Regex("""(\d)\s*([.,])\s*(\d)"""), "$1$2$3")
            t = t.replace(Regex("""(?i)($RN)\s+(?:bis|to)\s+($RN)"""), "$1 - $2")
            return t
        }

        /**
         * Uniform notation of a reference range:
         * “a - b”, “bis x”, “< x”, “<= x”, “> x”, “>= x”, “≥ x”, “ab x” (decimal point instead of comma).
         * Unrecognizable texts (“negativ”, “< 1:100”) remain unchanged apart from comma→dot.
         */
        fun normalizeRef(s: String?): String {
            val orig = ungroup((s ?: "").trim()).replace(',', '.').replace("(", "").replace(")", "").trim()
            if (orig.isEmpty()) return ""
            val t = prepRef(orig).replace(',', '.')
            Regex("""^(-?\d+(?:\.\d+)?)\s*-\s*(\d+(?:\.\d+)?)$""").find(t)?.let { return "${it.groupValues[1]} - ${it.groupValues[2]}" }
            Regex("""^(bis|<=?|>=?|≤|≥|ab)\s*(\d+(?:\.\d+)?|\d+ \d{3})$""", RegexOption.IGNORE_CASE).find(t)?.let {
                return it.groupValues[1].lowercase() + " " + it.groupValues[2].replace(" ", "")
            }
            return orig
        }

        fun parseRef(s: String?): Ref? {
            val t = normalizeRef(s)
            if (t.isEmpty()) return null
            Regex("""^(-?[\d.]+)\s*-\s*([\d.]+)$""").find(t)?.let { m ->
                val lo = m.groupValues[1].toDoubleOrNull(); val hi = m.groupValues[2].toDoubleOrNull()
                if (lo != null && hi != null) return Ref("range", lo, hi)
            }
            Regex("""^(?:bis|<=?|≤)\s*([\d.]+)$""").find(t)?.let { m ->
                m.groupValues[1].toDoubleOrNull()?.let { return Ref("max", null, it) }
            }
            Regex("""^(?:>=?|≥|ab)\s*([\d.]+)$""").find(t)?.let { m ->
                m.groupValues[1].toDoubleOrNull()?.let { return Ref("min", it, null) }
            }
            return Ref("?", null, null, t.replace(Regex("""\s+"""), "").lowercase())
        }

        /** Minimal CSV reader (quotes, doubled quotes, commas in fields). */
        fun parseCsv(text: String): List<List<String>> {
            val rows = ArrayList<List<String>>(); var row = ArrayList<String>(); val f = StringBuilder()
            var q = false; var i = 0
            while (i < text.length) {
                val c = text[i]
                when {
                    q && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> { f.append('"'); i++ }
                    c == '"' -> q = !q
                    !q && c == ',' -> { row += f.toString(); f.setLength(0) }
                    !q && (c == '\n' || c == '\r') -> {
                        if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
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

        fun load(mappingCsv: String, loincCsv: String): ParamMatcher {
            val m = parseCsv(mappingCsv)
            val h = m.first(); val ix = h.withIndex().associate { it.value to it.index }
            val entries = m.drop(1).mapNotNull { r ->
                fun g(k: String) = ix[k]?.let { r.getOrNull(it) } ?: ""
                if (g("lab_name").isBlank()) null
                else MapEntry(
                    g("lab_name"), g("lab_unit"), g("ziel"), g("faktor").toDoubleOrNull() ?: 1.0,
                    g("lab_ref"), parseRef(g("lab_ref")), g("laboratory"),
                )
            }
            val l = parseCsv(loincCsv)
            val lh = l.first().withIndex().associate { it.value to it.index }
            fun lg(r: List<String>, k: String) = lh[k]?.let { r.getOrNull(it) }?.trim().orEmpty()
            val loinc = l.drop(1).mapNotNull { r ->
                val p = lg(r, "parameter")
                if (p.isEmpty()) null
                else p to LoincInfo(lg(r, "loinc"), lg(r, "ucum"), lg(r, "faktor").toDoubleOrNull() ?: 1.0, lg(r, "export") == "1")
            }.toMap()
            return ParamMatcher(entries, loinc)
        }
    }
}
