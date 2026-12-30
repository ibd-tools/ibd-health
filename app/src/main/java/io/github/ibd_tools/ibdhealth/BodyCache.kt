package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.os.SystemClock
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate

/** Cache of the body daily values: in memory (tab switch) and as JSON in filesDir (restart). [fullOn] = day on which everything was last read. */
class BodyCached(val data: BodyData, val loadedTo: LocalDate, val perms: Set<String>, val refreshedAtMs: Long, val fullOn: LocalDate = LocalDate.EPOCH)

object BodyCache {
    private const val FILE = "body_cache.json"
    private const val FRESH_MS = 5 * 60_000L
    private const val OVERLAP_DAYS = 3L
    private const val RECENT_DAYS = 35L
    private const val FULL_EVERY_DAYS = 7L
    @Volatile private var mem: BodyCached? = null
    private val lock = Mutex()
    /** The weekly full read is running; the stored values are up to date meanwhile. */
    @Volatile private var fullRead = false

    // ---- (De-)serialisation, pure, so that it is testable ----

    fun toJson(c: BodyCached): String {
        fun arr(l: List<DayVal>) = JSONArray().also { a -> l.forEach { a.put(JSONArray().put(it.date.toEpochDay()).put(it.v)) } }
        val o = JSONObject()
        o.put("v", 4).put("loadedTo", c.loadedTo.toEpochDay()).put("perms", JSONArray(c.perms.sorted())).put("fullOn", c.fullOn.toEpochDay())
        val d = c.data
        o.put("hrMean", arr(d.hrMean)).put("hrMin", arr(d.hrMin)).put("hrMax", arr(d.hrMax)).put("rhr", arr(d.rhr))
            .put("hrv", arr(d.hrv)).put("spo2", arr(d.spo2)).put("steps", arr(d.steps))
            .put("dist", arr(d.distanceKm)).put("kcal", arr(d.energyKcal))
        val sl = JSONArray()
        for (n in d.sleep) {
            val row = JSONArray().put(n.date.toEpochDay()).put(n.totalMin)
            for (x in listOf(n.deepMin, n.lightMin, n.remMin, n.awakeMin)) row.put(x ?: JSONObject.NULL)
            sl.put(row)
        }
        o.put("sleep", sl).put("hrvNight", arr(d.hrvNight))
            .put("rhrSd", arr(d.rhrSd)).put("hrvSd", arr(d.hrvSd))
            .put("spo2Sd", arr(d.spo2Sd)).put("hrvNightSd", arr(d.hrvNightSd)).put("hrSd", arr(d.hrSd)).put("weight", arr(d.weight))
        return o.toString()
    }

    fun fromJson(s: String, refreshedAtMs: Long = 0): BodyCached? = runCatching {
        val o = JSONObject(s)
        if (o.getInt("v") != 4) return null
        fun arr(k: String): List<DayVal> {
            val a = o.optJSONArray(k) ?: return emptyList()
            return (0 until a.length()).map { val r = a.getJSONArray(it); DayVal(LocalDate.ofEpochDay(r.getLong(0)), r.getDouble(1)) }
        }
        fun opt(r: JSONArray, i: Int): Double? = if (r.isNull(i)) null else r.getDouble(i)
        val sl = o.getJSONArray("sleep")
        val sleep = (0 until sl.length()).map {
            val r = sl.getJSONArray(it)
            SleepNight(LocalDate.ofEpochDay(r.getLong(0)), r.getDouble(1), opt(r, 2), opt(r, 3), opt(r, 4), opt(r, 5))
        }
        val p = o.getJSONArray("perms")
        BodyCached(
            BodyData(arr("hrMean"), arr("hrMin"), arr("hrMax"), arr("rhr"), arr("hrv"), arr("spo2"),
                arr("steps"), arr("dist"), arr("kcal"), sleep, arr("hrvNight"),
                rhrSd = arr("rhrSd"), hrvSd = arr("hrvSd"), spo2Sd = arr("spo2Sd"), hrvNightSd = arr("hrvNightSd"),
                hrSd = arr("hrSd"), weight = arr("weight")),
            LocalDate.ofEpochDay(o.getLong("loadedTo")), (0 until p.length()).map { p.getString(it) }.toSet(), refreshedAtMs,
            LocalDate.ofEpochDay(o.optLong("fullOn", 0)),   // missing in files up to version 1.0: read everything once
        )
    }.getOrNull()

