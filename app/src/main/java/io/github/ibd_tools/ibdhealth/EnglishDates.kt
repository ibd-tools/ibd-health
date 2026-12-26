package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import java.util.Locale

/** Date notations of English-language reports, rewritten to DD.MM.YYYY. Where day and month could be swapped, nothing is guessed. */
object EnglishDates {
    /** Text of a word that is a date, but may be read as DD/MM or MM/DD. */
    const val AMBIGUOUS = "??/??/????"
    private const val MONTHS = "jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec"
    private val SLASH = Regex("""^(\d{1,2})/(\d{1,2})/(\d{4}|\d{2})$""")
    private val ISO = Regex("""^(\d{4})-(\d{2})-(\d{2})(?:T.*)?$""")
    private val DAY_FIRST = Regex("""^(\d{1,2})(?:st|nd|rd|th)?[ -]($MONTHS)[a-z]*\.?,?[ -](\d{4})$""", RegexOption.IGNORE_CASE)
    private val MONTH_FIRST = Regex("""^($MONTHS)[a-z]*\.?[ -](\d{1,2})(?:st|nd|rd|th)?,?[ -](\d{4})$""", RegexOption.IGNORE_CASE)

    private fun text(y: Int, m: Int, d: Int): String? =
        runCatching { LocalDate.of(y, m, d) }.getOrNull()?.let { "%02d.%02d.%04d".format(Locale.ROOT, it.dayOfMonth, it.monthValue, it.year) }
    private fun month(s: String) = MONTHS.split('|').indexOf(s.lowercase(Locale.ROOT)) + 1

    /** DD.MM.YYYY, [AMBIGUOUS], or null if [s] is not such a date. */
    fun parse(s: String): String? {
        val t = s.trim().trim(',', ';', ')', '(', ':')
        SLASH.matchEntire(t)?.destructured?.let { (a, b, y0) ->
            val y = if (y0.length == 2) 2000 + y0.toInt() else y0.toInt()
            val dayFirst = text(y, b.toInt(), a.toInt()); val monthFirst = text(y, a.toInt(), b.toInt())
            return if (dayFirst != null && monthFirst != null && dayFirst != monthFirst) AMBIGUOUS else dayFirst ?: monthFirst
        }
        ISO.matchEntire(t)?.destructured?.let { (y, m, d) -> return text(y.toInt(), m.toInt(), d.toInt()) }
        DAY_FIRST.matchEntire(t)?.destructured?.let { (d, m, y) -> return text(y.toInt(), month(m), d.toInt()) }
        MONTH_FIRST.matchEntire(t)?.destructured?.let { (m, d, y) -> return text(y.toInt(), month(m), d.toInt()) }
        return null
    }

    /** Replaces such dates in the words of a page; a date written as three words (“14 Mar 2026”) becomes one word. */
    fun rewrite(ws: List<OcrWord>): List<OcrWord> {
        val out = ArrayList<OcrWord>(); var i = 0
        while (i < ws.size) {
            val three = ws.subList(i, minOf(i + 3, ws.size)).takeIf { l -> l.size == 3 && l.all { kotlin.math.abs(it.cy - l[0].cy) < l[0].h * 0.6f } }
            val joined = three?.joinToString(" ") { it.text }?.takeIf { s -> s.any(Char::isLetter) }?.let(::parse)
            if (three != null && joined != null) {
                out += OcrWord(joined, three[0].left, three.minOf { it.top }, three[2].right, three.maxOf { it.bottom }); i += 3
            } else { out += parse(ws[i].text)?.let { ws[i].copy(text = it) } ?: ws[i]; i++ }
        }
        return out
    }
}
