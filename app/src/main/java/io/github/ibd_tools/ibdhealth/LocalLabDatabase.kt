package io.github.ibd_tools.ibdhealth

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import android.database.sqlite.SQLiteOpenHelper
import java.time.Instant

class LocalLabDatabase(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DATABASE_NAME, null, DATABASE_VERSION) {

    sealed interface SaveResult {
        data class Stored(val reportId: Long, val rowCount: Int, val retainedEarlierReport: Boolean) : SaveResult
        data class AlreadyStored(val reportId: Long, val rowCount: Int) : SaveResult
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE imported_report (
                id INTEGER PRIMARY KEY,
                fingerprint TEXT NOT NULL UNIQUE,
                collection_date TEXT NOT NULL,
                laboratory TEXT NOT NULL,
                csv_filename TEXT,
                imported_at TEXT NOT NULL,
                row_count INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE measurement (
                id INTEGER PRIMARY KEY,
                report_id INTEGER NOT NULL REFERENCES imported_report(id) ON DELETE CASCADE,
                row_position INTEGER NOT NULL,
                page INTEGER NOT NULL,
                source_name TEXT NOT NULL,
                target_name TEXT NOT NULL,
                value_text TEXT NOT NULL,
                flag TEXT NOT NULL,
                reference_text TEXT NOT NULL,
                unit TEXT NOT NULL,
                laboratory TEXT NOT NULL,
                section TEXT NOT NULL,
                target_factor REAL,
                categories TEXT NOT NULL,
                recognized_value TEXT NOT NULL,
                correction TEXT NOT NULL,
                calculated TEXT NOT NULL,
                manually_entered INTEGER NOT NULL,
                UNIQUE(report_id, row_position)
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX measurement_target_idx ON measurement(target_name)")
        db.execSQL("CREATE INDEX report_date_lab_idx ON imported_report(collection_date, laboratory)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw SQLiteException("No local lab database migration is defined from version $oldVersion to $newVersion.")
    }

    /** CSV name of the identical report if it is already stored (empty = stored without a CSV), otherwise null. */
    fun storedCsv(laboratory: String, dateDdMmYyyy: String, rows: List<BefundRow>): String? =
        readableDatabase.rawQuery("SELECT csv_filename FROM imported_report WHERE fingerprint = ?",
            arrayOf(LocalLabImportIdentity.fingerprint(laboratory, dateDdMmYyyy, rows))).use { if (it.moveToFirst()) it.getString(0).orEmpty() else null }

    fun saveReviewedImport(
        laboratory: String,
        dateDdMmYyyy: String,
        csvFilename: String?,
        rows: List<BefundRow>,
        matcher: ParamMatcher,
        seriesByName: Map<String, LabSeries>,
    ): SaveResult {
        require(laboratory.isNotBlank()) { "Labor muss angegeben sein." }
        require(rows.isNotEmpty()) { "Ein leerer Befund kann nicht gespeichert werden." }
        val isoDate = LocalLabImportIdentity.dateIso(dateDdMmYyyy)
        val fingerprint = LocalLabImportIdentity.fingerprint(laboratory, dateDdMmYyyy, rows)
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.rawQuery(
                "SELECT id, row_count FROM imported_report WHERE fingerprint = ?",
                arrayOf(fingerprint),
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    val alreadyStored = SaveResult.AlreadyStored(cursor.getLong(0), cursor.getInt(1))
                    db.setTransactionSuccessful()
                    return alreadyStored
                }
            }

            val retainedEarlierReport = db.rawQuery(
                "SELECT 1 FROM imported_report WHERE collection_date = ? AND laboratory = ? LIMIT 1",
                arrayOf(isoDate, laboratory),
            ).use { it.moveToFirst() }
            val reportValues = ContentValues().apply {
                put("fingerprint", fingerprint)
                put("collection_date", isoDate)
                put("laboratory", laboratory)
                if (csvFilename == null) putNull("csv_filename") else put("csv_filename", csvFilename)
                put("imported_at", Instant.now().toString())
                put("row_count", rows.size)
            }
            val reportId = db.insertOrThrow("imported_report", null, reportValues)
            rows.forEachIndexed { index, row ->
                val rowLabor = row.labor.ifBlank { laboratory }
                val resolved = RowCheck.target(row, matcher, rowLabor)
                val target = resolved.ziel; val mapping = resolved.entry
                val info = target.takeIf { it.isNotBlank() }?.let(matcher::info)
                val categories = (seriesByName[target]?.categories.orEmpty() + info?.categories.orEmpty())
                    .distinct()
                    .joinToString(";")
                val values = ContentValues().apply {
                    put("report_id", reportId)
                    put("row_position", index)
                    put("page", row.seite)
                    put("source_name", row.name)
                    put("target_name", target)
                    put("value_text", row.wert)
                    put("flag", row.flag)
                    put("reference_text", row.referenz)
                    put("unit", row.einheit)
                    put("laboratory", rowLabor)
                    put("section", if (row.manuell) "manuell" else "")
                    if (mapping == null) putNull("target_factor") else put("target_factor", mapping.faktor)
                    put("categories", categories)
                    put("recognized_value", row.gelesen)
                    put("correction", row.korrigiert)
                    put("calculated", row.berechnet)
                    put("manually_entered", if (row.manuell) 1 else 0)
                }
                db.insertOrThrow("measurement", null, values)
            }
            db.setTransactionSuccessful()
            return SaveResult.Stored(reportId, rows.size, retainedEarlierReport)
        } finally {
            db.endTransaction()
        }
    }