    /** Older values can appear in Health Connect later (source allowed later, import); a date in the future comes from a changed clock. */
    fun fullReadDue(fullOn: LocalDate, today: LocalDate): Boolean = fullOn > today || fullOn.plusDays(FULL_EVERY_DAYS) <= today

    // ---- Memory/file ----

    /** Valid only if the permissions are unchanged (otherwise newly allowed types would be missing). */
    fun memory(granted: Set<String>): BodyCached? = mem?.takeIf { it.perms == granted.filter { p -> p in BodyRepo.REQUEST }.toSet() }

    /** Discards memory and file; the next fetch reads everything anew. */
    suspend fun clear(ctx: Context) {
        mem = null
        BodyEnergyCache.clear()
        withContext(Dispatchers.IO) { runCatching { File(ctx.filesDir, FILE).delete() }; EnergyHistory.clear(ctx) }
    }

    fun revoked(stored: Set<String>, granted: Set<String>): Boolean = !granted.containsAll(stored)

    /** Removes the copy once a permission it was read with is gone. */
    suspend fun dropIfRevoked(ctx: Context, granted: Set<String>) = lock.withLock {
        val f = File(ctx.filesDir, FILE)
        val stored = mem?.perms ?: withContext(Dispatchers.IO) {
            if (!f.exists()) null
            else runCatching { JSONObject(f.readText()).getJSONArray("perms").let { p -> (0 until p.length()).map { p.getString(it) }.toSet() } }.getOrDefault(emptySet())
        }
        if (stored != null && revoked(stored, granted)) clear(ctx)
    }

    /** Latest state in memory, without checks (for the first frame on tab switch). */
    fun peek(): BodyCached? = mem

    private suspend fun load(ctx: Context, granted: Set<String>): BodyCached? {
        memory(granted)?.let { return it }
        val c = withContext(Dispatchers.IO) {
            val f = File(ctx.filesDir, FILE)
            if (!f.exists()) null else runCatching { fromJson(f.readText()) }.getOrNull()
        } ?: return null
        if (c.perms != granted.filter { it in BodyRepo.REQUEST }.toSet()) return null
        mem = c
        return c
    }

    /** Atomic via [AtomicFileIo] (temp file, fsync, rename); an interruption never leaves a half-written cache. */
    private suspend fun store(ctx: Context, c: BodyCached) {
        mem = c
        withContext(Dispatchers.IO) { runCatching { AtomicFileIo.writeText(File(ctx.filesDir, FILE), toJson(c)) } }
    }

    private const val CHUNK_DAYS = 180L

    private fun problem(f: Set<String>) = if (f.isEmpty()) null else UiText(R.string.body_cache_info_failed, f.sorted().joinToString())

    /**
     * Without cache: first the last 35 days (show immediately), then only the rest before. With cache: show immediately and
     * re-read only from the last loaded day (3 days overlap). Runs under a mutex (body and trends
     * call in parallel; the second waits and then uses the fresh cache). If a type fails, nothing is
     * cached, so that it is read again next time. New permissions (e.g. history) → full load,
     * because [load] returns no cache when the permissions differ. Once a week everything is read again
     * afterwards; callers in the meantime get the stored values instead of waiting.
     */
    suspend fun refresh(ctx: Context, repo: BodyRepo, granted: Set<String>, onState: (BodyState.Ready) -> Unit) {
        if (fullRead) memory(granted)?.let { onState(BodyState.Ready(it.data, BodyRepo.wanted(ctx) - granted)); return }
        lock.withLock { refreshLocked(ctx, repo, granted, onState) }
    }

    private fun BodyData.hasEnergyInputs(): Boolean = hrMean.isNotEmpty() || sleep.isNotEmpty()

