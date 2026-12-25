package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Process-wide state: one [StoolCore], observable lists for Compose. */
internal object StoolRepo {
    private var core: StoolCore? = null
    var stools by mutableStateOf<List<StoolEntry>>(emptyList())
    var symptoms by mutableStateOf<List<SymptomEntry>>(emptyList())

    @Synchronized fun core(ctx: Context): StoolCore {
        core?.let { return it }
        val c = StoolCore(AtomicFileIo(ctx.applicationContext.filesDir))
        core = c
        stools = c.stools(); symptoms = c.symptoms()
        return c
    }

    fun refresh(c: StoolCore) { stools = c.stools(); symptoms = c.symptoms() }
}

/**
 * Local store for bowel movements and symptoms (filesDir, JSON) with observable lists (newest first, without deleted ones).
 * Every change triggers the (debounced) CSV sync to the sync folder. Multiple instances share the same state.
 * Calls write a small file synchronously on the calling thread (milliseconds).
 */
class StoolStore(context: Context) {
    private val app = context.applicationContext
    private val core = StoolRepo.core(app)

    val stools: List<StoolEntry> get() = StoolRepo.stools
    val symptoms: List<SymptomEntry> get() = StoolRepo.symptoms
    /** Error during local saving or loading (null = ok); on loading: file broken/locked, see [loadError]. */
    val saveError: List<UiText>? get() = core.lastError?.let { listOf(it) } ?: core.loadError
    /** The last change is only in memory: writing failed. */
    val writeError: UiText? get() = core.lastError
    /** Notice about loading (unreadable entries skipped, original backed up, or saving locked); null = ok. */
    val loadError: List<UiText>? get() = core.loadError
    /** Reads locked files in again; true if saving is possible again. */
    fun reload(): Boolean = core.reload().also { StoolRepo.refresh(core) }

    private fun changed() { StoolRepo.refresh(core); CsvMirror.schedule(app) }

    /** Immediately saves a bowel movement "now" in the default time zone. */
    fun addNow(bristol: Int): StoolEntry = add(bristol)

    fun add(bristol: Int, blood: Boolean = false, note: String = "", time: Long = System.currentTimeMillis(),
            zoneId: String = java.time.ZoneId.systemDefault().id, mucus: Boolean = false, extras: StoolExtras = StoolExtras()): StoolEntry =
        core.addStool(bristol, blood, note, time, zoneId, mucus = mucus, extras = extras).also { changed() }

    /** Sets/removes the blood flag of an entry. false if unknown. */
    fun setBlood(id: String, blood: Boolean = true): Boolean {
        val cur = core.allStools().firstOrNull { it.id == id && !it.deleted } ?: return false
        core.updateStool(cur.copy(blood = blood)); changed(); return true
    }

    /** Sets/removes the mucus flag of an entry. false if unknown. */
    fun setMucus(id: String, mucus: Boolean = true): Boolean {
        val cur = core.allStools().firstOrNull { it.id == id && !it.deleted } ?: return false
        core.updateStool(cur.copy(mucus = mucus)); changed(); return true
    }

    /** Changes the additions of an entry. false if unknown. */
    fun setExtras(id: String, extras: StoolExtras): Boolean {
        val cur = core.allStools().firstOrNull { it.id == id && !it.deleted } ?: return false
        core.updateStool(cur.copy(extras = extras)); changed(); return true
    }

    fun update(e: StoolEntry): Boolean { val r = core.updateStool(e) != null; if (r) changed(); return r }
    fun delete(id: String): Boolean { val r = core.deleteStool(id); if (r) changed(); return r }
    fun undoDelete(id: String): Boolean { val r = core.undoDeleteStool(id); if (r) changed(); return r }
    /** Undoes a just-saved entry (tombstone, so the deletion also reaches the CSV). */
    fun undo(id: String): Boolean = delete(id)

    fun addSymptom(category: String, intensity: Int = 1, note: String = "", time: Long = System.currentTimeMillis(),
                   zoneId: String = java.time.ZoneId.systemDefault().id): SymptomEntry =
        core.addSymptom(category, intensity, note, time, zoneId).also { changed() }

    fun updateSymptom(e: SymptomEntry): Boolean { val r = core.updateSymptom(e) != null; if (r) changed(); return r }
    fun deleteSymptom(id: String): Boolean { val r = core.deleteSymptom(id); if (r) changed(); return r }
    fun undoDeleteSymptom(id: String): Boolean { val r = core.undoDeleteSymptom(id); if (r) changed(); return r }

    /** Syncs with the CSV in the sync folder (blocking, call on a background thread). */
    fun syncNow(): List<UiText>? = CsvMirror.sync(app)
}

/**
 * Mirror into the sync folder: ibd/stuhlgang.csv and ibd/symptome.csv (path from prefs „import“/„tree“).
 * On sync, the existing CSV is merged in first (latest `modified` wins, also for restoring
 * after a reinstall or changes on a second device), and then the local data is written if it differs.
 */