    /** ID of the report of one import: by fingerprint; for older log entries see [findOldImport]. */
    fun findImport(b: Batch): Long? = b.fingerprint?.let { fp ->
        readableDatabase.rawQuery("SELECT id FROM imported_report WHERE fingerprint = ?", arrayOf(fp)).use { if (it.moveToFirst()) it.getLong(0) else null }
    } ?: findOldImport(b.lab, b.dateDdMmYyyy, b.csvName, b.items.size)

    fun report(id: Long): Backup.LabReport = Backup.LabReport(
        query("imported_report", BackupExport.REPORT_COLUMNS, "id = ?", id).single(), query("measurement", BackupExport.ROW_COLUMNS, "report_id = ?", id))

    private fun query(table: String, columns: List<String>, where: String, id: Long): List<Map<String, Any?>> =
        readableDatabase.query(table, columns.toTypedArray(), where, arrayOf(id.toString()), null, null, if (table == "measurement") "row_position" else null).use { c ->
            buildList { while (c.moveToNext()) add(columns.withIndex().associate { (i, n) -> n to when (c.getType(i)) {
                android.database.Cursor.FIELD_TYPE_NULL -> null; android.database.Cursor.FIELD_TYPE_INTEGER -> c.getLong(i)
                android.database.Cursor.FIELD_TYPE_FLOAT -> c.getDouble(i); else -> c.getString(i)
            } }) }
        }

    /** The rows go with the report (ON DELETE CASCADE). */
    fun deleteReport(id: Long): Int = writableDatabase.delete("imported_report", "id = ?", arrayOf(id.toString()))

    /** By CSV name, or without a CSV only if exactly one report without a CSV matches lab, date and number of rows. */
    private fun findOldImport(laboratory: String, dateDdMmYyyy: String, csvFilename: String?, rowCount: Int): Long? {
        val base = "collection_date = ? AND laboratory = ?"
        val args = arrayOf(LocalLabImportIdentity.dateIso(dateDdMmYyyy), laboratory)
        val (where, last) = if (csvFilename != null) "csv_filename = ?" to csvFilename else "csv_filename IS NULL AND row_count = ?" to rowCount.toString()
        val ids = readableDatabase.rawQuery("SELECT id FROM imported_report WHERE $base AND $where", args + last)
            .use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
        return ids.singleOrNull()
    }

    companion object {
        const val DATABASE_NAME = "local_lab_results.db"
        private const val DATABASE_VERSION = 1
    }
}
