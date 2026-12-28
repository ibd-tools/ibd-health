package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.util.UUID

/** Local list of dated entries in one JSON file (like [FlareCore]): deletion = tombstone, `modified` increases strictly. Pure. */
class EntryCore<T : Stamped>(
    io: StoolIo, file: String, private val clock: () -> Long, fromJson: (JSONObject) -> T, toJson: (T) -> JSONObject,
    private val dayOf: (T) -> Long, private val stamped: (T, Long, Boolean) -> T,
) {
    private val file = JsonEntriesFile(io, file, clock, fromJson, toJson, { it.id }, { it.modified })
    @Volatile var lastError: UiText? = null
        private set
    val loadError: UiText? @Synchronized get() { file.get(); return file.loadError }

    @Synchronized fun reload(): Boolean = file.reload().also { if (it) lastError = null }
    /** All entries including tombstones. */
    @Synchronized fun all(): List<T> = file.get()
    /** Visible entries, newest first. */
    @Synchronized fun visible(): List<T> = file.get().filter { !it.deleted }.sortedWith(compareByDescending<T> { dayOf(it) }.thenBy { it.id })

    /** Adds the entry or replaces the one with the same ID. false if it could not be saved. */
    @Synchronized fun put(e: T): Boolean {
        val old = file.get().firstOrNull { it.id == e.id }
        val n = stamped(e, maxOf(clock(), (old?.modified ?: 0) + 1), e.deleted)
        lastError = file.set(if (old == null) file.get() + n else file.get().map { if (it.id == n.id) n else it })
        return lastError == null
    }

    /** Like [put], but an entry that could not be saved does not stay in memory either: its files are removed again. */
    @Synchronized fun putOrForget(e: T): Boolean {
        val before = file.get()
        if (put(e)) return true
        val why = lastError; file.set(before); lastError = why
        return false
    }

    @Synchronized fun delete(id: String): Boolean = file.get().firstOrNull { it.id == id }?.let { put(stamped(it, it.modified, true)) } ?: false
    @Synchronized fun undoDelete(id: String): Boolean = file.get().firstOrNull { it.id == id }?.takeIf { !it.isEmptied }?.let { put(stamped(it, it.modified, false)) } ?: false
    @Synchronized fun tidy() { if (loadError == null) merge(emptyList()) }

    /** Newest change per ID wins (backup import). */
    @Synchronized fun merge(other: List<T>) {
        val cur = file.get(); val merged = mergeByLatestModified(cur, other, clock()) { dayOf(it) }
        if (merged.toSet() != cur.toSet()) lastError = file.set(merged)
    }
}

/** A medication period entered in the app; shown together with those from Health Connect. */
data class TherapyEntry(
    override val id: String, val name: String, val dosage: String, val start: LocalDate, val end: LocalDate?,
    override val modified: Long, override val deleted: Boolean = false,
    /** [key] of the Health Connect period this entry corrects; stays valid when name or start are changed. */
    val replaces: String = "",
    /** Long-term (true) or acute (false), as chosen by the user; null = judge by the name. */
    val longTerm: Boolean? = null,
    /** Form of application, e.g. to tell tablets from suppositories of the same substance. */
    val form: Route? = null,
) : Stamped {
    override fun emptied() = TherapyEntry(id, "", "", LocalDate.EPOCH, null, modified, true)
    companion object {
        const val FILE = "therapien.json"
        fun key(n: String, s: LocalDate) = n.trim().lowercase() + "|" + s
        fun toJson(e: TherapyEntry): JSONObject = JSONObject().put("id", e.id).put("n", e.name).put("dose", e.dosage).put("s", e.start.toString())
            .put("e", e.end?.toString() ?: "").put("m", e.modified).put("d", e.deleted).put("r", e.replaces)
            .also { o -> e.longTerm?.let { o.put("lt", it) }; e.form?.let { o.put("fo", it.token) } }
        fun fromJson(o: JSONObject) = TherapyEntry(o.getString("id"), o.getString("n"), o.optString("dose"), LocalDate.parse(o.getString("s")),
            o.optString("e").takeIf { it.isNotEmpty() }?.let(LocalDate::parse), o.getLong("m"), o.optBoolean("d"), o.optString("r"),
            if (o.has("lt")) o.getBoolean("lt") else null, Route.of(o.optString("fo")))
        fun core(io: StoolIo, clock: () -> Long = System::currentTimeMillis) =
            EntryCore(io, FILE, clock, ::fromJson, ::toJson, { it.start.toEpochDay() }) { e, m, d -> e.copy(modified = m, deleted = d) }

        /** Health Connect periods plus own ones; an own entry replaces the one it corrects and the one with the same name and start. */
        fun combine(hc: List<Therapy>, own: List<TherapyEntry>): List<Therapy> {
            val mine = own.filter { !it.deleted }
            val keys = mine.flatMapTo(HashSet()) { listOf(key(it.name, it.start), it.replaces) }
            return hc.filter { key(it.name, it.start) !in keys } + mine.map { Therapy(it.name, it.start, it.end, it.dosage, it.longTerm, it.form) }
        }
    }
}

