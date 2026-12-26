package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/** Column model for reports of other labs: start of the result, unit and reference column (only those present) and text height of the header row. */
data class GenericCols(val xV: Float, val xU: Float?, val xR: Float?, val hh: Float)

/**
 * General table detection for labs without that standard header row (Ergebnis/Referenzbereich/Einheit/Material).
 * The header row may use other names (Ergebnis, Resultat, Wert, Laborwert · Einheit, Dimension ·
 * Referenzbereich, Normalwert, Richtgrenze, Richtwert, Normbereich) and span two lines. The column order
 * follows from the x positions of the header words. Words left of the first column form the name. A line without
 * a name that contains only a reference completes the line above (reference on the following line). Pages without
 * a header row take over the model of the previous page of the same document, but only if a model was found there.
 * Rows need a plausible value and a unit or reference, otherwise they are discarded (no running text).
 */
object GenericParser {
    private val VAL = setOf("ergebnis", "resultat", "wert", "laborwert", "messwert", "befund", "result", "results")
    private val UNIT = setOf("einheit", "dimension", "einh", "unit", "units")
    private val REF = setOf("referenzbereich", "referenz", "referenzwert", "referenzwerte", "normalwert", "normalwerte", "normbereich",
        "richtgrenze", "richtwert", "richtwerte", "sollwert", "zielbereich", "reference", "interval", "range")

    private fun key(w: OcrWord) = w.text.lowercase().filter { it in 'a'..'z' || it in "äöüß" }

    fun findModel(ws: List<OcrWord>): Pair<GenericCols, Float>? {
        for (v in ws.filter { key(it) in VAL }.sortedBy { it.top }) {
            val near = ws.filter { abs(it.cy - v.cy) < 3.2f * v.h && it.cx != v.cx }
            val r = near.filter { key(it) in REF }.minWithOrNull(compareBy({ abs(it.cy - v.cy) > 0.5f * v.h }, { it.left }))
            val u = near.filter { key(it) in UNIT }.minByOrNull { abs(it.cy - v.cy) }
            if (r == null && u == null) continue
            val hdr = listOfNotNull(v, r, u)
            val bodyFrom = hdr.maxOf { it.cy } + 0.6f * v.h
            return GenericCols(v.left, u?.left, r?.left, v.h) to bodyFrom
        }
        return null
    }

    private val NUMVAL = Regex("""^[<>≤≥]=?\s*\d[\d.,]*$|^\d[\d.,]*$|^[+-]$""")
    private val QUALV = Regex("""^(neg\w*|pos\w*|nicht\s+\w+|not\s+detected|detected|(?:non[ -]?)?reactive|normal|reaktiv|grenzwertig|unauff\w*|\+{1,4}|1\s*:\s*\d+)$""", RegexOption.IGNORE_CASE)
    /** Stricter than BefundParser.plausibleValue: only a number (possibly with < >), titre or short qualitative result; no dates or sentences. */
    internal fun valueOk(v: String): Boolean {
        val t = v.trim()
        if (Regex("""\d+\.\d+\.\d+""").containsMatchIn(t)) return false
        return NUMVAL.matches(t) || QUALV.matches(t)
    }

    private val FLAG = setOf("+", "-", "−", "–", "H", "L", "↑", "↓", "*", "High", "HIGH", "Low", "LOW")

