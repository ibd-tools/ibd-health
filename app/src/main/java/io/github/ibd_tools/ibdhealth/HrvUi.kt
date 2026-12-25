package io.github.ibd_tools.ibdhealth

import android.Manifest
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.health.connect.client.PermissionController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("hrv_prefs", Context.MODE_PRIVATE)
@Composable
private fun dateTime(): DateTimeFormatter = LocalContext.current.dateFormatter(R.string.time_chart_date_time)
private fun f(x: Double, n: Int) = String.format(java.util.Locale.getDefault(), "%.${n}f", x)

private sealed interface Phase {
    data object Idle : Phase
    data class Connecting(val text: String) : Phase
    data class Measuring(val elapsedS: Double, val hr: Int, val beats: Int, val recent: List<Double>) : Phase
    data class Done(val rec: HrvRecord, val note: String?, val trace: List<Double>) : Phase
    data class Failed(val text: String) : Phase
}

/** Card in the Körper tab: last measurement and entry point to the morning measurement. */
@Composable
fun HrvMeasureCard(onOpen: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { HrvStore.load(ctx); HrvStore.sync(ctx) } }
    val last = HrvStore.records.lastOrNull { it.type == HrvType.MORGEN }
    Card(Modifier.fillMaxWidth().clickable(onClick = onOpen)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.hrv_card_title), style = MaterialTheme.typography.titleMedium)
            if (last == null) Text(stringResource(R.string.hrv_card_empty), style = MaterialTheme.typography.bodyMedium)
            else {
                Text("RMSSD ${f(last.s.rmssd, 0)} ms · lnRMSSD ${f(last.s.lnRmssd, 2)}", style = MaterialTheme.typography.headlineSmall)
                Text(stringResource(R.string.hrv_card_last, dateTime().format(Instant.ofEpochMilli(last.epochMs).atZone(ZoneId.of(last.zoneId))), f(last.s.sdnn, 0), f(last.s.meanHr, 0)),
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HrvMeasureScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val ble = remember { HrvBle(ctx) }
    var phase by remember { mutableStateOf<Phase>(Phase.Idle) }
    var totalS by remember { mutableIntStateOf(prefs(ctx).getInt("total_s", HrvCore.DEFAULT_TOTAL_S)) }
    var discardSel by remember { mutableIntStateOf(prefs(ctx).getInt("discard_s", HrvCore.DEFAULT_DISCARD_S)) }
    val discardS = discardSel
    var pendingHc by remember { mutableStateOf<HrvRecord?>(null) }
    var kind by remember { mutableStateOf(HrvType.MORGEN) }
    val rr = remember { ArrayList<Double>() }

    BackHandler { ble.stop(); onBack() }
    DisposableEffect(Unit) { onDispose { ble.stop() } }
    val view = LocalView.current
    DisposableEffect(phase is Phase.Connecting || phase is Phase.Measuring) {
        val on = phase is Phase.Connecting || phase is Phase.Measuring
        view.keepScreenOn = on
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { HrvStore.load(ctx); HrvStore.sync(ctx) } }

    fun saveAndFinish(rec: HrvRecord, trace: List<Double>, warn: String?) {
        scope.launch {
            val csv = try { withContext(Dispatchers.IO) { HrvStore.add(ctx, rec) } }
                catch (e: java.io.IOException) { ctx.getString(R.string.import_save_failed, e.message ?: e.javaClass.simpleName) }
            // Spot measurements do not go to Health Connect: the Körper tab averages per day there and would otherwise dilute the morning values
            val hc = if (rec.type == HrvType.MORGEN) HrvStore.writeToHealthConnect(ctx, rec) else null
            if (hc == HrvStore.HcResult.NeedPermission) pendingHc = rec
            val hcNote = when (hc) {
                HrvStore.HcResult.NeedPermission -> ctx.getString(R.string.hrv_hc_not_saved_permission)
                is HrvStore.HcResult.Skipped -> hc.reason.resolve(ctx)
                else -> null
            }
            phase = Phase.Done(rec, listOfNotNull(csv, hcNote, warn).joinToString("\n").ifEmpty { null }, trace)
        }
    }

    val hcPerm = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        val rec = pendingHc
        if (rec != null && HrvStore.WRITE_PERMISSION in granted) scope.launch {
            val res = HrvStore.writeToHealthConnect(ctx, rec)
            if (res != HrvStore.HcResult.NeedPermission) pendingHc = null
            val msg = when (res) {
                HrvStore.HcResult.Ok -> ctx.getString(R.string.hrv_hc_saved)
                HrvStore.HcResult.NeedPermission -> ctx.getString(R.string.hrv_hc_permission_still_missing)
                is HrvStore.HcResult.Skipped -> res.reason.resolve(ctx)
            }
            (phase as? Phase.Done)?.let { phase = it.copy(note = listOfNotNull(it.note?.lineSequence()?.filterNot { l -> l.startsWith(ctx.getString(R.string.hrv_hc_not_saved_prefix)) }?.joinToString("\n")?.ifEmpty { null }, msg).joinToString("\n")) }
        }
    }

    fun begin() {
        val type = kind
        rr.clear()
        var rrSum = 0.0
        var firstMs = 0L          // wall-clock time of the first packet with RR intervals
        var finished = false      // all callbacks arrive on the main thread; prevents saving twice
        var addressSaved = false
        phase = Phase.Connecting(ctx.getString(R.string.hrv_searching_strap))
        ble.start(prefs(ctx).getString("address", null), object : HrvBle.Listener {
            override fun onStatus(text: String) { if (!finished && phase is Phase.Connecting) phase = Phase.Connecting(text) }
            override fun onFailed(reason: String) { if (!finished) phase = Phase.Failed(reason) }
            override fun onPacket(p: HrmPacket) {
                if (finished) return
                if (!addressSaved) ble.connectedAddress?.let { prefs(ctx).edit().putString("address", it).apply(); addressSaved = true }
                if (p.rrMs.isEmpty()) return
                if (firstMs == 0L) firstMs = System.currentTimeMillis()
                for (x in p.rrMs) { rr += x; rrSum += x }
                val elapsed = rrSum / 1000.0
                if (elapsed < totalS) {
                    val recent = run { var acc = 0.0; var k = rr.size; while (k > 0 && acc < 75_000) { k--; acc += rr[k] }; rr.subList(k, rr.size).toList() }
                    phase = Phase.Measuring(elapsed, p.heartRate, rr.size, recent); return
                }
                finished = true
                ble.stop()
                val trace = rr.toList()
                val used = HrvCore.window(trace, discardS, totalS)
                val s = HrvCore.compute(used)
                if (s == null) { phase = Phase.Failed(ctx.getString(R.string.hrv_too_few_beats)); return }
                // Wall clock vs. RR sum: a larger deviation = packets lost (RR time then comes up short)
                val wallS = (System.currentTimeMillis() - firstMs) / 1000.0
                val warn = if (wallS > 0 && Math.abs(wallS - elapsed) / wallS > 0.05)
                    ctx.getString(R.string.hrv_warn_packet_loss, wallS.toInt(), elapsed.toInt()) else null
                phase = Phase.Connecting(ctx.getString(R.string.hrv_saving))
                saveAndFinish(HrvRecord(firstMs + discardS * 1000L, ZoneId.systemDefault().id, discardS, s, type), trace, warn)
            }
        })
    }

    val btPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.all { it }) begin() else phase = Phase.Failed(ctx.getString(R.string.hrv_bt_permission_missing))
    }
    fun start() {
        if (!ble.available) { phase = Phase.Failed(ctx.getString(R.string.hrv_no_ble)); return }
        if (!ble.enabled) { phase = Phase.Failed(ctx.getString(R.string.hrv_bt_off)); return }
        btPerm.launch(arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT))
    }

    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.hrv_screen_title)) }, navigationIcon = { TextButton({ ble.stop(); onBack() }) { Text(stringResource(R.string.hrv_back)) } }) }) { pad ->
        Column(Modifier.fillMaxSize().padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            when (val p = phase) {
                Phase.Idle -> {
                    Text(stringResource(R.string.hrv_instructions, totalS / 60, discardS, totalS - discardS))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ totalS = (totalS - 60).coerceAtLeast(120); prefs(ctx).edit().putInt("total_s", totalS).apply() }) { Text("− 1 min") }
                        Text("${totalS / 60} min", Modifier.padding(top = 10.dp))
                        OutlinedButton({ totalS = (totalS + 60).coerceAtMost(600); prefs(ctx).edit().putInt("total_s", totalS).apply() }) { Text("+ 1 min") }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ discardSel = (discardSel - 15).coerceAtLeast(15); prefs(ctx).edit().putInt("discard_s", discardSel).apply() }) { Text("− 15 s") }
                        Text(stringResource(R.string.hrv_settle_time, discardSel), Modifier.padding(top = 10.dp))
                        OutlinedButton({ discardSel = (discardSel + 15).coerceAtMost(90); prefs(ctx).edit().putInt("discard_s", discardSel).apply() }) { Text("+ 15 s") }
                    }
                    Text(stringResource(R.string.hrv_settle_hint), style = MaterialTheme.typography.bodySmall)
                    Text(stringResource(R.string.hrv_duration_hint, HrvCore.DEFAULT_TOTAL_S / 60), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = { kind = HrvType.MORGEN; start() }) { Text(stringResource(R.string.hrv_start_morning)) }
                    OutlinedButton(onClick = { kind = HrvType.SPOT; start() }) { Text(stringResource(R.string.hrv_start_spot)) }
                    Text(stringResource(R.string.hrv_spot_hint), style = MaterialTheme.typography.bodySmall)
                    SourcesLink()
                    HrvTrendSection()
                    HrvHistory()
                }
                is Phase.Connecting -> { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(p.text) }
                is Phase.Measuring -> {
                    val warm = p.elapsedS < discardS
                    val keep = remember(p.recent) { HrvCore.keepMask(p.recent) }
                    val live = remember(p.recent) { HrvCore.rmssdQuick(p.recent.takeLast(60)) }
                    val breath = remember(p.recent) { HrvFreq.breathing(p.recent, keep) }
                    val artPct = remember(p.recent) { if (p.recent.isEmpty()) 0.0 else 100.0 * keep.count { !it } / keep.size }
                    val remain = (totalS - p.elapsedS).coerceAtLeast(0.0)
                    Text(if (warm) stringResource(R.string.hrv_warming_up) else stringResource(R.string.hrv_stay_calm),
                        style = MaterialTheme.typography.titleMedium, modifier = Modifier.align(Alignment.CenterHorizontally))
                    HrvRing((p.elapsedS / totalS).toFloat(), Modifier.size(150.dp).align(Alignment.CenterHorizontally)) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("%d:%02d".format(remain.toInt() / 60, remain.toInt() % 60), style = MaterialTheme.typography.headlineLarge)
                            Text(if (warm) stringResource(R.string.hrv_phase_warmup) else stringResource(R.string.hrv_phase_measuring), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    SectionCard(stringResource(R.string.hrv_hr_last_minute)) {
                        HrvLegend(down = stringResource(R.string.hrv_slower), up = stringResource(R.string.hrv_faster))
                        val tot = p.recent.sum() / 1000.0
                        HrvHrCurve(p.recent, keep, fromS = maxOf(0.0, tot - 60.0), toS = maxOf(60.0, tot), modifier = Modifier.height(130.dp))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Kpi("${p.hr}", stringResource(R.string.hrv_pulse), "bpm", Modifier.weight(1f), compact = true)
                        Kpi(live?.let { f(it, 0) } ?: "…", "RMSSD", "ms", Modifier.weight(1f), compact = true)
                        Kpi(breath?.takeIf { it.inHfBand }?.let { "${it.perMin.toInt()}" } ?: "…", stringResource(R.string.hrv_breathing), "/min", Modifier.weight(1f), compact = true)
                        Kpi(stringResource(HrvCore.signalLabelRes(artPct)), stringResource(R.string.hrv_signal), null, Modifier.weight(1f), compact = true)
                    }
                    OutlinedButton({ ble.stop(); phase = Phase.Idle }, Modifier.align(Alignment.CenterHorizontally)) { Text(stringResource(R.string.hrv_cancel)) }
                }
                is Phase.Done -> {
                    val r = p.rec; val s = r.s
                    val keep = remember(p.trace) { HrvCore.keepMask(p.trace) }
                    val skip = remember(p.trace) { var t = 0.0; var n = 0; for (x in p.trace) { t += x; if (t <= r.discardedS * 1000.0) n++ else break }; n }
                    val breath = remember(p.trace) {
                        val u = p.trace.drop(skip); HrvFreq.breathing(u, HrvCore.keepMask(u))
                    }
                    SectionCard(if (r.type == HrvType.SPOT) stringResource(R.string.hrv_spot_measurement) else stringResource(R.string.hrv_morning_measurement)) {
                        Text(stringResource(R.string.hrv_done_summary, dateTime().format(Instant.ofEpochMilli(r.epochMs).atZone(ZoneId.of(r.zoneId))), f(s.durationS / 60, 1), stringResource(s.signalRes).lowercase()),
                            style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.hrv_breathing_value, breath?.label()?.text() ?: stringResource(R.string.hrv_not_determinable)), style = MaterialTheme.typography.bodyMedium)
                        if (r.type == HrvType.SPOT) Text(stringResource(R.string.hrv_spot_not_counted), style = MaterialTheme.typography.bodySmall)
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Kpi(f(s.lnRmssd, 2), "lnRMSSD", null, Modifier.weight(1f))
                        Kpi(f(s.rmssd, 0), "RMSSD", "ms", Modifier.weight(1f))
                        Kpi(f(s.meanHr, 0), stringResource(R.string.hrv_heart_rate), "bpm", Modifier.weight(1f))
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Kpi(f(s.sdnn, 0), "SDNN", "ms", Modifier.weight(1f))
                        Kpi(f(s.artifactPct, 1), stringResource(R.string.hrv_artifacts), "%", Modifier.weight(1f))
                        Kpi("${s.usedBeats}", stringResource(R.string.hrv_beats), null, Modifier.weight(1f))
                    }
                    HrvFrequencyCard(s)
                    SectionCard(stringResource(R.string.hrv_trace_title)) {
                        HrvLegend(down = stringResource(R.string.hrv_slower), up = stringResource(R.string.hrv_faster), bad = stringResource(R.string.hrv_skipped))
                        HrvHrCurve(p.trace, keep, fromS = 0.0, toS = p.trace.sum() / 1000.0, shadeUntilS = r.discardedS.toDouble())
                        Text(stringResource(R.string.hrv_shade_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    SectionCard(stringResource(R.string.hrv_poincare_title)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            HrvPoincare(p.trace, keep, skip + 1, p.trace.size, Modifier.weight(1f))
                            Text(stringResource(R.string.hrv_poincare_hint),
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        }
                    }
                    if (s.repeatAdvised) Text(stringResource(R.string.hrv_repeat_advised), color = MaterialTheme.colorScheme.error)
                    p.note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    if (pendingHc != null) Button({ hcPerm.launch(setOf(HrvStore.WRITE_PERMISSION)) }) { Text(stringResource(R.string.hrv_allow_hc)) }
                    Button({ phase = Phase.Idle }) { Text(stringResource(R.string.hrv_done)) }
                }
                is Phase.Failed -> {
                    Text(p.text, color = MaterialTheme.colorScheme.error)
                    Button({ phase = Phase.Idle }) { Text(stringResource(R.string.hrv_back)) }
                }
            }
        }
    }
}

