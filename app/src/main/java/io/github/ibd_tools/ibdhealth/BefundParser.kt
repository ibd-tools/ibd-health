package io.github.ibd_tools.ibdhealth

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** A word read by text recognition, with its box (pixels or points, only relative position matters). */
data class OcrWord(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val cx get() = (left + right) / 2
    val cy get() = (top + bottom) / 2
    val h get() = bottom - top
}

/** A result row as stored in befund_*.csv. */
data class BefundRow(
    val seite: Int,
    val name: String,
    val wert: String,
    val flag: String,        // "+", "-" or ""
    val referenz: String,    // as printed, without parentheses: "20 - 250", "bis 5", "< 1:1000"
    val einheit: String,
    val gelesen: String = "",   // value as text recognition read it, if the parser changed it automatically
    val ziel: String = "",      // target parameter chosen by the user (only for ambiguity/reassignment), otherwise empty
    val korrigiert: String = "", // what RowRepair changed automatically („Name: gelesen → korrigiert; …“), otherwise empty
    val berechnet: String = "",  // calculation, if the app derived the row (ElphDerive), otherwise empty; not read from the report
    // Assignment during import (combined PDFs): collection date (DD.MM.YYYY) and lab of the page, source (file index); kopfGeerbt = date/lab
    // was not on the page itself but comes from the previous page or the default setting
    val abnahme: String = "", val labor: String = "", val quelle: Int = -1, val kopfGeerbt: Boolean = false,
    val manuell: Boolean = false,  // entered by hand (app); ends up as „manuell“ in the abschnitt column
    val uneinig: String = "",     // cross-check (ParserCrossCheck) read something different, otherwise empty; only a hint in the review view
    val uneinigOk: Boolean = false, // user confirmed a flagged row against the printed report; import is blocked until then
    val flagAbgeleitet: Boolean = false, // flag not printed but derived from value and reference (RowRepair)
    val digital: Boolean = false,  // read from the text layer of a PDF, not by text recognition
    val material: String = "",     // specimen other than blood if printed: „Urin“, „Stuhl“, „Liquor“
    val datumGeraten: Boolean = false, // collection date without a matching label on the page; to be confirmed
)

/** Column model of a report page (from the header row); following pages without a header row use that of the first page. */
data class Columns(val th: Double, val xE: Float, val xR: Float, val xEin: Float, val xMat: Float, val wd: Float, val hh: Float)

/** BEFUND: page with a result table; KEIN_BEFUND: cover letter, questionnaire or similar without result structure. */
enum class PageKind { BEFUND, KEIN_BEFUND }

data class BefundPage(
    val abnahme: String, val rows: List<BefundRow>, val warnings: List<String>, val columns: Columns? = null,
    val kind: PageKind = PageKind.BEFUND, val generic: GenericCols? = null,
    val labor: String = "",
    val abnahmeGeraten: Boolean = false,
    /** Dates stand at the rows (patient portals); an empty one must not be filled from the previous page. */
    val rowDates: Boolean = false,
    /** Screen of a patient portal: the previous page may show another day, so a date from there has to be confirmed. */
    val portal: Boolean = false,
)

/**
 * Reads the table of a lab report with the header Ergebnis/Referenzbereich/Einheit/Material from words with positions (photo OCR or rendered PDF).
 * Columns: Name | [checkbox +/-] | Ergebnis | (Referenzbereich) Einheit | Material.
 *
 * Method: the header row (Ergebnis/Referenzbereich/Einheit/Material) fixes the column positions and
 * yields the skew angle of the photo. Rows are grouped by height. A result row has
 * name, gap, value; running text (comments) crosses the column boundaries without a gap and is discarded.
 * The review view catches errors.
 */
object BefundParser {
    private val DASHES = "-−–—"
    private val DATE = Regex("""\d{1,2}\.\d{1,2}\.\d{2,4}""")
    /** Words smaller than this fraction of the header row height count as chart labels/fine print, not as a result row. */
    private const val SMALL_TEXT = 0.55f
    private val STOP = listOf("legende", "mitfreundlichen")

    private fun key(w: OcrWord) = w.text.lowercase().filter { it in 'a'..'z' || it in "äöüß" }

    private val OPEN = mapOf('[' to '(', '{' to '(', '（' to '(', ']' to ')', '}' to ')', '）' to ')')

    /** Read the pages of a report one after another; pages without a header row get the column model of the first. */
    fun parseDocument(pages: List<List<OcrWord>>, firstSeite: Int = 1, force: Set<Int> = emptySet()): List<BefundPage> {
        var model: Columns? = null
        var gen: GenericCols? = null
        return pages.mapIndexed { i, w ->
            var p = parsePage(w, firstSeite + i, model, i in force, gen)
            // Page without its own header row, with an inherited column model: in combined PDFs the model may come from another
            // report. Then the header-free row detection wins if it yields more complete rows.
            val inheritedUsed = (model != null && p.columns === model) || (gen != null && p.generic === gen && GenericParser.findModel(w) == null)
            if (inheritedUsed) {
                val alt = LineParser.parse(w, firstSeite + i)
                if (quality(alt) > quality(p.rows)) p = p.copy(rows = alt, warnings = p.warnings + ParserText.page(firstSeite + i, ParserText.of(ParserText.Msg.COLUMNS_MISMATCH)))
            }
            if (p.columns != null) model = p.columns
            if (p.generic != null) gen = p.generic
            p.copy(labor = LabDetect.detect(w))
        }
    }

