package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import tech.mmarca.healthcalculations.insights.BodyEnergyConfidence
import tech.mmarca.healthcalculations.insights.BodyEnergyPrimaryInfluence as PI
import tech.mmarca.healthcalculations.insights.BodyEnergyReasonCode
import tech.mmarca.healthcalculations.insights.BodyEnergyTimeline
import tech.mmarca.healthcalculations.insights.BodyEnergyTimelinePoint
import tech.mmarca.healthcalculations.preferences.BiologicalSex
import tech.mmarca.healthcalculations.preferences.BodyProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

object EnergyCalibWeight {
    fun parse(text: String): Float? {
        if (!Regex("""^\d+(?:[.,]\d+)?$""").matches(text)) return null
        return text.replace(',', '.').toFloatOrNull()?.takeIf { it in 20f..400f }
    }
}

/**
 * Body Energy: calculation from the adopted library (third_party/health-calculations, AGPL-3.0).
 * The presentation (daily curve 0–100, influence strip with charge upwards and drain downwards,
 * start/charged/drained, confidence with reason) follows the OpenVitals view, but is original code.
 */

/** Profile from SharedPreferences "energy_calib": birth_year, hr_max (Int, 0 = automatic), weight_kg (Float), sex ("M"/"F"), rest_hr (Int, 0 = automatic). */
fun energyProfileFromPrefs(ctx: Context): BodyProfile {
    val p = ctx.getSharedPreferences("energy_calib", Context.MODE_PRIVATE)
    fun i(k: String) = p.getInt(k, 0).takeIf { it > 0 }
    return BodyProfile(
        birthYear = Profile.current(ctx)?.birth?.year ?: i("birth_year"), maxHeartRateBpm = i("hr_max"),
        weightKg = p.getFloat("weight_kg", 0f).takeIf { it > 0f }?.toDouble(),
        restingHeartRateBpm = i("rest_hr"),
        sex = when (p.getString("sex", "")) { "M" -> BiologicalSex.MALE; "F" -> BiologicalSex.FEMALE; else -> null },
    )
}

sealed interface EnergyLoad {
    data object Loading : EnergyLoad
    data class Empty(val why: String) : EnergyLoad
    data class Ready(val t: BodyEnergyTimeline) : EnergyLoad
}

private data class RawKey(val from: LocalDate, val to: LocalDate, val granted: Set<String>)
@Volatile private var rawCache: Triple<RawKey, Long, EnergyRaw>? = null

internal fun shouldCacheEnergyRaw(raw: EnergyRaw): Boolean =
    raw.hr.isNotEmpty() || raw.sleeps.isNotEmpty()

internal fun isEnergyRawFresh(
    cachedAtMs: Long,
    nowMs: Long,
    date: LocalDate,
    today: LocalDate,
    ttlMs: Long = 5 * 60_000L,
): Boolean = date < today || (nowMs - cachedAtMs) in 0 until ttlMs

