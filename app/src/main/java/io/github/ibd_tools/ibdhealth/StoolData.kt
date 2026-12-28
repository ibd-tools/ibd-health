package io.github.ibd_tools.ibdhealth

import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** Common fields for syncing (latest `modified` wins, deletions remain as tombstones). */
interface Stamped : java.io.Serializable {
    val id: String
    val modified: Long
    val deleted: Boolean
    /** The same tombstone without any content: only [id], [modified] and [deleted] remain. */
    fun emptied(): Stamped
}

/** Content already removed: can no longer be restored. */
val Stamped.isEmptied: Boolean get() = deleted && this == emptied()

/** Voluntary additions to a bowel movement; null = not recorded, never "no". */
data class StoolExtras(
    /** Woken at night by the urge. */ val night: Boolean? = null,
    /** Strong urge. */ val urgent: Boolean? = null,
    /** Did not reach the toilet in time. */ val late: Boolean? = null,
) : java.io.Serializable

/** A bowel movement (Bristol 1–7). [time] = epoch millis, [zoneId] = time zone at the time of the entry. */
data class StoolEntry(
    override val id: String,
    val time: Long,
    val zoneId: String,
    val bristol: Int,
    val blood: Boolean,
    val note: String,
    override val modified: Long,
    override val deleted: Boolean = false,
    val mucus: Boolean = false,
    val extras: StoolExtras = StoolExtras(),
) : Stamped {
    override fun emptied() = StoolEntry(id, 0, "UTC", 1, false, "", modified, true)
}

/** A symptom (category as text, intensity 1–3). */
data class SymptomEntry(
    override val id: String,
    val time: Long,
    val zoneId: String,
    val category: String,
    val intensity: Int,
    val note: String,
    override val modified: Long,
    override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = SymptomEntry(id, 0, "UTC", "-", 1, "", modified, true)
}

object StoolDefaults {
    val SYMPTOM_CATEGORIES = listOf("Bauchschmerz", "Blähungen", "Stuhldrang", "Übelkeit", "Müdigkeit", "Gelenkschmerz", "Fieber", "Blut", "Schleim")
    private val LABELS = listOf(R.string.symptom_pain, R.string.symptom_bloating, R.string.symptom_urge, R.string.symptom_nausea, R.string.symptom_fatigue, R.string.symptom_joints, R.string.symptom_fever, R.string.stool_ui_blood, R.string.stool_ui_mucus)
    /** Text for a stored category, or null for one the user added. The stored names never change: diary, CSV and backups depend on them. */
    fun labelRes(category: String): Int? = LABELS.getOrNull(SYMPTOM_CATEGORIES.indexOf(category))
    fun label(ctx: android.content.Context, category: String): String = labelRes(category)?.let(ctx::getString) ?: category
    /** Text for a recorded intensity from 1 to 3: fatigue names its scale, because new values go from 0 to 4 ([Fatigue]). Also for an own category of that name. */
    fun entryLabel(ctx: android.content.Context, category: String): String =
        if (category == Fatigue.CATEGORY || category.equals(ctx.getString(R.string.symptom_fatigue), true)) ctx.getString(R.string.fatigue_old_scale) else label(ctx, category)
    const val STOOL_CSV = "stuhlgang.csv"
    const val SYMPTOM_CSV = "symptome.csv"
    const val CSV_DIR = "ibd"
    val BRISTOL_RANGE = 1..7
    val INTENSITY_RANGE = 1..3
}

/** Blood and mucus: ticked on a bowel movement or recorded as a symptom of their own. Both ways count the same, once per day. */
enum class Finding(private vararg val names: String) {
    BLOOD("Blut", "Blood"), MUCUS("Schleim", "Mucus");

    companion object {
        /** null for every other symptom. Also recognises categories the user added before these became defaults. */
        fun of(category: String): Finding? = entries.firstOrNull { f -> f.names.any { it.equals(category.trim(), ignoreCase = true) } }
    }
}

/** Days with blood and with mucus, from both sources. */
data class FindingDays(val blood: Set<LocalDate>, val mucus: Set<LocalDate>) {
    val any: Set<LocalDate> get() = blood + mucus

    companion object {
        fun of(stools: List<StoolEntry>, symptoms: List<SymptomEntry>, fallback: ZoneId = ZoneId.systemDefault()): FindingDays {
            val blood = HashSet<LocalDate>(); val mucus = HashSet<LocalDate>()
            for (e in stools) if (!e.deleted && (e.blood || e.mucus)) {
                val d = StoolStats.localDate(e.time, e.zoneId, fallback)
                if (e.blood) blood += d
                if (e.mucus) mucus += d
            }
            for (e in symptoms) if (!e.deleted) when (Finding.of(e.category)) {
                Finding.BLOOD -> blood += StoolStats.localDate(e.time, e.zoneId, fallback)
                Finding.MUCUS -> mucus += StoolStats.localDate(e.time, e.zoneId, fallback)
                null -> {}
            }
            return FindingDays(blood, mucus)
        }
    }
}

