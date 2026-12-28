package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Reports with one column per date instead of a result column (“Parameter | Einheit | Referenz | 08.11.2026 | 12.08.2026”). The other parsers
 * take the first number behind the name, which is a reference limit there. Read is only the newest column; the older ones are on the earlier
 * reports. Where a number does not stand clearly in one column, the row has to be checked; if no row can be read this way, all of them.
 */
object CumulativeTable {
    private enum class Kind { NAME, UNIT, REF, OTHER }
    private class Col(val kind: Kind, val left: Float)
    private class Head(val cols: List<Col>, val dates: List<OcrWord>, val bottom: Float)

    private val NAME = setOf("parameter", "test", "tests", "analyse", "analyt", "untersuchung", "untersuchungen", "bezeichnung", "laborwert", "component")
    private val UNIT = setOf("einheit", "einheiten", "einh", "dimension", "unit", "units")
    private val REF = setOf("referenz", "referenzbereich", "referenzbereiche", "referenzwert", "referenzwerte", "ref", "normbereich", "normalbereich", "normwert", "normwerte", "normal", "standard", "reference")
    /** Belong to the heading before them, or say nothing about the columns. */
    private val FILL = setOf("bereich", "range", "interval", "name", "datum", "date", "vom", "material", "methode", "")

    private fun key(w: OcrWord) = w.text.lowercase().filter { it.isLetter() }
    private fun kind(w: OcrWord): Kind? = when (key(w)) { in NAME -> Kind.NAME; in UNIT -> Kind.UNIT; in REF -> Kind.REF; in FILL -> Kind.OTHER; else -> null }
    private fun dateText(w: OcrWord) = w.text.trim(',', ';', '(', ')', ':')
    private fun isDate(w: OcrWord) = Regex("""\d{1,2}\.\d{1,2}\.(?:\d{4}|\d{2})""").matches(dateText(w)) || w.text == EnglishDates.AMBIGUOUS
    private fun iso(w: OcrWord): String = BefundParser.normDate(dateText(w)).split('.').reversed().joinToString("-")

    /** Two or more dates in a line that otherwise holds column headings only; these may also stand in the line above or below. */
    private fun head(ls: List<List<OcrWord>>, mh: Float): Head? {
        for ((i, l) in ls.withIndex()) {
            val dates = l.filter(::isDate); if (dates.size < 2) continue
            val rest = l.filterNot(::isDate); if (rest.any { kind(it) == null }) continue
            val near = listOf(i - 1, i + 1).mapNotNull { ls.getOrNull(it) }.filter { n -> abs(n[0].cy - l[0].cy) < 2.5f * mh && n.none(::isDate) && n.all { kind(it) != null } }
            val words = (rest + (if (rest.any { kind(it) != Kind.OTHER }) emptyList() else near.flatten())).sortedBy { it.left }
            if (words.all { kind(it) == Kind.OTHER }) continue
            return Head(words.filter { kind(it) != Kind.OTHER }.map { Col(kind(it)!!, it.left) }, dates, (l + words).maxOf { it.bottom })
        }
        return null
    }

    private val VALUE = Regex("""^([<>≤≥]?=?\s?\d[\d.,]*(?: \d{3})*)\s*(\+{1,3}|[-–−HL↑↓*]|High|Low)?$""")
    private val VALUE_AFTER_FLAG = Regex("""^(\+{1,3}|[-–−HL↑↓*])\s*([<>≤≥]?=?\s?\d[\d.,]*(?: \d{3})*)$""")
    private fun flag(s: String) = when (s) { "", "*" -> ""; "H", "High", "↑" -> "+"; else -> if (s[0] == '+') "+" else "-" }

