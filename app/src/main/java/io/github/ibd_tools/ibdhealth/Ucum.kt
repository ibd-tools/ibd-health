package io.github.ibd_tools.ibdhealth

import kotlin.math.pow

/**
 * Parsed unit. [dims] = exponents of the base quantities in the order of Ucum.DIM_NAMES (g, mol, m, s, [IU], pH, eq);
 * [factor] = factor to the base unit (g, mol, m, s; 1 L = 1e-3 m³). [ucum] = canonical UCUM notation.
 */
data class UcumUnit(val dims: List<Int>, val factor: Double, val ucum: String)

/**
 * Pragmatic UCUM subset for lab units (pure Kotlin, no Android). Not a complete UCUM grammar:
 * terms with “/” (division, also repeated, left to right) and “.” (multiplication), prefix + atom, exponent (“m2”),
 * “10*9”/“10^9”/“10e9”, leading number (“24h”), annotations in {…}. German notations (Mio., Mrd, Tsd, E, IE, Std …) are mapped.
 */
object Ucum {
    val DIM_NAMES = listOf("g", "mol", "m", "s", "IU", "pH", "eq")
    private const val ND = 7

    private class Atom(val canon: String, val dims: IntArray, val factor: Double, val prefixable: Boolean)

    private fun d(g: Int = 0, mol: Int = 0, m: Int = 0, s: Int = 0, iu: Int = 0, ph: Int = 0, eq: Int = 0) = intArrayOf(g, mol, m, s, iu, ph, eq)
    private val NONE = d()

    private val PREFIX: Map<String, Double> = mapOf(
        "k" to 1e3, "m" to 1e-3, "u" to 1e-6, "n" to 1e-9, "p" to 1e-12, "f" to 1e-15, "d" to 1e-1, "c" to 1e-2,
        "M" to 1e6, "G" to 1e9, "T" to 1e12,
    )

    private val MIN_UNIT = 1e-6 / 60.0

    /** Case-sensitive atoms (key = allowed spelling). Order matters for the lowercase fallback table. */
    private val ATOMS: LinkedHashMap<String, Atom> = LinkedHashMap<String, Atom>().apply {
        fun put(keys: List<String>, a: Atom) { keys.forEach { this[it] = a } }
        put(listOf("g"), Atom("g", d(g = 1), 1.0, true))
        put(listOf("mol", "Mol"), Atom("mol", d(mol = 1), 1.0, true))
        put(listOf("eq", "Eq", "val", "Val"), Atom("eq", d(eq = 1), 1.0, true))   // not mol: 1 mmol of calcium is 2 meq, see ParamMatcher.entryFor
        put(listOf("osm", "Osm", "osmol"), Atom("osm", d(mol = 1), 1.0, true))
        put(listOf("L", "l"), Atom("L", d(m = 3), 1e-3, true))
        put(listOf("m"), Atom("m", d(m = 1), 1.0, true))
        put(listOf("s", "sec", "Sek", "sek"), Atom("s", d(s = 1), 1.0, true))
        put(listOf("min", "Min"), Atom("min", d(s = 1), 60.0, false))
        put(listOf("h", "Std", "std"), Atom("h", d(s = 1), 3600.0, false))
        put(listOf("d", "Tag"), Atom("d", d(s = 1), 86400.0, false))
        put(listOf("U", "E"), Atom("U", d(mol = 1, s = -1), MIN_UNIT, true))
        put(listOf("kat"), Atom("kat", d(mol = 1, s = -1), 1.0, true))
        put(listOf("[IU]", "[iU]", "IU", "IE"), Atom("[IU]", d(iu = 1), 1.0, true))
        put(listOf("%"), Atom("%", NONE, 0.01, false))
        put(listOf("[pH]", "pH"), Atom("[pH]", d(ph = 1), 1.0, false))
        put(listOf("mm[Hg]", "mmHg"), Atom("mm[Hg]", d(g = 1, m = -1, s = -2), 133322.387415, false))
        // German count words (dimensionless number)
        put(listOf("Mio", "mio"), Atom("10*6", NONE, 1e6, false))
        put(listOf("Mrd", "mrd"), Atom("10*9", NONE, 1e9, false))
        put(listOf("Tsd", "tsd"), Atom("10*3", NONE, 1e3, false))
        put(listOf("G"), Atom("10*9", NONE, 1e9, false))
        put(listOf("T", "t"), Atom("10*12", NONE, 1e12, false))
    }