    /**
     * Rows from the name-anchor parser (AnchorParser, header-free) instead of from the column models. Date, lab
     * and notes are kept from [old]. A „kein Laborbefund“ page stays that way if the anchors find nothing either; if
     * the anchor finds rows (known parameter names with a value, e.g. short drug level reports), it counts as a report.
     * Exception: donation forms (plasma/blood donation) stay empty, even if there is an Hb value on them, unless the user
     * forces the page ([force], „Trotzdem lesen“).
     * Used by the import path.
     */
    fun withAnchor(old: List<BefundPage>, pages: List<List<OcrWord>>, ap: AnchorParser, firstSeite: Int = 1, force: Set<Int> = emptySet()): List<BefundPage> =
        old.mapIndexed { i, p ->
            if (i !in force && isDonorForm(pages[i]))
                return@mapIndexed BefundPage(p.abnahme, emptyList(), listOf(ParserText.page(firstSeite + i, ParserText.of(ParserText.Msg.DONOR_FORM))),
                    kind = PageKind.KEIN_BEFUND, labor = p.labor)
            // Safeguard: an error in the anchor parser must not abort the import → keep the result of the old parser
            val rows = try { ap.parse(pages[i], firstSeite + i) } catch (e: Exception) {
                return@mapIndexed p.copy(warnings = p.warnings + ParserText.page(firstSeite + i, ParserText.of(ParserText.Msg.ANCHOR_FAILED, e.javaClass.simpleName)))
            }
            if (p.kind == PageKind.KEIN_BEFUND && rows.isEmpty() && i !in force) p
            else p.copy(rows = rows, columns = null, kind = PageKind.BEFUND,
                warnings = p.warnings.filterNot { ParserText.isColumnWarning(it) })
        }

    private val DONOR = Regex("""(?i)^(plasma|blut)?spende(n|r|rin|bogen|termin|fähig|nummer)?$|^plasmaspende\w*$|^blutspende\w*$|^spender\w*$""")

    /** Donation form: at least two words like Plasmaspende/Spender/Spendetermin (a single word can occur in report text). */
    internal fun isDonorForm(words: List<OcrWord>): Boolean =
        words.count { DONOR.matches(it.text.trim().trimEnd(':', ',', '.', ';').replace("-", "")) } >= 2

    /** force: skip page kind detection (user wants to read the page anyway). */
    /** Complete rows (reference with a number, and unit) count fully, half ones partially. */
    internal fun quality(rows: List<BefundRow>): Double =
        rows.sumOf { r -> val ref = r.referenz.any { it.isDigit() }; val u = r.einheit.isNotBlank() && r.einheit.any { it.isLetter() || it == '%' }; if (ref && u) 1.0 else if (ref || u) 0.4 else 0.0 }