/** Time zone from the entry; an unknown/empty ID falls back to [fallback]. */
fun zoneOrDefault(zoneId: String, fallback: ZoneId = ZoneId.systemDefault()): ZoneId =
    try { if (zoneId.isBlank()) fallback else ZoneId.of(zoneId) } catch (e: Exception) { fallback }

/**
 * Merge of two lists by ID: the larger `modified` wins (on a tie the local entry stays).
 * Deleted entries stay as tombstones for good, so that no old device or backup brings them back; see [emptyTombstones].
 * Result ascending by time, then ID.
 */
fun <T : Stamped> mergeByLatestModified(local: List<T>, fromCsv: List<T>, now: Long = System.currentTimeMillis(), timeOf: (T) -> Long): List<T> {
    val m = LinkedHashMap<String, T>()
    for (e in local) m[e.id] = e
    for (e in fromCsv) {
        val cur = m[e.id]
        if (cur == null || e.modified > cur.modified) m[e.id] = e
    }
    return emptyTombstones(m.values.toList(), now).sortedWith(compareBy<T>({ timeOf(it) }, { it.id }))
}

fun mergeStools(local: List<StoolEntry>, fromCsv: List<StoolEntry>, now: Long = System.currentTimeMillis()): List<StoolEntry> =
    mergeByLatestModified(local, fromCsv, now) { it.time }.let { merged ->
        // Same change with and without additions: an older app version dropped them on the way, so the ones that are left count
        val full = fromCsv.filter { it.extras != StoolExtras() }.associateBy { it.id }
        merged.map { e -> full[e.id]?.takeIf { it.modified == e.modified && e.extras == StoolExtras() && !e.isEmptied }?.let { e.copy(extras = it.extras) } ?: e }
    }

fun mergeSymptoms(local: List<SymptomEntry>, fromCsv: List<SymptomEntry>, now: Long = System.currentTimeMillis()): List<SymptomEntry> =
    mergeByLatestModified(local, fromCsv, now) { it.time }

/** Removes the content of entries deleted more than [Trash.DAYS] days ago; ID and time stay. */
@Suppress("UNCHECKED_CAST")
fun <T : Stamped> emptyTombstones(list: List<T>, now: Long): List<T> =
    list.map { if (it.deleted && Trash.expired(it.modified, now)) it.emptied() as T else it }

/** Visible entries of a backup that were deleted here later. A restore leaves them deleted and offers them. */
fun <T : Stamped> deletedHere(local: List<T>, backup: List<T>): List<T> {
    val gone = local.filter { it.deleted }.associateBy { it.id }
    return backup.filter { b -> !b.deleted && gone[b.id]?.let { it.modified >= b.modified } == true }
}

/** Read/write CSV (RFC 4180, comma, German column names). */
object StoolCsv {
    const val STOOL_HEADER = "id,zeit_iso8601_mit_zone,bristol,blut,notiz,geaendert,geloescht,mucus,nachts_geweckt,starker_drang,nicht_rechtzeitig"
    const val SYMPTOM_HEADER = "id,zeit_iso8601_mit_zone,kategorie,staerke,notiz,geaendert,geloescht"

    data class Parsed<T>(val entries: List<T>, val skipped: Int)

    fun formatTime(time: Long, zoneId: String): String {
        val z = zoneOrDefault(zoneId, ZoneOffset.UTC)
        return DateTimeFormatter.ISO_ZONED_DATE_TIME.format(ZonedDateTime.ofInstant(Instant.ofEpochMilli(time), z))
    }

    /** Returns (epoch millis, zone ID) or null. Accepts „…+01:00[Europe/Berlin]“, „…+01:00“ and „…Z“. */
    fun parseTime(s: String): Pair<Long, String>? {
        val t = s.trim()
        return try {
            val z = ZonedDateTime.parse(t, DateTimeFormatter.ISO_ZONED_DATE_TIME)
            z.toInstant().toEpochMilli() to z.zone.id
        } catch (e: Exception) {
            try {
                val o = OffsetDateTime.parse(t, DateTimeFormatter.ISO_OFFSET_DATE_TIME)
                o.toInstant().toEpochMilli() to o.offset.id
            } catch (e2: Exception) { null }
        }
    }

