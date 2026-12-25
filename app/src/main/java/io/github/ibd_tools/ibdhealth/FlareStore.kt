package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.time.LocalDate

/** Process-wide state: one [FlareCore], observable list (ascending by start, without deleted ones). */
internal object FlareRepo {
    private var core: FlareCore? = null
    private val handler = Handler(Looper.getMainLooper())
    var periods by mutableStateOf<List<Flare>>(emptyList())

    @Synchronized fun core(ctx: Context): FlareCore {
        core?.let { return it }
        val c = FlareCore(AtomicFileIo(ctx.applicationContext.filesDir))
        core = c
        periods = c.periods()
        return c
    }

    fun refresh(c: FlareCore) { periods = c.periods() }

    /** Part of [CsvMirror.sync]: synchronizes ibd/schuebe.csv (errors in [problems]). Blocking. */
    fun syncInto(ctx: Context, dir: MirrorDir, problems: MutableList<UiText>) {
        val core = core(ctx)
        CsvMirrorFile.sync(dir, FlareDefaults.FLARE_CSV, { FlareCsv.parse(it).let { p -> p.entries to p.skipped } },
            { core.merge(it); handler.post { refresh(core) } }, { FlareCsv.write(core.all()) }, problems)
    }
}

/**
 * Local store for flares (filesDir/schuebe.json) with observable list; every change triggers the
 * (debounced) CSV sync to ibd/schuebe.csv. Multiple instances share the same state.
 */
class FlareStore(context: Context) {
    private val app = context.applicationContext
    private val core = FlareRepo.core(app)

    /** Current, non-deleted flares, ascending by start (Compose-observable). */
    fun periods(): List<Flare> = FlareRepo.periods
    val saveError: UiText? get() = core.lastError ?: core.loadError
    /** Notice about loading (unreadable entries skipped, original backed up, or saving locked); null = ok. */
    val loadError: UiText? get() = core.loadError
    /** Re-reads a locked file; true if saving is possible again. */
    fun reload(): Boolean = core.reload().also { FlareRepo.refresh(core) }

    private fun changed() { FlareRepo.refresh(core); CsvMirror.schedule(app) }

    /** Creates a flare; null if the end is before the start (rejected, [FlareDefaults.END_BEFORE_START]). */
    fun add(start: LocalDate, end: LocalDate?, severity: Int, kinds: Set<FlareKind>, note: String = ""): Flare? =
        core.add(start, end, severity, kinds, note)?.also { changed() }

    /** false if unknown or end before start (rejected). */
    fun update(e: Flare): Boolean { val r = core.update(e) != null; if (r) changed(); return r }
    fun delete(id: String): Boolean { val r = core.delete(id); if (r) changed(); return r }
    fun undoDelete(id: String): Boolean { val r = core.undoDelete(id); if (r) changed(); return r }
    /** false if unknown or the end is before the start (rejected). */
    fun endFlare(id: String, date: LocalDate = LocalDate.now()): Boolean {
        val r = core.endFlare(id, date) != null; if (r) changed(); return r
    }
}