    /** Case-insensitive fallback. “g” before “G” etc.: the first one entered wins. */
    private val ATOMS_LOWER: Map<String, Atom> = HashMap<String, Atom>().also { m ->
        for ((k, v) in ATOMS) m.putIfAbsent(k.lowercase(), v)
    }

    private fun lookupAtom(s: String, lower: Boolean): Pair<String, Atom>? {
        val map: Map<String, Atom> = if (lower) ATOMS_LOWER else ATOMS
        val key = if (lower) s.lowercase() else s
        map[key]?.let { return key to it }
        return null
    }

    /** Splits into (prefix?, atom). Result: canonical form of the term (without exponent), dimension, factor. */
    private fun atomWithPrefix(s: String): Triple<String, IntArray, Double>? {
        for (lower in listOf(false, true)) {
            val k = if (lower) s.lowercase() else s
            lookupAtom(s, lower)?.let { return Triple(it.second.canon, it.second.dims, it.second.factor) }
            // Prefix: one character; (prefix “da” is not supported)
            if (k.length >= 2) {
                val pc = if (lower) s.substring(0, 1).lowercase() else s.substring(0, 1)
                val pf = PREFIX[pc]
                if (pf != null) {
                    val a = lookupAtom(s.substring(1), lower)?.second
                    if (a != null && a.prefixable) return Triple(pc + a.canon, a.dims, pf * a.factor)
                }
            }
        }
        return null
    }

    private class Term(val canon: String, val dims: IntArray, val factor: Double)

    private fun pow(t: Term, e: Int): Term {
        if (e == 1) return t
        val dims = IntArray(ND) { t.dims[it] * e }
        return Term(t.canon + e, dims, t.factor.pow(e))
    }

    private val TEN_POW = Regex("""^10[*^e]([+-]?\d+)$""")
    private val NUM = Regex("""^(\d+)$""")
    private val LEAD_NUM = Regex("""^(\d+)(\D.*)$""")
    private val TRAIL_EXP = Regex("""^(.*\D)([+-]?\d+)$""")

    private fun parseTerm(t0: String): Term? {
        val t = t0
        if (t.isEmpty()) return null
        if (t.startsWith("{")) return if (t.endsWith("}")) Term(t, NONE, 1.0) else null
        TEN_POW.matchEntire(t)?.let { m ->
            val e = m.groupValues[1].toIntOrNull() ?: return null
            if (e < -30 || e > 30) return null
            return Term("10*$e", NONE, 10.0.pow(e))
        }
        NUM.matchEntire(t)?.let { m -> val n = m.groupValues[1].toDoubleOrNull() ?: return null; return Term(m.groupValues[1], NONE, n) }
        LEAD_NUM.matchEntire(t)?.let { m ->
            val n = m.groupValues[1].toDoubleOrNull() ?: return null
            val sub = parseTerm(m.groupValues[2]) ?: return null
            return Term(m.groupValues[1] + "." + sub.canon, sub.dims, sub.factor * n)
        }
        atomWithPrefix(t)?.let { return Term(it.first, it.second, it.third) }
        TRAIL_EXP.matchEntire(t)?.let { m ->
            val e = m.groupValues[2].toIntOrNull() ?: return null
            val a = atomWithPrefix(m.groupValues[1]) ?: return null
            return pow(Term(a.first, a.second, a.third), e)
        }
        return null
    }

