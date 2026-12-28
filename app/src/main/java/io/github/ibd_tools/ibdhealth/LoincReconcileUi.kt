@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** normName of the parameters without code "by design" (loinc.csv: export=0, no code, no suggestion). Small; acceptable even on the main thread. */
fun loadLoincByDesign(ctx: Context): Set<String> = try {
    LoincReconcile.byDesignNames(ctx.assets.open("loinc.csv").bufferedReader(Charsets.UTF_8).use { it.readText() })
} catch (_: Exception) { emptySet() }

private fun fitText(f: LoincReconcile.UnitFit): Int = when (f) {
    LoincReconcile.UnitFit.PASST -> R.string.loinc_rec_fit_ok
    LoincReconcile.UnitFit.PASST_NICHT -> R.string.loinc_rec_fit_mismatch
    LoincReconcile.UnitFit.MOLMASSE -> R.string.loinc_rec_fit_molar_mass
    LoincReconcile.UnitFit.UNBEKANNT -> R.string.loinc_rec_fit_unknown
}

@Composable
private fun FitLabel(f: LoincReconcile.UnitFit) {
    val c = when (f) {
        LoincReconcile.UnitFit.PASST_NICHT -> MaterialTheme.colorScheme.error
        LoincReconcile.UnitFit.PASST -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(stringResource(R.string.loinc_rec_fit_hint, stringResource(fitText(f))), style = MaterialTheme.typography.labelMedium, color = c)
}

@Composable
private fun ReasonRow(r: LoincReconcile.MatchReason) {
    val (mark, color) = when (r.status) {
        LoincReconcile.ReasonStatus.MATCH -> "✓" to MaterialTheme.colorScheme.primary
        LoincReconcile.ReasonStatus.MISMATCH -> "!" to MaterialTheme.colorScheme.error
        LoincReconcile.ReasonStatus.UNKNOWN -> "?" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text("$mark ${r.label.text()}: ${r.detail.text()}", style = MaterialTheme.typography.bodySmall, color = color)
}

@Composable
fun LoincNoticeDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val text = remember(ctx) {
        try { ctx.assets.open("LOINC_NOTICE.txt").bufferedReader(Charsets.UTF_8).use { it.readText() } }
        catch (_: Exception) { LoincCatalog.LICENSE_NOTICE }
    }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(stringResource(R.string.loinc_rec_notice)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(text, style = MaterialTheme.typography.bodyMedium) } },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.loinc_rec_close)) } },
    )
}

@Composable
private fun referenceText(obs: LoincReconcile.ObservationSummary): String? = obs.reference?.let { r ->
    obs.referenceDate?.let { stringResource(R.string.loinc_reconcile_ref_from, r, it) } ?: r
}

