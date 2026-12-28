package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * Layout-independent lab report parser with name anchors (shadow mode, not yet used by the import):
 *  1. Base layer (Layout): skew, splitting glued words, lines.
 *  2. Name anchors: line beginnings that (fuzzily) match a known lab parameter from mapping.csv.
 *  3. Value column: x position of the first number right of the anchors (same or adjacent line), most frequent value in the 1D histogram.
 *  4. Value groups: per line the number in the value column together with the reference/unit to its right.
 *  5. Pairing anchor → value group in order with a common offset (BefundParser.pairRows), because the name and value columns
 *     can be shifted against each other in photos.
 *  6. Lines without an anchor only count with name, value in the column, reference and unit (new parameters).
 * No header row needed; the header row is not an input here at all.
 */
class AnchorParser(m: ParamMatcher) {
    private val names: Map<String, String> = m.mapping.associate { ParamMatcher.normName(it.labName) to it.labName }
    private val byLen = names.keys.groupBy { it.length }
    private val units: Set<String> = m.mapping.map { ParamMatcher.normUnit(it.labUnit) }.filter { it.isNotEmpty() }.toSet()

    /** Known name for this text (exact or with a small distance), otherwise null. */
    internal fun anchor(text: String): String? {
        val k = ParamMatcher.normName(text)
        if (k.length < 2) return null
        (names[k] ?: names[ParamMatcher.normName(ParamMatcher.plainName(text))])?.let { return it }
        if (k.length < 5) return null
        val tol = if (k.length > 12) 2.0 else 1.0
        var best: String? = null; var bd = 99.0
        for (len in (k.length - 2)..(k.length + 2)) for (c in byLen[len].orEmpty()) {
            val d = RowRepair.dist(k, c); if (d < bd) { bd = d; best = c }
        }
        return if (bd <= tol) names[best] else null
    }

    companion object {
        /**
         * Lost decimal point (“525” with reference 4.44 - 5.61): integer far above the reference, and exactly one decimal point position
         * brings it into [lo/2, 2·hi]. Only a proposal (RowCheck), the value itself is never changed.
         */
        internal fun decimalFix(v: String, ref: String): String? {
            if (!Regex("""^\d{2,5}$""").matches(v)) return null
            val r = ParamMatcher.parseRef(ref) ?: return null
            val hi = r.hi ?: return null; val lo = r.lo ?: 0.0
            val x = v.toDouble()
            if (x <= hi * 3) return null
            val ok = (1 until v.length).map { k -> v.substring(0, v.length - k) + "." + v.substring(v.length - k) }
                .filter { c -> val d = c.toDouble(); d >= lo / 2 && d <= hi * 2 }
            return ok.singleOrNull()
        }

        private val NON_UNIT_WORDS = setOf(
            "fax", "tel", "geronnen", "versandt", "hämolytisch", "lipämisch", "ikterisch",
            "ke", "seite", "von", "hinweis", "befund", "abnahme", "datum", "stuhl", "serum", "plasma",
        )
        private val NON_PARAM_NAME = Regex(
            """\b(?:fax|tel|str\.|straße|strasse|laborgemeinschaft|befund\s+wurde|hämolytisch|lipämisch|ikterisch|geronnen)\b""",
            RegexOption.IGNORE_CASE,
        )
    }

    internal fun decimalFix(v: String, ref: String): String? = Companion.decimalFix(v, ref)

    private fun prefersDecimalOverGluedBox(v: String, ref: String): Boolean {
        if (v.length < 2 || v[0] != '4') return false
        val r = ParamMatcher.parseRef(ref) ?: return false
        val lo = r.lo ?: 0.0
        val hi = r.hi ?: return false
        val fixed = decimalFix(v, ref)?.toDoubleOrNull() ?: return false
        val dropped = v.drop(1).toDoubleOrNull()
        return fixed in lo..hi && (dropped == null || dropped !in lo..hi)
    }

