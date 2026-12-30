@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.AssistChip
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private const val HINT_MS = 12_000L
private const val MAX_LIST = 150

private data class Confirm(val id: String, val bristol: Int, val time: Long, val zone: String, val blood: Boolean, val token: Long, val mucus: Boolean = false,
                           val extras: StoolExtras = StoolExtras())

private sealed class ListRow {
    data class Header(val text: String) : ListRow()
    data class Stool(val e: StoolEntry) : ListRow()
    data class Symptom(val e: SymptomEntry) : ListRow()
    data class Tired(val e: FatigueEntry) : ListRow()
    data class Mark(val day: LocalDate, val kind: String) : ListRow()
}

private fun fmtAt(time: Long, zone: String, f: DateTimeFormatter): String =
    f.format(Instant.ofEpochMilli(time).atZone(zoneOrDefault(zone)))

/** Newest first, grouped by day (header dd.MM.yyyy), at most [MAX_LIST] entries. */
private fun buildRows(stools: List<StoolEntry>, symptoms: List<SymptomEntry>, marks: DayMarks, fatigue: List<FatigueEntry>, symptomSection: Boolean): List<ListRow> {
    val out = ArrayList<ListRow>()
    var last: LocalDate? = null
    val entries = if (!symptomSection) stools.map { StoolStats.localDate(it.time, it.zoneId) to ListRow.Stool(it) } + marks.noStool.map { it to ListRow.Mark(it, DayMark.NO_STOOL) }
        else symptoms.map { StoolStats.localDate(it.time, it.zoneId) to ListRow.Symptom(it) } + fatigue.map { it.day to ListRow.Tired(it) } + marks.symptomFree.map { it to ListRow.Mark(it, DayMark.SYMPTOM_FREE) }
    for ((d, r) in entries.sortedByDescending { it.first }.take(MAX_LIST)) {
        if (d != last) { out.add(ListRow.Header(DATE_LONG.format(d))); last = d }
        out.add(r)
    }
    return out
}

