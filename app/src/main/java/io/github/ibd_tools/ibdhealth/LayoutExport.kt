package io.github.ibd_tools.ibdhealth

import kotlin.math.abs

/**
 * The layout of a lab report as short text without its content, for reporting a report that is not read correctly.
 * Works by permission, not by prohibition: only words from the built-in tables (parameters, units, headings) get through, everything else
 * is replaced by a pattern that does not even show its length. No digit of the report is ever kept. Pure.
 */
object LayoutExport {
    /** Limit of one text field in a CryptPad form. */
    const val PART = 5000
    /** Starts every line, as line breaks may get lost on the way. */
    private const val MARK = "¶"
    private const val MAX_TEXT_WORDS = 14

    private val HEADINGS = setOf("ergebnis", "ergebnisse", "resultat", "wert", "messwert", "referenzbereich", "referenz", "referenzwert", "referenzwerte", "normbereich", "normalbereich", "normwert", "normwerte",
        "sollwert", "einheit", "einheiten", "dimension", "parameter", "analyse", "untersuchung", "bezeichnung", "test", "vorwert", "vorwerte", "material", "methode", "result", "reference", "range", "unit", "units")
    /** Printed on every report; says nothing about the person. */
    private val LAYOUT = HEADINGS + setOf("seite", "von", "befund", "endbefund", "teilbefund", "laborbefund", "befundbericht", "labor", "legende", "abnahme", "abnahmedatum", "entnahme", "entnahmedatum", "eingang",
        "eingangsdatum", "ausgang", "druckdatum", "datum", "uhrzeit", "probe", "probennummer", "auftragsnummer", "patient", "name", "vorname", "geburtsdatum", "geb", "einsender", "page", "report", "date")
    /** A line with one of these is about people: nothing but [LAYOUT] words is kept, and nothing is offered. */
    private val PERSONAL = setOf("patient", "patientin", "pat", "name", "vorname", "nachname", "geb", "geboren", "geburtsdatum", "herr", "herrn", "frau", "straße", "strasse", "str", "plz", "ort", "wohnort", "anschrift", "tel",
        "telefon", "fax", "mail", "email", "versicherung", "versicherungsnummer", "krankenkasse", "kasse", "dr", "prof", "med", "arzt", "ärztin", "praxis", "klinik", "station", "einsender", "überweiser", "auftrag", "auftragsnummer",
        "auftragsnr", "probennummer", "barcode", "validiert", "freigegeben", "unterschrift", "geschlecht", "alter", "diagnose", "diagnosen", "anamnese", "medikation", "therapie", "mr", "mrs", "ms", "born", "birth", "doctor", "physician", "gender", "sex")
    /** Results in words. */
    private val RESULTS = setOf("neg", "negativ", "negative", "pos", "positiv", "positive", "nicht", "kein", "keine", "nachweisbar", "nachgewiesen", "nachgew", "nachg", "homozygot", "heterozygot", "wildtyp", "mutation", "reaktiv",
        "grenzwertig", "vorhanden", "normal", "unauffällig", "unauff", "auffällig", "erhöht", "erniedrigt", "vermindert", "hoch", "niedrig", "schwach", "stark", "massenhaft", "vereinzelt", "ja", "nein", "detected", "high", "low", "abnormal",
        "steril", "immun", "immunität", "risiko", "pathologisch", "neu")
    /** Would tell sex, age or pregnancy. */
    private val GROUPS = setOf("männer", "männlich", "mann", "frauen", "weiblich", "frau", "herr", "kinder", "kind", "erwachsene", "schwangere", "schwangerschaft", "ssw", "follikelphase", "lutealphase", "ovulation", "postmenopause",
        "postmenopausal", "menopause", "zyklus", "prostata", "male", "female", "men", "women", "children", "pregnancy")
    /** The name alone tells a medication, an infection or a gene; hidden until the user releases it. */
    private val SENSITIVE = Regex("""mab(?:$|\W)|hiv|p24|hcv|hav|hb-?[sc](?:$|\W|ag|ak)|hbeag|hb-e|b-?[sce]-a|b-(?:core|surface)|hepatitis|hla|hfe|pallidum|^trep|tpmt|thiopurin|thioguanin|genotyp|pharmako|mutation""")
    private val DATE = Regex("""\d{1,4}[./-]\d{1,2}[./-]\d{2,4}""")
    private val VARIANT = Regex("""(?i)^[A-Z]\d+[A-Z]$|\*""")
    private val COMPARATOR = Regex("""^[<>≤≥]=?""")
    private val LIMITS = setOf("bis", "ab", "unter", "über", "kleiner", "größer")
    private val EDGE = charArrayOf('(', ')', '[', ']', ',', ';', ':', '.', '"', '\'', '„', '“', '*', '#', '!', '?', '|', '•')

