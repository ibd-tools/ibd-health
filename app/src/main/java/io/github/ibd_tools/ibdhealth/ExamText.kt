package io.github.ibd_tools.ibdhealth

import java.time.LocalDate

/**
 * Finds the conclusion and named scores in the recognised text of a report. Only proposals, always shown together with the passage;
 * nothing is derived from a score. When in doubt there is no proposal: a missing one costs a few taps, a wrong one ends up in the history.
 * Pure.
 */
object ExamText {
    data class Suggestion(val score: ExamScore, val value: String, val passage: String) {
        /** Under this name a rejected suggestion is remembered; stored, must never change. */
        val key get() = score.token + "=" + value
    }
    data class Found(val quote: String?, val suggestions: List<Suggestion>)

    private const val QUOTE_CHARS = 300
    private const val SENTENCE_CHARS = 160

    /** [date]: day of the examination. Other dates near a score mean that it may belong to another examination. */
    fun find(text: String, category: DocCategory, date: LocalDate): Found {
        if (category !in ExamResult.CATEGORIES || text.isBlank()) return Found(null, emptyList())
        val r = Reader(text, date)
        return Found(r.quote(), ExamScore.entries.filter { it.category == category }.mapNotNull(r::suggest))
    }

    // All patterns work on text without accents in lower case with plain hyphens (see [Reader]), unless they are listed in CASED

    private val NAMES = mapOf(
        ExamScore.SES_CD to Regex("""(?<![a-z-])ses[ -]{0,3}cd(?![a-z])"""),
        ExamScore.CDEIS to Regex("""(?<![a-z-])cdeis(?![a-z])"""),
        ExamScore.RUTGEERTS to Regex("""(?<![a-z-])rutgeerts?(?![a-z])"""),
        ExamScore.MAYO to Regex("""(?<![a-z])mayo(?![a-z])"""),
        ExamScore.UCEIS to Regex("""(?<![a-z-])uceis(?![a-z])"""),
        ExamScore.PDAI to Regex("""(?<![a-z-])pdai(?![a-z])"""),
        ExamScore.WALL to Regex("""(?<![a-z])(?:darm)?wand(?:dicken?|starke|verdickung)(?![a-z])|(?<![a-z])wall thick(?:ness|ening)|(?<![a-z])bwt(?![a-z])"""),
        ExamScore.IBUS_SAS to Regex("""(?<![a-z-])ibus[ -]{0,3}sas(?![a-z])"""),
        ExamScore.SUS_CD to Regex("""(?<![a-z-])sus[ -]{0,3}cd(?![a-z])"""),
        ExamScore.MUC to Regex("""(?<![a-z])milan ultrasound criteria(?![a-z])"""),
        ExamScore.MARIA to Regex("""(?<![a-z-])maria(?=[ -](?:score|index)(?![a-z]))"""),
        ExamScore.SMARIA to Regex("""(?<![a-z])s-?maria(?![a-z])|(?<![a-z])marias(?=[ -](?:score|index))"""),
        ExamScore.NANCY to Regex("""(?<![a-z-])nancy(?![a-z])"""),
        ExamScore.GEBOES to Regex("""(?<![a-z-])geboes(?![a-z])"""),
        ExamScore.ROBARTS to Regex("""(?<![a-z-])robarts(?![a-z])"""),
    )
    /** Names that are also ordinary words or people's names: only in their own spelling. */
    private val CASED = mapOf(
        ExamScore.MAYO to Regex("""(?<![A-Za-z-])MES(?![A-Za-z])"""),
        ExamScore.BUSS to Regex("""(?<![A-Za-z-])BUSS(?![A-Za-z])"""),
        ExamScore.MUC to Regex("""(?<![A-Za-z-])MUC(?![A-Za-z\d-])"""),
        ExamScore.MARIA to Regex("""(?<![A-Za-z-])MaRIA(?![A-Za-z])"""),
        ExamScore.ROBARTS to Regex("""(?<![A-Za-z-])RHI(?![A-Za-z])"""),
    )
    private val ANY_NAME = Regex(NAMES.values.joinToString("|") { it.pattern })