    fun parsePage(words: List<OcrWord>, seite: Int, inherited: Columns? = null, force: Boolean = false, inheritedGeneric: GenericCols? = null): BefundPage {
        // normalize bracket confusions of text recognition
        val all = words.filter { it.text.isNotBlank() }
            .map { w -> w.copy(text = w.text.map { OPEN[it] ?: it }.joinToString("")) }
        val hdr = findHeader(all)
        if (hdr == null && inheritedGeneric == null && GenericParser.findModel(all) == null && inherited == null) {
            // without header row: rows from their shape alone (name, gap, value, reference, unit), e.g. calprotectin sheets
            val inl = LineParser.parse(all, seite)
            if (inl.isNotEmpty()) return findDateInfo(all).let { (d, g) -> BefundPage(d, inl, emptyList(), abnahmeGeraten = g) }
        }
        if (hdr == null && !force && inheritedGeneric == null && GenericParser.findModel(all) == null && classify(all, hasModel = inherited != null) == PageKind.KEIN_BEFUND)
            return BefundPage("", emptyList(), listOf(ParserText.page(seite, ParserText.of(ParserText.Msg.NO_REPORT))),
                kind = PageKind.KEIN_BEFUND)
        val cols: Columns
        var ws: List<OcrWord>
        var bodyFrom: Float
        if (hdr != null) {
            val (e0, r0) = hdr
            val hh = e0.h
            fun sameRow(a: OcrWord, b: OcrWord) = abs(a.cy - b.cy) < hh * 2
            // skew angle from the header row (Ergebnis → Material/Einheit/Referenzbereich)
            val far = all.firstOrNull { key(it) == "material" && sameRow(it, e0) }
                ?: all.firstOrNull { key(it) == "einheit" && sameRow(it, e0) } ?: r0
            var th = atan2((far.cy - e0.cy).toDouble(), (far.cx - e0.cx).toDouble())
            if (abs(Math.toDegrees(th)) > 20) th = 0.0
            ws = rotate(all, th)
            val e = rotate(listOf(e0), th)[0]; val r = rotate(listOf(r0), th)[0]
            val ein = ws.firstOrNull { key(it) == "einheit" && abs(it.cy - e.cy) < hh * 2 }
            val mat = ws.firstOrNull { key(it) == "material" && abs(it.cy - e.cy) < hh * 2 }
            val xE = e.left; val xR = r.left
            val xEin = ein?.left ?: (xR + 0.97f * (xR - xE))
            val xMat = mat?.left ?: (xEin + 0.58f * (xR - xE))
            cols = Columns(th, xE, xR, xEin, xMat, e.right - e.left, hh)
            bodyFrom = e.cy + hh * 0.6f
        } else if (inherited != null && inheritedGeneric == null && GenericParser.findModel(all) == null) {
            cols = inherited
            ws = rotate(all, cols.th)
            bodyFrom = Float.NEGATIVE_INFINITY
        } else {
            // other labs: general table detection
            val (rows, gm, warn) = GenericParser.parse(all, seite, inheritedGeneric)
            return findDateInfo(all).let { (d, g) -> BefundPage(d, rows, if (warn.isEmpty()) emptyList() else listOf(warn), null, generic = gm, abnahmeGeraten = g) }
        }
        val wd = cols.wd; val xE = cols.xE; val xR = cols.xR; val xEin = cols.xEin; val xMat = cols.xMat
        val tol = 0.35f * wd

        // margin text (rotated, e.g. „Diesen Befund können Sie ablegen …“ at the punched edge): tall, narrow words
        val body = ws.filter { it.cy > bodyFrom }
            .flatMap { splitBoxFromValue(it, xE, wd, tol) }
            .filter { !(it.text.count { c -> c.isLetter() } >= 4 && it.h > 2.0f * (it.right - it.left)) }
            // Chart labels (electrophoresis curve, legend, axis digits) are much smaller than the table font
            // (header row height); otherwise they yield junk rows and push the row tolerance so far down that rows below the chart fall apart.
            .filter { it.h >= SMALL_TEXT * cols.hh || it.text.none { c -> c.isLetterOrDigit() } }
            .sortedBy { it.cy }
        val mh = body.filter { it.h >= 0.6f * cols.hh && it.text.any { c -> c.isLetterOrDigit() } }.map { it.h }.sorted()
            .let { if (it.isEmpty()) cols.hh else it[it.size / 2].coerceIn(0.6f * cols.hh, 1.5f * cols.hh) }
        class Row(var cy: Float, val w: MutableList<OcrWord>)
        fun cluster(list: List<OcrWord>): List<Row> {
            val rs = ArrayList<Row>()
            for (w in list.sortedBy { it.cy }) {
                val last = rs.lastOrNull()
                if (last != null && abs(w.cy - last.cy) <= 0.6f * mh) {
                    last.w += w
                    last.cy += (w.cy - last.cy) / last.w.size
                } else rs += Row(w.cy, mutableListOf(w))
            }
            return rs
        }
        // In print (and in photos with perspective) the name column and result columns are often offset against each other by
        // half to a whole line. So group them into rows separately and pair them in order with a common offset,
        // not by smallest distance.
        fun isBox(w: OcrWord) = w.text.length <= 3 && w.text.none { it.isLetterOrDigit() } || w.text in setOf("H", "L", "↑", "↓")
        val nameZone = body.filter { it.left < xE - 1.1f * wd || (it.left < xE - tol && !isBox(it)) }
        val nameSet = nameZone.toHashSet()
        val valueRows = cluster(body.filter { it !in nameSet }).filter { r -> r.w.any { it.left >= xE - tol && it.left < xR - tol } && r.w.any { it.text.any { c -> c.isLetterOrDigit() } } }
        val nameRows = cluster(nameZone)
        val rows = pairRows(nameRows.map { it.cy }, valueRows.map { it.cy }, mh).map { (ni, vi) ->
            val ws2 = ArrayList<OcrWord>()
            if (ni >= 0) ws2 += nameRows[ni].w
            if (vi >= 0) ws2 += valueRows[vi].w
            Row(if (ni >= 0) nameRows[ni].cy else valueRows[vi].cy, ws2)
        }

        val out = ArrayList<BefundRow>()
        for (row in rows) {
            val line = row.w.sortedBy { it.left }
            val text = line.joinToString("") { it.text }.filter { it.isLetter() }.lowercase()
            if (STOP.any { text.startsWith(it) } || (text.startsWith("labor") && "mvz" in text)) break  // legend, closing or lab footer
            val rh = line.map { it.h }.sorted().let { it[it.size / 2] }
            val name = ArrayList<String>(); val value = ArrayList<String>()
            val refp = ArrayList<String>(); val unit = ArrayList<String>()
            var flag = ""
            var state = "name"
            var prev: OcrWord? = null
            var firstVal: OcrWord? = null
            var firstValPrev: OcrWord? = null
            for (w in line) {
                val l = w.left
                if (l < xE - 1.1f * wd) { name += w.text; prev = w; continue }
                if (l < xE - tol) {
                    val t0 = w.text
                    if (t0.length <= 3 && t0.none { it.isLetterOrDigit() } || t0 in setOf("H", "L", "↑", "↓")) {
                        flag = when {
                            '+' in t0 || t0 == "H" || t0 == "↑" -> "+"
                            t0.any { it in DASHES } || t0 == "L" || t0 == "↓" -> "-"
                            else -> flag
                        }
                        continue                    // checkbox does not count for the word gap
                    }
                    name += w.text; prev = w; continue
                }
                val t = w.text
                if (state == "name" || state == "val") {
                    if ('(' in t || l >= xR - tol) state = "ref"
                    else {
                        if (state == "name") { firstVal = w; firstValPrev = prev; state = "val" }
                        value += t; prev = w; continue
                    }
                }
                if (state == "ref") {
                    if (')' in t) {
                        refp += t.substringBefore(')')
                        val rest = t.substringAfter(')')
                        if (rest.isNotBlank()) unit += rest
                        state = "unit"; continue
                    }
                    if (l >= xEin - 0.15f * wd && refp.none { '(' in it } && !t.contains('(')) state = "unit"
                    else { refp += t; continue }
                }
                if (state == "unit") {
                    if (l >= xMat - tol) { state = "mat"; continue }
                    unit += t
                }
            }
            val v = value.joinToString(" ").trim()
            val nm = name.joinToString(" ").trim()
            if (v.isEmpty() || nm.isEmpty() || nm.lowercase().startsWith("vorwert")) continue
            if (!plausibleValue(v)) continue                                       // running text/comment, not a measured value
            val fv = firstVal; val pv = firstValPrev
            if (fv != null && pv != null && fv.left - pv.right < 1.2f * rh) continue   // running text
            val refRaw = refp.joinToString(" ").replace("(", " ").replace(Regex("""\s*[–—−]\s*"""), " - ")
                .replace(Regex("""\s+"""), " ").trim()
            val (ref, unitRest) = fixRef(refRaw)
            val unitText = unit.joinToString(" ").trim().ifEmpty { unitRest }
            // reports of other labs with a similar header row: unit stuck to the value, digits in the unit column, date/running text as „value“
            if (Regex("""\d+\.\d+\.\d+|(?i)seite""").containsMatchIn(v)) continue
            var v2 = v; var u2 = unitText
            Regex("""^([<>≤≥]?=?\s*\d[\d.,]*)\s+([A-Za-zµ%/^][\w/%µ^.*]*(?:\s\S+)?)$""").find(v)?.let { m ->
                if (m.groupValues[2].any { it.isLetter() } && !plausibleValueQual(m.groupValues[2])) { v2 = m.groupValues[1]; if (u2.isEmpty()) u2 = m.groupValues[2] }
            }
            if (u2.matches(Regex("""\d+\w*"""))) u2 = ""
            val wert = normValue(v2)
            out += BefundRow(seite, nm, wert, flag, ref, u2, if (wert != v2) v2 else "")
        }
        return findDateInfo(ws).let { (d, g) -> BefundPage(d, out, emptyList(), cols, abnahmeGeraten = g) }
    }

