package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.database.Cursor
import android.net.Uri
import java.io.IOException

/** Collects all app data for [Backup] and writes the file. Anything that could not be read is reported, never left out silently. */
object BackupExport {
    enum class Gap { DIARY, HRV, IMPORT_LOG, HEALTH_CONNECT }
    data class Result(val data: Backup.Data, val gaps: Set<Gap>)

    /** Preference files in the backup. Not included: device-bound state (Health Connect source, widget). */
    val PREF_FILES = listOf("viewer_prefs", "user_params_store", "loinc_assign_store", "energy_calib", "hrv_prefs",
        "experimental_features", "trends", "ui", "import")
    /** Folder permissions belong to one installation. */
    val SKIPPED_KEYS = setOf("tree")

    val REPORT_COLUMNS = listOf("fingerprint", "collection_date", "laboratory", "csv_filename", "imported_at", "row_count")
    val ROW_COLUMNS = listOf("row_position", "page", "source_name", "target_name", "value_text", "flag", "reference_text", "unit",
        "laboratory", "section", "target_factor", "categories", "recognized_value", "correction", "calculated", "manually_entered")

    suspend fun collect(ctx: Context, mapping: String): Result {
        val app = ctx.applicationContext
        val gaps = LinkedHashSet<Gap>()
        val diary = StoolRepo.core(app); val flares = FlareRepo.core(app)
        if (diary.loadError != null || flares.loadError != null) gaps += Gap.DIARY
        val (hrv, badLines) = HrvStore.stored(app)
        if (badLines > 0) gaps += Gap.HRV
        val batches = try { ImportLog.all(app) } catch (e: Exception) { gaps += Gap.IMPORT_LOG; emptyList() }
        val hc = try { HealthRepo(app).rawResources() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        if (hc?.complete != true) gaps += Gap.HEALTH_CONNECT
        val prefs = PREF_FILES.associateWith { f ->
            app.getSharedPreferences(f, Context.MODE_PRIVATE).all.filterKeys { it !in SKIPPED_KEYS }.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
        }.filterValues { it.isNotEmpty() }
        return Result(Backup.Data(diary.allStools(), diary.allSymptoms(), flares.all(), hrv, batches, reports(app), prefs,
            hc?.labs.orEmpty(), hc?.meds.orEmpty(), mapping), gaps)
    }

    private fun reports(ctx: Context): List<Backup.LabReport> {
        val db = LocalLabDatabase(ctx)
        try {
            val out = ArrayList<Backup.LabReport>()
            db.readableDatabase.query("imported_report", listOf("id").plus(REPORT_COLUMNS).toTypedArray(), null, null, null, null, "id").use { c ->
                while (c.moveToNext()) {
                    val rows = ArrayList<Map<String, Any?>>()
                    db.readableDatabase.query("measurement", ROW_COLUMNS.toTypedArray(), "report_id = ?", arrayOf(c.getLong(0).toString()), null, null, "row_position")
                        .use { r -> while (r.moveToNext()) rows += values(r, ROW_COLUMNS, 0) }
                    out += Backup.LabReport(values(c, REPORT_COLUMNS, 1), rows)
                }
            }
            return out
        } finally { db.close() }
    }

    private fun values(c: Cursor, names: List<String>, offset: Int): Map<String, Any?> = names.withIndex().associate { (i, n) ->
        n to when (c.getType(i + offset)) {
            Cursor.FIELD_TYPE_NULL -> null
            Cursor.FIELD_TYPE_INTEGER -> c.getLong(i + offset)
            Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i + offset)
            else -> c.getString(i + offset)
        }
    }

    /** Writes the file, reads it back and checks every hash, so that “saved” means “can be read again”. */
    fun write(ctx: Context, uri: Uri, data: Backup.Data) {
        val bytes = Backup.encode(data, ctx.packageName, System.currentTimeMillis())
        (ctx.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("openOutputStream")).use { it.write(bytes); it.flush() }
        val back = (ctx.contentResolver.openInputStream(uri) ?: throw IOException("openInputStream")).use { it.readBytes() }
        Backup.decode(back)
        if (!back.contentEquals(bytes)) throw IOException("read-back differs")
    }
}