    /** Reference text of the line without the value (for the flag box check). */
    private fun othersRef(r: List<OcrWord>, vi: Int): String =
        r.filterIndexed { i, w -> i != vi && Layout.cls(w.text) in setOf(Layout.Cls.NUM, Layout.Cls.OP, Layout.Cls.DASH) }.joinToString(" ") { it.text.replace(" ", "") }
            .let { if (it.any { c -> c.isDigit() }) BefundParser.fixRef(it).first else "" }

    /** “4183” with reference 70 - 180: without the first digit the value fits, with it it is far outside → glued flag box. */
    internal fun boxPlausible(v: String, ref: String): Boolean {
        val r = ParamMatcher.parseRef(ref) ?: return false
        val hi = r.hi ?: return false; val lo = r.lo ?: 0.0
        val a = v.replace(',', '.').toDoubleOrNull() ?: return false; val b = v.drop(1).replace(',', '.').toDoubleOrNull() ?: return false
        if (prefersDecimalOverGluedBox(v, ref)) return false
        return a > 3 * hi && b >= lo / 3 && b <= 3 * hi
    }

    private class Tok(val w: OcrWord, val c: Layout.Cls) { val t get() = w.text }

    private fun clsOf(w: OcrWord) = Layout.cls(w.text, units)

    /** Longest beginning (1–8 words) of a word sequence that is a known name: number of words, otherwise 0. */
    private val CODE = Regex("""^\d{3,5}[A-Za-z]{0,2}\d?$|^[A-Z]\d$""")
    /** Skip billing codes before the name (“3595H1”, “581 H1”): number of words. */
    private fun codeLen(l: List<OcrWord>): Int { var i = 0; while (i < minOf(2, l.size - 1) && CODE.matches(l[i].text)) i++; return i }

    private fun anchorLen(l: List<OcrWord>, mh: Float): Int {
        var found = 0
        val c0 = codeLen(l)
        for (e in (c0 + 1)..minOf(c0 + 8, l.size)) {
            val w = l[e - 1]
            if (Layout.DATE.containsMatchIn(w.text)) break
            // name ends at a gap, flag box or number after a gap
            // “+” tightly between two name words (“HIV 1/2-Antikörper + Antigen”) belongs to the name, otherwise it is the flag box
            val inName = e > c0 + 1 && clsOf(w) == Layout.Cls.BOX && w.text == "+" && w.left - l[e - 2].right < 1.0f * mh &&
                l.getOrNull(e)?.let { nx -> nx.left - w.right < 1.0f * mh && clsOf(nx) == Layout.Cls.TEXT } == true
            if (e > c0 + 1 && (w.left - l[e - 2].right >= 1.5f * mh || (clsOf(w) == Layout.Cls.BOX && !inName))) break
            if (anchor(l.subList(c0, e).joinToString(" ") { it.text }) != null) found = e
        }
        return found
    }

