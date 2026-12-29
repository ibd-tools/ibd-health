@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.runtime.saveable.rememberSaveable
import android.Manifest
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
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
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID

internal val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private fun whenText(t: LocalDateTime) = DATE_LONG.format(t.toLocalDate()) + ", " + HHMM.format(t)

/** Current time, renewed every minute and when coming back to the app. */
@Composable
private fun rememberNow(): LocalDateTime {
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); now = LocalDateTime.now() } }
    OnResume { now = LocalDateTime.now() }
    return now
}

@Composable
internal fun OnResume(block: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val o = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) block() }
        owner.lifecycle.addObserver(o); onDispose { owner.lifecycle.removeObserver(o) }
    }
}

/** Opens the reminders and says how many are overdue. */
@Composable
fun ReminderButton(onClick: () -> Unit) {
    val now = rememberNow(); val n = Reminders.dues(LocalContext.current, now.toLocalDate()).count { !it.daily && !it.at.isAfter(now) }
    TextButton(onClick) { Text(stringResource(R.string.reminder_title) + if (n == 0) "" else " (" + pluralStringResource(R.plurals.reminder_overdue_count, n, n) + ")") }
}

@Composable
fun TimePick(time: LocalTime, onClose: () -> Unit, onPick: (LocalTime) -> Unit) {
    val st = rememberTimePickerState(time.hour, time.minute, true)
    AlertDialog(onClose, text = { Column(Modifier.verticalScroll(rememberScrollState())) { TimePicker(st) } },
        confirmButton = { TextButton({ onPick(LocalTime.of(st.hour, st.minute)); onClose() }) { Text(stringResource(R.string.flare_ok)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.flare_cancel)) } })
}

@Composable
fun TimeButton(label: String, time: LocalTime, onPick: (LocalTime) -> Unit) =
    OutlinedButton(pickerOpener { close -> TimePick(time, close, onPick) }) { Text("$label: ${HHMM.format(time)}") }

@Composable
fun repeatText(r: Repeat): String = if (r.on) pluralStringResource(r.unit.every, r.n, r.n) else stringResource(R.string.repeat_none)

