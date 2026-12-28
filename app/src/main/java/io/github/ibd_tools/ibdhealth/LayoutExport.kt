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
        "auftragsnr", "probennummer", "barcode", "validiert", "freigegeben", "unterschrift", "geschlecht", "alter", "diagnose", "diagnosen", "anamnese", "medikation", "therapie", "mr", "mrs", "ms", "born", "birth", "doctor", "physician", "gender", "sex",
        "dob", "nhs", "mrn", "surname", "forename", "firstname", "lastname", "address", "phone", "insurance", "hospital", "clinic", "ward", "consultant", "requester", "requested", "krankenhaus", "arztpraxis", "anforderer", "auftraggeber",
        "labornummer", "fallnummer", "fallnr", "aufnahmenummer", "wohnhaft", "adresse", "unterzeichnet", "signed", "authorised")
    private val PERSONAL_START = listOf("patient", "geburt", "versichert", "versicherung", "überweis", "einsend")
    /** Results in words. */
    private val RESULTS = setOf("neg", "negativ", "negative", "pos", "positiv", "positive", "nicht", "kein", "keine", "nachweisbar", "nachgewiesen", "nachgew", "nachg", "homozygot", "heterozygot", "wildtyp", "mutation", "reaktiv",
        "grenzwertig", "vorhanden", "normal", "unauffällig", "unauff", "auffällig", "erhöht", "erniedrigt", "vermindert", "hoch", "niedrig", "schwach", "stark", "massenhaft", "vereinzelt", "ja", "nein", "detected", "high", "low", "abnormal",
        "steril", "immun", "immunität", "risiko", "pathologisch", "neu")
    /** Judge a result that is printed beside them; alone they are the result. */
    private val MARKS = setOf("normal", "unauffällig", "unauff", "auffällig", "erhöht", "erniedrigt", "vermindert", "hoch", "niedrig", "high", "low", "abnormal", "pathologisch", "grenzwertig")
    /** Markings in letters; never shown, not even as a pattern. */
    private val FLAGS = setOf("h", "l", "n", "a", "hh", "ll", "aa", "hi", "lo", "hl", "lh", "krit", "crit", "critical", "kritisch", "abn", "abnl", "path", "patho", "pp", "panik", "panic", "alarm", "elevated", "raised", "decreased")
    /** Would tell sex, age or pregnancy. */
    private val GROUPS = setOf("männer", "männlich", "mann", "frauen", "weiblich", "frau", "herr", "kinder", "kind", "erwachsene", "schwangere", "schwangerschaft", "ssw", "follikelphase", "lutealphase", "ovulation", "postmenopause",
        "postmenopausal", "menopause", "zyklus", "prostata", "male", "female", "men", "women", "children", "pregnancy")
    /** The name alone tells a medication, an infection, a gene or the sex; hidden until the user releases it, together with the rest of its line. */
    private val SENSITIVE = Regex("""mab(?:$|\W)|tinib|spiegel|trough|(?:^|\W)ada(?:$|\W)|hiv|p24|hcv|hav|hbv|(?:^|\W)h[de]v(?:$|\W)|hb-?[sc](?:$|\W|ag|ak)|hbe(?:$|\W|ag|ak)|hb-e|b-?[sce]-a|b-(?:core|surface)|hepatitis|""" +
        """virus|viral|cmv|ebv|evb|ebna|vca|vzv|hsv|hpv|cytomegal|zytomegal|epstein|masern|measles|röteln|rubella|varizell|varicella|tbc|(?:^|\W)tb(?:$|\W|\d)|tuberk|tubercul|quantiferon|igra(?:$|\W)|cfp-?10|esat|ifn|syphilis|lues|pallidum|^trep|""" +
        """borreli|chlamyd|gonok|clostrid|difficile|toxin|salmonel|shigel|yersin|campylobact|helicobact|sars|covid|""" +
        """hla|hfe|tpmt|nudt|(?:^|\W)gen(?:$|\W)|genotyp|genetik|genetic|mutation|(?:^|\W)[a-z]\d{2,3}[a-z](?:$|\W)|thiopurin|thioguanin|(?:^|\W)6-?(?:tg|mmp|mp)|purin|methotrexat|sporin|limus|pharmako|""" +
        """prostat|psa(?:$|\W)|hcg|schwanger|pregnan|östradiol|estradiol|progesteron|testosteron|androgen|(?:^|\W)(?:amh|fsh|lh)(?:$|\W)""")
    private fun sensitive(token: String) = token.lowercase().let { SENSITIVE.containsMatchIn(it) || it in GROUPS }
    private val DATE = Regex("""\d{1,4}[./-]\d{1,2}[./-]\d{2,4}""")
    private val VARIANT = Regex("""(?i)^[A-Z]\d+[A-Z]$|\*""")
    private val COMPARATOR = Regex("""^[<>≤≥]=?""")
    private val CLEAR_UNITS = setOf("s", "sec", "sek", "sekunden", "fl", "pg")
    private val ATTACHED = Regex("""^([<>≤≥]=?)?[^\p{L}\d]*(\p{L}*)[^\p{L}\d]*(\d[\d.,:/^–-]*)([^\p{L}\d]*)(\p{L}*)[^\p{L}\d]*$""")
    private val NUMBER_UNIT = Regex("""^[<>≤≥+\-–]*(\d[\d.,]*)(\D.*)$""")
    private val PLUS = Regex("""^\(?\++\)?$|^[1-4]\+$""")
    private val LIMITS = setOf("bis", "ab", "unter", "über", "kleiner", "größer")
    private val EDGE = charArrayOf('(', ')', '[', ']', ',', ';', ':', '.', '"', '\'', '„', '“', '*', '#', '!', '?', '|', '•')

    /** Words that may be shown; made only from the tables that come with the app, never from what the user added. */
    class Vocabulary(names: List<String>, units: List<String>) {
        // A name that tells too much gives none of its words: „Gold“ and „Spiegel“ occur only in such names
        private val tokens = names.map { n -> n.split(Regex("\\s+")).map(::core).filter { it.isNotEmpty() } }.filter { t -> t.none(::sensitive) }
        val words: Set<String> = tokens.flatten().map { it.lowercase() }.filterTo(HashSet()) { w -> w.length > 1 && w.any(Char::isLetter) && w !in RESULTS && !VARIANT.containsMatchIn(w) }
        /** Single letters mean something only after their word, as in „Vitamin D“. */
        val pairs: Set<Pair<String, String>> = tokens.flatMapTo(HashSet()) { t -> t.zipWithNext { a, b -> a.lowercase() to b } }
        val units: Set<String> = units.flatMap { it.split(' ') }.map(::core).filterTo(HashSet()) { u -> u == "%" || u == "‰" || u.any(Char::isLetter) && u.lowercase() !in RESULTS && !VARIANT.containsMatchIn(u) }
        private val lowerUnits = this.units.filter { it.length > 1 }.mapTo(HashSet()) { it.lowercase() }
        fun unit(c: String) = c in units || c.length > 1 && c.lowercase() in lowerUnits
        /** A unit that is not also an ordinary word such as „Stuhl“ or „Index“. */
        fun clearUnit(c: String) = unit(c) && (c.any { it in "/%‰^" } || c.lowercase() in CLEAR_UNITS)
        /** Known word, or a compound such as „GOT/AST“ of which every part is known. */
        fun known(c: String, released: Set<String> = emptySet()): Boolean {
            fun one(x: String) = x.lowercase().let { it in words || it in released }
            if (one(c)) return true
            val parts = c.split(Regex("""(?<=[/()+,:;=-])|(?=[/()+,:;=-])""")).filter { it.isNotEmpty() }
            return parts.size > 1 && parts.any(::letters) && parts.all { x -> !letters(x) && !digits(x) || one(x) }
        }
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

    private fun value(s: String) = digits(s) && !letters(s) && !DATE.containsMatchIn(s)
    private fun result(s: String) = core(s).lowercase() in RESULTS
    private fun numberWithUnit(s: String, v: Vocabulary) = NUMBER_UNIT.find(s)?.takeIf { v.unit(core(it.groupValues[2])) }

    /** The row without markings such as „H“, „42,3H“, „↑“ or „!“, before anything is decided from it: a value out of range must take the same way as any other. */
    private fun unflag(r: List<RawWord>, v: Vocabulary): List<RawWord> {
        val plain = r.mapIndexed { k, w ->
            val m = ATTACHED.find(w.text.trim()); val c = core(w.text)
            if (m == null || !letters(w.text) || v.known(c) || numberWithUnit(w.text.trim(), v) != null) return@mapIndexed w
            val (cmp, pre, n, sep, post) = m.destructured
            fun mark(s: String) = s.isEmpty() || s.lowercase().let { it in FLAGS || it in RESULTS }
            // „17-OH“ is part of a name, „42,3xy“ is not
            if (!mark(pre) || !(mark(post) || pre.isEmpty() && sep.none { it in "-(" } && !n.endsWith('-'))) return@mapIndexed w
            val at = w.text.indexOf(n); val one = (w.right - w.left) / w.text.length.coerceAtLeast(1)
            w.copy(text = cmp + n, right = w.left + one * (at + n.length))
        }
        // „++“ and „-“ are results where others print „positiv“ and „negativ“
        val worded = if (plain.any { value(it.text) && !PLUS.matches(it.text.trim()) }) plain else plain.mapIndexed { k, w ->
            val t = w.text.trim(); val own = k > 0 && w.left - plain[k - 1].right > 1.2f * (w.bottom - w.top)
            if (plain.take(k).none { result(it.text) } && (PLUS.matches(t) || own && t in setOf("-", "–", "—", "−"))) w.copy(text = "positiv") else w
        }
        val out = ArrayList<RawWord>(); var from: Float? = null
        worded.forEachIndexed { k, w ->
            val c = core(w.text); val low = c.lowercase()
            val keep = when {
                letters(w.text) -> !(low in FLAGS && (k == 0 || (core(worded[k - 1].text).lowercase() to c) !in v.pairs)) && !(low in MARKS && worded.take(k).any { result(it.text) })
                digits(w.text) -> true
                else -> w.text.trim().all { it in "-–—−<>≤≥=%‰" }
            }
            if (keep) out += from?.let { w.copy(left = it) } ?: w
            from = startOf(w, from, worded.getOrNull(k + 1)).takeIf { !keep }
        }
        return out
    }
    private fun close(a: RawWord, b: RawWord) = b.left - a.right <= 1.2f * (b.bottom - b.top)
    /** Where [next] begins if [dropped] directly in front of it is left out: its place must not show that something stood there. */
    private fun startOf(dropped: RawWord, from: Float?, next: RawWord?): Float? = if (next != null && close(dropped, next)) from ?: dropped.left else null

    private enum class Row { HEADING, PERSONAL, STRONG, WORDED, NUMBERED, OTHER }
    private fun row(r: List<String>, v: Vocabulary): Row {
        val low = r.map { core(it).lowercase() }; val number = r.any(::value)
        fun personal(c: String) = c.split(Regex("""[^\p{L}]+""")).let { p -> p.any { it in PERSONAL && (it != "ms" || p.size == 1) || PERSONAL_START.any(it::startsWith) } }
        val known = r.any { v.known(core(it)) }
        return when {
            low.count { it in HEADINGS } >= 2 && r.none(::digits) -> Row.HEADING
            low.any(::personal) || r.any { DATE.containsMatchIn(it) || '@' in it } -> Row.PERSONAL
            r.count { (letters(it) || digits(it)) && !result(it) } > MAX_TEXT_WORDS -> Row.OTHER
            number && r.any { v.clearUnit(core(it)) } || r.any { numberWithUnit(it, v) != null } -> Row.STRONG
            known && r.any(::result) -> Row.WORDED
            number && (known || r.any { v.unit(core(it)) }) -> Row.NUMBERED
            else -> Row.OTHER
        }
    }
    /** A known word with a number may also be a surname with a file number: without a unit it counts only inside the table. */
    private fun kinds(rows: List<Row>): MutableList<Kind> {
        val start = rows.indexOfFirst { it == Row.HEADING || it == Row.STRONG }; val end = rows.indexOfLast { it == Row.STRONG }
        return rows.mapIndexedTo(ArrayList()) { i, r -> when (r) {
            Row.HEADING -> Kind.HEADING; Row.PERSONAL -> Kind.PERSONAL; Row.STRONG, Row.WORDED -> Kind.TABLE; Row.OTHER -> Kind.OTHER
            Row.NUMBERED -> if (start >= 0 && i in start..end) Kind.TABLE else Kind.OTHER
        } }
    }

    /** What the place of a word in its row says about it. */
    private class Place(val kind: Kind, val before: String?, val between: Boolean, val ref: Boolean, /** Unit column of a row without a known unit. */ val unitColumn: Boolean,
                        /** Belongs to the name: first cell, before the value. */ val name: Boolean, val afterValue: Boolean,
                        /** Next to a number a word is only a marking. */ val numbered: Boolean, /** Only released words of this row may be shown. */ val closed: Boolean, val resultRow: Boolean)

    /** [released]: words (lower case) the user has declared harmless. */
    fun lines(pages: List<RawPage>, v: Vocabulary, released: Set<String> = emptySet()): List<Line> = pages.flatMapIndexed { pi, p ->
        val rows = rows(p.words).map { unflag(it, v) }.filter { it.isNotEmpty() }; val types = rows.map { r -> row(r.map { it.text }, v) }; val kinds = kinds(types)
        // Between the results there may be headings of groups; above them stands the patient, anything longer is a remark
        val first = kinds.indexOfFirst { it == Kind.TABLE }; val last = kinds.indexOfLast { it == Kind.TABLE }
        if (first >= 0) for (i in first..last) if (kinds[i] == Kind.OTHER && rows[i].size <= 5 && rows[i].none { digits(it.text) }) kinds[i] = Kind.SECTION
        val col = columns(rows, kinds, v, p.width)
        rows.mapIndexedNotNull { i, r ->
            if (r.all { core(it.text).lowercase() in MARKS }) return@mapIndexedNotNull null   // a marking in a line of its own
            // A comparator is shown only for a reference: below that heading, and with the result to the left of it
            fun ref(w: RawWord) = col.ref != null && i > col.row && kinds[i] != Kind.PERSONAL && w.left in col.ref && col.result != null &&
                (col.result > col.ref.start || r.any { x -> x.left < col.ref.start && (digits(x.text) || result(x.text)) })
            fun isValue(w: RawWord) = value(w.text) || numberWithUnit(w.text.trim(), v) != null
            val valueAt = r.indices.firstOrNull { k -> isValue(r[k]) && col.result != null && i > col.row && r[k].left >= col.result - 0.05f * p.width }
                ?: r.indexOfFirst(::isValue).takeIf { it >= 0 } ?: r.indexOfFirst { result(it.text) }.takeIf { it >= 0 } ?: r.size
            val nameAt = r.indexOfFirst { letters(it.text) && !result(it.text) }
            fun inName(k: Int) = nameAt >= 0 && k in nameAt until valueAt && (nameAt until k).all { close(r[it], r[it + 1]) }
            val numbered = r.any { isValue(it) && !ref(it) }; val hasUnit = r.any { v.unit(core(it.text)) }
            fun unknown(w: RawWord) = core(w.text).let { c -> letters(c) && c.length > 1 && c.lowercase() !in LAYOUT && !result(c) && !v.unit(c) && !v.known(c, released) }
            val closed = r.any { w -> core(w.text).let { sensitive(it) && it.lowercase() !in released && it.lowercase() !in GROUPS } } ||
                (kinds[i] == Kind.SECTION || types[i] != Row.STRONG) && r.take(valueAt).any(::unknown)
            val resultRow = types[i] == Row.STRONG || r.any { isValue(it) } && r.any { v.known(core(it.text)) || v.clearUnit(core(it.text)) }
            val hidden = LinkedHashSet<String>(); val out = StringBuilder(); var end = Float.NEGATIVE_INFINITY; var before: String? = null; var lastResult: RawWord? = null; var from: Float? = null
            r.forEachIndexed { k, w ->
                val between = k > 0 && k < r.lastIndex && digits(r[k - 1].text) && digits(r[k + 1].text) &&
                    // „-“ next to the result is a marking
                    if (col.ref != null) ref(r[k - 1]) && ref(w) else close(r[k - 1], w) && close(w, r[k + 1])
                val unitColumn = kinds[i] == Kind.TABLE && !hasUnit && col.units.any { abs(it - w.left) <= 0.03f * p.width }
                val t = word(w.text.trim(), v, released, Place(kinds[i], before, between, ref(w), unitColumn, inName(k), k > valueAt, numbered, closed, resultRow)) { hidden += it }
                before = core(w.text).lowercase().takeIf { it in v.words }
                if (t == null) { from = startOf(w, from, r.getOrNull(k + 1)); return@forEachIndexed }
                val left = from ?: w.left; from = null
                // „nicht nachweisbar“ must look like „nachweisbar“
                val same = result(w.text) && lastResult?.let { close(it, w) } == true; lastResult = w.takeIf { result(it.text) }
                if (same) { end = w.right; return@forEachIndexed }
                // A unit always starts a column, whether or not a marking stood before it
                val gap = left - end > 1.2f * (w.bottom - w.top) || kinds[i] == Kind.TABLE && k == valueAt + 1 && v.clearUnit(core(w.text))
                if (gap) { if (out.isNotEmpty()) out.append('|'); out.append((100 * left / p.width.coerceAtLeast(1)).toInt().coerceIn(0, 99)).append(':') } else out.append(' ')
                out.append(t); end = w.right
            }
            if (out.isEmpty()) null else Line(pi, (500 * (r[0].top + r[0].bottom) / p.height.coerceAtLeast(1)).toInt().coerceIn(0, 999), out.toString(), hidden.toList())
        }
    }

    /** null: left out. Markings and comparators are, as they would tell whether a value is out of range. */
    private fun word(s: String, v: Vocabulary, released: Set<String>, at: Place, hide: (String) -> Unit): String? {
        if (DATE.containsMatchIn(s)) return "DATUM"
        if (!letters(s)) return when {
            s == "%" || s == "‰" -> s
            !digits(s) -> if (at.between && s.all { it in "-–—−" }) "-" else if (at.ref && COMPARATOR.matches(s)) s else null
            ':' in s -> "WERT"   // titre or time
            else -> (if (at.ref) COMPARATOR.find(s)?.value.orEmpty() else "") + numbers(s)
        }
        val c = core(s); val low = c.lowercase()
        if (low in LAYOUT) return c
        if (at.ref && low in LIMITS) return low
        if (low in RESULTS) return if (at.numbered) null else "WERT"
        if (low in GROUPS) return pattern(c)
        // An unknown word after the value may be a marking in any form, so not even its place is shown
        val unknown = if (at.resultRow && at.afterValue && !digits(c)) null else pattern(c)
        if (low in PERSONAL || at.kind == Kind.PERSONAL || at.kind == Kind.OTHER) return unknown
        if (at.kind == Kind.TABLE && v.unit(c)) return c
        if (c.length == 1) return if (at.before != null && (at.before to c) in v.pairs && !at.closed) c else if (at.name) pattern(c) else null
        if (low in released) return c
        // After the value even a known word may be the name of whoever signed
        if (v.known(c, released) && !at.afterValue && at.kind != Kind.HEADING) return if (at.closed) pattern(c) else c
        numberWithUnit(s, v)?.let { m -> return numbers(m.groupValues[1]) + " " + core(m.groupValues[2]) }
        if (at.unitColumn) v.similarUnit(c)?.let { return "~$it" }
        if (!digits(c)) hide(c)
        return if (at.kind != Kind.TABLE || at.name || at.unitColumn || digits(c)) pattern(c) else null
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