/** One page of the tab “Tracking”: bowel movements or symptoms, each with the sections record, course and recent entries. */
@Composable
fun StoolPage(symptomPage: Boolean) {
    val ctx = LocalContext.current
    val store = remember { StoolStore(ctx) }
    val prefs = remember { UserPrefs(ctx) }
    var hasTree by remember { mutableStateOf(CsvMirror.hasTree(ctx)) }
    val today by rememberToday()
    val uiPrefs = remember { ctx.getSharedPreferences("ui", android.content.Context.MODE_PRIVATE) }
    // The selected scale (day/week/month) is kept across app restarts
    var period by remember {
        mutableStateOf(StoolPeriod.values().firstOrNull { it.name == uiPrefs.getString("stool_period", null) } ?: StoolPeriod.WEEK)
    }
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var showMore by rememberSaveable { mutableStateOf(false) }
    var editStool by rememberSaveable { mutableStateOf<StoolEntry?>(null) }
    var symCat by rememberSaveable { mutableStateOf<String?>(null) }
    var addFatigue by rememberSaveable { mutableStateOf(false) }
    var editFatigue by rememberSaveable { mutableStateOf<FatigueEntry?>(null) }
    var editSym by rememberSaveable { mutableStateOf<SymptomEntry?>(null) }

    // Notice after a tap on the widget: the permission is asked for only on the card below the entries (Android 13+)
    val needsNotifPerm = Build.VERSION.SDK_INT >= 33 &&
        ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    var notifGranted by remember { mutableStateOf(!needsNotifPerm) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                notifGranted = Build.VERSION.SDK_INT < 33 ||
                    ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
                hasTree = CsvMirror.hasTree(ctx)
                // After reinstall/folder selection: read and sync the CSV in the sync folder (stool, symptoms, flares, HRV)
                if (hasTree) CsvMirror.schedule(ctx)
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { notifGranted = it }

    // On opening, sync with the CSV in the sync folder (restore, second device)
    LaunchedEffect(Unit) { withContext(Dispatchers.IO) { store.syncNow() } }
    val confirmToken = confirm?.token
    LaunchedEffect(confirmToken) {
        if (confirmToken != null) { delay(HINT_MS); if (confirm?.token == confirmToken) confirm = null }
    }
    val fatigue = Fatigue.LIST.entries(ctx)
    // A snackbar stays visible wherever the list is scrolled to
    fun offerUndo(undo: () -> Unit) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val r = snack.showSnackbar(ctx.getString(R.string.stool_ui_deleted), actionLabel = ctx.getString(R.string.stool_ui_undo), duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) undo()
        }
    }
    fun delete(stool: Boolean, id: String) {
        if (if (stool) store.delete(id) else store.deleteSymptom(id)) offerUndo { if (stool) store.undoDelete(id) else store.undoDeleteSymptom(id) }
    }
    fun setMark(m: ListRow.Mark, on: Boolean): Boolean {
        val err = DayMark.set(ctx, m.day, m.kind, on) ?: return true
        Toast.makeText(ctx, err.resolve(ctx), Toast.LENGTH_LONG).show(); return false
    }
    fun failed(e: UiText?): Boolean { if (e != null) Toast.makeText(ctx, e.resolveNested(ctx), Toast.LENGTH_LONG).show(); return e != null }
    fun deleteFatigue(e: FatigueEntry) { if (!failed(Fatigue.LIST.delete(ctx, e.id))) offerUndo { failed(Fatigue.LIST.undoDelete(ctx, e.id)) } }
    fun saveFatigue(day: LocalDate, level: Int) { if (fatigue.none { it.day == day && it.level == level }) failed(Fatigue.LIST.put(ctx, Fatigue.of(day, level))) }
    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            CsvMirror.setTree(ctx, uri)
            hasTree = CsvMirror.hasTree(ctx)
            if (hasTree) CsvMirror.schedule(ctx)
        }
    }

    val stools = store.stools
    val symptoms = store.symptoms
    val threshold = prefs.bristolThreshold
    val markEntries = DayMark.LIST.entries(ctx)
    val marks = remember(markEntries, stools, symptoms, fatigue) { DayMarks.of(markEntries, stools, symptoms, fatigue) }
    val stoolDays = remember(stools) { stools.mapTo(HashSet()) { StoolStats.localDate(it.time, it.zoneId) } }
    val symptomDays = remember(stools, symptoms, fatigue) { symptoms.mapTo(HashSet()) { StoolStats.localDate(it.time, it.zoneId) }.also { it += FindingDays.of(stools, symptoms).any; it += Fatigue.daysWith(fatigue) } }
    val stats = remember(stools, symptoms, marks, fatigue, period, threshold, today) {
        val all = StoolStats.aggregate(stools, symptoms, period, today, threshold, marks = marks, fatigue = fatigue)
        // The time range starts at the first entry; without entries the list stays empty
        val zone = ZoneId.systemDefault()
        val first = (stools.filter { !it.deleted }.map { it.time } + symptoms.filter { !it.deleted }.map { it.time }).minOrNull()
        val firstDay = (listOfNotNull(first?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }) + marks.noStool + marks.symptomFree + fatigue.map { it.day }).minOrNull()
        if (firstDay == null) emptyList() else {
            val d = firstDay
            val from = StoolStats.periodStart(d, period)
            all.filter { !it.start.isBefore(from) }
        }
    }
    val allCats = prefs.allSymptomCategories
    val shownCats = remember(stats, allCats) {
        val seen = stats.flatMap { it.symptoms.keys }.toSet()
        (allCats + seen.filter { it !in allCats }).filter { it in seen }
    }
    val rows = remember(stools, symptoms, marks, fatigue, symptomPage) { buildRows(stools, symptoms, marks, fatigue, symptomPage) }

    fun quick(b: Int) {
        val e = store.addNow(b)
        confirm = Confirm(e.id, b, e.time, e.zoneId, false, System.nanoTime())
    }

    Scaffold(
        // The confirmation lies above the list: nothing below the buttons moves when it appears or goes
        snackbarHost = {
            Column {
                confirm?.let { c -> ConfirmBar(c, store) { confirm = it } }
                SnackbarHost(snack)
            }
        },
    ) { pad ->
        LazyColumn(Modifier.padding(pad).padding(horizontal = 16.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item { SectionTitle(R.string.stool_ui_section_record, first = true) }
            if (!symptomPage) item {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (b in 1..7) {
                        val desc = StoolNotificationText.buttonDescription(b).resolve(ctx)
                        Button({ quick(b) }, Modifier.weight(1f).heightIn(min = 52.dp).semantics { contentDescription = desc }, shape = RoundedCornerShape(14.dp), contentPadding = PaddingValues(0.dp)) {
                            Text("$b", Modifier.unspoken(), style = MaterialTheme.typography.headlineSmall)
                        }
                    }
                }
                Text(stringResource(R.string.stool_ui_quick_hint), Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ showMore = true }) { Text(stringResource(R.string.stool_ui_more)) }
                    BristolHelpLink()
                }
            } else item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (c in allCats) AssistChip({ if (c == Fatigue.CATEGORY) addFatigue = true else symCat = c },
                    colors = AssistChipDefaults.assistChipColors(labelColor = MaterialTheme.colorScheme.onSurfaceVariant),   // opens a form, nothing is chosen here
                    label = { Text(if (c == Fatigue.CATEGORY) StoolDefaults.label(ctx, c) else StoolDefaults.entryLabel(ctx, c)) }) }
                CheckInButton()
            }
            item {
                (CsvMirror.status ?: store.saveError)?.let { Text(it.joinResolved(ctx), Modifier.announced().padding(top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                if (symptomPage) DayMarkButtons(DayMark.SYMPTOM_FREE, today, marks.symptomFree, symptomDays) else DayMarkButtons(DayMark.NO_STOOL, today, marks.noStool, stoolDays)
            }
            item { SectionTitle(R.string.stool_ui_section_course) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (p in StoolPeriod.values()) FilterChip(period == p, { period = p; uiPrefs.edit().putString("stool_period", p.name).apply() }, label = { Text(stringResource(p.labelRes)) })
                }
                Text(stringResource(R.string.stool_ui_days_note),
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (stats.isEmpty()) item {
                Text(stringResource(R.string.stool_ui_no_entries_period), Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else if (!symptomPage) {
                item {
                    ChartTitle(stringResource(R.string.stool_ui_consistency_title), stringResource(R.string.stool_ui_consistency_sub, threshold))
                    BristolChart(stats, period, threshold, entries = stools)
                    ChartTitle(
                        stringResource(R.string.stool_ui_per_day_title),
                        stringResource(R.string.stool_ui_per_day_sub, threshold) + if (period != StoolPeriod.DAY) " " + stringResource(R.string.stool_ui_band_note) else "",
                    )
                    CountChart(stats, period)
                    MarksLegend()
                }
                if (period != StoolPeriod.DAY) {
                    item { ChartTitle(stringResource(R.string.stool_ui_numbers)) }
                    items(stats.size) { i ->
                        val s = stats[stats.size - 1 - i]
                        Column(Modifier.fillMaxWidth().asOneBlock().padding(vertical = 3.dp)) {
                            Text("${periodTitle(s, period)} · ${s.daysLabel.text()}", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if (s.recordedDays == 0) stringResource(R.string.stool_ui_not_recorded) else
                                    (if (s.meanBristol == null) "" else stringResource(R.string.stool_ui_mean_bristol, stoolDe1(s.meanBristol)) + (s.sdBristol?.let { " ± ${stoolDe1(it)}" } ?: "") + " · ") +
                                        stringResource(R.string.stool_ui_bm_per_day, stoolDe1(s.stoolsPerRecordedDay ?: 0.0)) +
                                        " · " + stringResource(R.string.stool_ui_high_per_day, stoolDe1(s.highPerRecordedDay ?: 0.0), threshold) +
                                        (if (s.bloodDays > 0) " · " + pluralStringResource(R.plurals.stool_ui_blood_days, s.bloodDays, s.bloodDays) else "") +
                                        (if (s.mucusDays > 0) " · " + pluralStringResource(R.plurals.stool_ui_mucus_days, s.mucusDays, s.mucusDays) else ""),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            } else {
                item {
                    ChartTitle(stringResource(R.string.stool_ui_dots_title), stringResource(R.string.stool_ui_dots_sub))
                    SymptomDotChart(stats, period, shownCats)
                    MarksLegend()
                    if (stats.any { it.fatigue == 0 }) Text(stringResource(R.string.fatigue_circle), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (shownCats.isEmpty() && stats.none { it.fatigue != null } && stats.none { it.bloodDays + it.mucusDays > 0 }) Text(stringResource(R.string.stool_ui_no_symptoms), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                SectionTitle(R.string.stool_ui_recent_entries)
                if (rows.isEmpty()) Text(stringResource(R.string.stool_ui_no_entries), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
                else Text(stringResource(R.string.stool_ui_tap_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(rows.size) { i ->
                when (val r = rows[i]) {
                    is ListRow.Header -> Text(r.text, Modifier.asHeading().padding(top = 10.dp, bottom = 2.dp), style = MaterialTheme.typography.titleSmall)
                    is ListRow.Stool -> EntryRow(
                        fmtAt(r.e.time, r.e.zoneId, TIME_FMT),
                        stringResource(R.string.stool_ui_bristol_value, r.e.bristol) + (if (r.e.blood) " · " + stringResource(R.string.stool_ui_blood) else "") + (if (r.e.mucus) " · " + stringResource(R.string.stool_ui_mucus) else "") + r.e.extras.text() + (if (r.e.note.isNotBlank()) " · ${r.e.note}" else ""),
                        onClick = { editStool = r.e },
                        onDelete = { delete(true, r.e.id) },
                    )
                    is ListRow.Mark -> DayMarkRow(r.kind) { if (setMark(r, false)) offerUndo { setMark(r, true) } }
                    is ListRow.Tired -> EntryRow("", stringResource(R.string.fatigue_scale) + ": " + stringResource(Fatigue.levelRes(r.e.level)),
                        onClick = { editFatigue = r.e }, onDelete = { deleteFatigue(r.e) })
                    is ListRow.Symptom -> EntryRow(
                        fmtAt(r.e.time, r.e.zoneId, TIME_FMT),
                        "${StoolDefaults.entryLabel(ctx, r.e.category)} · " + stringResource(R.string.stool_ui_intensity_value, r.e.intensity) + (if (r.e.note.isNotBlank()) " · ${r.e.note}" else ""),
                        onClick = { editSym = r.e },
                        onDelete = { delete(false, r.e.id) },
                    )
                }
            }
            if (!notifGranted && !symptomPage) item {
                Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.stool_ui_notif_hint), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) }) { Text(stringResource(R.string.stool_ui_allow)) }
                    }
                }
            }
            if (!hasTree) item {
                Card(Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.stool_ui_no_folder_title), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.stool_ui_no_folder_text),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton({ treePicker.launch(null) }) { Text(stringResource(R.string.import_choose_folder)) }
                    }
                }
            }
        }
    }

    if (showMore) StoolEntryDialog(null, { showMore = false }, { t, z, b, blood, mucus, extras, note ->
        store.add(b, blood, note, t, z, mucus = mucus, extras = extras); showMore = false
    }, null)
    val es = editStool
    if (es != null) StoolEntryDialog(es, { editStool = null }, { t, z, b, blood, mucus, extras, note ->
        store.update(es.copy(time = t, zoneId = z, bristol = b, blood = blood, mucus = mucus, extras = extras, note = note)); editStool = null
    }, { delete(true, es.id); editStool = null })
    val sc = symCat
    if (sc != null) SymptomDialog(sc, null, { symCat = null }, { t, z, n, note ->
        store.addSymptom(sc, n, note, t, z); symCat = null
    }, null)
    if (addFatigue) FatigueDialog(null, Fatigue.perDay(fatigue), { addFatigue = false }, null) { d, l -> saveFatigue(d, l); addFatigue = false }
    editFatigue?.let { e -> FatigueDialog(e, Fatigue.perDay(fatigue), { editFatigue = null }, { deleteFatigue(e); editFatigue = null }) { d, l -> saveFatigue(d, l); editFatigue = null } }
    val esy = editSym
    if (esy != null) SymptomDialog(esy.category, esy, { editSym = null }, { t, z, n, note ->
        store.updateSymptom(esy.copy(time = t, zoneId = z, intensity = n, note = note)); editSym = null
    }, { delete(false, esy.id); editSym = null })
}

@Composable
private fun SectionTitle(@StringRes text: Int, first: Boolean = false) = Column {
    if (!first) HorizontalDivider(Modifier.padding(top = 20.dp))
    Text(stringResource(text), Modifier.padding(top = 16.dp, bottom = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun EntryRow(time: String, text: String, onClick: () -> Unit, onDelete: () -> Unit) = EntryItem(onClick, onDelete) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(time, Modifier.widthIn(min = 56.dp).padding(end = 4.dp), style = MaterialTheme.typography.bodyMedium)
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    }
}

/** The entry just saved with one tap: a few seconds to add details or to undo it. */
@Composable
private fun ConfirmBar(c: Confirm, store: StoolStore, onChange: (Confirm?) -> Unit) {
    Card(Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.stool_ui_saved_at, c.bristol, fmtAt(c.time, c.zone, TIME_FMT)) +
                (if (c.blood) " · " + stringResource(R.string.stool_ui_with_blood) else "") + (if (c.mucus) " · " + stringResource(R.string.stool_ui_with_mucus) else "") + c.extras.text(),
                style = MaterialTheme.typography.bodyMedium)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                @Composable fun action(label: Int, onClick: () -> Unit) =
                    TextButton(onClick, contentPadding = PaddingValues(horizontal = 8.dp)) { Text(stringResource(label)) }
                // Every tap restarts the time the bar stays visible
                fun changed(n: Confirm) = onChange(n.copy(token = System.nanoTime()))
                @Composable fun extra(label: Int, x: StoolExtras) = action(label) { if (store.setExtras(c.id, x)) changed(c.copy(extras = x)) }
                if (!c.blood) action(R.string.stool_ui_add_blood) { if (store.setBlood(c.id, true)) changed(c.copy(blood = true)) }
                if (!c.mucus) action(R.string.stool_ui_add_mucus) { if (store.setMucus(c.id, true)) changed(c.copy(mucus = true)) }
                if (c.extras.night != true) extra(R.string.diary_add_night, c.extras.copy(night = true))
                if (c.extras.urgent != true) extra(R.string.diary_add_urgent, c.extras.copy(urgent = true))
                if (c.extras.late != true) extra(R.string.diary_add_late, c.extras.copy(late = true))
                action(R.string.stool_ui_undo) { store.undo(c.id); onChange(null) }
            }
        }
    }
}

/** Date and time; the pickers take the place of the surrounding [PickerSwap] dialog. */
@Composable
private fun DateTimeFields(date: LocalDate, time: LocalTime, onDate: (LocalDate) -> Unit, onTime: (LocalTime) -> Unit) {
    val pickDate = pickerOpener { close -> DatePick(date, close, onDate) }
    val pickTime = pickerOpener { close -> TimePick(time, close, onTime) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(pickDate) { Text(DATE_LONG.format(date)) }
        OutlinedButton(pickTime) { Text(TIME_FMT.format(time)) }
        val today = LocalDate.now(); val yesterday = today.minusDays(1)
        FilterChip(date == yesterday, { onDate(if (date == yesterday) today else yesterday) }, label = { Text(stringResource(R.string.diary_yesterday)) })
    }
}

/** Date/time in the entry's zone; without a change the original timestamp (incl. seconds) is kept. */
private fun pickedMillis(initial: Long?, zone: ZoneId, date: LocalDate, time: LocalTime, origDate: LocalDate, origTime: LocalTime): Long =
    if (initial != null && date == origDate && time == origTime) initial
    else date.atTime(time).atZone(zone).toInstant().toEpochMilli()

@Composable
private fun StoolEntryDialog(
    initial: StoolEntry?, onDismiss: () -> Unit,
    onSave: (time: Long, zone: String, bristol: Int, blood: Boolean, mucus: Boolean, extras: StoolExtras, note: String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val zoneId = initial?.zoneId?.takeIf { it.isNotBlank() } ?: ZoneId.systemDefault().id
    val zone = zoneOrDefault(zoneId)
    val start = (if (initial != null) Instant.ofEpochMilli(initial.time) else Instant.now()).atZone(zone)
    val origDate = start.toLocalDate()
    val origTime = LocalTime.of(start.hour, start.minute)
    var date by rememberSaveable { mutableStateOf(origDate) }
    var time by rememberSaveable { mutableStateOf(origTime) }
    var bristol by rememberSaveable { mutableStateOf(initial?.bristol) }   // nothing preselected: a type nobody chose must not be saved
    var blood by rememberSaveable { mutableStateOf(initial?.blood ?: false) }
    var mucus by rememberSaveable { mutableStateOf(initial?.mucus ?: false) }
    var extras by rememberSaveable { mutableStateOf(initial?.extras ?: StoolExtras()) }
    var note by rememberSaveable { mutableStateOf(initial?.note ?: "") }
    val leave = rememberLeave(rememberChanged(date, time, bristol, blood, mucus, extras, note), onDismiss)
    PickerSwap { AlertDialog(
        onDismissRequest = leave,
        properties = DialogProperties(dismissOnClickOutside = false),   // a tap beside it must not lose the input
        title = { Text(if (initial == null) stringResource(R.string.stool_ui_record_bm) else stringResource(R.string.stool_ui_edit_bm)) },
        text = {
            LeaveColumn(leave) {
                DateTimeFields(date, time, { date = it }, { time = it })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.stool_ui_bristol_type), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    BristolHelpLink()
                }
                stringResource(R.string.stool_ui_bristol_type).let { name -> StepRow(StoolDefaults.BRISTOL_RANGE.toList(), bristol, { "$name $it" }) { bristol = it } }
                // Keeps its line once a type is chosen, so that nothing moves under the finger
                Text(stringResource(R.string.stool_ui_bristol_needed), if (bristol == null) Modifier else Modifier.alpha(0f).unspoken(), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                CheckRow(blood, stringResource(R.string.stool_ui_blood), style = MaterialTheme.typography.bodyLarge) { blood = it }
                CheckRow(mucus, stringResource(R.string.stool_ui_mucus), style = MaterialTheme.typography.bodyLarge) { mucus = it }
                StoolExtrasFields(extras) { extras = it }
                OutlinedTextField(note, { note = it.take(500) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.stool_ui_note)) }, maxLines = 3)
            }
        },
        confirmButton = {
            TextButton({ bristol?.let { onSave(pickedMillis(initial?.time, zone, date, time, origDate, origTime), zoneId, it, blood, mucus, extras, note.trim()) } }, enabled = bristol != null) { Text(stringResource(R.string.stool_ui_save)) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.stool_ui_delete)) }
                TextButton(onDismiss) { Text(stringResource(R.string.stool_ui_cancel)) }
            }
        },
    ) }
}

