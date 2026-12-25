package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

private class FileLogIo(private val file: File, private val writeError: String) : LogIo {
    override fun read(): String? = if (file.exists()) file.readText() else null
    override fun writeBackup(name: String, text: String) { File(file.parentFile, name).writeText(text) }
    override fun write(text: String) {
        try { AtomicFileIo.writeText(file, text) } catch (e: Exception) { throw java.io.IOException(writeError, e) }
    }
}

/** Log of save operations (filesDir/importe.json). Logging errors never abort saving. */
object ImportLog {
    private val lock = Any()
    private fun core(ctx: Context) = ImportLogCore(FileLogIo(File(ctx.applicationContext.filesDir, "importe.json"), ctx.getString(R.string.import_log_not_writable)))

    /**
     * Logs a save operation. kind: "import" or "manuell". dateDdMmYyyy: sampling date DD.MM.YYYY.
     * csvName: file name under befunde/ (null: no CSV). scanNames: file names under scans/. refs: resources written
     * to Health Connect (empty: nothing written). items: values for display (see ImportLogCore.itemsFromRows).
     * Returns the batch ID, null if logging failed.
     */
    fun recordBatch(
        ctx: Context, kind: String, lab: String, dateDdMmYyyy: String, csvName: String?,
        scanNames: List<String>, refs: List<HcRef>, items: List<LogItem>, fingerprint: String? = null,
    ): String? = try {
        synchronized(lock) {
            // Saved again for the same file (first attempt was interrupted): one entry, not two
            val old = if (csvName == null) null else core(ctx).allOrThrow().firstOrNull { !it.deleted && it.csvName == csvName }
            val b = old?.copy(scanNames = (old.scanNames + scanNames).distinct(), hcIds = (old.hcIds + refs).distinct())
                ?: Batch(UUID.randomUUID().toString(), System.currentTimeMillis(), kind, lab, dateDdMmYyyy, csvName, scanNames, refs, items, fingerprint = fingerprint)
            core(ctx).record(b)
            b.id
        }
    } catch (e: Exception) { null }

    /** Throws on a damaged log (callers show the error instead of assuming an empty list). */
    fun all(ctx: Context): List<Batch> = synchronized(lock) { core(ctx).allOrThrow() }
    /** Adds the batches of a backup; throws on a damaged log. */
    fun merge(ctx: Context, l: List<Batch>) = synchronized(lock) { core(ctx).merge(l) }
    /** Points entries to this app's copies of their values, see [ImportLogCore.adopt]. */
    fun adopt(ctx: Context, own: Collection<HcRef>) = synchronized(lock) { core(ctx).adopt(own) }
    /**
     * Completes the log after a move from another installation: entries follow their copied values, values without any entry
     * get one. Only what is in Health Connect right now counts, as [series] can be older than the last deletion.
     */
    suspend fun complete(ctx: Context, series: List<LabSeries>) {
        adopt(ctx, series.flatMap { s -> s.points.filter { it.own }.mapNotNull { it.hcRef } })
        if (synchronized(lock) { core(ctx).unlogged(series) }.isEmpty()) return
        val there = HealthWriter(ctx).readOwnObservations().mapTo(HashSet()) { org.json.JSONObject(it).optString("id") }
        synchronized(lock) {
            val c = core(ctx)
            c.addUnlogged(c.unlogged(series.map { s -> s.copy(points = s.points.filter { it.hcRef?.resourceId in there }) }))
        }
    }
    fun record(ctx: Context, b: Batch) = synchronized(lock) { core(ctx).record(b) }
    fun valuesDeleted(ctx: Context, ids: Set<String>) = synchronized(lock) { core(ctx).valuesDeleted(ids) }
    fun valuesRestored(ctx: Context, ids: Set<String>) = synchronized(lock) { core(ctx).valuesRestored(ids) }
    fun valueMoved(ctx: Context, old: String, new: HcRef) = synchronized(lock) { core(ctx).valueMoved(old, new) }
    fun tidy(ctx: Context) = synchronized(lock) { core(ctx).tidy() }
    fun markDeleted(ctx: Context, id: String): Boolean = synchronized(lock) { core(ctx).markDeleted(id) }
}

/** Deletes a batch: Health Connect values of the app's own source, and moves CSV/scans to befunde/geloescht or scans/geloescht. */
object BatchDeleter {
    data class Report(val hcDeleted: Int, val hcError: String?, val fileReport: String, val hcShared: Int = 0,
                      val elsewhere: Int = 0, val copyMissing: Boolean = false) {
        /** true if the Health Connect part fully succeeded (only then mark the entry as deleted and move files). */
        val hcOk: Boolean get() = hcError == null
        fun text(ctx: Context): String = buildString {
            append(if (hcError == null) ctx.getString(R.string.import_log_hc_deleted, hcDeleted)
                else ctx.getString(R.string.import_log_hc_failed, hcError))
            if (hcShared > 0) append('\n').append(ctx.resources.getQuantityString(R.plurals.import_log_shared, hcShared, hcShared))
            if (elsewhere > 0) append('\n').append(ctx.getString(R.string.import_log_elsewhere, elsewhere))
            if (copyMissing) append('\n').append(ctx.getString(R.string.import_log_copy_missing))
            if (hcError == null) append('\n').append(ctx.getString(R.string.import_log_restorable, Trash.DAYS))
            if (fileReport.isNotEmpty()) append('\n').append(fileReport)
        }
    }

