package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SecondaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Raw data of the sources; filled step by step (body cache, lab, therapies). */
internal data class TrendSources(
    val body: BodyData? = null, val bodyNote: String? = null,
    val calpro: List<LabSample> = emptyList(), val crp: List<LabSample> = emptyList(),
    val others: List<FlagLab> = emptyList(), val therapies: List<Therapy> = emptyList(), val labNote: String? = null,
) {
    val bodyAll: BodyData? get() = body
}

/** Process-wide: last read lab series (set by the lab tab), so that Trends does not re-read them from Health Connect. */
internal object LabCache {
    @Volatile var data: LabData? = null
}

private object TrendsCache {
    @Volatile var src: TrendSources? = null
    @Volatile var model: TrendModel? = null
}

/** Settings of the tab: thresholds for anomalies, order/visibility of the tracks. */
internal object TrendsPrefs {
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("trends", Context.MODE_PRIVATE)
    fun config(c: Context): SignalConfig {
        val p = sp(c); val d = SignalConfig()
        fun f(k: String, def: Double) = p.getFloat(k, def.toFloat()).toDouble()
        fun i(k: String, def: Int) = p.getInt(k, def)
        // z thresholds: new keys (1.5/0.75), so that old default values 1.0/0.5 do not stick
        return d.copy(calproHigh = f("calpro_high", d.calproHigh), calproStrong = f("calpro_strong", d.calproStrong),
            zOn = f("z_on2", d.zOn),
            crpFactor = f("crp_factor", d.crpFactor), crpMin = f("crp_min", d.crpMin), crpPrevDays = i("crp_prev", d.crpPrevDays),
            labDays = i("lab_days", d.labDays), bloodDays = i("blood_days", d.bloodDays),
            symptomIntensity = i("sym_int", d.symptomIntensity), symptomMinDays = i("sym_days", d.symptomMinDays))
    }
    fun save(c: Context, s: SignalConfig) {
        sp(c).edit().putFloat("calpro_high", s.calproHigh.toFloat()).putFloat("calpro_strong", s.calproStrong.toFloat())
            .putFloat("z_on2", s.zOn.toFloat())
            .putFloat("crp_factor", s.crpFactor.toFloat()).putFloat("crp_min", s.crpMin.toFloat()).putInt("crp_prev", s.crpPrevDays)
            .putInt("lab_days", s.labDays).putInt("blood_days", s.bloodDays)
            .putInt("sym_int", s.symptomIntensity).putInt("sym_days", s.symptomMinDays).apply()
    }
    fun order(c: Context): List<String> = sp(c).getString("order", "").orEmpty().split(',').filter { it.isNotBlank() }
    fun hidden(c: Context): Set<String> = sp(c).getString("hidden", null)?.split(',')?.filter { it.isNotBlank() }?.toSet() .orEmpty()
    fun custom(c: Context): List<CustomDef> = decodeCustom(sp(c).getString("custom", "").orEmpty())
    fun saveCustom(c: Context, l: List<CustomDef>) { sp(c).edit().putString("custom", encodeCustom(l)).apply() }
    fun saveTracks(c: Context, order: List<String>, hidden: Set<String>) {
        sp(c).edit().putString("order", order.joinToString(",")).putString("hidden", hidden.joinToString(",")).apply()
    }
}

private fun withLabs(s: TrendSources, d: LabData): TrendSources {
    fun flag(spec: LabSpec, wantHigh: Boolean): FlagLab? =
        pickLab(d.series, LabSpec(spec.label, spec.loincs, spec.nameStarts, spec.excludes, null))?.let { (ser, smp) -> FlagLab(spec.label, ser.unit, wantHigh, smp) }
    return s.copy(
        calpro = pickLab(d.series, LabSpecs.CALPRO)?.second.orEmpty(),
        crp = pickLab(d.series, LabSpecs.CRP)?.second.orEmpty(),
        others = listOfNotNull(flag(LabSpecs.LEUKO, true), flag(LabSpecs.THROMBO, true), flag(LabSpecs.ALBUMIN, false), flag(LabSpecs.HB, false)),
        therapies = d.therapies, labNote = null,
    )
}

/** Text of a resource id, or [raw] if there is none (0). */
internal fun Context.resOr(res: Int, raw: String): String = if (res != 0) getString(res) else raw

@Composable
private fun resOr(res: Int, raw: String): String = if (res != 0) stringResource(res) else raw

enum class InsightPage(@StringRes val label: Int, val swipeEnabled: Boolean) {
    UEBERSICHT(R.string.trends_page_overview, true),
    VERLAUF(R.string.trends_page_timeline, true),
    WOCHEN(R.string.trends_page_weeks, true),
    LABOR_MATRIX(R.string.trends_page_lab_matrix, true),
    LANGZEIT_EISEN(R.string.trends_page_longterm_iron, true),
}

