package io.github.ibd_tools.ibdhealth

/**
 * Detect the lab of a report page from header/footer text. The names are used as FHIR performer, so that the lab-change detection of the statistics matches. Unknown → "" (then the page inherits the lab of the
 * previous page of the same file or gets the last one used).
 */
/** User-defined lab: all [keywords] (normalised) must occur in the header/footer text. */
data class LearnedLab(val name: String, val keywords: List<String>)

object LabDetect {
    private data class Lab(val name: String, val all: List<String>)   // all keys (lowercase, letters/digits only) must occur
    private val LABS = listOf(
        Lab("amedes", listOf("amedes")),
        Lab("Bioscientia", listOf("bioscientia")),
        Lab("IMD Berlin", listOf("imd", "berlin")),
        Lab("LADR", listOf("ladr")),
        Lab("Labor 28", listOf("labor28")),
        Lab("Labor Berlin", listOf("laborberlin")),
        Lab("Limbach Gruppe", listOf("limbach")),
        Lab("MVZ Labor Dr. Wisplinghoff", listOf("wisplinghoff")),
        Lab("synlab", listOf("synlab")),
    )

    /** Names of the built-in labs (without duplicates, table order). */
    val BUILTIN_NAMES: List<String> = LABS.map { it.name }.distinct()

    private fun norm(t: String) = t.lowercase().filter { it.isLetterOrDigit() }

    fun detect(words: List<OcrWord>, learned: List<LearnedLab> = emptyList()): String {
        val toks = words.map { norm(it.text) }.filter { it.isNotEmpty() }
        if (toks.isEmpty()) return ""
        val joined = toks.joinToString(" ")
        fun has(k: String) = toks.any { it == k || it.startsWith(k) && (k.length >= 3) || (k.length >= 5 && it.contains(k)) } || (k.length >= 5 && joined.replace(" ", "").contains(k))
        // number of hits per lab; on a tie the earlier table row wins
        val all = LABS + learned.filter { it.keywords.isNotEmpty() && it.name.isNotBlank() }.map { Lab(it.name, it.keywords.map(::norm).filter { k -> k.isNotEmpty() }) }.filter { it.all.isNotEmpty() }
        val hits = all.mapIndexedNotNull { i, l -> if (l.all.all(::has)) Triple(l.name, toks.count { t -> l.all.any { k -> t.contains(k) } }, i) else null }
        return hits.maxWithOrNull(compareBy<Triple<String, Int, Int>> { it.second }.thenByDescending { it.third })?.first ?: ""
    }

    /** „Labor X (ohne Bogen)“ and „Labor X / Laborgemeinschaft …“ are the same lab. */
    fun labKey(s: String): String = s.replace(Regex("""\s*\(.*\)\s*$"""), "").substringBefore(" / ").trim().lowercase()
}
