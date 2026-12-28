package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Header-free row recognition: reads result rows from their shape alone, without specific column headings.
 * Intended for short sheets (e.g. Calprotectin), other labs and as a fallback when the header row was not read.
 *
 * Procedure:
 *  1. Estimate the skew (angle at which the word centers form the sharpest rows) and rotate the words straight.
 *  2. Bundle into rows; each word gets a class (text, number, comparison, dash, unit, box).
 *  3. A row is a candidate if there is a name on the left followed, after a clear gap, by a number (the value).
 *     To its right: reference (numbers with dash/comparison, parentheses) and unit, in any order.
 *  4. “Strong” rows have value and reference; their value position determines the value column of the page. Rows whose first
 *     number is far to the right of it are reference rows/explanations (e.g. grades below Calprotectin) and do not count.
 *     Rows without a reference count only with a unit and the value in the value column. Without a strong row the page yields nothing.
 */
object LineParser {
    private val NUM = Layout.NUM
    private val OPS = Layout.OPS
    private val DASH = Layout.DASH
    private val BOX = Layout.BOX
    private val UNIT = Layout.UNIT
    private val DATE = Layout.DATE

    private val EXTRA_UNIT = Regex("""^[a-zA-Zµμ][a-zA-Z0-9µμ.]{0,7}/[a-zA-Z0-9µμ.²³]{1,8}(?:/[a-zA-Z0-9.²³]{1,6})?$""")
    private val LEADING_SLASH_UNIT = Regex("""^/(?:24h|[a-zA-Zµμ][a-zA-Z0-9µμ.²³]{0,6})$""")
    private val GARBLED_SLASH_RAW = Regex("""^([a-zA-Zµμ][a-zA-Z0-9µμ.]{0,5})['’`"]([a-zA-Z0-9µμ²³]{1,6})$""")
    private val SCI_UNIT = Regex("""^(?:[xX×*·.]?)10(?:[\^*eE]\d{1,2}|[⁰¹²³⁴⁵⁶⁷⁸⁹]{1,2})/[a-zA-Zµμ][a-zA-Z0-9µμ²³]{0,4}$""")
    private val SCI_PREFIX = Regex("""^(?:[xX×*·.]?)10(?:[\^*eE]\d{1,2}|[⁰¹²³⁴⁵⁶⁷⁸⁹]{1,2})$""")
    private val SCI_TAIL = Regex("""^10(?:[\^*eE]\d{1,2}|[⁰¹²³⁴⁵⁶⁷⁸⁹]{1,2})(?:/[a-zA-Zµμ][a-zA-Z0-9µμ²³]{0,4})?$""")
    private val GLUED_VAL_UNIT = Regex("""^([<>≤≥]?=?\d+(?:[.,]\d+)?)([%‰]|/[a-zA-Zµμ][a-zA-Z0-9µμ.²³]*|[xX×*·]10(?:[\^*eE]\d{1,2}|[⁰¹²³⁴⁵⁶⁷⁸⁹]{1,2})/[a-zA-Zµμ][a-zA-Z0-9µμ²³]{0,4}|[a-zA-Zµμ][a-zA-Z0-9µμ./'’`"²³]*)$""")
    private val GLUED_NEG = Regex("""^[-–−](\d+(?:[.,]\d*)?)$""")
    private val GLUED_POS = Regex("""^\+(\d+(?:[.,]\d*)?)$""")
    private val GLUED_RANGE = Regex("""^(\d+(?:[.,]\d+)?)[-–—−](\d+(?:[.,]\d+)?)$""")
    private val OCR_SCI_UNIT = Regex("""^(?:10[369]|1012)/[a-zA-Zµμ][a-zA-Z0-9µμ]{0,3}$""")
    private val OCR_DOT_UNIT = Regex("""^(?:Mio|Tsd)\.[µμu]?l$""", RegexOption.IGNORE_CASE)
    private val TRAILING_SLASH_UNIT = Regex("""^(?:[a-zA-Zµμ]{1,4}|10\^[369])/$""")
    private val EBM_SINGLE = Regex("""^[A-Z]?\d{3,5}(?:[A-Z]\d?)?$""")
    private val EBM_NUM = Regex("""^\d{3,5}$""")
    private val EBM_SUFFIX = Regex("""^[A-Z]\d$""")
    private val SCI_SUFFIX = Regex("""^[eE][+-]?\d""")
    private val PER_UNIT = Regex("""^[a-zA-Zµμ]+ per [a-zA-Z0-9µμ]+$""", RegexOption.IGNORE_CASE)
    private val GFR_UNIT = Regex("""^m[l1i]/min/1[.,]73\s*m[²2?_]?.*$""", RegexOption.IGNORE_CASE)
    private val SHORT_DATE = Regex("""^\d{1,2}\.\d{1,2}\.\d{2,4}$""")
    private val GLUED_MAT_UNIT = Regex("""^(SE|ED|EP|CI|UR|VB|LH|HA|ST|LQ)(.+)$""")
    private val GLUED_QUAL_COMP = Regex("""^(negativ|positiv|reaktiv):([<>≤≥]=?\d.*)$""", RegexOption.IGNORE_CASE)
    private val GLUED_TRAIL_ARROW = Regex("""^(\d+[.,]\d+)([▲▼↑↓*]|A|V|¥)$""")
    private val GLUED_LEAD_ARROW = Regex("""^(?:([▲▼↑↓])(\d+(?:[.,]\d+)?)|([AV])(\d{2,}(?:[.,]\d+)?))$""")
    private val BRACKET_UNIT = Regex("""^\[([^\[\]]{1,16})]$""")
    private val NAME_WITH_BRACKET_UNIT = Regex("""^(.+?)\s*\[([^\[\]]{1,16})]$""")
    private val WHITESPACE_RUN = Regex("""\s+""")
    private val DASH_SPACED = Regex("""\s*[–—−]\s*""")
    private val CREATININE_DENOMS = setOf("kreatinin", "creatinin", "krea", "crea")
    private val MATERIAL_CODES_UPPER = setOf("SE", "ED", "EP", "CI", "UR", "VB", "LH", "HA", "ST", "LQ", "EB", "NP", "CB")
    private val REF_LABEL_WORDS = setOf(
        "follikelphase", "lutealphase", "zyklusmitte", "postmenopause", "prämenopausal", "praemenopausal",
        "postmenopausal", "erwachsene", "männer", "maenner", "frauen", "kinder", "nüchtern", "nuechtern",
        "basal", "morgens", "abends", "unbelastete", "personen",
    )
    private val EVAL_WORDS = setOf(
        "normal", "erhöht", "erhoeht", "vermindert", "erniedrigt", "grenzwertig",
        "auffällig", "auffaellig", "unauffällig", "bezugsgröße", "bezugsgroesse",
    )

    private val SLASH_DENOMS = setOf(
        "l", "1", "dl", "d1", "ml", "m1", "ul", "u1", "µl", "μl", "µ1", "μ1", "nl", "pl", "fl",
        "g", "kg", "mg", "ug", "µg", "μg", "ng", "min", "h", "d", "24h", "s",
        "m2", "m²", "mm3", "mm³", "krea", "crea",
    )
    private val UNIT_NUMERATORS_CI = setOf(
        "mg", "ug", "µg", "μg", "ng", "pg", "g", "kg", "ml", "dl", "cl", "l", "fl",
        "mmol", "umol", "µmol", "μmol", "nmol", "pmol", "mol", "mosm", "mval", "kat", "ukat", "nkat",
        "iu", "ku", "mu", "u", "ie", "ae", "re", "be", "au", "bau", "ru", "eu",
        "mio", "mio.", "tsd", "tsd.", "mmo1", "cells", "zellen", "mm", "cm", "m",
    )
    private val NAMED_UNITS_CI = setOf(
        "index", "titer", "ratio", "inr", "sec", "second", "seconds", "second(s)", "min",
        "mg", "ug", "µg", "μg", "ng", "pg", "ml", "dl",
        "mmol", "umol", "µmol", "μmol", "nmol", "pmol",
        "ku", "mu", "iu", "fl", "mmhg", "kpa", "mval", "mosm", "kat", "ukat", "nkat",
        "int unit/l", "int unit/ml",
    )
    private val NAMED_UNITS_EXACT = setOf("h", "u", "U", "IE", "AE", "RE", "BE", "AU", "BAU", "RU", "EU")
    private val GLUED_EXCLUDED_UNITS = setOf("s", "h", "u", "min", "IE", "AE", "RE", "BE", "AU", "BAU", "RU", "EU")
    private val RISKY_SHORT_UNITS = setOf("h", "u", "min")
    private val SHORT_LAB_NAMES = setOf(
        "hb", "ck", "ap", "fe", "ca", "na", "mg", "cl", "zn", "cu", "li",
        "pt", "ph", "bz", "at", "rf", "ft3", "ft4",
        "lh", "t3", "t4", "k", "p", "cr",
    )
    private val MATERIAL_WORDS = setOf(
        "stuhl", "serum", "plasma", "urin", "edta", "vollblut", "liquor", "citrat", "heparin", "blut",
        "urine", "stool", "faeces", "feces", "blood",
    )