    /** Larger values are misread or belong to another score of the same name, such as the full Mayo score. Only a filter, never shown. */
    private val HIGHEST = mapOf(ExamScore.SES_CD to 56.0, ExamScore.CDEIS to 44.0, ExamScore.MAYO to 3.0, ExamScore.UCEIS to 8.0, ExamScore.NANCY to 4.0,
        ExamScore.GEBOES to 5.9, ExamScore.WALL to 30.0)
    private val WHOLE = setOf(ExamScore.SES_CD, ExamScore.MAYO, ExamScore.UCEIS, ExamScore.NANCY, ExamScore.SUS_CD)

    /** What may stand between the name and its value. Anything else, and the number may mean something different. */
    private val GAP = Regex("""(?:[\s:=|_)\]]|-(?!\d)|(?:\.\s?){2,}|\((?:\s*0\s*-\s*\d{1,3}\s*|[^()\d\n]{1,60})\)|(?:sub|teil|gesamt)?(?:scores?|index|wert|value)(?![a-z])|""" +
        """(?:gesamt|total|insgesamt|summe|aktuell(?:er)?|currently|current|jetzt|now|heute|today|betragt|betrug|liegt|lag|bei|ist|is|was|war|von|of|at|mit|with|grad|grade|stadium|berechnet|calculated|as|histopatholog(?:y|ical)|histological|endos[kc]op[a-z]*)(?![a-z]))*""")
    /** The bowel segment may stand between the wall thickness and its value. */
    private val WALL_GAP = Regex("""(?:max\.|[^\d.;,<>≤≥]){0,60}""")
    private val NUMBER = Regex("""\d{1,3}(?:[.,]\d{1,2})?""")
    private val GRADE = Regex("""i ?[0-4][ab]?(?![a-z\d])|[0-4][ab]?(?![a-z\d])""")
    /** „i2a nach Rutgeerts“ */
    private val GRADE_FIRST = Regex("""(?<![a-z\d/-])(i[0-4][ab]?)\s*\(?\s*(?:(?:nach|according to|gema(?:ss|ß)|laut|per)\s+)?\(?$""")

    private val COMPARED = Regex("""\s*(?:[<>≤≥]|(?:unter|uber|unterhalb|oberhalb|kleiner|grosser|großer|mindestens|hochstens|maximal|max|bis|ab|below|above|under|over|less|greater|lower|higher|at least|at most|up to)(?![a-z]))""")
    private val WALL_LIMIT = Regex("""[<>≤≥]|\b(?:unter|uber|unterhalb|oberhalb|kleiner|grosser|großer|mindestens|hochstens|bis|ab|below|above|under|over|less|greater|up to|normal|norm)\b""")

    // Directly behind the value
    private val RANGE = Regex("""\s*(?:-|bis|to)\s*i?\d""")
    private val EXPLAINED = Regex("""\s*=|\s*(?:oder|or|und|and)\s+(?:weniger|mehr|kleiner|grosser|großer|niedriger|hoher|less|more|fewer|lower|higher|below|above|greater)""")
    private val UNCLEAR = Regex("""[a-z\d%?]|[.,:]\d|/[a-z]|\s*\(?\s*(?:/|(?:von|of|out of|aus|max[a-z]*\.?)(?![a-z]))\s*(?:max[a-z]*\.?\s*|moglichen\s*|possible\s*)?\d|\s*(?:->|→|>|<|auf|zu|nach|down to)\s*i?\d|""" +
        """\s*[%?]|\s*\(\s*\?|\s*\((?!\s*0\s*-)[^)]*\d|[^\S\n]*[,;+&]?\s*(?:und|and|bzw\.?|oder|or)?\s*i?\d(?!\d?[.)]\s+[a-z])|""" +
        """[^\S\n]*(?:segment|ulz|ulc|erosion|cm|mm|x(?![a-z])|mal(?![a-z])|times|biops|jahr|year|monat|month|woche|week|tag|day|uhr|probe|sample|specimen|stelle|stenos|strict|polyp|patient|abschnitt|areal|quadrant)""")
    private val WALL_UNCLEAR = Regex("""\s*(?:x|/|-|bis|to|auf|→|\?)\s*[\d?]|\s*\(\s*\?""")
    private val NOT_AFTER = Regex("""^[^.]{0,25}\b(?:nicht|not)\b""")
    private val NOT_BEFORE = Regex("""\b(?:kein[a-z]*|nicht|ohne|not|no|without|statt|instead of)\b.{0,20}$""", RegexOption.DOT_MATCHES_ALL)
    /** A second number for another time or another part of the bowel. */
    private val OTHER_TIME = Regex("""\b(?:statt|instead|gegenuber|versus|vs|jetzt|now|nun|aktuell|current|currently|inzwischen|mittlerweile|before|davor|danach|then)\b.*\d|(?:subgrad|untergrad)""", RegexOption.DOT_MATCHES_ALL)
    private const val SEGMENT = """(?:ileum|ileal|ileozokal|ileocec|ileocaec|coecum|zokum|zakum|caecum|cecum|kolon|colon|colic|sigma|sigmoid|rektum|rectum|rektal|rectal|jejun|duoden|anastomos|bauhin|transvers|aszendens|ascend|deszendens|descend|neoterm)"""
    private val PLACE = Regex(SEGMENT)