@Composable
fun TrendsTab(onSettings: () -> Unit) =
    InsightsTab(
        data = LabCache.data,
        analysis = null,
        packages = Presets.DEFAULT,
        onSettings = onSettings,
    )

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InsightsTab(
    data: LabData?,
    analysis: Stats.Analysis?,
    packages: List<Preset>,
    page: Int = 0,
    onPageChange: (Int) -> Unit = {},
    onOpen: (LabSeries) -> Unit = {},
    onMulti: (String, List<String>) -> Unit = { _, _ -> },
    onCorrelations: () -> Unit = {},
    onSettings: () -> Unit,
    labNotice: (@Composable () -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val store = remember { StoolStore(ctx) }
    val prefs = remember { UserPrefs(ctx) }
    var src by remember { mutableStateOf(TrendsCache.src) }
    var model by remember { mutableStateOf(TrendsCache.model) }
    var busy by remember { mutableStateOf(false) }
    var cfg by remember { mutableStateOf(TrendsPrefs.config(ctx)) }
    var customs by remember { mutableStateOf(TrendsPrefs.custom(ctx)) }
    fun update(f: (TrendSources) -> TrendSources) { val n = f(src ?: TrendSources()); src = n; TrendsCache.src = n }

    LaunchedEffect(data) {
        if (data != null) {
            if (labNotice == null) LabCache.data = data
            update { withLabs(it, data) }
        }
    }

    LaunchedEffect(Unit) {
        busy = true
        val app = ctx.applicationContext
        HrvStore.load(app)
        kotlinx.coroutines.coroutineScope {
            // Lab: preferably passed in by the lab tab; otherwise from LabCache or Health Connect
            launch {
                val have = data ?: LabCache.data
                if (have != null) { if (labNotice == null) LabCache.data = have; update { withLabs(it, have) }; return@launch }
                runCatching {
                    val repo = HealthRepo(app)
                    if (repo.status() != HealthRepo.Status.OK || HealthRepo.LAB !in repo.granted()) {
                        update { it.copy(labNote = ctx.getString(R.string.trends_note_lab_no_access)) }
                    } else {
                        val d = repo.load(); LabCache.data = d; update { withLabs(it, d) }
                    }
                }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    update { s -> s.copy(labNote = ctx.getString(R.string.trends_note_lab_read_failed)) }
                }
            }
            // Body: via the body tab's cache (stored state first, then incrementally)
            launch {
                val repo = BodyRepo(app)
                runCatching {
                    when (val g = repo.gate()) {
                        is BodyGate.Unavailable -> update { it.copy(body = null, bodyNote = ctx.getString(R.string.trends_note_body_reason, g.reason.resolve(ctx))) }
                        BodyGate.NeedPermission -> update { it.copy(body = null, bodyNote = ctx.getString(R.string.trends_note_body_no_permission)) }
                        is BodyGate.Ok -> BodyCache.refresh(app, repo, g.granted) { r -> update { it.copy(body = r.data, bodyNote = null) } }
                    }
                }.onFailure {
                    if (it is kotlinx.coroutines.CancellationException) throw it
                    update { s -> s.copy(bodyNote = ctx.getString(R.string.trends_note_body_read_failed)) }
                }
            }
        }
        busy = false
    }

    val stools = store.stools
    val symptoms = store.symptoms
    val markEntries = DayMark.LIST.entries(ctx)
    val fatigue = Fatigue.LIST.entries(ctx)
    val marks = remember(markEntries, stools, symptoms, fatigue) { DayMarks.of(markEntries, stools, symptoms, fatigue) }
    val threshold = prefs.bristolThreshold
    val hrv = HrvStore.records
    val flares = remember { FlareStore(ctx) }.periods()
    val today by rememberToday()
    LaunchedEffect(src, stools, symptoms, fatigue, marks, threshold, hrv, cfg, flares, today, customs) {
        val labOf = { key: String -> (data ?: LabCache.data)?.series?.firstOrNull { it.key == key }?.let { it.unit to labSamplesOf(it) } }
        val s = src ?: run { if (model == null) model = withContext(Dispatchers.Default) {
            buildModel(null, stools, symptoms, threshold, emptyList(), emptyList(), emptyList(), hrv, emptyList(), today, cfg, flares, customs, labOf, marks, fatigue) }; return@LaunchedEffect }
        val weightOn = BodyRepo.weightOn(ctx)
        val m = withContext(Dispatchers.Default) {
            buildModel(if (weightOn) s.bodyAll else s.bodyAll?.copy(weight = emptyList()), stools, symptoms, threshold, s.calpro, s.crp, s.others, hrv, s.therapies, today, cfg, flares, customs, labOf, marks, fatigue)
        }
        model = m; TrendsCache.model = m
    }
    Scaffold(
        topBar = { RootTopBar(stringResource(R.string.trends_title), onSettings) },
    ) { pad ->
        Box(Modifier.fillMaxSize().padding(pad)) {
            val m = model
            if (m == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else InsightsContent(
                model = m,
                data = data ?: LabCache.data,
                labNotice = labNotice,
                analysis = analysis,
                packages = packages,
                onCorrelations = onCorrelations,
                initialPage = page,
                onPageChange = onPageChange,
                onOpen = onOpen,
                onMulti = onMulti,
                stools = stools, symptoms = symptoms, marks = marks,
                cfg = cfg,
                onCfg = { cfg = it; TrendsPrefs.save(ctx, it) },
                customs = customs,
                body = src?.bodyAll,
                onCustoms = { customs = it; TrendsPrefs.saveCustom(ctx, it) },
                notes = listOfNotNull(src?.bodyNote, src?.labNote),
                loading = busy,
            )
        }
    }
}

@Composable
private fun InsightsContent(
    model: TrendModel,
    data: LabData?,
    labNotice: (@Composable () -> Unit)?,
    analysis: Stats.Analysis?,
    packages: List<Preset>,
    initialPage: Int,
    onPageChange: (Int) -> Unit,
    onOpen: (LabSeries) -> Unit,
    onMulti: (String, List<String>) -> Unit,
    onCorrelations: () -> Unit,
    stools: List<StoolEntry>, symptoms: List<SymptomEntry>, marks: DayMarks,
    cfg: SignalConfig,
    onCfg: (SignalConfig) -> Unit,
    customs: List<CustomDef>,
    body: BodyData?,
    onCustoms: (List<CustomDef>) -> Unit,
    notes: List<String>,
    loading: Boolean,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val pages = InsightPage.entries
    val pagerState = rememberPagerState(
        initialPage = initialPage.coerceIn(pages.indices),
        pageCount = { pages.size },
    )
    LaunchedEffect(pagerState.currentPage) {
        onPageChange(pagerState.currentPage)
    }

    var viewportTop by remember { mutableStateOf(0f) }
    val coords = remember { HashMap<String, LayoutCoordinates>() }
    val ui = remember { ctx.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    var zMode by rememberSaveable { mutableStateOf(false) }
    val latest = model.today.toEpochDay() + 1.0
    var endDay by rememberSaveable { mutableStateOf(latest) }
    var span by rememberSaveable { mutableStateOf(ui.getFloat("trends_span", 92f).toDouble().coerceIn(14.0, 1500.0)) }
    LaunchedEffect(span) {
        kotlinx.coroutines.delay(400)   // while zooming, do not write on every gesture
        ui.edit().remove("trends_view").remove("trends_z").putFloat("trends_span", span.toFloat()).apply()
    }
    var focus by remember { mutableStateOf<String?>(null) }
    var sel by remember { mutableStateOf<Pair<TrendMetric, LocalDate>?>(null) }
    var dialog by rememberSaveable { mutableStateOf(0) }   // 1 = tracks, 2 = thresholds, 3 = +track
    var order by remember { mutableStateOf(TrendsPrefs.order(ctx)) }
    var hidden by remember { mutableStateOf(TrendsPrefs.hidden(ctx)) }
    val avail = remember(model) { model.specs.keys.toList() }
    val tracks = remember(model, order, hidden) { orderTracks(order, hidden, avail) }
    val win = ViewWindow(endDay, span)
    val verlaufListState = rememberLazyListState()

    fun jump(m: String?) {
        if (m == null) return
        focus = m
        scope.launch {
            if (pagerState.currentPage != InsightPage.VERLAUF.ordinal) {
                pagerState.animateScrollToPage(InsightPage.VERLAUF.ordinal)
            }
            kotlinx.coroutines.delay(140)
            val c = coords[m]?.takeIf { it.isAttached } ?: return@launch
            verlaufListState.animateScrollBy(c.positionInRoot().y - viewportTop - 8f)
        }
    }

    Column(Modifier.fillMaxSize()) {
        SecondaryScrollableTabRow(
            selectedTabIndex = pagerState.currentPage,
            edgePadding = 8.dp,
        ) {
            pages.forEachIndexed { idx, p ->
                Tab(
                    selected = pagerState.currentPage == idx,
                    onClick = { scope.launch { pagerState.animateScrollToPage(idx) } },
                    text = { Text(stringResource(p.label), maxLines = 1) },
                )
            }
        }
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = pages[pagerState.currentPage].swipeEnabled,
            modifier = Modifier.fillMaxWidth().weight(1f),
        ) { pageIdx ->
            when (pages[pageIdx]) {
                InsightPage.UEBERSICHT -> {
                    LazyColumn(
                        Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item { SignalsCard(model.signals, onJump = { jump(it) }) }
                        // Has its place from the start, so that the cards below do not move down when the lab values arrive
                        if (labNotice == null && (data != null || loading)) {
                            item { LabAlertsCard(data, analysis, onOpen = onOpen) }
                        }
                        item { ChangePatternsCard(model.changes, model.today, onJump = { jump(it) }) }
                        if (model.metrics.isEmpty()) {
                            item { Text(stringResource(R.string.trends_empty_overview)) }
                        } else {
                            item { GoalCard(stools, symptoms, marks, model.today) }
                            item { StatusCard(model, cfg.calproHigh) }
                        }
                        item {
                            Column {
                                for (note in notes) Text(note, style = MaterialTheme.typography.bodySmall)
                                TextButton({ dialog = 2 }) { Text(stringResource(R.string.trends_thresholds_title)) }
                                if (loading) Text(stringResource(R.string.trends_loading_more), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                InsightPage.VERLAUF -> {
                    if (model.metrics.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.trends_empty_timeline))
                        }
                    } else {
                        LazyColumn(
                            Modifier.fillMaxSize().onGloballyPositioned { viewportTop = it.positionInRoot().y },
                            state = verlaufListState,
                            contentPadding = PaddingValues(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            item {
                                Column {
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                                        FilterChip(!zMode, { zMode = false }, label = { Text(stringResource(R.string.trends_chip_units)) })
                                        FilterChip(zMode, { zMode = true }, label = { Text(stringResource(R.string.trends_chip_deviation)) })
                                        TextButton({ dialog = 1 }) { Text(stringResource(R.string.trends_tracks)) }
                                        TextButton({ dialog = 3 }) { Text(stringResource(R.string.trends_add_track_button)) }
                                    }
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        for ((l, d) in listOf(stringResource(R.string.trends_range_1m) to 31.0, stringResource(R.string.trends_range_3m) to 92.0, stringResource(R.string.trends_range_6m) to 183.0, stringResource(R.string.trends_range_1y) to 366.0, stringResource(R.string.trends_range_3y) to 1096.0, stringResource(R.string.trends_range_all) to 1500.0)) {
                                            FilterChip(kotlin.math.abs(span - d) < 1.0, { span = d; endDay = latest }, label = { Text(l) }, modifier = Modifier.padding(end = 8.dp))
                                        }
                                    }
                                    // The time axis is below the last track, often outside the screen
                                    Text(DATE_LONG.format(maxOf(win.from, model.earliest ?: win.from)) + " – " + DATE_LONG.format(minOf(win.to, model.today)),
                                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                            item {
                                TrackStack(
                                    model, tracks, win, zMode, focus,
                                    onTransform = { cx, px, z, w ->
                                        val (e, s) = transformView(endDay, span, (cx / w).toDouble().coerceIn(0.0, 1.0), (px / w).toDouble(), z.toDouble(), latest,
                                            earliest = (model.earliest?.toEpochDay()?.toDouble() ?: Double.NEGATIVE_INFINITY) - 7.0)
                                        endDay = e; span = s
                                    },
                                    onPlaced = { m, c -> coords[m] = c },
                                )
                            }
                            item {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    val dm = LocalContext.current.dateFormatter(R.string.time_chart_day_month)
                                    val tc = therapyColors(model.therapies)
                                    val errCol = MaterialTheme.colorScheme.error
                                    val secCol = MaterialTheme.colorScheme.secondary
                                    val ongoing = stringResource(R.string.trends_legend_ongoing)
                                    val inflammationLabel = stringResource(R.string.trends_legend_inflammation)
                                    val flareLabel = stringResource(R.string.trends_legend_flare)
                                    val legend = androidx.compose.ui.text.buildAnnotatedString {
                                        fun sq(c: androidx.compose.ui.graphics.Color, label: String) {
                                            pushStyle(androidx.compose.ui.text.SpanStyle(color = c)); append("■ "); pop(); append(label)
                                        }
                                        for (t in model.therapies.sortedBy { it.start }.filter { (it.end ?: model.today).toEpochDay() >= win.fromDay && it.start.toEpochDay() <= win.endDay }) {
                                            sq(tc[t.name] ?: androidx.compose.ui.graphics.Color.Gray, "${t.name} ${t.start.format(dm)}–${t.end?.format(dm) ?: ongoing}"); append("\n")
                                        }
                                        sq(errCol, "$inflammationLabel    "); sq(secCol, flareLabel)
                                    }
                                    Text(legend, style = MaterialTheme.typography.bodySmall)
                                    MarksLegend(m = LocalChartMarks.current?.reportsOnly())
                                    Text(
                                        stringResource(R.string.trends_timeline_help, stringResource(resolutionFor(span).labelRes)),
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                            }
                        }
                    }
                }
                InsightPage.WOCHEN -> {
                    if (model.metrics.isEmpty()) {
                        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.trends_empty_weeks))
                        }
                    } else {
                        Column(
                            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Heatmap(model, sel, cfg.zOn) { sel = it }
                            sel?.let { (m, w) -> model.weekly[m]?.get(w)?.let { c ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(stringResource(R.string.trends_week_title, stringResource(m.labelRes), w.format(LocalContext.current.dateFormatter(R.string.time_chart_day_month))), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                                        val base = if (m.isLab) Math.exp(c.median) else c.median
                                        Text(pluralStringResource(R.plurals.trends_week_value, c.nBase, fmtNum(c.value, m.decimals), resOr(m.unitRes, m.unit), fmtNum(base, m.decimals), c.nBase, signedNum(c.z, 1)))
                                        TextButton({
                                            endDay = (w.toEpochDay() + 3.5 + span / 2).coerceAtMost(latest)
                                            jump(m.name)
                                        }) { Text(stringResource(R.string.trends_show_in_timeline)) }
                                    }
                                }
                            } }
                            Text(
                                stringResource(R.string.trends_weeks_help),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                InsightPage.LABOR_MATRIX -> {
                    if (labNotice != null) {
                        labNotice()
                    } else if (data == null) {
                        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.trends_lab_loading))
                        }
                    } else {
                        TimeHeatmapContent(data, onOpen = onOpen, onMulti = onMulti, packages = packages, onCorrelations = onCorrelations)
                    }
                }
                InsightPage.LANGZEIT_EISEN -> {
                    if (labNotice != null) {
                        labNotice()
                    } else if (data == null) {
                        Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(R.string.trends_lab_loading))
                        }
                    } else {
                        LongTermAndIronContent(data, analysis, onOpen = onOpen)
                    }
                }
            }
        }
    }
    when (dialog) {
        1 -> TracksDialog(orderAll(order, avail), hidden, model.specs, onClose = { dialog = 0 }, onRemove = { id -> onCustoms(customs.filter { it.id != id }) }) { o, h ->
            order = o; hidden = h; TrendsPrefs.saveTracks(ctx, order, hidden)
        }
        3 -> AddTrackDialog(customs, body, onClose = { dialog = 0 }) { onCustoms(customs + it); dialog = 0 }
        2 -> ConfigDialog(cfg, onClose = { dialog = 0 }, onSave = { onCfg(it); dialog = 0 })
    }
}

private fun Signal.weightKind(notes: List<WeightNote>): String? = weightLoss?.let { WeightNote.of(notes, it)?.kind }

@Composable
private fun SignalsCard(all: List<Signal>, onJump: (String?) -> Unit) {
    val ctx = LocalContext.current
    val notes = WeightNote.LIST.entries(ctx)
    var error by remember { mutableStateOf<UiText?>(null) }
    // An intended weight loss is no alert, but stays visible so that the answer can be changed
    val (intended, open) = all.partition { it.weightKind(notes) == WeightNote.INTENDED }
    // Confirmed as unintended: no longer just a question
    val signals = open.map { s -> if (s.weightKind(notes) == WeightNote.UNINTENDED) Signal(s.id, s.metric, s.text, s.since, customTrack = s.customTrack, weightLoss = s.weightLoss) else s }
    @Composable fun line(s: Signal, color: Color) {
        Text((if (s.weak) "◦ " else "• ") + s.text.text(), style = MaterialTheme.typography.bodyMedium, color = color,
            modifier = Modifier.fillMaxWidth().clickable { onJump(s.trackId) }.tapHeight())
        s.weightLoss?.let { l ->
            val kind = WeightNote.of(notes, l)?.kind
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in listOf(WeightNote.INTENDED, WeightNote.UNINTENDED))
                    FilterChip(kind == k, { error = WeightNote.toggle(ctx, l, k) }, label = { Text(stringResource(WeightNote.labelRes(k))) })
            }
            error?.let { Text(it.text(), Modifier.announced(), color = MaterialTheme.colorScheme.error) }
        }
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(
        containerColor = if (signals.isEmpty()) MaterialTheme.colorScheme.surfaceVariant else MaterialTheme.colorScheme.errorContainer)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (signals.isEmpty()) {
                Text(stringResource(R.string.trends_signals_none), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
            } else {
                Text(stringResource(R.string.trends_signals_title, signals.size), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                for (s in signals.sortedWith(compareBy({ it.weak }, { !it.strong }))) {
                    line(s, if (s.weak) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onErrorContainer)
                }
                if (multipleSignals(signals)) Text(stringResource(R.string.trends_signals_multiple), style = MaterialTheme.typography.bodyMedium)
            }
            for (s in intended) line(s, if (signals.isEmpty()) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onErrorContainer)
            // Always there: “nothing notable” must not be read as an all-clear either
            FinePrint(stringResource(R.string.trends_observation_note))
            if (all.isNotEmpty()) SourcesLink()
        }
    }
}

