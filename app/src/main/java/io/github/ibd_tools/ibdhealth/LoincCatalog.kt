package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.BufferedReader
import java.io.Reader
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.GZIPInputStream

/**
 * Entry of an optional LOINC catalog (table that the user downloads from loinc.org, or the app list loinc.csv).
 * [synonyms] are German names (from mapping.csv). [rank] is the position in a top-2000 list, if present.
 */
data class CatalogEntry(
    val code: String, val component: String = "", val property: String = "", val system: String = "",
    val longName: String = "", val shortName: String = "", val exampleUnits: String = "",
    val synonyms: List<String> = emptyList(), val rank: Int? = null, val source: String = "Katalog",
    /** LOINC SCALE_TYP (Qn, Ord, Nom, …), CLASS, UCUM example units (several with ";") and German designations (empty if unknown). */
    val scale: String = "", val clazz: String = "", val ucum: String = "",
    val deLong: String = "", val deComponent: String = "", val deSystem: String = "",
    val deRelated: List<String> = emptyList(),
) {
    /** Precomputed folded search fields for [LoincSearch.search] / [LoincCatalog.suggest]; built only on first access. */
    internal val searchIndex: LoincMatch.Index by lazy(LazyThreadSafetyMode.PUBLICATION) { LoincMatch.build(this) }
}

/** Unconfirmed suggestion. The user has to check the code themselves. */
data class Suggestion(val code: String, val longName: String, val score: Double, val source: String)

/**
 * Offline catalog. LOINC® is property of the Regenstrief Institute; the table is under the LOINC license
 * (https://loinc.org/license/). When redistributing or displaying it, the following notice is required:
 * „This material contains content from LOINC (http://loinc.org). LOINC is copyright © Regenstrief Institute, Inc.
 * and the Logical Observation Identifiers Names and Codes (LOINC) Committee and is available at no cost under the
 * license at http://loinc.org/license.“ The app ships a laboratory subset (assets/loinc_labor.tsv.gz).
 */
object LoincCatalog {
    const val FILE_NAME = "loinc_katalog.csv"
    const val LICENSE_NOTICE = "Enthält Inhalte von LOINC (http://loinc.org). LOINC ist urheberrechtlich geschützt " +
        "© Regenstrief Institute, Inc. und das LOINC Committee; Nutzung nach der Lizenz unter http://loinc.org/license."

    @Volatile private var cache: List<CatalogEntry>? = null

    /** Delimiter from the header line: semicolon if it occurs more often than comma outside quotes, otherwise comma. */
    fun detectDelimiter(header: String): Char {
        var q = false; var c = 0; var s = 0; var t = 0
        for (ch in header) when {
            ch == '"' -> q = !q
            !q && ch == ',' -> c++
            !q && ch == ';' -> s++
            !q && ch == '\t' -> t++
        }
        return if (t > c && t > s) '\t' else if (s > c) ';' else ','
    }

    /** Reads records (quotes, doubled quotes `""`, line breaks within fields) as a stream. */
    private class Records(private val r: Reader, private val delim: Char) {
        private var peeked = -2
        private fun next(): Int { if (peeked != -2) { val p = peeked; peeked = -2; return p }; return r.read() }
        fun read(): List<String>? {
            val row = ArrayList<String>(); val f = StringBuilder()
            var q = false; var any = false
            while (true) {
                val c = next()
                if (c < 0) { if (!any && f.isEmpty()) return null; row += f.toString(); return row }
                any = true
                val ch = c.toChar()
                when {
                    q && ch == '"' -> { val n = next(); if (n == '"'.code) f.append('"') else { q = false; peeked = n } }
                    ch == '"' && f.isEmpty() -> q = true
                    q -> f.append(ch)
                    ch == delim -> { row += f.toString(); f.setLength(0) }
                    ch == '\r' -> {}
                    ch == '\n' -> { row += f.toString(); return row }
                    else -> f.append(ch)
                }
            }
        }
    }

    fun parse(text: String, source: String = "Katalog"): List<CatalogEntry> = parse(text.reader(), source)

