package io.github.ibd_tools.ibdhealth

import io.github.ibd_tools.ibdhealth.mergeStools as mergeStoolLists
import io.github.ibd_tools.ibdhealth.mergeSymptoms as mergeSymptomLists
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZoneId
import java.util.UUID

/** Minimal file access (name relative to the data folder); write must be atomic (tmp + rename). */
interface StoolIo {
    fun read(name: String): String?
    fun write(name: String, text: String)
}

/**
 * A JSON file `{"v":1,"entries":[...]}` with load protection: individual broken entries are skipped; if the file
 * cannot be parsed, it is copied to `<name>.defekt-<timestamp>` before any overwrite. If it could not be read
 * (I/O error) or backed up, writing is locked ([locked]) until [reload] succeeds.
 * Not thread-safe; the caller synchronizes.
 */
internal class JsonEntriesFile<T>(
    private val io: StoolIo, val name: String, private val clock: () -> Long,
    private val fromJson: (JSONObject) -> T, private val toJson: (T) -> JSONObject, private val idOf: (T) -> String,
    private val modifiedOf: (T) -> Long,
) {
    private var list: List<T>? = null
    var loadError: UiText? = null; private set
    var locked: Boolean = false; private set

    fun get(): List<T> = list ?: load().also { list = it }

    /** Sets the list in memory and writes it unless locked. Returns the error text (null = ok). */
    fun set(l: List<T>): UiText? {
        list = l
        if (locked) return UiText(R.string.stool_core_not_saved_locked, name, loadError ?: UiText(R.string.stool_core_unknown))
        return try {
            val a = JSONArray(); l.forEach { a.put(toJson(it)) }
            io.write(name, JSONObject().put("v", 1).put("entries", a).toString()); loadError = null; null
        } catch (e: Exception) { UiText(R.string.stool_core_write_error, e.message ?: e.javaClass.simpleName) }
    }

    /** Reads again. On success the lock is lifted; entries changed in memory in the meantime are kept (newer `modified` wins). */
    fun reload(): Boolean {
        val mem = list ?: emptyList()
        list = null
        val l = load()
        list = if (locked) mem else (l + mem).groupBy(idOf).values.map { g -> g.maxByOrNull(modifiedOf)!! }
        return !locked
    }

    private fun backupName(): String {
        val ts = java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
            .format(java.time.Instant.ofEpochMilli(clock()).atZone(java.time.ZoneOffset.UTC))
        var n = "$name.defekt-$ts"; var i = 1
        while (try { io.read(n) != null } catch (e: Exception) { false }) n = "$name.defekt-$ts-${i++}"
        return n
    }

    private fun load(): List<T> {
        locked = false; loadError = null
        val text = try { io.read(name) } catch (e: Exception) {
            locked = true; loadError = UiText(R.string.stool_core_not_readable, name, e.message ?: e.javaClass.simpleName); return emptyList()
        } ?: return emptyList()
        val out = ArrayList<T>(); var skipped = 0; var parsable = true
        try {
            val a = JSONObject(text).getJSONArray("entries")
            for (i in 0 until a.length()) {
                try { out += fromJson(a.getJSONObject(i)) } catch (e: Exception) { skipped++ }
            }
        } catch (e: Exception) { parsable = false; out.clear() }
        if (parsable && skipped == 0) return out
        val b = backupName()
        try {
            io.write(b, text)
            loadError = if (parsable) UiText(R.string.stool_core_skipped, skipped, name, b)
                        else UiText(R.string.stool_core_backed_up, name, b)
        } catch (e: Exception) {
            locked = true
            loadError = UiText(R.string.stool_core_damaged_locked, name, e.message ?: e.javaClass.simpleName)
        }
        return out
    }
}

/**
 * Pure core of the local storage (stuhlgang.json, symptome.json). Delete = tombstone (deleted=true),
 * so that the CSV sync propagates deletions. Every change sets `modified` strictly increasing.
 */
