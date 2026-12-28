package io.github.ibd_tools.ibdhealth

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.util.UUID

/** Pure core of the local storage (schuebe.json); deletion = tombstone, `modified` increases strictly. */
class FlareCore(
    private val io: StoolIo,
    private val clock: () -> Long = { System.currentTimeMillis() },
) {
    companion object {
        const val FILE = "schuebe.json"

        fun toJson(e: Flare): JSONObject = JSONObject().put("id", e.id).put("s", e.start.toString())
            .put("e", e.end?.toString() ?: "").put("v", e.severity).put("k", FlareKind.legacy(e.kinds)).put("ks", FlareKind.tokens(e.kinds))
            .put("note", e.note).put("m", e.modified).put("d", e.deleted)

        fun fromJson(o: JSONObject) = Flare(o.getString("id"), LocalDate.parse(o.getString("s")),
            o.optString("e").takeIf { it.isNotEmpty() }?.let { LocalDate.parse(it) }, o.getInt("v"),
            FlareKind.fromTokens(o.optString("ks")).ifEmpty { setOf(FlareKind.fromToken(o.optString("k")) ?: FlareKind.SYMPTOMATISCH) }, o.optString("note"), o.getLong("m"),
            o.optBoolean("d", false)).normalized()
    }

    private val file = JsonEntriesFile(io, FILE, clock, ::fromJson, ::toJson, { it.id }, { it.modified })

    /** Last write error (null = everything saved). */
    @Volatile var lastError: UiText? = null
        private set

    /** Notice about loading (skipped/unreadable entries, saving locked); null = everything read. */
    val loadError: UiText? @Synchronized get() { cur(); return file.loadError }

    /** Reads the file again (lifts a write lock if it succeeds). */
    @Synchronized fun reload(): Boolean { val ok = file.reload(); if (ok) lastError = null; return ok }

    @Synchronized private fun cur(): List<Flare> = file.get()

    private fun set(l: List<Flare>) { lastError = file.set(l) }

    private fun stamp(old: Long) = maxOf(clock(), old + 1)

    /** All entries including tombstones, ascending by start. */
    @Synchronized fun all(): List<Flare> = cur().sortedWith(compareBy({ it.start }, { it.id }))
    /** Visible flares, ascending by start. */
    @Synchronized fun periods(): List<Flare> = periodsOf(cur())

    /** Creates a flare. null if the end is before the start (rejected, nothing saved; [FlareDefaults.validate]). */
    @Synchronized fun add(start: LocalDate, end: LocalDate?, severity: Int, kinds: Set<FlareKind>, note: String = "",
                          id: String = UUID.randomUUID().toString()): Flare? {
        require(severity in FlareDefaults.SEVERITY_RANGE) { "Stärke 1–3" }
        require(kinds.isNotEmpty())
        if (FlareDefaults.validate(start, end) != null) return null
        val e = Flare(id, start, end, severity, kinds, note, clock())
        set(cur() + e)
        return e
    }

    /** Replaces the flare with the same ID; null if unknown or the end is before the start (rejected). */
    @Synchronized fun update(e: Flare): Flare? {
        val c = cur().firstOrNull { it.id == e.id } ?: return null
        require(e.severity in FlareDefaults.SEVERITY_RANGE) { "Stärke 1–3" }
        require(e.kinds.isNotEmpty())
        if (FlareDefaults.validate(e.start, e.end) != null) return null
        val n = e.copy(modified = stamp(c.modified))
        set(cur().map { if (it.id == e.id) n else it })
        return n
    }

    /** Sets the end of a flare; null if unknown or the end is before the start (rejected). */
    @Synchronized fun endFlare(id: String, date: LocalDate): Flare? {
        val c = cur().firstOrNull { it.id == id && !it.deleted } ?: return null
        return update(c.copy(end = date))
    }

    @Synchronized fun delete(id: String): Boolean = mark(id, true)
    @Synchronized fun undoDelete(id: String): Boolean = mark(id, false)
    private fun mark(id: String, del: Boolean): Boolean {
        val c = cur().firstOrNull { it.id == id } ?: return false
        if (c.deleted == del) return true
        if (c.isEmptied) return false
        val n = c.copy(deleted = del, modified = stamp(c.modified))
        set(cur().map { if (it.id == id) n else it })
        return true
    }

    @Synchronized fun tidy() { if (loadError == null) merge(emptyList()) }

    @Synchronized fun merge(fromCsv: List<Flare>): Boolean {
        val c = cur()
        val merged = mergeFlares(c, fromCsv, clock())
        if (merged.toSet() == c.toSet()) return false
        set(merged); return true
    }
}