@Composable
private fun ObservationContextCard(obs: LoincReconcile.ObservationSummary, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth().padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
        shape = MaterialTheme.shapes.small,
    ) {
        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            val head = buildString {
                append(stringResource(R.string.loinc_rec_last_value, obs.valueWithUnit))
                obs.flag?.let { append(" (").append(it).append(")") }
                append(" · ").append(obs.dateText)
            }
            Text(head, style = MaterialTheme.typography.labelLarge)
            val meta = listOfNotNull(
                referenceText(obs)?.let { stringResource(R.string.loinc_rec_ref, it) } ?: stringResource(R.string.loinc_rec_ref_unknown),
                obs.lab?.let { stringResource(R.string.loinc_rec_lab, it) },
                obs.categories?.let { stringResource(R.string.loinc_rec_category, it.split(", ").joinToString(", ") { c -> ParamNames.category(c) }) },
                "n = ${obs.count}",
            ).joinToString(" · ")
            Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LoincDetailRow(label: String, value: String) {
    Text("$label: $value", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun CandidateCard(c: LoincReconcile.Candidate, onTake: () -> Unit) {
    val details = remember(c.entry, c.hit.titleDe) { LoincReconcile.loincDetails(c.entry, c.hit.titleDe) }
    Card(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(c.hit.titleDe, style = MaterialTheme.typography.titleSmall)
            details.englishName?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(Modifier.padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                LoincDetailRow("LOINC", details.code + (details.clazz?.let { " · " + stringResource(R.string.loinc_rec_class, it) } ?: ""))
                details.system?.let { LoincDetailRow(stringResource(R.string.loinc_rec_material), it) }
                details.property?.let { LoincDetailRow(stringResource(R.string.loinc_rec_property), it) }
                details.scale?.let { LoincDetailRow(stringResource(R.string.loinc_rec_scale), it) }
                details.units?.let { LoincDetailRow(stringResource(R.string.loinc_rec_example_units), it) }
            }
            if (c.reasons.isNotEmpty()) {
                Column(Modifier.padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    c.reasons.forEach { ReasonRow(it) }
                }
            }
            Text(
                stringResource(R.string.loinc_rec_ref_range_note),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    if (c.reasons.isEmpty()) FitLabel(c.fit)
                    else if (LoincReconcile.hasDimensionMismatch(c)) {
                        Text(stringResource(R.string.loinc_rec_check_mismatch), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error)
                    }
                }
                Button(onTake) { Text(stringResource(R.string.loinc_rec_take)) }
            }
        }
    }
}

/**
 * Reconciliation of parameters without a LOINC code: load the catalog in the background, compute suggestions, the user accepts or searches.
 * [store] belongs to the navigator (same instance as for displaying the codes in list and detail).
 */
@Composable
fun LoincReconcileScreen(allSeries: List<LabSeries>, store: LoincAssignmentStore, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val assigns = store.all()
    val seriesByKey = remember(allSeries) { allSeries.associateBy { it.key } }
    // Computation is normally already running (navigator); only a safeguard here, no effect if the state is unchanged
    LaunchedEffect(allSeries, assigns) { LoincReconcileState.ensure(ctx, allSeries, assigns) }
    val catalog = LoincReconcileState.catalog
    val prepared = LoincReconcileState.prepared
    val computing = LoincReconcileState.computing
    val done = LoincReconcileState.done
    val total = LoincReconcileState.total
    val skipped = remember { mutableStateListOf<String>() }
    var expanded by remember { mutableStateOf<String?>(null) }
    var searchFor by remember { mutableStateOf<LoincReconcile.Item?>(null) }
    var changing by remember { mutableStateOf<LoincReconcile.Item?>(null) }
    var aliasManager by remember { mutableStateOf<LoincReconcile.Assigned?>(null) }
    var aliasDraft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf<String?>(null) }
    var showNotice by remember { mutableStateOf(false) }
    var showExportDialog by remember { mutableStateOf(false) }
    var exportOptions by remember { mutableStateOf(LoincTransfer.ExportOptions()) }
    var importPreview by remember { mutableStateOf<LoincTransfer.ImportPreview?>(null) }
    val prep = prepared
    val result = remember(prep, assigns) { prep?.resolveRecords(assigns) }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val res = result ?: return@rememberLauncherForActivityResult
        if (uri == null) return@rememberLauncherForActivityResult
        val opts = exportOptions
        val catSnap = catalog.orEmpty()
        scope.launch {
            note = withContext(Dispatchers.IO) {
                runCatching {
                    val csv = LoincTransfer.exportCsv(res, catSnap, opts)
                    ctx.contentResolver.openOutputStream(uri, "wt")?.use { it.write(csv.toByteArray(Charsets.UTF_8)) }
                        ?: error(ctx.getString(R.string.loinc_rec_file_not_writable))
                    val count = LoincTransfer.countExportable(res, opts)
                    ctx.resources.getQuantityString(R.plurals.loinc_rec_exported, count, count, LoincTransfer.FILE_NAME)
                }.getOrElse { ctx.getString(R.string.loinc_rec_export_failed, it.message) }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val catSnap = catalog.orEmpty()
        val existingSnap = store.all()
        scope.launch {
            val parsed = withContext(Dispatchers.IO) {
                runCatching {
                    val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                        ?: error(ctx.getString(R.string.loinc_rec_file_not_readable))
                    LoincTransfer.parseImport(text, existingSnap, catSnap)
                }
            }
            parsed.onSuccess { p ->
                if (p.rows.isEmpty()) note = ctx.getString(R.string.loinc_rec_no_importable_rows)
                else importPreview = p
            }.onFailure { e ->
                note = ctx.getString(R.string.loinc_rec_import_failed, e.message)
            }
        }
    }

    fun remove(name: String, unit: String) {
        store.remove(name, unit)
        scope.launch { note = withContext(Dispatchers.IO) { store.writeCsv() } ?: ctx.getString(R.string.loinc_rec_assignment_removed) }
    }

    fun take(item: LoincReconcile.Item, code: String) {
        val err = store.assign(item.name, code, item.unit)
        if (err != null) { note = err.resolveNested(ctx); return }
        expanded = null; changing = null
        scope.launch { note = withContext(Dispatchers.IO) { store.writeCsv() } ?: ctx.getString(R.string.loinc_rec_assigned_written) }
    }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.loinc_rec_title)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.loinc_rec_back)) } },
        )
    }) { pad ->
        if (result == null) {
            Column(Modifier.padding(pad).fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center) {
                val err = LoincReconcileState.error
                if (err != null) Text(stringResource(R.string.loinc_rec_computation_failed, err), color = MaterialTheme.colorScheme.error)
                else {
                    if (catalog == null || total == 0) CircularProgressIndicator()
                    else LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                    Text(if (catalog == null) stringResource(R.string.loinc_rec_loinc_catalog_loading) else stringResource(R.string.loinc_rec_computing_progress, done, total),
                        Modifier.padding(top = 16.dp))
                }
            }
            return@Scaffold
        }
        val cat = catalog.orEmpty()
        val visible = result.items.filter { it.key !in skipped }
        val groups = listOf(
            Triple(stringResource(R.string.loinc_rec_group_ambiguous), stringResource(R.string.loinc_rec_group_ambiguous_hint),
                visible.filter { it.kind == LoincReconcile.Kind.MEHRDEUTIG }),
            Triple(stringResource(R.string.loinc_rec_group_strong), stringResource(R.string.loinc_rec_group_strong_hint),
                visible.filter { it.kind == LoincReconcile.Kind.EINDEUTIG }),
            Triple(stringResource(R.string.loinc_rec_group_weak), stringResource(R.string.loinc_rec_group_weak_hint),
                visible.filter { it.kind == LoincReconcile.Kind.KEINE }),
        )
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    val bErr = LoincCatalog.bundledError
                    if (bErr != null) Text(stringResource(R.string.loinc_rec_catalog_not_loaded, bErr), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall)
                    else Text(pluralStringResource(R.plurals.loinc_rec_terms_loaded, LoincCatalog.bundledCount, LoincCatalog.bundledCount), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.loinc_rec_summary, result.mitLoinc, result.ohneLoinc, result.zugeordnet),
                        style = MaterialTheme.typography.titleMedium)
                    if (computing) {
                        if (total > 0) LinearProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.fillMaxWidth())
                        else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(LoincReconcileState.progressText()?.text() ?: stringResource(R.string.loinc_rec_computing), style = MaterialTheme.typography.bodySmall)
                    }
                    Text(stringResource(R.string.loinc_rec_unconfirmed_note),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (cat.none { it.source == "LOINC" || it.source == "Katalog" })
                        Text(stringResource(R.string.loinc_rec_catalog_unavailable), color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall)
                    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ showExportDialog = true }) { Text(stringResource(R.string.loinc_rec_export_csv)) }
                        OutlinedButton({ importLauncher.launch(arrayOf("text/*", "application/csv", "application/octet-stream", "*/*")) }) {
                            Text(stringResource(R.string.loinc_rec_import_csv))
                        }
                    }
                    Row {
                        TextButton({ showNotice = true }) { Text(stringResource(R.string.loinc_rec_notice)) }
                        if (skipped.isNotEmpty()) TextButton({ skipped.clear() }) { Text(pluralStringResource(R.plurals.loinc_rec_show_skipped, skipped.size, skipped.size)) }
                    }
                }
                HorizontalDivider()
            }
            if (visible.isEmpty()) {
                item { Text(if (result.ohneLoinc == 0) stringResource(R.string.loinc_rec_all_have_code) else stringResource(R.string.loinc_rec_rest_skipped),
                    Modifier.padding(16.dp)) }
            }
            for ((title, hint, list) in groups) {
                if (list.isEmpty()) continue
                item(key = "h:$title") {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)) {
                        Text("$title (${list.size})", style = MaterialTheme.typography.titleMedium)
                        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                items(list, key = { it.key }) { item ->
                    val open = expanded == item.key
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        Row(Modifier.fillMaxWidth().clickable { expanded = if (open) null else item.key }.padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(ParamNames.label(item.name), style = MaterialTheme.typography.bodyLarge)
                                val sub = buildString {
                                    if (item.unit.isNotBlank()) append(item.unit).append(" · ")
                                    append(
                                        when {
                                            item.candidates.isEmpty() -> stringResource(R.string.loinc_rec_few_hints)
                                            item.kind == LoincReconcile.Kind.KEINE -> pluralStringResource(R.plurals.loinc_rec_unclear_candidates, item.candidates.size, item.candidates.size)
                                            item.kind == LoincReconcile.Kind.MEHRDEUTIG -> pluralStringResource(R.plurals.loinc_rec_ambiguous_candidates, item.candidates.size, item.candidates.size)
                                            else -> pluralStringResource(R.plurals.loinc_rec_candidates, item.candidates.size, item.candidates.size)
                                        },
                                    )
                                }
                                Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(if (open) "▴" else "▾")
                        }
                        if (open) {
                            seriesByKey[item.key]?.let { LoincReconcile.observationSummary(it) }?.let { obs ->
                                ObservationContextCard(obs)
                            }
                            if (item.candidates.isEmpty()) {
                                Text(
                                    stringResource(R.string.loinc_rec_no_suggestion_long),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(bottom = 4.dp),
                                )
                            }
                            item.candidates.forEach { c -> CandidateCard(c) { take(item, c.entry.code) } }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                                OutlinedButton({ searchFor = item }) { Text(stringResource(R.string.loinc_rec_search_yourself)) }
                                TextButton({ skipped.add(item.key); expanded = null }) { Text(stringResource(R.string.loinc_rec_skip)) }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
            if (assigns.isNotEmpty()) {
                item(key = "h:assigned") {
                    Text(stringResource(R.string.loinc_rec_assigned_by_you, assigns.size), Modifier.padding(start = 16.dp, top = 24.dp, bottom = 4.dp),
                        style = MaterialTheme.typography.titleMedium)
                }
                items(assigns, key = { "a:${ParamMatcher.normName(it.name)}|${ParamMatcher.normUnit(it.unit)}" }) { a ->
                    val entry by produceState<CatalogEntry?>(null, a.code, catalog) {
                        value = withContext(Dispatchers.Default) {
                            catalog?.firstOrNull { it.code == a.code }
                        }
                    }
                    val obs = remember(a.name, a.unit, allSeries) {
                        LoincReconcile.seriesForAssignment(a.name, a.unit, allSeries)?.let { LoincReconcile.observationSummary(it) }
                    }
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Text(ParamNames.label(a.name), style = MaterialTheme.typography.bodyLarge)
                        if (obs != null) {
                            val line = listOfNotNull(
                                "${obs.valueWithUnit}${obs.flag?.let { " ($it)" } ?: ""} (${obs.dateText})",
                                referenceText(obs)?.let { stringResource(R.string.loinc_rec_ref_short, it) },
                                obs.lab,
                            ).joinToString(" · ")
                            Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else if (a.unit.isNotBlank()) {
                            Text(a.unit, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            Text(stringResource(R.string.loinc_rec_unit_missing),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val e = entry
                        val title = e?.let { LoincSearch.hit(it).titleDe }.orEmpty()
                        Text(listOf(a.code, title).filter { it.isNotBlank() }.joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (e != null) {
                            val details = LoincReconcile.loincDetails(e, title)
                            val loincMeta = listOfNotNull(details.system, details.property, details.scale, details.units?.let { stringResource(R.string.loinc_rec_examples, it) })
                                .joinToString(" · ")
                            if (loincMeta.isNotBlank()) {
                                Text(loincMeta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (a.aliases.isNotEmpty()) Text(stringResource(R.string.loinc_rec_aliases_list, a.aliases.joinToString(", ")),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton({
                                scope.launch {
                                    val c = catalog.orEmpty()
                                    val key = "assignment:${ParamMatcher.normName(a.name)}|${ParamMatcher.normUnit(a.unit)}"
                                    changing = withContext(Dispatchers.Default) { LoincReconcile.itemFor(a.name, key, a.unit, c) }
                                }
                            }) { Text(stringResource(R.string.loinc_rec_change)) }
                            TextButton({
                                val key = "assignment:${ParamMatcher.normName(a.name)}|${ParamMatcher.normUnit(a.unit)}"
                                aliasManager = LoincReconcile.Assigned(a.name, key, a.unit, a.code, a.aliases)
                                aliasDraft = ""
                            }) { Text(stringResource(R.string.loinc_rec_aliases)) }
                            TextButton({ remove(a.name, a.unit) }) { Text(stringResource(R.string.loinc_rec_remove_assignment)) }
                        }
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    }
    changing?.let { item ->
        val changeObs = remember(item, allSeries) {
            (seriesByKey[item.key] ?: LoincReconcile.seriesForAssignment(item.name, item.unit, allSeries))
                ?.let { LoincReconcile.observationSummary(it) }
        }
        AlertDialog(
            onDismissRequest = { changing = null },
            title = { Text(stringResource(R.string.loinc_rec_change_title, ParamNames.label(item.name))) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    changeObs?.let { ObservationContextCard(it) }
                    if (item.candidates.isEmpty()) Text(stringResource(R.string.loinc_rec_no_suggestion), style = MaterialTheme.typography.bodyMedium)
                    item.candidates.forEach { c -> CandidateCard(c) { take(item, c.entry.code) } }
                }
            },
            confirmButton = { TextButton({ searchFor = item; changing = null }) { Text(stringResource(R.string.loinc_rec_search_yourself)) } },
            dismissButton = { TextButton({ changing = null }) { Text(stringResource(R.string.loinc_rec_cancel)) } },
        )
    }
    aliasManager?.let { assignment ->
        AlertDialog(
            onDismissRequest = { aliasManager = null },
            title = { Text(stringResource(R.string.loinc_rec_aliases_list, assignment.assignmentName)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (assignment.aliases.isEmpty()) Text(stringResource(R.string.loinc_rec_no_aliases))
                    assignment.aliases.forEach { alias ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(alias, Modifier.weight(1f))
                            TextButton({
                                store.removeAlias(assignment.assignmentName, assignment.assignmentUnit, alias)
                                aliasManager = assignment.copy(aliases = assignment.aliases - alias)
                                scope.launch { note = withContext(Dispatchers.IO) { store.writeCsv() } ?: ctx.getString(R.string.loinc_rec_alias_removed) }
                            }) { Text(stringResource(R.string.loinc_rec_remove)) }
                        }
                    }
                    OutlinedTextField(aliasDraft, { aliasDraft = it }, label = { Text(stringResource(R.string.loinc_rec_another_label)) }, singleLine = true)
                    Text(stringResource(R.string.loinc_rec_alias_unit_note, assignment.assignmentUnit.ifBlank { stringResource(R.string.loinc_rec_no_unit) }),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val err = store.addAlias(assignment.assignmentName, assignment.assignmentUnit, aliasDraft)
                    if (err != null) note = err.resolveNested(ctx)
                    else {
                        aliasManager = assignment.copy(aliases = assignment.aliases + aliasDraft.trim())
                        aliasDraft = ""
                        scope.launch { note = withContext(Dispatchers.IO) { store.writeCsv() } ?: ctx.getString(R.string.loinc_rec_alias_saved) }
                    }
                }, enabled = aliasDraft.isNotBlank()) { Text(stringResource(R.string.loinc_rec_add_alias)) }
            },
            dismissButton = { TextButton({ aliasManager = null }) { Text(stringResource(R.string.loinc_rec_close)) } },
        )
    }
    searchFor?.let { item ->
        LoincSearchDialog(cat = catalog.orEmpty(), catalogLoading = catalog == null, initialQuery = item.name, unit = item.unit,
            onPick = { e -> searchFor = null; take(item, e.code) }, onDismiss = { searchFor = null })
    }
    val curResult = result
    if (showExportDialog && curResult != null) {
        val count = LoincTransfer.countExportable(curResult, exportOptions)
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text(stringResource(R.string.loinc_rec_export_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        stringResource(R.string.loinc_rec_export_description),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(Modifier.fillMaxWidth().clickable {
                        exportOptions = exportOptions.copy(includeUnsure = !exportOptions.includeUnsure)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(exportOptions.includeUnsure, { exportOptions = exportOptions.copy(includeUnsure = it) })
                        Text(stringResource(R.string.loinc_rec_export_unsure), style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(Modifier.fillMaxWidth().clickable {
                        exportOptions = exportOptions.copy(includeManual = !exportOptions.includeManual)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(exportOptions.includeManual, { exportOptions = exportOptions.copy(includeManual = it) })
                        Text(stringResource(R.string.loinc_rec_export_manual, curResult.assigned.size), style = MaterialTheme.typography.bodyMedium)
                    }
                    Row(Modifier.fillMaxWidth().clickable {
                        exportOptions = exportOptions.copy(includeStrong = !exportOptions.includeStrong)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(exportOptions.includeStrong, { exportOptions = exportOptions.copy(includeStrong = it) })
                        Text(stringResource(R.string.loinc_rec_export_strong), style = MaterialTheme.typography.bodyMedium)
                    }
                    Text(pluralStringResource(R.plurals.loinc_rec_selected, count, count), style = MaterialTheme.typography.labelMedium)
                }
            },
            confirmButton = {
                TextButton(enabled = count > 0, onClick = {
                    showExportDialog = false
                    exportLauncher.launch(LoincTransfer.FILE_NAME)
                }) { Text(stringResource(R.string.loinc_rec_save)) }
            },
            dismissButton = { TextButton({ showExportDialog = false }) { Text(stringResource(R.string.loinc_rec_cancel)) } },
        )
    }
    importPreview?.let { preview ->
        val applyCount = preview.toApply.size
        AlertDialog(
            onDismissRequest = { importPreview = null },
            title = { Text(stringResource(R.string.loinc_rec_import_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(R.string.loinc_rec_import_summary, applyCount, preview.unchangedCount, preview.skippedEmptyCount, preview.problemRows.size),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (preview.toApply.isNotEmpty()) {
                        Text(stringResource(R.string.loinc_rec_to_apply), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
                        preview.toApply.take(40).forEach { r ->
                            val change = if (r.previousCode.isNotEmpty()) "${r.previousCode} → ${r.code}" else r.code
                            val warn = if (!r.inCatalog) " (${r.detail?.text().orEmpty()})" else ""
                            Text("• ${r.parameter}: $change$warn", style = MaterialTheme.typography.bodySmall,
                                color = if (r.inCatalog) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
                        }
                        if (preview.toApply.size > 40) Text(pluralStringResource(R.plurals.loinc_rec_more, preview.toApply.size - 40, preview.toApply.size - 40), style = MaterialTheme.typography.bodySmall)
                    }
                    if (preview.problemRows.isNotEmpty()) {
                        Text(stringResource(R.string.loinc_rec_skipped_invalid), style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
                        preview.problemRows.take(30).forEach { r ->
                            Text(stringResource(R.string.loinc_rec_problem_row, r.line.toString(), r.parameter.ifBlank { stringResource(R.string.loinc_rec_no_name) }, r.detail?.text().orEmpty()),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = applyCount > 0, onClick = {
                    val (doneCount, errs) = LoincTransfer.applyPreview(preview) { name, code, unit -> store.assign(name, code, unit) }
                    importPreview = null
                    scope.launch {
                        val csvNote = withContext(Dispatchers.IO) { store.writeCsv() }
                        val errTxt = if (errs.isEmpty()) "" else " " + ctx.resources.getQuantityString(R.plurals.loinc_rec_errors, errs.size, errs.size)
                        note = ctx.resources.getQuantityString(R.plurals.loinc_rec_applied, doneCount, doneCount, errTxt) + " " + (csvNote ?: ctx.getString(R.string.loinc_rec_csv_updated))
                    }
                }) { Text(stringResource(R.string.loinc_rec_take_count, applyCount)) }
            },
            dismissButton = { TextButton({ importPreview = null }) { Text(stringResource(R.string.loinc_rec_cancel)) } },
        )
    }
    if (showNotice) LoincNoticeDialog { showNotice = false }
}

private val SYSTEM_CHIPS = listOf(
    R.string.loinc_rec_spec_serum to "Ser/Plas", R.string.loinc_rec_spec_blood to "Bld", R.string.loinc_rec_spec_urine to "Urine",
    R.string.loinc_rec_spec_stool to "Stool", R.string.loinc_rec_spec_csf to "CSF",
)
private val PROPERTY_CHIPS = listOf(
    R.string.loinc_rec_prop_mass to "MCnc",
    R.string.loinc_rec_prop_substance to "SCnc",
    R.string.loinc_rec_prop_number to "NCnc",
    R.string.loinc_rec_prop_catalytic to "CCnc",
    R.string.loinc_rec_prop_mass_fraction to "MFr",
    R.string.loinc_rec_prop_number_fraction to "NFr",
)

private sealed interface SearchState {
    data object Loading : SearchState
    data class Done(val hits: List<Hit>) : SearchState
}

/**
 * Manual search in the local catalog: text, filters for specimen (SYSTEM) and quantity (PROPERTY); tapping accepts the hit.
 * The unit is optional ("Einheit beachten", off by default): it sorts matching hits to the front but never removes one.
 */
@Composable
fun LoincSearchDialog(
    cat: List<CatalogEntry>, initialQuery: String, unit: String, onPick: (CatalogEntry) -> Unit, onDismiss: () -> Unit,
    catalogLoading: Boolean = false,
) {
    var query by remember { mutableStateOf(initialQuery) }
    var system by remember { mutableStateOf("") }
    var property by remember { mutableStateOf("") }
    var quant by remember { mutableStateOf(false) }
    var unitCare by remember { mutableStateOf(false) }
    val scrollA = rememberScrollState()
    val scrollB = rememberScrollState()
    val state by produceState<SearchState>(SearchState.Loading, query, system, property, quant, unitCare, cat, catalogLoading) {
        value = SearchState.Loading
        if (catalogLoading) return@produceState
        delay(250)
        value = withContext(Dispatchers.Default) {
            val f = Filters(system, property, onlyQuantitative = quant)
            val hits = if (unitCare && unit.isNotBlank()) LoincSearch.preferUnit(LoincSearch.search(query, cat, f, 5000), unit).take(50)
            else LoincSearch.search(query, cat, f, 50)
            SearchState.Done(hits)
        }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        NoDim()
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.loinc_rec_search_title), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    TextButton(onDismiss) { Text(stringResource(R.string.loinc_rec_close)) }
                }
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.loinc_rec_search_field)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.loinc_rec_material), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth().horizontalScroll(scrollA), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SYSTEM_CHIPS.forEach { (label, v) -> FilterChip(system == v, { system = if (system == v) "" else v }, label = { Text(stringResource(label)) }) }
                }
                Text(stringResource(R.string.loinc_rec_property), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium)
                Row(Modifier.fillMaxWidth().horizontalScroll(scrollB), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PROPERTY_CHIPS.forEach { (label, v) -> FilterChip(property == v, { property = if (property == v) "" else v }, label = { Text(stringResource(label)) }) }
                    FilterChip(quant, { quant = !quant }, label = { Text(stringResource(R.string.loinc_rec_quant_only)) })
                    if (unit.isNotBlank()) FilterChip(unitCare, { unitCare = !unitCare }, label = { Text(stringResource(R.string.loinc_rec_consider_unit)) })
                }
                if (unit.isNotBlank()) Text(stringResource(R.string.loinc_rec_your_unit, unit), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                when (val st = state) {
                    SearchState.Loading -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(if (catalogLoading) stringResource(R.string.loinc_rec_catalog_loading) else stringResource(R.string.loinc_rec_searching), Modifier.padding(top = 8.dp),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    is SearchState.Done -> {
                        if (st.hits.isEmpty()) Text(stringResource(R.string.loinc_rec_no_hits), style = MaterialTheme.typography.bodyMedium)
                        LazyColumn(Modifier.fillMaxWidth()) {
                            items(st.hits, key = { it.entry.code }) { h ->
                                val fit = LoincReconcile.unitFit(unit, h.entry)
                                Column(Modifier.fillMaxWidth().clickable { onPick(h.entry) }.padding(vertical = 8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(h.titleDe, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyLarge)
                                        if (h.english) Text(" EN", style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.tertiary)
                                    }
                                    Text(h.subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    if (unit.isNotBlank()) FitLabel(fit)
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        }
    }
}
