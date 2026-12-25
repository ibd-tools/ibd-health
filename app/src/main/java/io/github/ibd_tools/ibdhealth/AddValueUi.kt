package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/** Newly entered value (not yet saved). */
data class NewValue(val row: BefundRow, val lab: String, val dateDdMmYyyy: String)

/** Pure helpers (no Android) for the dialog. */
object AddValueHelp {
    private val FMT = DateTimeFormatter.ofPattern("dd.MM.uuuu").withResolverStyle(ResolverStyle.STRICT)

    fun format(d: LocalDate): String = d.format(FMT)

    fun parse(s: String): LocalDate? = try { LocalDate.parse(s.trim(), FMT) } catch (e: Exception) { null }

    /** Milliseconds at 00:00 UTC, as used by the Material3 DatePicker. */
    fun toPickerMillis(d: LocalDate): Long = d.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

    fun fromPickerMillis(ms: Long): LocalDate = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()

    /** Preselection: lab of the newest point, else [initialLab], else the first; spelling taken from [labs] (by labKey). */
    fun defaultLab(series: LabSeries?, initialLab: String?, labs: List<String>): String {
        val wanted = series?.points?.lastOrNull { !it.lab.isNullOrBlank() }?.lab ?: initialLab
        if (!wanted.isNullOrBlank()) {
            val k = Stats.labKey(wanted)
            return labs.firstOrNull { Stats.labKey(it) == k } ?: wanted
        }
        return labs.firstOrNull().orEmpty()
    }

    /** Hit list of the parameter search (substring, case-insensitive), at most [limit]. */
    fun filterNames(names: List<String>, query: String, limit: Int = 30): List<String> {
        val q = query.trim()
        return (if (q.isEmpty()) names else names.filter { it.contains(q, ignoreCase = true) }).take(limit)
    }

    /** Only a parameter name known exactly as written may be accepted (no free text). */
    fun isKnown(param: String, names: List<String>): Boolean = param.isNotEmpty() && names.contains(param)