    /**
     * Pairs name rows (y values) with result rows in order: common offset δ, cost = distance after offset,
     * unpaired rows cost a penalty. Returns the sequence (name row, result row), −1 = no partner.
     */
    internal fun pairRows(ny: List<Float>, vy: List<Float>, mh: Float): List<Pair<Int, Int>> {
        // Charts (electrophoresis curve) interrupt the table: below them the offset between name and
        // result column can differ from the one above. So split at large gaps and search a separate offset per section.
        val ys = (ny + vy).sorted()
        val cuts = ArrayList<Float>()
        for (i in 1 until ys.size) if (ys[i] - ys[i - 1] > 4f * mh) cuts += (ys[i] + ys[i - 1]) / 2
        val pitch = vy.zipWithNext { a, b -> b - a }.filter { it > 0.8f * mh }.sorted().let { if (it.isEmpty()) 1.6f * mh else it[it.size / 2] }
        val whole = pairSegment(ny, vy, mh, pitch, null)
        if (cuts.isEmpty()) return whole.first
        fun seg(y: Float) = cuts.count { it < y }
        val dGlobal = whole.second
        val out = ArrayList<Pair<Int, Int>>()
        for (k in 0..cuts.size) {
            val ni = ny.indices.filter { seg(ny[it]) == k }; val vi = vy.indices.filter { seg(vy[it]) == k }
            if (ni.isEmpty() && vi.isEmpty()) continue
            pairSegment(ni.map { ny[it] }, vi.map { vy[it] }, mh, pitch, dGlobal).first.mapTo(out) { (a, b) -> (if (a >= 0) ni[a] else -1) to (if (b >= 0) vi[b] else -1) }
        }
        return out
    }

