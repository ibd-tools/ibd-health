package io.github.ibd_tools.ibdhealth

import android.content.res.Resources
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Reference to a resource of the app's own data source written to Health Connect. */
data class HcRef(val resourceId: String, val sourceId: String) : java.io.Serializable

/** Result of HealthWriter.delete: requested (unique references), actually deleted, skipped (foreign source). */
data class HcDeleteResult(val requested: Int, val deleted: Int, val skipped: Int) {
    val complete: Boolean get() = deleted == requested

    /** Notice if not everything was deleted; otherwise null. */
    fun note(): UiText? = when {
        complete -> null
        skipped > 0 -> UiText(R.string.import_log_core_note_skipped, deleted, requested, skipped)
        else -> UiText(R.string.import_log_core_note, deleted, requested)
    }
}

/** One value of a batch, as shown in the list: "parameter: value unit". */
data class LogItem(val parameter: String, val display: String, val unit: String)

/** One save operation: one import block (one lab, one date) or one „Wert hinzufügen“. */
data class Batch(
    val id: String,
    val timeMillis: Long,
    val kind: String,                 // "import" | "manuell" (manual)
    val lab: String,
    val dateDdMmYyyy: String,
    val csvName: String?,
    val scanNames: List<String>,
    val hcIds: List<HcRef>,
    val items: List<LogItem>,
    val deleted: Boolean = false,
    /** Identity of the stored report ([LocalLabImportIdentity.fingerprint]); null in old entries. */
    val fingerprint: String? = null,
    val deletedAt: Long = 0,
)

/** Unreadable or damaged log; [parts] are the messages to display. */
class ImportLogException(val parts: List<UiText>) : IllegalStateException("importe.json")

/** Parts of the displayed title of a batch; [lab] is blank if unknown. */
data class LogTitle(val time: String, val lab: String, val date: String, val count: Int) {
    fun text(res: Resources): String = res.getQuantityString(R.plurals.import_log_core_title, count,
        shown(time), lab.ifBlank { res.getString(R.string.import_log_core_lab_unknown) }, shown(date), count)

    /** The date at the start in the format of the app language, the rest (time) as it is. */
    private fun shown(s: String): String =
        AddValueHelp.parse(s.take(10))?.let { it.format(DATE_LONG) + s.drop(10).replaceFirst(" ", ", ") } ?: s
}

/** Minimal file access so the core is testable without Android. write must be atomic (tmp + rename). */
interface LogIo {
    fun read(): String?
    fun write(text: String)
    /** Backs up the raw text under [name] next to the log (before overwriting a damaged file). */
    fun writeBackup(name: String, text: String) { throw UnsupportedOperationException("keine Sicherung möglich") }
}

