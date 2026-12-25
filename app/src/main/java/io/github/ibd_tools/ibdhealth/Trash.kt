package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.documentfile.provider.DocumentFile

/** Deleted reports stay in geloescht/ of the sync folder for [DAYS] days and are then removed for good. */
object Trash {
    const val DAYS = 30L
    private const val DAY_MS = 86_400_000L
    /** Only files as this app names them; anything else in the folder is not ours. */
    private val OWN = Regex("(befund_\\d{4}-\\d{2}-\\d{2}.*\\.(csv|pdf|jpe?g|png)|\\d{4}-\\d{2}-\\d{2}-[0-9a-f]{16,}\\.csv)", RegexOption.IGNORE_CASE)

    /** [since] = time of deletion; 0 = unknown, then the file stays. */
    fun expired(since: Long, now: Long): Boolean = since > 0 && now - since > DAYS * DAY_MS
    /** The copy in geloescht/ is written when deleting, so its modification time is the time of deletion. */
    fun removable(name: String?, modified: Long, now: Long): Boolean = name != null && OWN.matches(name) && expired(modified, now)

    fun purge(ctx: Context, now: Long = System.currentTimeMillis()) {
        val prefs = ctx.getSharedPreferences("trash", Context.MODE_PRIVATE)
        if (now - prefs.getLong("checked", 0) in 0 until DAY_MS) return
        val root = CsvMirror.treeUri(ctx)?.let { DocumentFile.fromTreeUri(ctx, it) } ?: return
        for (folder in listOf("befunde", "scans", "befunde/" + LocalLabReportExport.DIRECTORY)) {
            val trash = BatchDeleter.folder(root, folder)?.findFile("geloescht")?.takeIf { it.isDirectory } ?: continue
            for (f in trash.listFiles()) if (f.isFile && removable(f.name, f.lastModified(), now)) f.delete()
        }
        prefs.edit().putLong("checked", now).apply()
    }
}