    /**
     * Returns the pairing and the offset found; dRef (offset of the whole page) decides between equally good offsets. Without it a larger
     * offset has to pay: if only some of the names are known, moving all of them by a whole line fits just as well as leaving them.
     */
    private fun pairSegment(ny: List<Float>, vy: List<Float>, mh: Float, pitch: Float, dRef: Float?): Pair<List<Pair<Int, Int>>, Float> {
        if (ny.isEmpty() || vy.isEmpty()) return (ny.indices.map { it to -1 } + vy.indices.map { -1 to it }) to (dRef ?: 0f)
        val skip = 0.8f * pitch; val maxd = 0.7f * pitch
        var best = Double.MAX_VALUE; var bestPath: List<Pair<Int, Int>> = emptyList(); var bestD = dRef ?: 0f
        // No offset (or that of the page), the usual small one of the boxes and whole lines first, because the grid need not contain them
        val near = ny.map { y -> vy.minByOrNull { abs(it - y) }!! - y }.sorted().let { it[it.size / 2] }.takeIf { abs(it) <= 0.5f * pitch }
        val tries = listOfNotNull(dRef ?: 0f, near, (near ?: 0f) + pitch, (near ?: 0f) - pitch) + generateSequence(-1.5f * pitch) { it + 0.25f * mh }.takeWhile { it <= 1.5f * pitch }
        val perPx = 0.05 * minOf(ny.size, vy.size, 10)       // at most half a line for a whole line of offset: below the price of two unpaired rows
        for (d in tries) {
            val n = ny.size; val m = vy.size
            val c = Array(n + 1) { DoubleArray(m + 1) }
            val from = Array(n + 1) { IntArray(m + 1) }          // 0 = diagonal, 1 = name skipped, 2 = value skipped
            for (i in 1..n) { c[i][0] = c[i - 1][0] + skip; from[i][0] = 1 }
            for (j in 1..m) { c[0][j] = c[0][j - 1] + skip; from[0][j] = 2 }
            for (i in 1..n) for (j in 1..m) {
                val dy = abs(vy[j - 1] - ny[i - 1] - d)
                var bc = c[i - 1][j] + skip; var bf = 1
                if (c[i][j - 1] + skip < bc) { bc = c[i][j - 1] + skip; bf = 2 }
                if (dy <= maxd && c[i - 1][j - 1] + dy < bc) { bc = c[i - 1][j - 1] + dy; bf = 0 }
                c[i][j] = bc; from[i][j] = bf
            }
            val total = c[n][m] + (if (dRef == null) perPx * abs(d) else 0.15 * abs(d - dRef) + (if (abs(d - dRef) > 1e-3f) 0.6 * pitch else 0.0))
            if (total < best - 1e-6) {
                best = total; bestD = d
                val path = ArrayList<Pair<Int, Int>>(); var i = n; var j = m
                while (i > 0 || j > 0) when (from[i][j]) {
                    0 -> { path += (i - 1) to (j - 1); i--; j-- }
                    1 -> { path += (i - 1) to -1; i-- }
                    else -> { path += -1 to (j - 1); j-- }
                }
                bestPath = path.reversed()
            }
        }
        return bestPath to bestD
    }

    /**
     * Text recognition sometimes reads the checkbox +/− as a digit and sticks it to the value („4150“ instead of „+“ and „150“).
     * A word that starts left of the result column, reaches into it and consists of a checkbox character plus a number is split.
     */
    private fun splitBoxFromValue(w: OcrWord, xE: Float, wd: Float, tol: Float): List<OcrWord> {
        if (w.left >= xE - tol || w.right <= xE + 0.2f * wd) return listOf(w)
        val m = Regex("""^([+4tT]|[-−–_=])(\d[\d.,]*)$""").find(w.text) ?: return listOf(w)
        val cw = (w.right - w.left) / w.text.length
        val box = OcrWord(if (m.groupValues[1][0] in "+4tT") "+" else "-", w.left, w.top, w.left + cw, w.bottom)
        return listOf(box, OcrWord(m.groupValues[2], w.left + cw, w.top, w.right, w.bottom))
    }

    private val QUAL = listOf("neg", "pos", "nicht", "nachweisbar", "nachgew", "homozygot", "heterozygot", "reaktiv", "grenzwertig", "vorhanden", "normal", "unauff", "ja", "nein", "detected", "negative", "positive")

    /** A measured value has a digit or is a known qualitative result; long texts are comments. */
    internal fun plausibleValue(v: String): Boolean {
        val t = v.trim().lowercase()
        if (t.split(Regex("""\s+""")).size > 10) return false
        if (t.any { it.isDigit() } || t.startsWith("+") || t.startsWith("-")) return true
        return QUAL.any { t.contains(it) }
    }

    private fun plausibleValueQual(t: String) = QUAL.any { t.lowercase().contains(it) }

    private val NUM = """\d[\d.,]*"""

    /**
     * Reference range from the raw text: add a missing hyphen between two numbers („135 145“ → „135 - 145“),
     * „v 60“ → „< 60“, O→0 in numbers, and split off a trailing unit/material („… 4.50 mg/dl S“).
     */
    internal fun fixRef(raw: String): Pair<String, String> {
        var t = ParamMatcher.prepRef(raw.replace(Regex("""(?<=[\d.,])[Oo]|[Oo](?=[\d.,])"""), "0"))
        t = t.replace(Regex("""^[vV«‹]\s*(?=\d)"""), "< ")
        val m = Regex("""^((?:bis|<=?|>=?|≤|≥|ab)?\s*$NUM(?:\s*[-]?\s*$NUM)?)(?:\s+(.*))?$""").find(t) ?: return t to ""
        var core = m.groupValues[1].trim()
        Regex("""^($NUM)\s+($NUM)$""").find(core)?.let { core = "${it.groupValues[1]} - ${it.groupValues[2]}" }
        core = core.replace(Regex("""\s*-\s*"""), " - ").replace(Regex("""^(bis|<=?|>=?|≤|≥|ab)\s*"""), "$1 ").trim()
        val rest = m.groupValues[2].trim().removeSuffix("S").trim()
        // do not take over leftovers that are not a unit (e.g. „(“) as a unit
        val unit = if (rest.isNotEmpty() && rest.any { it.isLetter() } && !rest.contains(Regex("""\d\s*[-]""")) ) rest else ""
        return core to unit
    }

