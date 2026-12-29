@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.ibd_tools.ibdhealth.R

/** Selection row in the parameter picker. */
data class PickItem(val value: String, val label: String, val sub: String)

/**
 * String resource of the note for a package entry; null = resolvable.
 * [series] = visible series, [rawSeries] = all series incl. hidden ones.
 */
@StringRes
fun entryNote(entry: String, series: List<LabSeries>, rawSeries: List<LabSeries>, packages: List<Preset>): Int? {
    if (entry.startsWith("@")) {
        val ref = entry.drop(1)
        if (packages.any { it.id == ref }) return null
        if (series.any { s -> s.categories.any { Presets.slug(it) == ref } }) return null
        return R.string.package_editor_ref_not_found
    }
    if (Presets.find(entry, series) != null) return null
    if (Presets.find(entry, rawSeries) != null) return R.string.package_editor_hidden
    return R.string.package_editor_not_in_data
}

/** Display name of an entry (references as package/category name). */
fun entryLabel(context: Context, entry: String, series: List<LabSeries>, packages: List<Preset>): String {
    if (!entry.startsWith("@")) return ParamNames.label(entry)
    val ref = entry.drop(1)
    packages.firstOrNull { it.id == ref }?.let { return context.getString(R.string.package_editor_package_label, it.displayTitle(context)) }
    series.flatMap { it.categories }.distinct().firstOrNull { Presets.slug(it) == ref }?.let { return context.getString(R.string.package_editor_category_label, categoryLabel(context, it)) }
    return entry
}

/** All selectable entries: references (packages, categories) and all parameter names. */
fun pickItems(context: Context, series: List<LabSeries>, packages: List<Preset>, selfId: String?): List<PickItem> {
    val out = ArrayList<PickItem>()
    for (p in packages) {
        if (p.id == selfId) continue
        out.add(PickItem("@" + p.id, context.getString(R.string.package_editor_package_label, p.displayTitle(context)),
            context.getString(R.string.package_editor_package_ref)))
    }
    val cats = series.flatMap { it.categories }.distinct().sortedBy(Presets::categorySortKey)
    for (c in cats) out.add(PickItem("@" + Presets.slug(c), context.getString(R.string.package_editor_category_label, categoryLabel(context, c)),
        context.getString(R.string.package_editor_category_ref)))
    for (s in series.filter { it.numeric }.byLabel()) {
        out.add(PickItem(s.name, displayName(s), s.categories.joinToString(", ") { categoryLabel(context, it) }))
    }
    return out
}

