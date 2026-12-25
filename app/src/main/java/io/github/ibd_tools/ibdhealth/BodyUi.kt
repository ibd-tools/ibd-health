package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import io.github.ibd_tools.ibdhealth.R
import kotlinx.coroutines.launch
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

private fun fmt(v: Double, decimals: Int): String = String.format(Locale.getDefault(), "%.${decimals}f", v)

private fun unitSuffix(c: BodyCard) = if (c.unit.isEmpty()) "" else " ${c.unit}"

/** Section of a tile for the section bar. */
private fun bodySection(id: String) = when (id) {
    "steps", "dist", "kcal" -> R.string.body_section_activity
    "sleep" -> R.string.body_section_sleep
    "weight" -> R.string.body_section_size
    else -> R.string.body_section_heart
}

@Composable
fun BodyCards(s: BodyState.Ready, onOpen: (String) -> Unit, onHrv: () -> Unit, onPermission: () -> Unit) {
    val granted = remember(s.missing) { BodyRepo.REQUEST - s.missing }
    val cards = remember(s.data) { buildCards(s.data) }
    val showEnergy = s.data.hrMean.isNotEmpty() || s.data.sleep.isNotEmpty()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val measureTitle = stringResource(R.string.body_section_measure)
    val energyTitle = stringResource(R.string.body_section_energy)
    val groups = remember(cards) { listOf(R.string.body_section_heart, R.string.body_section_activity, R.string.body_section_sleep, R.string.body_section_size).map { r -> ctx.getString(r) to cards.filter { bodySection(it.id) == r } }.filter { it.second.isNotEmpty() } }
    // List indices of the headings, in the same order as the items below
    val (titles, starts) = remember(groups, showEnergy) {
        val t = ArrayList<String>(); val m = HashMap<String, Int>(); var n = 0
        t += measureTitle; m[measureTitle] = n; n += 2
        if (showEnergy) { t += energyTitle; m[energyTitle] = n; n += 2 }
        for ((g, l) in groups) { t += g; m[g] = n; n += 1 + l.size }
        t to m
    }
    val listState = rememberLazyListState()
    Column(Modifier.fillMaxWidth()) {
        if (titles.size > 1) SectionNavBar(titles, starts, listState)
        LazyColumn(
            Modifier.fillMaxWidth(),
            state = listState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "h-messen") { BodySectionHeader(measureTitle) }
            item(key = "hrv-messung") { HrvMeasureCard(onHrv) }
            if (showEnergy) {
                item(key = "h-energy") { BodySectionHeader(energyTitle) }
                item(key = "energy") { BodyEnergyCard(s.data, granted) { onOpen("energy") } }
            }
            for ((g, l) in groups) {
                item(key = "h-$g") { BodySectionHeader(g) }
                items(l, key = { it.id }) { c -> BodyCardItem(c) { onOpen(c.id) } }
            }
            if (cards.isEmpty()) item {
                Text(stringResource(R.string.body_no_data))
            }
            if (s.data.hrv.isNotEmpty() && s.data.hrvNight.isEmpty()) item(key = "hrvn-hint") { HrvNightHint() }
            if (s.missing.isNotEmpty()) item { MissingPermissionHint(onPermission) }
            if (s.refreshing) item(key = "loading") { Text(stringResource(R.string.body_loading_more), style = MaterialTheme.typography.labelSmall) }
            s.problem?.let { item(key = "problem") { Text(it.text(), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
        }
    }
}

@Composable
private fun BodySectionHeader(t: String) {
    Text(t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp))
}

@Composable
private fun BodyCardItem(c: BodyCard, onClick: () -> Unit) {
    val main = c.series[0]
    val last = main.days.maxByOrNull { it.date }
    val today by rememberToday()
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val ts = remember(main.days, c.excludeToday, today) {
        // Today is a partial day: for cumulative types (steps, distance, energy, HR min/max) keep it out of the weekly mean
        trendStats(if (c.excludeToday) completedDays(main.days, today) else main.days, minScale = c.minScale)
    }
    Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(stringResource(c.titleRes), style = MaterialTheme.typography.titleMedium)
                if (last != null) Text(stringResource(R.string.body_last_date, last.date.format(ctx.dateFormatter(R.string.time_chart_day_month_padded))), style = MaterialTheme.typography.bodySmall)
            }
            if (main.days.size < 2) {
                Text(stringResource(R.string.body_too_few_values), style = MaterialTheme.typography.bodyMedium)
                if (last != null) Text(fmt(last.v, c.decimals) + unitSuffix(c), style = MaterialTheme.typography.headlineSmall)
            } else {
                val shown = ts?.recentMean ?: last!!.v
                Text(fmt(shown, c.decimals) + unitSuffix(c), style = MaterialTheme.typography.headlineSmall)
                if (ts != null) {
                    Text(pluralStringResource(R.plurals.body_recent_days, ts.nRecent, ts.nRecent), style = MaterialTheme.typography.bodySmall)
                    val z = ts.sigmas
                    val p = ts.pct
                    val arrow = when {
                        z != null -> if (z >= 1) "▲" else if (z <= -1) "▼" else "→"
                        p != null -> if (p >= 5) "▲" else if (p <= -5) "▼" else "→"
                        else -> "→"
                    }
                    val parts = ArrayList<String>()
                    if (p != null) parts += String.format(Locale.getDefault(), "%+.1f %%", p)
                    if (z != null) parts += String.format(Locale.getDefault(), "%+.1f σ", z)
                    val base = stringResource(R.string.body_base, fmt(ts.baseMean, c.decimals) + (ts.baseSd?.let { " ± " + fmt(it, c.decimals) } ?: "") + unitSuffix(c))
                    Text(stringResource(R.string.body_trend_line, arrow, parts.joinToString(" · "), base, pluralStringResource(R.plurals.body_days, ts.nBase, ts.nBase)), style = MaterialTheme.typography.bodySmall)
                } else Text(stringResource(R.string.body_trend_too_few), style = MaterialTheme.typography.bodySmall)
                BodyChart(
                    lines = listOf(stringResource(main.nameRes) to main.days.sortedBy { it.date }.takeLast(Gran.DAY.span)),
                    bar = c.bar, decimals = c.decimals, compact = true, unit = c.unit, gran = Gran.DAY, band = false,
                    chartKey = c.id + "-card", modifier = Modifier.fillMaxWidth().height(96.dp),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BodyDetail(c: BodyCard, onBack: () -> Unit) {
    val uiPrefs = androidx.compose.ui.platform.LocalContext.current.let { remember(it) { it.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) } }
    // The selected resolution (day/week/month) persists across app restarts, shared by all tiles
    var gran by rememberSaveable { mutableStateOf(Gran.values().firstOrNull { it.name == uiPrefs.getString("body_gran", null) } ?: Gran.DAY) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(c.titleRes)) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.body_back)) } },
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).padding(12.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (g in Gran.values()) FilterChip(selected = g == gran, onClick = { gran = g; uiPrefs.edit().putString("body_gran", g.name).apply() }, label = { Text(stringResource(g.labelRes)) })
            }
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val configuration = androidx.compose.ui.platform.LocalConfiguration.current
            val lines = remember(c, gran, configuration) { c.series.map { ctx.getString(it.nameRes) to regroup(it.days, gran, it.agg) } }
            val shown = remember(c, gran) { lines.map { it.second } }
            val sdBands = remember(c, gran) {
                if (gran == Gran.DAY && c.showDailySd) dailySdBands(c.series[0].days, c.dailySd)
                else regroupSd(c.series[0].days, gran)
            }
            val minMaxHint = if (c.band) stringResource(R.string.body_hint_minmax) else ""
            Text(
                when (gran) {
                    Gran.DAY -> stringResource(R.string.body_hint_day) + (if (sdBands.isNotEmpty()) stringResource(R.string.body_hint_day_band) else "") + minMaxHint + stringResource(R.string.body_hint_day_gestures)
                    Gran.WEEK -> stringResource(R.string.body_hint_week) + (if (c.band) stringResource(R.string.body_hint_minmax_inline) else "") + stringResource(R.string.body_hint_points)
                    Gran.MONTH -> stringResource(R.string.body_hint_month) + (if (c.band) stringResource(R.string.body_hint_minmax_inline) else "") + stringResource(R.string.body_hint_points)
                } + if (gran != Gran.DAY && c.noteRes != 0) " ${stringResource(c.noteRes)}." else "",
                style = MaterialTheme.typography.bodySmall,
            )
            BodyChart(lines, c.bar, c.decimals, compact = false, unit = c.unit, gran = gran, band = c.band,
                chartKey = c.id + gran.name, modifier = Modifier.fillMaxWidth().height(280.dp),
                daily = if (gran != Gran.DAY) c.series[0].days else emptyList(),
                sd = sdBands)
            if (lines.size > 1) Legend(lines.map { it.first })
            MarksLegend()
            for ((i, s) in c.series.withIndex()) {
                val sum = summarize(shown[i]) ?: continue
                val spread = if (i == 0 && sdBands.isNotEmpty()) {
                    val medSd = fmt(sdBands.map { it.sd }.sorted()[sdBands.size / 2], c.decimals)
                    val spreadRes = when (gran) { Gran.DAY -> R.string.body_spread_day; Gran.WEEK -> R.string.body_spread_week; Gran.MONTH -> R.string.body_spread_month }
                    stringResource(spreadRes, medSd)
                } else ""
                val countRes = if (gran == Gran.DAY) R.plurals.body_days else if (gran == Gran.WEEK) R.plurals.body_weeks else R.plurals.body_months
                Text(
                    stringResource(R.string.body_summary, stringResource(s.nameRes), fmt(sum.mean, c.decimals), spread, fmt(sum.min, c.decimals), fmt(sum.max, c.decimals), unitSuffix(c), pluralStringResource(countRes, sum.n, sum.n)),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Text(stringResource(R.string.body_missing_days), style = MaterialTheme.typography.bodySmall)
        }
    }
}

