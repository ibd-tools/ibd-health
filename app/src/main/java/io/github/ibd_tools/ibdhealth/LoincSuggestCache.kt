package io.github.ibd_tools.ibdhealth

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

/** Input/output of the cache file; this keeps the Android-free logic testable without a file system. */
interface SuggestCacheIo {
    /** Content, or null if there is no (readable) file. */
    fun read(): String?
    /** Replaces the content completely (atomically, so an abort never leaves half a file behind). */
    fun write(text: String)
}

/** File with atomic writes: first a temp file in the same folder, then rename. */
class FileSuggestCacheIo(private val file: File) : SuggestCacheIo {
    override fun read(): String? = try { if (file.isFile) file.readText(Charsets.UTF_8) else null } catch (_: Exception) { null }
    override fun write(text: String) {
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text, Charsets.UTF_8)
        try {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}

/** Identifies catalog and algorithm; if any field differs, the whole cache is invalid. */
data class SuggestCacheSignature(val version: Int, val assetBytes: Long, val entryCount: Int, val fingerprint: Long) {
    companion object {
        /** Content checksum over the fields relevant for suggestions (also catches changed sync/app catalogs with the same row count). */
        fun fingerprint(catalog: List<CatalogEntry>): Long {
            var h = 1125899906842597L
            for (e in catalog) {
                h = 31 * h + e.code.hashCode()
                h = 31 * h + e.longName.hashCode()
                h = 31 * h + e.deLong.hashCode()
                h = 31 * h + e.ucum.hashCode()
                h = 31 * h + e.exampleUnits.hashCode()
                h = 31 * h + (e.rank ?: 0)
            }
            return h
        }

        fun of(catalog: List<CatalogEntry>, assetBytes: Long, version: Int = LoincReconcile.CACHE_VERSION) =
            SuggestCacheSignature(version, assetBytes, catalog.size, fingerprint(catalog))
    }
}

/**
 * Persistent cache of the LOINC suggestions (key key|name|unit as in [LoincReconcile.prepare]).
 * Candidates are stored only as code, score and unit fit; catalog entry and hit display
 * are re-resolved from the current catalog on load, so that the result matches a fresh one.
 */
class LoincSuggestCache(private val io: SuggestCacheIo) {
    /** Loaded entries; empty if the file is missing, corrupt or does not match. Entries with an unknown code are discarded. */
    fun load(sig: SuggestCacheSignature, byCode: Map<String, CatalogEntry>): MutableMap<String, LoincReconcile.Item> {
        val out = java.util.concurrent.ConcurrentHashMap<String, LoincReconcile.Item>()
        try {
            val text = io.read() ?: return out
            val root = JSONObject(text)
            val h = root.getJSONObject("header")
            val got = SuggestCacheSignature(h.getInt("version"), h.getLong("assetBytes"), h.getInt("entryCount"), h.getLong("fingerprint"))
            if (got != sig) return out
            val items = root.getJSONArray("items")
            for (i in 0 until items.length()) {
                val o = items.getJSONObject(i)
                val item = parseItem(o, byCode) ?: continue
                out[o.getString("ck")] = item
            }
        } catch (_: Exception) { out.clear() }
        return out
    }

    private fun parseItem(o: JSONObject, byCode: Map<String, CatalogEntry>): LoincReconcile.Item? {
        val name = o.getString("name")
        val unit = o.getString("unit")
        val kind = LoincReconcile.Kind.valueOf(o.getString("kind"))
        val cs = o.getJSONArray("c")
        val cands = ArrayList<LoincReconcile.Candidate>(cs.length())
        for (j in 0 until cs.length()) {
            val c = cs.getJSONObject(j)
            val e = byCode[c.getString("code")] ?: return null
            val score = c.getDouble("score")
            val fit = LoincReconcile.UnitFit.valueOf(c.getString("fit"))
            cands += LoincReconcile.Candidate(e, score, fit, LoincSearch.hit(e, score), LoincReconcile.matchReasons(name, unit, e, fit))
        }
        return LoincReconcile.Item(name, o.getString("key"), unit, kind, cands)
    }

    fun serialize(sig: SuggestCacheSignature, items: Map<String, LoincReconcile.Item>): String {
        val arr = JSONArray()
        for ((ck, it) in items.entries.sortedBy { it.key }) {
            val cs = JSONArray()
            it.candidates.forEach { c -> cs.put(JSONObject().put("code", c.entry.code).put("score", c.score).put("fit", c.fit.name)) }
            arr.put(JSONObject().put("ck", ck).put("name", it.name).put("key", it.key).put("unit", it.unit).put("kind", it.kind.name).put("c", cs))
        }
        val h = JSONObject().put("version", sig.version).put("assetBytes", sig.assetBytes)
            .put("entryCount", sig.entryCount).put("fingerprint", sig.fingerprint)
        return JSONObject().put("header", h).put("items", arr).toString()
    }

    /** Writes only entries that belong to [series] (orphaned series are dropped). Returns: number of entries written. */
    fun save(sig: SuggestCacheSignature, items: Map<String, LoincReconcile.Item>, series: List<LabSeries>): Int {
        val live = series.filter { !LoincReconcile.isDerived(it) }.map { "${it.key}|${it.name}|${it.unit}" }.toHashSet()
        val keep = items.filterKeys { it in live }
        io.write(serialize(sig, keep))
        return keep.size
    }
}