/** Number and unit; an empty number means no interval. Nothing is suggested. */
@Composable
private fun RepeatFields(label: String, text: String, unit: RepeatUnit, onChange: (String, RepeatUnit) -> Unit) {
    val bad = Repeat.parse(text, unit) == null
    OutlinedTextField(text, { t -> onChange(t.filter { it.isDigit() }.take(3), unit) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        isError = bad, supportingText = if (bad) ({ Text(stringResource(R.string.repeat_hint)) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
    if (text.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (u in RepeatUnit.entries) FilterChip(unit == u, { onChange(text, u) }, label = { Text(stringResource(u.label)) }) }
}

/** Asks for the notification permission once if it is missing; the card below stays until it is there. */
@Composable
fun rememberNotificationRequest(): () -> Unit {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return { if (!Reminders.permitted(ctx)) ask.launch(Manifest.permission.POST_NOTIFICATIONS) }
}

/** Says that reminders cannot be shown; nothing if they can. */
@Composable
fun NotificationCard() {
    val ctx = LocalContext.current; val request = rememberNotificationRequest()
    var ok by remember { mutableStateOf(Reminders.canNotify(ctx)) }
    OnResume { ok = Reminders.canNotify(ctx) }
    if (ok) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.reminder_notify_off), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            FlowRow {
                if (!Reminders.permitted(ctx)) TextButton(request) { Text(stringResource(R.string.reminder_notify_allow)) }
                TextButton({ ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }) { Text(stringResource(R.string.reminder_notify_settings)) }
            }
        }
    }
}

/** Reminders set by the user, and the next doses with a reminder. */
@Composable
fun ReminderScreen(onTherapies: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; val now = rememberNow()
    val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }
    val setup = rememberPlanSetup()
    var edit by rememberSaveable { mutableStateOf<Reminder?>(null) }
    val all = Reminders.list.entries(ctx)
    fun result(e: UiText?) { if (e != null) scope.launch { snack.showSnackbar(e.resolveNested(ctx), duration = SnackbarDuration.Long) } }
    fun undoable(text: String, undo: () -> UiText?) { scope.launch {
        if (snack.showSnackbar(text, ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) result(undo())
    } }
    fun done(r: Reminder) {
        val n = r.done(LocalDate.now()); val e = Reminders.list.put(ctx, n)
        if (e != null) result(e) else undoable(if (n.finished) ctx.getString(R.string.reminder_done) else ctx.getString(R.string.reminder_next, DATE_LONG.format(n.date))) { Reminders.list.put(ctx, r) }
    }
    fun remove(r: Reminder) {
        val e = Reminders.list.delete(ctx, r.id)
        if (e != null) result(e) else undoable(ctx.getString(R.string.reminder_deleted)) { Reminders.list.undoDelete(ctx, r.id) }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.reminder_title), modifier = Modifier.asHeading()) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } }) },
        snackbarHost = { SnackbarHost(snack) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { edit = Reminder(UUID.randomUUID().toString(), "", LocalDate.now().plusDays(1), Reminder.DEFAULT_TIME) },
            icon = { Icon(Icons.Filled.Add, stringResource(R.string.reminder_add)) }, text = { Text(stringResource(R.string.reminder_add)) }) },
    ) { pad ->
        val doses = Reminders.dues(ctx, now.toLocalDate()).filter { it.dose && !(it.daily && !it.at.isAfter(now)) }.groupBy { it.id }.map { (_, l) -> l.minBy { it.at } }.sortedBy { it.at }
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(stringResource(R.string.reminder_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item { NotificationCard() }
            item { CheckInCard() }
            item { CalendarCard() }
            Reminders.list.core(ctx).loadError?.let { e -> item { Text(e.text(), color = MaterialTheme.colorScheme.error) } }
            if (all.isEmpty() && doses.isEmpty()) item { Text(stringResource(R.string.reminder_empty)) }
            items(doses, key = { "dose" + it.id }) { d ->
                Card(Modifier.fillMaxWidth().clickable(onClick = onTherapies)) {
                    Column(Modifier.padding(12.dp)) {
                        Text(stringResource(R.string.dose_of, d.title), style = MaterialTheme.typography.titleMedium)
                        DueLine(d.at, now)
                    }
                }
            }
            items(all.filter { !it.finished }.sortedBy { it.date.atTime(it.time) } + all.filter { it.finished }, key = { it.id }) { r ->
                Card(Modifier.fillMaxWidth()) { EntryItem({ edit = r }, { remove(r) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(r.title, style = MaterialTheme.typography.titleMedium)
                        if (!r.finished) DueLine(r.date.atTime(r.time), now)
                        if (r.repeat.on) Text(repeatText(r.repeat), style = MaterialTheme.typography.bodyMedium)
                        r.lastDone?.let { Text(stringResource(R.string.reminder_last_done, DATE_LONG.format(it)), style = MaterialTheme.typography.bodyMedium) }
                        if (!r.finished) TextButton({ done(r) }) { ButtonFor(stringResource(R.string.reminder_done), r.title) }
                    }
                } }
            }
        }
    }
    edit?.let { r ->
        ReminderDialog(r, known = all.any { it.id == r.id }, onDismiss = { edit = null }, onDelete = {
            edit = null; remove(r)
        }) { n -> val e = Reminders.list.put(ctx, n); if (e == null) { edit = null; setup(true, n.calendar) } else result(e) }
    }
}

@Composable
private fun DueLine(at: LocalDateTime, now: LocalDateTime) {
    val late = !at.isAfter(now)
    Text(if (late) stringResource(R.string.reminder_overdue, whenText(at)) else whenText(at), style = MaterialTheme.typography.bodyMedium,
        color = if (late) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
}

@Composable
private fun ReminderDialog(r: Reminder, known: Boolean, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Reminder) -> Unit) {
    var title by rememberSaveable { mutableStateOf(r.title) }
    var date by rememberSaveable { mutableStateOf(r.date) }; var time by rememberSaveable { mutableStateOf(r.time) }
    var n by rememberSaveable { mutableStateOf(if (r.repeat.on) r.repeat.n.toString() else "") }; var unit by rememberSaveable { mutableStateOf(if (r.repeat.on) r.repeat.unit else RepeatUnit.MONTHS) }
    var calendar by rememberSaveable { mutableStateOf(r.calendar) }
    val repeat = Repeat.parse(n, unit)
    val leave = rememberLeave(rememberChanged(title, date, time, n, unit, calendar), onDismiss)
    PickerSwap { AlertDialog(onDismissRequest = leave, title = { Text(stringResource(if (known) R.string.reminder_edit else R.string.reminder_add)) },
        text = {
            LeaveColumn(leave) {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.reminder_name)) }, singleLine = true)
                DateButton(stringResource(R.string.reminder_date), date) { date = it }
                TimeButton(stringResource(R.string.reminder_time), time) { time = it }
                RepeatFields(stringResource(R.string.repeat_label), n, unit) { t, u -> n = t; unit = u }
                SwitchRow(calendar, stringResource(R.string.calendar_enter), hint = stringResource(R.string.reminder_calendar_title)) { calendar = it }
                if (known) TextButton(onDelete) { Text(stringResource(R.string.flare_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ if (repeat != null) onSave(r.edited(title.trim(), date, time, repeat).copy(calendar = calendar)) },
            enabled = title.isNotBlank() && repeat != null) { Text(stringResource(R.string.flare_save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.flare_cancel)) } }) }
}