    private val COMP_OPS = setOf("<", ">", "<=", ">=", "≤", "≥")
    private val POS_FLAGS = setOf("+", "++", "+++", "H", "↑")
    private val ALL_FLAGS = setOf("+", "++", "+++", "H", "L", "↑", "↓", "*", "-", "–", "—", "−")
    private val UNAMBIGUOUS_FLAGS = setOf("+", "++", "+++", "H", "L", "↑", "↓", "*")
    private val QUAL_VAL_2 = setOf("nicht reaktiv", "nicht nachweisbar", "nicht nachgewiesen", "nicht nachg.", "not detected", "non reactive")
    private val QUAL_VAL_1 = setOf(
        "negativ", "neg.", "positiv", "pos.", "reaktiv", "grenzwertig", "unauffällig", "normal",
        "homozygot", "heterozygot", "wildtyp",
        "negative", "positive", "reactive", "non-reactive", "nonreactive", "detected",
    )
    private val QUAL_REF_2 = setOf("nicht reaktiv", "nicht nachweisbar", "nicht nachgewiesen", "not detected", "non reactive")
    private val QUAL_REF_1 = setOf("negativ", "neg.", "nichtreaktiv", "negative", "non-reactive", "nonreactive")
    private val QUAL_WORDS = setOf("negativ", "neg.", "nicht", "reaktiv", "nichtreaktiv", "nachweisbar", "nachgewiesen",
        "negative", "not", "non", "reactive", "non-reactive", "nonreactive", "detected")
    private val HEADER_WORDS = listOf("abnahme", "geb.-dat", "geb.dat", "patient", "seite", "mit freundlichen", "druckdatum", "tel.", "telefon", "fax",
        "collected", "date of", "dob", "page", "received", "reported", "printed")
    private val FORBIDDEN_NAME_WORDS = listOf("telefon", "fax", "www.", "str.", "straße", "strasse", "dr.", "prof.")

    private data class Cand(
        val cy: Float,
        val name: String,
        val flag: String,
        val value: String,
        val vxLeft: Float,
        val vxRight: Float,
        val ref: String,
        val qualRef: Boolean,
        val unit: String,
        val nameValGap: Float = 0f,
        val hasCutoffRefMarker: Boolean = false,
        val hasUnknownRestWords: Boolean = false,
        val codeColX: Float? = null,
        val nameWithoutCode: String? = null,
        val trailingCodeGap: Float = 0f,
        val ebmNameStartX: Float? = null,
        val nameWithoutEbm: String? = null,
        val ebmDropCount: Int = 0,
        val ebmTokens: List<String> = emptyList(),
    )

    private data class RestInfo(
        val flag: String,
        val unit: String,
        val ref: String,
        val qualRef: Boolean,
        val hasUnit: Boolean,
        val hasCutoffRefMarker: Boolean,
        val hasUnknownWords: Boolean,
    )

    private data class RightOnly(
        val lineIdx: Int,
        val valCy: Float,
        val valLeft: Float,
        val tokens: List<OcrWord>,
    )

    private data class LeftOnly(
        val lineIdx: Int,
        val nameCy: Float,
        val nameRight: Float,
        val tokens: List<OcrWord>,
    )

    internal fun skew(ws: List<OcrWord>): Double = Layout.skew(ws)

    private fun isMaterialWord(s: String): Boolean =
        s.trim('(', ')', ',', '.', ':').lowercase() in MATERIAL_WORDS

    private fun isGarbledSlashUnit(s: String): Boolean {
        val m = GARBLED_SLASH_RAW.matchEntire(s) ?: return false
        val num = m.groupValues[1]
        val den = m.groupValues[2].lowercase()
        if (den !in SLASH_DENOMS) return false
        return num.lowercase() in UNIT_NUMERATORS_CI || num in setOf("G", "T")
    }

    private fun isSampleTagToken(s: String): Boolean =
        s.length == 3 && s[0] == '(' && s[2] == ')' && s[1].isLetter()

    private fun sampleTagIndices(toks: List<OcrWord>): Set<Int> {
        val out = HashSet<Int>()
        var i = 0
        while (i < toks.size) {
            if (isSampleTagToken(toks[i].text)) {
                out += i
                i++
            } else if (i + 2 < toks.size &&
                toks[i].text == "(" &&
                toks[i + 1].text.length == 1 &&
                toks[i + 1].text[0].isLetter() &&
                toks[i + 2].text == ")"
            ) {
                out += i
                out += i + 1
                out += i + 2
                i += 3
            } else {
                i++
            }
        }
        return out
    }

    private fun isUnit(s: String): Boolean {
        if (s.isEmpty() || isMaterialWord(s)) return false
        val lower = s.lowercase()
        if (UNIT.matches(s) ||
            GFR_UNIT.matches(s) ||
            (s.any { it.isLetter() } && EXTRA_UNIT.matches(s)) ||
            LEADING_SLASH_UNIT.matches(s) ||
            isGarbledSlashUnit(s) ||
            SCI_UNIT.matches(s) ||
            OCR_SCI_UNIT.matches(s) ||
            OCR_DOT_UNIT.matches(s) ||
            TRAILING_SLASH_UNIT.matches(s) ||
            PER_UNIT.matches(s) ||
            lower in NAMED_UNITS_CI ||
            s in NAMED_UNITS_EXACT
        ) return true
        val spaceIdx = s.indexOf(' ')
        if (spaceIdx > 0) {
            val p1 = s.substring(0, spaceIdx)
            val p2 = s.substring(spaceIdx + 1)
            if (p2.isNotEmpty() && ' ' !in p2 && isUnit(p1) && isMaterialWord(p2)) return true
            if (p2.lowercase().trimEnd('.') in CREATININE_DENOMS &&
                (p1.lowercase().endsWith("/g") || p1.lowercase().endsWith("/mol")) &&
                isUnit(p1)
            ) return true
        }
        return false
    }

    private fun bracketUnit(s: String): String? =
        BRACKET_UNIT.matchEntire(s.trim())?.groupValues?.get(1)?.trim()?.takeIf { isUnit(it) }

    private fun isGluedUnit(s: String): Boolean =
        s !in GLUED_EXCLUDED_UNITS && !TRAILING_SLASH_UNIT.matches(s) && isUnit(s)

    private fun isGluedRange(s: String): Boolean =
        !DATE.containsMatchIn(s) && GLUED_RANGE.matches(s.trim('(', ')'))

    private fun expandGluedRange(s: String): String {
        if (DATE.containsMatchIn(s)) return s
        val m = GLUED_RANGE.matchEntire(s.trim('(', ')')) ?: return s
        return "${m.groupValues[1]} - ${m.groupValues[2]}"
    }

    private fun isUnitNumerator(s: String): Boolean =
        s.lowercase() in UNIT_NUMERATORS_CI || s in setOf("G", "T") || SCI_PREFIX.matches(s)

    private fun mergePair(a: OcrWord, b: OcrWord): OcrWord =
        OcrWord(
            a.text + b.text,
            minOf(a.left, b.left),
            minOf(a.top, b.top),
            maxOf(a.right, b.right),
            maxOf(a.bottom, b.bottom),
        )

    private val WORD_FLAGS = setOf("High", "HIGH", "Low", "LOW")

    /** “High”/“Low” printed as a word right after the value or in a last column of its own (English reports) → arrow.
     * Not “H”/“L”: a single letter in a last column can also be the specimen. */
    private fun wordFlag(line: List<OcrWord>, i: Int, mh: Float): OcrWord {
        val w = line[i]
        val prev = line.getOrNull(i - 1)
        if (w.text !in WORD_FLAGS || prev == null) return w
        val lastColumn = i == line.lastIndex && w.left - prev.right >= mh && line.subList(1, i).any { p -> p.text.any(Char::isDigit) }
        return if (NUM.matches(prev.text) || lastColumn) w.copy(text = if (w.text[0] == 'H') "↑" else "↓") else w
    }