@Composable
private fun ChangePatternsCard(changes: List<TrendChange>, today: LocalDate, onJump: (String?) -> Unit) {
    var showOlder by remember { mutableStateOf(false) }
    val recent = remember(changes, today) {
        recentTrendChanges(changes, today).sortedWith(compareByDescending<TrendChange> { it.to }.thenBy { it.pattern.ordinal })
    }
    val older = remember(changes, today) {
        changes.filterNot { isRecentTrendChange(it, today) }
            .sortedWith(compareByDescending<TrendChange> { it.to }.thenBy { it.pattern.ordinal })
    }
    val visible = if (showOlder) recent + older else recent
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (recent.isEmpty()) stringResource(R.string.trends_changes_title) else stringResource(R.string.trends_changes_title_count, recent.size), Modifier.asHeading(),
                style = MaterialTheme.typography.titleSmall)
            if (visible.isEmpty()) {
                Text(stringResource(R.string.trends_changes_none), style = MaterialTheme.typography.bodyMedium)
            } else {
                for (change in visible) {
                    val delta = if (change.logScale) {
                        pct(kotlin.math.exp(change.delta) - 1.0)
                    } else {
                        "${signed(change.delta)} ${resOr(change.unitRes, change.unit)}"
                    }
                    val description = when (change.pattern) {
                        ChangePattern.PERSISTENT_SHIFT ->
                            stringResource(R.string.trends_change_shift, change.from.format(DATE_SHORT), delta)
                        ChangePattern.GRADUAL ->
                            stringResource(R.string.trends_change_gradual, change.from.format(DATE_SHORT), change.to.format(DATE_SHORT), delta)
                        ChangePattern.TEMPORARY_EXCURSION ->
                            stringResource(R.string.trends_change_excursion, change.from.format(DATE_SHORT), change.to.format(DATE_SHORT), delta)
                    }
                    Text(
                        "${resOr(change.labelRes, change.label)}: $description",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.fillMaxWidth().clickable { onJump(change.trackId) }.tapHeight(),
                    )
                }
            }
            if (older.isNotEmpty()) {
                TextButton({ showOlder = !showOlder }) {
                    Text(if (showOlder) stringResource(R.string.trends_older_hide) else stringResource(R.string.trends_older_show, older.size))
                }
            }
            if (visible.isNotEmpty()) FinePrint(stringResource(R.string.trends_changes_help))
        }
    }
}

