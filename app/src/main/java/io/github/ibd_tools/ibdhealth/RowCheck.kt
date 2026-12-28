package io.github.ibd_tools.ibdhealth

/**
 * Checks a read row before saving. The app never changes a value or a test name on its own: it offers a proposal and locks
 * the row until the user has accepted it or confirmed the row against the printed report. Pure, computed from the row itself.
 */
object RowCheck {
    enum class Lock { DISPUTED, MISREAD, DECIMAL, THOUSANDS, SPACING, COMPARATOR, NAME, UNIT, SPECIMEN, REFERENCE, FLAG }

    /** Where a row goes. [entry] null = not written to Health Connect; [reason] says why if the row itself is the cause. */
    data class Target(val ziel: String, val entry: MapEntry?, val reason: Lock? = null)

    /** [locks] in display order; [proposal] = the row as it would look after accepting; [units] = units to choose from for [Lock.UNIT]. */
    data class Result(val locks: List<Lock>, val proposal: BefundRow?, val units: List<String>)

    private val GROUPED = Regex("""^([<>]=?)?\s*([1-9]\d{0,2}(?:\.\d{3})+)$""")
    private val COMMA_GROUPED = Regex("""^(?:[<>]=?|[≤≥])?\s*[1-9]\d{0,2}(?:,\d{3})+$""")
    private val INTEGER = Regex("""^([<>]=?)?\s*\d+$""")
    private val REF_NUMBER = Regex("""\d+(?:\.\d+)*""")
    private val REF_GROUPED = Regex("""[1-9]\d{0,2}(?:\.\d{3})+""")
    private val REF_COMMA = Regex("""\d+(?:,\d+)+""")
    private val REF_COMMA_GROUPED = Regex("""[1-9]\d{0,2}(?:,\d{3})+""")
    private val SPACED = Regex("""\d \d""")
    private val TRAILING_OP = Regex("""^(.*\S)\s*([<>]=?|[≤≥])$""")

    fun isSpaced(gelesen: String): Boolean = SPACED.containsMatchIn(gelesen)

    /** “1 250” was joined to 1250: to be confirmed, unless a range of the same size shows that the digits belong together (“5 400”, 4000 - 10000). */
    private fun spacing(r: BefundRow): Boolean = isSpaced(r.gelesen) && BefundParser.normValue(r.gelesen) == r.wert &&
        r.wert.toDoubleOrNull()?.let { fitsRange(it, ParamMatcher.parseRef(r.referenz)) } != true

    private fun fitsRange(v: Double, ref: Ref?): Boolean = ref?.kind == "range" && v >= (ref.lo ?: 0.0) / 3 && v <= (ref.hi ?: 0.0) * 3

    /** The reference has ordinary decimals ([decimals]): is “1.250” then 1.25? “< 50.0” alone does not say so, 1250 is as likely. */
    private fun decimalReading(w: String, referenz: String, decimals: List<String>, comma: Boolean): Boolean {
        val v = w.trimStart('<', '>', '=', ' ').toDoubleOrNull() ?: return false       // “1.250.000”
        if (!comma && decimals.any { it.substringAfter('.').length >= 3 }) return true
        val ref = ParamMatcher.parseRef(referenz)
        return when (ref?.kind) {
            "range" -> fitsRange(v, ref)
            "min" -> v >= ref.lo!! / 3
            "max" -> !comma && v * 1000 > 100 * ref.hi!!
            else -> !comma
        }
    }

    /**
     * “1.250” may mean 1250 or 1.25. Returns value and reference without the grouping points, or null if the reading is clear:
     * a printed decimal comma, or a reference with ordinary decimals (“0.270 - 4.200”) that the value fits.
     */
    fun thousands(wert: String, referenz: String, gelesen: String = "", english: Boolean = false): Pair<String, String>? {
        val comma = ',' in gelesen
        if (comma && (!COMMA_GROUPED.matches(gelesen.trim()) || REF_COMMA.findAll(referenz).any { !REF_COMMA_GROUPED.matches(it.value) })) return null
        val w = wert.trim(); val nums = REF_NUMBER.findAll(referenz).map { it.value }.toList()
        val grouped = nums.filter { REF_GROUPED.matches(it) }
        val decimals = nums.filter { '.' in it && it !in grouped }
        // “1,250” on an English report is 1250, on a German one 1.25; a reference with decimal points is English
        if (comma && !english && decimals.isEmpty()) return null
        val valueGrouped = GROUPED.matches(w)
        if (decimals.isNotEmpty() && (!valueGrouped || decimalReading(w, referenz, decimals, comma))) return null
        if (!valueGrouped && !(grouped.isNotEmpty() && INTEGER.matches(w))) return null
        return (if (valueGrouped) w.replace(".", "") else w) to REF_NUMBER.replace(referenz) { if (it.value in grouped) it.value.replace(".", "") else it.value }
    }

    /** Lost decimal point, only for text recognition: a PDF text layer does not lose characters. A printed flag explains a high value. */
    fun lostDecimal(r: BefundRow): String? =
        if (r.digital || r.manuell || (r.flag.isNotEmpty() && !r.flagAbgeleitet)) null else AnchorParser.decimalFix(r.wert, r.referenz)

    private fun foreignSpecimen(r: BefundRow, ziel: String): Boolean = when (r.material) {
        "" -> false
        "Stuhl" -> !ziel.contains("Stuhl", ignoreCase = true) && !ziel.startsWith("Calprotectin", ignoreCase = true)
        else -> !ziel.contains(r.material, ignoreCase = true)
    }

