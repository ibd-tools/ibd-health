package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Screens and printouts of English-language patient portals: NHS App, Patients Know Best, HealtheLife (Oracle) and MyChart (Epic).
 * They show cards instead of a table: the value stands below the range, the unit in another line, and the ends of a range bar, the axis of
 * a graph or “9 decrease” look like results. Each reader below needs the fixed labels of its portal; without them a page is left to the other parsers.
 */
object PortalParser {
    private class Line(val words: List<OcrWord>) {
        val text = words.joinToString(" ") { it.text }
        val left = words.first().left
        val cy = words.map { it.cy }.average().toFloat()
        val h = words.map { it.h }.sorted()[words.size / 2]
        fun from(x: Float): Line? = words.filter { it.left >= x }.takeIf { it.isNotEmpty() }?.let(::Line)
        /** Words from the left up to the first wide gap, if the line starts before [x]. */
        fun firstCell(x: Float): List<OcrWord> = if (left >= x) emptyList() else words.take(words.zipWithNext().indexOfFirst { (a, b) -> b.left - a.right > 1.2f * h }.let { if (it < 0) words.size else it + 1 })
        fun between(a: Float, b: Float): String = words.filter { it.left >= a && it.left < b }.joinToString(" ") { it.text }
    }
    private class Found(val name: String, val value: String, val unit: String, val range: String, val flag: String, val date: String?, val line: Line, val doubt: String = "")

    private const val N = """[<>≤≥]?=?\s?(?:\d{1,3}(?:,\d{3})+\.\d+|\d{1,3}(?: \d{3})+(?![\d.,/])|\d+(?:[.,]\d+)?)"""
    private const val DAY = """\d{2}\.\d{2}\.\d{4}"""
    private const val MARK = """High|Low|Abnormal|HIGH|LOW|H|L"""
    private val I = RegexOption.IGNORE_CASE

    /** Text recognition sometimes returns the end of a word a second time (“2025” and “5” in the same place). */
    private fun repeats(w: OcrWord, whole: OcrWord) = w.text.length < whole.text.length && w.text in whole.text &&
        minOf(w.right, whole.right) - maxOf(w.left, whole.left) > 0.8f * (w.right - w.left)

    private fun lines(ws: List<OcrWord>): List<Line> {
        val rows = ArrayList<MutableList<OcrWord>>()
        for (w in ws.filter { it.text.isNotBlank() }.sortedBy { it.cy }) {
            val r = rows.lastOrNull { l -> l.any { abs(it.cy - w.cy) < 0.45f * minOf(it.h, w.h) } }
            if (r != null) r += w else rows += mutableListOf(w)
        }
        // Only now dates of three words can be joined; the original order may run through the columns
        return rows.map { l -> Line(EnglishDates.rewrite(l.filterNot { w -> l.any { it !== w && repeats(w, it) } }.sortedBy { it.left })) }.sortedBy { it.cy }
    }

    private fun flag(s: String) = when (s.lowercase()) { "high", "h" -> "+"; "low", "l" -> "-"; else -> "" }
    private fun value(s: String) = s.filterNot { it.isWhitespace() }
    /** “1 250” → “1250” */
    private fun ungrouped(s: String) = s.replace(Regex("""(?<=\d) (?=\d{3}(?!\d))"""), "")
    /** “250 ug/g”: a number in front of the unit belongs to the value (“10 9/L” does not). */
    private val NUMBER_IN_UNIT = Regex("""^(?!10 )\d+\s+\S.*""")
    private fun cleanUnit(s: String) = s.trim().trimEnd('>', '›', '.', ' ')

