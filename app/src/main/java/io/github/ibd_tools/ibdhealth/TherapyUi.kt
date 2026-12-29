@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

/** Form, dose and use in one line; parts without an entry are left out. */
fun therapyDetails(ctx: Context, form: Route?, dosage: String, longTerm: Boolean?): String = listOfNotNull(form?.let { ctx.getString(it.label) }, dosage.trim().ifEmpty { null },
    longTerm?.let { ctx.getString(if (it) R.string.therapy_long_term else R.string.therapy_acute) }).joinToString(" · ")

@Composable
fun DatePick(date: LocalDate?, onClose: () -> Unit, onPick: (LocalDate) -> Unit) {
    val st = rememberDatePickerState(initialSelectedDateMillis = date?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli())
    DatePickerDialog(onDismissRequest = onClose,
        confirmButton = { TextButton({
            st.selectedDateMillis?.let { onPick(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }; onClose()
        }) { Text(stringResource(R.string.flare_ok)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.flare_cancel)) } },
    ) { DatePicker(st) }
}

/** Button with a date that opens the date picker. */
@Composable
fun DateButton(label: String, date: LocalDate?, onPick: (LocalDate) -> Unit) =
    OutlinedButton(pickerOpener { close -> DatePick(date, close, onPick) }) { Text(if (date == null) label else "$label: ${DATE_LONG.format(date)}") }