    /** Assignment of a row: the user's choice first, otherwise the best match unless specimen or unit speak against it. */
    fun target(r: BefundRow, matcher: ParamMatcher, laboratory: String = r.labor, match: MatchResult = matcher.match(r.name, r.einheit, r.referenz, r.wert, laboratory)): Target {
        if (r.ziel.isEmpty()) {
            val z = match.best?.ziel.orEmpty()
            if (z.isEmpty()) return Target("", null)
            if (foreignSpecimen(r, z)) return Target("", null, Lock.SPECIMEN)
        }
        val ziel = r.ziel.ifEmpty { match.best?.ziel.orEmpty() }
        val e = matcher.entryFor(ziel, r.name, r.einheit, laboratory, FhirBuild.isNumeric(r.wert))
        val known = matcher.unitsFor(ziel).isNotEmpty()
        return Target(ziel, e, if (e == null && known) Lock.UNIT else null)
    }

    /** The printed range has nothing in common with any known one of this test, or is several times as wide: probably another test or specimen. */
    private fun foreignRange(r: BefundRow, m: MatchResult, matcher: ParamMatcher): Boolean {
        if (m.status != MatchStatus.REFERENZ || r.ziel.isNotEmpty()) return false
        val a = ParamMatcher.parseRef(r.referenz)?.takeIf { it.kind == "range" } ?: return false
        val lo = a.lo ?: return false; val hi = a.hi ?: return false
        val known = matcher.rangesFor(m.best!!.ziel, r.name, r.einheit)
        return known.isNotEmpty() && known.all { (kl, kh) -> hi <= kl || lo >= kh || (hi - lo) > 4 * (kh - kl) || (kh - kl) > 4 * (hi - lo) }
    }

    fun check(r: BefundRow, matcher: ParamMatcher, match: MatchResult, suggestName: (String) -> String?): Result {
        val locks = ArrayList<Lock>(); var p: BefundRow? = null; var units = emptyList<String>()
        if (r.uneinig.isNotEmpty()) locks += Lock.DISPUTED
        if (r.berechnet.isNotEmpty()) return Result(locks, null, units)
        val op = TRAILING_OP.matchEntire(r.name.trim())?.takeIf { r.wert.trim().firstOrNull()?.isDigit() == true }
        if (op != null) {
            locks += Lock.COMPARATOR
            p = r.copy(name = op.groupValues[1].trim(), wert = BefundParser.normValue(op.groupValues[2] + r.wert.trim()))
        }
        if (p == null && !r.manuell) MisreadRows.corrected(r.wert)?.let { locks += Lock.MISREAD; p = r.copy(wert = it, gelesen = r.wert) }
        if (spacing(r)) locks += Lock.SPACING
        if (p == null) thousands(r.wert, r.referenz, r.gelesen, EnglishTests.find(r.name).isNotEmpty())?.let { (w, ref) -> locks += Lock.THOUSANDS; p = r.copy(wert = w, referenz = ref) }
        if (p == null) lostDecimal(r)?.let { locks += Lock.DECIMAL; p = r.copy(wert = it) }
        val t = target(r, matcher, r.labor, match)
        if (match.status == MatchStatus.NEU && r.ziel.isEmpty() && !r.manuell && p == null)
            suggestName(r.name)?.let { locks += Lock.NAME; p = r.copy(name = it) }
        if (t.reason == Lock.SPECIMEN) locks += Lock.SPECIMEN
        if (t.reason == Lock.UNIT && matcher.info(t.ziel)?.export != false) { locks += Lock.UNIT; units = matcher.unitsFor(t.ziel).takeUnless { t.ziel in ParamMatcher.RATIOS && Ucum.parse(r.einheit) != null }.orEmpty() }   // the other HbA1c: another unit would only relabel the value
        if (t.reason == null && foreignRange(r, match, matcher)) locks += Lock.REFERENCE
        // A printed mark against value and range: wrong mark, or a digit or point was lost. A proposal that settles it is enough
        if (!r.flagAbgeleitet && !r.manuell && (p ?: r).let { BefundParser.flagContradicts(it.wert, it.referenz, it.flag) }) locks += Lock.FLAG
        return Result(locks, p?.let { reflag(it) }, units)
    }

    /** Recomputes a flag that the app derived itself; a printed or typed one stays. */
    fun reflag(r: BefundRow): BefundRow =
        if (!r.flagAbgeleitet) r else r.copy(flag = BefundParser.expectedFlag(r.wert, r.referenz).orEmpty())

    /** Recomputes the derived rows (electrophoresis) of the report that row [i] belongs to after a value was corrected. */
    fun rederive(rows: MutableList<BefundRow>, i: Int, derive: (List<BefundRow>) -> List<BefundRow>) {
        val block = ImportGroups.blocks(rows).firstOrNull { i in it } ?: return
        val calc = block.filter { rows[it].berechnet.isNotEmpty() }
        if (calc.isEmpty()) return
        val fresh = derive(block.map { rows[it] }.filter { it.berechnet.isEmpty() }).associateBy { it.name }
        for (k in calc.reversed()) {
            val f = fresh[rows[k].name]
            if (f == null) rows.removeAt(k) else if (f.wert != rows[k].wert || f.berechnet != rows[k].berechnet) rows[k] = rows[k].copy(wert = f.wert, flag = f.flag, berechnet = f.berechnet)
        }
    }

    private val DATE_FMT = java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT)
    /** A real calendar date (DD.MM.YYYY) that is not in the future. */
    fun validDate(s: String, today: java.time.LocalDate = java.time.LocalDate.now()): Boolean =
        try { !java.time.LocalDate.parse(s, DATE_FMT).isAfter(today) } catch (e: java.time.DateTimeException) { false }
}