    private fun splitTokens(line: List<OcrWord>, mh: Float): List<OcrWord> {
        val split = ArrayList<OcrWord>(line.size)
        for (tok in Layout.joinGroups(line.indices.map { wordFlag(line, it, mh) }.flatMap { Layout.split(it) }, mh)) {
            if (OCR_SCI_UNIT.matches(tok.text) || SCI_UNIT.matches(tok.text) || GFR_UNIT.matches(tok.text)) {
                split += tok
                continue
            }
            // Split glued "negativ:<16" into "negativ" + "<16"
            val qc = GLUED_QUAL_COMP.matchEntire(tok.text)
            if (qc != null) {
                val p1 = qc.groupValues[1]
                val p2 = qc.groupValues[2]
                val sx = tok.left + (tok.right - tok.left) * (p1.length + 1f) / tok.text.length
                split += OcrWord(p1, tok.left, tok.top, sx, tok.bottom)
                split += OcrWord(p2, sx, tok.top, tok.right, tok.bottom)
                continue
            }
            // Split glued uppercase 2-letter material code before real unit (e.g. "SEng/ml" -> "SE" + "ng/ml")
            val mu = GLUED_MAT_UNIT.matchEntire(tok.text)
            if (mu != null) {
                val mat = mu.groupValues[1]
                val uPart = mu.groupValues[2]
                if (('/' in uPart || '%' in uPart) && isUnit(uPart)) {
                    val sx = tok.left + (tok.right - tok.left) * mat.length / tok.text.length
                    split += OcrWord(mat, tok.left, tok.top, sx, tok.bottom)
                    split += OcrWord(uPart, sx, tok.top, tok.right, tok.bottom)
                    continue
                }
            }
            // Split glued trailing triangle/arrow flag on decimal number (e.g. "15.7A" -> "15.7" + "↑", "94.0¥" -> "94.0" + "↓")
            val ta = GLUED_TRAIL_ARROW.matchEntire(tok.text)
            if (ta != null) {
                val numPart = ta.groupValues[1]
                val sym = when (ta.groupValues[2]) {
                    "▲", "↑", "A" -> "↑"
                    "▼", "↓", "V", "¥" -> "↓"
                    else -> ta.groupValues[2]
                }
                val sx = tok.left + (tok.right - tok.left) * numPart.length / tok.text.length
                split += OcrWord(numPart, tok.left, tok.top, sx, tok.bottom)
                split += OcrWord(sym, sx, tok.top, tok.right, tok.bottom)
                continue
            }
            // Split glued leading triangle/arrow flag on number (e.g. "A212" -> "↑" + "212", "▲2.3" -> "↑" + "2.3")
            val la = GLUED_LEAD_ARROW.matchEntire(tok.text)
            if (la != null) {
                val symRaw = la.groupValues[1].ifEmpty { la.groupValues[3] }
                val numPart = la.groupValues[2].ifEmpty { la.groupValues[4] }
                val sym = if (symRaw in setOf("▲", "↑", "A")) "↑" else "↓"
                val sx = tok.left + (tok.right - tok.left) * 1f / tok.text.length
                split += OcrWord(sym, tok.left, tok.top, sx, tok.bottom)
                split += OcrWord(numPart, sx, tok.top, tok.right, tok.bottom)
                continue
            }
            val m = GLUED_VAL_UNIT.matchEntire(tok.text)
            if (m != null && !DATE.containsMatchIn(tok.text) &&
                (!tok.text.contains('^') || SCI_UNIT.matches(m.groupValues[2]))
            ) {
                val valPart = m.groupValues[1]
                val suffix = m.groupValues[2]
                if (!SCI_SUFFIX.containsMatchIn(suffix) && isGluedUnit(suffix)) {
                    val cw = (tok.right - tok.left) / tok.text.length
                    val splitX = tok.left + valPart.length * cw
                    split += OcrWord(valPart, tok.left, tok.top, splitX, tok.bottom)
                    split += OcrWord(suffix, splitX, tok.top, tok.right, tok.bottom)
                    continue
                }
            }
            split += tok
        }

        val out = ArrayList<OcrWord>(split.size)
        var i = 0
        while (i < split.size) {
            val a = split[i]
            if (i + 1 < split.size && split[i + 1].left - a.right <= 1.2f * mh) {
                val b = split[i + 1]
                // Rejoin "second(s" + ")" (from Layout.split) or "second" + "(s)"
                if ((a.text.equals("second(s", ignoreCase = true) && b.text == ")") ||
                    (a.text.equals("second", ignoreCase = true) && b.text.equals("(s)", ignoreCase = true))
                ) {
                    out += mergePair(a, b)
                    i += 2
                    continue
                }
                // Rejoin "second" + "(" + "s" + ")"
                if (i + 3 < split.size &&
                    a.text.equals("second", ignoreCase = true) &&
                    b.text == "(" &&
                    split[i + 2].text.equals("s", ignoreCase = true) &&
                    split[i + 3].text == ")" &&
                    split[i + 2].left - b.right <= 1.2f * mh &&
                    split[i + 3].left - split[i + 2].right <= 1.2f * mh
                ) {
                    out += mergePair(mergePair(a, b), mergePair(split[i + 2], split[i + 3]))
                    i += 4
                    continue
                }
                // Rejoin "x" + "10^9/L" or "x" + "10^9" (+ "/L")
                if (a.text in setOf("x", "X", "×", "*", "·") && SCI_TAIL.matches(b.text)) {
                    var merged = mergePair(a, b)
                    var step = 2
                    if (i + 2 < split.size &&
                        split[i + 2].left - merged.right <= 1.2f * mh &&
                        LEADING_SLASH_UNIT.matches(split[i + 2].text) &&
                        isUnit(merged.text + split[i + 2].text)
                    ) {
                        merged = mergePair(merged, split[i + 2])
                        step = 3
                    }
                    out += merged
                    i += step
                    continue
                }
                // Rejoin split units like "mg" + "/kg", "µg" + "/l", "10^9" + "/l"
                if (isUnitNumerator(a.text) && LEADING_SLASH_UNIT.matches(b.text) && isUnit(a.text + b.text)) {
                    out += mergePair(a, b)
                    i += 2
                    continue
                }
                // Rejoin 3-token split units like "mg" + "/" + "kg"
                if (i + 2 < split.size &&
                    b.text == "/" &&
                    split[i + 2].left - b.right <= 1.2f * mh &&
                    isUnitNumerator(a.text) &&
                    LEADING_SLASH_UNIT.matches("/" + split[i + 2].text) &&
                    isUnit(a.text + "/" + split[i + 2].text)
                ) {
                    out += mergePair(mergePair(a, b), split[i + 2])
                    i += 3
                    continue
                }
                // Rejoin 3-token "<unitWord> per <denom>" (e.g. "mmol per L", "microgram per L")
                if (i + 2 < split.size &&
                    b.text.equals("per", ignoreCase = true) &&
                    split[i + 2].left - b.right <= 1.2f * mh
                ) {
                    val c = split[i + 2]
                    val joined = "${a.text} per ${c.text}"
                    if (isUnit(joined)) {
                        out += OcrWord(
                            joined,
                            minOf(a.left, b.left, c.left),
                            minOf(a.top, b.top, c.top),
                            maxOf(a.right, b.right, c.right),
                            maxOf(a.bottom, b.bottom, c.bottom),
                        )
                        i += 3
                        continue
                    }
                }
                // Rejoin compound urine units like "µg/g" + "Kreatinin", "mg/g" + "Krea", "µmol/g" + "Kreatinin"
                if ((a.text.lowercase().endsWith("/g") || a.text.lowercase().endsWith("/mol")) &&
                    isUnit(a.text) &&
                    b.text.lowercase().trimEnd('.') in CREATININE_DENOMS
                ) {
                    out += OcrWord(
                        "${a.text} ${b.text}",
                        minOf(a.left, b.left),
                        minOf(a.top, b.top),
                        maxOf(a.right, b.right),
                        maxOf(a.bottom, b.bottom),
                    )
                    i += 2
                    continue
                }
                // Rejoin 2-token "Int Unit/L" / "Int Unit/mL"
                if (a.text.equals("Int", ignoreCase = true) &&
                    (b.text.equals("Unit/L", ignoreCase = true) || b.text.equals("Unit/mL", ignoreCase = true))
                ) {
                    val joined = "${a.text} ${b.text}"
                    if (isUnit(joined)) {
                        out += OcrWord(
                            joined,
                            minOf(a.left, b.left),
                            minOf(a.top, b.top),
                            maxOf(a.right, b.right),
                            maxOf(a.bottom, b.bottom),
                        )
                        i += 2
                        continue
                    }
                }
            }
            out += a
            i++
        }
        return out
    }

    private fun isInNamePlus(toks: List<OcrWord>, idx: Int, mh: Float): Boolean =
        toks[idx].text == "+" &&
            idx > 0 &&
            idx + 1 < toks.size &&
            toks[idx].left - toks[idx - 1].right < 1.0f * mh &&
            toks[idx + 1].left - toks[idx].right < 1.0f * mh &&
            toks[idx + 1].text.any(Char::isLetter)

    private fun mapFlag(flagText: String?): String = when (flagText) {
        null, "*" -> ""
        in POS_FLAGS -> "+"
        in ALL_FLAGS -> "-"
        else -> ""
    }

    private fun matchQualRef(toks: List<OcrWord>): String? {
        for (i in toks.indices) {
            if (i + 1 < toks.size) {
                val w1 = toks[i].text.trim('(', ')').lowercase()
                val w2 = toks[i + 1].text.trim('(', ')').lowercase()
                if ("$w1 $w2" in QUAL_REF_2) {
                    return "${toks[i].text.trim('(', ')')} ${toks[i + 1].text.trim('(', ')')}"
                }
            }
            val w1 = toks[i].text.trim('(', ')').lowercase()
            if (w1 in QUAL_REF_1) {
                return toks[i].text.trim('(', ')')
            }
        }
        return null
    }

