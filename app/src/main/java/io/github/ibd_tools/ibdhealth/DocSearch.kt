package io.github.ibd_tools.ibdhealth

import java.text.Normalizer
import java.time.LocalDate

/** Search in the recognised text of stored reports. Pure. */
object DocSearch {
    /** Lower case without accents, same length as [s], so that positions stay valid. */
    fun fold(s: String): String {
        val out = CharArray(s.length)
        for (i in s.indices) { val c = s[i].lowercaseChar(); out[i] = if (c.code < 128 || !c.isLetter()) c else Normalizer.normalize(c.toString(), Normalizer.Form.NFD)[0] }
        return String(out)
    }
    fun words(query: String): List<String> = fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** All words must occur somewhere in the (folded) text. */
    fun matches(folded: String, words: List<String>) = words.all { it in folded }

    /** The surroundings of the first match in one line, or null if no word occurs in [text]. */
    fun snippet(text: String, words: List<String>, before: Int = 40, after: Int = 90): String? {
        val f = fold(text); val at = words.map { f.indexOf(it) }.filter { it >= 0 }.minOrNull() ?: return null
        var a = maxOf(0, at - before); var b = minOf(text.length, at + after)
        while (a in 1 until at && !text[a - 1].isWhitespace()) a++      // whole words only
        while (b < text.length && b > at + 1 && !text[b].isWhitespace()) b--
        return (if (a > 0) "… " else "") + text.substring(a, b).trim().replace(Regex("\\s+"), " ") + (if (b < text.length) " …" else "")
    }
}

/** Date and category found in the text of a report. Only proposals: printed, birth and examination dates are easily mixed up. Pure. */
object DocSuggest {
    data class Found(val dates: List<LocalDate>, val category: DocCategory?) { val empty get() = dates.isEmpty() && category == null }
    private const val MAX_DATES = 3
    private const val HEADING_LINES = 12

    private val NUMERIC = Regex("""(?<![\d.])(\d{1,2})\.\s?(\d{1,2})\.\s?(\d{4}|\d{2})(?!\d)""")
    private val ISO = Regex("""(?<!\d)(\d{4})-(\d{2})-(\d{2})(?!\d)""")
    private val DAY_FIRST = Regex("""(?<!\d)(\d{1,2})\.?\s?(\p{L}{3,9})\.?\s(\d{4})(?!\d)""")
    private val MONTH_FIRST = Regex("""(\p{L}{3,9})\.?\s(\d{1,2}),?\s(\d{4})(?!\d)""")
    private val MONTHS = listOf(listOf("januar", "january"), listOf("februar", "february"), listOf("marz", "mrz", "march"), listOf("april"), listOf("mai", "may"), listOf("juni", "june"),
        listOf("juli", "july"), listOf("august"), listOf("september"), listOf("oktober", "october"), listOf("november"), listOf("dezember", "december"))

    private val BIRTH = Regex("""(\bgeb\b|geburts|geboren|\bborn\b|birth|\bdob\b)[^\d]*$|\*\s*$""")
    private val PRINTED = Regex("""(druck|printed)[^\d]*$""")
    private val EXAMINED = Regex("""(untersuch|durchgef|eingriff|entnahme|\bvom\b|\bam\b|datum|examin|performed|\bdate\b)[^\d]*$""")

    private val KEYWORDS = mapOf(
        DocCategory.ENDOSCOPY to Regex("koloskop|gastroskop|endoskop|sigmoidoskop|rektoskop|colonoscop|gastroscop|endoscop|sigmoidoscop"),
        DocCategory.HISTOLOGY to Regex("histolog|patholog|mikroskopi|microscopi"),
        DocCategory.ULTRASOUND to Regex("sonogra[fp]|ultraschall|ultrasound"),
        DocCategory.MRI to Regex("""\bmrt\b|\bmri\b|magnetresonanz|kernspin|magnetic resonance"""),
        DocCategory.DOCTOR to Regex("arztbrief|entlassungsbrief|entlassbrief|entlassungsbericht|epikrise|discharge (?:summary|letter)"),
    )

    private fun month(name: String): Int? = DocSearch.fold(name).let { n -> MONTHS.indexOfFirst { l -> l.any { it.startsWith(n) } } }.takeIf { it >= 0 }?.plus(1)

    /** [text] with one printed line per line. */
    fun find(text: String, today: LocalDate): Found {
        val score = LinkedHashMap<LocalDate, Int>(); val birth = HashSet<LocalDate>()
        fun date(y: String, m: Int?, d: String): LocalDate? {
            val year = y.toInt().let { if (y.length == 2) (if (2000 + it <= today.year) 2000 + it else 1900 + it) else it }
            return try { LocalDate.of(year, m ?: return null, d.toInt()) } catch (_: java.time.DateTimeException) { null }
        }
        for (line in text.lineSequence()) {
            val hits = NUMERIC.findAll(line).map { it.range.first to date(it.groupValues[3], it.groupValues[2].toInt(), it.groupValues[1]) } +
                ISO.findAll(line).map { it.range.first to date(it.groupValues[1], it.groupValues[2].toInt(), it.groupValues[3]) } +
                DAY_FIRST.findAll(line).map { it.range.first to date(it.groupValues[3], month(it.groupValues[2]), it.groupValues[1]) } +
                MONTH_FIRST.findAll(line).map { it.range.first to date(it.groupValues[3], month(it.groupValues[1]), it.groupValues[2]) }
            for ((at, d) in hits.sortedBy { it.first }) {
                if (d == null || d.isAfter(today) || d.year < 1950) continue
                val before = DocSearch.fold(line.substring(maxOf(0, at - 40), at))
                if (BIRTH.containsMatchIn(before)) { birth += d; continue }
                score[d] = maxOf(score[d] ?: 0, if (PRINTED.containsMatchIn(before)) 0 else if (EXAMINED.containsMatchIn(before)) 2 else 1)
            }
        }
        val dates = score.filterKeys { it !in birth }.entries.sortedByDescending { it.value }.take(MAX_DATES).map { it.key }
        // A word in the heading counts more: letters mention all kinds of examinations further down
        val points = KEYWORDS.mapValues { (_, r) -> text.lineSequence().withIndex().sumOf { (i, l) -> if (r.containsMatchIn(DocSearch.fold(l))) if (i < HEADING_LINES) 3 else 1 else 0 } }
        val best = points.entries.sortedByDescending { it.value }
        return Found(dates, best[0].key.takeIf { best[0].value > best[1].value })
    }

    /** Words with positions as printed lines, from top to bottom. */
    fun lines(words: List<OcrWord>): String {
        val rows = ArrayList<MutableList<OcrWord>>()
        for (w in words.sortedBy { it.cy }) {
            val r = rows.lastOrNull(); val l = r?.last()
            if (l != null && w.cy - r.map { it.cy }.average() < 0.5f * maxOf(w.h, l.h)) r += w else rows += mutableListOf(w)
        }
        return rows.joinToString("\n") { r -> r.sortedBy { it.left }.joinToString(" ") { it.text } }
            .replace(Regex("""(\p{L})-\n(\p{Ll})"""), "$1$2")   // words divided at the end of a line
    }
}