    /** Known unit of a parameter from the mapping (preferring the entry with factor 1), else empty. */
    fun knownUnit(matcher: ParamMatcher, ziel: String): String {
        val c = matcher.mapping.filter { it.ziel == ziel && it.labUnit.isNotBlank() }
        return (c.firstOrNull { it.faktor == 1.0 } ?: c.firstOrNull())?.labUnit.orEmpty()
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddValueDialog(
    series: LabSeries?,
    parameterNames: List<String>,
    labs: List<String>,
    matcher: ParamMatcher,
    categories: List<String>,
    allSeries: List<LabSeries>,
    onNewLab: (String) -> Unit = {},
    onSubmit: (NewValue) -> Unit,
    onDismiss: () -> Unit,
    initialDate: String? = null,
    initialLab: String? = null,
    onParamsChanged: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val labStore = remember { LabStore(ctx) }
    val paramStore = remember { UserParamStore(ctx) }
    var extraLabs by remember { mutableStateOf(listOf<String>()) }
    var extraParams by remember { mutableStateOf(listOf<UserParam>()) }
    val allLabs = (labs + extraLabs).distinctBy { Stats.labKey(it) }
    val allNames = (parameterNames + extraParams.map { it.name }).distinct()

    var date by remember { mutableStateOf(initialDate ?: AddValueHelp.format(LocalDate.now())) }
    var lab by remember { mutableStateOf(AddValueHelp.defaultLab(series, initialLab, labs)) }
    var param by remember { mutableStateOf(series?.name.orEmpty()) }
    var query by remember { mutableStateOf("") }
    var wert by remember { mutableStateOf("") }
    val first = remember { ManualEntry.prefill(series, AddValueHelp.defaultLab(series, initialLab, labs)) }
    var unit by remember { mutableStateOf(first.unit) }
    var ref by remember { mutableStateOf(first.referenz) }
    var unitEdited by remember { mutableStateOf(false) }
    var refEdited by remember { mutableStateOf(false) }
    var labMenu by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }
    var showNewLab by remember { mutableStateOf(false) }
    var showNewParam by remember { mutableStateOf(false) }

    fun effectiveSeries(p: String): LabSeries? = series ?: allSeries.firstOrNull { it.name == p }

    fun reprefill(p: String, l: String) {
        val pf = ManualEntry.prefill(effectiveSeries(p), l)
        if (!unitEdited) unit = pf.unit.ifBlank { AddValueHelp.knownUnit(matcher, p) }
        if (!refEdited) ref = pf.referenz
    }

    val ziel = param
    val paramOk = series != null || AddValueHelp.isKnown(param, allNames)
    val err = if (!paramOk) stringResource(R.string.add_value_error_choose_param) else ManualEntry.validate(wert, date)?.let { stringResource(it) }
    val flag = if (wert.isBlank()) "" else ManualEntry.buildRow(ziel, wert, unit, ref, lab, date).flag
    val flagText = when (flag) { "+" -> stringResource(R.string.add_value_flag_high); "-", "−" -> stringResource(R.string.add_value_flag_low); else -> if (wert.isBlank()) "" else stringResource(R.string.add_value_flag_normal) }
    val errColor = MaterialTheme.colorScheme.error

    // One dialog at a time: a picker or a sub-form takes the place of this one, the entered values stay
    if (!showPicker && !showNewLab && !showNewParam) AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.add_value_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    OutlinedTextField(date, { date = it }, label = { Text(stringResource(R.string.add_value_date_label)) }, singleLine = true,
                        modifier = Modifier.weight(1f))
                    TextButton({ showPicker = true }) { Text(stringResource(R.string.add_value_pick_date)) }
                }
                Box {
                    OutlinedButton({ labMenu = true }, Modifier.fillMaxWidth()) {
                        Text(if (lab.isEmpty()) stringResource(R.string.add_value_choose_lab) else stringResource(R.string.add_value_lab_selected, lab))
                    }
                    DropdownMenu(labMenu, { labMenu = false }) {
                        allLabs.forEach { l ->
                            DropdownMenuItem(text = { Text(l) }, onClick = {
                                lab = l; labMenu = false; reprefill(param, l)
                            })
                        }
                        DropdownMenuItem(text = { Text(stringResource(R.string.add_value_new_lab)) }, onClick = { labMenu = false; showNewLab = true })
                    }
                }
                if (series != null) {
                    Text(stringResource(R.string.add_value_param_fixed, series.name), style = MaterialTheme.typography.bodyMedium)
                } else {
                    OutlinedTextField(query, { query = it; if (it != param) param = "" },
                        label = { Text(if (param.isNotEmpty()) stringResource(R.string.add_value_param_chosen) else stringResource(R.string.add_value_param_search)) },
                        singleLine = true, modifier = Modifier.fillMaxWidth())
                    if (param.isEmpty()) {
                        val hits = AddValueHelp.filterNames(allNames, query)
                        if (hits.isEmpty()) {
                            Text(stringResource(R.string.add_value_no_param_match), style = MaterialTheme.typography.bodySmall)
                        } else {
                            Column(Modifier.fillMaxWidth().heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                                hits.forEach { n ->
                                    Text(n, Modifier.fillMaxWidth().clickable { param = n; query = n; reprefill(n, lab) }
                                        .padding(vertical = 8.dp, horizontal = 8.dp),
                                        style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                    TextButton({ showNewParam = true }) { Text(stringResource(R.string.add_value_new_param)) }
                }
                OutlinedTextField(wert, { wert = it }, label = { Text(stringResource(R.string.add_value_value_label)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(unit, { unit = it; unitEdited = true }, label = { Text(stringResource(R.string.add_value_unit_label)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                OutlinedTextField(ref, { ref = it; refEdited = true }, label = { Text(stringResource(R.string.add_value_reference_label)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                if (flagText.isNotEmpty()) Text(stringResource(R.string.add_value_rating, flagText), style = MaterialTheme.typography.bodySmall)
                if (err != null && wert.isNotBlank()) {
                    Text(err, color = errColor, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = err == null, onClick = {
                onSubmit(NewValue(ManualEntry.buildRow(ziel, wert, unit, ref, lab, date.trim()), lab, date.trim()))
            }) { Text(stringResource(R.string.add_value_confirm)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.add_value_cancel)) } },
    )

    if (showPicker) {
        val st = rememberDatePickerState(
            initialSelectedDateMillis = AddValueHelp.toPickerMillis(AddValueHelp.parse(date) ?: LocalDate.now()))
        DatePickerDialog(
            onDismissRequest = { showPicker = false },
            confirmButton = {
                TextButton({
                    st.selectedDateMillis?.let { date = AddValueHelp.format(AddValueHelp.fromPickerMillis(it)) }
                    showPicker = false
                }) { Text(stringResource(R.string.add_value_ok)) }
            },
            dismissButton = { TextButton({ showPicker = false }) { Text(stringResource(R.string.add_value_cancel)) } },
        ) { DatePicker(state = st) }
    }

    if (showNewLab) {
        NewLabDialog(
            existing = allLabs,
            onCreate = { name, kw ->
                labStore.add(name, kw)
                extraLabs = extraLabs + name
                lab = name
                showNewLab = false
                reprefill(param, name)
                onNewLab(name)
            },
            onDismiss = { showNewLab = false },
        )
    }

    if (showNewParam) {
        NewParamDialog(
            existingNames = allNames,
            categories = categories,
            series = allSeries,
            onCreate = { p ->
                val e = paramStore.add(p, matcher.zielNames)
                if (e == null) {
                    extraParams = extraParams + p
                    param = p.name; query = p.name
                    unit = p.unit; unitEdited = false
                    ref = p.referenz; refEdited = false
                    onParamsChanged()
                }
                showNewParam = false
            },
            onDismiss = { showNewParam = false },
        )
    }
}

/** Shows the dialog, saves (CSV + Health Connect) via [ImportSaver] and shows the result. */
@Composable
fun AddValueHost(
    series: LabSeries?,
    allSeries: List<LabSeries>,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("import", Context.MODE_PRIVATE) }
    val tree: Uri? = prefs.getString("tree", null)?.let { Uri.parse(it) }
    val writeHc = prefs.getBoolean("write_hc", true)
    var matcher by remember { mutableStateOf(MatcherFactory.create(ctx)) }
    var paramsChanged by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<NewValue?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    val labStore = remember { LabStore(ctx) }
    val labs = labStore.allNames(allSeries.flatMap { s -> s.points.mapNotNull { it.lab } })
    val names = (matcher.zielNames + allSeries.map { it.name }).distinct().sorted()
    val categories = allSeries.flatMap { it.categories }.distinct()
    val seriesByName = allSeries.associateBy { it.name }

    fun doSave(v: NewValue, hc: Boolean, hcNote: String?) {
        scope.launch { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {   // leaving the screen must not stop halfway
            busy = true
            val sb = StringBuilder()
            try {
                val res = ImportSaver(ctx).save(tree, hc, matcher, seriesByName, v.lab, v.dateDdMmYyyy, listOf(v.row))
                if (tree == null) sb.append(ctx.getString(R.string.add_value_no_sync_folder)).append('\n')
                else sb.append("CSV: befunde/${res.csvName}\n")
                res.phoneExportName?.let { sb.append(ctx.getString(R.string.add_value_laptop_sync, LocalLabReportExport.DIRECTORY, it)).append('\n') }
                res.phoneExportError?.let {
                    sb.append(ctx.getString(R.string.add_value_laptop_sync_failed, it)).append('\n')
                }
                when (val local = res.localDatabase) {
                    is LocalLabDatabase.SaveResult.Stored -> {
                        sb.append(ctx.resources.getQuantityString(R.plurals.add_value_db_stored, local.rowCount, local.rowCount)).append('\n')
                        if (local.retainedEarlierReport) sb.append(ctx.getString(R.string.add_value_earlier_report_kept)).append('\n')
                    }
                    is LocalLabDatabase.SaveResult.AlreadyStored ->
                        sb.append(ctx.resources.getQuantityString(R.plurals.add_value_db_already_stored, local.rowCount, local.rowCount)).append('\n')
                }
                if (paramsChanged && tree != null) {
                    try { writeNewParamCsv(ctx, tree, UserParamStore(ctx).all()); sb.append(ctx.getString(R.string.add_value_new_params_written)).append('\n') }
                    catch (e: Exception) { sb.append(ctx.getString(R.string.add_value_new_params_failed, "${e.message}")).append('\n') }
                } else if (paramsChanged) sb.append(ctx.getString(R.string.add_value_new_params_app_only)).append('\n')
                if (hc) {
                    sb.append(ctx.getString(R.string.add_value_hc_written, res.hcWritten)).append('\n')
                    res.hcSkipped.forEach { sb.append(ctx.getString(R.string.add_value_hc_skipped, it)).append('\n') }
                    res.hcFailed.forEach { sb.append(ctx.getString(R.string.add_value_hc_failed, it)).append('\n') }
                } else sb.append(hcNote ?: ctx.getString(R.string.add_value_hc_not_written)).append('\n')
            } catch (e: Exception) {
                sb.append(ctx.getString(R.string.add_value_save_failed, "${e.message}"))
            }
            busy = false
            pending = null
            result = sb.toString().trim()
            onRefresh()
        } }
    }

    val hcPermission = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        val v = pending
        if (v != null) {
            if (HealthWriter.WRITE in granted) doSave(v, true, null)
            else doSave(v, false, ctx.getString(R.string.add_value_hc_permission_missing))
        }
    }

    fun submit(v: NewValue) {
        pending = v
        if (!writeHc) { doSave(v, false, ctx.getString(R.string.add_value_hc_disabled)); return }
        scope.launch {
            val w = HealthWriter(ctx)
            val avail = try { w.available() } catch (e: Exception) { false }
            if (!avail) { doSave(v, false, ctx.getString(R.string.add_value_hc_unavailable)); return@launch }
            val has = try { w.hasPermission() } catch (e: Exception) { false }
            if (has) doSave(v, true, null) else hcPermission.launch(setOf(HealthWriter.WRITE))
        }
    }

    if (result != null) {
        AlertDialog(
            onDismissRequest = { result = null; onClose() },
            title = { Text(stringResource(R.string.add_value_saved_title)) },
            text = { Text(result.orEmpty()) },
            confirmButton = { TextButton({ result = null; onClose() }) { Text(stringResource(R.string.add_value_ok)) } },
        )
    } else if (busy || pending != null) {
        AlertDialog(onDismissRequest = {}, title = { Text(stringResource(R.string.add_value_saving_title)) }, text = { Text(stringResource(R.string.add_value_please_wait)) }, confirmButton = {})
    } else {
        AddValueDialog(
            series = series, parameterNames = names, labs = labs, matcher = matcher, categories = categories,
            allSeries = allSeries, onSubmit = { submit(it) }, onDismiss = onClose,
            onParamsChanged = { paramsChanged = true; matcher = MatcherFactory.create(ctx) },
        )
    }
}
