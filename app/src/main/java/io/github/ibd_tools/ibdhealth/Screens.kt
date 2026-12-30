@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.SliderDefaults
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import android.util.Log
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import kotlinx.coroutines.delay
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val ABNORMAL = "__auffaellig__"

/** „Zuletzt auffällig“: only values from the last `recentDays` days before the newest date, without infection serology/genetics. */
private val NOT_ALERTING = setOf("Infektionsserologie", "Genetik", "Pharmakogenetik")

internal fun recentAbnormal(data: LabData, recentDays: Long): (LabSeries) -> Boolean {
    val newest = data.series.maxOfOrNull { it.latest.date }
    return { s ->
        newest != null && s.latest.value != null && s.latest.abnormal &&
            !s.latest.date.isBefore(newest.minusDays(recentDays)) &&
            s.categories.none { it in NOT_ALERTING }
    }
}

val LocalStatsOpts = androidx.compose.runtime.staticCompositionLocalOf { Stats.Opts() }

private sealed interface Screen {
    data object List : Screen
    data class Detail(val key: String) : Screen
    data class Multi(val title: String, val keys: kotlin.collections.List<String>) : Screen
    data object Packages : Screen
    data class PackageEditor(val id: String?) : Screen
    data object Correlations : Screen
    data object Import : Screen
    data object SelfTest : Screen
    /** [backup]: opens at the section with the backup. */
    data class Settings(val backup: Boolean = false) : Screen
    data object LoincReconcile : Screen
    data object Therapies : Screen
    class Doses(val target: DoseTarget) : Screen
    data object Reminders : Screen
    data object Profile : Screen
    data object Deleted : Screen
    data object Licenses : Screen
    data object Privacy : Screen
    class Report(val id: String) : Screen
}

/** Keeps the open page when Android ends the app in the background or a new language or font size restarts it. */
private val ScreenSaver = androidx.compose.runtime.saveable.Saver<List<Screen>, ArrayList<ArrayList<String>>>(
    save = { l ->
        ArrayList(l.drop(1).map { s ->
            when (s) {
                is Screen.Detail -> arrayListOf("detail", s.key)
                is Screen.Multi -> ArrayList(listOf("multi", s.title) + s.keys)
                Screen.Import -> arrayListOf("import")
                Screen.Therapies -> arrayListOf("therapies")
                Screen.Reminders -> arrayListOf("reminders")
                Screen.Profile -> arrayListOf("profile")
                is Screen.Settings -> arrayListOf("settings", s.backup.toString())
                is Screen.PackageEditor -> ArrayList(listOf("package") + listOfNotNull(s.id))
                is Screen.Report -> arrayListOf("report", s.id)
                Screen.Packages -> arrayListOf("packages")
                Screen.Correlations -> arrayListOf("correlations")
                Screen.Deleted -> arrayListOf("deleted")
                Screen.LoincReconcile -> arrayListOf("loinc")
                Screen.SelfTest -> arrayListOf("selftest")
                Screen.Licenses -> arrayListOf("licenses")
                Screen.Privacy -> arrayListOf("privacy")
                // Its medication may not be read yet after a restart; the tab with the medications stays open
                is Screen.Doses, Screen.List -> null
            }
        }.takeWhile { it != null }.filterNotNull())
    },
    restore = { l ->
        listOf<Screen>(Screen.List) + l.map { s ->
            when (s[0]) {
                "detail" -> Screen.Detail(s[1])
                "multi" -> Screen.Multi(s[1], s.drop(2))
                "import" -> Screen.Import
                "therapies" -> Screen.Therapies
                "profile" -> Screen.Profile
                "settings" -> Screen.Settings(s[1].toBoolean())
                "package" -> Screen.PackageEditor(s.getOrNull(1))
                "report" -> Screen.Report(s[1])
                "packages" -> Screen.Packages
                "correlations" -> Screen.Correlations
                "deleted" -> Screen.Deleted
                "loinc" -> Screen.LoincReconcile
                "selftest" -> Screen.SelfTest
                "licenses" -> Screen.Licenses
                "privacy" -> Screen.Privacy
                else -> Screen.Reminders
            }
        }
    },
)

@Composable
fun App(state: UiState, reloading: Boolean, onRequestPermissions: () -> Unit, onOpenSettings: () -> Unit, onRefresh: () -> Unit,
        shared: List<android.net.Uri> = emptyList(), onSharedTaken: () -> Unit = {}) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        UpkeepOnResume()
        AutoBackupNotice()
        // Only the very first read blocks: diary, reports, settings and backup work without Health Connect
        if (state == UiState.Loading) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        else Box(Modifier.fillMaxSize()) {
            Navigator(state, onRefresh, onRequestPermissions, onOpenSettings, shared, onSharedTaken)
            if (reloading) LinearProgressIndicator(Modifier.fillMaxWidth().statusBarsPadding().align(Alignment.TopCenter))
        }
        val failed = (state as? UiState.Ready)?.reloadError
        var seen by remember(state) { mutableStateOf(false) }
        if (failed != null && !seen) AlertDialog(
            onDismissRequest = { seen = true },
            text = { Text(stringResource(R.string.screens_read_error, failed)) },
            confirmButton = { TextButton({ seen = true; onRefresh() }) { Text(stringResource(R.string.screens_retry)) } },
            dismissButton = { TextButton({ seen = true }) { Text(stringResource(R.string.screens_close)) } },
        )
    }
}

