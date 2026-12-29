@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import kotlinx.coroutines.flow.first
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import java.io.File

/** Minimal string store so the core is testable without Android. */
interface PrefsStore {
    fun getString(key: String): String?
    fun putString(key: String, value: String)
    fun remove(key: String)
}

/** Pure settings core (no Compose/Android): read/write with defaults and range checks. */
class PrefsCore(private val store: PrefsStore) {
    companion object {
        const val DEFAULT_RECENT_DAYS = 60
        const val DEFAULT_HEATMAP_MIN_N = 6
        const val DEFAULT_BASELINE_MONTHS = 18
        val RECENT_DAYS_RANGE = 1..3650
        val HEATMAP_MIN_N_RANGE = 2..200
        val BASELINE_MONTHS_RANGE = 1..240
        const val DEFAULT_BRISTOL_THRESHOLD = 6
        val BRISTOL_THRESHOLD_RANGE = 5..7
        const val MAX_CATEGORY_LENGTH = 40
        const val K_BRISTOL = "bristol_threshold"
        const val K_SYMPTOM_CATS = "symptom_categories"
        const val K_HIDDEN = "hidden_keys"
        const val K_HIDDEN_POINTS = "hidden_points"
        const val K_IGNORE = "ignore_lab_changes"
        const val K_RECENT = "recent_days"
        const val K_HEAT = "heatmap_min_n"
        const val K_BASE = "baseline_months"
    }

    fun hiddenKeys(): Set<String> =
        store.getString(K_HIDDEN)?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    fun setHiddenKeys(keys: Set<String>) {
        if (keys.isEmpty()) store.remove(K_HIDDEN)
        else store.putString(K_HIDDEN, keys.filter { it.isNotEmpty() }.sorted().joinToString("\n"))
    }

    /** Hidden individual values: key "seriesKey|isoDate|display" (see ValueEdit.pointKey). */
    fun hiddenPoints(): Set<String> =
        store.getString(K_HIDDEN_POINTS)?.split('\n')?.filter { it.isNotEmpty() }?.toSet() ?: emptySet()

    fun setHiddenPoints(keys: Set<String>) {
        if (keys.isEmpty()) store.remove(K_HIDDEN_POINTS)
        else store.putString(K_HIDDEN_POINTS, keys.filter { it.isNotEmpty() }.sorted().joinToString("\n"))
    }

    fun ignoreLabChanges(): Boolean = store.getString(K_IGNORE)?.let { it == "true" } ?: true
    fun setIgnoreLabChanges(v: Boolean) = store.putString(K_IGNORE, v.toString())

    private fun int(key: String, def: Int, range: IntRange): Int =
        store.getString(key)?.toIntOrNull()?.takeIf { it in range } ?: def

    /** Stores only values within the allowed range; returns whether the value was stored. */
    private fun putInt(key: String, v: Int, range: IntRange): Boolean {
        if (v !in range) return false
        store.putString(key, v.toString()); return true
    }

    fun recentDays(): Int = int(K_RECENT, DEFAULT_RECENT_DAYS, RECENT_DAYS_RANGE)
    fun setRecentDays(v: Int): Boolean = putInt(K_RECENT, v, RECENT_DAYS_RANGE)
    fun heatmapMinN(): Int = int(K_HEAT, DEFAULT_HEATMAP_MIN_N, HEATMAP_MIN_N_RANGE)
    fun setHeatmapMinN(v: Int): Boolean = putInt(K_HEAT, v, HEATMAP_MIN_N_RANGE)
    fun baselineMonths(): Int = int(K_BASE, DEFAULT_BASELINE_MONTHS, BASELINE_MONTHS_RANGE)
    fun setBaselineMonths(v: Int): Boolean = putInt(K_BASE, v, BASELINE_MONTHS_RANGE)

    fun bristolThreshold(): Int = int(K_BRISTOL, DEFAULT_BRISTOL_THRESHOLD, BRISTOL_THRESHOLD_RANGE)
    fun setBristolThreshold(v: Int): Boolean = putInt(K_BRISTOL, v, BRISTOL_THRESHOLD_RANGE)