object CsvMirror {
    private const val DEBOUNCE_MS = 1500L
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val handler = Handler(Looper.getMainLooper())
    private val lock = CsvMirrorLock.lock
    private var pending: Runnable? = null

    /** Error text of the last sync (null = ok or nothing has happened yet). */
    var status by mutableStateOf<List<UiText>?>(null)
        private set

    fun treeUri(ctx: Context): Uri? =
        ctx.applicationContext.getSharedPreferences("import", Context.MODE_PRIVATE).getString("tree", null)?.let { Uri.parse(it) }

    fun hasTree(ctx: Context): Boolean = treeUri(ctx) != null

    /** Schedules a sync in ~1.5 s; further changes before then postpone it (coalesced). */
    fun schedule(ctx: Context) {
        val app = ctx.applicationContext
        handler.post {
            pending?.let { handler.removeCallbacks(it) }
            val r = Runnable { pending = null; scope.launch { sync(app) } }
            pending = r
            handler.postDelayed(r, DEBOUNCE_MS)
        }
    }

    /** Blocking. Returns the error text (null = ok, also if no sync folder is selected). */
    fun sync(ctx: Context): List<UiText>? {
        val app = ctx.applicationContext
        val msg = synchronized(lock) {
            try { doSync(app) } catch (e: Exception) { listOf(UiText(R.string.stool_store_sync_failed, e.message ?: e.javaClass.simpleName)) }
        }
        status = msg
        return msg
    }

    private fun doSync(ctx: Context): List<UiText>? {
        val tree = treeUri(ctx) ?: return null
        val core = StoolRepo.core(ctx)
        val dir = IbdFolder.find(ctx, tree).let { it.dir ?: return listOfNotNull(it.error) }
        val mirror = DocMirrorDir(ctx, dir)
        val problems = ArrayList<UiText>()

        fun <T> one(name: String, parse: (String) -> StoolCsv.Parsed<T>, merge: (List<T>) -> Unit, render: () -> String) =
            CsvMirrorFile.sync(mirror, name, { parse(it).let { p -> p.entries to p.skipped } }, merge, render, problems)

        one(StoolDefaults.STOOL_CSV, { StoolCsv.parseStools(it, core.allStools()) }, { core.mergeStools(it) }, { StoolCsv.writeStools(core.allStools()) })
        one(StoolDefaults.SYMPTOM_CSV, StoolCsv::parseSymptoms, { core.mergeSymptoms(it) }, { StoolCsv.writeSymptoms(core.allSymptoms()) })
        try { FlareRepo.syncInto(ctx, mirror, problems) } catch (e: Exception) { problems += UiText(R.string.stool_store_file_error, FlareDefaults.FLARE_CSV, e.message ?: e.javaClass.simpleName) }
        handler.post { StoolRepo.refresh(core) }
        return problems.ifEmpty { null }
    }
}

/** One common lock for all mirrors (bowel movements, symptoms, flares, HRV): this way ibd/ is found/created only once. */
internal object CsvMirrorLock { val lock = Any() }

internal class IbdResult(val dir: DocumentFile?, val error: UiText?)

internal object IbdFolder {
    /** Finds ibd/ in the sync folder or creates it; under the common lock (no „ibd (1)“ from parallel mirrors). */
    fun find(ctx: Context, tree: Uri): IbdResult = synchronized(CsvMirrorLock.lock) {
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: return IbdResult(null, UiText(R.string.stool_store_folder_unreadable))
        val dir = root.findFile(StoolDefaults.CSV_DIR)?.takeIf { it.isDirectory }
            ?: root.createDirectory(StoolDefaults.CSV_DIR) ?: return IbdResult(null, UiText(R.string.stool_store_ibd_not_creatable))
        IbdResult(dir, null)
    }
}

/** [MirrorDir] over an SAF folder. Writing = create/truncate the file („wt“) and write it completely. */
internal class DocMirrorDir(private val ctx: Context, private val dir: DocumentFile) : MirrorDir {
    private fun file(name: String) = dir.findFile(name)?.takeIf { it.isFile }
    override fun exists(name: String) = file(name) != null
    override fun read(name: String): String? = try {
        file(name)?.let { f -> ctx.contentResolver.openInputStream(f.uri)?.use { it.readBytes().toString(Charsets.UTF_8) } }
    } catch (e: Exception) { null }
    override fun write(name: String, text: String): Boolean = try {
        val mime = if (name.endsWith(".csv")) "text/csv" else "application/octet-stream"
        val target = file(name) ?: dir.createFile(mime, name)
        val out = target?.let { ctx.contentResolver.openOutputStream(it.uri, "wt") }
        if (out == null) false else { out.use { it.write(text.toByteArray(Charsets.UTF_8)); it.flush() }; true }
    } catch (e: Exception) { false }
}