/** Shown in the lab areas while lab values cannot be read; scrolls so large fonts keep all buttons reachable. */
@Composable
private fun LabNotice(state: UiState, onRequestPermissions: () -> Unit, onOpenSettings: () -> Unit, onRefresh: () -> Unit, onTracking: () -> Unit, onBackup: () -> Unit) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        when (state) {
            UiState.NeedPermission -> {
                Text(stringResource(R.string.screens_permission_title), Modifier.asHeading(), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text(stringResource(R.string.screens_permission_text), style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(24.dp))
                Button(onRequestPermissions) { Text(stringResource(R.string.screens_permission_allow)) }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onOpenSettings) { Text(stringResource(R.string.screens_health_connect_settings)) }
                TextButton(onRefresh) { Text(stringResource(R.string.screens_reload)) }
                Text(stringResource(R.string.screens_permission_denied_hint),
                    Modifier.padding(top = 16.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            is UiState.Unavailable -> {
                Text(when (state.status) {
                    HealthRepo.Status.NOT_INSTALLED -> stringResource(R.string.screens_hc_not_installed)
                    HealthRepo.Status.UPDATE_REQUIRED -> stringResource(R.string.screens_hc_update_required)
                    HealthRepo.Status.NO_MEDICAL_RECORDS -> stringResource(R.string.screens_hc_no_medical_records)
                    HealthRepo.Status.OK -> ""
                })
                TextButton(onRefresh) { Text(stringResource(R.string.screens_retry)) }
            }
            is UiState.Error -> {
                Text(stringResource(R.string.screens_read_error, state.message), Modifier.padding(bottom = 16.dp))
                Button(onRefresh) { Text(stringResource(R.string.screens_retry)) }
            }
            UiState.Loading, is UiState.Ready -> {}
        }
        Text(stringResource(R.string.screens_lab_only_hint), Modifier.padding(top = 16.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton(onTracking, Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.screens_to_tracking)) }
        TextButton(onBackup) { Text(stringResource(R.string.screens_restore_backup)) }
    }
}

private val NO_LAB_DATA = LabData(emptyList(), emptyList(), 0)

@Composable
private fun Navigator(state: UiState, onRefresh: () -> Unit, onRequestPermissions: () -> Unit, onOpenSettings: () -> Unit,
                      shared: List<android.net.Uri>, onSharedTaken: () -> Unit) {
    val ready = state as? UiState.Ready
    val lab = ready?.data ?: NO_LAB_DATA
    val context = LocalContext.current
    val prefs = remember { UserPrefs(context) }
    val packageStore = remember { PackageStore(context) }
    // Filter out hidden series once here: affects list, packages, analysis and heatmaps
    // Medications entered in the app join those from Health Connect; LabCache feeds the Trends tab
    val ownTherapies = remember { TherapyRepo.core(context); 0 }.let { TherapyRepo.entries }
    val rawData = remember(lab, ownTherapies) {
        lab.copy(therapies = TherapyEntry.combine(lab.therapies, ownTherapies)).also { LabCache.data = it.takeIf { lab !== NO_LAB_DATA } }
    }
    // Reminders for doses stop with the medication; an unread or refused Health Connect must not look like an empty one
    val dosePlans = DoseLog.plans.entries(context)
    LaunchedEffect(lab, ownTherapies, dosePlans) {
        Reminders.medications(context, dosePlans, ownTherapies, lab.therapies.takeIf { ready?.medsGranted == true })
    }
    val hiddenKeys = prefs.hiddenKeys
    // LOINC codes assigned by the user fill in missing FHIR codes (search in the list, detail)
    val loincStore = remember { LoincAssignmentStore(context) }
    val loincAssigned = loincStore.all()
    val loincByDesign = remember { loadLoincByDesign(context) }
    val hiddenPoints = prefs.hiddenPoints
    val data = remember(rawData, hiddenKeys, hiddenPoints, loincAssigned) {
        val base = if (loincAssigned.isEmpty()) rawData else rawData.copy(series = LoincReconcile.overlay(rawData.series, loincAssigned))
        val vis = if (hiddenKeys.isEmpty()) base else base.copy(series = base.series.filter { it.key !in hiddenKeys })
        if (hiddenPoints.isEmpty()) vis else vis.copy(series = ValueEdit.filterHidden(vis.series, hiddenPoints))
    }
    val loincCounts = remember(rawData, loincAssigned) { LoincReconcile.countsRecords(rawData.series, loincAssigned, loincByDesign) }
    // Compute suggestions for open parameters in the background (once per data state; result in the singleton LoincReconcileState)
    LaunchedEffect(rawData.series, loincAssigned) {
        delay(800)   // let the UI build up first
        if (rawData.series.isNotEmpty()) LoincReconcileState.ensure(context, rawData.series, loincAssigned)
    }
    var stack by rememberSaveable(stateSaver = ScreenSaver) { mutableStateOf(listOf<Screen>(Screen.List)) }
    // Keep the list state here so it survives going back from a chart
    val listState = remember { ListUiState() }
    fun push(s: Screen) { stack = stack + s }
    fun pop() { stack = stack.dropLast(1) }
    BackHandler(enabled = stack.size > 1) { pop() }
    val byKey = remember(data) { data.series.associateBy { it.key } }
    // Overall analysis in the background (correlations over all pairs)
    val statsOpts = Stats.Opts(prefs.ignoreLabChanges, prefs.baselineMonths.toLong())
    val analysis by produceState<Stats.Analysis?>(null, data, statsOpts) {
        value = withContext(Dispatchers.Default) { Stats.analyse(data, statsOpts) }
    }

    val startCtx = androidx.compose.ui.platform.LocalContext.current
    val startTab = remember { StartTab.load(startCtx) }
    var tab by rememberSaveable { mutableStateOf(startTab) }
    LaunchedEffect(shared) { if (shared.isNotEmpty()) tab = MainTab.BERICHTE }
    // Shared files on their way to the lab import, already checked and copied
    var toImport by remember { mutableStateOf<List<android.net.Uri>>(emptyList()) }
    var insightPage by rememberSaveable { mutableStateOf(0) }
    var trackPage by rememberSaveable { mutableStateOf(0) }
    val labNotice: (@Composable () -> Unit)? =
        if (ready != null) null else ({ LabNotice(state, onRequestPermissions, onOpenSettings, onRefresh, onTracking = { tab = MainTab.STUHLGANG }) { push(Screen.Settings(backup = true)) } })
    remember(context) { FlareRepo.core(context); DocRepo.core(context) }
    val flares = FlareRepo.periods; val reports = DocRepo.entries; val today = rememberToday().value
    val marks = remember(flares, reports, today, ChartMarks.on(context)) {
        if (ChartMarks.on(context)) ChartMarks(flares, reports, today) { push(Screen.Report(it)) } else null
    }
    CompositionLocalProvider(LocalStatsOpts provides statsOpts, LocalChartMarks provides marks) {
    when (val s = stack.last()) {
        Screen.List -> TabsHost(
            tab = tab,
            onTab = { if (it != tab) { listState.reset() }; tab = it },
            home = startTab,
            onSettings = { push(Screen.Settings()) },
            reports = { DocsTab(data, onSettings = { push(Screen.Settings()) }, onReminders = { push(Screen.Reminders) }, onDeleted = { push(Screen.Deleted) },
                shared = shared, onSharedTaken = onSharedTaken,
                // Without access to Health Connect there is no lab import to choose
                onLabs = if (ready == null) null else ({ toImport = it; push(Screen.Import) })) },
            tracking = { TrackingTab(trackPage, { trackPage = it }, lab.therapies, onDoses = { push(Screen.Doses(it)) }, onSettings = { push(Screen.Settings()) }) },
            insights = {
                InsightsTab(
                    data = data,
                    analysis = analysis,
                    packages = packageStore.packages,
                    onCorrelations = { push(Screen.Correlations) },
                    page = insightPage,
                    onPageChange = { insightPage = it },
                    onOpen = { push(Screen.Detail(it.key)) },
                    onReport = { push(Screen.Report(it)) },
                    onMulti = { title, keys -> push(Screen.Multi(title, keys)) },
                    onSettings = { push(Screen.Settings()) },
                    labNotice = labNotice,
                )
            },
        ) { if (labNotice != null) Scaffold(topBar = {
            RootTopBar(stringResource(R.string.screens_title), { push(Screen.Settings()) })
        }) { pad -> Box(Modifier.padding(pad)) { labNotice() } }
        else ListScreen(
            data = data,
            ui = listState,
            medsGranted = ready?.medsGranted == true,
            onOpen = { push(Screen.Detail(it.key)) },
            onMulti = { title, keys -> push(Screen.Multi(title, keys)) },
            onPackages = { push(Screen.Packages) },
            onImport = { push(Screen.Import) },
            onSettings = { push(Screen.Settings()) },
            onBackup = { push(Screen.Settings(backup = true)) },
            onDeleted = { push(Screen.Deleted) },
            allSeries = rawData.series,
            onHide = { prefs.hide(it) },
            recentDays = prefs.recentDays.toLong(),
            onRefresh = onRefresh,
            onRequestPermissions = onRequestPermissions,
        ) }
        is Screen.Detail -> byKey[s.key]?.let { DetailScreen(it, data.therapies, ::pop, onHide = { prefs.hide(listOf(it.key)) }, allSeries = rawData.series, onRefresh = onRefresh,
            onHidePoint = { k -> prefs.hidePoint(k) }) }
            ?: LaunchedEffect(s) { pop() }
        is Screen.Multi -> MultiScreen(s.title, s.keys.mapNotNull { byKey[it] }, data.therapies,
            onOpen = { push(Screen.Detail(it.key)) }, onBack = ::pop, allSeries = rawData.series, onRefresh = onRefresh)
        Screen.Correlations -> CorrelationsScreen(data, analysis, minN = prefs.heatmapMinN, onMulti = { title, keys -> push(Screen.Multi(title, keys)) }, onBack = ::pop, packages = packageStore.packages)
        Screen.Import -> ImportScreen(data, onRefresh = onRefresh, onBack = ::pop, onSelfTest = { push(Screen.SelfTest) }, given = toImport, onGivenTaken = { toImport = emptyList() })
        Screen.SelfTest -> SelfTestScreen(data, onBack = ::pop)
        is Screen.Settings -> SettingsScreen(prefs, rawData.series, onBack = ::pop, atBackup = s.backup,
            loincCounts = loincCounts, onLoinc = { push(Screen.LoincReconcile) },
            loincProgress = LoincReconcileState.progressText()?.text(),
            onBackfillPlan = {
                val w = HealthWriter(context)
                if (!w.available() || !w.hasPermission()) throw IllegalStateException(context.getString(R.string.screens_no_write_permission))
                LoincBackfill.planRecords(w.readOwnObservations(), loincAssigned)
            },
            onBackfillApply = { plan -> HealthWriter(context).upsert(plan.updates.map { it.json }) },
            onBackfillDone = onRefresh,
            loadBatches = {
                // A damaged log is left alone and reported by all()
                try { ImportLog.complete(context, rawData.series) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Log.w("ImportLog", "not completed", e) }
                ImportLog.all(context)
            },
            onDeleteBatch = { b ->
                val rep = BatchDeleter.delete(context, b)
                if (rep.hcOk) ImportLog.markDeleted(context, b.id)
                rep.text(context)
            },
            onBatchDeleted = onRefresh, onReminders = { push(Screen.Reminders) }, onDeleted = { push(Screen.Deleted) }, onLicenses = { push(Screen.Licenses) }, onPrivacy = { push(Screen.Privacy) }, onProfile = { push(Screen.Profile) })
        Screen.Licenses -> LicensesScreen(onBack = ::pop)
        Screen.Privacy -> RationaleScreen(onClose = ::pop)
        is Screen.Report -> DocRepo.entries.firstOrNull { it.id == s.id }?.let { DocViewer(it, onEdit = null, onBack = ::pop) }
        Screen.Therapies -> TherapyScreen(lab.therapies, onBack = ::pop, onDoses = { push(Screen.Doses(it)) })
        is Screen.Doses -> DoseScreen(s.target, Med.all(lab.therapies, ownTherapies), onBack = ::pop)
        Screen.Reminders -> ReminderScreen(onTherapies = { push(Screen.Therapies) }, onBack = ::pop)
        Screen.Profile -> ProfileScreen(onBack = ::pop)
        Screen.Deleted -> DeletedScreen(onRefresh, onBack = ::pop)
        Screen.LoincReconcile -> LoincReconcileScreen(rawData.series, loincStore, onBack = ::pop)
        Screen.Packages -> PackagesScreen(data, packageStore,
            onOpen = { title, keys -> push(Screen.Multi(title, keys)) },
            onEdit = { push(Screen.PackageEditor(it)) }, onBack = ::pop)
        is Screen.PackageEditor -> PackageEditorScreen(s.id, packageStore, data.series, rawData.series, onBack = ::pop)
    }
    }
}

@Composable
private fun BackIcon(onBack: () -> Unit) {
    IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.screens_back)) }
}

