package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * Deleted imports and single values, kept for [Trash.DAYS] days so that they can be restored: one small [Backup] file each in
 * filesDir/papierkorb. Files of the sync folder stay in geloescht/ there; [Item.files] says where they came from.
 */
object ImportTrash {
    const val DIR = "papierkorb"
    private const val FILES = "files"

    class Item(val batch: Batch, val id: String = UUID.randomUUID().toString(), val time: Long = System.currentTimeMillis()) {
        /** FHIR JSON of the deleted Health Connect entries. */
        var values: List<String> = emptyList()
        var report: Backup.LabReport? = null
        /** Path in geloescht/ → original path. */
        val files = LinkedHashMap<String, String>()
    }

    fun encode(i: Item): ByteArray = Backup.encode(Backup.Data(batches = listOf(i.batch), reports = listOfNotNull(i.report), hcLabs = i.values,
        prefs = mapOf(FILES to i.files)), i.id, i.time)

    fun decode(b: ByteArray): Item = Backup.decode(b).let { l ->
        Item(l.data.batches.single(), l.app, l.createdMillis).apply {
            values = l.data.hcLabs; report = l.data.reports.firstOrNull()
            l.data.prefs[FILES].orEmpty().forEach { (k, v) -> files[k] = v.toString() }
        }
    }

    private fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, DIR)
    private fun file(ctx: Context, id: String) = File(dir(ctx), "$id.zip")

    /** Throws if it cannot be written: then nothing may be deleted. */
    fun save(ctx: Context, i: Item) {
        val f = file(ctx, i.id); dir(ctx).mkdirs()
        val tmp = File(dir(ctx), "${i.id}.tmp")
        try { tmp.writeBytes(encode(i)); if (!tmp.renameTo(f)) throw IOException(f.name) } finally { tmp.delete() }
    }
    fun remove(ctx: Context, id: String) { file(ctx, id).delete() }

    fun all(ctx: Context, now: Long = System.currentTimeMillis()): List<Item> = dir(ctx).listFiles { f -> f.extension == "zip" }.orEmpty()
        .mapNotNull { runCatching { decode(it.readBytes()) }.getOrNull() }.filter { !Trash.expired(it.time, now) }.sortedByDescending { it.time }

    fun purge(ctx: Context, now: Long = System.currentTimeMillis()) {
        for (f in dir(ctx).listFiles().orEmpty()) if (Trash.expired(runCatching { decode(f.readBytes()).time }.getOrDefault(f.lastModified()), now)) f.delete()
    }

    /** Puts everything back. Returns what did not work; the item then stays in the trash. */
    suspend fun restore(ctx: Context, i: Item): List<UiText> {
        val problems = ArrayList<UiText>(); val ids = i.values.mapTo(HashSet()) { org.json.JSONObject(it).optString("id") }
        var refs = emptyList<HcRef>()
        if (i.values.isNotEmpty()) {
            val w = HealthWriter(ctx)
            if (!w.available() || !w.hasPermission()) return listOf(UiText(R.string.backup_hc_denied))
            val r = w.upsertWithIds(i.values); refs = r.refs
            r.failed.forEach { problems += UiText(R.string.deleted_text, it.substringAfter(": ")) }
        }
        i.report?.let { BackupRestore.insertReports(ctx, listOf(it)) }
        val root = CsvMirror.treeUri(ctx)?.let { DocumentFile.fromTreeUri(ctx, it) }
        for ((from, to) in i.files) if (root == null || !moveBack(ctx, root, from, to)) problems += UiText(R.string.deleted_file_missing, to)
        val b = i.batch
        // Values another import still holds were never deleted and keep their reference
        if (b.kind != "wert" && b.kind != "alt") ImportLog.record(ctx, b.copy(deleted = false, deletedAt = 0,
            hcIds = b.hcIds.mapNotNull { r -> if (r.resourceId in ids) refs.firstOrNull { it.resourceId == r.resourceId } else r }))
        else ImportLog.valuesRestored(ctx, refs.mapTo(HashSet()) { it.resourceId })
        if (problems.isEmpty()) remove(ctx, i.id)
        return problems
    }

    private fun moveBack(ctx: Context, root: DocumentFile, from: String, to: String): Boolean = try {
        val src = BatchDeleter.folder(root, from); val dir = BatchDeleter.folder(root, to.substringBeforeLast('/')); val name = to.substringAfterLast('/')
        if (src == null || dir == null) dir?.findFile(name) != null   // already back
        else {
            val dst = dir.findFile(name) ?: dir.createFile(src.type ?: "application/octet-stream", name)
            val copied = dst?.let { d -> ctx.contentResolver.openInputStream(src.uri)?.use { i -> ctx.contentResolver.openOutputStream(d.uri, "wt")?.use { i.copyTo(it) } } }
            if (copied == null) false else { src.delete(); true }
        }
    } catch (e: Exception) { false }
}