    /** Custom symptom categories (in addition to [StoolDefaults.SYMPTOM_CATEGORIES]), in entry order. */
    fun symptomCategories(): List<String> =
        store.getString(K_SYMPTOM_CATS)?.split('\n')?.map { it.trim() }?.filter { it.isNotEmpty() }?.distinct() ?: emptyList()

    /** Cleans an input (trim, single line, at most 40 characters); null if empty or already present (also as a default, case-insensitive). */
    fun cleanCategory(name: String): String? {
        val c = name.replace('\n', ' ').replace('\r', ' ').trim().take(MAX_CATEGORY_LENGTH).trim()
        if (c.isEmpty()) return null
        val known = StoolDefaults.SYMPTOM_CATEGORIES + symptomCategories()
        return if (Finding.of(c) != null || known.any { it.equals(c, ignoreCase = true) }) null else c
    }

    /** Adds a category; false if empty or already present. */
    fun addSymptomCategory(name: String): Boolean {
        val c = cleanCategory(name) ?: return false
        store.putString(K_SYMPTOM_CATS, (symptomCategories() + c).joinToString("\n")); return true
    }

    fun removeSymptomCategory(name: String) {
        val l = symptomCategories() - name
        if (l.isEmpty()) store.remove(K_SYMPTOM_CATS) else store.putString(K_SYMPTOM_CATS, l.joinToString("\n"))
    }

    /** Resets the numeric defaults (hidden items, the lab-change switch and symptom categories are kept). */
    fun resetDefaults() {
        store.remove(K_RECENT); store.remove(K_HEAT); store.remove(K_BASE); store.remove(K_BRISTOL)
    }
}

private class SharedPrefsStore(context: Context) : PrefsStore {
    private val sp = context.applicationContext.getSharedPreferences("viewer_prefs", Context.MODE_PRIVATE)
    override fun getString(key: String): String? = sp.getString(key, null)
    override fun putString(key: String, value: String) { sp.edit().putString(key, value).apply() }
    override fun remove(key: String) { sp.edit().remove(key).apply() }
}

/** Compose-observable user settings (SharedPreferences "viewer_prefs"). */
class UserPrefs(context: Context) {
    private val core = PrefsCore(SharedPrefsStore(context))

    var hiddenKeys by mutableStateOf(core.hiddenKeys())
        private set
    var hiddenPoints by mutableStateOf(core.hiddenPoints())
        private set
    var ignoreLabChanges by mutableStateOf(core.ignoreLabChanges())
        private set
    var recentDays by mutableStateOf(core.recentDays())
        private set
    var heatmapMinN by mutableStateOf(core.heatmapMinN())
        private set
    var baselineMonths by mutableStateOf(core.baselineMonths())
        private set
    var bristolThreshold by mutableStateOf(core.bristolThreshold())
        private set
    /** Only the custom categories; all together: [allSymptomCategories]. */
    var symptomCategories by mutableStateOf(core.symptomCategories())
        private set

    val allSymptomCategories: List<String> get() = StoolDefaults.SYMPTOM_CATEGORIES + symptomCategories.filter { Finding.of(it) == null }

    fun hide(keys: Collection<String>) {
        hiddenKeys = hiddenKeys + keys
        core.setHiddenKeys(hiddenKeys)
    }

    fun unhide(key: String) {
        hiddenKeys = hiddenKeys - key
        core.setHiddenKeys(hiddenKeys)
    }

    fun hidePoint(key: String) {
        hiddenPoints = hiddenPoints + key
        core.setHiddenPoints(hiddenPoints)
    }

    fun unhidePoint(key: String) {
        hiddenPoints = hiddenPoints - key
        core.setHiddenPoints(hiddenPoints)
    }

    fun updateIgnoreLabChanges(v: Boolean) { core.setIgnoreLabChanges(v); ignoreLabChanges = v }
    fun updateRecentDays(v: Int) { if (core.setRecentDays(v)) recentDays = v }
    fun updateHeatmapMinN(v: Int) { if (core.setHeatmapMinN(v)) heatmapMinN = v }
    fun updateBaselineMonths(v: Int) { if (core.setBaselineMonths(v)) baselineMonths = v }