/** [onBack] null: shown as a page of a tab that has its own top bar. Medication periods entered in the app, and those from Health Connect, which can be corrected by an own entry. */
@Composable
fun TherapyScreen(fromHealthConnect: List<Therapy>, onBack: (() -> Unit)?, onDoses: (DoseTarget) -> Unit) {
    val ctx = LocalContext.current
    val core = remember { TherapyRepo.core(ctx) }
    val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }
    var edit by rememberSaveable { mutableStateOf<TherapyEntry?>(null) }
    var past by rememberSaveable { mutableStateOf(false) }
    val setup = rememberPlanSetup()
    fun changed(ok: Boolean) {
        TherapyRepo.refresh(ctx)
        if (!ok) scope.launch { snack.showSnackbar((core.lastError ?: core.loadError)?.resolveNested(ctx) ?: ctx.getString(R.string.flare_not_saved)) }
    }
    fun remove(id: String) {
        changed(core.delete(id))
        val change = DoseChange.id(id).takeIf { c -> DoseChange.date(Reminders.list.entries(ctx).firstOrNull { it.id == c }) != null }?.also { Reminders.list.delete(ctx, it) }
        scope.launch {
            if (snack.showSnackbar(ctx.getString(R.string.therapy_deleted), ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                changed(core.undoDelete(id)); if (change != null) Reminders.list.undoDelete(ctx, change)
            }
        }
    }
    fun new() = TherapyEntry(UUID.randomUUID().toString(), "", "", LocalDate.now(), null, 0)
    val meds = Med.all(fromHealthConnect, TherapyRepo.entries)
    val given = remember { JustGiven() }
    fun say(e: UiText) { scope.launch { snack.showSnackbar(e.resolveNested(ctx), duration = SnackbarDuration.Long) } }
    Scaffold(
        topBar = { if (onBack != null) TopAppBar(title = { Text(stringResource(R.string.therapy_title), modifier = Modifier.asHeading()) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } }) },
        snackbarHost = { Column { JustGivenBar(given, ::say); SnackbarHost(snack) } },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { edit = new() }, icon = { Icon(Icons.Filled.Add, stringResource(R.string.therapy_add)) }, text = { Text(stringResource(R.string.therapy_add)) }) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (meds.isEmpty()) item { Text(stringResource(R.string.therapy_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            core.loadError?.let { e -> item { Text(e.text(), color = MaterialTheme.colorScheme.error) } }
            // Read-only there: a correction is an own entry that takes its place
            val used = TherapyRepo.entries.flatMapTo(HashSet()) { listOf(it.replaces, TherapyEntry.key(it.name, it.start)) }
            val all = (fromHealthConnect.filter { TherapyEntry.key(it.name, it.start) !in used }.map { null to it } +
                TherapyRepo.entries.map { it to Therapy(it.name, it.start, it.end, it.dosage, it.longTerm, it.form) }).sortedWith(compareByDescending<Pair<TherapyEntry?, Therapy>> { it.second.start }.thenBy { it.second.name })
            val (current, earlier) = all.partition { (_, t) -> t.end?.isBefore(LocalDate.now()) != true }
            val card: @Composable (Pair<TherapyEntry?, Therapy>) -> Unit = { (own, t) ->
                // One from Health Connect belongs to another app and cannot be deleted here
                Card(Modifier.fillMaxWidth()) { EntryItem({ edit = own ?: new().copy(name = t.name, dosage = t.dosage, start = t.start, end = t.end, replaces = TherapyEntry.key(t.name, t.start)) }, own?.let { { remove(it.id) } }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(t.name, style = MaterialTheme.typography.titleMedium)
                        therapyDetails(ctx, t.form, t.dosage, t.longTerm).let { if (it.isNotEmpty()) Text(it, style = MaterialTheme.typography.bodyMedium) }
                        Text(DATE_LONG.format(t.start) + " – " + (t.end?.let { DATE_LONG.format(it) } ?: stringResource(R.string.flare_running)), style = MaterialTheme.typography.bodyMedium)
                        if (own == null) Text(stringResource(R.string.therapy_from_hc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Med(own?.id, t.name, t.start, t.end, own?.replaces.orEmpty(), t.form).let { m -> DoseSummary(m, meds, given, ::say) { onDoses(DoseTarget(m)) } }
                    }
                } }
            }
            // Without an ID, several records may look the same: the position tells them apart
            fun ids(l: List<Pair<TherapyEntry?, Therapy>>, k: String) = l.mapIndexed { i, x -> (x.first?.id ?: "$k$i ${x.second.name}") to x }
            items(ids(current, "now"), key = { it.first }) { card(it.second) }
            if (earlier.isNotEmpty()) item {
                TextButton({ past = !past }) { Text(if (past) stringResource(R.string.therapy_past_hide) else stringResource(R.string.therapy_past_show, earlier.size)) }
            }
            if (past) items(ids(earlier, "past"), key = { it.first }) { card(it.second) }
            item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { OrphanDoses(meds, onDoses) } }
        }
    }
    edit?.let { e ->
        val known = TherapyRepo.entries.any { it.id == e.id }
        val log = remember(e.id) { meds.firstOrNull { it.id == e.id || it.id == null && it.key == e.replaces }?.let { DoseLog.log(ctx, it, meds) } }
        val dated = remember(e.id) { Reminders.list.entries(ctx).firstOrNull { it.id == DoseChange.id(e.id) } }
        TherapyDialog(e, log, DoseChange.date(dated), (fromHealthConnect.map { it.name } + TherapyRepo.entries.map { it.name }).distinct().sorted(), onDismiss = { edit = null },
            onDelete = if (!known) null else ({
                remove(e.id); edit = null
            })) { n, plan, change ->
                // Same name and start as an entry in Health Connect: stays its replacement when the start is corrected later
                val key = TherapyEntry.key(n.name, n.start)
                val ok = core.put(if (n.replaces.isEmpty() && fromHealthConnect.any { TherapyEntry.key(it.name, it.start) == key }) n.copy(replaces = key) else n)
                changed(ok); edit = null
                if (ok) {
                    if (change == null && DoseChange.date(dated) != null) Reminders.list.delete(ctx, dated!!.id)
                    DoseChange.edited(dated, n.id, ctx.getString(R.string.dose_change_title, n.name), change)?.let { r ->
                        Reminders.list.put(ctx, r)?.let(::say); if (!plan.remind && !plan.calendar) setup(true, false)
                    }
                }
                if (ok && (plan.scheduled || log?.plan != null)) {
                    val now = Med.all(fromHealthConnect, TherapyRepo.entries)
                    now.firstOrNull { it.id == n.id }?.let { m ->
                        DoseLog.savePlan(ctx, m, now) { it.copy(route = plan.route, every = plan.every, perDay = plan.perDay, days = plan.days, induction = plan.induction, remind = plan.remind, times = plan.times, calendar = plan.calendar) }.second?.let(::say)
                    }
                    if (plan.remind || plan.calendar) setup(plan.remind, plan.calendar)
                }
            }
    }
}