    /** Goals and explanations of a scale instead of a finding. */
    private val TARGET = Regex("""\b(?:ziel[a-z]*|therapieziele?|behandlungsziele?|targets?|goals?|angestrebt|anzustreben|erwunscht|erwartet|expected|would|could|aim|definiert|definition|defined|cut-?off|grenzwerte?|schwellenwerte?|threshold|normwerte?|referenzwerte?|skala|legende?|scale|range|wenn|falls|if|erlauterung(?:en)?|einteilung|bedeutet|means|interpretationshilfe)\b""")
    private val PRIOR = Regex("""vorbefund|voruntersuch|vorkoloskop|vorendoskop|voraufnahm|vorbericht|vorwert|vorher|vorgeschichte|vorjahr|vorig|vorangegangen|vorausgegangen|altbefund|\balter befund|\bold\b|erstdiagnose|diagnosestellung|at diagnosis|\bbefore\b|\bpre-?treatment|\bvor\s+(?:der\s+|dem\s+)?(?:therap|behandl|umstell|beginn|start|op\b)|\bvu\b|\bvb\b|zuvor|zuletzt|bisher|fruher|damals|ehemal|anamnes|auswart|historisch|vergl|\bvgl|ausgangs(?:wert|befund)|erstbefund|""" +
        """\bletzt[a-z]*\s+(?:unters|kolo|ileo|endo|befund|mrt|sono|gastro|histo|kontroll|wert|score|ses|mayo|uceis|cdeis|rutg)|\bvor\s+(?:\d+|ein[a-z]*|zwei|drei|vier|funf|sechs)\s+(?:jahr|monat|woche|tag)|\bprior\b|\bprevious|\bformer|\bearlier\b|\bcompar|\bhistory\b|\bbaseline\b|\binitial|\blast\b|\bpast\b|\b(?:years?|months?|weeks?) ago\b""")
    private val PRIOR_START = Regex("""^[^a-z]*(?:${PRIOR.pattern})""")
    private val OTHER_ORGAN = Regex("""gallenblase|harnblase|\bblase|bladder|magen|stomach|gastric|aorta|appendi|lymph|\blk\b|lumen|gefass|vessel""")

    private val FULL_MAYO = Regex("""(?:gesamt|total|full|partial|partiell[a-z]*|klinisch[a-z]*|clinical|modified|modifiziert[a-z]*|pan|9-point|6-point)[ -]*(?:score[ -]*)?$""")
    private val FULL_MAYO_AFTER = Regex("""[ -]*(?:score[ -]*)?(?:gesamt|total|partial|partiell|clinic|klinik)""")
    private val FULL_MAYO_ANYWHERE = Regex("""(?:gesamt|total|full|partial|partiell[a-z]*|klinisch[a-z]*|clinical)[ -]*mayo|mayo[ -]*(?:score[ -]*)?(?:gesamt|total|partial|partiell|clinic[ -]*score)|stuhlfrequenz|stool frequency|global assessment|\bpga\b""")

