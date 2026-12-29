@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private class DeletedItem(val key: String, val title: String, val detail: String, val time: Long, val restore: suspend () -> List<UiText>)

private fun deletedItems(ctx: Context): List<DeletedItem> {
    fun day(t: Long) = DATE_LONG.format(Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()))
    val now = System.currentTimeMillis()
    fun <T : Stamped> recent(l: List<T>) = l.filter { it.deleted && !it.isEmptied && !Trash.expired(it.modified, now) }
    fun result(ok: Boolean, e: UiText?) = if (ok && e == null) emptyList() else listOf(e ?: UiText(R.string.flare_not_saved))
    val out = ArrayList<DeletedItem>(); val res = ctx.resources
    val diary = StoolRepo.core(ctx); val flares = FlareRepo.core(ctx); val meds = TherapyRepo.core(ctx); val docs = DocRepo.core(ctx)
    for (e in recent(diary.allStools())) out += DeletedItem(e.id, ctx.getString(R.string.deleted_stool, e.bristol), day(e.time) + note(e.note), e.modified) {
        result(StoolStore(ctx).undoDelete(e.id), diary.lastError) }
    for (e in recent(diary.allSymptoms())) out += DeletedItem(e.id, ctx.getString(R.string.deleted_symptom, StoolDefaults.entryLabel(ctx, e.category), e.intensity), day(e.time) + note(e.note), e.modified) {
        result(StoolStore(ctx).undoDeleteSymptom(e.id), diary.lastError) }
    for (e in recent(flares.all())) out += DeletedItem(e.id, ctx.getString(R.string.deleted_flare), DATE_LONG.format(e.start) + note(e.note), e.modified) {
        result(FlareStore(ctx).undoDelete(e.id), flares.lastError) }
    for (e in recent(meds.all())) out += DeletedItem(e.id, e.name, ctx.getString(R.string.therapy_title) + " · " + DATE_LONG.format(e.start), e.modified) {
        result(meds.undoDelete(e.id), meds.lastError).also { TherapyRepo.refresh(ctx) } }
    for (e in recent(docs.all())) out += DeletedItem(e.id, e.title.ifBlank { ctx.getString(e.category.labelRes) }, ctx.getString(e.category.labelRes) + " · " + DATE_LONG.format(e.date), e.modified) {
        result(docs.undoDelete(e.id), docs.lastError).also { DocRepo.refresh(ctx) } }
    for (l in ExtraLists.all) for (e in l.recentlyDeleted(ctx, now)) out += DeletedItem(e.id, e.title, e.detail, e.time) { listOfNotNull(e.restore()) }
    for (i in ImportTrash.all(ctx)) out += DeletedItem(i.id,
        if (i.batch.kind == "wert") i.batch.items.joinToString { ImportLogCore.itemLine(it) }
        else ctx.getString(R.string.deleted_import, i.batch.lab.ifBlank { ctx.getString(R.string.import_log_core_lab_unknown) }),
        i.batch.dateDdMmYyyy + if (i.batch.kind == "wert") "" else " · " + i.batch.items.take(4).joinToString { it.parameter } + if (i.batch.items.size > 4) " …" else "", i.time) { ImportTrash.restore(ctx, i) }
    return out.sortedByDescending { it.time }
}

private fun note(s: String) = if (s.isBlank()) "" else " · $s"

/** Everything deleted in the last [Trash.DAYS] days, with a way back. */
@Composable
fun DeletedScreen(onRefresh: () -> Unit, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<DeletedItem>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problems by remember { mutableStateOf<List<UiText>>(emptyList()) }
    LaunchedEffect(Unit) { items = withContext(Dispatchers.IO) { deletedItems(ctx) } }
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.deleted_title), modifier = Modifier.asHeading()) },
        navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } }) }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(stringResource(R.string.deleted_hint, Trash.DAYS), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(problems) { Text(it.text(), color = MaterialTheme.colorScheme.error) }
            val l = items.orEmpty()
            if (items != null && l.isEmpty()) item { Text(stringResource(R.string.deleted_empty)) }
            items(l, key = { it.key }) { d ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).asOneBlock()) {
                            Text(d.title, style = MaterialTheme.typography.titleMedium)
                            Text(d.detail, maxLines = 3, style = MaterialTheme.typography.bodyMedium)
                            Text(stringResource(R.string.deleted_on, DATE_LONG.format(Instant.ofEpochMilli(d.time).atZone(ZoneId.systemDefault()))),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton({
                            busy = true
                            scope.launch(NonCancellable) {
                                problems = try { withContext(Dispatchers.IO) { d.restore() } } catch (e: Exception) { listOf(UiText(R.string.deleted_text, e.message ?: e.javaClass.simpleName)) }
                                items = withContext(Dispatchers.IO) { deletedItems(ctx) }; busy = false; onRefresh()
                            }
                        }, enabled = !busy) { ButtonFor(stringResource(R.string.deleted_restore), d.title) }
                    }
                }
            }
        }
    }
}