enum class DocCategory(val token: String, @StringRes val labelRes: Int) {
    DOCTOR("arztbericht", R.string.doc_cat_doctor), ENDOSCOPY("endoskopie", R.string.doc_cat_endoscopy), HISTOLOGY("histologie", R.string.doc_cat_histology),
    ULTRASOUND("ius", R.string.doc_cat_ultrasound), MRI("mrt", R.string.doc_cat_mri), OTHER("sonstiges", R.string.doc_cat_other);
    companion object { fun of(t: String) = entries.firstOrNull { it.token == t } ?: OTHER }
}

/** A stored document (doctor's letter, endoscopy, MRI …); [files] are names in filesDir/[DocumentFiles.DIR]. */
data class DocEntry(
    override val id: String, val date: LocalDate, val category: DocCategory, val title: String, val note: String, val files: List<String>,
    override val modified: Long, override val deleted: Boolean = false,
    /** Recognised text for the search; null = not read yet, empty = nothing found. */
    val text: String? = null,
    /** What the report says, as entered by the user. */
    val result: ExamResult = ExamResult.NONE,
    /** Suggestions from the text the user does not want to see again, see [ExamText.Suggestion.key]. */
    val rejected: Set<String> = emptySet(),
) : Stamped {
    override fun emptied() = DocEntry(id, LocalDate.EPOCH, DocCategory.OTHER, "", "", emptyList(), modified, true)
    companion object {
        const val FILE = "berichte.json"
        fun toJson(e: DocEntry): JSONObject = JSONObject().put("id", e.id).put("date", e.date.toString()).put("c", e.category.token).put("t", e.title)
            .put("note", e.note).put("f", JSONArray(e.files)).put("m", e.modified).put("d", e.deleted).also { o -> e.text?.let { o.put("x", it) }; if (!e.result.blank) o.put("r", ExamResult.toJson(e.result))
                if (e.rejected.isNotEmpty()) o.put("rx", JSONArray(e.rejected)) }
        fun fromJson(o: JSONObject): DocEntry {
            val f = o.getJSONArray("f")
            return DocEntry(o.getString("id"), LocalDate.parse(o.getString("date")), DocCategory.of(o.optString("c")), o.optString("t"), o.optString("note"),
                (0 until f.length()).map { f.getString(it) }.filter(DocumentFiles::valid), o.getLong("m"), o.optBoolean("d"),
                if (o.has("x")) o.getString("x") else null, ExamResult.fromJson(o.optJSONObject("r")),
                o.optJSONArray("rx")?.let { a -> (0 until a.length()).mapTo(LinkedHashSet()) { a.optString(it) } }.orEmpty())
        }
        fun core(io: StoolIo, clock: () -> Long = System::currentTimeMillis) =
            EntryCore(io, FILE, clock, ::fromJson, ::toJson, { it.date.toEpochDay() }) { e, m, d -> e.copy(modified = m, deleted = d) }
    }
}

