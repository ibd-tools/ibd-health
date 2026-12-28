package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Rows whose number was misread (“13O”, “S.4”, “2l5”) are no rows for the parsers and would be missing without a word. They are added with the
 * value as it was read, which locks them ([RowCheck.Lock.MISREAD]), but only if everything else fits: a known name, a unit and a
 * reference range that belong to it, and the place in the result column.
 */
object MisreadRows {
    private val MISREAD = Regex("""^(?:[<>]=?|[≤≥])?(?=\S*\d)(?=\S*[OolI|SsB])[\dOolI|SsB]+(?:[.,][\dOolI|SsB]+)?$""")
    private val RESULT = setOf("ergebnis", "ergebnisse", "resultat", "result", "results", "messwert", "wert", "value")

    /** Number that may be meant by such a value; null if [s] is not one. Only ever a proposal. */
    fun corrected(s: String): String? {
        val t = s.trim(); if (!MISREAD.matches(t)) return null
        val n = t.map { when (it) { 'O', 'o' -> '0'; 'l', 'I', '|' -> '1'; 'S', 's' -> '5'; 'B' -> '8'; else -> it } }.joinToString("")
        return BefundParser.normValue(n).takeIf { Layout.NUM.matches(it) }
    }

    private class Placed(val line: Int, val row: BefundRow)

    fun add(p: BefundPage, raw: RawPage, m: ParamMatcher, seite: Int): BefundPage {
        val ws0 = EnglishLayout.clean(raw.words.map { OcrWord(it.text, it.left, it.top, it.right, it.bottom) }).filter { it.text.isNotBlank() && it.h > 0 }
        if (ws0.none { corrected(it.text) != null }) return p
        val ws = Layout.deskew(ws0, Layout.skew(ws0)); val mh = Layout.medianHeight(ws)
        val lines = Layout.lines(ws, 0.55f, mh).map { l -> l.flatMap { Layout.split(it) } }
        fun starts(l: List<OcrWord>, name: String) = l.indices.any { i -> ParamMatcher.normName(l.take(i + 1).joinToString("") { it.text }) == ParamMatcher.normName(name) }
        fun isValue(w: OcrWord, r: BefundRow) = w.text == r.gelesen.ifEmpty { r.wert } || BefundParser.normValue(w.text) == r.wert
        val rows = p.rows.map { r -> Placed(lines.indexOfFirst { l -> starts(l, r.name) && l.any { isValue(it, r) } }, r) }.toMutableList()
        fun search(column: List<OcrWord>): List<Placed> = lines.mapIndexedNotNull { i, l ->
            l.indices.drop(1).firstNotNullOfOrNull { k ->
                val w = l[k]
                if (corrected(w.text) != null && column.any { abs(it.left - w.left) < 1.5f * mh || abs(it.right - w.right) < 1.5f * mh }) row(l, k, p, m, seite) else null
            }?.let { Placed(i, it) }
        }
        val head = lines.filter { it.size > 1 }.flatten().filter { w -> w.text.lowercase().filter(Char::isLetter) in RESULT }
        val found = search(head.ifEmpty { rows.mapNotNull { r -> lines.getOrNull(r.line)?.lastOrNull { isValue(it, r.row) } } })
        if (found.isEmpty()) return p
        for (f in found) {
            // Read as a row all the same: then its value came from the reference range
            val same = rows.indexOfFirst { it.line == f.line }
            if (same >= 0) { rows[same] = f; continue }
            val at = rows.indexOfFirst { it.line > f.line }
            if (at < 0) rows += f else rows.add(at, f)
        }
        return p.copy(rows = rows.map { it.row }, kind = PageKind.BEFUND, warnings = p.warnings.filterNot { ParserText.isColumnWarning(it) })
    }

    /** Row of line [l] with the value at [k], or null if name, unit and range do not belong together. */
    private fun row(l: List<OcrWord>, k: Int, p: BefundPage, m: ParamMatcher, seite: Int): BefundRow? {
        val name = l.take(k).filterNot { it.text in Layout.BOX }.joinToString(" ") { it.text }.trim(':', '|', ' ')
        if (!m.knowsName(name)) return null
        val mark = l.getOrNull(k + 1)?.text?.takeIf { it in setOf("+", "H", "↑", "L", "↓") }.orEmpty()
        val (range, other) = l.drop(k + if (mark.isEmpty()) 1 else 2).map { if (it.text == "to") "-" else it.text }.partition { Layout.cls(it) in setOf(Layout.Cls.NUM, Layout.Cls.OP, Layout.Cls.DASH, Layout.Cls.OPEN, Layout.Cls.CLOSE) }
        val ref = BefundParser.fixRef(range.filter { it != "(" && it != ")" }.joinToString(" ").replace(Regex("""\s*[–—−-]\s*"""), " - ").trim()).first
        val unit = (other.zipWithNext { a, b -> "$a $b" }.filter { it.startsWith("x ", ignoreCase = true) } + other.filter { it.length > 1 || it == "%" }).firstOrNull(m::knowsUnit) ?: return null
        if (ParamMatcher.parseRef(ref)?.kind !in setOf("range", "max", "min")) return null
        if (m.match(name, unit, ref, corrected(l[k].text)!!, p.labor).status in setOf(MatchStatus.NEU, MatchStatus.HINWEIS)) return null
        return BefundRow(p.rows.firstOrNull()?.seite ?: seite, name, l[k].text, when (mark) { "" -> ""; "L", "↓" -> "-"; else -> "+" }, ref, unit)
    }
}
