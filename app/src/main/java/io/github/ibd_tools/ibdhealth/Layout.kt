package io.github.ibd_tools.ibdhealth

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Shared base layer of the report parsers (all labs): estimate and correct skew, group words into lines,
 * split glued words („+58“, „(<50“, „)µg/g“) and give each word a class. Pure geometry/text, no knowledge about labs.
 */
object Layout {
    enum class Cls { NUM, OP, DASH, OPEN, CLOSE, UNIT, BOX, DATE, TEXT }

    // „0.“ (cut-off digit) counts as a number so that the line stays visible; „1,250.5“, „1.250,5“ and „1 250“ (joinGroups) are one number
    val NUM = Regex("""^[<>≤≥]?=?(?:\d+(?:[.,]\d*)?|\d{1,3}(?:,\d{3})+\.\d+|\d{1,3}(?:\.\d{3})+,\d+|\d{1,3}(?: \d{3})+)$""")
    val OPS = setOf("<", ">", "<=", ">=", "≤", "≥", "bis", "ab", "unter", "über")
    val DASH = setOf("-", "–", "—", "−")
    val BOX = setOf("+", "-", "−", "–", "H", "L", "↑", "↓", "*", "++", "+++")
    val UNIT = Regex("""^(?:%|‰|o/oo|[a-zA-Zµμ]{1,5}/[a-zA-Z0-9µμ.²]{1,8}(?:/[a-zA-Z0-9.²]{1,6})?|[a-zA-Zµμ]{0,3}10\^?\d+/[a-zA-Zµμ]{1,3}|fl|fL|pg|sec|s|ratio|INR|U|IU|mU|mmHg|Mio/µl|Tsd/µl|G/l|T/l)$""")
    val DATE = Regex("""\d{1,2}\.\d{1,2}\.\d{2,4}""")
    private val FULL_DATE = Regex("""\d{1,2}\.\d{1,2}\.\d{4}""")

    /** Class of a (split) word; extraUnits = unit lexicon (e.g. from mapping.csv, normalized with ParamMatcher.normUnit). */
    fun cls(t: String, extraUnits: Set<String> = emptySet()): Cls = when {
        DATE.containsMatchIn(t) -> Cls.DATE
        t == "(" -> Cls.OPEN
        t == ")" -> Cls.CLOSE
        t in OPS -> Cls.OP
        NUM.matches(t) -> Cls.NUM
        t in DASH -> Cls.DASH
        t in BOX -> Cls.BOX
        t.length == 1 && t != "%" && t != "U" -> Cls.TEXT                  // specimen letter (S, E, H …), not a unit
        UNIT.matches(t) || (extraUnits.isNotEmpty() && t.any { it.isLetter() || it == '%' } && ParamMatcher.normUnit(t) in extraUnits) -> Cls.UNIT
        else -> Cls.TEXT
    }

    /** Skew in degrees (−6…6) at which the line centres are most sharply clustered (projection profile). */
    fun skew(ws: List<OcrWord>): Double {
        if (ws.size < 8) return 0.0
        val mh = ws.map { it.h }.sorted()[ws.size / 2].coerceAtLeast(1f)
        var best = 0.0; var bestScore = -1.0
        var a = -6.0
        while (a <= 6.0001) {
            val th = Math.toRadians(a); val sn = sin(th); val cs = cos(th)
            val bins = HashMap<Int, Int>()
            for (w in ws) { val y = -w.cx * sn + w.cy * cs; val k = Math.floor(y / (mh * 0.5)).toInt(); bins[k] = (bins[k] ?: 0) + 1 }
            // slight preference for small angles: with few lines, an angle that groups names with the value line below
            // (line spacing / column spacing) can otherwise score equally well
            val score = bins.values.sumOf { it.toDouble() * it } * (1.0 - 0.015 * abs(a))
            if (score > bestScore + 1e-9 || (abs(score - bestScore) < 1e-9 && abs(a) < abs(best))) { bestScore = score; best = a }
            a += 0.25
        }
        return best
    }

