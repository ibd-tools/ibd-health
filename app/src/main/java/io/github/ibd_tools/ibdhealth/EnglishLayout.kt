package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Peculiarities of printed English-language reports, removed from the words of a page before any parser sees them.
 * Without an English table header a page stays as it is, so German reports are not affected.
 */
object EnglishLayout {
    private val RESULT = setOf("result", "results", "current")
    private val LAB_NUMBER = Regex("""^[0°]\d$""")
    private val GLUED_LAB_NUMBER = Regex("""^(.*[A-Za-z)])[0°]\d$""")
    private val OCR_TEN = Regex("""^([xX×])[lI]0(?=[Ee^*]\d)""")

    private fun key(w: OcrWord) = w.text.lowercase().filter { it in 'a'..'z' }
    private fun sameLine(a: OcrWord, b: OcrWord) = abs(a.cy - b.cy) < 0.6f * maxOf(a.h, b.h)

    /** Left edge of the result column and, if there is one, of a last column “Lab”: “Test … Result … Reference Interval [Lab]”. */
    private fun header(ws: List<OcrWord>): Pair<Float, Float?>? {
        for (r in ws.filter { key(it) in RESULT }) {
            val line = ws.filter { sameLine(it, r) }
            if (line.none { key(it) in setOf("test", "tests") && it.left < r.left }) continue
            val interval = line.firstOrNull { key(it) == "interval" && it.left > r.left } ?: continue
            return r.left to line.firstOrNull { key(it) == "lab" && it.left > interval.right }?.left
        }
        return null
    }

    fun clean(ws: List<OcrWord>): List<OcrWord> {
        val (result, lab) = header(ws) ?: return ws
        val out = ArrayList<OcrWord>(ws.size); var i = 0
        while (i < ws.size) {
            val w = ws[i]; val next = ws.getOrNull(i + 1)
            // “Not Estab.” in place of a range
            if (w.text == "Not" && next != null && next.text.startsWith("Estab") && sameLine(w, next)) { i += 2; continue }
            i++
            if (w.text.startsWith("NotEstab")) continue
            // Number of the performing laboratory: raised behind the test name (“Hemoglobin 02”) or in a column of its own
            val inName = w.right <= result; val inLab = lab != null && w.left >= lab - w.h
            if ((inName || inLab) && LAB_NUMBER.matches(w.text)) continue
            val glued = if (inName) GLUED_LAB_NUMBER.matchEntire(w.text)?.groupValues?.get(1) else null
            out += when {
                glued != null -> w.copy(text = glued, right = w.left + (w.right - w.left) * glued.length / w.text.length)
                w.text == "o/o" -> w.copy(text = "%")
                OCR_TEN.containsMatchIn(w.text) -> w.copy(text = w.text.take(1) + "10" + w.text.drop(3))
                else -> w
            }
        }
        return out
    }

    /** Lines that explain a result (“Deficiency: <20 ng/mL”) look like a row, but are never the name of a test. */
    private val EXPLANATION = setOf("deficiency", "deficient", "insufficiency", "insufficient", "sufficiency", "sufficient", "optimal", "desirable",
        "borderline high", "very high", "prediabetes", "diabetes", "reduced risk", "increased risk", "low risk", "moderate risk", "high risk")
    fun isExplanation(name: String): Boolean = name.trim().trimEnd(':').lowercase() in EXPLANATION
}