    private fun rotate(ws: List<OcrWord>, th: Double): List<OcrWord> {
        val cs = cos(th).toFloat(); val sn = sin(th).toFloat()
        return ws.map { w ->
            val nx = w.cx * cs + w.cy * sn
            val ny = -w.cx * sn + w.cy * cs
            val hw = (w.right - w.left) / 2; val h2 = w.h / 2
            OcrWord(w.text, nx - hw, ny - h2, nx + hw, ny + h2)
        }
    }

    private val HDR_RESULT = setOf("ergebnis", "ergebnisse", "resultat", "wert", "result", "results")
    private val HDR_REF = setOf("referenzbereich", "referenz", "referenzwert", "referenzwerte", "normbereich", "normalbereich", "sollwert", "reference", "interval", "range")
    private val HDR_UNIT = setOf("einheit", "einheiten", "unit", "units")
    private val NUM_TOKEN = Regex("""^[<>]?\s*\d+(?:[.,]\d+)?$""")
    private val UNIT_TOKEN = Regex("""^(?:%|[A-Za-zµμ]{1,6}/[A-Za-z0-9µμ.*^]{1,6}|[A-Za-zµμ]{0,3}10[*^]\d+/[A-Za-zµμ]{1,3}|fl|pg|mmhg|sec|ratio|iu|mval|mosm)$""", RegexOption.IGNORE_CASE)

    /**
     * Page kind before parsing: result page if at least two of the column headings Ergebnis/Referenz/Einheit are in one
     * row, or (without header row) there are enough rows with a name on the left, number and unit to its right
     * (3, or 1 for following pages with a known column model). Everything else (cover letter, questionnaire) is KEIN_BEFUND.
     */
    internal fun classify(ws: List<OcrWord>, hasModel: Boolean = false): PageKind {
        if (ws.isEmpty()) return PageKind.KEIN_BEFUND
        val heights = ws.map { it.h }.sorted(); val mh = heights[heights.size / 2].coerceAtLeast(1f)
        val rows = ArrayList<MutableList<OcrWord>>(); var cy = 0f
        for (w in ws.sortedBy { it.cy }) {
            if (rows.isNotEmpty() && abs(w.cy - cy) <= 0.6f * mh) { rows.last() += w; cy += (w.cy - cy) / rows.last().size }
            else { rows += mutableListOf(w); cy = w.cy }
        }
        var plausible = 0
        for (r in rows) {
            val line = r.sortedBy { it.left }
            val keys = line.map { key(it) }
            val heads = listOf(HDR_RESULT, HDR_REF, HDR_UNIT).count { set -> keys.any { it in set } }
            if (heads >= 2) return PageKind.BEFUND
            // name (letters) … number … unit, in this order and not as running text (≤ 12 words)
            if (line.size > 12) continue
            val ni = line.indexOfFirst { w -> w.text.count { it.isLetter() } >= 2 && !NUM_TOKEN.matches(w.text) }
            val vi = line.indexOfFirst { NUM_TOKEN.matches(it.text.trim()) }
            if (ni < 0 || vi <= ni) continue
            if (line.drop(vi + 1).any { UNIT_TOKEN.matches(it.text.trim(',', '.', ')', '(')) }) plausible++
        }
        return if (plausible >= (if (hasModel) 1 else 3)) PageKind.BEFUND else PageKind.KEIN_BEFUND
    }

    private fun findHeader(ws: List<OcrWord>): Pair<OcrWord, OcrWord>? {
        for (e in ws.filter { key(it) == "ergebnis" }.sortedBy { it.top }) {
            val r = ws.firstOrNull { key(it) == "referenzbereich" && abs(it.cy - e.cy) < e.h * 2 } ?: continue
            return e to r
        }
        return null
    }

    private val DATE_LABEL = Regex("""^(?:proben?|blut|material)?(?:abnahme|entnahme)(?:datum|zeit|zeitpunkt|tag)?.*|^(?:abgenommen|entnommen)$|^(?:sample|specimen|date)?(?:collected|collection|drawn|taken|dated)(?:date|time|datetime|on)?$""")
    /** Labels of other dates in the head of a report. */
    private val OTHER_LABEL = Regex("""^(?:aus|ge)?druck.*|^print(?:ed|date)?$|^(?:proben?|material)?ein(?:gang|gegangen).*|^(?:befund|berichts?|auftrags?)datum$|^(?:date)?(?:received|receipt|report|reported|issued|authori[sz]ed|registered|requested|ordered)(?:date|on)?$|^(?:validiert|validated|freigabe|freigegeben).*""")
    /** Label of a date in the head of a page, of whichever: collection, receipt, print, birth. */
    internal fun isDateLabel(w: OcrWord): Boolean = key(w).let { DATE_LABEL.matches(it) || OTHER_LABEL.matches(it) || it.startsWith("geb") || it in BIRTH }
    private val BIRTH = setOf("dob", "birth", "born", "dateofbirth", "birthdate")

