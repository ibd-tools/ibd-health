@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.window.DialogProperties
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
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
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.ibd_tools.ibdhealth.R
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

private fun LocalDate.toPickerMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun Long.toPickerDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@Composable
private fun rangeText(f: Flare): String = DATE_LONG.format(f.start) + " – " + (f.end?.let { DATE_LONG.format(it) } ?: stringResource(R.string.flare_running))

/** List of flares (newest first) with create, edit (tap), delete (long press, undo) and end. */
@Composable
fun FlareScreen() {
    val ctx = LocalContext.current
    val store = remember { FlareStore(ctx) }
    val flares = store.periods().sortedWith(compareByDescending<Flare> { it.start }.thenBy { it.id })
    val snack = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    var edit by rememberSaveable { mutableStateOf<Flare?>(null) }
    var endPick by remember { mutableStateOf<Flare?>(null) }
    val today = LocalDate.now()

    fun deleteWithUndo(f: Flare) {
        if (!store.delete(f.id)) return
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val r = snack.showSnackbar(ctx.getString(R.string.flare_deleted), actionLabel = ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long)
            if (r == SnackbarResult.ActionPerformed) store.undoDelete(f.id)
        }
    }

    val storeError = store.saveError
    LaunchedEffect(storeError) {
        if (storeError != null && snack.showSnackbar(storeError.resolveNested(ctx), actionLabel = ctx.getString(R.string.flare_reload), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
            store.reload()
    }

    fun endChecked(f: Flare, date: LocalDate) {
        if (store.endFlare(f.id, date)) {
            scope.launch {
                snack.currentSnackbarData?.dismiss()
                val r = snack.showSnackbar(ctx.getString(R.string.flare_ended, DATE_LONG.format(date)), actionLabel = ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long)
                if (r == SnackbarResult.ActionPerformed) store.update(f)
            }
            return
        }
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            snack.showSnackbar(ctx.getString(FlareDefaults.validate(f.start, date) ?: R.string.flare_not_saved))
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snack) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, stringResource(R.string.flare_add)) },
                text = { Text(stringResource(R.string.flare_add)) },
            )
        },
    ) { pad ->
        if (flares.isEmpty()) {
            Column(Modifier.padding(pad).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(stringResource(R.string.flare_empty), style = MaterialTheme.typography.bodyMedium)
                WarningSigns()
            }
        } else LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Always the same text: it does not depend on any entry
            item(key = "warning") { WarningSigns() }
            items(flares, key = { it.id }) { f ->
                Card(Modifier.fillMaxWidth()) { EntryItem({ edit = f }, { deleteWithUndo(f) }) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(rangeText(f), style = MaterialTheme.typography.titleMedium)
                        val d = f.days(today)
                        Text(stringResource(R.string.flare_summary, stringResource(FlareDefaults.severityLabelRes(f.severity)), flareKinds(LocalContext.current, f.kinds),
                            pluralStringResource(R.plurals.flare_days, d, d)),
                            style = MaterialTheme.typography.bodyMedium)
                        if (f.note.isNotBlank()) Text(f.note, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (f.isOpen) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({ endChecked(f, LocalDate.now()) }) { Text(stringResource(R.string.flare_end_now)) }
                            TextButton({ endPick = f }) { Text(stringResource(R.string.flare_pick_end)) }
                        }
                    }
                } }
            }
        }
    }
    if (adding) FlareEditDialog(null, { adding = false }) { s, e, sev, k, n -> store.add(s, e, sev, k, n); adding = false }
    val ef = edit
    if (ef != null) FlareEditDialog(ef, { edit = null }, onDelete = { deleteWithUndo(ef); edit = null }) { s, e, sev, k, n ->
        store.update(ef.copy(start = s, end = e, severity = sev, kinds = k, note = n)); edit = null
    }
    val ep = endPick
    if (ep != null) {
        val st = rememberDatePickerState(initialSelectedDateMillis = LocalDate.now().toPickerMillis())
        DatePickerDialog(
            onDismissRequest = { endPick = null },
            confirmButton = {
                TextButton({
                    st.selectedDateMillis?.let { endChecked(ep, it.toPickerDate()) }
                    endPick = null
                }) { Text(stringResource(R.string.flare_end_confirm)) }
            },
            dismissButton = { TextButton({ endPick = null }) { Text(stringResource(R.string.flare_cancel)) } },
        ) { DatePicker(state = st) }
    }
}

