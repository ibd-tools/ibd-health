package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import tech.mmarca.healthcalculations.insights.BodyEnergySeedSource
import tech.mmarca.healthcalculations.model.HrvSample
import tech.mmarca.healthcalculations.preferences.BodyProfile
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

/** Body Energy of one completed day: lowest and highest score, points charged and used. */
data class EnergyDay(val date: LocalDate, val min: Int, val max: Int, val charged: Int, val used: Int)

/** [day] = null: calculated, but too little data to show. [sig] = what the result was calculated from, see [energySignatures]. */
data class StoredEnergyDay(val sig: Int, val day: EnergyDay?)

/** A day counts from this many hours with heart rate or sleep on; otherwise lowest and highest value say little. */
internal const val ENERGY_MIN_HOURS = 12
/** Days before a day that its calculation starts from, as in the view of a single day. */
internal const val ENERGY_WARMUP = 3
/** Raise when the calculation changes: everything is then calculated again. */
private const val ENERGY_HISTORY_VERSION = 1

/**
 * One number per day with data that changes when something the day depends on changes: the daily values of the day and
 * of the days its calculation starts from, own morning HRV and the profile. Used to calculate only what is new.
 */
fun energySignatures(d: BodyData, morning: List<HrvSample>, profile: BodyProfile, zone: ZoneId): Map<LocalDate, Int> {
    val own = HashMap<LocalDate, ArrayList<Long>>()
    // Rounded, because a mean can differ in the last digit from one reading to the next
    fun add(kind: Long, date: LocalDate, v: Double?) { own.getOrPut(date) { ArrayList() }.let { it += kind; it += v?.let { x -> (x * 100).roundToLong() } ?: -1L } }
    listOf(d.hrMean, d.hrMin, d.hrMax, d.rhr, d.hrv, d.steps).forEachIndexed { i, l -> l.forEach { add(i.toLong(), it.date, it.v) } }
    for (n in d.sleep) for (v in listOf(n.totalMin, n.deepMin, n.lightMin, n.remMin, n.awakeMin)) add(10, n.date, v)
    for (m in morning) add(11, m.time.atZone(zone).toLocalDate(), m.rmssdMs)
    // No hash of the profile itself: that of an enum differs from one start of the app to the next
    val who = listOf(profile.birthYear, profile.maxHeartRateBpm, profile.restingHeartRateBpm, profile.weightKg, profile.sex?.name)
    return (d.hrMean.map { it.date } + d.sleep.map { it.date }).toSet().associateWith { day ->
        (listOf(ENERGY_HISTORY_VERSION, who) + (0..ENERGY_WARMUP).map { own[day.minusDays(it.toLong())] }).hashCode()
    }
}

/** Newest block of days that still have to be calculated: at most [size] calendar days, empty = done. */
fun nextEnergyBlock(due: Collection<LocalDate>, size: Int): List<LocalDate> {
    val hi = due.maxOrNull() ?: return emptyList()
    return due.filter { it > hi.minusDays(size.toLong()) }.sorted()
}

/** The same calculation as [bodyEnergyForDay] for several days; null = too little data on that day or none on the days before. */
suspend fun energyDays(
    raw: EnergyRaw, days: List<LocalDate>, zone: ZoneId, now: Instant, profile: BodyProfile, rhrDaily: List<DayVal>, morning: List<HrvSample>,
): Map<LocalDate, EnergyDay?> {
    class Part(val end: Int, val data: Boolean, val day: EnergyDay?)
    val model = EnergyModel(raw, zone, now, profile, rhrDaily, morning)
    // Each day starts three days earlier; the same day with the same start value comes up several times
    val known = HashMap<Pair<LocalDate, Int?>, Part>()
    return days.associateWith { date ->
        currentCoroutineContext().ensureActive()
        var prev: Int? = null
        var last: Part? = null
        var before = false   // without data on the days before, the day would start at the assumed 50 and stand out
        for (k in ENERGY_WARMUP downTo 0) {
            val d = date.minusDays(k.toLong())
            val p = known.getOrPut(d to prev) {
                val t = model.day(d, prev, if (prev == null) BodyEnergySeedSource.NEUTRAL else BodyEnergySeedSource.CARRIED_OVER)
                Part(t.currentScore, t.points.isNotEmpty(), if (t.points.isEmpty() || model.hoursWithData(d) < ENERGY_MIN_HOURS) null
                    else EnergyDay(d, t.points.minOf { it.score }, t.points.maxOf { it.score }, t.charged, t.drained))
            }
            if (k > 0 && p.data) before = true
            prev = p.end; last = p
        }
        last?.day?.takeIf { before }
    }
}

/**
 * Lowest and highest Body Energy and points used of all completed days. Calculated in the background as soon as the body
 * data is loaded, newest days first, and kept in a file; after that only new or changed days are calculated.
 */