    /** Columns are recognized by header name (case-insensitive); required: LOINC_NUM. A valid check digit is not demanded here but in [suggest]. */
    fun parse(reader: Reader, source: String = "Katalog"): List<CatalogEntry> {
        val br = reader as? BufferedReader ?: BufferedReader(reader)
        br.mark(1 shl 16)
        val head = br.readLine()?.trimStart('\uFEFF') ?: return emptyList()
        br.reset()
        val recs = Records(br, detectDelimiter(head))
        val h = recs.read() ?: return emptyList()
        val ix = h.withIndex().associate { it.value.trim().trimStart('\uFEFF').lowercase() to it.index }
        fun col(vararg n: String): Int = n.firstNotNullOfOrNull { ix[it] } ?: -1
        val cCode = col("loinc_num", "loinc", "code")
        if (cCode < 0) return emptyList()
        val cComp = col("component"); val cProp = col("property"); val cSys = col("system")
        val cLong = col("long_common_name", "longcommonname"); val cShort = col("shortname", "short_name")
        val cUnit = col("example_units", "example_ucum_units"); val cRank = col("common_test_rank", "rank", "top2000", "top_2000")
        val cScale = col("scale_typ", "scale"); val cClass = col("class"); val cUcum = col("example_ucum_units", "ucum")
        val out = ArrayList<CatalogEntry>()
        while (true) {
            val r = recs.read() ?: break
            fun g(i: Int) = if (i >= 0) r.getOrNull(i)?.trim().orEmpty() else ""
            val code = g(cCode)
            if (code.isEmpty()) continue
            val rank = g(cRank).toIntOrNull()?.takeIf { it > 0 }
            out += CatalogEntry(code, g(cComp), g(cProp), g(cSys), g(cLong), g(cShort), g(cUnit), emptyList(), rank, source,
                scale = g(cScale), clazz = g(cClass), ucum = g(cUcum))
        }
        return out
    }

    /**
     * Bundled catalog (asset loinc_labor.tsv.gz, built by tools/build_loinc_asset.py): UTF-8, tab-separated, without quoting.
     * The header has the original LOINC field names (the license forbids renaming them); fields of the German linguistic
     * variant have the prefix deDE15_. RELATEDNAMES2 is ";"-separated and becomes [CatalogEntry.synonyms], the German one
     * [CatalogEntry.deRelated]. Required: LOINC_NUM; other columns may be missing. Read line by line as a stream.
     */
    fun parseTsv(reader: Reader, source: String = "LOINC"): List<CatalogEntry> {
        val br = reader as? BufferedReader ?: BufferedReader(reader, 1 shl 16)
        val head = br.readLine()?.trimStart('\uFEFF') ?: return emptyList()
        val ix = HashMap<String, Int>()
        head.split('\t').forEachIndexed { i, n -> ix[n.trim().lowercase()] = i }
        val cCode = ix["loinc_num"] ?: return emptyList()
        fun c(n: String) = ix[n.lowercase()] ?: -1
        val cComp = c("COMPONENT"); val cProp = c("PROPERTY"); val cSys = c("SYSTEM"); val cScale = c("SCALE_TYP"); val cClass = c("CLASS")
        val cLong = c("LONG_COMMON_NAME"); val cShort = c("SHORTNAME"); val cUcum = c("EXAMPLE_UCUM_UNITS")
        val cRank = c("COMMON_TEST_RANK"); val cRel = c("RELATEDNAMES2")
        val cDeLong = c("deDE15_LONG_COMMON_NAME"); val cDeComp = c("deDE15_COMPONENT"); val cDeSys = c("deDE15_SYSTEM")
        val cDeRel = c("deDE15_RELATEDNAMES2")
        val out = ArrayList<CatalogEntry>(1 shl 14)
        while (true) {
            val line = br.readLine() ?: break
            if (line.isEmpty()) continue
            val r = line.split('\t')
            fun g(i: Int) = if (i >= 0 && i < r.size) r[i].trim() else ""
            val code = g(cCode)
            if (code.isEmpty()) continue
            val ucum = g(cUcum)
            val rel = g(cDeRel).let { if (it.isEmpty()) emptyList() else it.split(';', '|').map { x -> x.trim() }.filter { x -> x.isNotEmpty() } }
            val syn = g(cRel).let { if (it.isEmpty()) emptyList() else it.split(';', '|').map { x -> x.trim() }.filter { x -> x.isNotEmpty() } }
            out += CatalogEntry(code, g(cComp), g(cProp), g(cSys), g(cLong), g(cShort), ucum, syn, g(cRank).toIntOrNull()?.takeIf { it > 0 }, source,
                g(cScale), g(cClass), ucum, g(cDeLong), g(cDeComp), g(cDeSys), rel)
        }
        return out
    }