    /** Date of birth from the profile, if entered; set before a file is read. It and anything before it is never the date of a report. */
    @Volatile internal var knownBirth: java.time.LocalDate? = null

    internal fun findDate(ws0: List<OcrWord>, today: java.time.LocalDate = java.time.LocalDate.now()): String = findDateInfo(ws0, today).first

    /** Dates of three words need them side by side, but text may arrive in columns: a second pass goes line by line. The order is kept if nothing was joined. */
    private fun rewriteDates(ws: List<OcrWord>): List<OcrWord> {
        val once = EnglishDates.rewrite(ws)
        val byLine = EnglishDates.rewrite(Layout.lines(once).flatten())
        return if (byLine.size == once.size) once else byLine
    }

    /** Collection date: the date closest to a word such as „Abnahme“ or „Entnahmedatum“; otherwise any date on the page, then marked as guessed (true),
     *  as is a date that stands left of that word or behind the label of another date („Printed: …“). */
    internal fun findDateInfo(ws0: List<OcrWord>, today: java.time.LocalDate = java.time.LocalDate.now()): Pair<String, Boolean> {
        // date and time read without a space („01.02.2414:00“) → only the date
        val ws = rewriteDates(ws0.map { w -> Regex("""^(\d{1,2}\.\d{1,2}\.\d{2})\d{1,2}:\d{2}$""").find(w.text.trim())?.let { w.copy(text = it.groupValues[1]) } ?: w })
        // the date of birth („Geb.-Dat. 01.01.1990“) is never the collection date
        val geb = ws.filter { w -> key(w).let { it.startsWith("geb") || it in BIRTH } }
        val all = ws.filter { DATE.matches(it.text.trim(',', ';', ')', '(', ':')) || it.text == EnglishDates.AMBIGUOUS }
        // for each „Geb.“ the nearest date to its right in the same row (unless the date of birth is already inside the Geb. word itself)
        val birth = geb.filter { !DATE.containsMatchIn(it.text) }.mapNotNull { g ->
            all.filter { d -> abs(g.cy - d.cy) < d.h * 1.5f && d.left > g.left }.minByOrNull { it.left }
        }.toSet()
        // Plausibility: valid calendar date, not in the future, after the date of birth, not before 1950.
        // Implausible candidates are dropped; if none remains, the date stays empty (review view marks it red).
        val known = knownBirth
        val born = (birth.mapNotNull { parseIso(normDate(it.text)) } + listOfNotNull(known)).maxOrNull()
        val dates = all.filter { it !in birth }.filter { w ->
            if (w.text == EnglishDates.AMBIGUOUS) return@filter true
            val d = parseIso(normDate(w.text.trim(',', ';', ')', '(', ':'))) ?: return@filter false
            !d.isAfter(today) && d.year >= 1950 && (born == null || d.isAfter(born)) &&
                // „01.02.25“ of someone born in 1925
                (known == null || d != known.plusYears(100) || Regex("""\d{4}""").containsMatchIn(w.text))
        }
        val ab = ws.firstOrNull { DATE_LABEL.matches(key(it)) }
        fun sameLine(a: OcrWord, b: OcrWord) = abs(a.cy - b.cy) < 0.6f * maxOf(a.h, b.h)
        val labels = ws.filter { key(it).let { k -> DATE_LABEL.matches(k) || OTHER_LABEL.matches(k) } }
        fun ofOther(d: OcrWord) = labels.filter { sameLine(it, d) && it.left < d.left }.maxByOrNull { it.left }?.let { !DATE_LABEL.matches(key(it)) } ?: false
        // A date below its label starts at the same place, more or less
        fun isBelow(d: OcrWord) = ab != null && d.cy > ab.cy && !sameLine(d, ab)
        fun isLeft(d: OcrWord) = ab != null && d.left < ab.left - (if (isBelow(d)) 2 * d.h else 0f)
        val d = if (ab != null && dates.isNotEmpty())
            dates.minByOrNull { abs(it.cy - ab.cy) + 0.01f * abs(it.left - (if (isBelow(it)) ab.left else ab.right)) + (if (isLeft(it)) 1e6f else 0f) + (if (ofOther(it)) 1e5f else 0f) }
        else dates.firstOrNull { it.text != EnglishDates.AMBIGUOUS }
        // 03/04/2026 is the collection date, but March or April? Leave it empty, the user enters it
        if (d == null || d.text == EnglishDates.AMBIGUOUS) return "" to false
        return normDate(d.text.trim(',', ';', ')', '(', ':')) to (ab == null || isLeft(d) || ofOther(d))
    }