@Composable
private fun SymptomDialog(
    category: String, initial: SymptomEntry?, onDismiss: () -> Unit,
    onSave: (time: Long, zone: String, intensity: Int, note: String) -> Unit,
    onDelete: (() -> Unit)?,
) {
    val zoneId = initial?.zoneId?.takeIf { it.isNotBlank() } ?: ZoneId.systemDefault().id
    val zone = zoneOrDefault(zoneId)
    val start = (if (initial != null) Instant.ofEpochMilli(initial.time) else Instant.now()).atZone(zone)
    val origDate = start.toLocalDate()
    val origTime = LocalTime.of(start.hour, start.minute)
    var date by rememberSaveable { mutableStateOf(origDate) }
    var time by rememberSaveable { mutableStateOf(origTime) }
    var intensity by rememberSaveable { mutableStateOf(initial?.intensity ?: 1) }
    var note by rememberSaveable { mutableStateOf(initial?.note ?: "") }
    val labels = listOf(stringResource(R.string.stool_ui_level_1), stringResource(R.string.stool_ui_level_2), stringResource(R.string.stool_ui_level_3))
    val leave = rememberLeave(rememberChanged(date, time, intensity, note), onDismiss)
    PickerSwap { AlertDialog(
        onDismissRequest = leave,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(StoolDefaults.entryLabel(LocalContext.current, category)) },
        text = {
            LeaveColumn(leave) {
                Text(stringResource(R.string.stool_ui_intensity), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in 1..3) FilterChip(intensity == k, { intensity = k }, label = { Text(labels[k - 1]) })
                }
                DateTimeFields(date, time, { date = it }, { time = it })
                OutlinedTextField(note, { note = it.take(500) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.stool_ui_note)) }, maxLines = 3)
            }
        },
        confirmButton = {
            TextButton({ onSave(pickedMillis(initial?.time, zone, date, time, origDate, origTime), zoneId, intensity, note.trim()) }) { Text(stringResource(R.string.stool_ui_save)) }
        },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.stool_ui_delete)) }
                TextButton(onDismiss) { Text(stringResource(R.string.stool_ui_cancel)) }
            }
        },
    ) }
}
