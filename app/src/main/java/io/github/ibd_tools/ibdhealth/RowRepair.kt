package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Corrects typical text recognition misreads using the knowledge in mapping.csv (known names and units of this lab),
 * without changing values or names (see RowCheck for proposals): units with confused letters (“mmo/1”, “UN” instead of “U/l”)
 * or a missing unit, references lacking the < / > sign (“60” instead of “< 60”), and an unread
 * +/− box (derived from value and reference). Every change is recorded in BefundRow.korrigiert and thus visible in the debug export.
 */
object RowRepair {
    private val CONFUSABLE = setOf('l', 'i', '1', '|', 'n', 'm', 'j', 'ı')
    private val CASE_SENSITIVE_SI = setOf('g', 'm', 't', 'p')
    private val TRAILING_PAREN_RE = Regex("""\s*\([^)]+\)\s*$""")
    private val NUM_VAL_RE = Regex("""^[<>≤≥]?=?\s*(-?\d+(?:[.,]\d+)?)""")
    private val OCR_IG_RE = Regex("""\blg([EGMA])\b""")
    private val NAME_B_SS_RE = Regex("""(?<=[a-zäöü])B(?=[a-zäöü]|,|\s|$)""")
    private val DIGITS_RE = Regex("""\d+""")
    private val ML_IU_RE = Regex("""\bmlU/""")
    private val U_LIU_RE = Regex("""\b[uµμ]lU/""")
    private val UIU_RE = Regex("""\buIU/""")
    private val END_I_RE = Regex("""/I$""")
    private val END_1_RE = Regex("""/1$""")
    private val END_D1_RE = Regex("""/d1$""")
    private val END_M1_RE = Regex("""/m1$""")
    private val LL_RE = Regex("""^[Il1]/[Il1]$""")
    private val MMO_RE = Regex("""^mmo/l$""", RegexOption.IGNORE_CASE)
    private val HG_RE = Regex("""^[HhWw]g/l?$""")
    private val U_L_RE = Regex("""^[uµμ]/l$""")
    private val MG_A_RE = Regex("""^mg/a$""", RegexOption.IGNORE_CASE)
    private val G_SLASH_RE = Regex("""^G/$""")
    private val T_SLASH_RE = Regex("""^T/$""")
    private val KU_SLASH_RE = Regex("""^kU/$""")
    private val MMOL_SLASH_RE = Regex("""^mmol/$""", RegexOption.IGNORE_CASE)
    private val UMOL_SLASH_RE = Regex("""^[uµμ]mol/$""", RegexOption.IGNORE_CASE)
    private val NMOL_SLASH_RE = Regex("""^nmol/$""", RegexOption.IGNORE_CASE)
    private val PMOL_SLASH_RE = Regex("""^pmol/$""", RegexOption.IGNORE_CASE)
    private val L_SLASH_RE = Regex("""^l/$""", RegexOption.IGNORE_CASE)
    private val POW10_SLASH_RE = Regex("""^10\^([369]|12)/$""")
    private val OCR_UNIT_TYPO_RE = Regex("""(?:^|[a-zA-Zµμ/])1(?:\b|/)|mmo1|mlU/|/I\b""")
    private val UG_SLASH_RE = Regex("""^[uµμ]g/$""")
    private val UMOL_RE = Regex("""^umol$""", RegexOption.IGNORE_CASE)
    private val REF_PLAIN_NUM_RE = Regex("""^\d[\d.]*$""")
    private val REF_PREFIX_RE = Regex("""^(bis|<=?|>=?|≤|≥|ab)\s*""")
    private val REF_DASH_RE = Regex("""\s*-\s*""")

    /** Levenshtein on normalized texts; confusing similar characters costs only 0.4. */
    internal fun dist(a: String, b: String): Double {
        val d = Array(a.length + 1) { DoubleArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i.toDouble()
        for (j in 0..b.length) d[0][j] = j.toDouble()
        for (i in 1..a.length) for (j in 1..b.length) {
            val sub = if (a[i - 1] == b[j - 1]) 0.0 else if (a[i - 1] in CONFUSABLE && b[j - 1] in CONFUSABLE) 0.4 else 1.0
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + sub)
        }
        return d[a.length][b.length]
    }