    /** Rotate words by −deg (correct skew); width and height stay. */
    fun deskew(ws: List<OcrWord>, deg: Double): List<OcrWord> {
        if (deg == 0.0) return ws
        val th = Math.toRadians(deg); val sn = sin(th).toFloat(); val cs = cos(th).toFloat()
        return ws.map { w ->
            val x = w.cx * cs + w.cy * sn; val y = -w.cx * sn + w.cy * cs; val hw = (w.right - w.left) / 2; val hh = w.h / 2
            OcrWord(w.text, x - hw, y - hh, x + hw, y + hh)
        }
    }

    fun medianHeight(ws: List<OcrWord>): Float = if (ws.isEmpty()) 1f else ws.map { it.h }.sorted()[ws.size / 2].coerceAtLeast(1f)

    /** Group into lines (running mean of the vertical position, tolerance k·median height); each line left to right. */
    fun lines(ws: List<OcrWord>, k: Float = 0.55f, mh: Float = medianHeight(ws)): List<List<OcrWord>> {
        val out = ArrayList<MutableList<OcrWord>>(); var cy = 0f
        for (w in ws.sortedBy { it.cy }) {
            if (out.isNotEmpty() && abs(w.cy - cy) <= k * mh) { out.last() += w; cy += (w.cy - cy) / out.last().size }
            else { out += mutableListOf(w); cy = w.cy }
        }
        return out.map { l -> l.sortedBy { it.left } }
    }

    private val GROUP_HEAD = Regex("""^[<>≤≥]?=?[1-9]\d{0,2}$""")
    private val GROUP_TAIL = Regex("""^\d{3}$""")

    /**
     * Digits separated by a space as thousands separator („1 250“, „4 000 - 10 000“) become one word that keeps the space; RowCheck asks
     * about such a value. Two limits whose dash was lost („135 145“) stand further apart than the groups of a number.
     */
    fun joinGroups(l: List<OcrWord>, mh: Float): List<OcrWord> {
        fun end(i: Int, tol: Float): Int {
            if (i >= l.size || !GROUP_HEAD.matches(l[i].text)) return i
            var e = i + 1
            while (e < l.size && GROUP_TAIL.matches(l[e].text) && l[e].left - l[e - 1].right <= tol * mh) e++
            return if (e > i + 1) e else i
        }
        val out = ArrayList<OcrWord>(l.size); var i = 0; var seenNum = false
        while (i < l.size) {
            val prev = l.getOrNull(i - 1)?.text
            val e = end(i, if (seenNum && prev !in OPS && prev !in DASH && prev != ")") 0.45f else 0.6f)
            val next = l.getOrNull(e)?.text
            val joins = e > i && when {
                next in DASH -> l.getOrNull(e + 1) == null || end(e + 1, 0.6f) > e + 1 || Regex("""^\d{4,}$""").matches(l[e + 1].text)   // „5 150 - 400“ is a value and its range
                i == 0 && next != null -> cls(next) != Cls.TEXT                                                                       // code before a name
                else -> true
            }
            if (!joins) { if (NUM.matches(l[i].text)) seenNum = true; out += l[i++]; continue }
            val g = l.subList(i, e)
            out += OcrWord(g.joinToString(" ") { it.text }, g.first().left, g.minOf { it.top }, g.last().right, g.maxOf { it.bottom })
            seenNum = true; i = e
        }
        return out
    }