    private fun parseRest(rest0: List<OcrWord>, hasFlagBefore: Boolean, mh: Float): RestInfo? {
        var endIdx = rest0.size
        var seenRef = false
        var seenUnit = false
        for (j in rest0.indices) {
            val w = rest0[j]
            val t = w.text
            val tLow = t.trim('(', ')', ':', ',', '.').lowercase()
            // Truncate trailing evaluation/prior-value columns (e.g. "vermindert 133", "normal 12.1", "Bezugsgröße 56.0")
            if ((seenRef || seenUnit) && tLow in EVAL_WORDS) {
                endIdx = j
                break
            }
            // An arrow at the very end is the flag column, not a prior value
            if (seenRef && j > 0 && w.left - rest0[j - 1].right >= 4.0f * mh && !(j == rest0.lastIndex && (t == "↑" || t == "↓"))) {
                if (!seenUnit && isUnit(t)) {
                    seenUnit = true
                } else {
                    endIdx = j
                    break
                }
            }
            if (isUnit(t)) {
                seenUnit = true
            }
            val tTrim = t.trim('(', ')').lowercase()
            val isTwoWordQualRef = j > 0 &&
                "${rest0[j - 1].text.trim('(', ')').lowercase()} $tTrim" in QUAL_REF_2
            if (isAnyNum(t) || GLUED_NEG.matches(t) || isGluedRange(t) || tTrim in QUAL_REF_1 || isTwoWordQualRef ||
                (t == ")" && j > 0 && rest0.subList(0, j).any { isAnyNum(it.text) || isGluedRange(it.text) })
            ) {
                seenRef = true
            }
        }
        val rawRest = if (endIdx < rest0.size) rest0.subList(0, endIdx) else rest0
        // Drop prior-value + date pairs like "1,00 (1.2.20)" (either 2 or 4 tokens after Layout.split)
        // and uppercase 2-letter material codes like "SE", "ED"
        val rest = ArrayList<OcrWord>(rawRest.size)
        var rIdx = 0
        while (rIdx < rawRest.size) {
            val cur = rawRest[rIdx]
            if (isAnyNum(cur.text)) {
                if (rIdx + 3 < rawRest.size &&
                    rawRest[rIdx + 1].text == "(" &&
                    (DATE.containsMatchIn(rawRest[rIdx + 2].text) || SHORT_DATE.matches(rawRest[rIdx + 2].text)) &&
                    rawRest[rIdx + 3].text == ")"
                ) {
                    rIdx += 4
                    continue
                }
                if (rIdx + 1 < rawRest.size) {
                    val nxt = rawRest[rIdx + 1].text.trim('(', ')', ',')
                    if (DATE.containsMatchIn(nxt) || SHORT_DATE.matches(nxt)) {
                        rIdx += 2
                        continue
                    }
                }
            }
            if (cur.text in MATERIAL_CODES_UPPER) {
                rIdx++
                continue
            }
            rest += cur
            rIdx++
        }
        // Normalize "<negNum> bis <num>" (e.g. "-10,0 bis 10,0") into standard range separator
        val hasNegativeBisRange = rest.indices.any { i ->
            i + 2 < rest.size &&
                GLUED_NEG.matches(rest[i].text) &&
                rest[i + 1].text.equals("bis", ignoreCase = true) &&
                (isAnyNum(rest[i + 2].text) || GLUED_NEG.matches(rest[i + 2].text))
        }
        val hasNegativeDashRange = rest.indices.any { i ->
            i + 2 < rest.size &&
                GLUED_NEG.matches(rest[i].text) &&
                rest[i + 1].text in DASH &&
                (isAnyNum(rest[i + 2].text) || GLUED_NEG.matches(rest[i + 2].text))
        }
        val hasNegativeRef = hasNegativeBisRange || hasNegativeDashRange
        val tagIndices = sampleTagIndices(rest)

        if (rest.withIndex().any { (idx, w) ->
                val wl = w.text.trim('(', ')', ':', ',', '.').lowercase()
                idx !in tagIndices &&
                    w.text.count(Char::isLetter) >= 4 &&
                    !isUnit(w.text) &&
                    w.text !in OPS &&
                    w.text.lowercase() !in QUAL_WORDS &&
                    w.text.trim('(', ')').lowercase() !in QUAL_WORDS &&
                    !isMaterialWord(w.text) &&
                    wl !in REF_LABEL_WORDS &&
                    !(hasNegativeBisRange && wl == "bis")
            }
        ) return null

        var afterFlag = ""
        var excludeIdx = -1
        if (!hasFlagBefore) {
            val fIdx = rest.indexOfFirst { it.text in UNAMBIGUOUS_FLAGS }
            if (fIdx >= 0) {
                afterFlag = mapFlag(rest[fIdx].text)
                excludeIdx = fIdx
            } else if (!hasNegativeRef && rest.firstOrNull()?.text in DASH) {
                val tail = rest.filterIndexed { idx, _ -> idx > 0 && idx !in tagIndices }
                val numCount = tail.count { isAnyNum(it.text) }
                val hasGluedRange = tail.any { isGluedRange(it.text) }
                val hasOpAndNum = numCount >= 1 && tail.any { it.text in OPS }
                val hasParenAndNum = numCount >= 1 && tail.any { it.text == "(" }
                val hasQualRef = matchQualRef(tail.filter { !isUnit(it.text) && !isMaterialWord(it.text) }) != null
                if (numCount >= 2 || hasGluedRange || hasOpAndNum || hasParenAndNum || hasQualRef) {
                    afterFlag = "-"
                    excludeIdx = 0
                }
            }
        }

        val remainingRest = rest.filterIndexed { idx, w ->
            val wl = w.text.trim('(', ')', ':', ',', '.').lowercase()
            idx != excludeIdx && idx !in tagIndices && !isMaterialWord(w.text) && wl !in REF_LABEL_WORDS
        }
        val unitIndices = remainingRest.indices.filter { isUnit(remainingRest[it].text) }.toHashSet()
        val unitStr = unitIndices.sorted().joinToString(" ") { remainingRest[it].text }
        val remainingNonUnit = remainingRest.filterIndexed { idx, _ -> idx !in unitIndices }

        val unknownWords = remainingNonUnit.filter { w ->
            w.text.any(Char::isLetter) &&
                w.text !in OPS &&
                w.text !in ALL_FLAGS &&
                !(hasNegativeBisRange && w.text.equals("bis", ignoreCase = true)) &&
                w.text.lowercase() !in QUAL_WORDS &&
                w.text.trim('(', ')').lowercase() !in QUAL_WORDS
        }
        val unknownMultiLetter = unknownWords.count { it.text.count(Char::isLetter) >= 2 }
        if (unknownMultiLetter >= 3) return null

        val qualRefText = matchQualRef(remainingNonUnit)
        if (qualRefText != null) {
            if (unitIndices.isNotEmpty() &&
                unitIndices.all { remainingRest[it].text in RISKY_SHORT_UNITS } &&
                unknownMultiLetter > 0
            ) return null
            return RestInfo(
                afterFlag,
                unitStr,
                qualRefText,
                qualRef = true,
                hasUnit = unitIndices.isNotEmpty(),
                hasCutoffRefMarker = false,
                hasUnknownWords = unknownWords.isNotEmpty(),
            )
        }

        val refToks = remainingNonUnit.filter {
            isAnyNum(it.text) ||
                (hasNegativeRef && GLUED_NEG.matches(it.text)) ||
                (hasNegativeBisRange && it.text.equals("bis", ignoreCase = true)) ||
                isGluedRange(it.text) ||
                it.text in OPS ||
                it.text in DASH ||
                it.text == "(" ||
                it.text == ")"
        }
        val ref = if (hasNegativeRef) {
            refToks.joinToString(" ") { tok ->
                if (tok.text.equals("bis", ignoreCase = true) || tok.text in DASH) "-" else ungrouped(tok.text)
            }.replace("(", " ").replace(")", " ").replace(WHITESPACE_RUN, " ").trim()
        } else {
            val refRaw = refToks.joinToString(" ") { expandGluedRange(ungrouped(it.text)) }
                .replace("(", " ")
                .replace(")", " ")
                .replace(DASH_SPACED, " - ")
                .replace(WHITESPACE_RUN, " ")
                .trim()
            if (refRaw.any { it.isDigit() }) BefundParser.fixRef(refRaw).first else ""
        }
        val hasNumericRef = ref.any(Char::isDigit) &&
            (ref.contains('-') || ref.any { it in "<>≤≥" } || ref.startsWith("bis ") || ref.startsWith("ab "))
        if (unknownMultiLetter >= 2 && !hasNumericRef) return null
        if (unitIndices.isNotEmpty() && unitIndices.all { remainingRest[it].text in RISKY_SHORT_UNITS }) {
            if (unknownMultiLetter > 0) return null
            if (!ref.any(Char::isDigit) && unknownWords.isNotEmpty()) return null
        }
        val hasCutoffRefMarker = remainingNonUnit.any { it.text in OPS } || remainingNonUnit.lastOrNull()?.text == "("
        return RestInfo(
            afterFlag,
            unitStr,
            ref,
            qualRef = false,
            hasUnit = unitIndices.isNotEmpty(),
            hasCutoffRefMarker = hasCutoffRefMarker,
            hasUnknownWords = unknownWords.isNotEmpty(),
        )
    }