private val PALETTE = listOf(Color(0xFF1E88E5), Color(0xFFEF6C00), Color(0xFF2E9E4F), Color(0xFF8E24AA))

@Composable
private fun Legend(names: List<String>) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        names.forEachIndexed { i, n -> Text("■ $n", color = PALETTE[i % PALETTE.size], style = MaterialTheme.typography.labelMedium) }
    }
}

/**
 * Line/bar chart over a date axis. Detail: drag and zoom the visible section (default per
 * resolution), tapping shows date and values. compact = fixed overview without gestures.
 */
@Composable
fun BodyChart(
    lines: List<Pair<String, List<DayVal>>>,
    bar: Boolean,
    decimals: Int,
    compact: Boolean,
    unit: String,
    gran: Gran,
    band: Boolean,
    chartKey: Any,
    modifier: Modifier = Modifier,
    /** Individual daily values as lighter points behind weekly/monthly means (empty = none). */
    daily: List<DayVal> = emptyList(),
    /** Mean ± SD per week/month as a band behind the first series (empty = none). */
    sd: List<DayBand> = emptyList(),
) {
    val all = lines.flatMap { it.second }
    if (all.size < 2 && compact) return
    if (all.isEmpty()) return
    val x0 = all.minOf { it.date.toEpochDay() }.toDouble()
    val x1 = all.maxOf { it.date.toEpochDay() }.toDouble()
    val domain = TimeWindow(x0 - 0.5, x1 + 0.5)
    val fullDays = (x1 - x0 + 1.0).coerceAtLeast(3.0)
    val defDays = if (compact) domain.span else when (gran) { Gran.DAY -> sevenValues(all.map { it.date }); Gran.WEEK -> 182.0; Gran.MONTH -> 365.0 }.coerceAtMost(fullDays)
    val initial = TimeWindow(domain.to - defDays, domain.to)

    fun toPts(p: List<DayVal>) = p.map { TimePt(it.date.toEpochDay().toDouble(), it.v) }
    val layers = ArrayList<ChartLayer>()
    if (!compact && sd.isNotEmpty()) layers += ChartLayer.Band(
        sd.map { BandPt(it.date.toEpochDay().toDouble(), it.mean - it.sd, it.mean + it.sd) }, PALETTE[0], 0.18f, BRIDGE_DAYS,
    )
    if (!compact && daily.isNotEmpty()) layers += ChartLayer.Points(toPts(daily), PALETTE[0].copy(alpha = 0.55f), 2.5.dp)
    if (bar) {
        val widthDays = when (gran) { Gran.DAY -> 0.7; Gran.WEEK -> 5.0; Gran.MONTH -> 20.0 }
        layers += ChartLayer.Bars(toPts(lines[0].second), PALETTE[0], widthDays, lines[0].first)
    } else {
        // Min/max are drawn as dashed lines; the band above always shows Ø ± SD.
        lines.forEachIndexed { i, (name, pts) ->
            val col = PALETTE[i % PALETTE.size]
            val thin = band && i > 0
            layers += ChartLayer.Line(
                toPts(pts), col, if (compact || thin) 1.5.dp else 2.dp, dashed = thin,
                gapMax = BRIDGE_DAYS, alpha = if (thin) 0.6f else 1f, label = if (lines.size > 1) name else null,
            )
            if (!compact && pts.size <= 90) layers += ChartLayer.Points(toPts(pts), col, 2.5.dp)
        }
    }
    val unitLabelColor = MaterialTheme.colorScheme.onSurface
    val yFmt: ((Double) -> String)? = if (compact) ({ v: Double -> fmt(v, decimals) }) else null

    Box(modifier) {
        TimeChart(
            modifier = Modifier.matchParentSize(),
            domain = domain,
            initialWindow = initial,
            layers = layers,
            yRange = if (bar) YRange.Auto(0.08, true) else YRange.Auto(0.08, false),
            yLabel = yFmt,
            compact = compact,
            interactive = !compact,
            minSpanDays = 3.0,
            valueFormat = { v -> fmt(v, decimals) },
            marks = if (compact) null else LocalChartMarks.current,
        )
        if (!compact && unit.isNotEmpty()) {
            Text(unit, Modifier.align(Alignment.TopStart), color = unitLabelColor, style = MaterialTheme.typography.labelSmall)
        }
    }
}

