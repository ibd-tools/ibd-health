package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** JSON form of an import that is still being checked. Pure. */
object ImportDraftJson {
    data class Source(val file: String, val mime: String, val skipped: List<Int> = emptyList())
    data class Draft(val saved: Long, val rows: List<BefundRow>, val sources: List<Source>)

    fun write(d: Draft): String = JSONObject().put("v", 1).put("saved", d.saved)
        .put("sources", JSONArray().also { a -> d.sources.forEach { a.put(JSONObject().put("f", it.file).put("m", it.mime).put("skipped", JSONArray(it.skipped))) } })
        .put("rows", JSONArray().also { a -> d.rows.forEach { a.put(row(it)) } }).toString()

    fun read(text: String): Draft {
        val o = JSONObject(text); val s = o.getJSONArray("sources"); val r = o.getJSONArray("rows")
        return Draft(o.getLong("saved"), (0 until r.length()).map { row(r.getJSONObject(it)) },
            (0 until s.length()).map { s.getJSONObject(it).let { x -> Source(x.getString("f"), x.getString("m"), x.optJSONArray("skipped")?.let { k -> (0 until k.length()).map { i -> k.getInt(i) } }.orEmpty()) } })
    }

    private fun row(r: BefundRow) = JSONObject().put("seite", r.seite).put("name", r.name).put("wert", r.wert).put("flag", r.flag).put("referenz", r.referenz)
        .put("einheit", r.einheit).put("gelesen", r.gelesen).put("ziel", r.ziel).put("korrigiert", r.korrigiert).put("berechnet", r.berechnet)
        .put("abnahme", r.abnahme).put("labor", r.labor).put("quelle", r.quelle).put("kopfGeerbt", r.kopfGeerbt).put("manuell", r.manuell)
        .put("uneinig", r.uneinig).put("uneinigOk", r.uneinigOk)
        .put("flagAbgeleitet", r.flagAbgeleitet).put("digital", r.digital).put("material", r.material).put("datumGeraten", r.datumGeraten)

    private fun row(o: JSONObject) = BefundRow(o.getInt("seite"), o.getString("name"), o.getString("wert"), o.getString("flag"), o.getString("referenz"),
        o.getString("einheit"), o.getString("gelesen"), o.getString("ziel"), o.getString("korrigiert"), o.getString("berechnet"), o.getString("abnahme"),
        o.getString("labor"), o.getInt("quelle"), o.getBoolean("kopfGeerbt"), o.getBoolean("manuell"), o.getString("uneinig"), o.getBoolean("uneinigOk"),
        o.optBoolean("flagAbgeleitet"), o.optBoolean("digital"), o.optString("material"), o.optBoolean("datumGeraten"))
}

/** Keeps an unfinished import (rows and copies of the read files) in filesDir until it is saved or discarded. */
object ImportDraft {
    private const val FILE = "import_entwurf.json"
    private const val DIR = "import_entwurf"
    private fun dir(ctx: Context) = File(ctx.filesDir, DIR)
    private fun json(ctx: Context) = File(ctx.filesDir, FILE)

    /** Copies the read files into the app: access to picked files ends with the process. A file that cannot be copied keeps its URI. Copies in [keep] stay. Blocking. */
    fun adopt(ctx: Context, sources: List<ReadSource>, keep: List<ReadSource> = emptyList()): List<ReadSource> {
        val d = dir(ctx).apply { mkdirs() }; val kept = keep.mapNotNull { it.uri.path }.toSet(); val old = d.listFiles().orEmpty().filter { it.path !in kept }; val stamp = System.currentTimeMillis()
        val out = sources.mapIndexed { i, s ->
            val f = File(d, "${stamp}_$i")
            try {
                (ctx.contentResolver.openInputStream(s.uri) ?: error("open")).use { inp -> f.outputStream().use { inp.copyTo(it) } }
                CaptureCache.delete(ctx, listOf(s.uri))
                s.copy(uri = Uri.fromFile(f))
            } catch (e: Exception) { f.delete(); s }
        }
        old.forEach { it.delete() }
        return out
    }

    /** Saves the state; without rows the draft is removed. Blocking. */
    @Synchronized fun save(ctx: Context, rows: List<BefundRow>, sources: List<ReadSource>) {
        if (rows.isEmpty()) { json(ctx).delete(); return }
        val d = dir(ctx).path
        AtomicFileIo.writeText(json(ctx), ImportDraftJson.write(ImportDraftJson.Draft(System.currentTimeMillis(), rows,
            sources.map { s -> ImportDraftJson.Source(s.uri.path?.takeIf { s.uri.scheme == "file" && File(it).parent == d }?.let { File(it).name }.orEmpty(), s.mime,
                s.skippedPages + s.pages.indices.filter { s.pages[it].kind == PageKind.KEIN_BEFUND }.map { it + 1 }) })))
    }

    /** null = no draft. Row numbers refer to the source list, so it keeps its length even if a file is gone. Blocking. */
    @Synchronized fun load(ctx: Context): Pair<ImportDraftJson.Draft, List<ReadSource>>? {
        val f = json(ctx); if (!f.exists()) return null
        val d = try { ImportDraftJson.read(f.readText()) } catch (e: Exception) { return null }
        if (d.rows.isEmpty()) return null
        return d to d.sources.map { ReadSource(Uri.fromFile(File(dir(ctx), File(it.file.ifEmpty { "-" }).name)), it.mime, emptyList(), skippedPages = it.skipped) }
    }

    /** Copies left without a draft (e.g. after a scan that could not be copied) go after a day. */
    @Synchronized fun cleanOld(ctx: Context, now: Long = System.currentTimeMillis()) {
        if (!json(ctx).exists()) CaptureCache.stale(dir(ctx), now).forEach { it.delete() }
    }

    @Synchronized fun clear(ctx: Context) { json(ctx).delete(); dir(ctx).deleteRecursively() }
}
