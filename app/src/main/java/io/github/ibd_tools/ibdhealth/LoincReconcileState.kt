package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Holds the computed LOINC suggestions for the whole app runtime. The navigator starts [ensure] as soon as data is loaded
 * (and again when series or assignments change); the reconciliation screen only shows the result.
 * Computation is only for open parameters, with low thread priority on Dispatchers.Default.
 */
object LoincReconcileState {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var signature: Int? = null
    private val cache = java.util.concurrent.ConcurrentHashMap<String, LoincReconcile.Item>()
    private var diskLoaded = false
    private val saveLock = Any()
    private var byDesign: Set<String>? = null

    var catalog by mutableStateOf<List<CatalogEntry>?>(null); private set
    var prepared by mutableStateOf<LoincReconcile.Prepared?>(null); private set
    var computing by mutableStateOf(false); private set
    var done by mutableStateOf(0); private set
    var total by mutableStateOf(0); private set
    var error by mutableStateOf<String?>(null); private set

    /** Short text for settings and screen; null if nothing is running. */
    fun progressText(): UiText? = when {
        !computing -> null
        catalog == null -> UiText(R.string.loinc_reconcile_state_loading)
        else -> UiText(R.string.loinc_reconcile_state_computing, done, total)
    }

    fun ensure(ctx: Context, series: List<LabSeries>, assignments: List<LoincAssignment>) {
        val assignmentSignature = assignments.sortedWith(compareBy<LoincAssignment> { it.name }.thenBy { it.unit })
            .map { listOf(it.name, it.code, it.unit, it.aliases.sorted()) }
        val sig = series.map { listOf(it.key, it.name, it.unit, it.loinc) }.hashCode() * 31 + assignmentSignature.hashCode()
        if (sig == signature && (computing || prepared != null)) return
        signature = sig
        job?.cancel()
        val app = ctx.applicationContext
        computing = true; error = null
        job = scope.launch {
            try {
                val cat = catalog ?: withContext(Dispatchers.IO) { LoincCatalog.load(app) }.also { catalog = it }
                val bd = byDesign ?: withContext(Dispatchers.IO) { loadLoincByDesign(app) }.also { byDesign = it }
                Thread.currentThread().priority = Thread.MIN_PRIORITY
                val disk = LoincSuggestCache(FileSuggestCacheIo(java.io.File(app.filesDir, "loinc_suggest_cache.json")))
                val sig by lazy { SuggestCacheSignature.of(cat, bundledAssetBytes(app)) }
                if (!diskLoaded) {
                    val byCode = HashMap<String, CatalogEntry>(cat.size * 2).also { m -> cat.forEach { m.putIfAbsent(it.code, it) } }
                    val loaded = withContext(Dispatchers.IO) { runCatching { disk.load(sig, byCode) }.getOrNull() }
                    if (loaded != null) cache.putAll(loaded)
                    diskLoaded = true
                }
                val before = cache.keys.toHashSet()
                val p = LoincReconcile.prepareRecords(series, cat, bd, assignments, cache) { d, tot ->
                    ensureActive()
                    done = d; total = tot
                }
                prepared = p
                computing = false
                if (cache.keys.any { it !in before }) {
                    withContext(Dispatchers.IO) { synchronized(saveLock) { runCatching { disk.save(sig, HashMap(cache), series) } } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: e.toString()
                computing = false
            } finally {
                runCatching { Thread.currentThread().priority = Thread.NORM_PRIORITY }
            }
        }
    }

    /** Size of the catalog asset (without .gz or gz version) for the cache signature; -1 if it cannot be determined. */
    private fun bundledAssetBytes(ctx: Context): Long {
        for (n in listOf(LoincCatalog.BUNDLED_ASSET.removeSuffix(".gz"), LoincCatalog.BUNDLED_ASSET)) {
            try { return ctx.assets.openFd(n).use { it.length } } catch (_: Exception) { /* compressed asset: no FD */ }
            try {
                return ctx.assets.open(n).use { s -> var t = 0L; val b = ByteArray(1 shl 16); while (true) { val r = s.read(b); if (r < 0) break; t += r }; t }
            } catch (_: Exception) { /* next name */ }
        }
        return -1L
    }
}