    private const val LEAD = """^[\s\d.)*#•-]*"""
    private const val KIND = """(?:(?:aktuelle[rs]?|abschliessende|zusammenfassende|endoskopische[rs]?|histologische[rs]?|sonographische[rs]?|sonografische[rs]?|current|endoscopic|histological|final) )?"""
    private const val CONCLUSION = """(?:gesamt)?beurteilung|zusammenfassung|schlussfolgerung|conclusions?|impression|interpretation|opinion|summary"""
    private const val FINDINGS = """befunde?|findings?"""
    private const val END = """\s*(?::|$)"""
    private val HEAD_CONCLUSION = Regex("""$LEAD$KIND(?:(?:$FINDINGS)\s*(?:/|und|and|&)\s*)?(?:$CONCLUSION)(?:\s*(?:/|und|and|&)\s*[a-z]+)?$END""")
    private val HEAD_FINDINGS = Regex("""$LEAD$KIND(?:$FINDINGS)$END""")
    /** From here on the text is about the present examination again. */
    private val HEAD_PRESENT = Regex("""$LEAD$KIND(?:$CONCLUSION|$FINDINGS|diagnosen?|diagnosis|ergebnis(?:se)?|results?|scores?|assessment)(?:\s*(?:/|und|and|&)\s*[a-z]+)?$END""")
    private val HEAD_OTHER = Regex("""$LEAD(?:[a-z]*anamnese|indikation|indication|procedere|prozedere|(?:therapie)?empfehlung(?:en)?|therapie|recommendations?|plan|management|histologie|histology|makroskopie|mikroskopie|macroscopy|microscopy|material|medikation|medication|komplikationen|complications?|technik|technique|diagnosen?|diagnosis|scores?|legende|kommentar|comment|vorbefunde?|voruntersuchung(?:en)?|previous [a-z]+|prior [a-z]+)$END""")
    private val SIGNATURE = Regex("""^\W*(?:mit freundlichen|mfg\b|kind regards|yours |prof\.|dr\.|electronically|elektronisch|gez\.|seite \d|page \d)""")

    /** A line such as „Koloskopie vom 12.03.2030:“ says to which examination the lines below belong. */
    private val EXAM = Regex("""koloskop|gastroskop|endoskop|sigmoidoskop|rektoskop|colonoscop|gastroscop|endoscop|sigmoidoscop|histolog|sonogra|ultraschall|ultrasound|\bmr[tie]\b|untersuch|examin|befund|report|bericht|eingriff""")

    private const val LABEL_LINE = """\s*(?:[-•*]\s|\p{Lu}[\p{L} /()-]{1,30}:)"""
    private val NEW_LINE_STARTS = Regex(LABEL_LINE)
    private val DATE_LABEL = Regex("""^\W*(?:datum|date|vom|untersuchungs?datum|untersuchung|examination)""")

