package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Saves one (lab, date) group like the import (without scans): befunde/befund_<date>.csv and optionally Health Connect. */
class ImportSaver(private val ctx: Context) {
    data class SaveResult(
        val csvName: String?,
        val localDatabase: LocalLabDatabase.SaveResult,
        val phoneExportName: String?,
        val phoneExportError: String?,
        val hcWritten: Int,
        val hcSkipped: List<String>,
        val hcFailed: List<String>,
        val hcRefs: List<HcRef> = emptyList(),
        val batchId: String? = null,
    )

    private fun isoDate(d: String): String = d.split(".").let { "${it[2]}-${it[1]}-${it[0]}" }

    private fun uniqueName(dir: DocumentFile, base: String, ext: String): String {
        var n = "$base.$ext"; var k = 2
        while (dir.findFile(n) != null) { n = "${base}_$k.$ext"; k++ }
        return n
    }

    private fun buildResources(
        part: List<BefundRow>, iso: String, lab: String, matcher: ParamMatcher, seriesByName: Map<String, LabSeries>,
    ): Pair<List<String>, List<String>> {
        val ok = LinkedHashMap<String, String>(); val skipped = ArrayList<String>()
        for (r in part) {
            val m = matcher.match(r.name, r.einheit, r.referenz, r.wert, r.labor)
            val t = RowCheck.target(r, matcher, r.labor, m); val ziel = t.ziel
            if (t.reason == RowCheck.Lock.UNIT) { skipped += ctx.getString(R.string.import_skip_unit, r.name, r.einheit.ifBlank { "–" }); continue }
            if (ziel.isEmpty()) { skipped += ctx.getString(if (m.status == MatchStatus.NEU) R.string.import_saver_skip_new else R.string.import_saver_skip_no_value, r.name); continue }
            val entry = t.entry
            val info = matcher.info(ziel)
            if (r.berechnet.isNotEmpty()) { skipped += ctx.getString(R.string.import_saver_skip_derived, r.name); continue }
            if (entry == null || info == null || !info.export) { skipped += ctx.getString(R.string.import_saver_skip_not_exported, r.name); continue }
            val categories = (seriesByName[ziel]?.categories.orEmpty() + info.categories).distinct()
            val obs = FhirBuild.observation(r, iso, entry, info, categories, lab)
            if (obs == null) { skipped += ctx.getString(R.string.import_saver_skip_unreadable, r.name); continue }
            val id = obs.getString("id")
            if (id in ok) { skipped += ctx.getString(R.string.import_saver_skip_duplicate, r.name, id); continue }
            ok[id] = obs.toString()
        }
        return ok.values.toList() to skipped
    }

    /** [tree] null: no CSV (csvName = null), Health Connect still possible. Throws on folder/write errors. */
    suspend fun save(
        tree: Uri?, writeHc: Boolean, matcher: ParamMatcher, seriesByName: Map<String, LabSeries>,
        lab: String, dateDdMmYyyy: String, rows: List<BefundRow>,
    ): SaveResult {
        val iso = isoDate(dateDdMmYyyy)
        val csvName = if (tree == null) null else withContext(Dispatchers.IO) {
            val root = DocumentFile.fromTreeUri(ctx, tree) ?: error(ctx.getString(R.string.import_saver_folder_unreadable))
            val dirB = root.findFile("befunde") ?: root.createDirectory("befunde") ?: error(ctx.getString(R.string.import_saver_befunde_dir_failed))
            val name = uniqueName(dirB, "befund_$iso", "csv")
            val f = dirB.createFile("application/octet-stream", name) ?: error(ctx.getString(R.string.import_saver_csv_create_failed))
            ctx.contentResolver.openOutputStream(f.uri)?.use {
                it.write(BefundParser.toCsv(dateDdMmYyyy, rows, lab).toByteArray())
            } ?: throw IOException(ctx.getString(R.string.import_saver_csv_open_failed))
            f.name ?: name
        }
        val localDatabase = LocalLabDatabase(ctx)
        val localDbResult = try {
            withContext(Dispatchers.IO) {
                localDatabase.saveReviewedImport(lab, dateDdMmYyyy, csvName, rows, matcher, seriesByName)
            }
        } finally {
            localDatabase.close()
        }
        var exportError: String? = null
        val exportName = if (tree == null) null else withContext(Dispatchers.IO) {
            try {
                LocalLabReportExport.write(ctx, tree, lab, dateDdMmYyyy, rows)
            } catch (e: IOException) {
                exportError = e.message ?: ctx.getString(R.string.import_saver_unknown_write_error)
                null
            }
        }
        val kind = if (rows.isNotEmpty() && rows.all { it.manuell }) "manuell" else "import"
        val items = ImportLogCore.itemsFromRows(rows)
        // Always logged: without folder and Health Connect the value is in the database only and could not be deleted otherwise
        val fingerprint = LocalLabImportIdentity.fingerprint(lab, dateDdMmYyyy, rows)
        if (!writeHc) {
            val id = ImportLog.recordBatch(ctx, kind, lab, dateDdMmYyyy, csvName, emptyList(), emptyList(), items, fingerprint)
            return SaveResult(csvName, localDbResult, exportName, exportError, 0, emptyList(), emptyList(), emptyList(), id)
        }
        val (jsons, skipped) = buildResources(rows, iso, lab, matcher, seriesByName)
        // CSV and database are already written: report a Health Connect error as “not written” and still log the import
        val r = try { HealthWriter(ctx).upsertWithIds(jsons) } catch (e: CancellationException) { throw e }
            catch (e: Exception) { HealthWriter.UpsertResult(0, listOf(e.message ?: e.javaClass.simpleName), emptyList()) }
        val id = ImportLog.recordBatch(ctx, kind, lab, dateDdMmYyyy, csvName, emptyList(), r.refs, items, fingerprint)
        return SaveResult(csvName, localDbResult, exportName, exportError, r.written, skipped, r.failed, r.refs, id)
    }
}
