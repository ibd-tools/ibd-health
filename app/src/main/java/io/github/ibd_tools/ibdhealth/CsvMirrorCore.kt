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
     */
    fun <T> sync(dir: MirrorDir, name: String, parse: (String) -> Pair<List<T>, Int>, merge: (List<T>) -> Unit,
                 render: () -> String, problems: MutableList<UiText>) {
        var existing: String? = null
        var unreadable = 0
        if (dir.exists(name)) {
            existing = dir.read(name)
            if (existing == null) { problems += UiText(R.string.csv_mirror_not_readable, name); return }
            val p = parse(existing)
            unreadable = p.second
            merge(p.first)
        } else merge(emptyList())
        val text = render()
        if (text == existing) return
        if (unreadable > 0) { problems += UiText(R.string.csv_mirror_unreadable_lines, name, unreadable); return }
        if (existing != null && !dir.write(name + BAK_SUFFIX, existing)) { problems += UiText(R.string.csv_mirror_backup_failed, name, name + BAK_SUFFIX); return }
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
}