@Composable
private fun StatusCard(model: TrendModel, calproHigh: Double) {
    val weightNotes = WeightNote.LIST.entries(LocalContext.current)
    Card(Modifier.fillMaxWidth()) {
        val noticeable = stringResource(R.string.a11y_noticeable)
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.trends_status_title), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
            Text(stringResource(R.string.trends_status_help), style = MaterialTheme.typography.bodySmall)
            model.daily[TrendMetric.BLOOD]?.filterValues { it > 0 }?.keys?.maxOrNull()?.let { d ->
                val n = ChronoUnit.DAYS.between(d, model.today).toInt().coerceAtLeast(0)
                Row(Modifier.semantics(mergeDescendants = true) {}) {
                    Text(stringResource(R.string.trends_last_blood), Modifier.weight(1f), fontSize = 13.sp)
                    // Days without any entry say nothing about blood
                    val kept = (model.daily[TrendMetric.STOOLS].orEmpty().keys + model.daily[TrendMetric.SYMPTOMS].orEmpty().keys).count { it.isAfter(d) && !it.isAfter(model.today) }
                    Text(if (n == 0) stringResource(R.string.trends_date_today, d.format(DATE_SHORT)) else pluralStringResource(R.plurals.trends_days_ago, n, d.format(DATE_SHORT), n) +
                        if (kept < n) "\n" + pluralStringResource(R.plurals.trends_days_kept, kept, kept) else "", fontSize = 12.sp, textAlign = androidx.compose.ui.text.style.TextAlign.End)
                }
            }
            for (m in model.metrics.filter { !it.isLab && !it.trackOnly }) {
                val st = model.statuses.firstOrNull { it.metric == m }
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(m.labelRes), Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
                    if (st == null) Text(stringResource(R.string.trends_too_little_data), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    else {
                        val bad = model.signals.any { it.metric == m && it.weightKind(weightNotes) != WeightNote.INTENDED }
                        val arrow = if (kotlin.math.abs(st.z) < 0.3) "→" else if (st.z > 0) "↑" else "↓"
                        val value = "${fmtNum(st.recent, m.decimals)} ${resOr(m.unitRes, m.unit)}"; val change = st.deltaPct?.let { signedNum(it, 0) + " %" }
                        val said = listOfNotNull(value, if (bad) noticeable else null, stringResource(arrowWord(st.z)), change, "z ${signedNum(st.z, 1)}").joinToString(", ")
                        Text(
                            "$value  $arrow ${change.orEmpty()}  z ${signedNum(st.z, 1)}",
                            modifier = Modifier.semantics { contentDescription = said },
                            fontSize = 12.sp, color = if (bad) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    Spark(model.daily[m].orEmpty(), model.today, Modifier.width(56.dp).height(22.dp).padding(start = 6.dp))
                }
            }
            for (c in model.customRows) {
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Text(resOr(c.labelRes, c.label), Modifier.weight(1f), fontSize = 13.sp, maxLines = 1)
                    val col = if (c.signal) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                    val st = c.stat; val last = c.last
                    if (st != null) {
                        val arrow = if (kotlin.math.abs(st.z) < 0.3) "→" else if (st.z > 0) "↑" else "↓"
                        val value = "${fmtNum(st.recent, c.decimals)} ${prettyUnit(c.unit)}"
                        val said = listOfNotNull(value, if (c.signal) noticeable else null, stringResource(arrowWord(st.z)), "z ${signedNum(st.z, 1)}").joinToString(", ")
                        Text("$value  $arrow  z ${signedNum(st.z, 1)}", Modifier.semantics { contentDescription = said }, fontSize = 12.sp, color = col)
                    } else if (last != null) {
                        Text("${fmtNum(last.value, c.decimals)} ${prettyUnit(c.unit)} · ${last.date.format(LocalContext.current.dateFormatter(R.string.time_chart_date_short_year))}", fontSize = 12.sp, color = col)
                    } else Text(stringResource(R.string.trends_too_little_data), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val calproUnit = remember(model) { calproUnitAsWritten(LabCache.data?.series.orEmpty()) }
            for (l in model.labStatuses) {
                Row(Modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(l.metric.labelRes), Modifier.weight(1f), fontSize = 13.sp)
                    Text(
                        "${l.last.comparator.orEmpty()}${fmtNum(l.last.value, l.metric.decimals)} ${(if (l.metric == TrendMetric.CALPRO) calproUnit else null) ?: resOr(l.metric.unitRes, l.metric.unit)} · ${l.last.date.format(LocalContext.current.dateFormatter(R.string.time_chart_date_short_year))}" +
                            if (!l.last.high) "" else " · " + if (l.metric == TrendMetric.CALPRO) stringResource(R.string.trends_above_limit, fmtNum(calproHigh, 0)) else stringResource(R.string.trends_above_reference),
                        fontSize = 12.sp, color = if (l.last.high) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

@Composable
private fun Spark(daily: Map<LocalDate, Double>, today: LocalDate, modifier: Modifier) {
    val c = MaterialTheme.colorScheme.primary
    val pts = remember(daily, today) { daily.filter { (d, _) -> d.isAfter(today.minusDays(28)) && !d.isAfter(today) }.entries.sortedBy { it.key } }
    Canvas(modifier) {
        if (pts.size < 2) return@Canvas
        val lo = pts.minOf { it.value }; val hi = pts.maxOf { it.value }
        val rng = if (hi - lo < 1e-9) 1.0 else hi - lo
        val p = Path()
        pts.forEachIndexed { i, e ->
            val x = (e.key.toEpochDay() - today.minusDays(27).toEpochDay()) / 27f * size.width
            val y = size.height - ((e.value - lo) / rng).toFloat() * size.height
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        drawPath(p, c, style = Stroke(2f))
    }
}

@Composable
private fun TracksDialog(
    all: List<String>, hidden: Set<String>, specs: Map<String, TrackSpec>, onClose: () -> Unit, onRemove: (String) -> Unit,
    onChange: (List<String>, Set<String>) -> Unit,
) {
    var list by remember { mutableStateOf(all) }
    var hid by remember { mutableStateOf(hidden) }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.trends_done)) } },
        title = { Text(stringResource(R.string.trends_tracks)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                list.forEachIndexed { i, id ->
                    val sp = specs[id]
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CheckRow(id !in hid, if (sp != null) resOr(sp.labelRes, sp.label) else id, Modifier.weight(1f)) { on -> hid = if (on) hid - id else hid + id; onChange(list, hid) }
                        val remove = stringResource(R.string.a11y_remove)
                        val up = stringResource(R.string.a11y_move_up)
                        val down = stringResource(R.string.a11y_move_down)
                        if (sp?.custom == true) TextButton({ list = list.filter { it != id }; onRemove(id) }, Modifier.semantics { contentDescription = remove }) { Text("✕") }
                        TextButton({ list = moveItem(list, i, -1); onChange(list, hid) }, Modifier.semantics { contentDescription = up }, enabled = i > 0) { Text("↑") }
                        TextButton({ list = moveItem(list, i, +1); onChange(list, hid) }, Modifier.semantics { contentDescription = down }, enabled = i < list.size - 1) { Text("↓") }
                    }
                }
            }
        },
    )
}

@Composable
private fun AddTrackDialog(existing: List<CustomDef>, body: BodyData?, onClose: () -> Unit, onAdd: (CustomDef) -> Unit) {
    var tab by remember { mutableStateOf(0) }
    var query by remember { mutableStateOf("") }
    var dir by remember { mutableStateOf(0) }
    var log by remember { mutableStateOf(false) }
    val have = existing.map { it.id }.toSet()
    val labs = remember(query) {
        val q = query.trim().lowercase(Locale.GERMAN)
        (LabCache.data?.series.orEmpty()).filter { it.numeric && (q.isEmpty() || ParamNames.matches(it.name, q) || it.loinc?.contains(q) == true) }
            .byLabel()
    }
    val fields = remember(body) { BodyFields.available(body) }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.trends_close)) } },
        title = { Text(stringResource(R.string.trends_add_track_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(tab == 0, { tab = 0 }, label = { Text(stringResource(R.string.trends_chip_lab)) })
                    FilterChip(tab == 1, { tab = 1 }, label = { Text(stringResource(R.string.trends_chip_body)) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.trends_signal_label), fontSize = 13.sp)
                    FilterChip(dir == 0, { dir = 0 }, label = { Text(stringResource(R.string.trends_signal_off)) })
                    FilterChip(dir == 1, { dir = 1 }, label = { Text(stringResource(R.string.trends_signal_high)) })
                    FilterChip(dir == -1, { dir = -1 }, label = { Text(stringResource(R.string.trends_signal_low)) })
                }
                if (tab == 0) {
                    CheckRow(log, stringResource(R.string.trends_log_scale)) { log = it }
                    OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.trends_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (LabCache.data == null) Text(stringResource(R.string.trends_lab_not_loaded), style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                        items(labs, key = { it.key }) { s ->
                            val d = CustomDef("lab", s.key, s.name, s.unit, log, dir)
                            TextButton({ onAdd(d) }, enabled = d.id !in have) {
                                Text(displayName(s) + (if (s.unit.isNotBlank()) " (${s.shownUnit})" else "") + (if (d.id in have) " ✓" else ""), modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                } else {
                    if (fields.isEmpty()) Text(stringResource(R.string.trends_no_body_series), style = MaterialTheme.typography.bodySmall)
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 280.dp)) {
                        items(fields, key = { it.key }) { f ->
                            val d = CustomDef("body", f.key, f.label, f.unit, false, dir)
                            TextButton({ onAdd(d) }, enabled = d.id !in have) {
                                Text(stringResource(f.labelRes) + " (${f.unit})" + (if (d.id in have) " ✓" else ""), modifier = Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                Text(stringResource(R.string.trends_add_track_help), style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}

@Composable
private fun ConfigDialog(cfg: SignalConfig, onClose: () -> Unit, onSave: (SignalConfig) -> Unit) {
    val d = SignalConfig()
    var v by rememberSaveable(key = "limits2") { mutableStateOf(listOf(cfg.calproHigh, cfg.calproStrong, cfg.zOn, cfg.crpFactor,
        cfg.crpMin, cfg.crpPrevDays.toDouble(), cfg.labDays.toDouble(), cfg.bloodDays.toDouble(), cfg.symptomIntensity.toDouble(),
        cfg.symptomMinDays.toDouble()).map { fmtCfg(it) }) }
    val labels = listOf(stringResource(R.string.trends_cfg_calpro_high), stringResource(R.string.trends_cfg_calpro_strong), stringResource(R.string.trends_cfg_z_on),
        stringResource(R.string.trends_cfg_crp_factor), stringResource(R.string.trends_cfg_crp_min), stringResource(R.string.trends_cfg_crp_prev_days),
        stringResource(R.string.trends_cfg_lab_days), stringResource(R.string.trends_cfg_blood_days), stringResource(R.string.trends_cfg_symptom_intensity), stringResource(R.string.trends_cfg_symptom_min_days))
    fun p(s: String, def: Double) = s.replace(',', '.').toDoubleOrNull()?.takeIf { it > 0 } ?: def
    val leave = rememberLeave(rememberChanged(v), onClose)
    PickerSwap { AlertDialog(
        onDismissRequest = leave,
        title = { Text(stringResource(R.string.trends_thresholds_title)) },
        text = {
            LeaveColumn(leave, 6.dp) {
                labels.forEachIndexed { i, l ->
                    OutlinedTextField(v[i], { t -> v = v.toMutableList().also { it[i] = t } }, label = { Text(l) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                }
                Text(stringResource(R.string.trends_cfg_help), style = MaterialTheme.typography.bodySmall)
                SourcesLink()
            }
        },
        confirmButton = {
            TextButton({
                val x = v.mapIndexed { i, t -> p(t, listOf(d.calproHigh, d.calproStrong, d.zOn, d.crpFactor, d.crpMin,
                    d.crpPrevDays.toDouble(), d.labDays.toDouble(), d.bloodDays.toDouble(), d.symptomIntensity.toDouble(), d.symptomMinDays.toDouble())[i]) }
                onSave(SignalConfig(x[0], x[1], x[2], x[3], x[4], x[5].toInt(), x[6].toInt(),
                    x[7].toInt(), x[8].toInt().coerceIn(1, 3), x[9].toInt().coerceIn(1, 7)))
            }) { Text(stringResource(R.string.trends_save)) }
        },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.trends_cancel)) } },
    ) }
}

private fun fmtCfg(x: Double): String = if (x == Math.floor(x)) x.toLong().toString() else shownNumber(x.toString())