/** Pure core of the import log (JSON list, stored oldest first, at most [max] entries). */
class ImportLogCore(private val io: LogIo, private val max: Int = MAX, private val now: () -> Long = System::currentTimeMillis) {
    companion object {
        const val MAX = 1000

        fun toJson(b: Batch): JSONObject = JSONObject()
            .put("id", b.id).put("t", b.timeMillis).put("kind", b.kind).put("lab", b.lab).put("date", b.dateDdMmYyyy)
            .put("csv", b.csvName ?: JSONObject.NULL)
            .put("scans", JSONArray(b.scanNames))
            .put("hc", JSONArray().also { a -> b.hcIds.forEach { a.put(JSONObject().put("r", it.resourceId).put("s", it.sourceId)) } })
            .put("items", JSONArray().also { a -> b.items.forEach { a.put(JSONObject().put("p", it.parameter).put("d", it.display).put("u", it.unit)) } })
            .put("deleted", b.deleted).put("fp", b.fingerprint ?: JSONObject.NULL).put("da", b.deletedAt)

        fun fromJson(o: JSONObject): Batch {
            val scans = o.optJSONArray("scans") ?: JSONArray()
            val hc = o.optJSONArray("hc") ?: JSONArray()
            val items = o.optJSONArray("items") ?: JSONArray()
            return Batch(
                id = o.getString("id"), timeMillis = o.getLong("t"), kind = o.optString("kind", "import"),
                lab = o.optString("lab"), dateDdMmYyyy = o.optString("date"),
                csvName = if (o.isNull("csv")) null else o.optString("csv").ifEmpty { null },
                scanNames = (0 until scans.length()).map { scans.getString(it) },
                hcIds = (0 until hc.length()).map { hc.getJSONObject(it).let { h -> HcRef(h.getString("r"), h.getString("s")) } },
                items = (0 until items.length()).map { items.getJSONObject(it).let { x -> LogItem(x.optString("p"), x.optString("d"), x.optString("u")) } },
                deleted = o.optBoolean("deleted", false),
                fingerprint = if (o.isNull("fp")) null else o.optString("fp").ifEmpty { null }, deletedAt = o.optLong("da"),
            )
        }

        /** Values of a batch from the saved rows: parameter = chosen target parameter, otherwise the name as read. */
        fun itemsFromRows(rows: List<BefundRow>): List<LogItem> =
            rows.filter { it.name.isNotBlank() || it.ziel.isNotBlank() }
                .map { LogItem(it.ziel.ifBlank { it.name }.trim(), it.wert.trim(), it.einheit.trim()) }

        /** „dd.MM.yyyy HH:mm · lab · collection dd.MM.yyyy · N values“ (displayed title, see [LogTitle.text]) */
        fun title(b: Batch, zone: ZoneId = ZoneId.systemDefault()): LogTitle {
            val t = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(zone).format(Instant.ofEpochMilli(b.timeMillis))
            return LogTitle(t, b.lab, b.dateDdMmYyyy, b.items.size)
        }

        /** "parameter: value unit" */
        fun itemLine(i: LogItem): String = "${ParamNames.label(i.parameter)}: ${shownNumber(i.display)}${if (i.unit.isNotEmpty()) " " + i.unit else ""}"

        /**
         * References of batch [b] that no other (non-deleted) batch in [all] also holds.
         * Shared references must not be deleted from Health Connect.
         */
        fun exclusiveRefs(b: Batch, all: List<Batch>): List<HcRef> {
            val others = all.filter { it.id != b.id && !it.deleted }.flatMap { it.hcIds }.toSet()
            return b.hcIds.filter { it !in others }
        }

        /** Another non-deleted batch in [all] with the same lab, date and values as [b]. */
        fun sameReportElsewhere(b: Batch, all: List<Batch>): Boolean =
            all.any { it.id != b.id && !it.deleted &&
                (if (b.fingerprint != null && it.fingerprint != null) it.fingerprint == b.fingerprint else it.lab == b.lab && it.dateDdMmYyyy == b.dateDdMmYyyy && it.items == b.items) }

        /** Prefix of the marker for a single deleted value; the rest is its resource ID (test and day, no value). */
        const val VALUE = "wert:"

        /** What a backup made at [created] must not bring back silently, because it was deleted here afterwards. */
        class Held(val batches: List<Batch>, val resourceIds: Set<String>) {
            /** Is this stored report ([BackupExport.REPORT_COLUMNS]) the one of a deleted import? */
            fun holds(r: Map<String, Any?>): Boolean = batches.any { b ->
                if (b.fingerprint != null) b.fingerprint == r["fingerprint"]
                else b.kind != "alt" && b.lab == r["laboratory"] && r["collection_date"] == runCatching { LocalLabImportIdentity.dateIso(b.dateDdMmYyyy) }.getOrNull() &&
                    (if (b.csvName != null) b.csvName == r["csv_filename"] else r["csv_filename"] == null && (r["row_count"] as? Long) == b.items.size.toLong())
            }
        }
        fun held(local: List<Batch>, backup: List<Batch>, created: Long): Held {
            val gone = local.filter { it.deleted }.associateBy { it.id }
            val held = backup.filter { !it.deleted && it.id in gone }
            val used = (local + backup).filter { !it.deleted && it.id !in gone }.flatMapTo(HashSet()) { b -> b.hcIds.map { it.resourceId } }
            val values = gone.values.filter { it.id.startsWith(VALUE) && it.deletedAt >= created }.map { it.id.removePrefix(VALUE) }
            return Held(held, held.flatMapTo(HashSet()) { b -> b.hcIds.map { it.resourceId } } - used + values)
        }

        /** First free file name: [fileName] itself, else base_2.ext, base_3.ext, … */
        fun uniqueName(exists: (String) -> Boolean, fileName: String): String {
            val dot = fileName.lastIndexOf('.')
            val base = if (dot > 0) fileName.substring(0, dot) else fileName
            val ext = if (dot > 0) fileName.substring(dot) else ""
            var n = fileName; var k = 2
            while (exists(n)) { n = "${base}_$k$ext"; k++ }
            return n
        }
    }

