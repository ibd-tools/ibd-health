package io.github.ibd_tools.ibdhealth

import androidx.compose.runtime.saveable.rememberSaveable
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import io.github.ibd_tools.ibdhealth.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class Mode { MENU, EDIT, CONFIRM_DELETE, BUSY, RESULT }

/**
 * Actions for a single value: own source → edit/delete (Health Connect), foreign source → hide only.
 * [onClose] is called on closing; [onRefresh] after a successful change.
 */
@Composable
fun PointActionHost(
    series: LabSeries,
    point: LabPoint,
    allSeries: List<LabSeries>,
    onHide: (String) -> Unit,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // Only the open form is kept: a run that was cut off must not come back as “busy”
    var mode by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<Mode, Boolean>({ it == Mode.EDIT }, { if (it) Mode.EDIT else Mode.MENU })) { mutableStateOf(Mode.MENU) }
    var message by remember { mutableStateOf("") }
    var changed by remember { mutableStateOf(false) }
    var trashed by remember { mutableStateOf<ImportTrash.Item?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var wert by rememberSaveable { mutableStateOf(point.display) }
    var unit by rememberSaveable { mutableStateOf(series.unit) }
    var ref by rememberSaveable { mutableStateOf(ManualEntry.refString(point)) }
    var date by rememberSaveable { mutableStateOf(ValueEdit.dateText(point)) }
    var pendingAction by remember { mutableStateOf<(suspend () -> Unit)?>(null) }
    val own = point.own && point.hcRef != null
    val summary = stringResource(R.string.value_edit_summary,
        "${displayName(series)}: ${point.shown} ${series.shownUnit}".trim(), point.date.format(DATE_LONG))

    suspend fun finish(text: String, ok: Boolean) {
        // Reload on close: deleting the last value removes the page that shows this message
        message = text; changed = ok; mode = Mode.RESULT
    }

    fun closeResult() { onClose(); if (changed) onRefresh() }

    suspend fun runDelete() {
        mode = Mode.BUSY
        try {
            val w = HealthWriter(ctx); val ref = point.hcRef!!; val id = ref.resourceId
            val item = ImportTrash.Item(Batch(ImportLogCore.VALUE + id, System.currentTimeMillis(), "wert", point.lab.orEmpty(), java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy").format(point.date), null, emptyList(), listOf(ref),
                listOf(LogItem(storedName(series), point.display, series.unit)), true))
            item.values = w.readOwnObservations().filter { org.json.JSONObject(it).optString("id") == id }
            withContext(Dispatchers.IO) { ImportTrash.save(ctx, item) }
            val r = w.delete(listOf(ref))
            if (r.deleted == 0) withContext(Dispatchers.IO) { ImportTrash.remove(ctx, item.id) } else runCatching { ImportLog.valuesDeleted(ctx, setOf(id)) }
            if (r.deleted > 0) trashed = item
            val others = HealthRepo(ctx).elsewhere(setOf(id))
            if (r.complete) finish(ctx.getString(R.string.value_edit_deleted) + " " + ctx.getString(R.string.import_log_restorable, Trash.DAYS) +
                (if (others > 0) "\n" + ctx.getString(R.string.value_edit_elsewhere) else "") + "\n" + ctx.getString(R.string.value_edit_csv_unchanged), true)
            else finish(ctx.getString(R.string.value_edit_not_deleted, r.note()?.resolve(ctx).orEmpty()), false)
        } catch (e: Exception) { finish(ctx.getString(R.string.value_edit_delete_failed, "${e.message}"), false) }
    }

    suspend fun runEdit() {
        mode = Mode.BUSY
        try {
            val plan = ValueEdit.buildEdit(MatcherFactory.create(ctx), series, point, wert, unit, ref, date)
            if (plan.json == null) { error = plan.error?.resolve(ctx); mode = Mode.EDIT; return }
            val old = point.hcRef!!
            ValueEdit.collision(allSeries.ifEmpty { listOf(series) }, old, plan.newId!!)?.let { error = ctx.getString(it); mode = Mode.EDIT; return }
            val w = HealthWriter(ctx)
            val r = w.upsertWithIds(listOf(plan.json), setOf(old.resourceId))
            if (r.failed.isNotEmpty()) { finish(ctx.getString(R.string.value_edit_save_failed, r.failed.joinToString()), false); return }
            var text = ctx.getString(R.string.value_edit_saved)
            if (plan.newId != old.resourceId) {
                r.refs.firstOrNull()?.let { new -> runCatching { ImportLog.valueMoved(ctx, old.resourceId, new) } }
                try {
                    val d = w.delete(listOf(old))
                    text += " " + if (d.complete) ctx.getString(R.string.value_edit_old_removed)
                        else ctx.getString(R.string.value_edit_old_not_removed_note, d.note()?.resolve(ctx).orEmpty())
                }
                catch (e: Exception) { text += " " + ctx.getString(R.string.value_edit_old_not_removed_error, "${e.message}") }
            }
            finish(text + "\n" + ctx.getString(R.string.value_edit_csv_unchanged), true)
        } catch (e: Exception) { finish(ctx.getString(R.string.value_edit_save_failed, "${e.message}"), false) }
    }

    /** Runs [action] once the Health Connect write permission is granted (after asking, if necessary). */
    val permission = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        val a = pendingAction
        pendingAction = null
        if (a != null) scope.launch {
            if (HealthWriter.WRITE in granted) a() else finish(ctx.getString(R.string.value_edit_permission_missing), false)
        }
    }

    fun withWrite(action: suspend () -> Unit) {
        scope.launch {
            val w = HealthWriter(ctx)
            val ok = try { w.available() && w.hasPermission() } catch (e: Exception) { false }
            val avail = try { w.available() } catch (e: Exception) { false }
            when {
                ok -> action()
                !avail -> finish(ctx.getString(R.string.value_edit_unavailable), false)
                else -> { pendingAction = action; permission.launch(setOf(HealthWriter.WRITE)) }
            }
        }
    }

    when (mode) {
        Mode.MENU -> AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.value_edit_single_title)) },
            text = {
                Column {
                    Text(summary)
                    if (!own) Text(stringResource(R.string.value_edit_foreign_source),
                        Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                if (own) Column {
                    TextButton({ mode = Mode.EDIT }) { Text(stringResource(R.string.value_edit_edit)) }
                    TextButton({ mode = Mode.CONFIRM_DELETE }) { Text(stringResource(R.string.value_edit_delete)) }
                } else TextButton({ onHide(ValueEdit.pointKey(series.key, point)); onClose() }) { Text(stringResource(R.string.value_edit_hide)) }
            },
            dismissButton = { TextButton(onClose) { Text(stringResource(R.string.value_edit_cancel)) } },
        )
        Mode.EDIT -> PickerSwap { AlertDialog(
            onDismissRequest = onClose,
            properties = DialogProperties(dismissOnClickOutside = false),
            title = { Text(stringResource(R.string.value_edit_edit_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(displayName(series), style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(wert, { wert = it; error = null }, Modifier.fillMaxWidth().padding(top = 8.dp),
                        label = { Text(stringResource(R.string.value_edit_value_label)) }, singleLine = true)
                    OutlinedTextField(unit, { unit = it; error = null }, Modifier.fillMaxWidth().padding(top = 8.dp),
                        label = { Text(stringResource(R.string.value_edit_unit_label)) }, singleLine = true)
                    OutlinedTextField(ref, { ref = it; error = null }, Modifier.fillMaxWidth().padding(top = 8.dp),
                        label = { Text(stringResource(R.string.value_edit_ref_label)) }, singleLine = true)
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(date, { date = it; error = null }, Modifier.weight(1f),
                            label = { Text(stringResource(R.string.value_edit_date_label)) }, singleLine = true)
                        TextButton(pickerOpener { close -> DatePick(AddValueHelp.parse(date) ?: point.date, close) { date = AddValueHelp.format(it); error = null } }) {
                            Text(stringResource(R.string.add_value_pick_date))
                        }
                    }
                    error?.let { Text(it, Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = { TextButton({ withWrite { runEdit() } }) { Text(stringResource(R.string.value_edit_save)) } },
            dismissButton = { TextButton(onClose) { Text(stringResource(R.string.value_edit_cancel)) } },
        ) }
        Mode.CONFIRM_DELETE -> AlertDialog(
            onDismissRequest = onClose,
            title = { Text(stringResource(R.string.value_edit_delete_title)) },
            text = { Text(stringResource(R.string.value_edit_delete_message, summary)) },
            confirmButton = { TextButton({ withWrite { runDelete() } }) { Text(stringResource(R.string.value_edit_delete)) } },
            dismissButton = { TextButton(onClose) { Text(stringResource(R.string.value_edit_cancel)) } },
        )
        Mode.BUSY -> AlertDialog(onDismissRequest = {}, title = { Text(stringResource(R.string.value_edit_busy_title)) }, text = { Text(stringResource(R.string.value_edit_busy_message)) }, confirmButton = {})
        Mode.RESULT -> AlertDialog(
            onDismissRequest = ::closeResult,
            title = { Text(stringResource(R.string.value_edit_single_title)) },
            text = { Text(message) },
            confirmButton = { TextButton(::closeResult) { Text(stringResource(R.string.value_edit_ok)) } },
            dismissButton = trashed?.let { t -> { TextButton({ trashed = null; mode = Mode.BUSY; scope.launch {
                val p = try { ImportTrash.restore(ctx, t) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { listOf(UiText(R.string.deleted_text, e.message ?: e.javaClass.simpleName)) }
                if (p.isEmpty()) { onClose(); onRefresh() } else finish(p.joinToString("\n") { it.resolve(ctx) }, true)
            } }) { Text(stringResource(R.string.flare_undo)) } } },
        )
    }
}