    /** Split glued words: „+58“ → „+“,„58“; „(<50“ → „(“,„<“,„50“; „50)“ → „50“,„)“; „)µg/g“ → „)“,„µg/g“. Parentheses in names („(EIA)“) stay whole. */
    fun split(w0: OcrWord): List<OcrWord> {
        // Table rules read as „|“ at the word edge (e.g. „<=5.0|“) are not part of the word
        val w = if (w0.text.length > 1 && (w0.text.startsWith("|") || w0.text.endsWith("|")) && w0.text.trim('|').isNotEmpty()) w0.copy(text = w0.text.trim('|')) else w0
        val s = w.text.trim()
        if (s.isEmpty()) return emptyList()
        if (Regex("""^\(.*\p{L}.*\)$""").matches(s)) return listOf(w)
        val cw = (w.right - w.left) / s.length
        fun part(a: Int, b: Int) = OcrWord(s.substring(a, b), w.left + a * cw, w.top, w.left + b * cw, w.bottom)
        Regex("""^([+])(\d[\d.,]*)$""").find(s)?.let { return listOf(part(0, 1), part(1, s.length)) }
        val out = ArrayList<OcrWord>()
        var a = 0; var b = s.length
        while (a < b && s[a] == '(') { out += part(a, a + 1); a++ }
        val tail = ArrayList<OcrWord>()
        while (b > a && s[b - 1] == ')') { tail.add(0, part(b - 1, b)); b-- }
        if (a < b) {
            val core = s.substring(a, b)
            // Range in one word („1.800-6.200“, „0.70-1.20|“), trailing dash („1.800-“)
            // Range with attached unit („13.5-16.9g“) → range + unit
            Regex("""^(\d[\d.,]*)([-–−])(\d[\d.,]*)(\p{L}[\p{L}/%µ]*)$""").find(core)?.let { m ->
                val l1 = m.groupValues[1].length; val l2 = l1 + 1; val l3 = l2 + m.groupValues[3].length
                return out + listOf(part(a, a + l1), part(a + l1, a + l2), part(a + l2, a + l3), part(a + l3, b)) + tail
            }
            // Range without a dash, two decimal numbers fused („32.435.0“ = 32.4 - 35.0, „3.54.6“ = 3.5 - 4.6)
            Regex("""^(\d+[.,]\d)(\d+[.,]\d+)$""").find(core)?.takeUnless { NUM.matches(core) || FULL_DATE.matches(core) }?.let { m ->
                val x = m.groupValues[1].replace(',', '.').toDoubleOrNull(); val y = m.groupValues[2].replace(',', '.').toDoubleOrNull()
                if (x != null && y != null && x < y) {
                    val l1 = m.groupValues[1].length
                    val dash = OcrWord("-", w.left + (a + l1) * cw, w.top, w.left + (a + l1) * cw, w.bottom)
                    return out + listOf(part(a, a + l1), dash, part(a + l1, b)) + tail
                }
            }
            Regex("""^(\d[\d.,]*)([-–−])(\d[\d.,]*)\|?$""").find(core)?.let { m ->
                val l1 = m.groupValues[1].length; val l2 = l1 + 1
                return out + listOf(part(a, a + l1), part(a + l1, a + l2), part(a + l2, a + l2 + m.groupValues[3].length)) + tail
            }
            Regex("""^(\d[\d.,]*)([-–−])$""").find(core)?.let { m ->
                val l1 = m.groupValues[1].length
                return out + listOf(part(a, a + l1), part(a + l1, b)) + tail
            }
            // End of range fused with parenthesis and unit („6.5)%“, „52)U/l“)
            Regex("""^(\d[\d.,]*)\)(\D\S*)$""").find(core)?.let { mm ->
                val l1 = mm.groupValues[1].length
                return out + listOf(part(a, a + l1), part(a + l1, a + l1 + 1), part(a + l1 + 1, b)) + tail
            }
            val m = Regex("""^([<>≤≥]=?)(\d.*)$""").find(core)
            if (m != null && !NUM.matches(core)) { out += part(a, a + m.groupValues[1].length); out += part(a + m.groupValues[1].length, b) }
            else if (core.startsWith(")") && core.length > 1) { out += part(a, a + 1); out += part(a + 1, b) }
            else out += part(a, b)
        }
        return out + tail
    }
}