object EnergyHistory {
    data class State(val days: List<EnergyDay> = emptyList(), val running: Boolean = false)
    private class Request(val ctx: Context, val data: BodyData, val granted: Set<String>)

    private const val FILE = "energy_history.json"
    private const val BLOCK_DAYS = 28
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private val lock = Any()
    private var stored: Map<LocalDate, StoredEnergyDay>? = null
    private var job: Job? = null
    private var next: Request? = null
    private var last: Request? = null

    fun toJson(m: Map<LocalDate, StoredEnergyDay>): String {
        val a = JSONArray()
        for ((d, s) in m.toSortedMap()) a.put(JSONArray().put(d.toEpochDay()).put(s.sig).also { r ->
            s.day?.let { r.put(it.min).put(it.max).put(it.charged).put(it.used) }
        })
        return JSONObject().put("v", 1).put("days", a).toString()
    }

    fun fromJson(s: String): Map<LocalDate, StoredEnergyDay>? = runCatching {
        val o = JSONObject(s)
        if (o.getInt("v") != 1) return null
        val a = o.getJSONArray("days")
        (0 until a.length()).associate {
            val r = a.getJSONArray(it); val d = LocalDate.ofEpochDay(r.getLong(0))
            d to StoredEnergyDay(r.getInt(1), if (r.length() < 6) null else EnergyDay(d, r.getInt(2), r.getInt(3), r.getInt(4), r.getInt(5)))
        }
    }.getOrNull()

    /** [data] must be read completely, otherwise days would be calculated twice. Returns at once. */
    fun start(ctx: Context, data: BodyData, granted: Set<String>) = synchronized(lock) {
        next = Request(ctx.applicationContext, data, granted)
        launchLocked()
    }

    /** Goes on after an interruption: Health Connect cannot be read while the app is in the background. */
    fun resume() = synchronized(lock) {
        if (job == null && next == null) next = last
        launchLocked()
    }

    private fun launchLocked() {
        if (job != null || next == null) return
        lateinit var me: Job
        me = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            while (true) {
                val r = synchronized(lock) {
                    if (job !== me) return@launch
                    val n = next
                    next = null
                    if (n == null) { job = null; _state.value = _state.value.copy(running = false) } else last = n
                    n
                } ?: return@launch
                try { run(r, me) } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w("EnergyHistory", "stopped: ${e.javaClass.simpleName}") }
            }
        }
        job = me
        me.start()
    }

    private suspend fun run(r: Request, me: Job) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val profile = energyProfileFromPrefs(r.ctx)
        val morning = morningSamples(HrvStore.records.ifEmpty { HrvStore.load(r.ctx); HrvStore.records })
        val sigs = energySignatures(r.data, morning, profile, zone).filterKeys { it < today }
        val file = File(r.ctx.filesDir, FILE)
        val had = synchronized(lock) { stored } ?: (if (file.exists()) fromJson(file.readText()) else null).orEmpty()
        val have = HashMap(had.filterKeys { it in sigs })
        val due = sigs.filter { (d, s) -> have[d]?.sig != s }.keys.toMutableSet()

        /** False if everything was cleared in the meantime: then nothing may be written any more. */
        fun keep(write: Boolean, show: Boolean): Boolean = synchronized(lock) {
            if (job !== me) return false
            val now = HashMap(have)
            stored = now
            if (write) runCatching { AtomicFileIo.writeText(file, toJson(now)) }
            if (show) _state.value = State(now.values.mapNotNull { it.day }.sortedBy { it.date }, due.isNotEmpty())
            true
        }
        if (!keep(write = have.size != had.size, show = true)) return
        // While calculating, the chart only changes once: every change of its period would undo moving and zooming
        var first = have.values.none { it.day != null }
        val repo = BodyRepo(r.ctx)
        while (due.isNotEmpty()) {
            val block = nextEnergyBlock(due, BLOCK_DAYS)
            val from = block.first().minusDays(ENERGY_WARMUP.toLong())
            val raw = repo.energyRaw(from, block.last(), from.minusDays(30), r.granted)
            if (!raw.complete) break   // not stored; [resume] goes on
            for ((d, e) in energyDays(raw, block, zone, Instant.now(), profile, r.data.rhr, morning)) have[d] = StoredEnergyDay(sigs.getValue(d), e)
            due -= block.toSet()
            if (!keep(write = true, show = first)) return
            if (have.values.any { it.day != null }) first = false
        }
        keep(write = false, show = true)
    }

    /** Stops and forgets everything, also the file. */
    fun clear(ctx: Context) {
        synchronized(lock) {
            job?.cancel()
            job = null; next = null; last = null; stored = null
            _state.value = State()
            runCatching { File(ctx.filesDir, FILE).delete() }
        }
    }
}