class StoolCore(
    private val io: StoolIo,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val defaultZone: () -> String = { ZoneId.systemDefault().id },
) {
    companion object {
        const val STOOL_FILE = "stuhlgang.json"
        const val SYMPTOM_FILE = "symptome.json"

        fun stoolToJson(e: StoolEntry): JSONObject = JSONObject().put("id", e.id).put("t", e.time).put("z", e.zoneId)
            .put("b", e.bristol).put("blood", e.blood).put("mucus", e.mucus).put("note", e.note).put("m", e.modified).put("d", e.deleted)
            .also { o -> e.extras.night?.let { o.put("night", it) }; e.extras.urgent?.let { o.put("urgent", it) }; e.extras.late?.let { o.put("late", it) } }

        private fun answer(o: JSONObject, k: String): Boolean? = if (o.has(k)) o.optBoolean(k) else null

        fun stoolFromJson(o: JSONObject) = StoolEntry(o.getString("id"), o.getLong("t"), o.optString("z"), o.getInt("b"),
            o.optBoolean("blood", false), o.optString("note"), o.getLong("m"), o.optBoolean("d", false), o.optBoolean("mucus", false),
            StoolExtras(answer(o, "night"), answer(o, "urgent"), answer(o, "late")))

        fun symptomToJson(e: SymptomEntry): JSONObject = JSONObject().put("id", e.id).put("t", e.time).put("z", e.zoneId)
            .put("c", e.category).put("i", e.intensity).put("note", e.note).put("m", e.modified).put("d", e.deleted)

        fun symptomFromJson(o: JSONObject) = SymptomEntry(o.getString("id"), o.getLong("t"), o.optString("z"), o.getString("c"),
            o.getInt("i"), o.optString("note"), o.getLong("m"), o.optBoolean("d", false))
    }

    private val stoolFile = JsonEntriesFile(io, STOOL_FILE, clock, ::stoolFromJson, ::stoolToJson, { it.id }, { it.modified })
    private val symptomFile = JsonEntriesFile(io, SYMPTOM_FILE, clock, ::symptomFromJson, ::symptomToJson, { it.id }, { it.modified })

    /** Last write error (null = everything saved). */
    @Volatile var lastError: UiText? = null
        private set

    /** Notice about loading (skipped/unreadable entries, locked saving); null = everything read. */
    val loadError: List<UiText>? @Synchronized get() {
        st(); sy()
        return listOfNotNull(stoolFile.loadError, symptomFile.loadError).ifEmpty { null }
    }

    /** Re-reads locked or faulty files; true if nothing is locked any more. */
    @Synchronized fun reload(): Boolean {
        val a = stoolFile.reload(); val b = symptomFile.reload()
        if (a && b) lastError = null
        return a && b
    }

    private fun saved(err: UiText?) { lastError = err }

    @Synchronized private fun st(): List<StoolEntry> = stoolFile.get()
    @Synchronized private fun sy(): List<SymptomEntry> = symptomFile.get()

    private fun setStools(l: List<StoolEntry>) = saved(stoolFile.set(l))
    private fun setSymptoms(l: List<SymptomEntry>) = saved(symptomFile.set(l))

    private fun stamp(old: Long) = maxOf(clock(), old + 1)

    // ---- Bowel movements

    /** All entries including tombstones (for CSV and sync), ascending by time. */
    @Synchronized fun allStools(): List<StoolEntry> = st().sortedWith(compareBy({ it.time }, { it.id }))
    /** Visible entries, newest first. */
    @Synchronized fun stools(): List<StoolEntry> = st().filter { !it.deleted }.sortedWith(compareByDescending<StoolEntry> { it.time }.thenBy { it.id })

    @Synchronized fun addStool(bristol: Int, blood: Boolean = false, note: String = "", time: Long = clock(),
                               zoneId: String = defaultZone(), id: String = UUID.randomUUID().toString(), mucus: Boolean = false,
                               extras: StoolExtras = StoolExtras()): StoolEntry {
        require(bristol in StoolDefaults.BRISTOL_RANGE) { "Bristol 1–7" }
        val e = StoolEntry(id, time, zoneId, bristol, blood, note, clock(), mucus = mucus, extras = extras)
        setStools(st() + e)
        return e
    }

    /** Replaces the entry with the same ID (modified is set anew); null if unknown. */
    @Synchronized fun updateStool(e: StoolEntry): StoolEntry? {
        val cur = st().firstOrNull { it.id == e.id } ?: return null
        require(e.bristol in StoolDefaults.BRISTOL_RANGE) { "Bristol 1–7" }
        val n = e.copy(modified = stamp(cur.modified))
        setStools(st().map { if (it.id == e.id) n else it })
        return n
    }

    @Synchronized fun deleteStool(id: String): Boolean = markStool(id, true)
    @Synchronized fun undoDeleteStool(id: String): Boolean = markStool(id, false)
    private fun markStool(id: String, del: Boolean): Boolean {
        val cur = st().firstOrNull { it.id == id } ?: return false
        if (cur.deleted == del) return true
        if (cur.isEmptied) return false
        val n = cur.copy(deleted = del, modified = stamp(cur.modified))
        setStools(st().map { if (it.id == id) n else it })
        return true
    }

    /** Merges in CSV entries (latest `modified` wins). true if the local data has changed. */
    @Synchronized fun mergeStools(fromCsv: List<StoolEntry>): Boolean {
        val cur = st()
        val merged = mergeStoolLists(cur, fromCsv, clock())
        if (merged.toSet() == cur.toSet()) return false
        setStools(merged); return true
    }

    // ---- Symptoms

    @Synchronized fun allSymptoms(): List<SymptomEntry> = sy().sortedWith(compareBy({ it.time }, { it.id }))
    @Synchronized fun symptoms(): List<SymptomEntry> = sy().filter { !it.deleted }.sortedWith(compareByDescending<SymptomEntry> { it.time }.thenBy { it.id })

    @Synchronized fun addSymptom(category: String, intensity: Int = 1, note: String = "", time: Long = clock(),
                                 zoneId: String = defaultZone(), id: String = UUID.randomUUID().toString()): SymptomEntry {
        require(intensity in StoolDefaults.INTENSITY_RANGE) { "Stärke 1–3" }
        require(category.isNotBlank()) { "Kategorie fehlt" }
        val e = SymptomEntry(id, time, zoneId, category.trim(), intensity, note, clock())
        setSymptoms(sy() + e)
        return e
    }

    @Synchronized fun updateSymptom(e: SymptomEntry): SymptomEntry? {
        val cur = sy().firstOrNull { it.id == e.id } ?: return null
        require(e.intensity in StoolDefaults.INTENSITY_RANGE) { "Stärke 1–3" }
        val n = e.copy(modified = stamp(cur.modified))
        setSymptoms(sy().map { if (it.id == e.id) n else it })
        return n
    }

    @Synchronized fun deleteSymptom(id: String): Boolean = markSymptom(id, true)
    @Synchronized fun undoDeleteSymptom(id: String): Boolean = markSymptom(id, false)
    private fun markSymptom(id: String, del: Boolean): Boolean {
        val cur = sy().firstOrNull { it.id == id } ?: return false
        if (cur.deleted == del) return true
        if (cur.isEmptied) return false
        val n = cur.copy(deleted = del, modified = stamp(cur.modified))
        setSymptoms(sy().map { if (it.id == id) n else it })
        return true
    }

    @Synchronized fun mergeSymptoms(fromCsv: List<SymptomEntry>): Boolean {
        val cur = sy()
        val merged = mergeSymptomLists(cur, fromCsv, clock())
        if (merged.toSet() == cur.toSet()) return false
        setSymptoms(merged); return true
    }

    /** Removes the content of entries deleted long ago ([emptyTombstones]). */
    @Synchronized fun tidy() { if (loadError == null) { mergeStools(emptyList()); mergeSymptoms(emptyList()) } }

    @Synchronized fun isEmpty(): Boolean = st().none { !it.deleted } && sy().none { !it.deleted }
}