    private suspend fun refreshLocked(ctx: Context, repo: BodyRepo, granted: Set<String>, onState: (BodyState.Ready) -> Unit) {
        val missing = BodyRepo.wanted(ctx).filter { it !in granted }.toSet()
        val perms = granted.filter { it in BodyRepo.REQUEST }.toSet()
        val today = LocalDate.now()
        val oldest = today.minusDays(BodyRepo.DAYS.toLong())
        val cached = load(ctx, granted)
        if (cached != null) {
            val age = SystemClock.elapsedRealtime() - cached.refreshedAtMs
            if (age in 0..FRESH_MS && cached.loadedTo == today) {
                if (cached.data.hasEnergyInputs()) BodyEnergyCache.prefetchToday(ctx, cached.data, perms)
                EnergyHistory.start(ctx, cached.data, perms)
                onState(BodyState.Ready(cached.data, missing))
                return
            }
            if (cached.data.hasEnergyInputs()) BodyEnergyCache.prefetchToday(ctx, cached.data, perms)
            onState(BodyState.Ready(cached.data, missing, refreshing = true))
            val from = cached.loadedTo.minusDays(OVERLAP_DAYS)
            val t0 = SystemClock.elapsedRealtime()
            val r = repo.fetch(from, today, granted)
            val ms = SystemClock.elapsedRealtime() - t0
            val merged = trimBody(mergeBody(cached.data, r.data, from), oldest)
            if (r.failed.isEmpty()) store(ctx, BodyCached(merged, today, perms, SystemClock.elapsedRealtime(), cached.fullOn))
            if (merged.hasEnergyInputs()) BodyEnergyCache.prefetchToday(ctx, merged, perms)
            if (r.failed.isEmpty()) EnergyHistory.start(ctx, merged, perms)
            Log.i("BodyLoad", "incremental from $from: $ms ms failed=${r.failed}")
            onState(BodyState.Ready(merged, missing, problem(r.failed)))
            if (r.failed.isEmpty() && fullReadDue(cached.fullOn, today)) {
                fullRead = true
                try { readFull(ctx, repo, granted, missing, perms, today, oldest, onState, quiet = true) } finally { fullRead = false }
            }
            return
        }
        readFull(ctx, repo, granted, missing, perms, today, oldest, onState, quiet = false)
    }

    /** Reads the whole period and stores it. [quiet] = values are already on screen: report only the complete result, nothing on failure. */
    private suspend fun readFull(
        ctx: Context, repo: BodyRepo, granted: Set<String>, missing: Set<String>, perms: Set<String>,
        today: LocalDate, oldest: LocalDate, onState: (BodyState.Ready) -> Unit, quiet: Boolean,
    ) {
        val t0 = SystemClock.elapsedRealtime()
        val recentFrom = today.minusDays(RECENT_DAYS)
        val recent = repo.fetch(recentFrom, today, granted)
        val ms1 = SystemClock.elapsedRealtime() - t0
        Log.i("BodyLoad", "recent ${RECENT_DAYS}d: $ms1 ms failed=${recent.failed}")
        if (!quiet) {
            if (recent.data.hasEnergyInputs()) BodyEnergyCache.prefetchToday(ctx, recent.data, perms)
            onState(BodyState.Ready(recent.data, missing, refreshing = true))
        }
        val t1 = SystemClock.elapsedRealtime()
        // Older period in half-year chunks, newest first; after each chunk the state appears immediately.
        var acc = recent.data
        var failed = recent.failed
        var hi = recentFrom.minusDays(1)
        while (hi >= oldest) {
            val lo = maxOf(oldest, hi.minusDays(CHUNK_DAYS - 1))
            val part = repo.fetch(lo, hi, granted)
            failed = failed + part.failed
            acc = mergeBody(part.data, acc, hi.plusDays(1))
            Log.i("BodyLoad", "chunk $lo..$hi failed=${part.failed}")
            if (!quiet) onState(BodyState.Ready(trimBody(acc, oldest), missing, refreshing = hi > oldest && lo > oldest))
            hi = lo.minusDays(1)
        }
        Log.i("BodyLoad", "older: ${SystemClock.elapsedRealtime() - t1} ms failed=$failed")
        val full = trimBody(acc, oldest)
        if (failed.isEmpty()) store(ctx, BodyCached(full, today, perms, SystemClock.elapsedRealtime(), today))
        else if (quiet) return
        if (full.hasEnergyInputs()) BodyEnergyCache.prefetchToday(ctx, full, perms)
        if (failed.isEmpty()) EnergyHistory.start(ctx, full, perms)
        onState(BodyState.Ready(full, missing, problem(failed)))
    }
}