    /** App list: loinc.csv (parameter, loinc/loinc_vorschlag, ucum) plus German names from mapping.csv as synonyms. */
    fun fromBundled(loincCsv: String, mappingCsv: String): List<CatalogEntry> {
        val syn = HashMap<String, MutableList<String>>()
        val m = ParamMatcher.parseCsv(mappingCsv)
        if (m.isNotEmpty()) {
            val mi = m.first().withIndex().associate { it.value.trim() to it.index }
            for (r in m.drop(1)) {
                val ziel = mi["ziel"]?.let { r.getOrNull(it) }?.trim().orEmpty()
                val lab = mi["lab_name"]?.let { r.getOrNull(it) }?.trim().orEmpty()
                if (ziel.isNotEmpty() && lab.isNotEmpty()) syn.getOrPut(ParamMatcher.normName(ziel)) { ArrayList() } += lab
            }
        }
        val l = ParamMatcher.parseCsv(loincCsv)
        if (l.isEmpty()) return emptyList()
        val li = l.first().withIndex().associate { it.value.trim() to it.index }
        fun g(r: List<String>, k: String) = li[k]?.let { r.getOrNull(it) }?.trim().orEmpty()
        return l.drop(1).mapNotNull { r ->
            val p = g(r, "parameter")
            val code = g(r, "loinc").ifEmpty { g(r, "loinc_vorschlag") }
            if (p.isEmpty() || code.isEmpty()) null
            else CatalogEntry(code, component = p, longName = p, exampleUnits = g(r, "ucum"),
                synonyms = syn[ParamMatcher.normName(p)].orEmpty().distinct(), source = "App-Liste")
        }
    }

    const val BUNDLED_ASSET = "loinc_labor.tsv.gz"
    @Volatile private var bundledCache: List<CatalogEntry>? = null

    /** Error text if the bundled catalog could not be loaded (otherwise null). */
    @Volatile var bundledError: String? = null
        private set
    val bundledCount: Int get() = bundledCache?.size ?: 0

    /** Bundled catalog from the gz asset; cached once per process, empty if the asset is missing. Call on a background thread. */
    fun loadBundled(ctx: Context): List<CatalogEntry> {
        bundledCache?.let { return it }
        synchronized(this) {
            bundledCache?.let { return it }
            // AGP unpacks .gz assets during packaging and strips the extension: first the file without .gz, then the gz version
            var err: String? = null
            fun readPlain(): List<CatalogEntry> = ctx.assets.open(BUNDLED_ASSET.removeSuffix(".gz")).use { raw ->
                raw.bufferedReader(Charsets.UTF_8).use { parseTsv(it, "LOINC") }
            }
            fun readGz(): List<CatalogEntry> = ctx.assets.open(BUNDLED_ASSET).use { raw ->
                GZIPInputStream(raw, 1 shl 16).bufferedReader(Charsets.UTF_8).use { parseTsv(it, "LOINC") }
            }
            val l = try { readPlain() } catch (e1: Exception) {
                try { readGz() } catch (e2: Exception) { err = "${e1.javaClass.simpleName}: ${e1.message}; ${e2.javaClass.simpleName}: ${e2.message}"; emptyList() }
            }
            bundledError = err
            bundledCache = l
            return l
        }
    }

    /**
     * Merges lists by code. Precedence follows parameter order (first = strongest source). Empty fields of the
     * winner are filled from the weaker entries with the same code; their English long name becomes a synonym.
     */
    fun merge(vararg lists: List<CatalogEntry>): List<CatalogEntry> {
        val by = LinkedHashMap<String, CatalogEntry>()
        for (l in lists) for (e in l) {
            val o = by[e.code]
            by[e.code] = if (o == null) e else fill(o, e)
        }
        return by.values.toList()
    }

    private fun fill(w: CatalogEntry, o: CatalogEntry): CatalogEntry {
        val syn = if (o.longName.isNotEmpty() && o.longName != w.longName && o.longName !in w.synonyms) w.synonyms + o.longName else w.synonyms
        return w.copy(
            component = w.component.ifEmpty { o.component }, property = w.property.ifEmpty { o.property },
            system = w.system.ifEmpty { o.system }, longName = w.longName.ifEmpty { o.longName },
            shortName = w.shortName.ifEmpty { o.shortName }, exampleUnits = w.exampleUnits.ifEmpty { o.exampleUnits },
            synonyms = syn, rank = w.rank ?: o.rank,
            scale = w.scale.ifEmpty { o.scale }, clazz = w.clazz.ifEmpty { o.clazz }, ucum = w.ucum.ifEmpty { o.ucum },
            deLong = w.deLong.ifEmpty { o.deLong }, deComponent = w.deComponent.ifEmpty { o.deComponent },
            deSystem = w.deSystem.ifEmpty { o.deSystem }, deRelated = w.deRelated.ifEmpty { o.deRelated },
        )
    }

