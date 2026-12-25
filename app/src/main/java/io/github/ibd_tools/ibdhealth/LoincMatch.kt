package io.github.ibd_tools.ibdhealth

/**
 * Bilingual synonym groups for the LOINC search. Each group contains equivalent terms (a term may consist of several
 * words: then all words must occur). All terms are folded with [LoincCatalog.fold] (ä→a, ß→ss, …).
 * A search word counts as hit if it itself or a term of its group is hit.
 */
object LoincSynonyms {
    private val GROUPS: List<List<String>> = listOf(
        listOf("nuklear", "nukleär", "nuclear"),
        listOf("antinuklear", "antinukleär", "antinuclear", "nuclear antibody", "nuclear ab"),
        listOf("ana", "antinuclear antibodies", "antinuclear antibody", "nuclear ab", "nukleärer antikörper"),
        listOf("ena", "extractable nuclear antigen", "extrahierbare nukleäre antigene"),
        listOf("dsdna", "dna double strand", "dna doppelstrang", "anti dsdna"),
        listOf("antikörper", "antikoerper", "antibody", "antibodies", "ab", "abs", "ak"),
        listOf("protein", "eiweiss", "eiweiß", "prot"),
        listOf("urin", "urine", "ur"),
        listOf("stuhl", "stool", "stl", "faeces", "feces"),
        listOf("serum", "ser"),
        listOf("plasma", "plas", "pl"),
        listOf("blut", "blood", "bld"),
        listOf("vollblut", "whole blood", "wb"),
        listOf("liquor", "csf", "cerebrospinal"),
        listOf("speichel", "saliva", "sal"),
        listOf("hämoglobin", "hemoglobin", "hb", "hgb"),
        listOf("leukozyten", "leukocytes", "wbc"),
        listOf("erythrozyten", "erythrocytes", "rbc"),
        listOf("thrombozyten", "platelets", "plt"),
        listOf("kreatinin", "creatinine"),
        listOf("glukose", "glucose", "glc"),
        listOf("harnstoff", "urea"),
        listOf("harnsäure", "urate", "uric acid"),
        listOf("kalium", "potassium"),
        listOf("natrium", "sodium"),
        listOf("calcium", "kalzium"),
        listOf("schilddrüse", "thyroid"),
        listOf("tsh", "thyrotropin", "thyreotropin"),
        listOf("crp", "c reactive protein", "c reaktives protein"),
        listOf("calprotectin", "kalprotektin"),
        listOf("gesamt", "total"),
    )

    /** Folded term → other equivalent terms (folded). */
    val MAP: Map<String, List<String>> by lazy {
        val m = HashMap<String, LinkedHashSet<String>>()
        for (g in GROUPS) {
            val f = g.map { LoincCatalog.fold(it).trim() }.distinct()
            for (a in f) for (b in f) if (a != b) m.getOrPut(a) { LinkedHashSet() } += b
        }
        m.mapValues { it.value.toList() }
    }

    fun expand(foldedToken: String): List<String> = MAP[foldedToken].orEmpty()
}

/** Token-based search across all fields of a catalog entry (umlaut folding, word/word prefix/substring, synonyms). */
internal object LoincMatch {
    /** Folded, space-separated word lists (with leading and trailing space): main fields and auxiliary fields. */
    class Index(val main: String, val aux: String)

    private fun words(s: String, into: MutableSet<String>) {
        if (s.isEmpty()) return
        val f = LoincCatalog.fold(s)
        var st = -1
        for (i in 0..f.length) {
            val alnum = i < f.length && f[i].isLetterOrDigit()
            if (alnum) { if (st < 0) st = i } else if (st >= 0) { into += f.substring(st, i); st = -1 }
        }
    }

    fun build(e: CatalogEntry): Index {
        val m = LinkedHashSet<String>(); val a = LinkedHashSet<String>()
        for (s in arrayOf(e.code, e.component, e.shortName, e.deComponent, e.longName, e.deLong)) words(s, m)
        for (s in e.synonyms) words(s, a)
        for (s in e.deRelated) words(s, a)
        for (s in arrayOf(e.deSystem, e.system, LoincSearch.systemDe(e.system), e.property, LoincSearch.propertyDe(e.property))) words(s, a)
        a.removeAll(m)
        fun join(s: Set<String>): String {
            val sb = StringBuilder(s.sumOf { it.length + 1 } + 1).append(' ')
            for (w in s) sb.append(w).append(' ')
            return sb.toString()
        }
        return Index(join(m), join(a))
    }

    /** Query: folded search words (>= 2 characters), each with its alternatives (word lists; all words of an alternative must hit). */
    class Query(text: String) {
        val tokens: List<String>
        val alts: List<List<List<String>>>   // per token: alternatives (first = token itself), per alternative: words
        init {
            val s = LinkedHashSet<String>(); words(text, s)
            tokens = s.filter { it.length >= 2 }
            alts = tokens.map { t -> listOf(listOf(t)) + LoincSynonyms.expand(t).map { x -> x.split(' ').filter { it.isNotEmpty() } } }
        }
    }

    private const val EXACT = 1.0
    private const val PREFIX = 0.85
    private const val INFIX = 0.6
    private const val SYN = 0.95
    private const val AUX = 0.92

    private fun wordStrength(blob: String, w: String, allowInfix: Boolean): Double {
        if (blob.indexOf(" $w ") >= 0) return EXACT
        if (w.length < 3) return 0.0
        if (blob.indexOf(" $w") >= 0) return PREFIX
        if (allowInfix && blob.indexOf(w) >= 0) return INFIX
        return 0.0
    }

    private fun altStrength(ix: Index, alt: List<String>, allowInfix: Boolean): Double {
        var worst = 1.0
        for (w in alt) {
            val s = maxOf(wordStrength(ix.main, w, allowInfix), wordStrength(ix.aux, w, allowInfix) * AUX)
            if (s < worst) worst = s
            if (worst == 0.0) return 0.0
        }
        return worst
    }

    /** Mean hit strength (0..1) over all search words, 0 if one occurs nowhere. Infix only with [allowInfix]. */
    fun score(q: Query, e: CatalogEntry, allowInfix: Boolean = true): Double {
        if (q.tokens.isEmpty()) return 0.0
        val ix = e.searchIndex
        var sum = 0.0
        for (i in q.tokens.indices) {
            var best = 0.0
            val al = q.alts[i]
            for (j in al.indices) {
                val s = altStrength(ix, al[j], allowInfix) * (if (j == 0) 1.0 else SYN)
                if (s > best) best = s
                if (best == EXACT) break
            }
            if (best == 0.0) return 0.0
            sum += best
        }
        return sum / q.tokens.size
    }
}