    fun parse(all: List<OcrWord>, seite: Int, inherited: GenericCols?): Triple<List<BefundRow>, GenericCols?, String> {
        val found = findModel(all)
        val cols = found?.first ?: inherited ?: return Triple(emptyList(), null, "Seite $seite: keine Kopfzeile erkannt")
        val bodyFrom = found?.second ?: Float.NEGATIVE_INFINITY
        val body = all.filter { it.cy > bodyFrom && it.text.isNotBlank() }.sortedBy { it.cy }
        val mh = body.map { it.h }.sorted().let { if (it.isEmpty()) cols.hh else it[it.size / 2] }
        class Line(val cy: Float, val w: List<OcrWord>)
        val lines = Layout.lines(body, 0.6f, mh).map { l -> Line(l.map { it.cy }.average().toFloat(), l) }
        val tol = 2.5f * cols.hh
        val xU = cols.xU; val xR = cols.xR
        val out = ArrayList<BefundRow>()
        var last: Int = -1; var lastCy = 0f
        for (ln in lines) {
            val ws = ln.w.sortedBy { it.left }
            val name = ArrayList<String>(); val value = ArrayList<String>(); val unit = ArrayList<String>(); val ref = ArrayList<String>()
            var flag = ""
            for (w in ws) {
                val l = w.left
                // determine the column by the largest column start ≤ l + tol
                val starts = listOfNotNull("v" to cols.xV, xU?.let { "u" to it }, xR?.let { "r" to it }).sortedBy { it.second }
                val c = starts.lastOrNull { l >= it.second - tol }?.first
                when (c) {
                    null -> name += w.text
                    "v" -> if (w.text in FLAG) flag = when (w.text) { "+", "H", "High", "HIGH", "↑" -> "+"; "*" -> flag; else -> "-" } else value += w.text
                    "u" -> unit += w.text
                    else -> ref += w.text
                }
            }
            var nm = name.joinToString(" ").trim().trimStart('|', '!', ' ', '.', ',', ':', ';')
            nm = nm.replace(Regex("""^\d{3,5}[A-Z]\d?\s+"""), "")          // billing code before the name („3595H1 GPT“)
            var v = value.joinToString(" ").trim().replace(Regex("""^[A-Za-z|!]\s+(?=[<>]?\d)"""), "")   // single letter before the number
            var u = unit.joinToString(" ").trim()
            // unit attached to the value (no separate column, or unit directly follows it)
            Regex("""^([<>≤≥]=?\s*\d[\d.,]*)\s+(\S.*)$""").find(v)?.let { m ->
                if (m.groupValues[2].any { it.isLetter() } && m.groupValues[2].split(' ').size <= 3) { v = m.groupValues[1]; if (u.isEmpty()) u = m.groupValues[2] }
            }
            Regex("""^(\d[\d.,]*)\s+(\S.*)$""").find(v)?.let { m ->
                if (m.groupValues[2].any { it.isLetter() } && m.groupValues[2].split(' ').size <= 3) { v = m.groupValues[1]; if (u.isEmpty()) u = m.groupValues[2] }
            }
            if (u.matches(Regex("""\d+\w*""")) || u.matches(Regex("""\d{3,5}[A-Z]\d?"""))) u = ""   // digit column, not a unit
            val refRaw = ref.joinToString(" ").replace('|', ' ').replace("(", " ").replace(")", " ").replace(Regex("""\s*[–—−]\s*"""), " - ").replace(Regex("""\s+"""), " ").trim()
            if (nm.isEmpty() && v.isEmpty() && refRaw.isNotEmpty() && last >= 0 && out[last].referenz.isEmpty() && ln.cy - lastCy < 2.6f * mh) {
                val (rr, _) = BefundParser.fixRef(refRaw)
                if (rr.any { it.isDigit() }) out[last] = out[last].copy(referenz = rr)
                continue
            }
            if (v.isEmpty() || nm.count { it.isLetter() } < 3 || nm.lowercase().startsWith("vorwert")) continue
            if (!valueOk(v)) continue
            val (rr, unitRest) = BefundParser.fixRef(refRaw)
            val unitText = u.ifEmpty { unitRest }
            if (unitText.isEmpty() && rr.isEmpty()) continue
            val wert = BefundParser.normValue(v)
            out += BefundRow(seite, nm, wert, flag, rr, unitText, if (wert != v) v else "")
            last = out.size - 1; lastCy = ln.cy
        }
        return Triple(out, cols, "")
    }
}