    /** Unit distance with a case penalty for SI prefixes (e.g. G/l ≠ g/l, T/l ≠ t/l). */
    internal fun unitDist(rawA: String, rawB: String): Double {
        var d = dist(ParamMatcher.normUnit(rawA), ParamMatcher.normUnit(rawB))
        val fa = rawA.trim().firstOrNull()
        val fb = rawB.trim().firstOrNull()
        if (fa != null && fb != null && fa.lowercaseChar() in CASE_SENSITIVE_SI &&
            fa.lowercaseChar() == fb.lowercaseChar() && fa != fb
        ) {
            d += 3.0
        }
        return d
    }

    private fun refMagnitude(ref: Ref?): Double? {
        if (ref == null) return null
        val cands = listOfNotNull(ref.lo?.let(::abs), ref.hi?.let(::abs)).filter { it > 0.0 }
        return cands.maxOrNull()
    }

    private fun valueMagnitude(wert: String): Double? {
        val m = NUM_VAL_RE.find(wert.trim()) ?: return null
        return m.groupValues[1].replace(',', '.').toDoubleOrNull()?.let(::abs)?.takeIf { it > 0.0 }
    }

    /** Checks whether the order of magnitude of row and mapping reference matches (e.g. Hämatokrit 0.36 vs. 42 %). */
    private fun scaleCompatible(rowRef: Ref?, wert: String, entryRef: Ref?): Boolean {
        val eMag = refMagnitude(entryRef) ?: return true
        val rMag = refMagnitude(rowRef) ?: valueMagnitude(wert) ?: return true
        val ratio = maxOf(rMag, eMag) / minOf(rMag, eMag)
        return ratio <= 5.0
    }

    private fun nameKey(s: String) = ParamMatcher.normName(s.replace("B,", "ss,").replace(NAME_B_SS_RE, "ss"))

    private fun digitSeq(s: String): List<String> = DIGITS_RE.findAll(s).map { it.value }.toList()

    private fun fmtNum(d: Double?) = d?.let { java.math.BigDecimal.valueOf(it).stripTrailingZeros().toPlainString() } ?: ""
    /**
     * One digit is missing or extra (never overwrite two equally long valid limits of other labs). Limits with different decimals are both
     * valid, unless the printed range is impossible as it stands ([broken], “29 - 4.9”): “2.15” on the report is no misread “2.1” of the table.
     */
    private fun digitsClose(a: String, b: String, broken: Boolean): Boolean {
        if (a == b || a.isEmpty() || b.isEmpty() || (!broken && a.substringAfter('.', "").length != b.substringAfter('.', "").length)) return false
        val (l, s) = if (a.length > b.length) a to b else b to a
        if (l.length - s.length != 1) return false
        if (s == "0" && '.' !in l) return false
        return l.indices.any { l.removeRange(it, it + 1) == s }
    }

    /** µg/g and mg/kg are the same quantity. */
    private fun unitCanon(nu: String) = if (nu == "ug/g") "mg/kg" else nu

    /** Possible original units (normUnit form) for specific OCR confusions; excluding the read one itself. */
    internal fun confusionVariants(nu: String): Set<String> {
        val bases = LinkedHashSet<String>()
        bases += nu
        if (nu.length > 2 && nu[0] in "ph" && nu[1] == 'g') bases += "u" + nu.substring(1)   // pg, Hg → µg
        if (nu.startsWith("g/g")) bases += "u$nu"                                           // g/g → µg/g
        if (nu.startsWith("m/min")) bases += "ml" + nu.substring(1)                          // m/min → ml/min
        val out = LinkedHashSet<String>()
        for (b in bases) {
            out += b
            if (b.endsWith("/d")) out += b + "l"                                             // mg/d → mg/dl
            val last = b.last()
            if (b.length > 2 && ((last in "i1|nj" && b[b.length - 2] in "/d") || b.endsWith("ol/m"))) {
                out += b.dropLast(1) + "l"                                                   // di, U/N, mmol/M → …l
            }
        }
        out.remove(nu)
        return out
    }