    /** “4 000” → “4000” for reference limits. */
    private fun ungrouped(s: String): String = if (' ' in s && NUM.matches(s)) s.replace(" ", "") else s

    private fun isAnyNum(s: String): Boolean = NUM.matches(s) && !DATE.containsMatchIn(s)

    private fun startsWithCompOrEq(s: String): Boolean =
        s.isNotEmpty() && (s[0] == '<' || s[0] == '>' || s[0] == '≤' || s[0] == '≥' || s[0] == '=')

    private fun startsWithComp(s: String): Boolean =
        s.isNotEmpty() && (s[0] == '<' || s[0] == '>' || s[0] == '≤' || s[0] == '≥')

    private fun isPlainNum(s: String): Boolean =
        isAnyNum(s) && !startsWithCompOrEq(s)

    private fun isQualValue(v: String): Boolean {
        val low = v.lowercase()
        return low in QUAL_VAL_1 || low in QUAL_VAL_2
    }

    private fun isValidParamName(name: String, hasUnitOrRef: Boolean): Boolean {
        if (isUnit(name) && !name.equals("INR", ignoreCase = true)) return false
        val lower = name.lowercase()
        if (FORBIDDEN_NAME_WORDS.any { it in lower }) return false
        val letters = name.count { it.isLetter() }
        if (letters >= 3) return true
        return hasUnitOrRef && letters == 2 && lower in SHORT_LAB_NAMES
    }

    private fun isUnitOrNumOnly(nameToks: List<OcrWord>): Boolean =
        nameToks.size <= 2 && nameToks.all { isUnit(it.text) || isAnyNum(it.text) }

    private fun detectTrailingCode(nameToks: List<OcrWord>, mh: Float): Triple<Float, String, Float>? {
        if (nameToks.size < 2) return null
        val last = nameToks.last()
        val prev = nameToks[nameToks.size - 2]
        val gap = last.left - prev.right
        if (gap < 1.5f * mh) return null
        val codeText = last.text
        if (codeText.length !in 1..8 || codeText.none(Char::isLetter)) return null
        if (!(codeText.all { !it.isLetter() || it.isUpperCase() } || codeText.length <= 4)) return null
        val leftName = nameToks.dropLast(1).joinToString(" ") { it.text }.trim().trim('|', '!', ':', '.', ',')
        if (leftName.count { it.isLetter() } < 3 && leftName.lowercase() !in SHORT_LAB_NAMES) return null
        return Triple(last.left, leftName, gap)
    }

    private fun detectLeadingEbm(nameToks: List<OcrWord>): Triple<Float, String, Int>? {
        val drop = when {
            nameToks.size >= 3 && EBM_NUM.matches(nameToks[0].text) && EBM_SUFFIX.matches(nameToks[1].text) -> 2
            nameToks.size >= 2 && EBM_SINGLE.matches(nameToks[0].text) -> 1
            else -> return null
        }
        val rest = nameToks.drop(drop)
        val restName = rest.joinToString(" ") { it.text }.trim().trim('|', '!', ':', '.', ',')
        if (restName.count { it.isLetter() } < 3 && restName.lowercase() !in SHORT_LAB_NAMES) return null
        if (isUnit(restName)) return null
        return Triple(rest.first().left, restName, drop)
    }

    private fun tryValueAfterRef(
        t: List<OcrWord>,
        refStart: Int,
        refEnd: Int,
        mh: Float,
    ): Cand? {
        if (refEnd + 1 >= t.size) return null

        var tailEnd = t.size
        var seenNum = false
        var seenTailUnit = false
        for (j in (refEnd + 1) until t.size) {
            val s = t[j].text
            if (seenNum && j > refEnd + 1 && t[j].left - t[j - 1].right >= 4.0f * mh) {
                val restAllNonNumeric = (j until t.size).none { idx ->
                    val ts = t[idx].text
                    isAnyNum(ts) || GLUED_NEG.matches(ts) || GLUED_POS.matches(ts) || isGluedRange(ts)
                }
                if (restAllNonNumeric) {
                    if (!seenTailUnit && isUnit(s) &&
                        (j + 1 == t.size || isUnit(t[j + 1].text) || t[j + 1].left - t[j].right >= 4.0f * mh)
                    ) {
                        seenTailUnit = true
                    } else {
                        tailEnd = j
                        break
                    }
                }
            }
            if (isAnyNum(s) || GLUED_NEG.matches(s) || GLUED_POS.matches(s)) {
                seenNum = true
            }
            if (isUnit(s)) {
                seenTailUnit = true
            }
        }

        val tailTagIndices = sampleTagIndices(t.subList(refEnd + 1, tailEnd))
        val numericIndices = ArrayList<Int>(2)
        for (j in (refEnd + 1) until tailEnd) {
            if (j - (refEnd + 1) in tailTagIndices) continue
            val s = t[j].text
            if (s == "(" || s == ")") return null
            if (s in OPS || s.lowercase() in QUAL_WORDS || s.trim('(', ')').lowercase() in QUAL_WORDS) return null
            if (startsWithCompOrEq(s)) return null
            if (isAnyNum(s) || GLUED_NEG.matches(s) || GLUED_POS.matches(s)) {
                numericIndices += j
                continue
            }
            if (isUnit(s) || isMaterialWord(s) || s in ALL_FLAGS) continue
            return null
        }
        if (numericIndices.size != 1) return null

        val k = numericIndices.single()
        val rawTok = t[k].text
        val negMatch = GLUED_NEG.matchEntire(rawTok)
        val posMatch = if (negMatch == null) GLUED_POS.matchEntire(rawTok) else null
        val valText = negMatch?.groupValues?.get(1) ?: posMatch?.groupValues?.get(1) ?: rawTok
        val gluedFlag = when {
            negMatch != null -> "-"
            posMatch != null -> "+"
            else -> ""
        }

        var flag = ""
        if (gluedFlag.isNotEmpty()) {
            if (((refEnd + 1) until tailEnd).any { t[it].text in ALL_FLAGS }) return null
            flag = gluedFlag
        } else {
            val prevFlagIdx = if (k - 1 > refEnd && t[k - 1].text in ALL_FLAGS && t[k].left - t[k - 1].right <= 1.5f * mh) {
                if (k - 1 == refEnd + 1 && t[k - 1].text in DASH && t[k - 1].left - t[refEnd].right <= 2.0f * mh) {
                    return null
                }
                k - 1
            } else -1
            val nextFlagIdx = if (prevFlagIdx < 0 && k + 1 < tailEnd && t[k + 1].text in ALL_FLAGS && t[k + 1].left - t[k].right <= 2.0f * mh) {
                k + 1
            } else -1
            val usedFlagIdx = if (prevFlagIdx >= 0) prevFlagIdx else nextFlagIdx
            for (j in (refEnd + 1) until tailEnd) {
                if (j != usedFlagIdx && t[j].text in ALL_FLAGS) return null
            }
            if (usedFlagIdx >= 0) flag = mapFlag(t[usedFlagIdx].text)
        }

        val rawPrefix = t.subList(0, refStart).withIndex()
            .filter { (idx, w) -> w.text !in BOX || isInNamePlus(t, idx, mh) }
            .map { it.value }
        if (rawPrefix.isEmpty()) return null

        val prefixUnits = ArrayList<String>()
        var nameEnd = rawPrefix.size
        while (nameEnd > 1) {
            val w = rawPrefix[nameEnd - 1]
            val gap = w.left - rawPrefix[nameEnd - 2].right
            if (isMaterialWord(w.text) && gap >= 1.0f * mh) {
                nameEnd--
            } else if (isUnit(w.text) &&
                (gap >= 1.0f * mh || w.text.any { it in "/%‰²³'^*" }) &&
                !(w.text in setOf("h", "u") && gap < 1.2f * mh)
            ) {
                prefixUnits.add(0, w.text)
                nameEnd--
            } else {
                break
            }
        }

        val nameToks = rawPrefix.subList(0, nameEnd)
        if (nameToks.isEmpty() || nameToks.count { it.text != "(" && it.text != ")" } > 8) return null
        if (isUnitOrNumOnly(nameToks)) return null
        val name = nameToks.joinToString(" ") { it.text }.trim().trim('|', '!', ':', '.', ',')
        if (!isValidParamName(name, hasUnitOrRef = true)) return null
        if (nameToks.any { DATE.containsMatchIn(it.text) }) return null
        val nameLower = name.lowercase()
        if (HEADER_WORDS.any { nameLower.startsWith(it) }) return null
        val codeSplit = detectTrailingCode(nameToks, mh)
        val ebmSplit = detectLeadingEbm(nameToks)

        val refToks = t.subList(refStart, refEnd + 1).filter {
            !isUnit(it.text) && !isMaterialWord(it.text) && it.text != "(" && it.text != ")"
        }.map { it.copy(text = ungrouped(it.text)) }
        val refRaw = if (refToks.size == 2 && isPlainNum(refToks[0].text) && isPlainNum(refToks[1].text)) {
            val lo = refToks[0].text.replace(',', '.').toDoubleOrNull()
            val hi = refToks[1].text.replace(',', '.').toDoubleOrNull()
            if (lo != null && hi != null && lo < hi) {
                "${refToks[0].text} - ${refToks[1].text}"
            } else {
                refToks.joinToString(" ") { expandGluedRange(it.text) }
                    .replace(DASH_SPACED, " - ")
                    .replace(WHITESPACE_RUN, " ")
                    .trim()
            }
        } else {
            refToks.joinToString(" ") { expandGluedRange(it.text) }
                .replace(DASH_SPACED, " - ")
                .replace(WHITESPACE_RUN, " ")
                .trim()
        }
        val (ref, refUnit) = if (refRaw.any { it.isDigit() }) BefundParser.fixRef(refRaw) else "" to ""
        if (!ref.any(Char::isDigit)) return null

        val tailUnits = ((refEnd + 1) until tailEnd)
            .filter { it != k && it - (refEnd + 1) !in tailTagIndices && isUnit(t[it].text) }
            .map { t[it].text }
        val unitParts = buildList {
            addAll(prefixUnits)
            addAll(tailUnits)
            if (refUnit.isNotEmpty() && isUnit(refUnit)) add(refUnit)
        }
        val unitStr = unitParts.joinToString(" ")
        val cy = t.map { it.cy }.average().toFloat()
        return Cand(
            cy, name, flag, valText, t[k].left, t[k].right, ref, qualRef = false, unitStr,
            codeColX = codeSplit?.first,
            nameWithoutCode = codeSplit?.second,
            trailingCodeGap = codeSplit?.third ?: 0f,
            ebmNameStartX = ebmSplit?.first,
            nameWithoutEbm = ebmSplit?.second,
            ebmDropCount = ebmSplit?.third ?: 0,
            ebmTokens = if (ebmSplit != null) nameToks.take(ebmSplit.third).map { it.text } else emptyList(),
        )
    }