    /** All entries, newest first. A missing or damaged file yields an empty list (see [allOrThrow]). */
    fun all(): List<Batch> = load().first.sortedByDescending { it.timeMillis }

    /** Like [all], but throws on an unreadable or damaged file (no silent empty-list result). */
    fun allOrThrow(): List<Batch> {
        val (list, err) = load()
        if (err != null) throw ImportLogException(listOf(err))
        return list.sortedByDescending { it.timeMillis }
    }

    fun record(b: Batch) {
        val back = b.hcIds.mapTo(HashSet()) { VALUE + it.resourceId }   // written again: no longer deleted
        val list = loadForWrite().filter { it.id != b.id && it.id !in back } + b
        save(list)
    }

    /** Adds batches whose ID is unknown (backup). */
    fun merge(l: List<Batch>) {
        val cur = loadForWrite(); val ids = cur.map { it.id }.toSet()
        val new = l.filter { it.id !in ids }
        if (new.isNotEmpty()) save(cur + new)
    }

    /**
     * Values copied from another installation keep their resource ID but get this app's source: entries that still refer to the
     * old source are pointed to [own], as long as no entry refers to that copy yet. Returns whether anything changed.
     */
    fun adopt(own: Collection<HcRef>): Boolean {
        val cur = allOrThrow()   // runs unasked, so it must never replace a damaged log
        val logged = cur.filter { !it.deleted }.flatMapTo(HashSet()) { it.hcIds }
        val free = own.filter { it !in logged }.associateBy { it.resourceId }
        val new = cur.map { b -> if (b.deleted) b else b.copy(hcIds = b.hcIds.map { free[it.resourceId] ?: it }) }
        if (new == cur) return false
        save(new); return true
    }

    /** Entries for values of the own source that no entry refers to, see [LegacyBatches]. */
    fun unlogged(series: List<LabSeries>): List<Batch> = LegacyBatches.group(series, allOrThrow().filter { !it.deleted }.flatMapTo(HashSet()) { it.hcIds })

    /** Adds [l]; an entry with the same ID that is still there is extended. */
    fun addUnlogged(l: List<Batch>) {
        if (l.isEmpty()) return
        val cur = allOrThrow(); val byId = cur.filter { !it.deleted }.associateBy { it.id }
        val new = l.map { n -> byId[n.id]?.let { o -> o.copy(hcIds = (o.hcIds + n.hcIds).distinct(), items = o.items + n.items) } ?: n }
        val ids = l.flatMapTo(HashSet()) { n -> n.hcIds.map { VALUE + it.resourceId } + n.id }
        save(cur.filter { it.id !in ids } + new)
    }

    /** Marks as deleted (stays in the log, is no longer shown). false if the ID is unknown. */
    fun markDeleted(id: String): Boolean {
        val list = loadForWrite()
        if (list.none { it.id == id }) return false
        save(list.map { if (it.id == id) it.copy(deleted = true, deletedAt = now()) else it })
        return true
    }

    /** Single values were deleted: no entry refers to them any more, a marker without the value stays. */
    fun valuesDeleted(ids: Set<String>) {
        val t = now()
        save(loadForWrite().filter { it.id.removePrefix(VALUE) !in ids || !it.id.startsWith(VALUE) }
            .map { b -> if (b.deleted) b else b.copy(hcIds = b.hcIds.filter { it.resourceId !in ids }) } +
            ids.map { Batch(VALUE + it, t, "wert", "", "", null, emptyList(), emptyList(), emptyList(), true, null, t) })
    }

    fun valuesRestored(ids: Set<String>) = save(loadForWrite().filter { !it.id.startsWith(VALUE) || it.id.removePrefix(VALUE) !in ids })

    /** The value [old] now has the ID [new] (its date was corrected). */
    fun valueMoved(old: String, new: HcRef) =
        save(loadForWrite().map { b -> if (b.deleted) b else b.copy(hcIds = b.hcIds.map { if (it.resourceId == old) new else it }) })