    /**
     * Catalog from the sync folder (loinc_katalog.csv, same setting "tree" as ImportUi), the bundled asset
     * loinc_labor.tsv.gz and the small app list loinc.csv (codes confirmed by the user, source "App-Liste", wins for the same code).
     * Cached once per process. Call on a background thread.
     */
    fun load(ctx: Context, force: Boolean = false): List<CatalogEntry> {
        if (!force) cache?.let { return it }
        Ucum.loadTable(ctx)
        val sync = ArrayList<CatalogEntry>()
        try {
            val t = ctx.getSharedPreferences("import", Context.MODE_PRIVATE).getString("tree", null)
            val root = t?.let { DocumentFile.fromTreeUri(ctx, Uri.parse(it)) }
            val f = root?.findFile(FILE_NAME)?.takeIf { it.isFile }
            if (f != null) ctx.contentResolver.openInputStream(f.uri)?.bufferedReader(Charsets.UTF_8)?.use { sync += parse(it, "Katalog") }
        } catch (_: Exception) { /* optional */ }
        var app: List<CatalogEntry> = emptyList()
        try {
            fun asset(n: String) = ctx.assets.open(n).bufferedReader(Charsets.UTF_8).use { it.readText() }
            app = fromBundled(asset("loinc.csv"), asset("mapping.csv"))
        } catch (_: Exception) { /* optional */ }
        val all = merge(app, sync, loadBundled(ctx))
        cache = all
        return all
    }

    // ---- Ranking ----------------------------------------------------------------------------------------------

    private val MASS_UNITS = setOf("mg/dl", "g/l", "ug/l", "ng/ml", "g/dl", "mg/l", "ng/l", "pg/ml", "ug/dl", "ng/dl", "ug/ml", "mg/ml", "pg/dl")
    private val MOLE_UNITS = setOf("mmol/l", "umol/l", "nmol/l", "pmol/l", "mol/l", "mmol/dl")
    private val CAT_UNITS = setOf("u/l", "iu/l", "e/l", "ku/l", "u/ml", "iu/ml", "miu/l", "uiu/ml", "miu/ml")
    private val NUM_UNITS = setOf("10*9/l", "10^9/l", "10e9/l", "/nl", "g/nl", "/ul", "10*3/ul", "10^3/ul", "tsd/ul", "mio/ul", "10*6/ul",
        "10^6/ul", "10*12/l", "10^12/l", "/l", "t/l", "mrd/l", "mio/ul")
    private val FRAC_UNITS = setOf("%")

    /** LOINC properties (PROPERTY) matching a unit; empty if the unit is not recognized. */
    fun propertiesForUnit(unit: String): Set<String> {
        val u = ParamMatcher.normUnit(unit)
        return when (u) {
            in MASS_UNITS -> setOf("MCnc")
            in MOLE_UNITS -> setOf("SCnc")
            in FRAC_UNITS -> setOf("MFr", "NFr", "VFr", "SFr")
            in CAT_UNITS -> setOf("CCnc", "ACnc")
            in NUM_UNITS -> setOf("NCnc", "ACnc")
            else -> propertiesByDimension(unit)
        }
    }

    private fun propertiesByDimension(unit: String): Set<String> {
        // LOINC files charge equivalents (meq/L) under substance concentration
        val d = Ucum.parse(unit)?.dims?.let { listOf(it[0], it[1] + it[6]) + it.subList(2, 6) } ?: return emptySet()
        // Order: g, mol, m, s, IU, pH
        return when {
            d == listOf(1, 0, -3, 0, 0, 0) -> setOf("MCnc")
            d == listOf(0, 1, -3, 0, 0, 0) -> setOf("SCnc")
            d == listOf(0, 1, -3, -1, 0, 0) || d == listOf(0, 0, -3, 0, 1, 0) -> setOf("CCnc", "ACnc")
            d == listOf(0, 0, -3, 0, 0, 0) -> setOf("NCnc", "ACnc")
            else -> emptySet()
        }
    }

    private fun isBloodSystem(system: String): Boolean {
        val s = system.lowercase()
        return listOf("bld", "ser", "plas", "blood", "serum", "plasma", "blood").any { s.contains(it) }
    }

    // ---- Text comparison (suitable for German) ----