/** Background buffer and prefetcher for Body Energy (survives tab switches and scrolling). */
object BodyEnergyCache {
    private data class TimelineKey(val date: LocalDate, val granted: Set<String>)
    private data class TimelineEntry(
        val sig: Triple<Int, Int, Int>,
        val loadedAtMs: Long,
        val load: EnergyLoad.Ready,
    )
    private data class PendingPrefetch(
        val ctx: Context,
        val data: BodyData,
        val granted: Set<String>,
        val date: LocalDate,
        val sig: Triple<Int, Int, Int>,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _todayState = MutableStateFlow<EnergyLoad>(EnergyLoad.Loading)
    val todayState: StateFlow<EnergyLoad> = _todayState.asStateFlow()

    private val lock = Any()
    private val timelines = HashMap<TimelineKey, TimelineEntry>()
    private var inFlightJob: Job? = null
    private var inFlightKey: Triple<LocalDate, Set<String>, Triple<Int, Int, Int>>? = null
    private var pending: PendingPrefetch? = null

    private fun dataSig(data: BodyData): Triple<Int, Int, Int> =
        Triple(data.hrMean.size, data.sleep.size, data.rhr.size)

    fun peek(date: LocalDate, granted: Set<String>): EnergyLoad.Ready? {
        val today = LocalDate.now(ZoneId.systemDefault())
        val nowMs = System.currentTimeMillis()
        val key = TimelineKey(date, granted.toSet())
        return synchronized(lock) {
            val entry = timelines[key] ?: return@synchronized null
            if (isEnergyRawFresh(entry.loadedAtMs, nowMs, date, today)) entry.load else null
        }
    }

    fun putReady(date: LocalDate, granted: Set<String>, data: BodyData, load: EnergyLoad.Ready) {
        val today = LocalDate.now(ZoneId.systemDefault())
        val key = TimelineKey(date, granted.toSet())
        val entry = TimelineEntry(dataSig(data), System.currentTimeMillis(), load)
        synchronized(lock) {
            timelines[key] = entry
        }
        if (date == today) {
            _todayState.value = load
        }
    }

    fun prefetchToday(ctx: Context, data: BodyData, granted: Set<String>) {
        val appCtx = ctx.applicationContext
        val today = LocalDate.now(ZoneId.systemDefault())
        val grantedKey = granted.toSet()
        val sig = dataSig(data)
        val nowMs = System.currentTimeMillis()
        synchronized(lock) {
            val existing = timelines[TimelineKey(today, grantedKey)]
            if (existing != null && existing.sig == sig && isEnergyRawFresh(existing.loadedAtMs, nowMs, today, today)) {
                if (_todayState.value != existing.load) {
                    _todayState.value = existing.load
                }
                return
            }
            val reqKey = Triple(today, grantedKey, sig)
            if (inFlightJob?.isActive == true) {
                if (inFlightKey == reqKey) return
                pending = PendingPrefetch(appCtx, data, grantedKey, today, sig)
                return
            }
            startPrefetchLocked(appCtx, data, grantedKey, today, sig)
        }
    }

    private fun startPrefetchLocked(
        appCtx: Context,
        data: BodyData,
        grantedKey: Set<String>,
        today: LocalDate,
        sig: Triple<Int, Int, Int>,
    ) {
        inFlightKey = Triple(today, grantedKey, sig)
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                val res = try {
                    loadEnergyDay(appCtx, BodyRepo(appCtx), grantedKey, data, today)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    EnergyLoad.Empty(appCtx.getString(R.string.body_energy_error, e.message.toString()))
                }
                val loadedAt = System.currentTimeMillis()
                synchronized(lock) {
                    if (inFlightJob !== job) return@synchronized
                    if (res is EnergyLoad.Ready) {
                        timelines[TimelineKey(today, grantedKey)] = TimelineEntry(sig, loadedAt, res)
                        _todayState.value = res
                    } else {
                        val cur = _todayState.value
                        if (cur !is EnergyLoad.Ready || cur.t.date != today) {
                            _todayState.value = res
                        }
                    }
                }
            } finally {
                synchronized(lock) {
                    if (inFlightJob === job) {
                        inFlightJob = null
                        inFlightKey = null
                        val next = pending
                        pending = null
                        if (next != null) {
                            val now = System.currentTimeMillis()
                            val existing = timelines[TimelineKey(next.date, next.granted)]
                            val alreadyFresh = existing != null &&
                                existing.sig == next.sig &&
                                isEnergyRawFresh(existing.loadedAtMs, now, next.date, next.date)
                            if (!alreadyFresh) {
                                startPrefetchLocked(next.ctx, next.data, next.granted, next.date, next.sig)
                            }
                        }
                    }
                }
            }
        }
        inFlightJob = job
        job.start()
    }

    fun clear() {
        val toCancel: Job?
        synchronized(lock) {
            toCancel = inFlightJob
            inFlightJob = null
            inFlightKey = null
            pending = null
            timelines.clear()
            rawCache = null
            _todayState.value = EnergyLoad.Loading
        }
        toCancel?.cancel()
    }
}