/** Days needed to show the last seven values: a week with daily values, more for rare ones such as weight, at most a quarter. */
internal fun sevenValues(dates: List<LocalDate>): Double {
    val d = dates.distinct().sorted().takeLast(7)
    return if (d.isEmpty()) 7.0 else (ChronoUnit.DAYS.between(d.first(), d.last()) + 1.0).coerceIn(7.0, 92.0)
}

/** Bridge gaps: missing days are connected across in lines/band (as before), never interpolated. */
private const val BRIDGE_DAYS = 1.0e9

@Composable
private fun HrvNightHint() {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var report by remember { mutableStateOf<String?>(null) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    Column {
        Text(stringResource(R.string.body_hrv_night_hint),
            style = MaterialTheme.typography.labelSmall)
        TextButton(onClick = {
            scope.launch { report = runCatching { BodyRepo(ctx).hrvDiagnose() }.getOrElse { ctx.getString(R.string.body_error, it.message) } }
        }) { Text(stringResource(R.string.body_diagnose)) }
    }
    report?.let {
        AlertDialog(
            onDismissRequest = { report = null },
            confirmButton = { TextButton(onClick = { report = null }) { Text(stringResource(R.string.body_close)) } },
            title = { Text(stringResource(R.string.body_hrv_diagnose)) },
            text = { Text(it, style = MaterialTheme.typography.bodySmall) },
        )
    }
}