    fun parse(words: List<OcrWord>, seite: Int): List<BefundRow> {
        val ws0 = words.filter { it.text.isNotBlank() && it.h > 0 }.flatMap { Layout.split(it) }
        if (ws0.size < 3) return emptyList()
        val ws1 = Layout.deskew(ws0, Layout.skew(ws0))
        val mh = Layout.medianHeight(ws1)
        val ws = Layout.lines(ws1, 0.55f, mh).flatMap { Layout.joinGroups(it, mh) }

        // Pass 1: anchors on whole lines (names are on the left, even if the line contains the value of the adjacent line).
        // Value column = most frequent right edge of a SINGLE number (not part of a range “a - b”, not after < >, not in parentheses)
        // right of the anchor; this way the value may be before or after the reference.
        fun cl(w: OcrWord) = clsOf(w)
        fun inParens(l: List<OcrWord>, i: Int): Boolean {
            val open = l.subList(0, i).indexOfLast { cl(it) == Layout.Cls.OPEN }
            val close = l.subList(0, i).indexOfLast { cl(it) == Layout.Cls.CLOSE }
            if (open > close) return true
            val nextClose = l.subList(i + 1, l.size).indexOfFirst { cl(it) == Layout.Cls.CLOSE }
            val nextOpen = l.subList(i + 1, l.size).indexOfFirst { cl(it) == Layout.Cls.OPEN }
            return nextClose >= 0 && (nextOpen < 0 || nextClose < nextOpen)
        }
        fun standalone(l: List<OcrWord>, i: Int): Boolean {
            if (cl(l[i]) != Layout.Cls.NUM || l[i].text.first() in "<>≤≥") return false
            val p = l.getOrNull(i - 1)?.let(::cl); val n = l.getOrNull(i + 1)?.let(::cl)
            if (p == Layout.Cls.DASH || p == Layout.Cls.OP || n == Layout.Cls.DASH) return false
            // inside parentheses?
            return !inParens(l, i)
        }
        val lines = Layout.lines(ws, 0.55f, mh)
        val vr = ArrayList<Float>(); val vl = ArrayList<Float>(); val dataStart = ArrayList<Float>()
        for ((li, l) in lines.withIndex()) {
            val e = anchorLen(l, mh); if (e == 0) continue
            if (e < l.size && l[e].left - l[e - 1].right >= 1.0f * mh) {
                dataStart += l[e].left
                for (i in e until l.size) if (standalone(l, i)) { vr += l[i].right; vl += l[i].left }
            } else if (e >= l.size) {
                // name alone in its line (name and value columns shifted): data line above/below that starts right of the name
                for (nb in listOf(li - 1, li + 1)) {
                    val o = lines.getOrNull(nb) ?: continue
                    if (o.first().left <= l[e - 1].right + 1.0f * mh) continue
                    dataStart += o.first().left
                    for (i in o.indices) if (standalone(o, i)) { vr += o[i].right; vl += o[i].left }
                }
            }
        }
        // page with only censored values (“< 0.1” … ): then use these numbers for the value column (not in parentheses)
        if (vr.isEmpty()) for (l in lines) {
            val e = anchorLen(l, mh); if (e == 0 || e >= l.size) continue
            for (i in e until l.size) {
                if (cl(l[i]) != Layout.Cls.NUM) continue
                if (inParens(l, i)) continue
                val cens = l[i].text.first() in "<>≤≥" || (i > e && l[i - 1].text in setOf("<", ">", "≤", "≥"))
                if (cens) { vr += l[i].right; vl += l[i].left; break }
            }
        }
        // only qualitative results: assume the value column at the start of the data column (for the qualitative assignment)
        if (vr.isEmpty() && dataStart.isNotEmpty()) { val x = dataStart.sorted()[dataStart.size / 2]; vr += x + 2f * mh; vl += x }
        if (vr.isEmpty()) return emptyList()
        val bin = 3f * mh
        val keyOf = { x: Float -> Math.floor((x / bin).toDouble()).toInt() }
        val hist = vr.groupBy(keyOf)
        val k0 = hist.maxByOrNull { (k, v) -> v.size * 10 + (hist[k - 1]?.size ?: 0) + (hist[k + 1]?.size ?: 0) }!!.key
        val inCol = vr.indices.filter { abs(keyOf(vr[it]) - k0) <= 1 }
        val colR = inCol.map { vr[it] }.sorted().let { it[it.size / 2] }
        val colL = inCol.minOf { vl[it] }
        val colLmed = inCol.map { vl[it] }.sorted().let { it[it.size / 2] }
        val xN = dataStart.sorted().let { it[it.size / 5] } - 0.5f * mh       // start of the data columns
        val tol = 4f * mh

        // Pass 2: group the name zone (left of the data columns) and the data zone into lines separately
        // data zone; plus numbers that protrude on the left but end right-aligned in the value column (flag box glued to the value: “4183”)
        val valueZone = ws.filter { it.left >= xN || (cl(it) == Layout.Cls.NUM && abs(it.right - colR) <= 1.5f * mh && it.left > xN - 4f * mh) ||
                // “<”/“>” of a censored value is often just left of the data start
                (it.text in setOf("<", ">", "≤", "≥") && it.left > xN - 2f * mh) }
        val vzSet = valueZone.toHashSet()
        val nameZone = ws.filter { it !in vzSet }
        val nameRows = Layout.lines(nameZone, 0.55f, mh).filter { r -> r.any { it.text.count { c -> c.isLetter() } >= 2 } }
        val valRows = Layout.lines(valueZone, 0.55f, mh).mapNotNull { r ->
            val vi = r.indices.filter { standalone(r, it) && abs(r[it].right - colR) <= tol }.minByOrNull { abs(r[it].right - colR) }
                ?: r.indices.filter { cl(r[it]) == Layout.Cls.NUM && !inParens(r, it) && abs(r[it].right - colR) <= tol }.minByOrNull { abs(r[it].right - colR) }
                ?: r.indices.filter { cl(r[it]) == Layout.Cls.NUM && abs(r[it].right - colR) <= 1.5f * mh }.minByOrNull { abs(r[it].right - colR) }
            if (vi == null) null else r to vi
        }

        // pairing in two passes: first only name lines with an anchor (they determine the offset), then remaining names with remaining values
        val ny = nameRows.map { r -> r.map { it.cy }.average().toFloat() }
        val vy = valRows.map { it.first[it.second].cy }
        // names whose own data line carries a qualitative result (“negativ”, “+ positiv”) do not take part in the
        // number pairing; otherwise, lacking a number, they would get the number of the adjacent line
        val dataLines0 = Layout.lines(valueZone, 0.55f, mh)
        fun qualLine(ni: Int): Boolean {
            val dl = dataLines0.minByOrNull { l -> abs(l.map { it.cy }.average().toFloat() - ny[ni]) } ?: return false
            if (abs(dl.map { it.cy }.average().toFloat() - ny[ni]) > 0.6f * mh) return false
            val toks = dl.dropWhile { cl(it) == Layout.Cls.BOX && it.text != "-" }
            if (toks.isEmpty() || toks.indices.any { standalone(toks, it) && abs(toks[it].right - colR) <= tol }) return false
            return (minOf(2, toks.size) downTo 1).any { k -> QUALV.matches(toks.take(k).joinToString(" ") { it.text }.lowercase()) && toks[0].text != "-" && toks[0].text != "+" }
        }
        val qualIdx = nameRows.indices.filter { anchorLen(nameRows[it], mh) > 0 && qualLine(it) }.toSet()
        val anchoredIdx = nameRows.indices.filter { anchorLen(nameRows[it], mh) > 0 && it !in qualIdx }
        val pairs = ArrayList<Pair<Int, Int>>()
        BefundParser.pairRows(anchoredIdx.map { ny[it] }, vy, mh).forEach { (a, v) -> if (a >= 0 && v >= 0) pairs += anchoredIdx[a] to v }
        val freeN = nameRows.indices.filter { it !in anchoredIdx && it !in qualIdx }
        val freeV = vy.indices.filter { v -> pairs.none { it.second == v } }
        if (freeN.isNotEmpty() && freeV.isNotEmpty())
            BefundParser.pairRows(freeN.map { ny[it] }, freeV.map { vy[it] }, mh).forEach { (a, v) -> if (a >= 0 && v >= 0) pairs += freeN[a] to freeV[v] }
        pairs.sortBy { ny[it.first] }
        val out = ArrayList<BefundRow>()
        for ((ni, vj) in pairs) {
            if (ni < 0 || vj < 0) continue
            val nr = nameRows[ni]; val (vrow, vi) = valRows[vj]
            val e = anchorLen(nr, mh)
            val before = vrow.subList(0, vi).lastOrNull()
            val box = before?.takeIf { cl(it) in setOf(Layout.Cls.BOX, Layout.Cls.DASH) && vrow[vi].left - it.right < 3f * mh &&
                    vrow.getOrNull(vi - 2)?.let { p -> cl(p) == Layout.Cls.NUM } != true }
                ?: nr.lastOrNull { cl(it) == Layout.Cls.BOX && it.left > (nr.getOrNull(maxOf(e, 1) - 1)?.right ?: 0f) }
            // flag box AFTER the value (value · flag · reference, e.g. “35 - 40 - 130” or “52 + < 50”): only if a complete
            // reference still follows, otherwise the dash would be part of a range
            val after = vrow.getOrNull(vi + 1)?.takeIf { box == null && cl(it) in setOf(Layout.Cls.BOX, Layout.Cls.DASH) && it.left - vrow[vi].right < 8f * mh }
                ?.takeIf { a ->
                    val rest = vrow.subList(vi + 2, vrow.size).filter { cl(it) in setOf(Layout.Cls.NUM, Layout.Cls.OP, Layout.Cls.DASH) }
                    val nums = rest.count { cl(it) == Layout.Cls.NUM }
                    (cl(a) == Layout.Cls.BOX && a.text != "-") || (rest.firstOrNull()?.let { cl(it) == Layout.Cls.NUM || cl(it) == Layout.Cls.OP } == true &&
                        (nums >= 2 && rest.any { cl(it) == Layout.Cls.DASH } || rest.first().text.first() in "<>≤≥" || cl(rest.first()) == Layout.Cls.OP ||
                            // lower and upper limit in separate columns without a dash („145  -  mg/dl  174  364“): the dash
                            // cannot open a range, so it is the low flag
                            (rest.size == 2 && nums == 2)))
                }
            // censored value: “<”/“>” directly before the value belongs to the value, not to the reference (“< 0.2  ( < 0.5 )”)
            val opTok = vrow.getOrNull(vi - 1)?.takeIf { it.text in setOf("<", ">", "≤", "≥", "<=", ">=") && vrow[vi].left - it.right < 1.5f * mh }
            val flagTok = box ?: after
            val flag = when (flagTok?.text) { null, "*" -> ""; "+", "++", "+++", "H", "↑" -> "+"; else -> "-" }
            val others = vrow.filterIndexed { i, w -> i != vi && w !== flagTok && w !== opTok }
            // running text right of the value: several longer words (a truncated unit such as “mmol” is not running text)
            if (others.count { cl(it) == Layout.Cls.TEXT && it.text.count { c -> c.isLetter() } >= 4 } >= 2) continue
            val knownUnit = others.filter { cl(it) == Layout.Cls.UNIT }.joinToString(" ") { it.text }
            val unit = knownUnit.ifEmpty {
                others.lastOrNull { w ->
                    cl(w) == Layout.Cls.TEXT &&
                        w.text.any(Char::isLetter) &&
                        w.text.length in 2..8 &&
                        w.left > vrow[vi].right &&
                        !w.text.endsWith(":") &&
                        !CODE.matches(w.text) &&
                        w.text.trimEnd(':', '.').lowercase() !in NON_UNIT_WORDS
                }?.text.orEmpty()
            }
            val refRaw = others.filter { cl(it) in setOf(Layout.Cls.NUM, Layout.Cls.OP, Layout.Cls.DASH) }.joinToString(" ") { it.text.replace(" ", "") }
                .replace(Regex("""\s*[–—−]\s*"""), " - ").trim()
            val ref = if (refRaw.any { it.isDigit() }) BefundParser.fixRef(refRaw).first else ""
            val anchored = e > 0
            val nameToks = if (anchored) nr.subList(codeLen(nr), e) else nr.filter { clsOf(it) != Layout.Cls.BOX }
            val name = nameToks.joinToString(" ") { it.text }.replace("( ", "(").replace(" )", ")").trim()
            // without an anchor only complete lines (new parameter); name ≤ 8 words
            if (!anchored && (ref.isEmpty() || knownUnit.isEmpty() || NON_PARAM_NAME.containsMatchIn(name) ||
                    nameToks.size > 8 || name.count { it.isLetter() } < 3 || name.endsWith(":") ||
                    abs(ny[ni] - vy[vj]) > 0.8f * mh)) continue
            var value = vrow[vi].text
            var flag2 = flag
            // flag box merged with the value (“4183” = “+” 183): word starts clearly left of the value column
            val otherRef = othersRef(vrow, vi)
            if (value.length >= 2 && value[0] in "4tT+-_=" && value[1].isDigit() &&
                !prefersDecimalOverGluedBox(value, otherRef) &&
                (vrow[vi].left < colL - 0.8f * mh ||
                    (vrow[vi].left < colLmed - 0.6f * mh && boxPlausible(value, otherRef)))
            ) {
                flag2 = if (value[0] in "4tT+") "+" else "-"
                value = value.drop(1)
            }
            if (opTok != null && value.first() !in "<>≤≥") value = opTok.text.take(1) + value
            val v = BefundParser.normValue(value)
            out += BefundRow(seite, name, v, flag2, ref, unit, if (v != vrow[vi].text) vrow[vi].text else "")
        }
        // anchor without a number: qualitative result in the same line of the data zone (“nicht nachg.”, “homozygot”, “negativ”, “+”)
        val pairedNames = pairs.filter { it.second >= 0 }.map { it.first }.toSet()
        val dataLines = Layout.lines(valueZone, 0.55f, mh)
        for (ni in anchoredIdx + qualIdx) {
            if (ni in pairedNames) continue
            val nr = nameRows[ni]; val e = anchorLen(nr, mh)
            val dl = dataLines.minByOrNull { l -> abs(l.map { it.cy }.average().toFloat() - ny[ni]) } ?: continue
            if (abs(dl.map { it.cy }.average().toFloat() - ny[ni]) > 0.6f * mh) continue
            // specimen column (single capital letter such as “E”, “S”) at the end of the line is not part of the result
            val dl2 = dl.dropLastWhile { it.text.length == 1 && it.text[0].isUpperCase() && it.text != "U" }
            // flag before the result (“+ positiv”)
            val fl = dl2.firstOrNull()?.takeIf { cl(it) == Layout.Cls.BOX && it.text != "-" }
                ?: nr.drop(e).lastOrNull { cl(it) == Layout.Cls.BOX && it.text != "-" }
            val flagged = fl != null
            val toks = if (fl != null && dl2.firstOrNull() === fl) dl2.drop(1) else dl2
            if (toks.isEmpty() || toks.size > 5) continue
            // result = longest beginning (1–2 words) that is qualitative; rest = reference (“negativ”, “nicht reaktiv”) or empty
            val k = (minOf(2, toks.size) downTo 1).firstOrNull { k -> QUALV.matches(toks.take(k).joinToString(" ") { it.text }.lowercase()) } ?: continue
            val txt = toks.take(k).joinToString(" ") { it.text }
            val rest = toks.drop(k).joinToString(" ") { it.text }.trim('(', ')', ' ')
            if (rest.isNotEmpty() && !QUALV.matches(rest.lowercase()) && !QREF.matches(rest.lowercase())) continue
            val name = nr.subList(codeLen(nr), e).joinToString(" ") { it.text }.replace("( ", "(").replace(" )", ")").trim()
            out += BefundRow(seite, name, txt, if (flagged) "+" else "", rest, "")
        }
        return out.sortedBy { r -> nameRows.indexOfFirst { nr -> nr.joinToString(" ") { it.text }.replace("( ", "(").replace(" )", ")").contains(r.name) }.let { if (it < 0) Int.MAX_VALUE else it } }
    }

    private val QREF = Regex("""^(nicht ?reaktiv|negativ|neg\.?|nicht nachweisbar|nicht nachgewiesen)$""")
    private val QUALV = Regex("""^(neg\w*|pos\w*|nicht\b.*|homozygot|heterozygot|normal|reaktiv|grenzwertig|unauff\w*|\+{1,4}|-)$""")
}