    /** Preprocessing: whitespace, µ, German dotted forms (“Mio./µl”, “I.E.”). Annotations in {…} remain untouched. */
    private fun prep(s: String): String {
        val sb = StringBuilder()
        var depth = 0
        for (ch in s) {
            when {
                ch == '{' -> { depth++; sb.append(ch) }
                ch == '}' -> { if (depth > 0) depth--; sb.append(ch) }
                depth > 0 -> sb.append(if (ch.isWhitespace()) '_' else ch)
                ch.isWhitespace() -> {}
                ch == 'µ' || ch == 'μ' -> sb.append('u')
                ch == '⁹' -> sb.append("^9")
                ch == '³' -> sb.append("^3")
                ch == '⁶' -> sb.append("^6")
                else -> sb.append(ch)
            }
        }
        var t = sb.toString()
        t = Regex("""(?i)(mio|mrd|tsd)\.""").replace(t) { it.groupValues[1] }
        t = Regex("""(?i)i\.e\.""").replace(t, "IE")
        t = t.replace("×10", "10")
        return t
    }

    /** Splits at the top level into (operator, term); operators “/” and “.”. Brackets [] and {} protect. */
    private fun split(t: String): List<Pair<Char, String>>? {
        val out = ArrayList<Pair<Char, String>>()
        var op = '.'
        val cur = StringBuilder()
        var br = 0; var cb = 0
        for (ch in t) {
            when {
                ch == '[' -> { br++; cur.append(ch) }
                ch == ']' -> { br--; cur.append(ch) }
                ch == '{' -> { cb++; cur.append(ch) }
                ch == '}' -> { cb--; cur.append(ch) }
                br == 0 && cb == 0 && (ch == '/' || ch == '.') -> {
                    if (cur.isNotEmpty()) out += op to cur.toString()
                    else if (out.isNotEmpty() || ch == '.') return null   // empty term other than a leading “/”
                    cur.setLength(0); op = ch
                }
                else -> cur.append(ch)
            }
        }
        if (br != 0 || cb != 0 || cur.isEmpty()) return null
        out += op to cur.toString()
        return out
    }

    // ---- BfArM UCUM value list (assets/ucum_de.csv: ucum, ucum_de, anzeige_de) as an additional lookup path -------------------

    private class DeTable(
        val byLabel: Map<String, String>,       // normalized spelling (anzeige_de or ucum_de) → ucum
        val byLabelLower: Map<String, String>,  // the same, lowercased (fallback)
        val display: Map<String, String>,       // ucum → anzeige_de
    )

    @Volatile private var table: DeTable? = null

    private fun labelKey(s: String): String = s.filter { !it.isWhitespace() }.replace('µ', 'u').replace('μ', 'u')

    /** Sets the table from CSV text (header: ucum,ucum_de,anzeige_de[,…]); empty text or missing columns clear it. */
    fun setTable(csv: String?) {
        if (csv.isNullOrBlank()) { table = null; return }
        val rows = ParamMatcher.parseCsv(csv)
        val head = rows.firstOrNull()?.map { it.trim().lowercase() } ?: run { table = null; return }
        val iu = head.indexOf("ucum"); val id = head.indexOf("ucum_de"); val ia = head.indexOf("anzeige_de")
        if (iu < 0 || (id < 0 && ia < 0)) { table = null; return }
        val by = HashMap<String, String>(); val low = HashMap<String, String>(); val disp = HashMap<String, String>()
        for (r in rows.drop(1)) {
            val u = r.getOrNull(iu)?.trim().orEmpty()
            if (u.isEmpty()) continue
            val de = if (id >= 0) r.getOrNull(id)?.trim().orEmpty() else ""
            val an = if (ia >= 0) r.getOrNull(ia)?.trim().orEmpty() else ""
            for (l in listOf(an, de)) if (l.isNotEmpty()) { by.putIfAbsent(labelKey(l), u); low.putIfAbsent(labelKey(l).lowercase(), u) }
            if (an.isNotEmpty()) disp.putIfAbsent(u, an)
        }
        table = DeTable(by, low, disp)
    }

    /** Loads assets/ucum_de.csv (once; if the asset is missing, only the pragmatic parser is used). Call on a background thread. */
    fun loadTable(ctx: android.content.Context) {
        if (table != null) return
        try { setTable(ctx.assets.open("ucum_de.csv").bufferedReader(Charsets.UTF_8).use { it.readText() }) } catch (_: Exception) { /* optional */ }
    }

