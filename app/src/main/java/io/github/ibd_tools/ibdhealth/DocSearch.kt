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

    /** Hyphens at the end of a line, including the soft and the typographic ones of PDF files. */
    private const val HYPHENS = "-\u00AD\u2010\u2011"
    /** If a word is divided at the end of a line at [i]: the position where it goes on. */
    private fun joined(s: String, i: Int): Int? =
        (i + 2).takeIf { s[i] in HYPHENS && i > 0 && s[i - 1].isLetter() && it < s.length && s[i + 1] == '\n' && s[it].isLowerCase() }

    /** Joins words divided at the end of a line. */
    fun join(s: String): String {
        val out = StringBuilder(s.length); var i = 0
        while (i < s.length) { val next = joined(s, i); if (next != null) i = next else { if (s[i] != '\u00AD') out.append(s[i]); i++ } }
        return out.toString()
    }

    /** [text] as it is searched: folded, “ß” as “ss”, divided words joined. [at] = position of each character in the original. */
    private class Indexed(val text: String, val at: IntArray)
    private fun indexed(s: String): Indexed {
        val f = fold(s); val out = StringBuilder(s.length); var at = IntArray(s.length + 16); var i = 0
        fun add(c: Char) { if (out.length == at.size) at = at.copyOf(at.size * 2); at[out.length] = i; out.append(c) }
        while (i < s.length) {
            joined(s, i)?.let { i = it }
            if (f[i] == 'ß') { add('s'); add('s') } else if (f[i] != '\u00AD') add(f[i])
            i++
        }
        return Indexed(out.toString(), at)
    }
    fun index(s: String): String = indexed(s).text
    fun words(query: String): List<String> = index(query).split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** All words must occur somewhere in the text or in [head] (both as [index] gives them). */
    fun matches(indexed: String, words: List<String>, head: String = "") = words.all { it in head || it in indexed }

    /** The surroundings of the first match in one line, or null if no word occurs in [text]. */
    fun snippet(text: String, words: List<String>, before: Int = 40, after: Int = 90): String? {
        val x = indexed(text); val at = words.map { x.text.indexOf(it) }.filter { it >= 0 }.minOrNull()?.let { x.at[it] } ?: return null
        var a = maxOf(0, at - before); var b = minOf(text.length, at + after)
        while (a in 1 until at && !text[a - 1].isWhitespace()) a++      // whole words only
        while (b < text.length && b > at + 1 && !text[b].isWhitespace()) b--
        return (if (a > 0) "… " else "") + join(text.substring(a, b)).trim().replace(Regex("\\s+"), " ") + (if (b < text.length) " …" else "")
    }
}

/** Date and category found in the text of a report. Only proposals: printed, birth and examination dates are easily mixed up. Pure. */
object DocSuggest {
    data class Found(val dates: List<LocalDate>, val category: DocCategory?) { val empty get() = dates.isEmpty() && category == null }
    private const val MAX_DATES = 3
    private const val HEADING_LINES = 12
    private const val TITLE_CHARS = 40

    private val NUMERIC = Regex("""(?<![\d.])(\d{1,2})\.\s?(\d{1,2})\.\s?(\d{4}|\d{2})(?!\d)""")
    private val ISO = Regex("""(?<!\d)(\d{4})-(\d{2})-(\d{2})(?!\d)""")
    private val SLASH = Regex("""(?<![\d/])(\d{1,2})/(\d{1,2})/(\d{4})(?![\d/])""")
    private val DAY_FIRST = Regex("""(?<!\d)(\d{1,2})(?:st|nd|rd|th|\.)?\s?(\p{L}{3,9})\.?,?\s(\d{4})(?!\d)""")
    private val MONTH_FIRST = Regex("""(\p{L}{3,9})\.?\s(\d{1,2})(?:st|nd|rd|th)?,?\s(\d{4})(?!\d)""")
    private val MONTHS = listOf(listOf("januar", "january"), listOf("februar", "february"), listOf("marz", "mrz", "march"), listOf("april"), listOf("mai", "may"), listOf("juni", "june"),
        listOf("juli", "july"), listOf("august"), listOf("september"), listOf("oktober", "october"), listOf("november"), listOf("dezember", "december"))

    private const val BORN = """\bgeb\b|geburts|geboren|\bborn\b|birth|\bdob\b|\bd\.\s?o\.\s?b\b"""
    private val BIRTH = Regex("""($BORN)[^\d]*$|\*\s*$""")
    /** A label at the end of a line whose date stands at the start of the next one. */
    private val LABEL = Regex("""(:|($BORN)[^\d\p{L}]*)\s*$""")
    private val PRINTED = Regex("""(druck|\bprint)[^\d]*$""")
    /** Another, earlier examination. */
    private val EARLIER = Regex("""(vorbefund|voruntersuch|vergl|\bprior\b|\bprevious|\bcompar)[^\d]*$""")
    private val EXAMINED = Regex("""(untersuch|durchgef|eingriff|entnahme|\bvom\b|\bam\b|datum|examin|performed|\breported\b|\bdate\b)[^\d]*$""")

