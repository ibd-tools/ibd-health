@file:OptIn(ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.util.UUID

/** Operations and complications as a list on the profile page; every entry is saved on its own. */
@Composable
fun PastEventsCard(snack: SnackbarHostState, scope: CoroutineScope) {
    val ctx = LocalContext.current
    val all = PastEvent.sorted(PastEvent.LIST.entries(ctx))
    // The ID of the open entry, empty for a new one
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    fun say(e: UiText?) { if (e != null) scope.launch { snack.showSnackbar(e.resolveNested(ctx)) } }
    fun delete(id: String) {
        val failed = PastEvent.LIST.delete(ctx, id)
        if (failed != null) say(failed) else scope.launch {
            if (snack.showSnackbar(ctx.getString(R.string.questions_deleted, Trash.DAYS), ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                say(PastEvent.LIST.undoDelete(ctx, id))
        }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.past_title), Modifier.asHeading(), style = MaterialTheme.typography.titleMedium)
            PastEvent.LIST.core(ctx).loadError?.let { Text(it.text(), color = MaterialTheme.colorScheme.error) }
            for (e in all) key(e.id) { EntryItem({ open = e.id }, { delete(e.id) }) { Text(e.line(ctx), Modifier.padding(vertical = 12.dp)) } }
            OutlinedButton({ open = "" }) { Text(stringResource(R.string.past_add)) }
        }
    }
    open?.let { id ->
        val old = all.firstOrNull { it.id == id }
        PastEventDialog(old, onClose = { open = null }, onDelete = old?.let { { open = null; delete(it.id) } }) { e ->
            val failed = PastEvent.LIST.put(ctx, e)
            if (failed == null) open = null else say(failed)
        }
    }
}

@Composable
private fun PastEventDialog(old: PastEvent?, onClose: () -> Unit, onDelete: (() -> Unit)?, onSave: (PastEvent) -> Unit) {
    var kind by rememberSaveable { mutableStateOf(old?.kind.orEmpty()) }
    var year by rememberSaveable { mutableStateOf(old?.year?.toString().orEmpty()) }
    var ongoing by rememberSaveable { mutableStateOf(old?.ongoing ?: false) }
    var note by rememberSaveable { mutableStateOf(old?.note.orEmpty()) }
    val known = PastKind.of(kind); val now = LocalDate.now().year
    val badYear = year.isNotEmpty() && year.toInt() !in 1900..now
    // "Other" says nothing without a note
    val needsNote = known == PastKind.OTHER || known == PastKind.OTHER_SURGERY
    AlertDialog(onDismissRequest = { if (kind == old?.kind.orEmpty() && note == old?.note.orEmpty()) onClose() },
        title = { Text(stringResource(if (old == null) R.string.past_add_title else R.string.past_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (surgery in listOf(true, false)) {
                    Text(stringResource(if (surgery) R.string.past_surgeries else R.string.past_complications), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (k in PastKind.entries.filter { it.surgery == surgery })
                            FilterChip(kind == k.token, { kind = k.token; if (!k.lasts) ongoing = false }, label = { Text(stringResource(k.label)) })
                    }
                }
                OutlinedTextField(year, { year = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.past_year)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), isError = badYear)
                if (known?.lasts == true) CheckRow(ongoing, stringResource(R.string.past_still_there)) { ongoing = it }
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(if (needsNote) R.string.past_what else R.string.past_note)) })
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.flare_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ onSave(PastEvent(old?.id ?: UUID.randomUUID().toString(), kind, year.toIntOrNull(), ongoing, note.trim(), old?.modified ?: 0)) },
            enabled = kind.isNotEmpty() && !badYear && (!needsNote || note.isNotBlank())) { Text(stringResource(R.string.flare_save)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.flare_cancel)) } })
}