@Composable
private fun TherapyDialog(e: TherapyEntry, log: DoseCore.Log?, changeOn: LocalDate?, names: List<String>, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (TherapyEntry, DosePlan, change: LocalDate?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(e.name) }; var dose by rememberSaveable { mutableStateOf(e.dosage) }
    var start by rememberSaveable { mutableStateOf(e.start) }; var end by rememberSaveable { mutableStateOf(e.end) }
    var longTerm by rememberSaveable { mutableStateOf(e.longTerm) }; var form by rememberSaveable { mutableStateOf(e.form ?: log?.plan?.route) }
    val input = rememberPlanInput(log?.plan ?: DosePlan("", emptyList(), ""), log?.doses.orEmpty())
    val plan = input.plan(form, start)
    val bad = end?.isBefore(start) == true
    var change by rememberSaveable { mutableStateOf(changeOn) }
    val changes = change?.takeIf { d -> end?.let { !d.isAfter(it) } != false }   // no change after the end
    val leave = rememberLeave(rememberChanged(name, dose, start, end, longTerm, form, change, input.entered), onDismiss)
    PickerSwap { AlertDialog(onDismissRequest = leave, title = { Text(stringResource(if (onDelete == null) R.string.therapy_add else R.string.therapy_edit)) },
        text = {
            LeaveColumn(leave) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.therapy_name)) }, singleLine = true)
                val q = name.trim()
                if (q.isNotEmpty()) for (n in names.filter { it.startsWith(q, true) && !it.equals(q, true) }.take(3)) TextButton({ name = n }) { Text(n) }
                OutlinedTextField(dose, { dose = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.therapy_dose)) }, singleLine = true)
                input.Frequency(start)
                RouteChips(R.string.therapy_form, form) { form = it }
                DateButton(stringResource(R.string.therapy_start), start) { start = it }
                SwitchRow(end == null, stringResource(R.string.flare_still_running)) { end = if (it) null else maxOf(LocalDate.now(), start) }
                end?.let { x -> DateButton(stringResource(R.string.therapy_end), x) { end = it } }
                input.InductionFields(form, start, end)
                if (form == Route.ORAL || changes != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateButton(stringResource(if (changes == null) R.string.dose_change_add else R.string.dose_change), changes) { change = it }
                    if (changes != null) TextButton({ change = null }) { Text(stringResource(R.string.dose_change_remove)) }
                }
                input.ReminderFields(form, start)
                // Preselected only for substances that are always long-term; everything else is up to the user
                val use = longTerm ?: true.takeIf { Stats.isMaintenanceName(name) }
                Text(stringResource(R.string.therapy_use), style = MaterialTheme.typography.bodyMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for ((v, l) in listOf(true to R.string.therapy_long_term, false to R.string.therapy_acute))
                        FilterChip(use == v, { longTerm = if (longTerm == v) null else v }, label = { Text(stringResource(l)) })
                }
                Text(stringResource(R.string.therapy_long_term_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (bad) Text(stringResource(R.string.flare_data_end_before_start), color = MaterialTheme.colorScheme.error)
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.flare_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ if (plan != null) onSave(e.copy(name = name.trim(), dosage = dose.trim(), start = start, end = end, longTerm = longTerm, form = form), plan, changes) }, enabled = name.isNotBlank() && !bad && plan != null) { Text(stringResource(R.string.flare_save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.flare_cancel)) } }) }
}