    private fun hasMatchingCloseParen(t: List<OcrWord>, openIdx: Int): Boolean {
        var depth = 1
        for (j in (openIdx + 1) until t.size) {
            when (t[j].text) {
                "(" -> depth++
                ")" -> {
                    depth--
                    if (depth == 0) return true
                }
            }
        }
        return false
    }

    private fun parseLineCandidate(
        t: List<OcrWord>,
        mh: Float,
        minGapOverride: Float? = null,
        targetColL: Float? = null,
        targetColR: Float? = null,
    ): Cand? {
        if (t.size < 2 || t.size > 20) return null

        var valStart = -1
        var valEnd = -1
        var valText = ""
        var valLeft = 0f
        var valRight = 0f
        var gluedFlag = ""
        var parenDepth = 0

        for (i in 1 until t.size) {
            val s = t[i].text
            if (s == "(") {
                if (parenDepth == 0) {
                    val prev = t.subList(0, i).withIndex()
                        .lastOrNull { (idx, w) -> w.text !in BOX || isInNamePlus(t, idx, mh) }
                        ?.value
                    val minGap = if (targetColL != null) 1.2f * mh else (minGapOverride ?: 1.2f * mh)
                    if (prev != null && t[i].left - prev.right >= minGap) {
                        var closeIdx = -1
                        var hasNumInside = false
                        var validInside = true
                        for (j in (i + 1) until t.size) {
                            val inside = t[j].text
                            if (inside == "(") {
                                validInside = false
                                break
                            }
                            if (inside == ")") {
                                closeIdx = j
                                break
                            }
                            if (isAnyNum(inside) || isGluedRange(inside)) {
                                hasNumInside = true
                            } else if (inside !in OPS && inside !in DASH && !isUnit(inside) && !isMaterialWord(inside)) {
                                validInside = false
                                break
                            }
                        }
                        if (validInside && hasNumInside && closeIdx > i) {
                            tryValueAfterRef(t, i, closeIdx, mh)?.let { cand ->
                                if (targetColL == null || targetColR == null ||
                                    minOf(abs(cand.vxLeft - targetColL), abs(cand.vxRight - targetColR)) <= 1.5f * mh
                                ) {
                                    return cand
                                }
                            }
                        }
                    }
                }
                if (hasMatchingCloseParen(t, i)) parenDepth++
                continue
            }
            if (s == ")") {
                if (parenDepth > 0) parenDepth--
                continue
            }
            if (parenDepth > 0) continue

            val negMatch = GLUED_NEG.matchEntire(s)
            val posMatch = if (negMatch == null) GLUED_POS.matchEntire(s) else null
            val isNum = isAnyNum(s)
            val isGlued = isGluedRange(s)
            if (!isNum && negMatch == null && posMatch == null && !isGlued) continue

            val candidateGluedFlag = when {
                negMatch != null -> "-"
                posMatch != null -> "+"
                else -> ""
            }
            val hasCandidateGluedFlag = candidateGluedFlag.isNotEmpty()
            val rawNum = negMatch?.groupValues?.get(1) ?: posMatch?.groupValues?.get(1) ?: s
            val combinedComp = i >= 2 &&
                !isGlued &&
                t[i - 1].text in COMP_OPS &&
                t[i].left - t[i - 1].right <= 1.5f * mh &&
                !hasCandidateGluedFlag

            val cStart = if (combinedComp) i - 1 else i
            val cLeft = if (combinedComp) t[i - 1].left else t[i].left
            val prev = t.subList(0, cStart).withIndex()
                .lastOrNull { (idx, w) -> w.text !in BOX || isInNamePlus(t, idx, mh) }
                ?.value ?: continue
            val minGap = minGapOverride ?: if (hasCandidateGluedFlag) 1.0f * mh else 1.2f * mh
            if (cLeft - prev.right >= minGap) {
                if (targetColL != null && targetColR != null &&
                    minOf(abs(cLeft - targetColL), abs(t[i].right - targetColR)) > 1.5f * mh
                ) {
                    continue
                }
                if (isGlued) {
                    tryValueAfterRef(t, i, i, mh)?.let { return it }
                    continue
                }
                valStart = cStart
                valEnd = i
                valText = if (combinedComp) t[i - 1].text + rawNum else rawNum
                valLeft = cLeft
                valRight = t[i].right
                gluedFlag = candidateGluedFlag

                if (targetColL == null || targetColR == null) {
                    val isRangeRef = !hasCandidateGluedFlag &&
                        !combinedComp &&
                        !startsWithCompOrEq(valText) &&
                        valEnd + 2 < t.size &&
                        t[valEnd + 1].text in DASH &&
                        isPlainNum(t[valEnd + 2].text) &&
                        t[valEnd + 1].left - t[valEnd].right <= 2.5f * mh &&
                        t[valEnd + 2].left - t[valEnd + 1].right <= 2.5f * mh
                    if (isRangeRef) {
                        tryValueAfterRef(t, valStart, valEnd + 2, mh)?.let { return it }
                    }
                    val isDashDroppedRange = !hasCandidateGluedFlag &&
                        !combinedComp &&
                        valEnd + 1 < t.size &&
                        isPlainNum(valText) &&
                        isPlainNum(t[valEnd + 1].text) &&
                        t[valEnd + 1].left - t[valEnd].right <= 1.5f * mh &&
                        run {
                            val lo = valText.replace(',', '.').toDoubleOrNull()
                            val hi = t[valEnd + 1].text.replace(',', '.').toDoubleOrNull()
                            lo != null && hi != null && lo < hi
                        }
                    if (isDashDroppedRange) {
                        tryValueAfterRef(t, valStart, valEnd + 1, mh)?.let { return it }
                    }
                    val isCompRef = !hasCandidateGluedFlag &&
                        (combinedComp || startsWithComp(valText))
                    if (isCompRef) {
                        tryValueAfterRef(t, valStart, valEnd, mh)?.let { return it }
                    }
                }
                break
            }
        }

        if (valStart < 0) {
            for (i in 1 until t.size) {
                var len = 0
                var joined = ""
                if (i + 1 < t.size && t[i + 1].left - t[i].right <= 2.0f * mh) {
                    val j2 = "${t[i].text} ${t[i + 1].text}"
                    if (j2.lowercase() in QUAL_VAL_2) {
                        len = 2
                        joined = j2
                    }
                }
                if (len == 0 && t[i].text.lowercase() in QUAL_VAL_1) {
                    len = 1
                    joined = t[i].text
                }
                if (len == 0) continue

                val prev = t.subList(0, i).withIndex()
                    .lastOrNull { (idx, w) -> w.text !in BOX || isInNamePlus(t, idx, mh) }
                    ?.value ?: continue
                val minGap = minGapOverride ?: 1.2f * mh
                if (t[i].left - prev.right >= minGap) {
                    if (targetColL != null && targetColR != null &&
                        minOf(abs(t[i].left - targetColL), abs(t[i + len - 1].right - targetColR)) > 1.5f * mh
                    ) {
                        continue
                    }
                    valStart = i
                    valEnd = i + len - 1
                    valText = joined
                    valLeft = t[i].left
                    valRight = t[valEnd].right
                    break
                }
            }
        }

        if (valStart < 0) return null

        val nameToks = t.subList(0, valStart).withIndex()
            .filter { (idx, w) -> w.text !in BOX || isInNamePlus(t, idx, mh) }
            .map { it.value }
        if (nameToks.isEmpty() || nameToks.count { it.text != "(" && it.text != ")" } > 8) return null
        if (isUnitOrNumOnly(nameToks)) return null
        val name = nameToks.joinToString(" ") { it.text }.trim().trim('|', '!', ':', '.', ',')
        if (nameToks.any { DATE.containsMatchIn(it.text) }) return null
        val nameLower = name.lowercase()
        if (HEADER_WORDS.any { nameLower.startsWith(it) }) return null

        val box = if (gluedFlag.isNotEmpty()) {
            null
        } else {
            t.subList(0, valStart).withIndex()
                .lastOrNull { (idx, w) -> w.text in BOX && !isInNamePlus(t, idx, mh) && w.left > nameToks.last().right }
                ?.value
        }
        val flagBefore = if (gluedFlag.isNotEmpty()) gluedFlag else mapFlag(box?.text)
        val hasFlagBefore = gluedFlag.isNotEmpty() || box != null

        val restInfo = parseRest(t.subList(valEnd + 1, t.size), hasFlagBefore, mh) ?: return null
        val hasUnitOrRef = restInfo.hasUnit || restInfo.qualRef || restInfo.ref.any(Char::isDigit)
        if (!isValidParamName(name, hasUnitOrRef)) return null
        // Preserve genuine negative measurements (e.g. "-0.7" with reference "-10,0 - 10,0")
        val isNegativeMeasurement = gluedFlag == "-" && restInfo.ref.startsWith("-")
        val finalValText = if (isNegativeMeasurement) "-$valText" else valText
        val codeSplit = detectTrailingCode(nameToks, mh)
        val ebmSplit = detectLeadingEbm(nameToks)
        val flag = when {
            isNegativeMeasurement -> restInfo.flag
            hasFlagBefore -> flagBefore
            else -> restInfo.flag
        }
        val cy = t.map { it.cy }.average().toFloat()
        val nameValGap = valLeft - nameToks.last().right
        return Cand(
            cy,
            name,
            flag,
            finalValText,
            valLeft,
            valRight,
            restInfo.ref,
            restInfo.qualRef,
            restInfo.unit,
            nameValGap,
            restInfo.hasCutoffRefMarker,
            restInfo.hasUnknownWords,
            codeColX = codeSplit?.first,
            nameWithoutCode = codeSplit?.second,
            trailingCodeGap = codeSplit?.third ?: 0f,
            ebmNameStartX = ebmSplit?.first,
            nameWithoutEbm = ebmSplit?.second,
            ebmDropCount = ebmSplit?.third ?: 0,
            ebmTokens = if (ebmSplit != null) nameToks.take(ebmSplit.third).map { it.text } else emptyList(),
        )
    }