    fun quote(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private fun line(vararg f: String) = f.joinToString(",") { quote(it) }

    private fun opt(b: Boolean?) = when (b) { null -> ""; true -> "1"; false -> "0" }

    fun writeStools(list: List<StoolEntry>): String = buildString {
        append(STOOL_HEADER).append('\n')
        for (e in list.sortedWith(compareBy({ it.time }, { it.id })))
            append(line(e.id, formatTime(e.time, e.zoneId), e.bristol.toString(), if (e.blood) "1" else "0",
                e.note, e.modified.toString(), if (e.deleted) "1" else "0", if (e.mucus) "1" else "0",
                opt(e.extras.night), opt(e.extras.urgent), opt(e.extras.late))).append('\n')
    }

    fun writeSymptoms(list: List<SymptomEntry>): String = buildString {
        append(SYMPTOM_HEADER).append('\n')
        for (e in list.sortedWith(compareBy({ it.time }, { it.id })))
            append(line(e.id, formatTime(e.time, e.zoneId), e.category, e.intensity.toString(),
                e.note, e.modified.toString(), if (e.deleted) "1" else "0")).append('\n')
    }

    /** Splits CSV text into rows of fields. Empty lines and lines starting with „#“ (header lines) are dropped. */
    fun parseRecords(text: String): List<List<String>> {
        val out = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val sb = StringBuilder()
        var inQ = false
        var any = false   // already seen something in this row (also an empty quoted field)
        var i = 0
        val s = text.removePrefix("\uFEFF")
        fun endField() { row.add(sb.toString()); sb.setLength(0) }
        fun endRow() {
            if (any || row.isNotEmpty() || sb.isNotEmpty()) {
                endField()
                val first = row[0]
                if (!(row.size == 1 && first.isBlank()) && !first.startsWith("#")) out.add(row)
            }
            row = ArrayList(); any = false
        }
        while (i < s.length) {
            val c = s[i]
            if (inQ) {
                if (c == '"') {
                    if (i + 1 < s.length && s[i + 1] == '"') { sb.append('"'); i++ } else inQ = false
                } else sb.append(c)
            } else when (c) {
                '"' -> { inQ = true; any = true }
                ',' -> { endField(); any = true }
                '\r' -> { if (i + 1 < s.length && s[i + 1] == '\n') i++; endRow() }
                '\n' -> endRow()
                else -> { sb.append(c); any = true }
            }
            i++
        }
        endRow()
        return out
    }

    private fun bool(s: String) = s.trim().let { it == "1" || it.equals("true", true) || it.equals("ja", true) }

    private const val EXTRAS_AT = 8

    /** [known]: local entries. A file written by an app version without the additions says nothing about them, so the known ones are kept. */
    fun parseStools(text: String, known: List<StoolEntry> = emptyList()): Parsed<StoolEntry> {
        val byId = known.associateBy { it.id }
        fun answer(r: List<String>, i: Int) = r.getOrNull(i)?.takeIf { it.isNotBlank() }?.let(::bool)
        val out = ArrayList<StoolEntry>(); var skipped = 0
        for (r in parseRecords(text)) {
            if (r[0].trim() == "id") continue   // header row
            val e = try {
                val (t, z) = parseTime(r[1]) ?: throw IllegalArgumentException()
                val b = r[2].trim().toInt()
                if (r[0].isBlank() || b !in StoolDefaults.BRISTOL_RANGE) throw IllegalArgumentException()
                StoolEntry(r[0].trim(), t, z, b, bool(r[3]), r.getOrElse(4) { "" }, r[5].trim().toLong(), bool(r.getOrElse(6) { "0" }), bool(r.getOrElse(7) { "0" }),
                    if (r.size <= EXTRAS_AT) byId[r[0].trim()]?.extras ?: StoolExtras()
                    else StoolExtras(answer(r, EXTRAS_AT), answer(r, EXTRAS_AT + 1), answer(r, EXTRAS_AT + 2)))
            } catch (ex: Exception) { null }
            if (e == null) skipped++ else out.add(e)
        }
        return Parsed(out, skipped)
    }

    fun parseSymptoms(text: String): Parsed<SymptomEntry> {
        val out = ArrayList<SymptomEntry>(); var skipped = 0
        for (r in parseRecords(text)) {
            if (r[0].trim() == "id") continue
            val e = try {
                val (t, z) = parseTime(r[1]) ?: throw IllegalArgumentException()
                val n = r[3].trim().toInt()
                if (r[0].isBlank() || r[2].isBlank() || n !in StoolDefaults.INTENSITY_RANGE) throw IllegalArgumentException()
                SymptomEntry(r[0].trim(), t, z, r[2].trim(), n, r.getOrElse(4) { "" }, r[5].trim().toLong(), bool(r.getOrElse(6) { "0" }))
            } catch (ex: Exception) { null }
            if (e == null) skipped++ else out.add(e)
        }
        return Parsed(out, skipped)
    }
}