    /** “Not Detected”: a few words, no sentence. */
    private val TEXT_RESULT = Regex("""^(\p{L}+(?: \p{L}+){0,2})()()$""")
    private val VALUE_UNIT = Regex("""^($N)(?:\s+(?![\[(]?(?:$MARK)[\])]?\s*[>›]?$)(.*?))?(?:\s+[\[(]?($MARK)[\])]?)?\s*[>›]?$""")
    /** “4.0 - 11.0 x10 9/L”, “4.0 x10(9)/L - 10.0 x10(9)/L”, “<= 25 Leu/uL”, “Negative” → range and unit. */
    private fun range(s: String): Pair<String, String> {
        val t = s.trim().replace('×', 'x')
        Regex("""^($N)\s*[-–]\s*($N)(?:\s+(.*))?$""").find(t)?.destructured?.let { (a, b, u) -> return "$a - $b" to cleanUnit(u) }
        Regex("""^($N)\s+(\S.*?)\s+[-–]\s+($N)\s+(\S.*)$""").find(t)?.destructured?.let { (a, u, b, v) -> if (value(u) == value(v)) return "$a - $b" to cleanUnit(u) }
        Regex("""^([<>≤≥]=?\s?\d+(?:[.,]\d+)?)(?:\s+(.*))?$""").find(t)?.destructured?.let { (a, u) -> return a to cleanUnit(u) }
        return (if (t.any(Char::isDigit)) "" else t) to ""
    }

    // ---- NHS App

    private val NHS_RANGE = Regex("""(?:normal|reference) range is between ($N) (?:and|to|-) ($N)""", I)
    private val NHS_NAMED = Regex("""^(.*\p{L}.*?):?\s+($N)\s+(\S.*)$""")
    private val NOT_A_NAME = Regex("""^(?:your|test) results?.*|^back$|^results?$|.*\d{1,2}:\d{2}.*|^latest$|^(?:<|‹)?\s*back$""", I)

    /** The heading of the page: the largest line above [end] that can be a name. */
    private fun heading(ls: List<Line>, end: Int): String? {
        ls.take(end).firstNotNullOfOrNull { Regex("""^What is an? (.+?) test\?$""", I).find(it.text) }?.let { return it.groupValues[1] }
        return ls.take(end).filter { l -> l.text.count(Char::isLetter) >= 2 && !NOT_A_NAME.matches(l.text) && !l.text.endsWith('.') && VALUE_UNIT.find(l.text) == null }
            .maxByOrNull { it.h }?.text?.trimEnd(':')
    }

    private fun nhsResult(ls: List<Line>): List<Found> = ls.indices.mapNotNull { i ->
        val two = ls[i].text + " " + ls.getOrNull(i + 1)?.text.orEmpty()
        val m = NHS_RANGE.find(two)?.takeIf { it.range.first < ls[i].text.length } ?: return@mapNotNull null
        val ref = "${m.groupValues[1]} - ${m.groupValues[2]}"
        for (k in i - 1 downTo maxOf(0, i - 3)) {
            VALUE_UNIT.find(ls[k].text)?.takeIf { it.groupValues[2].isNotEmpty() }?.let { v ->
                val name = heading(ls, k) ?: return@mapNotNull null
                return@mapNotNull Found(name, v.groupValues[1], v.groupValues[2], ref, "", null, ls[k])
            }
            NHS_NAMED.find(ls[k].text)?.destructured?.let { (n, v, u) -> return@mapNotNull Found(n.trimEnd(':'), v, u, ref, "", null, ls[k]) }
        }
        null
    }

    private val NHS_LIST = Regex("""^\W*(.+?):\s*($N|\p{L}[\p{L} ]*?)\s*([^()]*?)\s*\((?:normal|reference) range:?\s*([^)]*)\)?""", I)
    private fun nhsList(ls: List<Line>): List<Found> = ls.indices.mapNotNull { i ->
        if (!Regex("""^\W*\p{L}[^:]*:""").containsMatchIn(ls[i].text)) return@mapNotNull null
        // An entry is wrapped inside the brackets
        var t = ls[i].text; var k = i + 1
        while (')' !in t.substringAfterLast(" range", "") && k < ls.size && k <= i + 2 && !Regex("""^\W*(?!(?:normal |reference )?range)\p{L}[^:(]*:\s*[<>\d]""", I).containsMatchIn(ls[k].text)) t += " " + ls[k++].text
        NHS_LIST.find(t)?.destructured?.let { (n, v, u, r) -> Found(n, v, cleanUnit(u), range(r).first, "", null, ls[i]) }
    }