    /** Rows and collection date of the newest column; null if the page is no such table. */
    fun parse(words: List<OcrWord>, seite: Int): Pair<List<BefundRow>, String>? {
        val ws0 = EnglishDates.rewrite(words.filter { it.text.isNotBlank() && it.h > 0 }); if (ws0.size < 6) return null
        val ws = Layout.deskew(ws0, Layout.skew(ws0)); val mh = Layout.medianHeight(ws)
        val ls = Layout.lines(ws, 0.55f, mh).map { EnglishDates.rewrite(it) }
        val h = head(ls, mh) ?: return null
        if (h.dates.any { it.text == EnglishDates.AMBIGUOUS }) return emptyList<BefundRow>() to ""
        val newest = h.dates.maxBy(::iso)
        fun column(w: OcrWord) = h.dates.filter { minOf(w.right, it.right) - maxOf(w.left, it.left) > 0 }
        val rows = ls.filter { l -> l.minOf { it.cy } > h.bottom }.mapNotNull { l ->
            if (l.any(::isDate)) return@mapNotNull null
            val name = ArrayList<OcrWord>(); val unit = ArrayList<OcrWord>(); val ref = ArrayList<OcrWord>(); val cell = ArrayList<OcrWord>(); var doubt = false
            var prev: OcrWord? = null
            for (w in l.flatMap { Layout.split(it) }) {
                // The heading a word belongs to starts left of it; a number between the columns belongs nowhere
                val inDate = column(w); val c = h.cols.lastOrNull { it.left <= w.left + 0.8f * mh }
                val afterDates = (c?.left ?: 0f) < h.dates.first().left && w.left > h.dates.first().left - 0.5f * mh
                when {
                    inDate.size > 1 -> doubt = true
                    inDate.isNotEmpty() -> if (inDate[0] === newest) cell += w
                    // a flag or the sign of a value beside the column
                    afterDates && prev != null && cell.lastOrNull() === prev && w.left - prev.right < 1.5f * mh && w.text.none(Char::isDigit) -> cell += w
                    afterDates || (c == null && w.text.first().isDigit() && name.isEmpty()) -> if (w.text.any(Char::isDigit)) doubt = true
                    c == null || c.kind == Kind.NAME -> name += w
                    c.kind == Kind.UNIT -> unit += w
                    else -> ref += w
                }
                prev = w
            }
            fun text(x: List<OcrWord>) = x.joinToString(" ") { it.text }.replace("( ", "(").replace(" )", ")").trim()
            val nm = text(name).trim(':', '|', ' ')
            val raw = text(cell)
            // Nothing was measured on that day
            if (nm.count(Char::isLetter) < 2 || raw.isEmpty() || raw in Layout.DASH) return@mapNotNull null
            val (v0, f0) = VALUE.find(raw)?.destructured?.let { (v, f) -> v to f } ?: VALUE_AFTER_FLAG.find(raw)?.destructured?.let { (f, v) -> v to f } ?: (raw to "")
            if (v0 === raw && !VALUE.matches(raw)) { if (raw.any(Char::isDigit)) doubt = true else if (!GenericParser.valueOk(raw)) return@mapNotNull null }
            val read = if (RowCheck.isSpaced(v0)) v0 else if (v0.any(Char::isDigit)) v0.filterNot(Char::isWhitespace) else v0
            val v = BefundParser.normValue(read)
            val refText = BefundParser.fixRef(text(Layout.joinGroups(ref, mh).map { it.copy(text = it.text.replace(" ", "")) }).replace("(", " ").replace(")", " ").replace(Regex("""\s*[–—−-]\s*"""), " - ").trim()).first
            val derived = if (f0.isEmpty()) BefundParser.expectedFlag(v, refText).orEmpty() else ""
            BefundRow(seite, nm, v, flag(f0) + derived, refText, text(unit), gelesen = if (v != read) read else "", flagAbgeleitet = derived.isNotEmpty(),
                uneinig = if (doubt) ParserText.of(ParserText.Msg.SEVERAL_DATES, BefundParser.normDate(dateText(newest))) else "")
        }
        return rows to BefundParser.normDate(dateText(newest))
    }

    private val RESULT = setOf("ergebnis", "ergebnisse", "resultat", "resultate", "result", "results", "wert", "werte", "messwert", "messwerte", "value", "values", "current")
    private val PREVIOUS = setOf("vorwert", "vorwerte", "vorbefund", "vorbefunde", "vorergebnis", "vorergebnisse", "previous", "prior")
    private val OF = setOf("vom", "am", "of", "from", "on")
    private val TO = Layout.DASH + setOf("bis", "to", "until")
    private val DAY_MONTH = Regex("""\d{1,2}\.\d{1,2}\.""")
    /** [result]: the one column that says it holds the results, if there is one; [others]: the dates of the remaining columns. */
    private class Unclear(val result: OcrWord?, val others: List<OcrWord>)

    private fun overlap(a: OcrWord, b: OcrWord) = minOf(a.right, b.right) - maxOf(a.left, b.left) > 0
    private fun isNumber(w: OcrWord) = Layout.NUM.matches(w.text)
    /** Column headings with one result column and without dates. */
    private fun isResultHead(l: List<OcrWord>) = l.count { key(it) in RESULT } == 1 && l.none(::isDate) && l.any { kind(it) == Kind.UNIT || kind(it) == Kind.REF }