    /** Removes the content of entries deleted more than [Trash.DAYS] days ago; ID and time stay. */
    fun tidy() {
        val cur = allOrThrow(); val t = now()
        val new = cur.map { b -> when {
            !b.deleted -> b
            b.deletedAt == 0L -> b.copy(deletedAt = t)   // deleted by an older version
            Trash.expired(b.deletedAt, t) -> Batch(b.id, b.timeMillis, "", "", "", null, emptyList(), emptyList(), emptyList(), true, null, b.deletedAt)
            else -> b
        } }
        if (new != cur) save(new)
    }

    /** Entries and error text (null = file is missing or fully readable). File read errors count as errors. */
    private fun load(): Pair<List<Batch>, UiText?> {
        val text = try { io.read() } catch (e: Exception) { return emptyList<Batch>() to UiText(R.string.import_log_core_not_readable, e.message.toString()) } ?: return emptyList<Batch>() to null
        return try {
            val a = JSONArray(text)
            var bad = 0
            val list = (0 until a.length()).mapNotNull { runCatching { fromJson(a.getJSONObject(it)) }.getOrNull().also { b -> if (b == null) bad++ } }
            list to (if (bad > 0) UiText(R.string.import_log_core_partly_damaged, bad) else null)
        } catch (e: Exception) { emptyList<Batch>() to UiText(R.string.import_log_core_damaged, e.message.toString()) }
    }

    /**
     * Loads for a write operation. If the file is damaged, the raw text is first backed up as importe.json.bak-<timestamp>;
     * if that fails, nothing is overwritten (exception).
     */
    private fun loadForWrite(): List<Batch> {
        val (list, err) = load()
        if (err != null) {
            val raw = try { io.read() } catch (e: Exception) { null }
            if (raw != null) {
                try { io.writeBackup("importe.json.bak-${now()}", raw) }
                catch (e: Exception) { throw ImportLogException(listOf(err, UiText(R.string.import_log_core_backup_failed, e.message.toString()))) }
            } else throw ImportLogException(listOf(err, UiText(R.string.import_log_core_unchanged)))
        }
        return list
    }

    private fun save(list: List<Batch>) {
        val (markers, entries) = list.sortedBy { it.timeMillis }.partition { it.deleted && it.items.isEmpty() }
        val kept = markers + entries.takeLast(max)
        io.write(JSONArray().also { a -> kept.forEach { a.put(toJson(it)) } }.toString())
    }
}

/**
 * Entries for values of the app's own source that no import wrote: a restored backup also holds values that other programs had
 * written to Health Connect, and the copies belong to this app. They get one entry per sampling date and laboratory.
 */
object LegacyBatches {
    /**
     * Groups own points (own, hcRef != null) that do not occur in [logged] (batches that are not deleted), newest date first.
     * Batches: id "legacy-<ISO date>-<lab>", kind "alt"; the time is the sampling date, as the time of import is unknown.
     */
    fun group(series: List<LabSeries>, logged: Set<HcRef>): List<Batch> {
        class Entry(val point: LabPoint, val ref: HcRef, val series: LabSeries)
        val seen = HashSet<HcRef>()
        val groups = LinkedHashMap<Pair<java.time.LocalDate, String>, MutableList<Entry>>()
        for (s in series) for (p in s.points) {
            val r = p.hcRef ?: continue
            if (!p.own || r in logged || !seen.add(r)) continue
            groups.getOrPut(p.date to p.lab.orEmpty().trim()) { ArrayList() }.add(Entry(p, r, s))
        }
        val fmt = java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy")
        return groups.entries.sortedWith(compareByDescending<Map.Entry<Pair<java.time.LocalDate, String>, List<Entry>>> { it.key.first }.thenBy { it.key.second }).map { (k, es) ->
            val (date, lab) = k
            Batch(
                id = "legacy-$date-$lab", timeMillis = date.atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli(), kind = "alt", lab = lab, dateDdMmYyyy = date.format(fmt),
                csvName = null, scanNames = emptyList(), hcIds = es.map { it.ref },
                items = es.map { LogItem(storedName(it.series), it.point.display, it.series.unit) },
            )
        }
    }
}