/** Body Energy of one day; also computes the 3 days before, so that sleep and the previous day's end value are taken into account. */
suspend fun loadEnergyDay(ctx: Context, repo: BodyRepo, granted: Set<String>, data: BodyData, date: LocalDate): EnergyLoad {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    val from = date.minusDays(3)
    val key = RawKey(from, date, granted.toSet())
    val nowMs = System.currentTimeMillis()
    val c = rawCache
    val raw = if (c != null && c.first == key && isEnergyRawFresh(c.second, nowMs, date, today)) {
        c.third
    } else {
        repo.energyRaw(from, date, from.minusDays(30), granted).also { fetched ->
            if (shouldCacheEnergyRaw(fetched)) {
                rawCache = Triple(key, System.currentTimeMillis(), fetched)
            }
        }
    }
    if (!shouldCacheEnergyRaw(raw)) return EnergyLoad.Empty(ctx.getString(R.string.body_energy_no_hr_sleep_data))
    val profile = energyProfileFromPrefs(ctx)
    val morning = morningSamples(HrvStore.records.ifEmpty { withContext(Dispatchers.IO) { HrvStore.load(ctx); HrvStore.records } })
    // Compute off the main thread (several days in 5-minute steps)
    val t = withContext(Dispatchers.Default) {
        bodyEnergyForDay(raw, date, zone, Instant.ofEpochMilli(System.currentTimeMillis()), profile, data.rhr, morning)
    }
    return if (t.points.isEmpty()) EnergyLoad.Empty(reasonText(ctx, t)) else EnergyLoad.Ready(t)
}

private fun reasonText(ctx: Context, t: BodyEnergyTimeline) = when (t.confidenceReasonCode) {
    BodyEnergyReasonCode.STRONG_CALIBRATION -> ctx.getString(R.string.body_energy_reason_strong_calibration)
    BodyEnergyReasonCode.OBSERVED_OR_AGE_CALIBRATION -> ctx.getString(R.string.body_energy_reason_observed_or_age)
    BodyEnergyReasonCode.INCOMPLETE_CALIBRATION -> ctx.getString(R.string.body_energy_reason_incomplete_calibration)
    BodyEnergyReasonCode.SPARSE_BUCKETS -> ctx.getString(R.string.body_energy_reason_sparse_buckets)
    BodyEnergyReasonCode.NO_USABLE_DATA -> ctx.getString(R.string.body_energy_reason_no_usable_data)
    BodyEnergyReasonCode.NO_TIMELINE_WINDOW -> ctx.getString(R.string.body_energy_reason_no_window)
    BodyEnergyReasonCode.NEEDS_HEART_RATE_OR_SLEEP -> ctx.getString(R.string.body_energy_reason_needs_hr_or_sleep)
    BodyEnergyReasonCode.LEGACY -> t.confidenceReason
}

@Composable
private fun confLabel(c: BodyEnergyConfidence) = when (c) {
    BodyEnergyConfidence.HIGH -> stringResource(R.string.body_energy_conf_high)
    BodyEnergyConfidence.MEDIUM -> stringResource(R.string.body_energy_conf_medium)
    BodyEnergyConfidence.LOW -> stringResource(R.string.body_energy_conf_low)
    BodyEnergyConfidence.NO_DATA -> stringResource(R.string.body_energy_no_data)
}

@Composable
private fun influenceLabel(i: PI) = when (i) {
    PI.SLEEP_RECOVERY -> stringResource(R.string.body_energy_influence_sleep_recovery)
    PI.QUIET_REST -> stringResource(R.string.body_energy_influence_quiet_rest)
    PI.EVERYDAY_ACTIVITY -> stringResource(R.string.body_energy_influence_everyday)
    PI.EXERTION -> stringResource(R.string.body_energy_influence_exertion)
    PI.ELEVATED_HEART_RATE -> stringResource(R.string.body_energy_influence_elevated_hr)
    PI.RECOVERY_DEBT -> stringResource(R.string.body_energy_influence_recovery_debt)
    PI.NO_DATA -> stringResource(R.string.body_energy_no_data)
    PI.STEADY -> stringResource(R.string.body_energy_influence_steady)
}

private fun influenceColor(i: PI): Color = when (i) {
    PI.SLEEP_RECOVERY -> Color(0xFF2E9E4F)
    PI.QUIET_REST -> Color(0xFF00A7B5)
    PI.EVERYDAY_ACTIVITY -> Color(0xFF1E88E5)
    PI.EXERTION -> Color(0xFFE53935)
    PI.ELEVATED_HEART_RATE -> Color(0xFFFFB300)
    PI.RECOVERY_DEBT -> Color(0xFFD81B60)
    PI.NO_DATA -> Color(0xFF9E9E9E)
    PI.STEADY -> Color(0xFF757575)
}