    /** Lowercase, ß→ss, µ→u, accents removed, ae/oe/ue → a/o/u (so that "Haemoglobin" = "Hämoglobin"). */
    internal fun fold(s: String): String {
        val sb = StringBuilder(s.length)
        for (ch in s) {
            val c = ch.lowercaseChar()
            when {
                c.code < 128 -> sb.append(c)
                c == 'ß' -> sb.append("ss")
                c == 'µ' || c == 'μ' -> sb.append('u')
                else -> for (x in java.text.Normalizer.normalize(c.toString(), java.text.Normalizer.Form.NFKD)) if (x.code < 128) sb.append(x)
            }
        }
        return sb.toString().replace("ae", "a").replace("oe", "o").replace("ue", "u")
    }

    private fun tokensOfFolded(f: String): List<String> {
        val out = ArrayList<String>(6)
        var st = -1
        for (i in 0..f.length) {
            val alnum = i < f.length && f[i].isLetterOrDigit()
            if (alnum) { if (st < 0) st = i }
            else if (st >= 0) { if (i - st >= 2) out += f.substring(st, i); st = -1 }
        }
        return out
    }

    private fun tokens(s: String): List<String> = tokensOfFolded(fold(s))

    internal class Query(text: String) {
        val tok: List<String> = tokens(text)
        val key: String = fold(text).filter { it.isLetterOrDigit() }
    }

    /** Normalized edit distance (1 = equal). */
    fun editSimilarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1); cur[0] = i
            for (j in 1..b.length) cur[j] = minOf(prev[j] + 1, cur[j - 1] + 1, prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
            prev = cur
        }
        return 1.0 - prev[b.length].toDouble() / maxOf(a.length, b.length)
    }

    /** Scoring of a text field; [matched] collects per search token the best hit strength across all fields (1 = word, 0.85 = word prefix). */
    private fun fieldScore(q: Query, text: String, matched: DoubleArray?): Double {
        if (text.isEmpty() || q.tok.isEmpty()) return 0.0
        val f = fold(text)
        val t = tokensOfFolded(f)
        if (t.isEmpty()) return 0.0
        var common = 0.0
        for (i in q.tok.indices) {
            val qt = q.tok[i]
            val w = if (qt in t) 1.0 else if (qt.length >= 3 && t.any { it.startsWith(qt) }) 0.85 else 0.0
            common += w
            if (matched != null && w > matched[i]) matched[i] = w
        }
        val tok = common / q.tok.size * (0.6 + 0.4 * minOf(1.0, common / t.size))
        var edit = 0.0
        if (tok < 1.0 && q.key.isNotEmpty()) {
            val k = f.filter { it.isLetterOrDigit() }
            if (q.key.length * 2 >= k.length && k.length * 2 >= q.key.length) edit = editSimilarity(q.key, k)
        }
        return maxOf(tok, edit)
    }

    /** Similarity 0..1 between search name and a catalog text: token overlap (with word prefixes) or normalized edit distance. */
    fun textScore(query: String, text: String): Double = fieldScore(Query(query), text, null)

    private const val MIN_NAME_SCORE = 0.5

    /** Name scoring of an entry across German and English fields; search words may be spread over different fields (×0.85). */
    internal fun nameScoreFor(q: Query, e: CatalogEntry): Double = nameScore(q, e)
    internal fun queryFor(text: String) = Query(text)
    internal fun rankBonusFor(rank: Int?) = rankBonus(rank)

    private fun nameScore(q: Query, e: CatalogEntry): Double {
        val matched = if (q.tok.size > 1) DoubleArray(q.tok.size) else null
        var best = 0.0
        fun f(t: String) { best = maxOf(best, fieldScore(q, t, matched)) }
        f(e.deComponent); f(e.deLong); f(e.component); f(e.longName); f(e.shortName)
        if (e.synonyms.size <= 6) for (x in e.synonyms) f(x)   // long lists (LOINC RELATEDNAMES2) are covered by the token index
        for (x in e.deRelated) f(x)
        if (matched != null) {
            // System designation counts only for the cross-field scoring (query "Kalium Serum")
            f(e.deSystem)
            f(e.system)
            best = maxOf(best, matched.sum() / q.tok.size * 0.85)
        }
        return best
    }

    private fun rankBonus(rank: Int?): Double = if (rank != null && rank <= 2000) 0.08 * (1.0 - rank / 2000.0) else 0.0

    private val unitCache = ConcurrentHashMap<String, List<UcumUnit>>()
    private fun entryUnits(e: CatalogEntry): List<UcumUnit> {
        val raw = e.ucum.ifEmpty { e.exampleUnits }
        if (raw.isEmpty()) return emptyList()
        return unitCache.getOrPut(raw) { raw.split(';').mapNotNull { Ucum.parse(it.trim()) } }
    }

    /** +0.2 for equal dimension (U ≈ [IU]), 0 if only the molar mass is missing or nothing is known, −0.25 for incompatible dimension. */
    private fun unitFit(user: UcumUnit?, e: CatalogEntry): Double {
        if (user == null) return 0.0
        val eu = entryUnits(e)
        if (eu.isEmpty()) return 0.0
        if (eu.any { it.dims == user.dims || Ucum.compatible(it.ucum, user.ucum) }) return 0.2
        if (eu.any { Ucum.needsMolarMass(it.ucum, user.ucum) }) return 0.0
        return -0.25
    }

    /**
     * Ranking: name similarity (German and English fields, synonyms, word prefixes, umlaut/ß folding), plus bonus for
     * PROPERTY matching the unit (+0.15), blood/serum/plasma SYSTEM with known unit (+0.05), unit equal to
     * EXAMPLE_UNITS (+0.1), UCUM-compatible dimension (+0.2, incompatible −0.25), quantitative SCALE (+0.03, ordinal/nominal −0.15
     * with known unit), app list (+0.03) and top-2000 rank (up to +0.08). Codes with a wrong check digit are dropped. Unconfirmed.
     */
    fun suggest(name: String, unit: String, catalog: List<CatalogEntry>, max: Int = 3): List<Suggestion> {
        if (ParamMatcher.normName(name).length < 2 || catalog.isEmpty() || max <= 0) return emptyList()
        val q = Query(name)
        val props = propertiesForUnit(unit)
        val u = ParamMatcher.normUnit(unit)
        val uu = if (u.isEmpty()) null else Ucum.parse(unit)
        val best = LinkedHashMap<String, Suggestion>()
        val mq = LoincMatch.Query(name)
        for (e in catalog) {
            if (!loincValid(e.code)) continue
            var s = nameScore(q, e)
            // Token hit across all fields incl. short name/synonyms (word or word prefix, no substring), at most 0.8
            val t = LoincMatch.score(mq, e, allowInfix = false)
            if (t >= 0.85) s = maxOf(s, 0.5 + 0.3 * t)
            if (s < MIN_NAME_SCORE) continue
            if (props.isNotEmpty()) {
                if (e.property in props) s += 0.15
                if (e.system.isNotEmpty() && isBloodSystem(e.system)) s += 0.05
            }
            if (u.isNotEmpty() && e.exampleUnits.isNotEmpty() && ParamMatcher.normUnit(e.exampleUnits) == u) s += 0.1
            s += unitFit(uu, e)
            if (uu != null) when (e.scale) { "Qn" -> s += 0.03; "Ord", "Nom", "Nar" -> s -= 0.15 }
            if (e.source == "App-Liste") s += 0.03
            s += rankBonus(e.rank)
            val long = e.longName.ifEmpty { e.component.ifEmpty { e.shortName.ifEmpty { e.deLong } } }
            val old = best[e.code]
            if (old == null || old.score < s) best[e.code] = Suggestion(e.code, long, s, e.source)
        }
        return best.values.sortedByDescending { it.score }.take(max)
    }
}

