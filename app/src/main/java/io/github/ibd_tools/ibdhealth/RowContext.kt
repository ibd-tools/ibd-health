package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Adds what the parsers drop but the words on the page still show: the specimen (column or section heading) and how sure the
 * text recognition was about the value. A row that cannot be located unambiguously stays as it is.
 */
object RowContext {
    /** Below this recognition score the value has to be confirmed. Provisional, not yet tuned on photos. */
    const val MIN_CONFIDENCE = 0.8f
    private const val DAY_DE = """24[\s-]*(?:h|std\.?|stunden)"""
    private val HEADING_URINE = Regex("""^(?:(?:spontan|sammel|$DAY_DE[\s-]*)?urin(?:status|sediment|analyse|untersuchung(?:en)?|chemie)?(?:\s*\(?$DAY_DE\)?)?|(?:untersuchungen|bestimmungen) (?:im|aus) (?:\w+)?urin|urinalysis.{0,20}|(?:random |spot |24[\s-]*(?:hours?|hrs?|h)[\s-]*)?urine(?: (?:chemistry|analysis|microscopy|tests?|dipstick))?)$""")
    private val HEADING_CSF = Regex("""^liquor(?:diagnostik|status|untersuchung(?:en)?)?$|^(?:csf|cerebrospinal fluid)(?: analysis)?$""")
    private val URINE = setOf("ur", "urin", "spontanurin", "sammelurin", "24h-urin", "(u)", "urine")
    private val STOOL = setOf("stuhl", "stool", "faeces", "feces")
    private val CSF = setOf("lq", "liquor")

    private fun specimen(w: String): String? {
        val t = w.trim(',', '.', ':').lowercase(); val bare = t.trim('(', ')')
        return when {
            w == "UR" || (bare in URINE && bare != "ur") || t == "(u)" -> "Urin"
            bare in STOOL -> "Stuhl"
            w == "LQ" || bare == "liquor" || w == "CSF" -> "Liquor"
            else -> null
        }
    }

    /** Column headings below a section heading do not end the section. */
    private val COLUMNS = setOf("parameter", "untersuchung", "analyse", "bezeichnung", "test", "component", "ergebnis", "resultat", "wert", "messwert", "einheit", "referenz", "referenzbereich", "normbereich",
        "normalbereich", "referenzwerte", "vorwert", "datum", "material", "methode", "result", "results", "value", "unit", "units", "reference", "normal", "standard", "range", "interval", "flag")

    private fun heading(line: List<RawWord>): String? {
        val t = line.sortedBy { it.left }.joinToString(" ") { it.text }.trim(' ', ':', '.').lowercase()
        return if (HEADING_URINE.matches(t)) "Urin" else if (HEADING_CSF.matches(t)) "Liquor" else null
    }

    private fun lines(words: List<RawWord>): List<List<RawWord>> {
        val out = ArrayList<MutableList<RawWord>>()
        for (w in words.sortedBy { (it.top + it.bottom) / 2 }) {
            val cy = (w.top + w.bottom) / 2; val h = w.bottom - w.top
            val l = out.lastOrNull()?.takeIf { cur -> abs(cur.map { (it.top + it.bottom) / 2 }.average() - cy) < 0.6 * h }
            if (l != null) l += w else out += mutableListOf(w)
        }
        return out
    }

    fun annotate(rows: List<BefundRow>, page: RawPage, digital: Boolean): List<BefundRow> {
        if (page.words.isEmpty()) return rows.map { it.copy(digital = digital) }
        val lines = lines(page.words)
        // Section above each line: a line of words without any digit (except “24h-Urin”) is a heading and ends the previous section
        var section = ""
        val sections = lines.map { l ->
            val head = heading(l)
            if (head != null) section = head
            else if (l.none { w -> w.text.any(Char::isDigit) } && l.size <= 5 && l.sumOf { w -> w.text.count(Char::isLetter) } >= 4 &&
                !l.all { w -> w.text.filter(Char::isLetter).lowercase().let { it.isEmpty() || it in COLUMNS } }) section = ""
            section
        }
        return rows.map { r0 ->
            val r = r0.copy(digital = digital)
            val raw = r.gelesen.ifEmpty { r.wert }.let { if (RowCheck.isSpaced(it)) it.substringBefore(' ') else it }   // “1 250” is two words on the page
            val first = r.name.split(' ').first()
            val hits = lines.indices.mapNotNull { i ->
                val l = lines[i]; val n = l.firstOrNull { it.text.startsWith(first) } ?: return@mapNotNull null
                l.firstOrNull { it.left > n.left && it !== n && (it.text == raw || BefundParser.normValue(it.text) == r.wert) }?.let { i to it }
            }
            val (i, value) = hits.singleOrNull() ?: return@map r
            val mat = lines[i].filter { it.left > value.left }.firstNotNullOfOrNull { specimen(it.text) } ?: specimen(lines[i].minBy { it.left }.text).takeIf { r.name.startsWith("Urin", ignoreCase = true) } ?: sections[i]
            val out = if (mat.isEmpty()) r else r.copy(material = mat)
            if (digital || value.confidence <= 0f || value.confidence >= MIN_CONFIDENCE) out
            else out.copy(uneinig = listOf(out.uneinig, ParserText.of(ParserText.Msg.LOW_CONFIDENCE, (value.confidence * 100).toInt())).filter { it.isNotEmpty() }.joinToString("; "))
        }
    }
}
