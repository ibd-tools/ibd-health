package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject

/**
 * A list of dated entries kept in one JSON file, with everything a new kind of entry needs: storage, a list observable by Compose,
 * backup and restore, emptying after [Trash.DAYS] days and „Kürzlich gelöscht“. Has to be registered in [ExtraLists.all].
 * [file] is also the name inside backups and must never change.
 */
class ExtraList<T : Stamped>(
    val file: String, @StringRes val title: Int, private val fromJson: (JSONObject) -> T, private val toJson: (T) -> JSONObject,
    private val dayOf: (T) -> Long, private val stamped: (T, Long, Boolean) -> T,
    /** Title and detail line in „Kürzlich gelöscht“. */
    private val describe: (Context, T) -> Pair<String, String>,
    /** Called after every change, also after a restored backup. */
    private val onChange: (Context) -> Unit = {},
) {
    class Deleted(val id: String, val title: String, val detail: String, val time: Long, val restore: () -> UiText?)

    fun core(io: StoolIo, clock: () -> Long = System::currentTimeMillis) = EntryCore(io, file, clock, fromJson, toJson, dayOf, stamped)

    private var core: EntryCore<T>? = null
    private var shown by mutableStateOf<List<T>>(emptyList())
    @Synchronized fun core(ctx: Context): EntryCore<T> = core ?: core(AtomicFileIo(ctx.applicationContext.filesDir)).also { core = it; shown = it.visible() }
    /** Visible entries, newest first; observable. */
    fun entries(ctx: Context): List<T> { core(ctx); return shown }

    private fun change(ctx: Context, block: EntryCore<T>.() -> Boolean): UiText? {
        val c = core(ctx); val ok = c.block(); shown = c.visible(); onChange(ctx.applicationContext)
        return if (ok) null else c.lastError ?: UiText(R.string.flare_not_saved)
    }
    /** null = saved, otherwise what went wrong. */
    fun put(ctx: Context, e: T) = change(ctx) { put(e) }
    fun delete(ctx: Context, id: String) = change(ctx) { delete(id) }
    /** Adds several new entries, or deletes them again, in one go. */
    fun putAll(ctx: Context, l: List<T>, deleted: Boolean = false) = change(ctx) {
        val now = System.currentTimeMillis(); val old = all().associateBy { it.id }
        merge(l.map { stamped(it, maxOf(now, (old[it.id]?.modified ?: 0) + 1), deleted) }); lastError == null
    }
    fun undoDelete(ctx: Context, id: String) = change(ctx) { undoDelete(id) }

    fun recentlyDeleted(ctx: Context, now: Long): List<Deleted> = core(ctx).all().filter { it.deleted && !it.isEmptied && !Trash.expired(it.modified, now) }
        .map { e -> describe(ctx, e).let { (t, d) -> Deleted(e.id, t, d, e.modified) { undoDelete(ctx, e.id) } } }

    fun toBackup(l: List<T>): String = JSONArray().also { a -> l.forEach { a.put(toJson(it)) } }.toString()

    /** The entries of this list in a backup, checked but not yet taken over. */
    inner class Incoming(val entries: List<T>) {
        val title get() = this@ExtraList.title
        /** Entries deleted here: [merge] leaves them deleted, [bringBack] restores them on request. */
        fun held(ctx: Context) = Incoming(deletedHere(core(ctx).all(), entries))
        fun merge(ctx: Context): UiText? = change(ctx) { merge(entries); lastError == null }
        fun bringBack(ctx: Context): UiText? {
            val local = core(ctx).all().associateBy { it.id }; val now = System.currentTimeMillis()
            return Incoming(entries.map { stamped(it, maxOf(now, (local[it.id]?.modified ?: 0) + 1), false) }).merge(ctx)
        }
    }
    fun fromBackup(json: String): Incoming = try {
        JSONArray(json).let { a -> Incoming((0 until a.length()).map { fromJson(a.getJSONObject(it)) }) }
    } catch (e: Exception) { throw Backup.BackupException(Backup.Reason.DAMAGED, e.message.orEmpty()) }
}

object ExtraLists {
    val all: List<ExtraList<*>> = listOf(
        DayMark.LIST,
        Question.list,
        Profile.list,
        PastEvent.LIST,
        DoseLog.plans,
        DoseLog.doses,
        Reminders.list,
        WeightNote.LIST,
        Fatigue.LIST,
    )

    val names: Set<String> get() = all.mapTo(HashSet()) { it.file }

    fun <T : Stamped> json(l: ExtraList<T>, ctx: Context) = l.toBackup(l.core(ctx).all())
    /** The known lists of a backup. */
    fun parse(json: Map<String, String>, known: List<ExtraList<*>> = all): List<ExtraList<*>.Incoming> = known.mapNotNull { l -> json[l.file]?.let(l::fromBackup) }
}