    private val NHS_HISTORY = Regex("""^Your (.+?) test results from\b""", I)
    /** The change stands behind the unit; at the cut edge of a screen it may be misread. */
    private val HISTORY_VALUE = Regex("""^($N)\s+(\S+(?:\s\d+/L)?)(?:\s.*)?$""", I)
    private fun nhsHistory(ls: List<Line>): List<Found> {
        val start = ls.indexOfFirst { NHS_HISTORY.containsMatchIn(it.text) }; if (start < 0) return emptyList()
        val name = NHS_HISTORY.find(ls[start].text)!!.groupValues[1]
        return (start + 1 until ls.size - 1).mapNotNull { i ->
            val d = ls[i].text.trim().takeIf { Regex(DAY).matches(it) } ?: return@mapNotNull null
            HISTORY_VALUE.find(ls[i + 1].text)?.destructured?.let { (v, u) -> Found(name, v, u, "", "", d, ls[i + 1]) }
        }
    }

    // ---- Patients Know Best

    /** Text recognition may join month and value (“16 Aug1”); a year in that place is no value. */
    private val PKB_ROW = Regex("""^(.*?\p{L}.*?)\s+($DAY(?=\s)|\d{1,2} \p{L}{3,9}\.?(?!(?:19|20)\d{2}\b))(?:\s+\d{1,2}:\d{2})?\s*($N|(?<=\s)\p{L}[\p{L} ]*?)\s*[>›]?$""")
    /** Something unexpected between date and value: the row is shown, but has to be checked. */
    private val PKB_UNCLEAR = Regex("""^(.*?\p{L}.*?)\s+($DAY)\s.*?($N)\s*[>›]?$""")
    private val PKB_CHANGE = Regex("""\s*(?:Latest:.*|[+\-−]?\s?\d+(?:[.,]\d+)?\s+(?:increase|decrease).*|(?:in|out of) range.*|no change.*)$""", I)
    /** The link and its icon, never a short last word of the name (“Protein C”, “Vitamin B12”, “Free T4”, “Troponin I”). */
    private val ABOUT = Regex("""\s+(?:(?:\(?i\)?|[^\p{L}\p{N}\s]{1,3})\s+)?(?i:About test)$""")
    private fun pkb(ls: List<Line>): List<Found> {
        val start = ls.indexOfFirst { it.text.contains("Latest results from", true) }; if (start < 0) return emptyList()
        return (start + 1 until ls.size).mapNotNull { i ->
            val exact = PKB_ROW.find(ls[i].text)
            val (n0, d, v) = (exact ?: PKB_UNCLEAR.find(ls[i].text))?.destructured ?: return@mapNotNull null
            if (n0.contains("Latest", true)) return@mapNotNull null
            var name = n0.replace(ABOUT, "").trim()
            // The unit has a line of its own; some names repeat it at the end
            val below = ls.getOrNull(i + 1)?.takeIf { it.cy - ls[i].cy < 4 * ls[i].h && PKB_ROW.find(it.text) == null }?.firstCell(ls[i].left + 3 * ls[i].h)?.joinToString(" ") { it.text }?.replace(PKB_CHANGE, "")?.trim().orEmpty()
            val own = Regex("""\s+(?:\(([^()\s]*[/%][^()\s]*|pg|fL)\)|(%))$""", I).find(name)
            if (own != null) name = name.removeRange(own.range)
            val unit = below.takeIf { it.length <= 20 && it.count { c -> c == ' ' } <= 1 } ?: ""
            Found(name, v, unit.ifEmpty { own?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }.orEmpty() }, "", "", d.takeIf { Regex(DAY).matches(it) } ?: "", ls[i],
                if (exact == null) ls[i].text.substringAfter(d).trimEnd('>', '›', ' ').trim() else "")
        }
    }

    // ---- HealtheLife

    private fun healtheLife(ls: List<Line>): List<Found> = ls.indices.mapNotNull { i ->
        val l = ls[i]; if (!l.text.contains("Reference Range:", true)) return@mapNotNull null
        val label = l.words.firstOrNull { it.text.equals("Date:", true) } ?: return@mapNotNull null
        val x = label.left - l.h     // a menu may stand to the left
        val above = (i - 1 downTo maxOf(0, i - 3)).mapNotNull { ls[it].from(x) }; val value = above.getOrNull(0) ?: return@mapNotNull null
        val name = above.getOrNull(1)?.text ?: return@mapNotNull null
        val (v, u, f) = Regex("""^($N|\p{L}[\p{L} ]*?)(?:\s+([^()\s]\S*(?:\s[^()\s]\S*)?))?(?:\s*\((\p{L}+)\))?\s*[>›]?$""").find(value.text.trimEnd('>', '›', ' '))?.destructured ?: return@mapNotNull null
        val at = l.words.first { it.text.equals("Reference", true) }.left - l.h
        val inline = l.text.substringAfter("Range:").trim()
        // Below the label; a button of the page may stand beside it
        val printed = inline.takeIf { it.any(Char::isDigit) } ?: (i + 1..minOf(ls.size - 1, i + 2)).firstNotNullOfOrNull { k -> ls[k].from(at)?.text?.takeIf { range(it).first.any(Char::isDigit) } } ?: inline
        Found(name, v, u, range(printed).first, flag(f), Regex(DAY).find(l.text)?.value ?: "", value)
    }

    // ---- MyChart

    private val MY_RANGE = Regex("""^(?:Normal|Standard|Reference) (?:range|value):\s*(.+)$""", I)
    private val MY_VALUE = Regex("""^(Value:?\s+)?($N)(?:\s*[|\[(]?\s*($MARK)[\])]?)?$""")
    private fun String.plainName() = replace(Regex("""\s+View trends?.*$""", I), "").replace(Regex("""\s+-\s+External$"""), "").trim()

    private fun myChartCards(ls: List<Line>): List<Found> = ls.indices.mapNotNull { i ->
        val label = ls[i].words.firstOrNull { Regex("Normal|Standard|Reference", I).matches(it.text) } ?: return@mapNotNull null
        val x = label.left - ls[i].h
        val (ref, unit) = MY_RANGE.find(ls[i].from(x)!!.text)?.let { range(it.groupValues[1]) } ?: return@mapNotNull null
        val name = ls.getOrNull(i - 1)?.from(x)?.text?.plainName()?.takeIf { n -> n.any(Char::isLetter) } ?: return@mapNotNull null
        val below = (i + 1..minOf(ls.size - 1, i + 3)).mapNotNull { k -> ls[k].from(x)?.let { it.text to ls[k] } }.takeWhile { !MY_RANGE.containsMatchIn(it.first) }
        val numbers = below.mapNotNull { (t, l) -> MY_VALUE.find(t)?.let { it to l } }
        // A number alone may be the end of the range bar: the label “Value” or a mark decides, otherwise a number that is no limit
        val sure = numbers.firstOrNull { it.first.groupValues[1].isNotEmpty() } ?: numbers.firstOrNull { it.first.groupValues[3].isNotEmpty() }
        if (sure == null) below.firstNotNullOfOrNull { (t, l) -> Regex("""^Value:?\s+(\p{L}[\p{L} ]*)""").find(t)?.let { it to l } }?.let { (v, l) -> return@mapNotNull Found(name, v.groupValues[1], unit, ref, "", null, l) }
        val limits = Regex("""\d+(?:[.,]\d+)?""").findAll(ref).map { it.value.replace(',', '.').toDouble() }.toSet()
        fun isLimit(v: String) = value(v).replace(',', '.').toDoubleOrNull() in limits
        val (hit, l) = sure ?: numbers.firstOrNull { !isLimit(it.first.groupValues[2]) } ?: numbers.firstOrNull() ?: return@mapNotNull null
        val (_, v, f) = hit.destructured
        val others = if (sure != null) emptyList() else numbers.map { it.first.groupValues[2] }.filter { it != v }.ifEmpty { if (isLimit(v)) listOf(v) else emptyList() }
        Found(name, v, unit, ref, flag(f), null, l, others.joinToString(" / "))
    }

    /** Printed trends: one column per date, name and range one below the other on the left. */
    private fun myChartTrends(ls: List<Line>): List<Found> {
        val h = ls.indexOfFirst { l -> l.words.first().text.equals("Component", true) && l.words.any { Regex(DAY).matches(it.text) } }; if (h < 0) return emptyList()
        val cols = ls[h].words.filter { Regex(DAY).matches(it.text) || it.text == EnglishDates.AMBIGUOUS }
        val edge = cols.mapIndexed { i, c -> if (i == 0) (ls[h].words.first().right + c.left) / 2 else (cols[i - 1].right + c.left) / 2 }
        val out = ArrayList<Found>(); var from = h + 1
        for (i in h + 1 until ls.size) {
            fun left(l: Line) = l.firstCell(edge[0]).joinToString(" ") { it.text }
            val ref = MY_RANGE.find(left(ls[i]))?.let { range(it.groupValues[1]) } ?: continue
            // The mark may stand slightly below the line with the range
            val last = if (ls.getOrNull(i + 1)?.let { n -> n.cy - ls[i].cy < 1.5f * ls[i].h && n.left >= edge[0] } == true) i + 1 else i
            val block = ls.subList(from, last + 1); from = last + 1
            val name = block.map(::left).takeWhile { !MY_RANGE.containsMatchIn(it) }.filter { it.isNotBlank() }.joinToString(" ").plainName()
            for ((c, d) in cols.withIndex()) {
                val cell = block.map { l -> l.between(maxOf(edge[c], l.firstCell(edge[0]).lastOrNull()?.right ?: 0f), edge.getOrNull(c + 1) ?: Float.MAX_VALUE) }.filter { it.isNotBlank() }.joinToString(" ")
                val (v, u, f) = VALUE_UNIT.find(cell)?.destructured ?: continue
                out += Found(name, v, u.ifEmpty { ref.second }, ref.first, flag(f), if (d.text == EnglishDates.AMBIGUOUS) "" else d.text, block.first())
            }
        }
        return out
    }

    private val TREND_ROW = Regex("""^($DAY)\s+($N)(?:\s+(?![\[(]?(?:$MARK)[\])]?\s)(.*?))?(?:\s+[\[(]?($MARK)[\])]?)?\s+($N\s*[-–]\s*$N.*)$""")
    /** Trends on the screen: a table Date | Value | Normal Range below the name. */
    private fun myChartTrendTable(ls: List<Line>): List<Found> {
        val h = ls.indexOfFirst { Regex("""^Date Value (?:Normal|Standard|Reference) Range$""", I).matches(it.text) }; if (h < 0) return emptyList()
        val name = heading(ls, h)?.plainName() ?: return emptyList()
        return ls.drop(h + 1).mapNotNull { l -> TREND_ROW.find(l.text)?.destructured?.let { (d, v, u, f, r) -> Found(name, v, u, range(r).first, flag(f), d, l) } }
    }

    /** Older pages and their printout: Component | Your Value | Standard Range [| Flag]. */
    private fun myChartTable(ls: List<Line>): List<Found> {
        val h = ls.indexOfFirst { Regex("""^Component Your Value (?:Standard|Normal|Reference) Range(?: Flag)?$""", I).matches(it.text) }; if (h < 0) return emptyList()
        val w = ls[h].words; val tol = ls[h].h
        val v = w[1].left - tol; val r = w[3].left - tol; val f = w.getOrNull(5)?.let { it.left - tol } ?: Float.MAX_VALUE
        return ls.drop(h + 1).takeWhile { !it.text.startsWith("General Information", true) }.mapNotNull { l ->
            val (x, u, m) = VALUE_UNIT.find(l.between(v, r))?.destructured ?: TEXT_RESULT.find(l.between(v, r))?.destructured ?: return@mapNotNull null
            val ref = range(l.between(r, f)); val name = l.between(0f, v).takeIf { n -> n.any(Char::isLetter) && !n.equals("Component", true) && n.count { it == ' ' } < 8 } ?: return@mapNotNull null
            Found(name, x, u.ifEmpty { ref.second }, ref.first, flag(m.ifEmpty { l.between(f, Float.MAX_VALUE).trim() }), null, l)
        }
    }

    private val READERS = listOf(::nhsHistory, ::nhsResult, ::nhsList, ::pkb, ::healtheLife, ::myChartTrends, ::myChartTrendTable, ::myChartTable, ::myChartCards)

    /** “Test date” of the NHS App with the date behind or below it. */
    private fun testDate(ls: List<Line>): String? = ls.indices.firstOrNull { ls[it].text.startsWith("Test date", true) }?.let { i ->
        Regex(DAY).find(ls[i].text)?.value ?: ls.getOrNull(i + 1)?.text?.trim()?.takeIf { Regex(DAY).matches(it) }
    }

    fun parse(words: List<OcrWord>, seite: Int, raw: RawPage? = null): Pair<List<BefundRow>, String?>? {
        if (words.isEmpty()) return null
        val ls = lines(words)
        val found = READERS.firstNotNullOfOrNull { r -> r(ls).takeIf { it.isNotEmpty() } } ?: return null
        val rows = found.map { f0 ->
            val f = if (f0.doubt.isEmpty() && NUMBER_IN_UNIT.matches(f0.unit)) Found(f0.name, f0.value, f0.unit, f0.range, f0.flag, f0.date, f0.line, f0.unit) else f0
            val range = ungrouped(f.range); val raw0 = f.value.trim()
            val v = BefundParser.normValue(value(f.value).takeIf { it.any(Char::isDigit) } ?: f.value.trim())
            val low = raw?.words?.firstOrNull { w -> f.line.words.any { it.left == w.left && it.top == w.top } && value(f.value).endsWith(w.text.trimStart('<', '>', '≤', '≥')) && w.confidence > 0f && w.confidence < RowContext.MIN_CONFIDENCE }
            val derived = if (f.flag.isEmpty()) BefundParser.expectedFlag(v, range).orEmpty() else ""
            BefundRow(seite, f.name.trim().trimEnd(':'), v, f.flag + derived, range, f.unit, flagAbgeleitet = derived.isNotEmpty(), gelesen = raw0.takeIf { RowCheck.isSpaced(it) } ?: value(f.value).takeIf { it != v && it.any(Char::isDigit) }.orEmpty(), abnahme = f.date.orEmpty(),
                uneinig = if (f.doubt.isNotEmpty()) ParserText.of(ParserText.Msg.CROSS_CHECK, ParserText.of(ParserText.Msg.CROSS_VALUE, f.doubt)) else low?.let { ParserText.of(ParserText.Msg.LOW_CONFIDENCE, (it.confidence * 100).toInt()) }.orEmpty())
        }
        // Several dates on one screen: a missing one stays empty and must not be filled from the page
        return rows to (testDate(ls) ?: found.map { it.date }.takeIf { d -> d.any { it != null } }?.let { d -> d.distinct().singleOrNull().orEmpty() })
    }

    /** Replaces the rows of the pages that show a portal or a table with one column per date; all others stay as they are. */
    fun apply(pages: List<BefundPage>, words: List<List<OcrWord>>, raw: List<RawPage> = emptyList(), firstSeite: Int = 1): List<BefundPage> { var byDate = false; return pages.mapIndexed { i, p ->
        val (rows, date) = words.getOrNull(i)?.let { w -> parse(w, firstSeite + i, raw.getOrNull(i)) } ?: return@mapIndexed words.getOrNull(i)?.let { w ->
            CumulativeTable.apply(p, w, firstSeite + i, byDate).also { (_, table) -> byDate = table }.first
        } ?: p
        byDate = false
        // A page with nothing but text results is no report for the other parsers, and they do not look for its date
        val own = if (p.abnahme.isEmpty()) BefundParser.findDateInfo(words[i]) else p.abnahme to p.abnahmeGeraten
        p.copy(rows = rows, warnings = emptyList(), kind = PageKind.BEFUND, rowDates = date != null, abnahme = date ?: own.first, abnahmeGeraten = date == null && own.second, portal = true)
    } }
}