    /** Words that may be shown; made only from the tables that come with the app, never from what the user added. */
    class Vocabulary(names: List<String>, units: List<String>) {
        private val tokens = names.map { n -> n.split(Regex("\\s+")).map(::core).filter { it.isNotEmpty() } }
        val words: Set<String> = tokens.flatten().map { it.lowercase() }.filterTo(HashSet()) { w -> w.length > 1 && w.any(Char::isLetter) && w !in RESULTS && w !in GROUPS && !SENSITIVE.containsMatchIn(w) && !VARIANT.containsMatchIn(w) }
        /** Single letters mean something only after their word, as in „Vitamin D“. */
        val pairs: Set<Pair<String, String>> = tokens.flatMapTo(HashSet()) { t -> t.zipWithNext { a, b -> a.lowercase() to b } }
        val units: Set<String> = units.flatMap { it.split(' ') }.map(::core).filterTo(HashSet()) { u -> u == "%" || u == "‰" || u.any(Char::isLetter) && u.lowercase() !in RESULTS && !VARIANT.containsMatchIn(u) }
        private val lowerUnits = this.units.filter { it.length > 1 }.mapTo(HashSet()) { it.lowercase() }
        fun unit(c: String) = c in units || c.length > 1 && c.lowercase() in lowerUnits
        private val shapes: Map<String, String> = this.units.filter { '/' in it && it.first().isLetter() }.sortedWith(compareBy<String> { it.length }.thenByDescending { it }).groupBy(::shape).mapValues { it.value.first() }
        private val slashless = shapes.values.groupBy { shape(it.replace("/", "")) }.filter { it.value.size == 1 }.mapValues { it.value[0] }
        /** The unit [c] was probably misread from, or null if none or several come into question. The result is always from the table. */
        fun similarUnit(c: String): String? {
            if (c.length < 2 || c.length > 12) return null
            val s = shape(c); (shapes[s] ?: slashless[s])?.let { return it }
            return if (s.length < 4) null else shapes.keys.filter { near(s, it) }.singleOrNull()?.let { shapes[it] }
        }
    }

    private enum class Kind { TABLE, HEADING, SECTION, OTHER, PERSONAL }

    /** One printed line: position from the top in thousandths, the text to send, and hidden words that may be the name of a parameter or a heading. */
    data class Line(val page: Int, val y: Int, val text: String, val hidden: List<String>)

    /** Characters that text recognition confuses fall together: „U/l“, „UII“ and „U/1“ are the same. */
    private fun shape(s: String) = s.lowercase().map { when (it) { 'i', '1', '|', '!', '/', '\\' -> 'l'; 'µ', 'μ' -> 'u'; '0' -> 'o'; else -> it } }.joinToString("").replace(Regex("l+"), "l")
    /** At most one character added, missing or different. */
    private fun near(a: String, b: String): Boolean {
        if (abs(a.length - b.length) > 1) return false
        var i = 0; while (i < minOf(a.length, b.length) && a[i] == b[i]) i++
        return if (a.length == b.length) a.drop(i + 1) == b.drop(i + 1) else if (a.length > b.length) a.drop(i + 1) == b.drop(i) else a.drop(i) == b.drop(i + 1)
    }