@Composable
private fun HrvTrendSection() {
    val rs = HrvStore.records
    val m = remember(rs) { HrvSeries.morning(rs) }; val sp = remember(rs) { HrvSeries.spots(rs) }
    if (m.isEmpty() && sp.isEmpty()) return
    val today = java.time.LocalDate.now()
    val start = today.minusDays(59L)
    val hasRolling = remember(m, today) { HrvSeries.rolling(m, 7, minN = 3).count { !it.day.isBefore(start) } >= 2 }
    val cs = MaterialTheme.colorScheme
    Text(stringResource(R.string.hrv_trend_title), style = MaterialTheme.typography.titleSmall)
    HrvTrendChart(m, sp, today)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.hrv_legend_morning), style = MaterialTheme.typography.labelSmall, color = cs.primary)
        if (hasRolling) {
            Text(stringResource(R.string.hrv_legend_rolling), style = MaterialTheme.typography.labelSmall, color = cs.tertiary)
        } else {
            Text(stringResource(R.string.hrv_legend_rolling_missing), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
        }
        if (sp.isNotEmpty()) Text(stringResource(R.string.hrv_legend_spot), style = MaterialTheme.typography.labelSmall, color = cs.outline)
    }
}

@Composable
private fun HrvHistory() {
    val rs = HrvStore.records.takeLast(14).reversed()
    if (rs.isEmpty()) return
    Text(stringResource(R.string.hrv_recent_title), style = MaterialTheme.typography.titleSmall)
    for (r in rs) Text("${dateTime().format(Instant.ofEpochMilli(r.epochMs).atZone(ZoneId.of(r.zoneId)))} ${if (r.type == HrvType.SPOT) stringResource(R.string.hrv_spot) else stringResource(R.string.hrv_morning)}  RMSSD ${f(r.s.rmssd, 0)} ms · lnRMSSD ${f(r.s.lnRmssd, 2)} · SDNN ${f(r.s.sdnn, 0)} ms",
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun SectionCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** Tile like the Körper cards: large value, label below. */
@Composable
private fun Kpi(value: String, label: String, unit: String?, modifier: Modifier = Modifier, dim: Boolean = false, compact: Boolean = false) {
    Card(modifier) {
        Column(Modifier.padding(if (compact) 10.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(value, style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall, color = if (dim) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                if (unit != null) Text(" $unit", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(bottom = 3.dp))
            }
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HrvLegend(down: String, up: String, bad: String? = null) {
    val cs = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((c, t) in listOf(cs.primary to up, cs.tertiary to down)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(width = 18.dp, height = 10.dp).background(c.copy(alpha = 0.5f), RoundedCornerShape(3.dp)))
                Text(" $t", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (bad != null) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).border(2.dp, cs.error, CircleShape))
            Text(" $bad", style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** LF/HF only in the view and the CSV (not to Health Connect, no trend signal). Below ~250 s, LF and LF/HF are only approximate. */
@Composable
private fun HrvFrequencyCard(s: HrvStats) {
    SectionCard(stringResource(R.string.hrv_freq_title)) {
        val lf = s.lf; val hf = s.hf
        if (lf == null || hf == null) { Text(stringResource(R.string.hrv_freq_too_short), style = MaterialTheme.typography.bodySmall); return@SectionCard }
        val approx = s.durationS < HrvFreq.RELIABLE_LF_SPAN_S
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Kpi(if (approx) stringResource(R.string.hrv_approx_value, f(lf, 0)) else f(lf, 0), stringResource(R.string.hrv_lf_band), "ms²", Modifier.weight(1f), dim = approx)
            Kpi(f(hf, 0), stringResource(R.string.hrv_hf_band), "ms²", Modifier.weight(1f))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Kpi(if (hf > 0) f(Math.log(hf), 2) else "–", "ln HF", null, Modifier.weight(1f))
            Kpi(s.lfHfRatio?.let { if (approx) stringResource(R.string.hrv_approx_value, f(it, 1)) else f(it, 1) } ?: "–", stringResource(R.string.hrv_lf_hf_extra), null, Modifier.weight(1f), dim = approx)
        }
        if (approx) Text(stringResource(R.string.hrv_lf_approx_hint, f(s.durationS, 0), HrvCore.DEFAULT_TOTAL_S / 60), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.hrv_lf_hf_caveat), style = MaterialTheme.typography.bodySmall)
        SourcesLink()
    }
}
