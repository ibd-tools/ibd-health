package io.github.ibd_tools.ibdhealth

import android.content.Context
import java.io.File

/** Private rows for the name table (filesDir/mapping_extra.csv, format of mapping.csv), brought in by a backup. They take precedence over the bundled table. */
object MappingExtra {
    private const val FILE = "mapping_extra.csv"
    private val COLUMNS = listOf("lab_name", "lab_unit", "ziel", "faktor", "lab_ref")

    fun text(ctx: Context): String = File(ctx.applicationContext.filesDir, FILE).let { if (it.exists()) it.readText() else "" }

    /** Bundled mapping.csv plus the private rows. */
    fun mappingCsv(ctx: Context): String {
        val base = ctx.assets.open("mapping.csv").bufferedReader(Charsets.UTF_8).use { it.readText() }
        return try { merge(base, text(ctx)) } catch (e: Exception) { base }
    }

    /** Adds the rows of [imported] that neither the bundled table nor earlier private rows contain. Returns the number of new rows. */
    fun add(ctx: Context, imported: String): Int {
        val base = ctx.assets.open("mapping.csv").bufferedReader(Charsets.UTF_8).use { it.readText() }
        val old = text(ctx)
        val extra = rows(old)
        val new = rows(imported) - rows(base).toSet() - extra.toSet()
        if (new.isNotEmpty()) AtomicFileIo.writeText(File(ctx.applicationContext.filesDir, FILE), csv(extra + new))
        return new.size
    }

    /** Private rows first (the first matching row wins); rows for parameters the bundled table does not know are left out. */
    fun merge(base: String, extra: String): String {
        val b = rows(base); val known = b.map { it[2] }.toSet(); val have = b.toSet()
        val x = rows(extra).filter { it[2] in known && it !in have }
        return if (x.isEmpty()) base else csv(x + b)
    }

    /** Rows in the order of [COLUMNS]; empty if a column is missing. */
    private fun rows(text: String): List<List<String>> {
        if (text.isBlank()) return emptyList()
        val all = ParamMatcher.parseCsv(text)
        val ix = COLUMNS.map { all.first().indexOf(it) }
        if (ix.any { it < 0 }) return emptyList()
        return all.drop(1).map { r -> ix.map { r.getOrElse(it) { "" } } }.filter { it[0].isNotBlank() && it[2].isNotBlank() }.distinct()
    }

    private fun csv(rows: List<List<String>>): String = (listOf(COLUMNS) + rows).joinToString("") { r ->
        r.joinToString(",") { f -> if (f.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + f.replace("\"", "\"\"") + "\"" else f } + "\n"
    }
}