    /** Where references and units are printed, from the row of headings. */
    private class Columns(val row: Int, val result: Float?, val ref: ClosedFloatingPointRange<Float>?, val units: List<Float>)
    private fun columns(rows: List<List<RawWord>>, kinds: List<Kind>, v: Vocabulary, width: Int): Columns {
        val h = kinds.indexOf(Kind.HEADING); val head = rows.getOrNull(h).orEmpty().filter { core(it.text).lowercase() in HEADINGS }
        fun at(vararg k: String) = head.firstOrNull { w -> core(w.text).lowercase().let { t -> k.any(t::startsWith) } }?.left
        val ref = at("referenz", "norm", "soll", "reference")
        val end = head.map { it.left }.filter { ref != null && it > ref + 0.02f * width }.minOrNull() ?: width.toFloat()
        val units = listOfNotNull(at("einheit", "dimension", "unit")) + rows.indices.filter { kinds[it] == Kind.TABLE }.flatMap { i -> rows[i].filter { v.unit(core(it.text)) && core(it.text).length > 1 }.map { it.left } }
        return Columns(h, at("ergebnis", "resultat", "wert", "messwert", "result"), ref?.let { (it - 0.02f * width)..(end - 0.01f * width) }, units)
    }

    private fun core(s: String) = s.trim().trim(*EDGE)
    private fun letters(s: String) = s.any(Char::isLetter)
    private fun digits(s: String) = s.any(Char::isDigit)

    private fun rows(words: List<RawWord>): List<List<RawWord>> {
        val ws = words.filter { it.text.isNotBlank() }; if (ws.isEmpty()) return emptyList()
        val h = ws.map { it.bottom - it.top }.sorted().let { it[it.size / 2] }.coerceAtLeast(1f)
        val out = ArrayList<MutableList<RawWord>>(); var y = 0f
        for (w in ws.sortedBy { it.top + it.bottom }) {
            val c = (w.top + w.bottom) / 2
            if (out.isNotEmpty() && abs(c - y) <= 0.6f * h) { out.last() += w; y += (c - y) / out.last().size } else { out += arrayListOf(w); y = c }
        }
        return out.map { r -> r.sortedBy { it.left } }
    }

    private fun kind(r: List<String>, v: Vocabulary): Kind {
        val low = r.map { core(it).lowercase() }
        val number = r.any { digits(it) && !letters(it) && !DATE.containsMatchIn(it) }; val unit = r.any { v.unit(core(it)) }
        return when {
            low.count { it in HEADINGS } >= 2 && r.none(::digits) -> Kind.HEADING
            low.any { c -> c.split('.', '/', ':').any { it in PERSONAL } } || r.any { DATE.containsMatchIn(it) || '@' in it } -> Kind.PERSONAL
            r.size > MAX_TEXT_WORDS -> Kind.OTHER
            unit && number || low.any { it in v.words } && (number || low.any { it in RESULTS }) -> Kind.TABLE
            else -> Kind.OTHER
        }
    }

    /** [released]: words (lower case) the user has declared harmless. */
    fun lines(pages: List<RawPage>, v: Vocabulary, released: Set<String> = emptySet()): List<Line> = pages.flatMapIndexed { pi, p ->
        val rows = rows(p.words); val kinds = rows.map { r -> kind(r.map { it.text }, v) }.toMutableList()
        // Between the results there may be headings of groups; anything longer is a remark
        val first = kinds.indexOfFirst { it == Kind.TABLE }; val last = kinds.indexOfLast { it == Kind.TABLE }
        if (first >= 0) for (i in maxOf(0, first - 2)..last) if (kinds[i] == Kind.OTHER && rows[i].size <= 5 && rows[i].none { digits(it.text) }) kinds[i] = Kind.SECTION
        val col = columns(rows, kinds, v, p.width)
        rows.mapIndexedNotNull { i, r ->
            // A comparator is shown only for a reference: below that heading, and with the result to the left of it
            fun ref(w: RawWord) = col.ref != null && i > col.row && kinds[i] != Kind.PERSONAL && w.left in col.ref && col.result != null &&
                (col.result > col.ref.start || r.any { x -> x.left < col.ref.start && (digits(x.text) || core(x.text).lowercase() in RESULTS) })
            fun close(a: RawWord, b: RawWord) = b.left - a.right <= 1.2f * (b.bottom - b.top)
            val hidden = LinkedHashSet<String>(); val out = StringBuilder(); var end = Float.NEGATIVE_INFINITY; var before: String? = null
            r.forEachIndexed { k, w ->
                val between = k > 0 && k < r.lastIndex && digits(r[k - 1].text) && digits(r[k + 1].text) &&
                    // „-“ next to the result is a marking
                    if (col.ref != null) ref(r[k - 1]) && ref(w) else close(r[k - 1], w) && close(w, r[k + 1])
                val unitColumn = kinds[i] == Kind.TABLE && col.units.any { abs(it - w.left) <= 0.03f * p.width }
                val t = word(w.text.trim(), kinds[i], v, released, before, between, ref(w), unitColumn) { hidden += it }
                before = core(w.text).lowercase().takeIf { it in v.words }
                if (t == null) return@forEachIndexed
                val gap = w.left - end > 1.2f * (w.bottom - w.top)
                if (gap) { if (out.isNotEmpty()) out.append('|'); out.append((100 * w.left / p.width.coerceAtLeast(1)).toInt().coerceIn(0, 99)).append(':') } else out.append(' ')
                out.append(t); end = w.right
            }
            if (out.isEmpty()) null else Line(pi, (500 * (r[0].top + r[0].bottom) / p.height.coerceAtLeast(1)).toInt().coerceIn(0, 999), out.toString(), hidden.toList())
        }
    }