    private fun extractRightOnly(lineIdx: Int, t: List<OcrWord>, mh: Float): RightOnly? {
        if (t.isEmpty() || t.size > 20) return null
        val startIdx = if (t[0].text in BOX) 1 else 0
        if (startIdx >= t.size) return null

        var valEnd = -1
        var valLeft = 0f
        val s0 = t[startIdx].text

        if (s0 in COMP_OPS && startIdx + 1 < t.size) {
            val s1 = t[startIdx + 1].text
            if (NUM.matches(s1) && !DATE.containsMatchIn(s1) && t[startIdx + 1].left - t[startIdx].right <= 1.5f * mh) {
                valEnd = startIdx + 1
                valLeft = t[startIdx].left
            }
        }
        if (valEnd < 0 && ((NUM.matches(s0) && !DATE.containsMatchIn(s0)) || GLUED_NEG.matches(s0) || GLUED_POS.matches(s0))) {
            valEnd = startIdx
            valLeft = t[startIdx].left
        }
        if (valEnd < 0) {
            if (startIdx + 1 < t.size && t[startIdx + 1].left - t[startIdx].right <= 2.0f * mh) {
                val j2 = "${t[startIdx].text} ${t[startIdx + 1].text}".lowercase()
                if (j2 in QUAL_VAL_2) {
                    valEnd = startIdx + 1
                    valLeft = t[startIdx].left
                }
            }
            if (valEnd < 0 && s0.lowercase() in QUAL_VAL_1) {
                valEnd = startIdx
                valLeft = t[startIdx].left
            }
        }
        if (valEnd < 0) return null

        val hasFlagBefore = startIdx > 0 || GLUED_NEG.matches(s0) || GLUED_POS.matches(s0)
        val restInfo = parseRest(t.subList(valEnd + 1, t.size), hasFlagBefore, mh) ?: return null
        if (!restInfo.hasUnit && !restInfo.qualRef && !restInfo.ref.any(Char::isDigit)) return null

        val valCy = t.map { it.cy }.average().toFloat()
        return RightOnly(lineIdx, valCy, valLeft, t)
    }

    private fun median(xs: List<Float>): Float {
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else 0.5f * (s[s.size / 2 - 1] + s[s.size / 2])
    }

    private fun matchVerticalPairs(
        leftOnly: List<LeftOnly>,
        rightOnly: List<RightOnly>,
        dy: Float,
        mh: Float,
    ): List<Pair<LeftOnly, RightOnly>> {
        data class PairDist(val ni: Int, val vi: Int, val dist: Float)
        val pairs = ArrayList<PairDist>()
        for (ni in leftOnly.indices) {
            val l = leftOnly[ni]
            for (vi in rightOnly.indices) {
                val r = rightOnly[vi]
                if (l.nameRight + 0.8f * mh > r.valLeft) continue
                val dist = abs((l.nameCy + dy) - r.valCy)
                if (dist <= 0.50f * mh) pairs += PairDist(ni, vi, dist)
            }
        }
        pairs.sortBy { it.dist }
        val usedLeft = HashSet<Int>()
        val usedRight = HashSet<Int>()
        val matched = ArrayList<Pair<LeftOnly, RightOnly>>()
        for (p in pairs) {
            if (p.ni in usedLeft || p.vi in usedRight) continue
            usedLeft += p.ni
            usedRight += p.vi
            matched += leftOnly[p.ni] to rightOnly[p.vi]
        }
        return matched
    }