/** Filters of the manual LOINC search. [system]/[property]: LOINC abbreviation or German designation (case-insensitive); empty = any. */
data class Filters(
    val system: String = "", val property: String = "",
    val onlyQuantitative: Boolean = false, val onlyRanked: Boolean = false,
)

/** Hit of the manual search. [titleDe] = German long name, otherwise English; [subtitle] e.g. "Serum/Plasma · Massenkonzentration · mg/L · Code 1988-5". */
data class Hit(
    val entry: CatalogEntry, val titleDe: String, val subtitle: String, val score: Double = 0.0,
    /** True if no German name exists and the English long name serves as title. */
    val english: Boolean = false,
)

/** Readable catalog search for a manual UI (pure, no Android). */
object LoincSearch {
    private val SYSTEMS = mapOf(
        "ser/plas" to "Serum/Plasma", "ser" to "Serum", "plas" to "Plasma", "bld" to "Blut", "bldv" to "Venenblut",
        "blda" to "Arterienblut", "bldc" to "Kapillarblut", "bldmv" to "gemischtvenöses Blut", "bld.dot" to "Blut (Trockenblutkarte)",
        "bld.dot" to "Blut (Trockenblutkarte)", "urine" to "Urin", "urine sed" to "Urinsediment", "stool" to "Stuhl", "csf" to "Liquor",
        "sputum" to "Sputum", "sal" to "Speichel", "semen" to "Ejakulat", "synv" to "Gelenkflüssigkeit", "amnio fld" to "Fruchtwasser",
        "cord blood" to "Nabelschnurblut", "rbc" to "Erythrozyten", "wbc" to "Leukozyten", "plt" to "Thrombozyten", "hair" to "Haar",
        "nail" to "Nagel", "tiss" to "Gewebe", "skin" to "Haut", "pleur fld" to "Pleuraflüssigkeit", "body fld" to "Körperflüssigkeit",
        "periton fld" to "Peritonealflüssigkeit", "dial fld" to "Dialysat", "ser/plas/bld" to "Serum/Plasma/Blut", "bld/tiss" to "Blut/Gewebe",
        "wb" to "Vollblut", "ur" to "Urin", "urine+ser/plas" to "Urin und Serum/Plasma", "milk" to "Milch", "breath" to "Atemluft",
        "ser/plas/urine" to "Serum/Plasma/Urin", "bone mar" to "Knochenmark", "ven" to "Vene", "capillary" to "Kapillar",
    )
    private val PROPERTIES = mapOf(
        "MCnc" to "Massenkonzentration", "SCnc" to "Stoffmengenkonzentration", "NCnc" to "Anzahlkonzentration",
        "CCnc" to "katalytische Konzentration", "MFr" to "Massenanteil", "NFr" to "Anzahlanteil", "VFr" to "Volumenanteil",
        "SFr" to "Stoffmengenanteil", "ACnc" to "Anzahl-/Aktivitätskonzentration", "Pr" to "Vorhandensein", "Titr" to "Titer",
        "Prid" to "Bezeichnung", "Type" to "Typ", "Imp" to "Beurteilung", "Find" to "Befund", "Num" to "Anzahl", "Ratio" to "Verhältnis",
        "MRto" to "Massenverhältnis", "SRto" to "Stoffmengenverhältnis", "NRto" to "Anzahlverhältnis", "CRto" to "katalytisches Verhältnis",
        "Mass" to "Masse", "Vol" to "Volumen", "Time" to "Zeit", "Susc" to "Empfindlichkeit", "Rto" to "Verhältnis",
        "EntMCnc" to "Massenkonzentration (Entität)", "ArVRat" to "Flächen-Volumen-Verhältnis", "Temp" to "Temperatur",
        "Visc" to "Viskosität", "Osmol" to "Osmolalität", "SCnt" to "Stoffmenge", "MCnt" to "Masse (Menge)", "NCnt" to "Anzahl (Menge)",
        "EntSub" to "Stoffmengenanteil (Entität)", "Anat" to "Anatomie", "Pres" to "Druck", "Vel" to "Geschwindigkeit",
    )
    private val SCALES = mapOf(
        "Qn" to "quantitativ", "Ord" to "ordinal", "OrdQn" to "ordinal/quantitativ", "Nom" to "nominal", "Nar" to "Freitext",
        "Doc" to "Dokument", "Set" to "Set", "Multi" to "Mehrfachwahl", "Qnt" to "quantitativ",
    )