    /** German display form of a UCUM unit (“ug/dL” → “µg/dl”); null if the table is missing or does not know the unit. */
    fun displayDe(ucum: String): String? {
        val t = table ?: return null
        val u = ucum.trim()
        if (u.isEmpty()) return null
        t.display[u]?.let { return it }
        val canon = parsePragmatic(u)?.ucum ?: return null
        return t.display[canon]
    }

    fun parse(s: String): UcumUnit? {
        parsePragmatic(s)?.let { return it }
        val t = table ?: return null
        val k = labelKey(s)
        if (k.isEmpty()) return null
        val u = t.byLabel[k] ?: t.byLabelLower[k.lowercase()] ?: return null
        return parsePragmatic(u)
    }

    private fun parsePragmatic(s: String): UcumUnit? {
        val t = prep(s)
        if (t.isEmpty()) return null
        val parts = split(t) ?: return null
        val dims = IntArray(ND)
        var f = 1.0
        val num = ArrayList<String>(); val den = ArrayList<String>()
        for ((op, str) in parts) {
            val term = parseTerm(str) ?: return null
            if (op == '/') {
                for (i in 0 until ND) dims[i] -= term.dims[i]
                f /= term.factor; den += term.canon
            } else {
                for (i in 0 until ND) dims[i] += term.dims[i]
                f *= term.factor; num += term.canon
            }
        }
        val canon = (if (num.isEmpty() && den.isEmpty()) "1" else num.joinToString(".")) + den.joinToString("") { "/$it" }
        return UcumUnit(dims.toList(), f, canon)
    }

    /** Canonical UCUM notation (“µg/l” → “ug/L”); null if not recognized. */
    fun toUcum(labUnit: String): String? = parse(labUnit)?.ucum

    /** Factor by which a value in [from] is multiplied to obtain the value in [to]; null if the dimensions differ. */
    fun convertFactor(from: String, to: String): Double? {
        val a = parse(from) ?: return null
        val b = parse(to) ?: return null
        if (a.dims != b.dims) return null
        return a.factor / b.factor
    }

    /** True if only the molar mass is missing (mass ↔ substance concentration, e.g. mg/dL ↔ mmol/L). */
    fun needsMolarMass(from: String, to: String): Boolean {
        val a = parse(from) ?: return false
        val b = parse(to) ?: return false
        val diff = IntArray(ND) { a.dims[it] - b.dims[it] }
        if (diff[0] != 1 && diff[0] != -1) return false
        if (diff[1] != -diff[0]) return false
        return (2 until ND).all { diff[it] == 0 }
    }

    /** Dimension with U (= µmol/min) and [IU] treated as equal, because labs use “IU/L” and “U/L” interchangeably for enzymes. */
    private fun lenientDims(u: UcumUnit): List<Int> {
        val x = u.dims.toMutableList()
        if (x[1] > 0 && x[3] < 0) {
            val k = minOf(x[1], -x[3])
            x[1] -= k; x[3] += k; x[4] += k
        }
        return x
    }

    /** Same dimension (strict) or, with [lenient], U ≈ [IU]. Unknown unit → false. */
    fun compatible(a: String, b: String, lenient: Boolean = true): Boolean {
        val x = parse(a) ?: return false
        val y = parse(b) ?: return false
        return x.dims == y.dims || (lenient && lenientDims(x) == lenientDims(y))
    }

    /** Like [lenientDims], public for unit grouping. */
    fun lenientDimsOf(u: UcumUnit): List<Int> = lenientDims(u)

    /** Factor with U (µmol/min) counted as [IU], matching [lenientDims]. */
    fun lenientFactorOf(u: UcumUnit): Double {
        val k = if (u.dims[1] > 0 && u.dims[3] < 0) minOf(u.dims[1], -u.dims[3]) else 0
        return u.factor / Math.pow(MIN_UNIT, k.toDouble())
    }
}