    /**
     * Only in the value column: typical confusions in numbers (O→0, l/I/|→1, comma→dot, „1 2,3“→„12.3“, „1,250.5“→„1250.5“).
     * Must contain at least one real digit; text („negativ“, „1:1000“) is left untouched.
     * Every change is recorded in BefundRow.gelesen and marked in the review view.
     */
    fun normValue(v: String): String {
        val m = Regex("""^([<>]=?|[≤≥])?\s*([0-9OolI|.,]+(?:\s[0-9OolI|.,]+)*)$""").find(v.trim()) ?: return v
        val body = m.groupValues[2]
        if (body.none { it in '0'..'9' }) return v
        var n = body.map { when (it) { 'O', 'o' -> '0'; 'l', 'I', '|' -> '1'; else -> it } }.joinToString("")
        if (Regex("""^\d{1,2} \d+[.,]\d+$""").matches(n) || Regex("""^\d+(?: \d{3})+$""").matches(n)) n = n.replace(" ", "")
        if (' ' in n) return v
        n = ParamMatcher.ungroup(n).replace(',', '.')
        return m.groupValues[1].replace("≤", "<=").replace("≥", ">=") + n
    }

    private fun parseIso(ddmmyyyy: String): java.time.LocalDate? = try {
        java.time.LocalDate.parse(ddmmyyyy, java.time.format.DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(java.time.format.ResolverStyle.STRICT))
    } catch (e: Exception) { null }

    fun normDate(s: String): String {
        val m = Regex("""(\d{1,2})\.(\d{1,2})\.(\d{2,4})""").find(s) ?: return ""
        var (d, mo, y) = m.destructured
        if (y.length == 2) y = "20$y"
        return "%02d.%02d.%s".format(d.toInt(), mo.toInt(), y)
    }

    // ------------------------------------------------------------ Plausibility check for the review view

    /** Expected checkbox (+/−) from value and reference range; null if undecidable. */
    fun expectedFlag(wert: String, referenz: String): String? {
        val w = wert.trim()
        if (w.startsWith("<") || w.startsWith(">")) return null            // do not evaluate censored values
        val v = Regex("""^[\d.]+$""").find(w)?.value?.toDoubleOrNull() ?: return null
        val ref = ParamMatcher.parseRef(referenz) ?: return null
        if (ref.kind == "range" || ref.kind == "max" || ref.kind == "min") {
            if (ref.lo != null && v < ref.lo) return "-"
            if (ref.hi != null && v > ref.hi) return "+"
            return ""
        }
        return null
    }

    /**
     * The flag says something else than value and reference: the opposite, or outside while the value lies clearly inside. A value on
     * the limit is no contradiction (“5.0 +” with “< 5.0”), and neither is a missing flag.
     */
    fun flagContradicts(wert: String, referenz: String, flag: String): Boolean {
        if (flag != "+" && flag != "-") return false
        val exp = expectedFlag(wert, referenz) ?: return false
        if (exp == flag) return false
        val ref = ParamMatcher.parseRef(referenz)
        return exp.isNotEmpty() || wert.trim().toDoubleOrNull() != (if (flag == "+") ref?.hi else ref?.lo)
    }

    /** Hint for the review view if the checkbox read and the position within the reference range do not match. */
    fun flagWarning(r: BefundRow): String? {
        farOutside(r.wert, r.referenz)?.let { return it }
        val exp = expectedFlag(r.wert, r.referenz) ?: return null
        fun box(f: String) = f.ifEmpty { ParserText.of(ParserText.Msg.EMPTY_BOX) }
        return if (exp != r.flag) ParserText.of(ParserText.Msg.BOX_MISMATCH, box(r.flag), box(exp)) else null
    }

    /** Value outside the reference range by more than a factor of 10: almost always a lost or wrong decimal point. */
    private fun farOutside(wert: String, referenz: String): String? {
        val w = wert.trim()
        val v = w.removePrefix("<").removePrefix(">").trim().replace(',', '.').toDoubleOrNull() ?: return null
        val pr = ParamMatcher.parseRef(referenz)
        val hi = pr?.takeIf { it.kind != "?" }?.hi; val lo = pr?.takeIf { it.kind != "?" }?.lo
        val h = hi; val l = lo
        if (h != null && h > 0 && v > 10 * h) return ParserText.of(ParserText.Msg.TEN_TIMES_ABOVE)
        if (l != null && l > 0 && v > 0 && v < l / 10) return ParserText.of(ParserText.Msg.TENTH_BELOW)
        return null
    }

    // ------------------------------------------------------------ CSV export

    val CSV_HEADER = "abnahme,seite,abschnitt,name,wert,flag,referenz,einheit,ziel,laboratory,report_id"

    private fun csv(s: String): String = if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    fun toCsv(abnahme: String, rows: List<BefundRow>, laboratory: String = rows.firstOrNull()?.labor.orEmpty()): String {
        val reportId = LocalLabImportIdentity.fingerprint(laboratory, abnahme, rows)
        return (listOf(CSV_HEADER) + rows.map { r ->
            listOf(
                abnahme, r.seite.toString(), if (r.manuell) "manuell" else "", r.name, r.wert, r.flag,
                r.referenz, r.einheit, r.ziel, r.labor.ifBlank { laboratory }, reportId,
            ).joinToString(",") { csv(it) }
        }).joinToString("\n") + "\n"
    }
}