    /** A date with what is known of it; several readings where day and month can be mixed up. */
    internal class Dated(private val readings: List<Triple<Int, Int?, Int?>>) {
        fun fits(d: LocalDate) = readings.any { (y, m, day) -> y == d.year && (m == null || m == d.monthValue) && (day == null || day == d.dayOfMonth) }
    }
    private val DATES: List<Pair<Regex, (List<String>) -> Dated?>> = listOf(
        Regex("""(?<![\d.])(\d{1,2})\.\s?(\d{1,2})\.\s?(\d{4}|\d{2})(?!\d)""") to { g -> Dated(listOf(Triple(year(g[3]), g[2].toInt(), g[1].toInt()))) },
        Regex("""(?<!\d)(\d{4})-(\d{2})-(\d{2})(?!\d)""") to { g -> Dated(listOf(Triple(g[1].toInt(), g[2].toInt(), g[3].toInt()))) },
        Regex("""(?<![\d/])(\d{1,2})/(\d{1,2})/(\d{4}|\d{2})(?![\d/])""") to { g -> Dated(listOf(Triple(year(g[3]), g[2].toInt(), g[1].toInt()), Triple(year(g[3]), g[1].toInt(), g[2].toInt()))) },
        Regex("""(?<!\d)(\d{1,2})(?:st|nd|rd|th|\.)?\s?([a-z]{3,9})\.?,?\s((?:19|20)\d{2})(?!\d)""") to { g -> DocSuggest.month(g[2])?.let { Dated(listOf(Triple(g[3].toInt(), it, g[1].toInt()))) } },
        Regex("""(?<![a-z])([a-z]{3,9})\.?\s(\d{1,2})(?:st|nd|rd|th)?,?\s((?:19|20)\d{2})(?!\d)""") to { g -> DocSuggest.month(g[1])?.let { Dated(listOf(Triple(g[3].toInt(), it, g[2].toInt()))) } },
        Regex("""(?<![a-z])([a-z]{3,9})\.?\s((?:19|20)\d{2})(?!\d)""") to { g -> DocSuggest.month(g[1])?.let { Dated(listOf(Triple(g[2].toInt(), it, null))) } },
        Regex("""(?<![\d./])(\d{1,2})[./]((?:19|20)\d{2})(?!\d)""") to { g -> Dated(listOf(Triple(g[2].toInt(), g[1].toInt(), null))) },
        Regex("""(?<!\d)((?:19|20)\d{2})(?!\d)""") to { g -> Dated(listOf(Triple(g[1].toInt(), null, null))) },
    )
    private fun year(s: String) = s.toInt().let { if (s.length == 2) 2000 + it else it }
    internal fun dates(folded: String): List<Dated> {
        var rest = folded; val out = ArrayList<Dated>()
        for ((r, read) in DATES) rest = r.replace(rest) { m -> read(m.groupValues)?.let { out += it; "#".repeat(m.value.length) } ?: m.value }
        return out
    }

    private sealed interface Mention {
        /** No value here, for example a goal or an explanation; says nothing about others. */
        object Nothing : Mention
        /** A number whose meaning is not certain: then no other mention of the score is trusted either. */
        object Doubt : Mention
        class Value(val value: String, val from: Int, val to: Int) : Mention
    }

    private class Reader(private val text: String, private val date: LocalDate) {
        /** Same length as [text], so that positions are valid in all three. */
        private val plain = String(CharArray(text.length) { i -> text[i].let { if (it in "\u2010\u2011\u2012\u2013\u2014\u2212") '-' else if (it in "\u00A0\u202F\t\r") ' ' else it } })
        private val s = DocSearch.fold(plain)
        private val lines: List<IntRange> = ArrayList<IntRange>().also { l -> var a = 0; for (i in 0..s.length) if (i == s.length || s[i] == '\n') { l += a until i; a = i + 1 } }
        private fun lineAt(i: Int): Int = lines.binarySearch { r -> if (i < r.first) 1 else if (i > r.last + 1) -1 else 0 }
        private fun line(n: Int) = s.substring(lines[n])

        // ---- Scores ----

        fun suggest(score: ExamScore): Suggestion? {
            val at = (NAMES[score]?.findAll(s).orEmpty() + CASED[score]?.findAll(plain).orEmpty()).map { it.range }.sortedBy { it.first }.toList()
            if (at.isEmpty() || score == ExamScore.PDAI && ("pouch" !in s || "perian" in s)) return null   // PDAI is also a perianal index
            val values = ArrayList<Mention.Value>()
            for (r in at) when (val m = read(score, r)) { Mention.Doubt -> return null; Mention.Nothing -> {}; is Mention.Value -> values += m }
            val v = values.firstOrNull()?.takeIf { f -> values.all { it.value == f.value } } ?: return null
            if (score == ExamScore.WALL && otherWall(v.value)) return null
            return Suggestion(score, v.value, passage(v.from, v.to))
        }