object DocumentFiles {
    const val DIR = "berichte"
    private val NAME = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.(pdf|jpg|png|webp)")
    fun valid(n: String) = NAME.matches(n)
    fun newName(ext: String) = "${UUID.randomUUID()}.$ext"
    fun ext(mime: String?): String? = when (mime) { "application/pdf" -> "pdf"; "image/jpeg", "image/jpg" -> "jpg"; "image/png" -> "png"; "image/webp" -> "webp"; else -> null }
    fun mime(name: String) = when (name.substringAfterLast('.')) { "pdf" -> "application/pdf"; "png" -> "image/png"; "webp" -> "image/webp"; else -> "image/jpeg" }
    fun dir(ctx: Context) = File(ctx.filesDir, DIR)

    /** Files a backup holds and a restore writes: also those of reports in „Kürzlich gelöscht“, which stay there and can be brought back only from there. */
    fun wanted(entries: List<DocEntry>, now: Long): Set<String> = entries.filter { !it.deleted || !Trash.expired(it.modified, now) }.flatMapTo(LinkedHashSet()) { it.files }

    /**
     * Files that may be removed: those of entries deleted more than [Trash.DAYS] days ago, and leftovers without an entry
     * (interrupted save) of the same age. Files used by any other entry stay. [leftovers] false: a damaged list was replaced
     * at some point, so files without an entry may be all that is left of a document.
     */
    fun expired(entries: List<DocEntry>, files: List<Pair<String, Long>>, now: Long, leftovers: Boolean = true): List<String> {
        val keep = entries.filter { !it.deleted || !Trash.expired(it.modified, now) }.flatMapTo(HashSet()) { it.files }
        val gone = entries.flatMapTo(HashSet()) { it.files } - keep
        return files.filter { (n, m) -> valid(n) && n !in keep && (n in gone || leftovers && Trash.expired(m, now)) }.map { it.first }
    }
}

/** Process-wide stores with lists observable by Compose. */
object TherapyRepo {
    private var core: EntryCore<TherapyEntry>? = null
    var entries by mutableStateOf<List<TherapyEntry>>(emptyList()); private set
    @Synchronized fun core(ctx: Context) = core ?: TherapyEntry.core(AtomicFileIo(ctx.applicationContext.filesDir)).also { core = it; entries = it.visible() }
    fun refresh(ctx: Context) { entries = core(ctx).visible() }
}

object DocRepo {
    private var core: EntryCore<DocEntry>? = null
    var entries by mutableStateOf<List<DocEntry>>(emptyList()); private set
    @Synchronized fun core(ctx: Context) = core ?: DocEntry.core(AtomicFileIo(ctx.applicationContext.filesDir)).also { core = it; entries = it.visible() }
    fun refresh(ctx: Context) { entries = core(ctx).visible() }

    /** Stores the recognised text of a report that still exists. false if it could not be saved. */
    fun setText(ctx: Context, id: String, text: String): Boolean {
        val c = core(ctx); val ok = c.visible().firstOrNull { it.id == id }?.let { c.put(it.copy(text = text)) } ?: true
        refresh(ctx); return ok
    }

    /** Removes expired files. Does nothing if the list could not be read completely: then every file might still be needed. */
    fun purge(ctx: Context, now: Long = System.currentTimeMillis()) {
        val c = core(ctx); if (c.loadError != null) return
        val dir = DocumentFiles.dir(ctx)
        val damaged = ctx.filesDir.list().orEmpty().any { it.startsWith(DocEntry.FILE + ".defekt-") }
        DocumentFiles.expired(c.all(), dir.listFiles().orEmpty().map { it.name to it.lastModified() }, now, !damaged).forEach { File(dir, it).delete() }
        c.tidy()   // only now: the entries name the files to remove
    }
}
