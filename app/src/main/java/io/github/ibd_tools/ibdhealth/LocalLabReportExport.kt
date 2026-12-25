package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.UUID

/** Publishes immutable report CSVs into the chosen sync folder. */
object LocalLabReportExport {
    const val DIRECTORY = "phone_exports"

    fun fileName(dateDdMmYyyy: String, fingerprint: String) = "${LocalLabImportIdentity.dateIso(dateDdMmYyyy)}-$fingerprint.csv"

    @Throws(IOException::class)
    fun write(
        context: Context,
        tree: Uri,
        laboratory: String,
        dateDdMmYyyy: String,
        rows: List<BefundRow>,
    ): String {
        val reportId = LocalLabImportIdentity.fingerprint(laboratory, dateDdMmYyyy, rows)
        val name = fileName(dateDdMmYyyy, reportId)
        val payload = BefundParser.toCsv(dateDdMmYyyy, rows, laboratory).toByteArray(StandardCharsets.UTF_8)
        val resolver = context.contentResolver
        try {
            val root = DocumentFile.fromTreeUri(context, tree) ?: throw IOException(context.getString(R.string.local_lab_export_folder_unreadable))
            val reports = root.findFile("befunde") ?: root.createDirectory("befunde")
                ?: throw IOException(context.getString(R.string.local_lab_export_befunde_dir_failed))
            val directory = reports.findFile(DIRECTORY) ?: reports.createDirectory(DIRECTORY)
                ?: throw IOException(context.getString(R.string.local_lab_export_dir_failed, DIRECTORY))
            if (!directory.isDirectory) throw IOException(context.getString(R.string.local_lab_export_not_a_folder, DIRECTORY))

            val existing = directory.findFile(name)
            if (existing != null) {
                val existingPayload = resolver.openInputStream(existing.uri)?.use { it.readBytes() }
                    ?: throw IOException(context.getString(R.string.local_lab_export_existing_unverifiable))
                if (!existingPayload.contentEquals(payload)) {
                    throw IOException(context.getString(R.string.local_lab_export_existing_differs, name))
                }
                return name
            }

            val temporaryName = ".$name.${UUID.randomUUID()}.tmp"
            val temporary = directory.createFile("text/csv", temporaryName)
                ?: throw IOException(context.getString(R.string.local_lab_export_temp_failed))
            var renamed = false
            try {
                val output = resolver.openOutputStream(temporary.uri)
                    ?: throw IOException(context.getString(R.string.local_lab_export_open_failed))
                output.use { it.write(payload); it.flush() }
                renamed = temporary.renameTo(name)
                if (!renamed && directory.findFile(name) == null) {
                    throw IOException(context.getString(R.string.local_lab_export_publish_failed))
                }
            } finally {
                if (!renamed) temporary.delete()   // after renaming, the object stands for the finished file
            }
            val published = directory.findFile(name)
                ?: throw IOException(context.getString(R.string.local_lab_export_published_missing))
            val publishedPayload = resolver.openInputStream(published.uri)?.use { it.readBytes() }
                ?: throw IOException(context.getString(R.string.local_lab_export_published_unverifiable))
            if (!publishedPayload.contentEquals(payload)) {
                throw IOException(context.getString(R.string.local_lab_export_published_mismatch))
            }
            return name
        } catch (e: SecurityException) {
            throw IOException(context.getString(R.string.local_lab_export_no_permission), e)
        }
    }
}