        private fun read(score: ExamScore, name: IntRange): Mention {
            val end = name.last + 1
            if (score == ExamScore.MAYO) mayo(name)?.let { return it }
            if (score == ExamScore.MARIA && Regex("""(?:simplified|vereinfacht[a-z]*|simple)[ -]*$""").containsMatchIn(before(name.first, 25))) return Mention.Nothing
            if (score == ExamScore.RUTGEERTS) GRADE_FIRST.find(before(name.first, 40))?.let { g ->
                val from = name.first - (before(name.first, 40).length - g.range.first)
                val lead = before(from, 12)
                if (Regex("""(?:[<>≤≥]|\b(?:ab|bis|uber|unter|above|below|from|to))\s*$""").containsMatchIn(lead)) return Mention.Nothing
                if (Regex("""[-/]\s*$|\b(?:oder|or|und|and)\s*$""").containsMatchIn(lead)) return Mention.Doubt
                val more = GAP.matchAt(s, end)!!.range.last + 1
                if (GRADE.matchAt(s, more) != null) return Mention.Doubt
                return checked(score, g.groupValues[1], from, end)
            }
            return if (score == ExamScore.WALL) wall(name.first, end) else plainScore(score, name.first, end)
        }

        private fun before(i: Int, n: Int) = s.substring(maxOf(0, i - n), i)

        /** The endoscopic part only: the full or partial score includes symptoms and has the same name. */
        private fun mayo(name: IntRange): Mention? {
            val after = s.substring(name.last + 1, minOf(s.length, name.last + 40)); val lead = before(name.first, 30)
            if (FULL_MAYO.containsMatchIn(lead) || FULL_MAYO_AFTER.matchAt(after, 0) != null) return Mention.Nothing
            val explicit = s.startsWith("mes", name.first) || Regex("""endos[kc]op[a-z]*[ -]*$""").containsMatchIn(lead) || Regex("""[ -]*(?:score[ -]*)?\(?endos[kc]op""").matchAt(after, 0) != null
            return if (!explicit && FULL_MAYO_ANYWHERE.containsMatchIn(s)) Mention.Doubt else null
        }

        private fun plainScore(score: ExamScore, from: Int, end: Int): Mention {
            val gap = GAP.matchAt(s, end)!!.value; val at = end + gap.length
            val broken = '\n' in gap
            val m = (if (score == ExamScore.RUTGEERTS) GRADE else NUMBER).matchAt(s, at)
            if (m == null || gap.count { it == '\n' } > 1) {
                if (COMPARED.matchAt(s, at) != null) return Mention.Nothing
                val rest = s.substring(end, minOf(lines[lineAt(end)].last + 1, end + 40).coerceAtLeast(end))
                return if (m == null && rest.any(Char::isDigit)) Mention.Doubt else Mention.Nothing
            }
            val to = m.range.last + 1; val tail = s.substring(to, minOf(s.length, to + SENTENCE_CHARS))
            if (broken) {
                // A table read line by line, or a numbered list below a heading
                if (ANY_NAME.containsMatchIn(s.substring(lines[lineAt(from)].first, from)) || Regex("""[.)]\s*\S""").matchAt(tail, 0) != null) return Mention.Doubt
            }
            if (EXPLAINED.matchAt(tail, 0) != null) return Mention.Nothing
            if (RANGE.matchAt(tail, 0) != null) return if (m.value.trimStart('i', ' ') == "0") Mention.Nothing else Mention.Doubt
            if (UNCLEAR.matchAt(tail, 0) != null) return Mention.Doubt
            return checked(score, m.value.replace(" ", ""), from, to)
        }