/** Mean over 3 points: the score is an integer per window and would otherwise be a staircase. */
private fun smooth(v: List<Double>): List<Double> =
    v.indices.map { i -> (max(0, i - 1)..minOf(v.lastIndex, i + 1)).map { v[it] }.average() }

@Composable
fun BodyEnergyCard(data: BodyData, granted: Set<String>, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val today by rememberToday()
    val st by BodyEnergyCache.todayState.collectAsState()
    LaunchedEffect(today, granted, data.hrMean.size, data.sleep.size, data.rhr.size) {
        BodyEnergyCache.prefetchToday(ctx, data, granted)
    }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.body_energy_card_title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
            when (val s = st) {
                EnergyLoad.Loading -> Text(stringResource(R.string.body_energy_calculating), style = MaterialTheme.typography.bodySmall)
                is EnergyLoad.Empty -> Text(s.why, style = MaterialTheme.typography.bodySmall)
                is EnergyLoad.Ready -> {
                    val t = s.t
                    Text("${t.currentScore} / 100", style = MaterialTheme.typography.headlineSmall)
                    Text(stringResource(R.string.body_energy_card_summary, t.startScore, t.charged, t.drained, confLabel(t.confidence).lowercase(Locale.getDefault())),
                        style = MaterialTheme.typography.bodySmall)
                    EnergyCurve(t.points, today, Modifier.fillMaxWidth().height(60.dp), compact = true, onScrub = {})
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BodyEnergyDetail(data: BodyData, granted: Set<String>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val repo = remember { BodyRepo(ctx) }
    val zone = ZoneId.systemDefault()
    val today by rememberToday()
    var epochDay by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    var picking by remember { mutableStateOf(false) }
    val d = LocalDate.ofEpochDay(epochDay)
    val st by produceState<EnergyLoad>(BodyEnergyCache.peek(d, granted) ?: EnergyLoad.Loading, d, data, granted) {
        val cached = BodyEnergyCache.peek(d, granted)
        if (cached != null) {
            value = cached
        } else if ((value as? EnergyLoad.Ready)?.t?.date != d) {
            value = EnergyLoad.Loading
        }
        val res = runCatching { loadEnergyDay(ctx, repo, granted, data, d) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrElse { EnergyLoad.Empty(ctx.getString(R.string.body_energy_error, it.message.toString())) }
        if (res is EnergyLoad.Ready) {
            BodyEnergyCache.putReady(d, granted, data, res)
        }
        if (res is EnergyLoad.Ready || value !is EnergyLoad.Ready || (value as? EnergyLoad.Ready)?.t?.date != d) {
            value = res
        }
    }
    if (picking) {
        val ps = rememberDatePickerState(initialSelectedDateMillis = AddValueHelp.toPickerMillis(d))
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = { TextButton({
                ps.selectedDateMillis?.let { epochDay = AddValueHelp.fromPickerMillis(it).coerceAtMost(today).toEpochDay() }
                picking = false
            }) { Text(stringResource(R.string.body_energy_ok)) } },
            dismissButton = { TextButton({ picking = false }) { Text(stringResource(R.string.body_energy_cancel)) } },
        ) { DatePicker(ps) }
    }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.body_energy_title), modifier = Modifier.asHeading()) }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.body_energy_back)) } })
    }) { pad ->
        Column(Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.asOneBlock().asHeading().announced()) {
                    Text(if (d == today) stringResource(R.string.body_energy_today) else if (d == today.minusDays(1)) stringResource(R.string.body_energy_yesterday) else d.format(ctx.dateFormatter(R.string.time_chart_date_full)),
                        style = MaterialTheme.typography.titleLarge)
                    Text(d.format(ctx.dateFormatter(R.string.time_chart_weekday_date)), style = MaterialTheme.typography.bodySmall)
                }
                Row {
                    val prev = stringResource(R.string.a11y_previous_day)
                    val next = stringResource(R.string.a11y_next_day)
                    TextButton({ epochDay -= 1 }, Modifier.semantics { contentDescription = prev }) { Text("◀", Modifier.unspoken()) }
                    TextButton({ epochDay += 1 }, Modifier.semantics { contentDescription = next }, enabled = d < today) { Text("▶", Modifier.unspoken()) }
                    TextButton({ picking = true }) { Text(stringResource(R.string.body_energy_calendar)) }
                }
            }
            when (val s = st) {
                EnergyLoad.Loading -> Text(stringResource(R.string.body_energy_calculating))
                is EnergyLoad.Empty -> Text(s.why)
                is EnergyLoad.Ready -> EnergyContent(s.t, d)
            }
            EnergyOverTime()
            Text(stringResource(R.string.body_energy_disclaimer),
                style = MaterialTheme.typography.bodySmall)
            SourcesLink()
        }
    }
}