@Composable
fun PackageEditorScreen(
    id: String?,
    store: PackageStore,
    series: List<LabSeries>,
    rawSeries: List<LabSeries>,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val packages = store.packages
    val existing = if (id == null) null else packages.firstOrNull { it.id == id }
    val shownTitle = existing?.displayTitle(context) ?: ""
    var title by remember(id) { mutableStateOf(shownTitle) }
    val entries = remember(id) { mutableStateListOf<String>().also { it.addAll(existing?.entries ?: emptyList()) } }
    var showPicker by remember { mutableStateOf(false) }
    val canDelete = id != null && existing != null
    val custom = id != null && store.isCustom(id)
    val modified = id != null && !custom && store.isModified(id)

    val noteColor = MaterialTheme.colorScheme.onSurfaceVariant
    val normalColor = MaterialTheme.colorScheme.onSurface
    val errorColor = MaterialTheme.colorScheme.error

    fun save() {
        val t = title.trim()
        if (t.isEmpty()) return
        val pid = id ?: store.newId(t)
        // An untouched default title keeps its stored form so that it stays translatable
        val stored = if (existing?.titleRes != null && t == shownTitle) existing.title else t
        store.save(Preset(pid, stored, entries.toList()))
        onBack()
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(if (id == null) stringResource(R.string.package_editor_new_title) else stringResource(R.string.package_editor_edit_title), modifier = Modifier.asHeading()) },
            navigationIcon = {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.package_editor_back)) }
            },
            actions = { TextButton({ save() }, enabled = title.isNotBlank()) { Text(stringResource(R.string.package_editor_save)) } },
        )
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.package_editor_title_label)) },
                    singleLine = true,
                    isError = title.isBlank(),
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                )
                Text(stringResource(R.string.package_editor_params_header, entries.size), Modifier.padding(start = 16.dp, bottom = 4.dp),
                    style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                if (entries.isEmpty()) {
                    Text(stringResource(R.string.package_editor_empty), Modifier.padding(horizontal = 16.dp),
                        style = MaterialTheme.typography.bodyMedium, color = noteColor)
                }
            }
            itemsIndexed(entries.toList()) { i, e ->
                val note = entryNote(e, series, rawSeries, packages)
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(vertical = 4.dp)) {
                        Text(entryLabel(context, e, series, packages), style = MaterialTheme.typography.bodyLarge,
                            color = if (note == null) normalColor else noteColor,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (note != null) {
                            Text(stringResource(R.string.package_editor_note_kept, stringResource(note)), style = MaterialTheme.typography.bodySmall,
                                color = noteColor)
                        }
                    }
                    val up = stringResource(R.string.a11y_move_up)
                    val down = stringResource(R.string.a11y_move_down)
                    TextButton({ if (i > 0) { val x = entries.removeAt(i); entries.add(i - 1, x) } }, enabled = i > 0, modifier = Modifier.semantics { contentDescription = up },
                        contentPadding = PaddingValues(horizontal = 8.dp)) { Text("▲") }
                    TextButton({ if (i < entries.size - 1) { val x = entries.removeAt(i); entries.add(i + 1, x) } },
                        enabled = i < entries.size - 1, modifier = Modifier.semantics { contentDescription = down },
                        contentPadding = PaddingValues(horizontal = 8.dp)) { Text("▼") }
                    IconButton({ if (i < entries.size) entries.removeAt(i) }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.package_editor_remove))
                    }
                }
                HorizontalDivider()
            }
            item {
                OutlinedButton({ showPicker = true }, Modifier.padding(16.dp)) { Text(stringResource(R.string.package_editor_add_param)) }
                Button({ save() }, Modifier.padding(horizontal = 16.dp), enabled = title.isNotBlank()) { Text(stringResource(R.string.package_editor_save)) }
                if (modified) {
                    OutlinedButton({ store.resetToDefault(id!!); onBack() }, Modifier.padding(16.dp)) {
                        Text(stringResource(R.string.package_editor_restore_default))
                    }
                }
                if (canDelete) {
                    TextButton({ store.delete(id!!); onBack() }, Modifier.padding(horizontal = 8.dp)) {
                        Text(if (custom) stringResource(R.string.package_editor_delete) else stringResource(R.string.package_editor_delete_default), color = errorColor)
                    }
                }
            }
        }
    }

    if (showPicker) {
        val items = remember(series, packages, id) { pickItems(context, series, packages, id) }
        var query by remember { mutableStateOf("") }
        val shown = if (query.isBlank()) items else items.filter {
            it.label.contains(query.trim(), ignoreCase = true) || it.value.contains(query.trim(), ignoreCase = true)
        }
        AlertDialog(
            onDismissRequest = { showPicker = false },
            title = { Text(stringResource(R.string.package_editor_add_param)) },
            text = {
                Column {
                    OutlinedTextField(query, { query = it }, singleLine = true,
                        label = { Text(stringResource(R.string.package_editor_search)) }, modifier = Modifier.fillMaxWidth())
                    LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 8.dp)) {
                        items(shown, key = { it.value }) { it2 ->
                            val already = it2.value in entries
                            Column(Modifier.fillMaxWidth()
                                .clickable(enabled = !already) { entries.add(it2.value) }
                                .tapHeight().padding(vertical = 8.dp)) {
                                Text(if (already) stringResource(R.string.package_editor_already_included, it2.label) else it2.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = if (already) noteColor else normalColor)
                                if (it2.sub.isNotEmpty()) {
                                    Text(it2.sub, style = MaterialTheme.typography.bodySmall, color = noteColor,
                                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton({ showPicker = false }) { Text(stringResource(R.string.package_editor_done)) } },
        )
    }
}