        private fun wall(from: Int, end: Int): Mention {
            val gap = WALL_GAP.matchAt(s, end)!!.value; val at = end + gap.length
            if (gap.count { it == '\n' } > 1) return Mention.Nothing
            if (WALL_LIMIT.containsMatchIn(gap) || at < s.length && s[at] in "<>≤≥") return Mention.Nothing
            val m = NUMBER.matchAt(s, at) ?: return if (s.substring(end, minOf(lines[lineAt(end)].last + 1, end + 60).coerceAtLeast(end)).any(Char::isDigit)) Mention.Doubt else Mention.Nothing
            val unit = Regex("""\s*mm(?![a-z²])""").matchAt(s, m.range.last + 1) ?: return Mention.Doubt
            if (OTHER_ORGAN.containsMatchIn(gap) || OTHER_ORGAN.containsMatchIn(s.substring(sentenceStart(from), from))) return Mention.Doubt
            val to = unit.range.last + 1
            if (WALL_UNCLEAR.matchAt(s.substring(to, minOf(s.length, to + 20)), 0) != null) return Mention.Doubt
            // The usual limit may follow, a second measurement may not
            val rest = s.substring(to, sentenceEnd(to)).replace(Regex("""\(?\s*(?:norm[a-z]*|ref[a-z]*\.?)?[^\d\w]*[<≤]\s*\d+(?:[.,]\d+)?\s*mm\)?"""), " ")
            if (Regex("""\d\s*[mc]m""").containsMatchIn(rest)) return Mention.Doubt
            return checked(ExamScore.WALL, m.value, from, to)
        }

        /** Another thickness for a part of the bowel anywhere in the report. */
        private fun otherWall(value: String): Boolean = Regex("""$SEGMENT[^\d.;\n]{0,40}(\d{1,3}(?:[.,]\d{1,2})?)\s*mm(?![a-z²])""").findAll(s).any { it.groupValues[1].replace(',', '.') != value }

        /** The checks of the surroundings that are the same for all scores. */
        private fun checked(score: ExamScore, raw: String, from: Int, to: Int): Mention {
            val value = score.clean(raw) ?: return Mention.Doubt
            if (value.toDoubleOrNull()?.let { v -> v > (HIGHEST[score] ?: 200.0) || score in WHOLE && '.' in value } == true) return Mention.Doubt
            val start = sentenceStart(from); val stop = sentenceEnd(to)
            val sentence = s.substring(start, stop); val post = s.substring(to, stop); val section = present(from)
            if (TARGET.containsMatchIn(s.substring(start, from)) || TARGET.containsMatchIn(post)) return Mention.Nothing
            if ((lineAt(section)..lineAt(from)).any { n -> lines[n].first < start && line(n).let { l -> (l.trimEnd().endsWith(":") || l.length <= 40) && TARGET.containsMatchIn(l) } }) return Mention.Nothing
            if (NOT_BEFORE.containsMatchIn(s.substring(start, from)) || NOT_AFTER.containsMatchIn(post)) return Mention.Doubt
            if (OTHER_TIME.containsMatchIn(post) || score != ExamScore.WALL && PLACE.containsMatchIn(post) && post.any(Char::isDigit)) return Mention.Doubt
            if (PRIOR.containsMatchIn(s.substring(section, stop))) return Mention.Doubt
            // „SES-CD 12. Vorbefund“: the word may still belong to the value
            if (PRIOR_START.containsMatchIn(s.substring(stop, minOf(s.length, stop + 25)).substringBefore('\n'))) return Mention.Doubt
            if (dates(sentence).any { !it.fits(date) } || otherExamination(from)) return Mention.Doubt
            return Mention.Value(value, from, to)
        }

        // ---- Structure of the text ----

        /** Whether the punctuation mark at [i] ends a sentence; abbreviations and ordinal numbers do not. */
        private fun ends(i: Int): Boolean {
            if (s[i] !in ".!?" || i + 1 < s.length && !s[i + 1].isWhitespace()) return false
            if (s[i] != '.') return true
            var a = i; while (a > 0 && s[a - 1].isLetter()) a--
            if (i - a in 1..3) return false
            val next = s.substring(i + 1, minOf(s.length, i + 16)).trimStart()
            return !(i > 0 && s[i - 1].isDigit() && (next.firstOrNull()?.isDigit() == true || next.takeWhile(Char::isLetter).let { it.length >= 3 && DocSuggest.month(it) != null }))
        }

        private fun sentenceEnd(from: Int): Int {
            val max = minOf(s.length, from + SENTENCE_CHARS)
            for (i in from until max) {
                if (ends(i)) return i + 1
                if (s[i] == '\n' && (i + 1 == s.length || s[i + 1] == '\n' || NEW_LINE_STARTS.matchAt(plain, i + 1) != null && !DATE_LABEL.containsMatchIn(s.substring(i + 1, minOf(s.length, i + 40))))) return i
            }
            return max
        }