    private fun shortTokens(s: String): List<String> =
        s.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length in 1..4 }.sorted()

    /**
     * Known name similar to an unknown one (“Transferin” → “Transferrin”), as a proposal for the user only. Names that differ in a short
     * part (IgG/IgM, HAV/HCV, “Protein C”) or in a digit (B1/B12) are different tests and never proposed.
     */
    fun suggestName(name: String, byName: Map<String, List<MapEntry>>): String? {
        val key = nameKey(name)
        if (key in byName || key.length < 5) return null
        val max = if (key.length < 8) 1.0 else 2.0
        val digits = digitSeq(key); val short = shortTokens(name)
        val ranked = byName.keys.filter { kotlin.math.abs(it.length - key.length) <= 2 && digitSeq(it) == digits }
            .map { it to dist(key, it) }.filter { it.second <= max }.sortedBy { it.second }
        if (ranked.isEmpty() || (ranked.size > 1 && ranked[1].second <= ranked[0].second)) return null
        return byName.getValue(ranked[0].first).map { it.labName }.firstOrNull { shortTokens(it) == short }
    }

    fun apply(pages: List<BefundPage>, m: ParamMatcher): List<BefundPage> {
        val byName = m.mapping.groupBy { ParamMatcher.normName(it.labName) }
        val names = byName.keys.toList()
        val units = m.mapping.map { it.labUnit }.filter { it.isNotBlank() }.distinctBy { ParamMatcher.normUnit(it) }
        return pages.map { p -> p.copy(rows = p.rows.map { fix(it, m, byName, names, units) }) }
    }

    fun fix(r: BefundRow, m: ParamMatcher, byName: Map<String, List<MapEntry>>, names: List<String>, units: List<String>): BefundRow {
        val notes = ArrayList<String>()
        var name = r.name; var unit = r.einheit; var ref = r.referenz; var flag = r.flag
        val wert = r.wert; var derived = r.flagAbgeleitet
        // 0) Unambiguous OCR confusion “lgE/lgG/lgM/lgA” → “IgE/IgG/IgM/IgA”
        val igFixed = OCR_IG_RE.replace(name) { "Ig${it.groupValues[1]}" }
        if (igFixed != name) {
            notes += "Name: $name → $igFixed"
            name = igFixed
        }
        // 1) An unknown name is never replaced here: similar names are often different tests (see suggestName)
        val key = nameKey(name)
        val ents = byName[key].orEmpty()
        if (key in byName && ParamMatcher.normName(name) != key) {
            val e = ents.first(); notes += "Name: $name → ${e.labName}"; name = e.labName
        }
        // Strip the method suffix in parentheses only for unit hints (name, ref and flag remain untouched!)
        val unitEnts = if (ents.isNotEmpty()) ents
        else if (TRAILING_PAREN_RE.containsMatchIn(name)) {
            val baseKey = nameKey(name.replace(TRAILING_PAREN_RE, "").trim())
            byName[baseKey].orEmpty()
        } else emptyList()
        // 2) Unit (never rewrite an already valid lab unit into another valid unit, e.g. g/l → /µl, l/l → %,
        //    but repair unambiguous OCR typo/truncation errors such as “mg/d1”, “U/1”, “mmo1/l”, “mlU/ml”, “ulU/ml”, “Hg/l”, “G/”, “kU/”)
        val pr0 = ParamMatcher.parseRef(ref)
        // if a name has several units (e.g. % and Tsd./µl), the read reference decides
        val byRef = if (pr0 != null) unitEnts.filter { it.ref == pr0 }.map { it.labUnit }.filter { it.isNotBlank() }.distinctBy { ParamMatcher.normUnit(it) } else emptyList()
        val own = byRef.ifEmpty { unitEnts.map { it.labUnit }.filter { it.isNotBlank() }.distinctBy { ParamMatcher.normUnit(it) } }
        val rawUnit = unit.trim()
        val unitClean = rawUnit
            .replace(ML_IU_RE, "mIU/")
            .replace(U_LIU_RE, "µIU/")
            .replace(UIU_RE, "µIU/")
            .replace(END_I_RE, "/l")
            .replace(END_1_RE, "/l")
            .replace(END_D1_RE, "/dl")
            .replace(END_M1_RE, "/ml")
            .let { u ->
                when {
                    LL_RE.matches(u) -> "l/l"
                    MMO_RE.matches(u) -> "mmol/l"
                    HG_RE.matches(u) -> "µg/l"
                    U_L_RE.matches(u) -> own.firstOrNull { ParamMatcher.normUnit(it) == "u/l" }
                        ?: if (EnglishTests.find(name).any { h -> EnglishTests.isEnzyme(h.ziel) }) "U/l"
                        else if (u[0] == 'u' && own.none { ParamMatcher.normUnit(it) == "ug/l" }) u else "µg/l"          // “u/l” may well be meant
                    MG_A_RE.matches(u) -> "mg/dl"
                    G_SLASH_RE.matches(u) -> "G/l"
                    T_SLASH_RE.matches(u) -> "T/l"
                    KU_SLASH_RE.matches(u) -> "kU/l"
                    MMOL_SLASH_RE.matches(u) -> "mmol/l"
                    UMOL_SLASH_RE.matches(u) -> "µmol/l"
                    NMOL_SLASH_RE.matches(u) -> "nmol/l"
                    PMOL_SLASH_RE.matches(u) -> "pmol/l"
                    L_SLASH_RE.matches(u) -> "l/l"
                    else -> POW10_SLASH_RE.matchEntire(u)?.let { "10^${it.groupValues[1]}/l" } ?: u
                }
            }
        if (unitClean != rawUnit && unitClean.isNotEmpty()) {
            notes += ParserText.of(ParserText.Msg.NOTE_UNIT, unit, unitClean)
            unit = unitClean
        }
        val nu = ParamMatcher.normUnit(unit)
        val unitTrim = unit.trim()
        val hasOcrUnitTypo = OCR_UNIT_TYPO_RE.containsMatchIn(unitTrim)
        val known = nu.isNotEmpty() && !unitTrim.endsWith("/") && !hasOcrUnitTypo &&
            (units.any { ParamMatcher.normUnit(it) == nu } || Layout.UNIT.matches(unitTrim))
        if (!known) {
            var pick: String? = null
            if (own.isNotEmpty()) {
                val compatibleOwn = own.filter { u ->
                    unitEnts.any { ParamMatcher.normUnit(it.labUnit) == ParamMatcher.normUnit(u) && scaleCompatible(pr0, wert, it.ref) }
                }
                if (nu.isEmpty()) {
                    if (own.size == 1 && compatibleOwn.size == 1) pick = compatibleOwn[0]
                } else if (compatibleOwn.isNotEmpty()) {
                    val ranked = compatibleOwn.map { it to unitDist(unitTrim, it) }.sortedBy { it.second }
                    if (ranked[0].second <= 3.0 && (ranked.size == 1 || ranked[1].second > ranked[0].second)) {
                        pick = ranked[0].first
                    }
                }
            } else if (nu.length >= 2) {
                val ranked = units.map { it to unitDist(unitTrim, it) }.sortedBy { it.second }
                if (ranked[0].second <= 1.0 && ranked[1].second > ranked[0].second + 0.5) pick = ranked[0].first
            }
            if (pick == null) {
                pick = when {
                    UG_SLASH_RE.matches(unitTrim) -> "µg/l"
                    UMOL_RE.matches(unitTrim) -> "µmol/l"
                    else -> null
                }
            }
            if (pick != null && ParamMatcher.normUnit(pick) != nu) { notes += ParserText.of(ParserText.Msg.NOTE_UNIT, unit.ifEmpty { ParserText.of(ParserText.Msg.NOTE_EMPTY) }, pick); unit = pick }
        }
        // 2b) Specific confusions (p/H instead of µ, N/M/I/1 instead of l, di instead of dl, missing final character) for a known parameter:
        //     the read unit is not one of its own units, exactly one own unit is close by the confusion rules and fits the order of magnitude
        if (own.isNotEmpty()) {
            val cur = ParamMatcher.normUnit(unit)
            if (cur.isNotEmpty() && own.none { ParamMatcher.normUnit(it) == cur }) {
                val direct = confusionVariants(cur).toSet()
                val variants = direct.map(::unitCanon).toSet()
                // of several equal units (µg/g = mg/kg) the one that was actually misread comes first
                val hits = own.filter { unitCanon(ParamMatcher.normUnit(it)) in variants }.sortedBy { ParamMatcher.normUnit(it) !in direct }.distinctBy { unitCanon(ParamMatcher.normUnit(it)) }
                val pick = hits.singleOrNull()
                if (pick != null && unitEnts.any { ParamMatcher.normUnit(it.labUnit) == ParamMatcher.normUnit(pick) && scaleCompatible(pr0, wert, it.ref) }) {
                    notes += ParserText.of(ParserText.Msg.NOTE_UNIT, unit, pick) + " " + ParserText.of(ParserText.Msg.NOTE_CONFUSION); unit = pick
                }
            }
        }
        // 3) Reference without comparison sign (“60” instead of “< 60”): direction from the known reference of this parameter
        val pr = ParamMatcher.parseRef(ref)
        if (pr != null && pr.kind == "?" && REF_PLAIN_NUM_RE.matches(pr.text.orEmpty())) {
            val n = pr.text!!.toDoubleOrNull()
            val hit = ents.firstOrNull { e -> e.ref != null && ((e.ref.kind == "max" && e.ref.hi == n) || (e.ref.kind == "min" && e.ref.lo == n)) }
            if (hit != null) { notes += ParserText.of(ParserText.Msg.NOTE_REF, ref, hit.labRef); ref = hit.labRef.replace(REF_PREFIX_RE, "$1 ").trim() }
        }
        // 3b) Range “a - b” with one limit exactly as known and the other off by at most one character (e.g. “187 - 88” instead of “187 - 883”)
        val pr1 = ParamMatcher.parseRef(ref)
        if (pr1 != null && pr1.kind == "range" && ents.none { it.ref == pr1 }) {
            val broken = pr1.lo!! >= pr1.hi!!
            val near = ents.filter { e -> e.ref != null && e.ref.kind == "range" &&
                ((e.ref.lo == pr1.lo && digitsClose(fmtNum(e.ref.hi), fmtNum(pr1.hi), broken)) || (e.ref.hi == pr1.hi && digitsClose(fmtNum(e.ref.lo), fmtNum(pr1.lo), broken))) }
            val fixed = near.map { it.labRef }.distinct()
            if (fixed.size == 1) { notes += ParserText.of(ParserText.Msg.NOTE_REF, ref, fixed[0]); ref = near[0].labRef.replace(REF_DASH_RE, " - ") }
        }
        // 4) Box not read, but the value is clearly outside the read reference
        // (only if the read reference exactly equals a known one of this parameter, otherwise a misread in the range would produce a wrong box)
        val prFinal = ParamMatcher.parseRef(ref)
        if (flag.isEmpty() && prFinal != null && ents.any { it.ref == prFinal }) BefundParser.expectedFlag(wert, ref)?.takeIf { it.isNotEmpty() }?.let { flag = it; derived = true; notes += ParserText.of(ParserText.Msg.NOTE_BOX, ParserText.of(ParserText.Msg.NOTE_EMPTY), it) }
        return if (notes.isEmpty()) r else r.copy(name = name, einheit = unit, referenz = ref, flag = flag, flagAbgeleitet = derived, korrigiert = (listOf(r.korrigiert).filter { it.isNotEmpty() } + notes).joinToString("; "))
    }
}