    private val SYSTEMS_L = SYSTEMS.mapKeys { it.key.lowercase() }
    private val PROPERTIES_L = PROPERTIES.mapKeys { it.key.lowercase() }

    /** German designation of a LOINC SYSTEM (composite ones with "/" part by part); unknown parts stay unchanged. */
    fun systemDe(system: String): String {
        val s = system.substringBefore('^').trim()
        if (s.isEmpty()) return ""
        SYSTEMS_L[s.lowercase()]?.let { return it }
        return s.split('/').joinToString("/") { SYSTEMS_L[it.trim().lowercase()] ?: it.trim() }
    }
    fun propertyDe(property: String): String = PROPERTIES_L[property.trim().lowercase()] ?: property.trim()
    fun scaleDe(scale: String): String = SCALES[scale.trim()] ?: scale.trim()

    fun hit(e: CatalogEntry, score: Double = 0.0): Hit {
        val english = e.deLong.isEmpty() && e.longName.isNotEmpty()
        val title = e.deLong.ifEmpty { e.longName.ifEmpty { e.deComponent.ifEmpty { e.component.ifEmpty { e.shortName.ifEmpty { e.code } } } } }
        val parts = ArrayList<String>(5)
        val sys = e.deSystem.ifEmpty { systemDe(e.system) }
        if (sys.isNotEmpty()) parts += sys
        if (e.property.isNotEmpty()) parts += propertyDe(e.property)
        if (e.scale.isNotEmpty() && e.scale != "Qn") parts += scaleDe(e.scale)
        val unit = e.ucum.ifEmpty { e.exampleUnits }.split(';').firstOrNull { it.isNotBlank() }?.trim().orEmpty()
        if (unit.isNotEmpty()) parts += Ucum.displayDe(unit) ?: unit
        parts += "Code ${e.code}"
        return Hit(e, title, parts.joinToString(" · "), score, english)
    }