    fun parse(words: List<OcrWord>, seite: Int): List<BefundRow> {
        val ws0 = words.filter { it.text.isNotBlank() && it.h > 0 }
        if (ws0.size < 3) return emptyList()
        val mh0 = Layout.medianHeight(ws0)
        // Filter 90°-rotated vertical margin text (e.g. "Referenznummer:" running along page edge)
        val ws1 = ws0.filterNot { w ->
            w.h > 2.8f * mh0 && w.h > 2.5f * (w.right - w.left) && w.text.length >= 4
        }
        if (ws1.size < 3) return emptyList()
        val ws = Layout.deskew(ws1, Layout.skew(ws1))
        val mh = Layout.medianHeight(ws)
        val rawLines = Layout.lines(ws, 0.55f, mh)
        val splitLines = rawLines.map { splitTokens(it, mh) }

        val cands = ArrayList<Cand>()
        val candLineIdx = HashMap<Int, Int>() // lineIdx -> index in cands (Pass 1)
        val matchedIdx = HashSet<Int>()
        val rightOnly = ArrayList<RightOnly>()

        // Pass 1: same-line extraction (defer value-first lines to Pass 2 vertical pairing)
        for (i in splitLines.indices) {
            val ro = extractRightOnly(i, splitLines[i], mh)
            if (ro != null) {
                rightOnly += ro
                continue
            }
            val cand = parseLineCandidate(splitLines[i], mh) ?: continue
            candLineIdx[i] = cands.size
            cands += cand
            matchedIdx += i
        }

        // Pass 1.5: column-aligned tight-name recovery for long names touching/overlapping colL
        // Also retry lines whose Pass-1 match fell far off-column (e.g. skipped tight value and hit ref "11.5")
        val pass1WithRef = cands.filter { it.ref.any(Char::isDigit) || it.qualRef }
        val pass1Strong = pass1WithRef.filter { it.unit.isNotEmpty() || it.qualRef }
            .ifEmpty { if (pass1WithRef.size >= 3) pass1WithRef else emptyList() }
        if (pass1Strong.size >= 2) {
            val rightIdxSet = rightOnly.mapTo(HashSet()) { it.lineIdx }
            val knownColL = median(pass1Strong.map { it.vxLeft })
            val knownColR = median(pass1Strong.map { it.vxRight })
            for (i in splitLines.indices) {
                if (i in rightIdxSet) continue
                val existingPos = candLineIdx[i]
                if (existingPos != null) {
                    val existing = cands[existingPos]
                    if (minOf(abs(existing.vxLeft - knownColL), abs(existing.vxRight - knownColR)) <= 4f * mh) {
                        continue
                    }
                } else if (i in matchedIdx) {
                    continue
                }
                val cand = parseLineCandidate(
                    splitLines[i],
                    mh,
                    minGapOverride = -1.0f * mh,
                    targetColL = knownColL,
                    targetColR = knownColR,
                ) ?: continue
                if (existingPos != null) {
                    cands[existingPos] = cand
                } else {
                    cands += cand
                    matchedIdx += i
                }
            }
        }

        // Pass 2: two-zone vertical column offset recovery
        if (rightOnly.isNotEmpty()) {
            val rightIdxSet = rightOnly.mapTo(HashSet()) { it.lineIdx }
            val rightMedianLeft = median(rightOnly.map { it.valLeft })
            val leftOnly = ArrayList<LeftOnly>()
            for (i in splitLines.indices) {
                if (i in matchedIdx || i in rightIdxSet) continue
                val t = splitLines[i]
                if (t.size !in 1..8) continue
                if (t.any { DATE.containsMatchIn(it.text) }) continue
                val name = t.joinToString(" ") { it.text }.trim().trim('|', '!', ':', '.', ',')
                if (name.count { it.isLetter() } < 3) continue
                val lower = name.lowercase()
                if (HEADER_WORDS.any { lower.startsWith(it) }) continue
                if (t.last().right + 0.8f * mh <= rightMedianLeft) {
                    leftOnly += LeftOnly(i, t.map { it.cy }.average().toFloat(), t.last().right, t)
                }
            }

            if (leftOnly.isNotEmpty()) {
                val offsets = rightOnly.mapNotNull { r ->
                    leftOnly
                        .filter { l -> abs(r.valCy - l.nameCy) <= 1.15f * mh && l.nameRight + 0.8f * mh <= r.valLeft }
                        .minByOrNull { l -> abs(r.valCy - l.nameCy) }
                        ?.let { l -> r.valCy - l.nameCy }
                }
                val firstLeft = leftOnly.minByOrNull { it.nameCy }!!
                val lastLeft = leftOnly.maxByOrNull { it.nameCy }!!
                val firstRight = rightOnly.minByOrNull { it.valCy }!!
                val lastRight = rightOnly.maxByOrNull { it.valCy }!!
                val candidateDys = buildList {
                    if (offsets.isNotEmpty()) add(median(offsets))
                    val firstDy = firstRight.valCy - firstLeft.nameCy
                    if (abs(firstDy) <= 1.15f * mh) add(firstDy)
                    val lastDy = lastRight.valCy - lastLeft.nameCy
                    if (abs(lastDy) <= 1.15f * mh) add(lastDy)
                }
                val bestPairs = candidateDys
                    .map { dy -> dy to matchVerticalPairs(leftOnly, rightOnly, dy, mh) }
                    .minWithOrNull(
                        compareByDescending<Pair<Float, List<Pair<LeftOnly, RightOnly>>>> { it.second.size }
                            .thenBy { abs(it.first) },
                    )
                    ?.second
                    .orEmpty()
                for ((l, r) in bestPairs) {
                    val cand = parseLineCandidate(l.tokens + r.tokens, mh, minGapOverride = 0.8f * mh) ?: continue
                    cands += cand.copy(cy = 0.5f * (l.nameCy + r.valCy))
                }
            }
        }

        // Strong rows: reference (numeric or qualitative) + unit; fallback >= 3 rows with a reference
        val withRef = cands.filter { it.ref.any(Char::isDigit) || it.qualRef }
        val strong = withRef.filter { it.unit.isNotEmpty() || it.qualRef }
            .ifEmpty { if (withRef.size >= 3) withRef else emptyList() }

        val tol = 4f * mh
        val initialColL = if (strong.isNotEmpty()) strong.map { it.vxLeft }.sorted()[strong.size / 2] else null

        val peerEligible = cands.filter { c ->
            c.nameValGap >= 5.0f * mh &&
                (isAnyNum(c.value) || isQualValue(c.value)) &&
                !c.hasUnknownRestWords
        }.sortedBy { it.vxLeft }

        var bestWindow: List<Cand> = emptyList()
        for (i in peerEligible.indices) {
            var j = i
            while (j + 1 < peerEligible.size && peerEligible[j + 1].vxLeft - peerEligible[i].vxLeft <= 1.5f * mh) {
                j++
            }
            if (j - i + 1 < 2) continue
            val window = peerEligible.subList(i, j + 1)
            val wColL = window.map { it.vxLeft }.sorted()[window.size / 2]
            if (initialColL != null && abs(wColL - initialColL) > 1.5f * mh) continue
            val hasEvidence = window.any {
                it.unit.isNotEmpty() || it.ref.isNotEmpty() || it.qualRef || it.hasCutoffRefMarker
            } || strong.any { abs(it.vxLeft - wColL) <= 1.5f * mh }
            if (!hasEvidence) continue
            if (window.size > bestWindow.size) {
                bestWindow = window
            }
        }
        val peerSet = bestWindow.toHashSet()

        if (strong.isEmpty() && peerSet.isEmpty()) return emptyList()

        val colSource = if (strong.isNotEmpty()) strong else bestWindow
        val colR = colSource.map { it.vxRight }.sorted()[colSource.size / 2]
        val colL = colSource.map { it.vxLeft }.sorted()[colSource.size / 2]
        val accepted = cands.filter { c ->
            c in peerSet ||
                (minOf(abs(c.vxRight - colR), abs(c.vxLeft - colL)) <= tol &&
                    (c in strong || c.unit.isNotEmpty() || c in withRef))
        }.sortedBy { it.cy }
        val strongCodeXs = accepted.filter { it.trailingCodeGap >= 3.5f * mh }.mapNotNull { it.codeColX }
        val medCodeX = if (strongCodeXs.size >= 3) {
            val m = median(strongCodeXs)
            if (strongCodeXs.count { abs(it - m) <= 2.0f * mh } >= 3) m else null
        } else {
            null
        }
        val ebmXs = accepted.mapNotNull { it.ebmNameStartX }
        val medEbmNameX = if (ebmXs.size >= 3) {
            val m = median(ebmXs)
            if (ebmXs.count { abs(it - m) <= 2.0f * mh } >= 3) m else null
        } else {
            null
        }
        // Optional column header unit like "Messwert [µg/l]" directly above the table block
        val firstAcceptedCy = accepted.firstOrNull()?.cy ?: Float.POSITIVE_INFINITY
        val valCenter = 0.5f * (colL + colR)
        val headerUnit = splitLines
            .filter { line ->
                val lcy = line.map { it.cy }.average().toFloat()
                lcy < firstAcceptedCy - 0.3f * mh && firstAcceptedCy - lcy <= 10f * mh
            }
            .flatMap { line ->
                line.mapNotNull { w ->
                    val u = bracketUnit(w.text) ?: return@mapNotNull null
                    val dist = abs(0.5f * (w.left + w.right) - valCenter)
                    if (dist <= 6f * mh) dist to u else null
                }
            }
            .minByOrNull { it.first }
            ?.second
            .orEmpty()
        return accepted.map { c ->
            val v = BefundParser.normValue(c.value)
            val stripCode = medCodeX != null && c.codeColX != null && c.nameWithoutCode != null &&
                abs(c.codeColX - medCodeX) <= 2.0f * mh
            val stripEbm = medEbmNameX != null && c.ebmNameStartX != null && c.nameWithoutEbm != null &&
                abs(c.ebmNameStartX - medEbmNameX) <= 2.0f * mh
            var cleanName = when {
                stripEbm && stripCode -> {
                    val base = c.nameWithoutCode!!
                    val prefix = c.ebmTokens.joinToString(" ")
                    val stripped = if (base.startsWith(prefix)) base.removePrefix(prefix).trim().trim('|', '!', ':', '.', ',') else c.nameWithoutEbm!!
                    if (stripped.count(Char::isLetter) >= 3 || stripped.lowercase() in SHORT_LAB_NAMES) stripped else c.nameWithoutCode!!
                }
                stripEbm -> c.nameWithoutEbm!!
                stripCode -> c.nameWithoutCode!!
                else -> c.name
            }
            var unit = c.unit
            if (unit.isEmpty()) {
                val m = NAME_WITH_BRACKET_UNIT.matchEntire(cleanName)
                val embedded = m?.groupValues?.get(2)?.trim()?.takeIf { isUnit(it) }
                if (m != null && embedded != null) {
                    cleanName = m.groupValues[1].trim()
                    unit = embedded
                } else if (headerUnit.isNotEmpty()) {
                    unit = headerUnit
                }
            }
            BefundRow(seite, cleanName, v, c.flag, c.ref, unit, if (v != c.value) c.value else "")
        }
    }
}