    suspend fun delete(ctx: Context, b: Batch): Report {
        val trash = ImportTrash.Item(b)
        var hcDeleted = 0; var hcError: String? = null; var shared = 0; var others = 0; var missing = false
        if (b.hcIds.isNotEmpty()) {
            try {
                // Without a readable log, shared use cannot be ruled out: then do not delete.
                val refs = ImportLogCore.exclusiveRefs(b, ImportLog.all(ctx))
                shared = b.hcIds.distinctBy { it.resourceId to it.sourceId }.size - refs.distinctBy { it.resourceId to it.sourceId }.size
                if (refs.isNotEmpty()) {
                    // Copy first: Health Connect itself cannot undo a deletion
                    val ids = refs.mapTo(HashSet()) { it.resourceId }
                    trash.values = HealthWriter(ctx).readOwnObservations().filter { org.json.JSONObject(it).optString("id") in ids }
                    withContext(Dispatchers.IO) { ImportTrash.save(ctx, trash) }
                    val r = HealthWriter(ctx).delete(refs)
                    hcDeleted = r.deleted
                    if (b.kind == "alt") ImportLog.valuesDeleted(ctx, ids)
                    others = HealthRepo(ctx).elsewhere(ids)
                    hcError = r.note()?.resolve(ctx)
                }
            } catch (e: Exception) { hcError = (e as? ImportLogException)?.parts?.joinResolved(ctx, " ") ?: e.message ?: e.javaClass.simpleName }
        }
        // The copy in the local database goes too, otherwise a deleted report would stay in every backup
        if (hcError == null) try { withContext(Dispatchers.IO) { missing = !deleteLocal(ctx, b, trash) } }
            catch (e: Exception) { hcError = e.message ?: e.javaClass.simpleName }
        // Move CSV/scans only if Health Connect deletion was complete
        val fileReport = if (hcError != null) ctx.getString(R.string.import_log_files_not_moved_hc)
            else try { moveFiles(ctx, b, trash) } catch (e: Exception) { ctx.getString(R.string.import_log_files_not_moved, e.message.toString()) }
        withContext(Dispatchers.IO) { if (hcError == null || hcDeleted > 0) ImportTrash.save(ctx, trash) else ImportTrash.remove(ctx, trash.id) }
        return Report(hcDeleted, hcError, fileReport, shared, others, missing)
    }

    /** false if the stored copy was not found. */
    private fun deleteLocal(ctx: Context, b: Batch, trash: ImportTrash.Item): Boolean {
        if (b.kind == "alt") return true   // values grouped by date only, no known import
        // The same report imported twice is stored once: keep it while another import still refers to it
        if (ImportLogCore.sameReportElsewhere(b, ImportLog.all(ctx))) return true
        val db = LocalLabDatabase(ctx)
        try {
            val id = db.findImport(b) ?: return false
            trash.report = db.report(id); ImportTrash.save(ctx, trash)
            return db.deleteReport(id) > 0
        } finally { db.close() }
    }

    private suspend fun moveFiles(ctx: Context, b: Batch, trash: ImportTrash.Item): String = withContext(Dispatchers.IO) {
        if (b.csvName == null && b.scanNames.isEmpty()) return@withContext ""
        val treeStr = ctx.getSharedPreferences("import", Context.MODE_PRIVATE).getString("tree", null)
            ?: return@withContext ctx.getString(R.string.import_log_no_folder)
        val root = DocumentFile.fromTreeUri(ctx, Uri.parse(treeStr)) ?: return@withContext ctx.getString(R.string.import_log_folder_unreadable)
        val lines = ArrayList<String>()
        if (b.csvName != null) lines += moveOne(ctx, root, "befunde", b.csvName, trash)
        for (s in b.scanNames) lines += moveOne(ctx, root, "scans", s, trash)
        // The copy for the computer holds the same values
        if (b.fingerprint != null && !ImportLogCore.sameReportElsewhere(b, ImportLog.all(ctx))) {
            val n = LocalLabReportExport.fileName(b.dateDdMmYyyy, b.fingerprint); val f = "befunde/" + LocalLabReportExport.DIRECTORY
            if (folder(root, f)?.findFile(n) != null) lines += moveOne(ctx, root, f, n, trash)
        }
        lines.joinToString("\n")
    }

    internal fun folder(root: DocumentFile, path: String): DocumentFile? = path.split('/').fold<String, DocumentFile?>(root) { d, n -> d?.findFile(n) }

    private fun moveOne(ctx: Context, root: DocumentFile, folder: String, name: String, item: ImportTrash.Item): String {
        val src = folder(root, folder)?.findFile(name) ?: return ctx.getString(R.string.import_log_not_found, folder, name)
        return try {
            val dir = folder(root, folder)!!
            val trash = dir.findFile("geloescht")?.takeIf { it.isDirectory } ?: dir.createDirectory("geloescht")
                ?: return ctx.getString(R.string.import_log_trash_not_creatable, folder, name)
            val target = ImportLogCore.uniqueName({ trash.findFile(it) != null }, name)
            val dst = trash.createFile(src.type ?: "application/octet-stream", target) ?: return ctx.getString(R.string.import_log_target_not_creatable, folder, target, name)
            val copied = ctx.contentResolver.openInputStream(src.uri)?.use { inp ->
                ctx.contentResolver.openOutputStream(dst.uri)?.use { out -> inp.copyTo(out) }
            }
            if (copied == null) { dst.delete(); return ctx.getString(R.string.import_log_copy_failed, folder, name) }
            item.files["$folder/geloescht/${dst.name ?: target}"] = "$folder/$name"
            if (!src.delete()) return ctx.getString(R.string.import_log_delete_failed, folder, dst.name ?: target, name)
            ctx.getString(R.string.import_log_moved, folder, name, dst.name ?: target)
        } catch (e: Exception) { "$folder/$name: ${e.message}" }
    }
}