    /**
     * A line with several dates that looks like the head of a table although [head] does not understand it: it has headings, or the rows below
     * have numbers under more than one date. Dates that each have a label of their own (“Collected … Printed …”) and periods are no table.
     */
    private fun unclear(ls: List<List<OcrWord>>, mh: Float): Unclear? {
        for ((i, l) in ls.withIndex()) {
            val dates = l.filter { isDate(it) || DAY_MONTH.matches(dateText(it)) }
            if (dates.size < 2 || (dates.distinctBy { it.text }.size < 2 && dates[0].text != EnglishDates.AMBIGUOUS)) continue
            if (dates.size == 2 && l.subList(l.indexOf(dates[0]) + 1, l.indexOf(dates[1])).let { b -> b.isNotEmpty() && b.all { it.text.lowercase() in TO } }) continue
            val above = ls.getOrNull(i - 1).orEmpty(); val below = ls.getOrNull(i + 1).orEmpty()
            val near = listOf(above, below).filter { n -> n.isNotEmpty() && abs(n[0].cy - l[0].cy) < 2.5f * mh && n.none(::isDate) }
            fun labelled(d: OcrWord): Boolean {
                val before = l.subList(0, l.indexOf(d)); val w = before.lastOrNull()
                if (w != null && w !in dates && w.text.any(Char::isLetter) && d.left - w.right < 1.5f * mh) {
                    val k = key(if (key(w) in OF && before.size > 1) before[before.size - 2] else w)
                    return k !in RESULT && k !in PREVIOUS
                }
                return before.takeLastWhile { it !in dates }.any(BefundParser::isDateLabel) ||
                    (above in near && above.any { BefundParser.isDateLabel(it) && (overlap(it, d) || abs(it.left - d.left) < 2 * d.h) })
            }
            if (dates.all(::labelled)) continue
            // The dates belong to the head of the page; the table has a head of its own below
            if (ls.drop(i + 1).any(::isResultHead)) continue
            val words = l.filter { it !in dates } + near.filter { n -> n.none(::isNumber) }.flatten()
            val rows = ls.drop(i + 1).filter { r -> r[0].text.any(Char::isLetter) && r.any(::isNumber) }
            val under = rows.count { r -> dates.count { d -> r.any { isNumber(it) && overlap(it, d) } } >= 2 }
            if (rows.isEmpty() || (words.none { kind(it) == Kind.UNIT || kind(it) == Kind.REF } && under < minOf(2, rows.size))) continue
            val result = words.filter { key(it) in RESULT }.singleOrNull()
            // “Ergebnis 08.11.2026”: the date of the result column itself
            val own = if (result == null) null else dates.firstOrNull { overlap(it, result) }
                ?: dates.firstOrNull { d -> d.left > result.left }?.takeIf { d -> result in l && l.none { w -> w.left > result.left && w.left < d.left && (kind(w) in setOf(Kind.UNIT, Kind.REF, Kind.NAME) || key(w) in PREVIOUS) } }
            return Unclear(result, dates.filter { it != own })
        }
        return null
    }

    /** Is the value of [r] under one of the other dates? A row that cannot be found counts as such. */
    private fun fromOther(r: BefundRow, ls: List<List<OcrWord>>, u: Unclear): Boolean {
        val first = r.name.substringBefore(' ')
        fun isValue(w: OcrWord) = w.text == r.gelesen.ifEmpty { r.wert } || BefundParser.normValue(w.text) == r.wert
        val at = ls.map { l -> l.flatMap { Layout.split(it) } }.filter { l -> l.any { it.text.startsWith(first) } }.flatMap { l -> l.filter(::isValue) }
        return at.isEmpty() || at.any { v -> u.others.any { overlap(it, v) } }
    }

    /**
     * Page [p] with the rows of the newest column, and whether it is such a table. Unreadable: the rows of the other parsers, all to be checked,
     * unless their values stand in a result column. [continued]: the previous page was such a table, and this one may go on without a head.
     */
    fun apply(p: BefundPage, words: List<OcrWord>, seite: Int, continued: Boolean = false): Pair<BefundPage, Boolean> {
        fun ask(which: (BefundRow) -> Boolean = { true }) = p.copy(rows = p.rows.map { if (which(it)) it.copy(uneinig = ParserText.of(ParserText.Msg.DATES_UNCLEAR)) else it })
        parse(words, seite)?.let { (rows, date) ->
            if (rows.isNotEmpty()) return p.copy(rows = rows, warnings = emptyList(), kind = PageKind.BEFUND, abnahme = date, abnahmeGeraten = false) to true
            return ask().copy(abnahmeGeraten = p.abnahme.isNotEmpty()) to true
        }
        if (p.rows.isEmpty()) return p to false
        val ws0 = EnglishDates.rewrite(words.filter { it.text.isNotBlank() && it.h > 0 }); val ws = Layout.deskew(ws0, Layout.skew(ws0)); val mh = Layout.medianHeight(ws)
        val ls = Layout.lines(ws, 0.55f, mh).map { EnglishDates.rewrite(it) }
        val u = unclear(ls, mh) ?: return if (continued && ls.none(::isResultHead)) ask() to true else p to false
        if (u.result != null) return ask { fromOther(it, ls, u) } to false
        return ask().copy(abnahmeGeraten = p.abnahme.isNotEmpty()) to true
    }
}