        private fun sentenceStart(at: Int): Int {
            val min = maxOf(0, at - SENTENCE_CHARS)
            for (i in at - 1 downTo min) {
                if (ends(i)) return i + 1
                if (s[i] == '\n' && (s[i + 1] == '\n' || NEW_LINE_STARTS.matchAt(plain, i + 1) != null)) return i + 1
            }
            return min
        }

        private fun aboveIsPrior(n: Int): Boolean = (n - 1 downTo 0).firstOrNull { line(it).isNotBlank() }?.let { line(it) }?.let { it.length <= 80 && PRIOR_START.containsMatchIn(it) } == true

        /** Start of the part about the present examination: the last heading such as „Beurteilung:“, otherwise the whole text. */
        private fun present(at: Int): Int = (lineAt(at) downTo 0).firstOrNull { HEAD_PRESENT.containsMatchIn(line(it)) && !aboveIsPrior(it) }?.let { lines[it].first } ?: 0

        /** The nearest line above that names an examination and its date names another day. */
        private fun otherExamination(at: Int): Boolean {
            for (n in lineAt(at) downTo 0) {
                val l = line(n); val e = EXAM.find(l) ?: continue
                val d = dates(l); if (d.isEmpty()) continue
                if (l.take(e.range.first).any(Char::isLetter) && !l.trimStart().first().isDigit()) continue   // mentioned within a sentence
                return d.none { it.fits(date) }
            }
            return false
        }

        // ---- Passages ----

        private fun clip(from: Int, to: Int): String {
            var a = from; var b = to
            while (a in 1 until to && !text[a - 1].isWhitespace()) a++
            while (b < text.length && b > a + 1 && !text[b].isWhitespace()) b--
            val said = text.substring(a, b).trim().replace(Regex("\\s+"), " ")
            return (if (text.substring(0, a).isNotBlank() && !(a > 0 && text[a - 1] == '\n')) "… " else "") + said + (if (text.substring(b).isNotBlank() && b < text.length && text[b] != '\n') " …" else "")
        }

        /** The words around a value; never cuts the value itself. */
        private fun passage(from: Int, to: Int): String {
            var a = maxOf(sentenceStart(from), from - 40); var b = minOf(maxOf(sentenceEnd(to), to), to + 50)
            while (a < from && !(a == 0 || text[a - 1].isWhitespace())) a++
            while (b in (to + 1) until text.length && !text[b].isWhitespace()) b--
            return clip(a, b)
        }

        /** Conclusion of the report word for word, without one the findings. Null if it is not clear which one is meant. */
        fun quote(): String? {
            for (head in listOf(HEAD_CONCLUSION, HEAD_FINDINGS)) {
                val l = lines.indices.filter { n -> head.containsMatchIn(line(n)) && (n >= 3 || ':' in line(n)) }.mapNotNull { n -> section(n, head) }
                if (l.isNotEmpty()) return l.singleOrNull()
            }
            return null
        }

        private fun section(n: Int, head: Regex): String? {
            val from = lines[n].first + head.find(line(n))!!.value.length
            var last = n
            while (last + 1 < lines.size) {
                val l = line(last + 1)
                if (HEAD_PRESENT.containsMatchIn(l) || HEAD_CONCLUSION.containsMatchIn(l) || HEAD_OTHER.containsMatchIn(l) || SIGNATURE.containsMatchIn(l)) break
                if (l.isBlank() && s.substring(from, lines[last].last + 1).isNotBlank()) break
                last++
            }
            val to = lines[last].last + 1
            if (to <= from || text.substring(from, to).isBlank() || aboveIsPrior(n) || otherExamination(lines[n].first)) return null
            val said = text.substring(from, to).trim().replace(Regex("\\s+"), " ")
            return if (said.length <= QUOTE_CHARS) said else said.take(QUOTE_CHARS).substringBeforeLast(' ') + " …"
        }
    }
}