    /**
     * Optional unit preference: matching units (also related ones such as mg/dL ↔ g/L) first, then molar mass required,
     * then not checkable, then not matching. Stable (hit order is kept within the groups); no hit is ever dropped.
     */
    fun preferUnit(hits: List<Hit>, userUnit: String): List<Hit> {
        if (userUnit.isBlank()) return hits
        fun rank(h: Hit) = when (LoincReconcile.unitFit(userUnit, h.entry)) {
            LoincReconcile.UnitFit.PASST -> 0
            LoincReconcile.UnitFit.MOLMASSE -> 1
            LoincReconcile.UnitFit.UNBEKANNT -> 2
            LoincReconcile.UnitFit.PASST_NICHT -> 3
        }
        return hits.sortedBy { rank(it) }
    }

    private fun matchesFilter(value: String, de: String, wanted: String): Boolean {
        val w = wanted.trim().lowercase()
        if (w.isEmpty()) return true
        return value.lowercase() == w || de.lowercase() == w || value.lowercase().contains(w) || de.lowercase().contains(w)
    }

    private fun passes(e: CatalogEntry, f: Filters): Boolean {
        if (f.onlyQuantitative && e.scale.isNotEmpty() && e.scale != "Qn") return false
        if (f.onlyRanked && e.rank == null) return false
        if (f.system.isNotBlank() && !matchesFilter(e.system, e.deSystem.ifEmpty { systemDe(e.system) }, f.system)) return false
        if (f.property.isNotBlank() && !matchesFilter(e.property, propertyDe(e.property), f.property)) return false
        return true
    }

    /**
     * Searches German and English fields (word prefixes, umlaut folding, typos) and by code (prefix). An empty query
     * returns the filtered entries by rank. Invalid check digits are dropped. One hit per code.
     */
    fun search(query: String, catalog: List<CatalogEntry>, filters: Filters = Filters(), max: Int = 50): List<Hit> {
        if (max <= 0) return emptyList()
        val qs = query.trim()
        val seen = HashSet<String>()
        val scored = ArrayList<Pair<CatalogEntry, Double>>()
        if (qs.isEmpty()) {
            for (e in catalog) if (loincValid(e.code) && passes(e, filters) && seen.add(e.code)) scored += e to (1.0 - (e.rank ?: 100000) / 100000.0)
        } else {
            val codeQ = qs.takeIf { Regex("""^\d{1,7}(-\d?)?$""").matches(it) }
            val q = LoincCatalog.queryFor(qs)
            val mq = LoincMatch.Query(qs)
            // 1) Token search: every search word must hit somewhere (word > word prefix > substring, synonyms, short name, related)
            if (codeQ == null && mq.tokens.isNotEmpty()) for (e in catalog) {
                if (!loincValid(e.code) || !passes(e, filters)) continue
                val t = LoincMatch.score(mq, e)
                if (t <= 0.0) continue
                var s = t + 0.03 * (1.0 - minOf(e.longName.length, 150) / 150.0)
                if (e.scale == "Qn") s += 0.02
                if (e.source == "App-Liste") s += 0.03
                s += LoincCatalog.rankBonusFor(e.rank)
                if (seen.add(e.code)) scored += e to s
                else { val i = scored.indexOfFirst { it.first.code == e.code }; if (i >= 0 && scored[i].second < s) scored[i] = e to s }
            }
            // 2) Fallback if there is no hit: code prefix or fuzzy name scoring (typos)
            if (scored.isEmpty()) for (e in catalog) {
                if (!loincValid(e.code) || !passes(e, filters)) continue
                var s = if (codeQ != null && e.code.startsWith(codeQ)) (if (e.code == codeQ) 2.0 else 1.5) else LoincCatalog.nameScoreFor(q, e)
                if (s < 0.5) continue
                if (e.scale == "Qn") s += 0.02
                if (e.source == "App-Liste") s += 0.03
                s += LoincCatalog.rankBonusFor(e.rank)
                if (seen.add(e.code)) scored += e to s
                else { val i = scored.indexOfFirst { it.first.code == e.code }; if (i >= 0 && scored[i].second < s) scored[i] = e to s }
            }
        }
        return scored.sortedWith(compareByDescending<Pair<CatalogEntry, Double>> { it.second }.thenBy { it.first.rank ?: Int.MAX_VALUE }.thenBy { it.first.code })
            .take(max).map { hit(it.first, it.second) }
    }
}