    fun updateBristolThreshold(v: Int) { if (core.setBristolThreshold(v)) bristolThreshold = v }
    /** [taken]: names of the built-in categories as shown in the current language. */
    fun addSymptomCategory(name: String, taken: List<String> = emptyList()): Boolean {
        if (taken.any { it.equals(name.trim(), true) }) return false
        val ok = core.addSymptomCategory(name)
        if (ok) symptomCategories = core.symptomCategories()
        return ok
    }
    fun removeSymptomCategory(name: String) { core.removeSymptomCategory(name); symptomCategories = core.symptomCategories() }

    fun resetDefaults() {
        core.resetDefaults()
        bristolThreshold = core.bristolThreshold()
        recentDays = core.recentDays()
        heatmapMinN = core.heatmapMinN()
        baselineMonths = core.baselineMonths()
    }
}

// ---------------------------------------------------------------- UI

@Composable
fun SettingsScreen(
    prefs: UserPrefs, allSeries: List<LabSeries>, onBack: () -> Unit,
    /** Counts (with, without, of those assigned) and entry point to LOINC matching; null = hide card. */
    loincCounts: Triple<Int, Int, Int>? = null, onLoinc: (() -> Unit)? = null,
    /** Progress text of the background computation („Vorschläge werden berechnet 12/18“); null = nothing running. */
    loincProgress: String? = null,
    /** Computes the plan for Health Connect (called in the background); null = hide the offer. */
    onBackfillPlan: (suspend () -> LoincBackfill.Plan)? = null,
    /** Writes the plan (upsert into the own source): (written, errors). */
    onBackfillApply: (suspend (LoincBackfill.Plan) -> Pair<Int, List<String>>)? = null,
    onBackfillDone: () -> Unit = {},
    /** Loads the import log (newest first, called in the background); null = hide the „Zuletzt hinzugefügt“ card. */
    loadBatches: (suspend () -> List<Batch>)? = null,
    /** Deletes Health Connect values and moves the CSV, marks the entry; returns the report. */
    onDeleteBatch: (suspend (Batch) -> String)? = null,
    /** After successful deletion: reload data. */
    onBatchDeleted: () -> Unit = {},
    onReminders: () -> Unit = {},
    onDeleted: () -> Unit = {},
    onLicenses: () -> Unit = {},
    onPrivacy: () -> Unit = {}, onProfile: () -> Unit = {},
    /** Opens at the section with the backup. */
    atBackup: Boolean = false,
) {
    val context = LocalContext.current
    var batches by remember { mutableStateOf<List<Batch>>(emptyList()) }
    var batchReload by remember { mutableStateOf(0) }
    var expandedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var shownBatches by remember { mutableIntStateOf(20) }
    var deleteTarget by remember { mutableStateOf<Batch?>(null) }
    var batchMsg by remember { mutableStateOf<String?>(null) }
    var batchBusy by remember { mutableStateOf(false) }
    var logError by remember { mutableStateOf<String?>(null) }
    if (loadBatches != null) {
        LaunchedEffect(batchReload, allSeries) {
            val all = try { withContext(Dispatchers.IO) { loadBatches() }.also { logError = null } }
                catch (e: Exception) { logError = (e as? ImportLogException)?.parts?.joinResolved(context, " ") ?: e.message
                    ?: context.getString(R.string.settings_log_unreadable_fallback); null }
            batches = all?.filter { !it.deleted } ?: emptyList()
        }
    }
    var showLoincNotice by remember { mutableStateOf(false) }
    var backfillPlan by remember { mutableStateOf<LoincBackfill.Plan?>(null) }
    var backfillMsg by remember { mutableStateOf<String?>(null) }
    var backfillBusy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val byKey = remember(allSeries) { allSeries.associateBy { it.key } }
    val hidden = prefs.hiddenKeys.toList().sortedBy { (byKey[it]?.let { s -> displayName(s) } ?: it).lowercase() }
    val hiddenPts = prefs.hiddenPoints.toList().sorted()
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.settings_title), modifier = Modifier.asHeading()) },
            navigationIcon = {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.settings_back)) }
            },
        )
    }) { pad ->
        val listState = androidx.compose.foundation.lazy.rememberLazyListState()
        val marks = remember { HashMap<String, Int>() }
        val sectionDisplay = stringResource(R.string.settings_section_display)
        val sectionBm = stringResource(R.string.settings_section_bm)
        val sectionEnergy = stringResource(R.string.settings_section_energy)
        val sectionExperiments = stringResource(R.string.settings_section_experiments)
        val sectionLabData = stringResource(R.string.settings_section_lab_data)
        val sectionBackup = stringResource(R.string.backup_section)
        val sections = listOf(sectionDisplay, sectionBm, sectionEnergy, sectionExperiments, sectionLabData, sectionBackup)
        LaunchedEffect(Unit) {
            if (!atBackup) return@LaunchedEffect
            androidx.compose.runtime.snapshotFlow { listState.layoutInfo.totalItemsCount }.first { it > 0 }   // the sections are known then
            marks[sectionBackup]?.let { listState.scrollToItem(it) }
        }
        Column(Modifier.padding(pad)) {
        SectionNavBar(sections, marks, listState)
        LazyColumn(Modifier.weight(1f), state = listState, contentPadding = PaddingValues(bottom = 24.dp)) {
            var n = 0
            fun LazyListScope.it1(c: @Composable LazyItemScope.() -> Unit) { n++; item(content = c) }
            fun LazyListScope.itn(count: Int, c: @Composable LazyItemScope.(Int) -> Unit) { n += count; items(count, itemContent = c) }
            fun LazyListScope.mark(title: String) { marks[title] = n; it1 { SettingsSectionHeader(title) } }
            it1 {
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onPrivacy) { Text(stringResource(R.string.screens_privacy_title)) }
                    val x = LocalContext.current
                    if (Feedback.FORM.isNotEmpty()) OutlinedButton({ Feedback.open(x) }) { Text(stringResource(R.string.feedback_title)) }
                    OutlinedButton(onLicenses) { Text(stringResource(R.string.licenses_title)) }
                    OutlinedButton(onProfile) { Text(stringResource(R.string.profile_title)) }
                }
            }
            mark(sectionDisplay)
            it1 { LanguageSetting() }
            it1 { StartTabSetting() }
            it1 { AppLockSetting() }
            it1 {
                val x = LocalContext.current; val scope = rememberCoroutineScope()
                var weight by remember { mutableStateOf(BodyRepo.weightOn(x)) }
                SwitchRow(ChartMarks.on(x), stringResource(R.string.marks_setting), Modifier.padding(16.dp), style = MaterialTheme.typography.titleMedium) { ChartMarks.set(x, it) }
                SwitchRow(weight, stringResource(R.string.weight_setting), Modifier.padding(16.dp), stringResource(R.string.weight_setting_hint), MaterialTheme.typography.titleMedium) {
                    weight = it; BodyRepo.setWeight(x, it); scope.launch { BodyCache.clear(x) }   // the stored copy goes too
                }
                HorizontalDivider()
            }
            it1 { OutlinedButton(onDeleted, Modifier.padding(16.dp)) { Text(stringResource(R.string.deleted_title)) } }
            it1 {
                SwitchRow(prefs.ignoreLabChanges, stringResource(R.string.settings_ignore_lab_changes_title), Modifier.padding(16.dp),
                    stringResource(R.string.settings_ignore_lab_changes_hint), MaterialTheme.typography.titleMedium) { prefs.updateIgnoreLabChanges(it) }
                HorizontalDivider()
            }
            it1 {
                HorizontalDivider(Modifier.padding(top = 16.dp))
                Text(stringResource(R.string.settings_defaults_title), Modifier.asHeading().padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
                NumberSetting(stringResource(R.string.settings_recent_days_label), prefs.recentDays,
                    PrefsCore.DEFAULT_RECENT_DAYS, PrefsCore.RECENT_DAYS_RANGE, prefs::updateRecentDays)
                NumberSetting(stringResource(R.string.settings_heatmap_min_n_label), prefs.heatmapMinN,
                    PrefsCore.DEFAULT_HEATMAP_MIN_N, PrefsCore.HEATMAP_MIN_N_RANGE, prefs::updateHeatmapMinN)
                NumberSetting(stringResource(R.string.settings_baseline_months_label), prefs.baselineMonths,
                    PrefsCore.DEFAULT_BASELINE_MONTHS, PrefsCore.BASELINE_MONTHS_RANGE, prefs::updateBaselineMonths)
                OutlinedButton({ prefs.resetDefaults() }, Modifier.padding(16.dp)) {
                    Text(stringResource(R.string.settings_reset_all))
                }
            }
            it1 {
                Text(stringResource(R.string.settings_hidden_params_title), Modifier.asHeading().padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
                if (hidden.isEmpty()) {
                    Text(stringResource(R.string.settings_hidden_params_empty), Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            itn(hidden.size) { i ->
                val k = hidden[i]
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(byKey[k]?.let { displayName(it) } ?: k, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    TextButton({ prefs.unhide(k) }) { Text(stringResource(R.string.settings_unhide)) }
                }
            }
            it1 {
                Text(stringResource(R.string.settings_hidden_points_title), Modifier.asHeading().padding(start = 16.dp, top = 16.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.titleMedium)
                if (hiddenPts.isEmpty()) {
                    Text(stringResource(R.string.settings_hidden_points_empty), Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            itn(hiddenPts.size) { i ->
                val k = hiddenPts[i]
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(ValueEdit.hiddenLabel(k, byKey), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    TextButton({ prefs.unhidePoint(k) }) { Text(stringResource(R.string.settings_unhide)) }
                }
            }
            mark(sectionBm)
            it1 {
                NumberSetting(stringResource(R.string.settings_bristol_threshold_label), prefs.bristolThreshold,
                    PrefsCore.DEFAULT_BRISTOL_THRESHOLD, PrefsCore.BRISTOL_THRESHOLD_RANGE, prefs::updateBristolThreshold)
                SourcesLink(Modifier.padding(horizontal = 4.dp))
            }
            it1 {
                HorizontalDivider()
                Text(stringResource(R.string.settings_symptom_categories_title), Modifier.asHeading().padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.settings_symptom_defaults, LocalContext.current.let { x -> StoolDefaults.SYMPTOM_CATEGORIES.joinToString(", ") { StoolDefaults.label(x, it) } }), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            itn(prefs.symptomCategories.size) { i ->
                val c = prefs.symptomCategories[i]
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(c, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    TextButton({ prefs.removeSymptomCategory(c) }) { Text(stringResource(R.string.settings_remove)) }
                }
            }
            it1 { val x = LocalContext.current; CategoryAdder { n -> prefs.addSymptomCategory(n, StoolDefaults.SYMPTOM_CATEGORIES.map { StoolDefaults.label(x, it) }) } }
            it1 {
                OutlinedButton(onReminders, Modifier.padding(16.dp)) { Text(stringResource(R.string.reminder_manage)) }
                CalendarSetting()
                HorizontalDivider()
            }
            mark(sectionEnergy)
            it1 { EnergyCalibSettings() }
            mark(sectionExperiments)
            it1 { ExperimentalFeatureSettings() }
            mark(sectionLabData)
            if (loincCounts != null && onLoinc != null) it1 {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("LOINC", Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.settings_loinc_counts, loincCounts.first, loincCounts.second, loincCounts.third),
                        style = MaterialTheme.typography.bodyMedium)
                    if (loincProgress != null) Text(loincProgress, style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onLoinc) { Text(stringResource(R.string.settings_loinc_open)) }
                        TextButton({ showLoincNotice = true }) { Text(stringResource(R.string.settings_loinc_notice)) }
                    }
                    if (onBackfillPlan != null && onBackfillApply != null) {
                        OutlinedButton({
                            backfillBusy = true; backfillMsg = context.getString(R.string.settings_backfill_checking)
                            scope.launch {
                                try {
                                    val p = withContext(Dispatchers.Default) { onBackfillPlan() }
                                    if (p.count == 0) backfillMsg = context.getString(R.string.settings_backfill_nothing)
                                    else { backfillMsg = null; backfillPlan = p }
                                } catch (e: Exception) {
                                    backfillMsg = context.getString(R.string.settings_backfill_check_failed, e.message.toString())
                                } finally { backfillBusy = false }
                            }
                        }, enabled = !backfillBusy) { Text(stringResource(R.string.settings_backfill_check)) }
                        if (backfillMsg != null) Text(backfillMsg ?: "", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
            }
            if (loadBatches != null) {
                it1 {
                    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.settings_recent_batches_title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
                        if (logError != null) Text(stringResource(R.string.settings_log_error, logError.toString()),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (batches.isEmpty()) Text(stringResource(R.string.settings_recent_batches_empty), style = MaterialTheme.typography.bodyMedium)
                        if (batchMsg != null) Text(batchMsg ?: "", style = MaterialTheme.typography.bodySmall)
                    }
                }
                itn(minOf(batches.size, shownBatches)) { i ->
                    val b = batches[i]
                    BatchCard(b, b.id in expandedIds, !batchBusy,
                        onToggle = { expandedIds = if (b.id in expandedIds) expandedIds - b.id else expandedIds + b.id },
                        onDelete = { deleteTarget = b })
                }
                if (batches.size > shownBatches) it1 { TextButton({ shownBatches += 20 }, Modifier.padding(horizontal = 4.dp)) { Text(stringResource(R.string.settings_batches_more)) } }
                it1 { HorizontalDivider(Modifier.padding(top = 8.dp)) }
            }
            mark(sectionBackup)
            it1 { BackupSettings() }
        }
        }
    }
    val dt = deleteTarget
    if (dt != null && onDeleteBatch != null) {
        val n = dt.hcIds.size
        val csv = dt.csvName
        val what = when {
            n > 0 && csv != null -> pluralStringResource(R.plurals.settings_delete_hc_and_file, n, n, csv)
            n > 0 -> pluralStringResource(R.plurals.settings_delete_hc, n, n)
            else -> stringResource(R.string.settings_delete_file, csv.orEmpty())
        }
        val legacyText = pluralStringResource(R.plurals.settings_delete_legacy, n, n, dt.dateDdMmYyyy)
        AlertDialog(
            onDismissRequest = { if (!batchBusy) deleteTarget = null },
            title = { Text(stringResource(R.string.settings_delete_title)) },
            text = {
                val irreversible = if (n > 0) " " + stringResource(R.string.settings_delete_hc_irreversible) else ""
                val moved = if (dt.csvName != null) " " + stringResource(R.string.settings_delete_csv_moved) else ""
                if (dt.kind == "alt") Text(legacyText) else Text(what + irreversible + moved)
            },
            confirmButton = {
                TextButton({
                    batchBusy = true
                    scope.launch {
                        try {
                            batchMsg = onDeleteBatch(dt)
                            deleteTarget = null
                            batchReload++
                            onBatchDeleted()
                        } catch (e: Exception) {
                            val why = (e as? ImportLogException)?.parts?.joinResolved(context, " ") ?: e.message.toString()
                            batchMsg = context.getString(R.string.settings_delete_failed, why); deleteTarget = null
                        } finally { batchBusy = false }
                    }
                }, enabled = !batchBusy) { Text(stringResource(R.string.settings_delete)) }
            },
            dismissButton = { TextButton({ deleteTarget = null }, enabled = !batchBusy) { Text(stringResource(R.string.settings_cancel)) } },
        )
    }
    if (showLoincNotice) LoincNoticeDialog { showLoincNotice = false }
    val bp = backfillPlan
    if (bp != null && onBackfillApply != null) {
        AlertDialog(
            onDismissRequest = { if (!backfillBusy) backfillPlan = null },
            title = { Text(pluralStringResource(R.plurals.settings_backfill_title, bp.count, bp.count, bp.params)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    for ((n, c) in bp.perParam) Text("$n: $c", style = MaterialTheme.typography.bodyMedium)
                    Text(stringResource(R.string.settings_backfill_explanation),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton({
                    backfillBusy = true
                    scope.launch {
                        try {
                            val (ok, failed) = onBackfillApply(bp)
                            backfillMsg = if (failed.isEmpty()) context.resources.getQuantityString(R.plurals.settings_backfill_done, ok, ok)
                                else context.resources.getQuantityString(R.plurals.settings_backfill_partial, ok, ok, failed.size, failed.first())
                            backfillPlan = null
                            onBackfillDone()
                        } catch (e: Exception) {
                            backfillMsg = context.getString(R.string.settings_backfill_failed, e.message.toString()); backfillPlan = null
                        } finally { backfillBusy = false }
                    }
                }, enabled = !backfillBusy) { Text(stringResource(R.string.settings_backfill_apply)) }
            },
            dismissButton = { TextButton({ backfillPlan = null }, enabled = !backfillBusy) { Text(stringResource(R.string.settings_cancel)) } },
        )
    }
}

@Composable
private fun BatchCard(b: Batch, expanded: Boolean, canDelete: Boolean, onToggle: () -> Unit, onDelete: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
        Text(if (b.kind == "alt") {
            val n = b.items.size
            val lab = b.lab.ifBlank { stringResource(R.string.settings_batch_lab_unknown) }
            pluralStringResource(R.plurals.settings_batch_legacy, n, b.dateDdMmYyyy, lab, n)
        } else ImportLogCore.title(b).text(LocalContext.current.resources), style = MaterialTheme.typography.bodyMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onToggle) { Text(stringResource(if (expanded) R.string.settings_batch_hide_values else R.string.settings_batch_show_values)) }
            TextButton(onDelete, enabled = canDelete) { Text(stringResource(R.string.settings_delete)) }
        }
        if (expanded) {
            for (x in b.items) Text(ImportLogCore.itemLine(x), Modifier.padding(start = 8.dp), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun CategoryAdder(onAdd: (String) -> Boolean) {
    var text by remember { mutableStateOf("") }
    var failed by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { text = it.take(PrefsCore.MAX_CATEGORY_LENGTH); failed = false },
            modifier = Modifier.weight(1f), label = { Text(stringResource(R.string.settings_new_category)) }, singleLine = true, isError = failed,
            supportingText = if (failed) ({ Text(stringResource(R.string.settings_category_invalid)) }) else null,
        )
        TextButton({ if (onAdd(text)) { text = ""; failed = false } else failed = true }, enabled = text.isNotBlank()) {
            Text(stringResource(R.string.settings_add))
        }
    }
}

@Composable
private fun ExperimentalFeatureSettings() {
    val context = LocalContext.current
    val preferences = remember(context) { ExperimentalFeaturePrefs(context) }
    var forceAnchorEnabled by remember(preferences) {
        mutableStateOf(preferences.enabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER))
    }
    var usePaddleEnabled by remember(preferences) {
        mutableStateOf(preferences.enabled(ExperimentalFeature.EXPERIMENTAL_PADDLE_OCR))
    }
    var debugEnabled by remember(preferences) { mutableStateOf(preferences.enabled(ExperimentalFeature.DEBUG_TOOLS)) }

    Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.settings_experimental_title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.settings_experimental_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SwitchRow(forceAnchorEnabled, stringResource(R.string.settings_anchor_parser_title), hint = stringResource(R.string.settings_anchor_parser_hint)) {
            preferences.setEnabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER, it); forceAnchorEnabled = it
        }
        SwitchRow(debugEnabled, stringResource(R.string.settings_debug_title), hint = stringResource(R.string.settings_debug_hint)) {
            preferences.setEnabled(ExperimentalFeature.DEBUG_TOOLS, it); debugEnabled = it
        }
    }
    HorizontalDivider()
}

@Composable
private fun NumberSetting(label: String, value: Int, default: Int, range: IntRange, onChange: (Int) -> Unit) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    val parsed = text.toIntOrNull()
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text,
            onValueChange = { t ->
                text = t.filter { it.isDigit() }.take(5)
                text.toIntOrNull()?.let { if (it in range) onChange(it) }
            },
            modifier = Modifier.weight(1f),
            label = { Text(label) },
            supportingText = { Text(stringResource(R.string.settings_number_hint, default, range.first, range.last)) },
            isError = parsed == null || parsed !in range,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        TextButton({ onChange(default); text = default.toString() }, enabled = value != default || text != default.toString()) {
            ButtonFor(stringResource(R.string.settings_reset), label)
        }
    }
}

@Composable
private fun SettingsSectionHeader(title: String) {
    Text(title, Modifier.asHeading().fillMaxWidth().padding(start = 16.dp, top = 24.dp, bottom = 4.dp),
        style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary)
}