    /** null: left out. Flags and comparators are, as they would tell whether a value is out of range. */
    private fun word(s: String, kind: Kind, v: Vocabulary, released: Set<String>, before: String?, between: Boolean, ref: Boolean, unitColumn: Boolean, hide: (String) -> Unit): String? {
        if (DATE.containsMatchIn(s)) return "DATUM"
        if (!letters(s)) return when {
            s == "%" || s == "‰" -> s
            !digits(s) -> if (between && s.all { it in "-–—−" }) "-" else if (ref && COMPARATOR.matches(s)) s else null
            ':' in s -> "WERT"   // titre or time
            else -> (if (ref) COMPARATOR.find(s)?.value.orEmpty() else "") + numbers(s)
        }
        val c = core(s); val low = c.lowercase()
        if (low in LAYOUT) return c
        if (ref && low in LIMITS) return low
        if (low in RESULTS) return "WERT"
        if (low in GROUPS || low in PERSONAL) return pattern(c)
        if (kind == Kind.PERSONAL || kind == Kind.OTHER) return pattern(c)
        if (kind == Kind.TABLE && v.unit(c)) return c
        if (c.length == 1) return if (before != null && (before to c) in v.pairs) c else if (c in "HLNA") null else pattern(c)
        if (low in v.words || low in released) return c
        Regex("""^[<>≤≥+\-–]*(\d[\d.,]*)(\D.*)$""").find(s)?.let { m -> if (v.unit(core(m.groupValues[2]))) return numbers(m.groupValues[1]) + " " + core(m.groupValues[2]) }
        if (unitColumn) v.similarUnit(c)?.let { return "~$it" }
        // Compounds such as „GOT/AST“: every part has to be known
        val parts = c.split(Regex("""(?<=[/()+,:;=-])|(?=[/()+,:;=-])""")).filter { it.isNotEmpty() }
        if (parts.size > 1 && parts.all { x -> !letters(x) && !digits(x) || x.lowercase() in v.words || x.lowercase() in released }) return c
        if (!digits(c) && c.length > 1) hide(c)
        return pattern(c)
    }

    private fun numbers(s: String) = s.trim { !it.isDigit() }.replace(Regex("""\d+"""), "#").replace(Regex("""[^#.,/x^–-]"""), "")
    private fun pattern(s: String) = if (digits(s)) "X#" else if (s.first().isUpperCase()) "Xxxx" else "xxxx"

    /** What to paste, in parts that fit into one field each. */
    fun parts(head: List<String>, lines: List<Line>): List<String> {
        val body = ArrayList<String>()
        for ((p, l) in lines.groupBy { it.page }.toSortedMap()) { body += MARK + head.getOrElse(p) { "Seite ${p + 1}" }; l.mapTo(body) { "$MARK${it.y} ${it.text}" } }
        val out = arrayListOf(StringBuilder())
        for (x in body) { val s = x.take(PART - 20); if (out.last().length + s.length + 1 > PART - 20) out += StringBuilder(); out.last().append(s).append('\n') }
        return if (out.size == 1) listOf(out[0].toString()) else out.mapIndexed { i, s -> "Teil ${i + 1}/${out.size}\n$s" }
    }
}