fun refText(p: LabPoint): String = when {
    p.refLow != null && p.refHigh != null -> "${fmtShown(p.refLow)}–${fmtShown(p.refHigh)}"
    p.refHigh != null -> "≤ ${fmtShown(p.refHigh)}"
    p.refLow != null -> "≥ ${fmtShown(p.refLow)}"
    else -> ""
}

/** Text mark for an abnormal value, so colour is not the only hint: the lab's flag, else the direction. */
fun abnormalMark(p: LabPoint): String {
    if (!p.abnormal) return ""
    if (p.flag != null && p.flag != "N") return p.flag
    val v = p.value ?: return "!"
    return when {
        p.refHigh != null && isHigh(v, p.comparator, p.refHigh) -> "↑"
        p.refLow != null && isLow(v, p.comparator, p.refLow) -> "↓"
        else -> "!"
    }
}

/** Value as a pill: abnormal = error color, otherwise neutral. */
@Composable
private fun ValuePill(p: LabPoint, unit: String = "") {
    val bad = p.abnormal
    val said = outsideWord(p)?.let { "${p.shown} $unit".trim() + ", " + stringResource(it) }   // instead of the arrow or letter
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (bad) MaterialTheme.colorScheme.errorContainer else Color.Transparent,
    ) {
        Text(
            ("${p.shown} $unit").trim() + abnormalMark(p).let { if (it.isEmpty()) "" else " $it" },
            Modifier.semantics { if (said != null) contentDescription = said }.padding(horizontal = if (bad) 8.dp else 0.dp, vertical = 2.dp),
            color = if (bad) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (bad) FontWeight.SemiBold else FontWeight.Normal,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------- List

private class ListUiState {
    var query by mutableStateOf("")
    var filter by mutableStateOf<String?>(null)
    val listState = androidx.compose.foundation.lazy.LazyListState()

    /** Tab switch: reset search, category and scroll position to the start. */
    fun reset() {
        query = ""
        filter = null
        listState.requestScrollToItem(0)
    }
}

@Composable
private fun ListScreen(
    data: LabData,
    ui: ListUiState,
    medsGranted: Boolean,
    onOpen: (LabSeries) -> Unit,
    onMulti: (String, List<String>) -> Unit,
    onPackages: () -> Unit,
    onImport: () -> Unit,
    onSettings: () -> Unit,
    onBackup: () -> Unit,
    onDeleted: () -> Unit,
    /** Also the hidden ones, for the names and units when a value is entered by hand. */
    allSeries: List<LabSeries>,
    onHide: (List<String>) -> Unit,
    recentDays: Long,
    onRefresh: () -> Unit,
    onRequestPermissions: () -> Unit,
) {
    var query by ui::query
    var filter by ui::filter
    var selected by remember { mutableStateOf(listOf<String>()) }
    var adding by rememberSaveable { mutableStateOf(false) }
    if (adding) AddValueHost(null, allSeries, onRefresh) { adding = false }
    fun toggle(s: LabSeries) {
        selected = if (s.key in selected) selected - s.key else selected + s.key
    }
    val scroll = TopAppBarDefaults.pinnedScrollBehavior()
    val selectionTitle = stringResource(R.string.screens_selection_title)

    val cats = remember(data) { data.series.flatMap { it.categories }.distinct().sortedBy(Presets::categorySortKey) }
    val isRecentAbnormal = remember(data, recentDays) { recentAbnormal(data, recentDays) }
    // Newest values first, alphabetically within a date
    val newestFirst = compareByDescending<LabSeries> { it.latest.date }
        .thenBy(String.CASE_INSENSITIVE_ORDER) { displayName(it) }
    val visible = data.series
        .sortedWith(newestFirst)
        .filter { query.isBlank() || ParamNames.matches(it.name, query) || displayName(it).contains(query.trim(), ignoreCase = true) || it.loinc == query.trim() }
        .filter {
            when (filter) {
                null -> true
                ABNORMAL -> isRecentAbnormal(it)
                else -> filter in it.categories
            }
        }
    // Sections: the selected category alone (otherwise e.g. Neutrophile absolut appears twice),
    // with the „Zuletzt auffällig“ filter only its list
    val sections = when (filter) {
        null -> cats
        ABNORMAL -> emptyList()
        else -> listOf(filter!!)
    }

    Scaffold(
        modifier = Modifier.nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            TopAppBar(
                title = { Text(if (selected.isEmpty()) stringResource(R.string.screens_title) else stringResource(R.string.screens_selected_count, selected.size), modifier = Modifier.asHeading()) },
                navigationIcon = {
                    if (selected.isNotEmpty()) {
                        IconButton({ selected = emptyList() }) { Icon(Icons.Filled.Close, stringResource(R.string.screens_clear_selection)) }
                    }
                },
                actions = {
                    if (selected.isNotEmpty()) {
                        TextButton({ onHide(selected); selected = emptyList() }) { Text(stringResource(R.string.screens_hide)) }
                    }
                    if (selected.isEmpty()) {
                        IconButton(onPackages) { Icon(Icons.AutoMirrored.Filled.List, stringResource(R.string.screens_packages)) }
                        IconButton(onRefresh) { Icon(Icons.Filled.Refresh, stringResource(R.string.screens_reload)) }
                        IconButton(onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.screens_settings)) }
                    }
                },
                scrollBehavior = scroll,
            )
        },
        floatingActionButton = {
            if (selected.isNotEmpty()) {
                ExtendedFloatingActionButton(onClick = {
                    onMulti(selectionTitle, selected)
                    selected = emptyList()
                }) { Text(stringResource(R.string.screens_show_together)) }
            } else if (data.series.isNotEmpty()) {   // the empty list has its own button
                ExtendedFloatingActionButton(onClick = onImport, icon = { Icon(Icons.Filled.Add, stringResource(R.string.screens_import_report)) }, text = { Text(stringResource(R.string.screens_import_report)) })
            }
        },
    ) { pad ->
        // Swiping left/right switches the category (same order as the chips)
        val order = listOf<String?>(null, ABNORMAL) + cats
        val chipState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(filter) {
            val i = order.indexOf(filter)
            if (i >= 0) chipState.animateScrollToItem(i)
        }
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        var dragX by remember { mutableStateOf(0f) }
        Column(Modifier.padding(pad).pointerInput(order) {
            detectHorizontalDragGestures(
                onDragStart = { dragX = 0f },
                onDragEnd = {
                    val i = order.indexOf(filter).coerceAtLeast(0)
                    val next = when {
                        dragX < -150f -> i + 1
                        dragX > 150f -> i - 1
                        else -> i
                    }
                    if (next in order.indices && next != i) {
                        filter = order[next]
                        scope.launch { ui.listState.scrollToItem(0) }
                    }
                },
                onHorizontalDrag = { _, d -> dragX += d },
            )
        }) {
            TextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                placeholder = { Text(stringResource(R.string.screens_search_parameter)) },
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Filled.Close, stringResource(R.string.screens_clear)) }
                },
                singleLine = true,
                shape = RoundedCornerShape(28.dp),
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                ),
            )
            LazyRow(
                state = chipState,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                item { FilterChip(filter == null, { filter = null }, label = { Text(stringResource(R.string.screens_filter_all)) }) }
                item {
                    FilterChip(filter == ABNORMAL, { filter = if (filter == ABNORMAL) null else ABNORMAL },
                        label = { Text(stringResource(R.string.screens_filter_abnormal)) })
                }
                items(cats) { c ->
                    FilterChip(filter == c, { filter = if (filter == c) null else c }, label = { Text(categoryLabel(LocalContext.current, c)) })
                }
            }
            if (data.series.isEmpty()) {
                var details by rememberSaveable { mutableStateOf(false) }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.screens_no_values), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.screens_no_values_start))
                    Button(onImport) { Text(stringResource(R.string.screens_import_report)) }
                    OutlinedButton({ adding = true }) { Text(stringResource(R.string.screens_enter_value)) }
                    OutlinedButton(onBackup) { Text(stringResource(R.string.screens_restore_backup)) }
                    TextButton(onDeleted) { Text(stringResource(R.string.deleted_title)) }
                    TextButton(onRefresh) { Text(stringResource(R.string.screens_reload)) }
                    TextButton({ details = !details }) { Text(stringResource(R.string.screens_no_values_details)) }
                    if (details) {
                        Text(data.diagnostics, style = MaterialTheme.typography.bodySmall)
                        Text(stringResource(R.string.screens_no_values_hint), style = MaterialTheme.typography.bodySmall)
                    }
                }
                return@Scaffold
            }
            // Top: currently abnormal numeric parameters (newest first)
            val abnormal = when {
                filter == ABNORMAL -> visible
                filter == null && query.isBlank() -> visible.filter(isRecentAbnormal)
                else -> emptyList()
            }
            var dragSelecting by remember { mutableStateOf(false) }
            val byKeyAll = remember(data) { data.series.associateBy { it.key } }
            // Long press + drag selects all rows passed over (like mouse dragging in a file manager)
            val idxKey = remember { mutableMapOf<Int, String>() }
            var baseSel by remember { mutableStateOf(listOf<String>()) }
            var anchorIdx by remember { mutableStateOf(-1) }
            var dragAdd by remember { mutableStateOf(true) }
            fun itemAt(y: Float): Pair<Int, LabSeries?>? {
                val vis = ui.listState.layoutInfo.visibleItemsInfo
                vis.forEach { v ->
                    val k = v.key as? String ?: return@forEach
                    if (!k.startsWith("h|")) byKeyAll[k.substringAfter('|')]?.takeIf { it.numeric }?.let { idxKey[v.index] = it.key }
                }
                val info = vis.firstOrNull { y >= it.offset && y < it.offset + it.size } ?: return null
                return info.index to idxKey[info.index]?.let { byKeyAll[it] }
            }
            // Selection = initial selection +/- all rows between start row and current row (dragging back undoes it)
            fun apply(y: Float) {
                val (cur, _) = itemAt(y) ?: return
                val lo = minOf(anchorIdx, cur); val hi = maxOf(anchorIdx, cur)
                val range = idxKey.filterKeys { it in lo..hi }.values.toSet()
                selected = if (dragAdd) (baseSel + range).distinct() else baseSel.filter { it !in range }
            }
            var lastY by remember { mutableStateOf(0f) }
            // Keep auto-scrolling at the top/bottom edge while dragging
            LaunchedEffect(dragSelecting) {
                while (dragSelecting) {
                    val h = ui.listState.layoutInfo.viewportEndOffset.toFloat()
                    val edge = 120f
                    val v = when {
                        lastY < edge -> -(edge - lastY).coerceAtMost(edge) / edge * 28f
                        lastY > h - edge -> (lastY - (h - edge)).coerceAtMost(edge) / edge * 28f
                        else -> 0f
                    }
                    if (v != 0f) { ui.listState.scrollBy(v); apply(lastY) }
                    kotlinx.coroutines.delay(16)
                }
            }
            LazyColumn(
                Modifier.fillMaxSize().pointerInput(Unit) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { o ->
                            idxKey.clear()
                            val (ai, s) = itemAt(o.y) ?: (-1 to null)
                            baseSel = selected
                            anchorIdx = ai
                            dragAdd = s == null || s.key !in selected
                            dragSelecting = true
                            lastY = o.y
                            apply(o.y)
                        },
                        onDrag = { change, _ -> change.consume(); lastY = change.position.y; apply(change.position.y) },
                        onDragEnd = { dragSelecting = false },
                        onDragCancel = { dragSelecting = false },
                    )
                },
                state = ui.listState, userScrollEnabled = !dragSelecting, contentPadding = PaddingValues(bottom = 88.dp)) {
                item(key = "h|actions") {
                    FlowRow(Modifier.padding(horizontal = 4.dp)) {
                        TextButton({ adding = true }) { Text(stringResource(R.string.screens_enter_value)) }
                        TextButton(onDeleted) { Text(stringResource(R.string.deleted_title)) }
                    }
                }
                if (abnormal.isNotEmpty()) {
                    stickyHeader(key = "h|abn") {
                        Text(
                            pluralStringResource(R.plurals.screens_abnormal_header, recentDays.toInt(), abnormal.size, recentDays),
                            Modifier.asHeading().fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    items(abnormal, key = { "abn|${it.key}" }) { s ->
                        SeriesRow(
                            s, selected = s.key in selected, selecting = selected.isNotEmpty(), therapies = data.therapies,
                            onClick = { if (selected.isNotEmpty()) toggle(s) else onOpen(s) },
                            onSelect = if (s.numeric) ({ toggle(s) }) else null,
                        )
                    }
                }
                for (c in sections) {
                    val inCat = visible.filter { c in it.categories }
                    if (inCat.isEmpty()) continue
                    stickyHeader(key = "h|$c") {
                        Text(
                            categoryLabel(LocalContext.current, c),
                            Modifier.asHeading().fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                                .padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(inCat, key = { "$c|${it.key}" }) { s ->
                        SeriesRow(
                            s, selected = s.key in selected, selecting = selected.isNotEmpty(), therapies = data.therapies,
                            onClick = { if (selected.isNotEmpty()) toggle(s) else onOpen(s) },
                            onSelect = if (s.numeric) ({ toggle(s) }) else null,
                        )
                    }
                }
                item {
                    Column(Modifier.asOneBlock().padding(16.dp)) {
                        Text(
                            pluralStringResource(R.plurals.screens_count_parameters, data.series.size, data.series.size) + " · " +
                                data.series.sumOf { it.points.size }.let { pluralStringResource(R.plurals.screens_count_values, it, it) } + " · " +
                                pluralStringResource(R.plurals.screens_count_therapies, data.therapies.size, data.therapies.size) +
                                (if (data.skipped > 0) " · " + pluralStringResource(R.plurals.screens_count_skipped, data.skipped, data.skipped) else ""),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(stringResource(R.string.screens_list_legend, Stats.BASELINE_MONTHS),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (!medsGranted) {
                            TextButton(onRequestPermissions) { Text(stringResource(R.string.screens_show_therapies)) }
                        }
                    }
                }
            }
        }
    }
}

/** Short display: arrow = 12-month trend, % and σ = last value vs. personal median of the therapy-related baseline (Stats.basis). */
private fun indicatorText(i: Stats.Indicator): String {
    val parts = ArrayList<String>()
    i.pct?.let { p ->
        val a = kotlin.math.abs(p * 100)
        parts += (if (p >= 0) "+" else "−") + (if (a >= 10) "%.0f".format(a) else "%.1f".format(a)) + "%"
    }
    i.z?.let { z -> parts += (if (z >= 0) "+" else "−") + "%.1f".format(kotlin.math.abs(z)) + "σ" }
    return parts.joinToString(" ")
}

private fun medianText(i: Stats.Indicator): String {
    val m = i.median ?: return ""
    return "x\u0303 = " + (i.sigmaAbs?.let { plusMinus(m, it) } ?: sig(m, 3))
}

/** 1 rising, -1 falling, 0 about flat; angle as drawn (−90° up). */
fun trendDirection(angle: Float): Int = if (angle < -10f) 1 else if (angle > 10f) -1 else 0

/** Slim arrow (line + open head); angle varies continuously with the trend slope (−90° up, +90° down). */
@Composable
private fun TrendArrow(angle: Float, color: Color, modifier: Modifier = Modifier) {
    androidx.compose.foundation.Canvas(modifier.rotate(angle)) {
        val w = size.width; val h = size.height; val sw = 2.2.dp.toPx()
        val y = h / 2
        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.1f, y), androidx.compose.ui.geometry.Offset(w * 0.9f, y),
            strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.9f, y), androidx.compose.ui.geometry.Offset(w * 0.72f, y - h * 0.16f),
            strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        drawLine(color, androidx.compose.ui.geometry.Offset(w * 0.9f, y), androidx.compose.ui.geometry.Offset(w * 0.72f, y + h * 0.16f),
            strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

@Composable
private fun trendWord(i: Stats.Indicator): String? {
    val p = i.trendP ?: return null
    val word = stringResource(when (trendDirection(i.angle)) {
        1 -> R.string.screens_trend_rising
        -1 -> R.string.screens_trend_falling
        else -> R.string.screens_trend_flat
    })
    return if (p < 0.2) word else stringResource(R.string.screens_trend_uncertain, word)
}

/** A row for screen readers: name, value and date first, so that one can move on without waiting for the statistics. */
@Composable
private fun seriesText(s: LabSeries, i: Stats.Indicator?, trend: String?): String {
    val p = s.latest; val ref = s.latestRef
    val value = listOfNotNull("${p.shown} ${s.shownUnit}".trim(), outsideWord(p)?.let { stringResource(it) }, p.date.format(DATE_LONG)).joinToString(", ")
    val usual = i?.median?.let { m ->
        val change = i.pct?.let { signedNum(it * 100, 1) + " %" }
        if (change == null) stringResource(R.string.a11y_usual, sig(m, 3)) else stringResource(R.string.a11y_usual_change, sig(m, 3), change)
    }
    return listOfNotNull("${displayName(s)}: $value.", referenceText(ref?.refLow?.let(::fmtShown), ref?.refHigh?.let(::fmtShown)), trend?.let { "$it." }, usual).joinToString(" ")
}

@Composable
private fun SeriesRow(s: LabSeries, selected: Boolean, selecting: Boolean, onClick: () -> Unit, onSelect: (() -> Unit)?,
                      therapies: List<Therapy> = emptyList()) {
    val latest = s.latest
    val ref = s.latestRef
    val selectLabel = stringResource(if (selected) R.string.a11y_unselect else R.string.a11y_select)
    val statsOpts = LocalStatsOpts.current
    val ind = remember(s, therapies, statsOpts) { Stats.indicator(s, therapies, statsOpts) }
    val trend = ind?.takeUnless { it.newestAgainstTrend }?.let { trendWord(it) }
    val said = seriesText(s, ind, trend)
    ListItem(
        modifier = Modifier.clickable(onClickLabel = if (selecting) selectLabel else null, onClick = onClick).semantics {
            contentDescription = said
            if (selecting) this.selected = selected   // otherwise every single row would begin with “not selected”
            if (onSelect != null) customActions = listOf(CustomAccessibilityAction(selectLabel) { onSelect(); true })
        },
        colors = ListItemDefaults.colors(
            containerColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface,
        ),
        // Line break with hyphenation instead of mid-word (device language)
        headlineContent = {
            Text(displayName(s), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = androidx.compose.ui.text.TextStyle(
                    hyphens = androidx.compose.ui.text.style.Hyphens.Auto,
                    lineBreak = androidx.compose.ui.text.style.LineBreak.Heading))
        },
        supportingContent = {
            Text(
                listOfNotNull(
                    s.shownUnit.ifEmpty { null },
                    ref?.let { refText(it) },
                    latest.date.format(DATE_SHORT),
                ).joinToString(" · "),
                maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Fixed widths: sparklines are at the same position in every row, however wide the value is
                // Large fonts or narrow screens: the value and the name need the room of the sparkline
                val fontScale = LocalDensity.current.fontScale
                val roomy = fontScale < 1.3f && LocalConfiguration.current.screenWidthDp >= 360
                val valueWidth = 80.dp * fontScale.coerceIn(1f, 1.6f)
                if (roomy) Box(Modifier.size(width = 76.dp, height = 34.dp)) {
                    if (s.numeric && s.points.count { it.value != null } >= 2) Sparkline(s, Modifier.fillMaxSize())
                }
                val big = ind != null && (ind.far || ind.strongTrend)
                val col = if (big) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                Spacer(Modifier.width(4.dp))
                // Fixed columns: arrow (36 dp, vertically centered, as tall as value + short display) directly before the
                // value column (88 dp, right-aligned) – everything flush
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                        // Angle = Theil-Sen slope; faded if the trend is not reliable (Mann-Kendall p ≥ 0.2)
                        // Not beside a newest value far off in the other direction: there it would look like the all-clear
                        ind?.takeIf { it.trendP != null && !it.newestAgainstTrend }?.let {
                            TrendArrow(it.angle, if (it.trendP!! < 0.2) col else col.copy(alpha = 0.35f), Modifier.fillMaxSize())
                        }
                    }
                    Spacer(Modifier.width(2.dp))
                    Column(Modifier.width(valueWidth), horizontalAlignment = Alignment.End) {
                        Box(Modifier.heightIn(min = 34.dp).widthIn(max = valueWidth), contentAlignment = Alignment.CenterEnd) {
                            ValuePill(latest)
                        }
                    ind?.let { i ->
                        val t = indicatorText(i)
                        // Very large changes ("+1895% +27.1σ") take a second line instead of losing the σ
                        if (t.isNotEmpty()) Text(t, style = MaterialTheme.typography.labelMedium, maxLines = 2,
                            textAlign = androidx.compose.ui.text.style.TextAlign.End,
                            fontWeight = if (big) androidx.compose.ui.text.font.FontWeight.Bold else null, color = col)
                        val m = medianText(i)
                        if (m.isNotEmpty()) Text(m, Modifier.wrapContentWidth(Alignment.End, unbounded = roomy), style = MaterialTheme.typography.labelSmall,
                            maxLines = if (roomy) 1 else 2, softWrap = !roomy,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    }
                }
            }
        },
    )
}

// ---------------------------------------------------------------- Time range

/** Time range selection: quick choice as segments + slider with two thumbs. */
@Composable
private fun RangeControls(range: DateRange, full: DateRange, series: List<LabSeries>, onChange: (DateRange) -> Unit) {
    val spanCtx = androidx.compose.ui.platform.LocalContext.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        val presets = Span.entries.map { it to rangeFor(series, it) }.distinctBy { it.second }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            presets.forEachIndexed { i, (sp, r) ->
                SegmentedButton(
                    selected = r == range,
                    onClick = { onChange(r); LabSpanPref.save(spanCtx, sp) },
                    shape = SegmentedButtonDefaults.itemShape(i, presets.size),
                    label = {
                        val long = sp.months?.toInt()?.let { if (it % 12 == 0) pluralStringResource(R.plurals.a11y_years, it / 12, it / 12) else pluralStringResource(R.plurals.a11y_months, it, it) }
                        Text(stringResource(sp.labelRes), if (long == null) Modifier else Modifier.semantics { contentDescription = long })
                    },
                )
            }
        }
        // The slider also moves its thumb when a swipe that starts on it turns out to scroll the page: ignore those
        val scrolling = remember { booleanArrayOf(false) }
        val fromTouch = remember { MutableInteractionSource() }; val toTouch = remember { MutableInteractionSource() }
        RangeSlider(
            // The thumbs start at the screen edge: without the exclusion, dragging them triggers the back gesture
            // Its thumbs announce days since 1970; the line below does the same for screen readers in words
            modifier = Modifier.unspoken().systemGestureExclusion().pointerInput(Unit) {
                awaitEachGesture {
                    scrolling[0] = false
                    try {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var decided = false
                        do {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            val d = (e.changes.firstOrNull { it.id == down.id } ?: break).position - down.position
                            if (!decided && maxOf(abs(d.x), abs(d.y)) > viewConfiguration.touchSlop) { decided = true; scrolling[0] = abs(d.y) > abs(d.x) }
                        } while (e.changes.any { it.pressed })
                        awaitPointerEvent(PointerEventPass.Final)   // the slider has handled the same event by then
                    } finally { scrolling[0] = false }
                }
            },
            value = range.start.toEpochDay().toFloat()..range.end.toEpochDay().toFloat(),
            onValueChange = change@{ v ->
                if (scrolling[0]) return@change
                var s = v.start.toLong()
                var e = v.endInclusive.toLong()
                if (e - s < DateRange.MIN_DAYS) {
                    if (s != range.start.toEpochDay()) s = e - DateRange.MIN_DAYS else e = s + DateRange.MIN_DAYS
                }
                s = s.coerceAtLeast(full.start.toEpochDay())
                e = e.coerceAtMost(full.end.toEpochDay())
                onChange(DateRange(LocalDate.ofEpochDay(s), LocalDate.ofEpochDay(e)))
            },
            valueRange = full.start.toEpochDay().toFloat()..full.end.toEpochDay().toFloat(),
            startInteractionSource = fromTouch, endInteractionSource = toTouch,
            startThumb = { SliderDefaults.Thumb(fromTouch) },
            endThumb = { SliderDefaults.Thumb(toTouch) },
        )
        val said = range.start.format(DATE_LONG) + " – " + range.end.format(DATE_LONG)
        val moves = listOf(
            stringResource(R.string.a11y_earlier) to { range.panBy(-range.days / 2, full) },
            stringResource(R.string.a11y_later) to { range.panBy(range.days / 2, full) },
            stringResource(R.string.a11y_shorter) to { range.zoomBy(2f, 1f, full) },
            stringResource(R.string.a11y_longer) to { range.zoomBy(0.5f, 1f, full) },
        ).map { (label, to) -> CustomAccessibilityAction(label) { onChange(to()); true } }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = said; liveRegion = LiveRegionMode.Polite; customActions = moves }) {
            Text(range.start.format(DATE_LONG), style = MaterialTheme.typography.labelMedium)
            Text(stringResource(R.string.screens_range_hint), Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center)
            Text(range.end.format(DATE_LONG), style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
fun TherapyLegend(therapies: List<Therapy>, range: DateRange) {
    val shown = therapies.filter { !(it.end ?: range.end).isBefore(range.start) && !it.start.isAfter(range.end) }
    if (shown.isEmpty()) return
    FlowRow(
        Modifier.asOneBlock().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        shown.forEach { t ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(therapyColor(t.name), CircleShape))
                Spacer(Modifier.width(4.dp))
                Text(
                    "${listOfNotNull(t.label, t.form?.let { stringResource(it.label) }).joinToString(" · ")} (${t.start.format(DATE_SHORT)}–${t.end?.format(DATE_SHORT) ?: stringResource(R.string.screens_therapy_ongoing)})",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun RefLegend(s: LabSeries) {
    val r = s.latestRef
    Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (r != null) {
            Box(Modifier.size(width = 18.dp, height = 10.dp)
                .background(refGreen().copy(alpha = 0.35f), RoundedCornerShape(2.dp)))
            Spacer(Modifier.width(6.dp))
        }
        Text(
            if (r != null) stringResource(R.string.screens_ref_legend, refText(r), s.shownUnit, r.date.format(DATE_SHORT))
            else stringResource(R.string.screens_ref_legend_none),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

// ---------------------------------------------------------------- Detail

@Composable
fun DetailScreen(
    s: LabSeries, therapies: List<Therapy>, onBack: () -> Unit, onHide: (() -> Unit)? = null,
    allSeries: List<LabSeries> = emptyList(), onRefresh: () -> Unit = {},
    onHidePoint: ((String) -> Unit)? = null,
) {
    var selectedPoint by rememberSaveable { mutableStateOf<LabPoint?>(null) }
    selectedPoint?.let { sp ->
        PointActionHost(s, sp, allSeries.ifEmpty { listOf(s) }, onHide = { onHidePoint?.invoke(it) }, onRefresh = onRefresh) { selectedPoint = null }
    }
    var addValue by rememberSaveable { mutableStateOf(false) }
    if (addValue) AddValueHost(s, allSeries.ifEmpty { listOf(s) }, onRefresh) { addValue = false }
    val spanCtx0 = androidx.compose.ui.platform.LocalContext.current
    val full = remember(s) { rangeFor(listOf(s), Span.ALL) }
    // Also follows full: a new value outside the old range must show up at once
    var range by remember(s.key, full) { mutableStateOf(LabSpanPref.initial(spanCtx0, listOf(s), full)) }
    val doseDays = rememberDoseDays(s, therapies)
    Scaffold(topBar = {
        TopAppBar(
            title = {
                Column(Modifier.asOneBlock().asHeading()) {
                    Text(displayName(s), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(listOfNotNull(s.shownUnit.ifEmpty { null }, s.loinc?.let { "LOINC $it" }).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            navigationIcon = { BackIcon(onBack) },
            actions = {
                if (onHide != null) TextButton(onHide) { Text(stringResource(R.string.screens_hide)) }
            },
        )
    }, floatingActionButton = {
        ExtendedFloatingActionButton(onClick = { addValue = true }) { Text(stringResource(R.string.screens_add_value)) }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 88.dp)) {
            if (s.numeric) {
                item {
                    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Column(Modifier.padding(vertical = 12.dp)) {
                            LabChart(s, therapies, range,
                                Modifier.fillMaxWidth().height(300.dp).padding(horizontal = 4.dp),
                                full = full, onRangeChange = { range = it })
                            RefLegend(s)
                            MarksLegend(Modifier.padding(horizontal = 16.dp))
                            TherapyLegend(therapies, range)
                        }
                    }
                }
                item { RangeControls(range, full, listOf(s)) { range = it } }
                item { StatsCard(s, therapies) }
            }
            item {
                Text(stringResource(R.string.screens_values_header), Modifier.asHeading().padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
            }
            item {
                ElevatedCard(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    colors = CardDefaults.elevatedCardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
                ) {
                    s.points.reversed().forEachIndexed { i, p ->
                        if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                        ListItem(
                            modifier = Modifier.clickable { selectedPoint = p },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            headlineContent = { ValuePill(p, s.shownUnit) },
                            supportingContent = if (p.hasRef || doseDays.isNotEmpty()) ({ Column {
                                if (p.hasRef) Text(stringResource(R.string.screens_reference, refText(p)))
                                SinceDoseText(p.date, doseDays)
                            } }) else null,
                            trailingContent = { Text(p.date.format(DATE_LONG)) },
                        )
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Multiple parameters

@Composable
private fun MultiScreen(
    title: String,
    series: List<LabSeries>,
    therapies: List<Therapy>,
    onOpen: (LabSeries) -> Unit,
    onBack: () -> Unit,
    allSeries: List<LabSeries> = series,
    onRefresh: () -> Unit = {},
) {
    var addFor by rememberSaveable { mutableStateOf<String?>(null) }
    series.firstOrNull { it.key == addFor }?.let { a -> AddValueHost(a, allSeries.ifEmpty { listOf(a) }, onRefresh) { addFor = null } }
    val spanCtx0 = androidx.compose.ui.platform.LocalContext.current
    val full = remember(series) { rangeFor(series, Span.ALL) }
    var range by remember(series) { mutableStateOf(LabSpanPref.initial(spanCtx0, series, full)) }   // shared time axis
    Scaffold(topBar = { TopAppBar(title = { Text(title, modifier = Modifier.asHeading()) }, navigationIcon = { BackIcon(onBack) }) }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { RangeControls(range, full, series) { range = it } }
            item { MarksLegend(Modifier.padding(horizontal = 16.dp)); TherapyLegend(therapies, range) }
            items(series, key = { it.key }) { s ->
                ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(start = 16.dp, end = 12.dp, top = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(displayName(s), style = MaterialTheme.typography.titleSmall)
                            Text(listOfNotNull(s.shownUnit.ifEmpty { null }, s.latestRef?.let { stringResource(R.string.screens_reference_short, refText(it)) })
                                .joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        ValuePill(s.latest)
                    }
                    LabChart(s, therapies, range,
                        Modifier.fillMaxWidth().height(150.dp).padding(horizontal = 4.dp, vertical = 6.dp),
                        compact = true, full = full, onRangeChange = { range = it })
                    TextButton({ addFor = s.key }, Modifier.padding(horizontal = 8.dp)) { ButtonFor(stringResource(R.string.screens_add_value), displayName(s)) }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- Packages

@Composable
private fun PackagesScreen(
    data: LabData,
    store: PackageStore,
    onOpen: (String, List<String>) -> Unit,
    onEdit: (String?) -> Unit,
    onBack: () -> Unit,
) {
    val packages = store.packages
    val ctx = LocalContext.current
    val presets = remember(data, packages) { packages.map { it to Presets.resolve(it, data.series, packages) } }
    val cats = remember(data) {
        data.series.flatMap { it.categories }.distinct().sortedBy(Presets::categorySortKey)
            .map { c -> c to data.series.filter { c in it.categories && it.numeric } }
            .filter { it.second.isNotEmpty() }
    }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.screens_packages), modifier = Modifier.asHeading()) }, navigationIcon = { BackIcon(onBack) }) }) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item { SectionHeader(stringResource(R.string.screens_section_presets)) }
            item { TextButton({ onEdit(null) }, Modifier.padding(horizontal = 8.dp)) { Text(stringResource(R.string.screens_new_package)) } }
            items(presets) { (p, s) ->
                ListItem(
                    headlineContent = { Text(p.displayTitle(ctx)) },
                    supportingContent = {
                        Text(s.joinToString(", ") { displayName(it) }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("${s.size}")
                            TextButton({ onEdit(p.id) }) { Text(stringResource(R.string.screens_edit)) }
                        }
                    },
                    modifier = Modifier.clickable(enabled = s.isNotEmpty()) { onOpen(p.displayTitle(ctx), s.map { it.key }) },
                )
            }
            items(store.deletedDefaults) { p ->
                ListItem(
                    headlineContent = { Text(p.displayTitle(ctx), color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    supportingContent = { Text(stringResource(R.string.screens_deleted)) },
                    trailingContent = { TextButton({ store.resetToDefault(p.id) }) { Text(stringResource(R.string.screens_restore)) } },
                )
            }
            item { SectionHeader(stringResource(R.string.screens_section_categories)) }
            items(cats) { (c, s) ->
                ListItem(
                    headlineContent = { Text(categoryLabel(ctx, c)) },
                    trailingContent = { Text("${s.size}") },
                    modifier = Modifier.clickable { onOpen(categoryLabel(ctx, c), s.map { it.key }) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeader(t: String) {
    Text(t, Modifier.asHeading().padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
}

// ---------------------------------------------------------------- Privacy text: settings, first start, permission dialog of Health Connect

@Composable
fun RationaleScreen(onClose: () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.screens_privacy_title), modifier = Modifier.asHeading()) }, navigationIcon = {
        IconButton(onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.screens_close)) }
    }) }) { pad ->
        Column(Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            for (id in listOf(R.string.privacy_device, R.string.privacy_reads, R.string.privacy_writes, R.string.privacy_stores,
                R.string.privacy_camera_bluetooth, R.string.privacy_leaves, R.string.privacy_feedback, R.string.privacy_delete, R.string.privacy_revoke)) Text(stringResource(id))
        }
    }
}