/** Small “Schub notieren” button with its own dialog and store (for the Trends tab). */
@Composable
fun FlareAddButton(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val store = remember { FlareStore(ctx) }
    var open by rememberSaveable { mutableStateOf(false) }
    Button({ open = true }, modifier) { Text(stringResource(R.string.flare_add)) }
    if (open) FlareEditDialog(null, { open = false }) { s, e, sev, k, n -> store.add(s, e, sev, k, n); open = false }
}

fun flareKinds(ctx: android.content.Context, k: Set<FlareKind>): String = k.sorted().joinToString { ctx.getString(it.labelRes) }

@Composable
private fun FlareEditDialog(
    initial: Flare?, onDismiss: () -> Unit, onDelete: (() -> Unit)? = null,
    onSave: (start: LocalDate, end: LocalDate?, severity: Int, kinds: Set<FlareKind>, note: String) -> Unit,
) {
    var start by rememberSaveable { mutableStateOf(initial?.start ?: LocalDate.now()) }
    var end by rememberSaveable { mutableStateOf(initial?.end ?: LocalDate.now()) }
    var running by rememberSaveable { mutableStateOf(initial?.isOpen ?: true) }
    var severity by rememberSaveable { mutableStateOf(initial?.severity ?: 2) }
    // Nothing preselected: a second kind left on by mistake would be wrong, e.g. endoscopic only while there are no symptoms
    var kinds by rememberSaveable { mutableStateOf(initial?.kinds.orEmpty()) }
    var note by rememberSaveable { mutableStateOf(initial?.note ?: "") }
    var pick by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    if (!pick) AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),   // a tap beside it must not lose the input
        title = { Text(stringResource(if (initial == null) R.string.flare_add else R.string.flare_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton({ pick = true }) {
                    Text(DATE_LONG.format(start) + " – " + if (running) stringResource(R.string.flare_running) else DATE_LONG.format(end))
                }
                SwitchRow(running, stringResource(R.string.flare_still_running)) { running = it; error = null }
                error?.let { Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                Text(stringResource(R.string.flare_severity), style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (s in FlareDefaults.SEVERITY_RANGE)
                        FilterChip(severity == s, { severity = s }, label = { Text(stringResource(FlareDefaults.severityLabelRes(s)).replaceFirstChar { it.uppercase() }) })
                }
                Text(stringResource(R.string.flare_kind), style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (k in FlareKind.entries) FilterChip(k in kinds, { kinds = if (k in kinds) kinds - k else kinds + k }, label = { Text(stringResource(k.labelRes)) })
                }
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.flare_note)) })
                if (kinds.isEmpty()) Text(stringResource(R.string.flare_kind_missing), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.flare_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton({
                val e = FlareDefaults.resolveEnd(running, end)
                val v = FlareDefaults.validate(start, e)
                if (v != null) error = v else onSave(start, e, severity, kinds, note.trim())
            }, enabled = kinds.isNotEmpty()) { Text(stringResource(R.string.flare_save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.flare_cancel)) } },
    )
    if (pick) {
        val st = rememberDateRangePickerState(
            initialSelectedStartDateMillis = start.toPickerMillis(),
            initialSelectedEndDateMillis = if (running) null else end.toPickerMillis(),
        )
        DatePickerDialog(
            onDismissRequest = { pick = false },
            confirmButton = {
                TextButton({
                    st.selectedStartDateMillis?.let { s ->
                        start = s.toPickerDate()
                        val picked = st.selectedEndDateMillis?.toPickerDate()
                        // A selected end counts: “läuft noch” is then switched off (otherwise it would be lost).
                        if (picked != null) { end = picked; running = false } else if (!running) end = start
                        error = null
                    }
                    pick = false
                }) { Text(stringResource(R.string.flare_ok)) }
            },
            dismissButton = { TextButton({ pick = false }) { Text(stringResource(R.string.flare_cancel)) } },
        ) { DateRangePicker(state = st, modifier = Modifier.height(500.dp)) }
    }
}