private val ENERGY_SERIES = listOf<(EnergyDay) -> Int>({ it.max }, { it.min }, { it.used })

/** Mean ± SD of the daily values per week or month for highest, lowest and used points; none by day. The score ends at 0 and 100, used points only at 0. */
internal fun energyBands(days: List<EnergyDay>, gran: Gran): List<List<DayBand>> = ENERGY_SERIES.mapIndexed { i, f ->
    regroupSd(days.map { DayVal(it.date, f(it).toDouble()) }, gran).map { if (i == 2) it.within(0.0) else it.within(0.0, 100.0) }
}

/** Highest, lowest and used points per day, week or month; comes from the background, see [EnergyHistory]. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnergyOverTime() {
    val prefs = LocalContext.current.let { remember(it) { it.getSharedPreferences("ui", Context.MODE_PRIVATE) } }
    // The same choice as for the other body data
    var gran by rememberSaveable { mutableStateOf(Gran.values().firstOrNull { it.name == prefs.getString("body_gran", null) } ?: Gran.DAY) }
    val h by EnergyHistory.state.collectAsState()
    LifecycleResumeEffect(Unit) { EnergyHistory.resume(); onPauseOrDispose {} }
    val names = listOf(stringResource(R.string.body_stats_series_max), stringResource(R.string.body_stats_series_min), stringResource(R.string.body_energy_drained))
    val values = remember(h.days, gran) {
        ENERGY_SERIES.map { f -> regroup(h.days.map { DayVal(it.date, f(it).toDouble()) }, gran, Agg.MEAN) }
    }
    val bands = remember(h.days, gran) { energyBands(h.days, gran) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.body_energy_over_time), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (g in Gran.values()) FilterChip(selected = g == gran, onClick = { gran = g; prefs.edit().putString("body_gran", g.name).apply() }, label = { Text(stringResource(g.labelRes)) })
            }
            // Same height with and without values, so that nothing moves when they arrive
            Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
                if (h.days.isEmpty()) Text(stringResource(if (h.running) R.string.body_energy_calculating else R.string.body_too_few_values), Modifier.announced(), style = MaterialTheme.typography.bodySmall)
                else BodyChart(names.zip(values), bar = false, decimals = 0, compact = false, unit = "", gran = gran, band = false,
                    chartKey = "energy" + gran.name, modifier = Modifier.fillMaxWidth().height(240.dp), sd = bands)
            }
            Legend(names)
            MarksLegend()
            // The bands in words, for everyone who cannot tell them apart
            val spread = names.zip(bands).mapNotNull { (n, b) -> typicalSd(b)?.let { n + " ± " + Math.round(it) } }.joinToString(", ")
            FinePrint(stringResource(when (gran) { Gran.DAY -> R.string.body_energy_note_day; Gran.WEEK -> R.string.body_energy_note_week; Gran.MONTH -> R.string.body_energy_note_month }, ENERGY_MIN_HOURS) +
                (if (spread.isEmpty()) "" else " " + stringResource(R.string.body_energy_spread, spread)) +
                if (h.running && h.days.isNotEmpty()) " " + stringResource(R.string.body_energy_older_running) else "")
        }
    }
}

@Composable
private fun EnergyContent(t: BodyEnergyTimeline, date: LocalDate) {
    var scrub by remember(t) { mutableStateOf<BodyEnergyTimelinePoint?>(null) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().asOneBlock().asHeading(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(stringResource(R.string.body_energy_title), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.body_energy_estimated), style = MaterialTheme.typography.bodySmall)
                }
                Text("${t.currentScore}", style = MaterialTheme.typography.displaySmall)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Stat(stringResource(R.string.body_energy_start), "${t.startScore}"); Stat(stringResource(R.string.body_energy_charged), "+${t.charged}"); Stat(stringResource(R.string.body_energy_drained), "−${t.drained}")
            }
            Column(Modifier.asOneBlock(), Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.body_energy_confidence), style = MaterialTheme.typography.labelMedium)
                Text(confLabel(t.confidence), style = MaterialTheme.typography.titleSmall)
            }
            Text(reasonText(LocalContext.current, t), style = MaterialTheme.typography.bodySmall)
            if (t.inputSummary.carryOverFloorApplied) Text(stringResource(R.string.body_energy_carry_over_floor), style = MaterialTheme.typography.bodySmall)
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.body_energy_day_curve), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
            val sp = scrub
            Text(
                if (sp == null) stringResource(R.string.body_energy_scrub_hint)
                else sp.time.atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm")) + "  ·  ${sp.score}  ·  " + influenceLabel(sp.primaryInfluence),
                style = MaterialTheme.typography.bodySmall,
            )
            EnergyCurve(t.points, date, Modifier.fillMaxWidth().height(240.dp), compact = false, onScrub = { scrub = it })
            InfluenceStrip(t.points, date, Modifier.fillMaxWidth().height(64.dp))
            HourAxis()
            Legend(t.points)
        }
    }
    InfluenceSummary(t.points)
}

@Composable
private fun Stat(label: String, value: String) {
    Column(Modifier.asOneBlock()) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Text(value, style = MaterialTheme.typography.titleMedium)
    }
}

private const val LEFT_DP = 34

@Composable
private fun EnergyCurve(points: List<BodyEnergyTimelinePoint>, date: LocalDate, modifier: Modifier, compact: Boolean, onScrub: (BodyEnergyTimelinePoint?) -> Unit) {
    val line = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outline
    val measurer = rememberTextMeasurer()
    val label = TextStyle(fontSize = 10.sp, color = MaterialTheme.colorScheme.onSurface)
    val zone = ZoneId.systemDefault()
    val dayStart = date.atStartOfDay(zone).toInstant()
    var sel by remember(points) { mutableStateOf<Int?>(null) }
    val ys = remember(points) { smooth(points.map { it.score.toDouble() }) }
    fun frac(p: BodyEnergyTimelinePoint) = (p.time.epochSecond - dayStart.epochSecond) / 86400f
    val clock = java.time.format.DateTimeFormatter.ofPattern("HH:mm").withZone(zone)
    val said = if (compact) null else chartSummary(points.map { clock.format(it.time) to it.score.toDouble() }) { signedNum(it, 0).removePrefix("+") }
    Canvas(
        (if (said == null) modifier else modifier.drawingText(said))
            .pointerInput(points) {
                if (compact || points.isEmpty()) return@pointerInput
                fun pick(x: Float) {
                    val left = LEFT_DP.dp.toPx()
                    val f = ((x - left) / (size.width - left - 6.dp.toPx())).coerceIn(0f, 1f)
                    val i = points.indices.minByOrNull { abs(frac(points[it]) - f) } ?: return
                    sel = i; onScrub(points[i])
                }
                detectTapGestures { pick(it.x) }
            }
            .pointerInput(points) {
                if (compact || points.isEmpty()) return@pointerInput
                // Only sideways: up and down scrolls the page
                detectHorizontalDragGestures { ch, _ ->
                    val left = LEFT_DP.dp.toPx()
                    val f = ((ch.position.x - left) / (size.width - left - 6.dp.toPx())).coerceIn(0f, 1f)
                    val i = points.indices.minByOrNull { abs(frac(points[it]) - f) } ?: return@detectHorizontalDragGestures
                    sel = i; onScrub(points[i])
                }
            },
    ) {
        val left = if (compact) 0f else LEFT_DP.dp.toPx()
        val top = 6.dp.toPx(); val bottom = 4.dp.toPx()
        val w = size.width - left - 6.dp.toPx(); val h = size.height - top - bottom
        fun x(f: Float) = left + w * f
        fun y(v: Double) = top + h * (1f - (v / 100.0).toFloat())
        if (!compact) for (t in listOf(0, 50, 100)) {
            drawLine(axis.copy(alpha = 0.3f), Offset(left, y(t.toDouble())), Offset(left + w, y(t.toDouble())), 1f)
            val m = measurer.measure("$t", label)
            drawText(m, topLeft = Offset(left - m.size.width - 4.dp.toPx(), y(t.toDouble()) - m.size.height / 2f))
        }
        if (points.size >= 2) {
            val path = Path()
            points.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(frac(p)), y(ys[i])) else path.lineTo(x(frac(p)), y(ys[i])) }
            drawPath(path, line, style = Stroke(width = (if (compact) 2 else 3).dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round))
        }
        val s = sel
        if (!compact && s != null && s in points.indices) {
            drawLine(axis, Offset(x(frac(points[s])), top), Offset(x(frac(points[s])), top + h), 1.dp.toPx())
            drawCircle(line, 5.dp.toPx(), Offset(x(frac(points[s])), y(ys[s])))
        }
    }
}

@Composable
private fun InfluenceStrip(points: List<BodyEnergyTimelinePoint>, date: LocalDate, modifier: Modifier) {
    val axis = MaterialTheme.colorScheme.outline
    val zone = ZoneId.systemDefault()
    val dayStart = date.atStartOfDay(zone).toInstant()
    val maxMag = remember(points) { max(0.5, points.maxOfOrNull { max(it.charge, it.intensityDrain.coerceAtLeast(0.0) + it.basalDrain + it.stressDrain + it.recoveryDebtDrain) } ?: 0.5) }
    Canvas(modifier) {
        val left = LEFT_DP.dp.toPx(); val w = size.width - left - 6.dp.toPx()
        val cy = size.height / 2f
        drawLine(axis.copy(alpha = 0.6f), Offset(left, cy), Offset(left + w, cy), 1.dp.toPx())
        val bw = (w * 300f / 86400f * 0.82f).coerceAtLeast(2.dp.toPx())
        for (p in points) {
            val x = left + w * ((p.time.epochSecond - dayStart.epochSecond) / 86400f)
            val col = influenceColor(p.primaryInfluence)
            val drain = p.basalDrain + p.appliedActivityDrain + p.stressDrain + p.recoveryDebtDrain
            if (p.charge > 0) {
                val hh = ((p.charge / maxMag).toFloat() * cy).coerceIn(1f, cy)
                drawRoundRect(col, Offset(x - bw / 2, cy - hh), Size(bw, hh), CornerRadius(bw / 3))
            }
            if (drain > 0) {
                val hh = ((drain / maxMag).toFloat() * cy).coerceIn(1f, cy)
                drawRoundRect(col, Offset(x - bw / 2, cy), Size(bw, hh), CornerRadius(bw / 3))
            }
            if (p.charge <= 0 && drain <= 0 && p.primaryInfluence == PI.NO_DATA)
                drawLine(col.copy(alpha = 0.4f), Offset(x, cy - 3.dp.toPx()), Offset(x, cy + 3.dp.toPx()), bw)
        }
    }
}

@Composable
private fun HourAxis() {
    val style = MaterialTheme.typography.labelSmall
    Row(Modifier.fillMaxWidth().unspoken().padding(start = LEFT_DP.dp, end = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        for (h in listOf("00", "06", "12", "18", "24")) Text(h, style = style)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Legend(points: List<BodyEnergyTimelinePoint>) {
    val present = PI.values().filter { i -> points.any { it.primaryInfluence == i } }
    FlowRow(Modifier.asOneBlock(), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (i in present) LegendEntry(influenceColor(i), influenceLabel(i), style = MaterialTheme.typography.labelSmall)
    }
}

/** "Was hat es bewegt" (what moved it): sum of the score change per primary influence. */
@Composable
private fun InfluenceSummary(points: List<BodyEnergyTimelinePoint>) {
    val sums = PI.values().associateWith { i -> points.filter { it.primaryInfluence == i }.sumOf { it.delta } }
        .filter { abs(it.value) >= 0.5 }.entries.sortedByDescending { abs(it.value) }
    if (sums.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.body_energy_what_moved), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
            for ((i, v) in sums) {
                Row(Modifier.fillMaxWidth().asOneBlock(), horizontalArrangement = Arrangement.SpaceBetween) {
                    LegendEntry(influenceColor(i), influenceLabel(i), style = MaterialTheme.typography.bodyMedium)
                    Text(signedNum(v.toDouble(), 0), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