    private val KEYWORDS = mapOf(
        DocCategory.ENDOSCOPY to Regex("""koloskop|gastroskop|endoskop|sigmoidoskop|rektoskop|duodenoskop|\bogd\b|\begd\b|colonoscop|gastroscop|endoscop|sigmoidoscop"""),
        DocCategory.HISTOLOGY to Regex("histolog|patholog|mikroskopi|microscopi"),
        DocCategory.ULTRASOUND to Regex("""sonogra[fp]|darmsono|\bius\b|ultraschall|ultrasound"""),
        DocCategory.MRI to Regex("""\bmrt\b|\bmri\b|\bmre\b|\bmr[- ]?(?:sellink|enterogra)|magnetresonanz|kernspin|magnetic resonance"""),
        DocCategory.DOCTOR to Regex("arztbrief|entlassungsbrief|entlassbrief|entlassungsbericht|epikrise|ambulanzbericht|discharge (?:summary|letter)|(?:clinic|consultation) letter"),
    )

    internal fun month(name: String): Int? = DocSearch.fold(name).let { n -> MONTHS.indexOfFirst { l -> l.any { it.startsWith(n) } } }.takeIf { it >= 0 }?.plus(1)

    /** [text] with one printed line per line. [born]: date of birth from the profile, if entered; it and anything before it is never proposed. */
    fun find(text: String, today: LocalDate, born: LocalDate? = null): Found {
        val score = LinkedHashMap<LocalDate, Int>(); val birth = HashSet<LocalDate>()
        fun date(y: String, m: Int?, d: String): LocalDate? {
            val year = y.toInt().let { if (y.length == 2) (if (2000 + it <= today.year) 2000 + it else 1900 + it) else it }
            return try { LocalDate.of(year, m ?: return null, d.toInt()) } catch (_: java.time.DateTimeException) { null }
        }
        // Day or month first is known only if one of them is no month or both are the same; anything else is not guessed
        fun slash(a: Int, b: Int, y: String) = if (b > 12) date(y, a, "$b") else if (a > 12 || a == b) date(y, b, "$a") else null
        var above = ""
        for (line in text.lineSequence()) {
            val hits = NUMERIC.findAll(line).map { it.range.first to date(it.groupValues[3], it.groupValues[2].toInt(), it.groupValues[1]) } +
                ISO.findAll(line).map { it.range.first to date(it.groupValues[1], it.groupValues[2].toInt(), it.groupValues[3]) } +
                SLASH.findAll(line).map { it.range.first to slash(it.groupValues[1].toInt(), it.groupValues[2].toInt(), it.groupValues[3]) } +
                DAY_FIRST.findAll(line).map { it.range.first to date(it.groupValues[3], month(it.groupValues[2]), it.groupValues[1]) } +
                MONTH_FIRST.findAll(line).map { it.range.first to date(it.groupValues[3], month(it.groupValues[1]), it.groupValues[2]) }
            for ((at, d) in hits.sortedBy { it.first }) {
                if (d == null || d.isAfter(today) || d.year < 1950 || born != null && !d.isAfter(born)) continue
                val start = line.substring(0, at)
                val before = DocSearch.fold((if (start.isBlank() && LABEL.containsMatchIn(DocSearch.fold(above))) "$above " else start).takeLast(40))
                if (BIRTH.containsMatchIn(before)) { birth += d; continue }
                score[d] = maxOf(score[d] ?: 0, if (PRINTED.containsMatchIn(before)) 0 else if (EARLIER.containsMatchIn(before)) 1 else if (EXAMINED.containsMatchIn(before)) 3 else 2)
            }
            if (line.isNotBlank()) above = line
        }
        val dates = score.filterKeys { it !in birth }.entries.sortedByDescending { it.value }.take(MAX_DATES).map { it.key }
        // A letter names itself in a short line at the top, however many examinations it mentions
        val titles = text.lineSequence().take(HEADING_LINES).filter { it.length <= TITLE_CHARS }.map(DocSearch::fold)
        if (titles.any { l -> KEYWORDS.filterValues { it.containsMatchIn(l) }.keys.singleOrNull() == DocCategory.DOCTOR }) return Found(dates, DocCategory.DOCTOR)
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
        return DocSearch.join(rows.joinToString("\n") { r -> r.sortedBy { it.left }.joinToString(" ") { it.text } })
    }
}
