package io.github.ibd_tools.ibdhealth

import android.content.Context

/** Like [UiText.resolve], but also resolves arguments that are themselves [UiText]. */
fun UiText.resolveNested(ctx: Context): String = resolve(ctx)

/** Several messages as one displayed text. */
fun List<UiText>.joinResolved(ctx: Context, separator: String = "; "): String = joinToString(separator) { it.resolveNested(ctx) }

/** A folder of CSV files (in production the sync folder ibd/ via SAF; in tests in memory). */
interface MirrorDir {
    fun exists(name: String): Boolean
    /** Content; null = not readable (call only if [exists]). */
    fun read(name: String): String?
    /** Creates the file or replaces its content completely. false = failed. */
    fun write(name: String, text: String): Boolean
}

object CsvMirrorFile {
    const val BAK_SUFFIX = ".bak"

    /**
     * Synchronizes one CSV: read the existing file and merge it in ([merge]), then build the complete new content ([render])
     * in memory. If it differs: do not write if there are unreadable lines; otherwise back up the previous content as `<name>.bak`,
     * write, read back and compare (on mismatch restore the old content). Messages go to [problems].
     * A file whose writing was interrupted (without any row, or cut off within one) is completed from the local data and the `.bak`,
     * which is then not replaced: it holds the last complete content.
     */
    fun <T> sync(dir: MirrorDir, name: String, parse: (String) -> Pair<List<T>, Int>, merge: (List<T>) -> Unit,
                 render: () -> String, problems: MutableList<UiText>) {
        var existing: String? = null
        var unreadable = 0; var cut: String? = null; var bak: String? = null
        if (dir.exists(name)) {
            existing = dir.read(name)
            if (existing == null) { problems += UiText(R.string.csv_mirror_not_readable, name); return }
            cut = cutRow(existing)
            bak = if ((cut != null || existing.trimEnd().lines().size <= 1) && dir.exists(name + BAK_SUFFIX)) dir.read(name + BAK_SUFFIX) else null
            bak?.let { merge(parse(it).first) }
            val p = parse(existing.removeSuffix(cut.orEmpty()))
            unreadable = p.second
            merge(p.first)
        } else merge(emptyList())
        val text = render()
        // A row that nobody else knows, perhaps written by another device or by hand, must not get lost
        if (cut != null && !isKnown(cut, text)) unreadable++
        if (text == existing) return
        if (unreadable > 0) { problems += UiText(R.string.csv_mirror_unreadable_lines, name, unreadable); return }
        if (existing != null && bak.isNullOrBlank() && !dir.write(name + BAK_SUFFIX, existing)) { problems += UiText(R.string.csv_mirror_backup_failed, name, name + BAK_SUFFIX); return }
        if (!dir.write(name, text)) {
            if (existing != null) dir.write(name, existing)
            problems += UiText(R.string.csv_mirror_not_writable, name); return
        }
        val back = try { dir.read(name) } catch (e: Exception) { null }
        if (back == null || back.length != text.length || back != text) {
            if (existing != null) dir.write(name, existing)
            problems += UiText(if (existing != null) R.string.csv_mirror_unconfirmed_restored else R.string.csv_mirror_unconfirmed, name)
        }
    }

    /** The last row if the text ends within it, otherwise null. A complete row that only lacks its line break is none. */
    internal fun cutRow(text: String): String? {
        var quoted = false; var start = 0
        text.forEachIndexed { i, c -> if (c == '"') quoted = !quoted else if (c == '\n' && !quoted) start = i + 1 }
        if (start == text.length) return null
        val row = text.substring(start); val fields = StoolCsv.parseRecords(row).singleOrNull() ?: return null
        val header = StoolCsv.parseRecords(text.substring(0, start)).firstOrNull()
            ?: return row.takeIf { HEADERS.any { it != row && it.startsWith(row) } }
        return row.takeIf { quoted || fields.size < header.size || fields.last().isBlank() }
    }
    private val HEADERS = listOf(StoolCsv.STOOL_HEADER, StoolCsv.SYMPTOM_HEADER, FlareCsv.HEADER, HrvCsv.HEADER)

    /** Is [cut] the beginning of a row of [text], or a row with an ID that is in it? */
    private fun isKnown(cut: String, text: String): Boolean {
        val c = StoolCsv.parseRecords(cut).singleOrNull() ?: return true; val all = StoolCsv.parseRecords(text)
        val ids = all.firstOrNull()?.firstOrNull() == "id"
        return all.any { r -> ids && c.size > 1 && r[0] == c[0] || r.size >= c.size && r.take(c.size - 1) == c.dropLast(1) && r[c.size - 1].startsWith(c.last()) }
    }
}
