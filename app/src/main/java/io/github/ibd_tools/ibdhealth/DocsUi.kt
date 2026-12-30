@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.runtime.saveable.rememberSaveable
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.runtime.Composable
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.SuggestionChip
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

/** A report being stored: nothing is assumed, only a set filter preselects its category. */
class NewDoc(val category: DocCategory?) {
    companion object {
        /** Why it cannot be saved yet, or null. */
        @StringRes fun missing(date: LocalDate?, category: DocCategory?): Int? = when {
            date == null && category == null -> R.string.doc_need_both
            date == null -> R.string.doc_need_date
            category == null -> R.string.doc_need_category
            else -> null
        }
    }
}

/** Tab “Reports”: stored documents by category, and the PDF summary for a doctor's visit. */
@Composable
fun DocsTab(data: LabData, onSettings: () -> Unit, onReminders: () -> Unit = {}, onDeleted: () -> Unit = {}, shared: List<Uri> = emptyList(), onSharedTaken: () -> Unit = {},
            onLabs: ((List<Uri>) -> Unit)? = null) {
    val ctx = LocalContext.current
    val core = remember { DocRepo.core(ctx) }
    val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }
    var filter by rememberSaveable { mutableStateOf<DocCategory?>(null) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    // Copies in the cache of the app, which may be gone by the time Android restores the form
    var incoming by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<List<Uri>, ArrayList<String>>({ l -> l.mapTo(ArrayList()) { it.toString() } },
        { l -> l.map(Uri::parse).filter { File(it.path.orEmpty()).exists() } })) { mutableStateOf<List<Uri>>(emptyList()) }
    // Only the ID: the recognised text of a long report is too large for the saved state
    var edit by rememberSaveable(stateSaver = androidx.compose.runtime.saveable.Saver<DocEntry?, String>({ it?.id.orEmpty() }, { id -> DocRepo.entries.firstOrNull { it.id == id } })) {
        mutableStateOf<DocEntry?>(null)
    }
    var view by rememberSaveable { mutableStateOf<String?>(null) }
    var history by rememberSaveable { mutableStateOf<DocCategory?>(null) }
    val historyList = rememberSaveable(history, saver = LazyListState.Saver) { LazyListState() }   // keeps its place while a report is open
    var summary by rememberSaveable { mutableStateOf(false) }
    var made by rememberSaveable { mutableStateOf<String?>(null) }   // path of the PDF summary being shown
    var question by rememberSaveable { mutableStateOf<Question?>(null) }
    var profile by rememberSaveable { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var receiving by remember { mutableStateOf(false) }
    fun say(t: String) { scope.launch { snack.showSnackbar(t, duration = SnackbarDuration.Long) } }
    fun changed(ok: Boolean) { DocRepo.refresh(ctx); if (!ok) say((core.lastError ?: core.loadError)?.resolveNested(ctx) ?: ctx.getString(R.string.flare_not_saved)) }
    fun remove(id: String) {
        changed(core.delete(id))
        scope.launch {
            if (snack.showSnackbar(ctx.getString(R.string.doc_deleted, Trash.DAYS), ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                changed(core.undoDelete(id))
        }
    }
    /** Changes the report as it is stored now and offers to take that back. */
    fun suggestion(id: String, said: String, change: (DocEntry) -> DocEntry, undo: (DocEntry) -> DocEntry) {
        fun put(f: (DocEntry) -> DocEntry): Boolean {
            val e = core.visible().firstOrNull { it.id == id } ?: return false
            return core.put(f(e)).also(::changed)
        }
        if (put(change)) scope.launch {
            snack.currentSnackbarData?.dismiss()
            if (snack.showSnackbar(said, ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) put(undo)
        }
    }
    /** Checks picked files before the form opens: whoever has filled it in should not learn only then that a file is damaged. */
    suspend fun receive(uris: List<Uri>, then: (List<Uri>) -> Unit = { incoming = it }) {
        receiving = true
        try { then(withContext(Dispatchers.IO) { DocIntake.receive(ctx, uris).also { if (!isActive) CaptureCache.delete(ctx, it) } }) }
        catch (x: CancellationException) { throw x }
        catch (x: DocIntake.Refused) { say(x.say(ctx)) }
        catch (x: Exception) { say(ctx.getString(R.string.import_save_failed, x.message ?: x.javaClass.simpleName)) }
        finally { receiving = false }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) scope.launch { receive(it) } }

    // Shared documents open the same form as picked ones, as soon as nothing else is open; if lab values can be imported, [SharedDialog] asks first
    val free = incoming.isEmpty() && !scanning && !adding && !busy && !summary && edit == null && question == null
    LaunchedEffect(shared, free) { if (shared.isNotEmpty() && free && onLabs == null) { receive(shared); onSharedTaken() } }

    /** Saves the entry together with its new files. */
    fun save(e: DocEntry, uris: List<Uri>) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO + NonCancellable) {
                    DocIntake.store(uris.map { File(it.path.orEmpty()) }, DocumentFiles.dir(ctx)) { names ->
                        if (!core.putOrForget(e.copy(files = names))) throw IOException((core.lastError ?: core.loadError)?.resolveNested(ctx) ?: "?")
                    }
                    CaptureCache.delete(ctx, uris)
                }
                DocRepo.refresh(ctx); incoming = emptyList()
            } catch (x: CancellationException) { throw x }
            catch (x: DocIntake.Refused) { say(x.say(ctx)) }
            catch (x: Exception) { DocRepo.refresh(ctx); say(ctx.getString(R.string.import_save_failed, x.message ?: x.javaClass.simpleName)) }
            busy = false
        }
    }

    /** Writes the PDF summary and shows it. It stays outside the stored reports: those are for documents from others. */
    fun createSummary(x: DoctorPdf.Input) {
        busy = true
        scope.launch {
            try {
                val f = withContext(Dispatchers.IO + NonCancellable) {
                    val name = ctx.getString(R.string.pdf_title) + LocalDateTime.now().format(DateTimeFormatter.ofPattern("_yyyy-MM-dd_HHmmss", Locale.ROOT)) + ".pdf"
                    File(File(ctx.cacheDir, CaptureCache.SUMMARIES).apply { mkdirs() }, name).also {
                        try { DoctorPdf.write(ctx, x, it, if (x.parts.weight) BodyRepo(ctx).weight(x.from, x.to) else emptyList()) } catch (e: Exception) { it.delete(); throw e }
                    }
                }
                summary = false; made = f.path
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { say(ctx.getString(R.string.import_save_failed, e.message ?: e.javaClass.simpleName)) }
            busy = false
        }
    }

    // The text of new files is read while the form is open: for proposals and later for the search
    val reading by produceState<DocReading?>(null, incoming) {
        value = null
        if (incoming.isNotEmpty()) try {
            val full = DocText.read(ctx, incoming) { t -> withContext(Dispatchers.Main) { if (value == null) value = DocReading(DocSuggest.find(t, LocalDate.now(), Profile.current(ctx)?.birth), null, false) } }
            value = DocReading(value?.found ?: DocSuggest.Found(emptyList(), null), full, true)
        } catch (x: CancellationException) { throw x }
        catch (x: Throwable) { value = DocReading(value?.found ?: DocSuggest.Found(emptyList(), null), null, true) }   // tried again later by catchUp
    }
    val unread = DocRepo.entries.count { it.text == null }
    LaunchedEffect(unread > 0 && incoming.isEmpty() && !scanning) { if (unread > 0 && incoming.isEmpty() && !scanning) DocText.catchUp(ctx) }
    var query by remember { mutableStateOf("") }
    val words = remember(query) { DocSearch.words(query) }

    if (scanning) { ScannerScreen(onDone = { scanning = false; if (it.isNotEmpty()) incoming = it }, onCancel = { scanning = false }); return }
    if (profile) { ProfileScreen { profile = false }; return }
    made?.let(::File)?.takeIf { it.isFile }?.let { SummaryViewer(it) { made = null }; return }
    val shown = DocRepo.entries.firstOrNull { it.id == view }
    if (shown != null) { DocViewer(shown, onEdit = { edit = shown; view = null }, onBack = { view = null }); return }

    val past = history
    if (past != null) ExamHistoryScreen(past, DocRepo.entries, historyList, snack, onBack = { history = null }, onOpen = { view = it.id }, onDelete = { remove(it.id) },
        onAccept = { d, s -> suggestion(d.id, ctx.getString(R.string.exam_accepted, s.shown(ctx)), { ExamHistory.accept(it, s) }) { ExamHistory.undoAccept(it, s) } },
        onReject = { d, s -> suggestion(d.id, ctx.getString(R.string.exam_rejected), { ExamHistory.reject(it, s) }) { ExamHistory.undoReject(it, s) } })
    else Scaffold(
        topBar = { RootTopBar(stringResource(R.string.doc_title), onSettings) },
        snackbarHost = { SnackbarHost(snack) },
        floatingActionButton = { ExtendedFloatingActionButton(onClick = { if (!busy && !receiving) adding = true }, icon = { Icon(Icons.Filled.Add, stringResource(R.string.doc_add)) }, text = { Text(stringResource(R.string.doc_add)) }) },
    ) { pad ->
        val all = DocRepo.entries
        if (receiving) LinearProgressIndicator(Modifier.padding(pad).fillMaxWidth().zIndex(1f))   // above the list, so that nothing moves
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 96.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ summary = true }, enabled = !busy) { Text(stringResource(R.string.pdf_create)) }
                    TextButton({ profile = true }) { Text(stringResource(R.string.profile_title)) }
                    ReminderButton(onReminders)
                    TextButton(onDeleted) { Text(stringResource(R.string.deleted_title)) }
                }
            }
            item { QuestionsCard(snack, scope) { question = it } }
            core.loadError?.let { e -> item { Text(e.text(), color = MaterialTheme.colorScheme.error) } }
            if (all.isEmpty()) item { Text(stringResource(R.string.doc_empty), style = MaterialTheme.typography.bodyMedium) }
            else item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.doc_search)) },
                    trailingIcon = if (query.isEmpty()) null else ({ IconButton({ query = "" }) { Icon(Icons.Filled.Close, stringResource(R.string.doc_search_clear)) } }),
                    supportingText = if (unread == 0) null else ({ Text(pluralStringResource(R.plurals.doc_unread, unread, unread)) }))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(filter == null, { filter = null }, label = { Text(stringResource(R.string.doc_all)) })
                    for (c in DocCategory.entries) if (all.any { it.category == c } || filter == c) FilterChip(filter == c, { filter = c }, label = { Text(stringResource(c.labelRes)) })
                }
                filter?.takeIf { c -> c in ExamResult.CATEGORIES && all.any { it.category == c } }?.let { c ->
                    TextButton({ history = c }) { Text(stringResource(R.string.exam_history_show, stringResource(c.labelRes))) }
                }
            }
            val hits = all.filter { (filter == null || it.category == filter) && (words.isEmpty() ||
                DocSearch.matches(indexed(it), words, DocSearch.index(ctx.getString(it.category.labelRes) + " " + DATE_LONG.format(it.date) + " " + it.date.year))) }
            if (all.isNotEmpty() && hits.isEmpty()) item { Text(stringResource(R.string.doc_search_none), style = MaterialTheme.typography.bodyMedium) }
            items(hits, key = { it.id }) { d ->
                Card(Modifier.fillMaxWidth()) { EntryItem({ view = d.id }, { remove(d.id) }) {
                    Column(Modifier.padding(12.dp)) {
                        Text(d.title.ifBlank { stringResource(d.category.labelRes) }, style = MaterialTheme.typography.titleMedium)
                        Text(DATE_LONG.format(d.date) + " · " + stringResource(d.category.labelRes) + " · " + pluralStringResource(R.plurals.doc_files, d.files.size, d.files.size),
                            style = MaterialTheme.typography.bodyMedium)
                        d.result.line(ctx).let { if (it.isNotEmpty()) Text(it, style = MaterialTheme.typography.bodyMedium) }
                        if (d.note.isNotBlank()) Text(d.note, maxLines = 3, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (words.isNotEmpty()) remember(d.text, words) { d.text?.let { DocSearch.snippet(it, words) } }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                } }
            }
        }
    }

    question?.let { QuestionDialog(it, snack, scope) { question = null } }
    if (adding) AlertDialog({ adding = false }, title = { Text(stringResource(R.string.doc_add)) }, text = { Text(stringResource(R.string.doc_add_hint)) },
        confirmButton = { TextButton({ adding = false; pick.launch(arrayOf("application/pdf", "image/*")) }) { Text(stringResource(R.string.import_pick_file)) } },
        dismissButton = { TextButton({ adding = false; scanning = true }) { Text(stringResource(R.string.import_scan_camera)) } })
    if (incoming.isNotEmpty()) {
        // Date and category are only placeholders here: the dialog asks for them
        val id = rememberSaveable(incoming) { UUID.randomUUID().toString() }
        val fresh = remember(id) { DocEntry(id, LocalDate.EPOCH, DocCategory.OTHER, "", "", emptyList(), 0) }
        // Scanned pages exist only here: a tap beside the dialog must not throw them away
        var discard by remember(incoming) { mutableStateOf(false) }
        val scanned = incoming.any { File(it.path.orEmpty()).parentFile?.name != CaptureCache.INCOMING }
        DocDialog(fresh, busy, onDismiss = {
            if (scanned) discard = true else { CaptureCache.delete(ctx, incoming); incoming = emptyList() }
        }, onDelete = null, start = NewDoc(filter), hidden = discard, reading = reading, ownQuestion = scanned) { save(it.copy(text = reading?.full), incoming) }
        if (discard) AlertDialog({ discard = false }, title = { Text(stringResource(R.string.doc_discard_title)) }, text = { Text(pluralStringResource(R.plurals.doc_files, incoming.size, incoming.size)) },
            confirmButton = { TextButton({ CaptureCache.delete(ctx, incoming); incoming = emptyList() }) { Text(stringResource(R.string.doc_discard)) } },
            dismissButton = { TextButton({ discard = false }) { Text(stringResource(R.string.flare_back)) } })
    }
    edit?.let { e ->
        DocDialog(e, false, onDismiss = { edit = null }, onDelete = {
            remove(e.id); edit = null
        }) { n -> changed(core.put(n.copy(text = DocRepo.entries.firstOrNull { it.id == n.id }?.text))); edit = null }   // the text may have been read meanwhile
    }
    if (shared.isNotEmpty() && free && !receiving && onLabs != null) SharedDialog(shared.size, onCancel = onSharedTaken,
        onReport = { val l = shared; onSharedTaken(); scope.launch { receive(l) } }, onLabs = { val l = shared; onSharedTaken(); scope.launch { receive(l, onLabs) } })
    if (summary) SummaryDialog(data, busy, onDismiss = { summary = false }) { createSummary(it) }
}

/** Where shared files go: one tap, then the usual form. */
@Composable
private fun SharedDialog(files: Int, onCancel: () -> Unit, onReport: () -> Unit, onLabs: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel, properties = androidx.compose.ui.window.DialogProperties(dismissOnClickOutside = false),
    title = { Text(pluralStringResource(R.plurals.doc_shared_title, files, files)) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onReport, Modifier.fillMaxWidth()) { Text(stringResource(R.string.doc_shared_report)) }
            OutlinedButton(onLabs, Modifier.fillMaxWidth()) { Text(stringResource(R.string.doc_shared_labs)) }
        }
    },
    confirmButton = { TextButton(onCancel) { Text(stringResource(R.string.flare_cancel)) } },
)

/** What was read from new files so far; [full] is there once all pages are done, but not if they could not be read. */
private class DocReading(val found: DocSuggest.Found, val full: String?, val done: Boolean)

/** Date and category found in the text. Nothing is taken over without a tap. */
@Composable
private fun Proposals(reading: DocReading?, category: DocCategory?, date: LocalDate?, onCategory: (DocCategory) -> Unit, onDate: (LocalDate) -> Unit) =
    Column(Modifier.fillMaxWidth().heightIn(min = 72.dp)) {   // same height while reading and afterwards
        val f = reading?.found
        Text(stringResource(if (f == null) R.string.doc_reading else if (f.empty) R.string.doc_found_nothing else R.string.doc_found), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (f != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            f.category?.let { k -> SuggestionChip({ onCategory(k) }, { Text(stringResource(k.labelRes)) }, enabled = category != k) }
            for (d in f.dates) SuggestionChip({ onDate(d) }, { Text(DATE_LONG.format(d)) }, enabled = date != d)
        }
    }

private val indexedTexts = java.util.WeakHashMap<DocEntry, String>()
/** Everything about a report that can be searched; kept, so that typing stays fast with many pages. */
private fun indexed(e: DocEntry): String = indexedTexts.getOrPut(e) { DocSearch.index(listOf(e.title, e.note, e.text.orEmpty()).joinToString("\n")) }

@Composable
private fun DocDialog(e: DocEntry, busy: Boolean, onDismiss: () -> Unit, onDelete: (() -> Unit)?, start: NewDoc? = null, hidden: Boolean = false, reading: DocReading? = null, ownQuestion: Boolean = false, onSave: (DocEntry) -> Unit) {
    var c by rememberSaveable(e.id) { mutableStateOf(if (start == null) e.category else start.category) }
    var date by rememberSaveable(e.id) { mutableStateOf(if (start == null) e.date else null) }
    var title by rememberSaveable(e.id) { mutableStateOf(e.title) }; var note by rememberSaveable(e.id) { mutableStateOf(e.note) }
    var assessment by rememberSaveable(e.id) { mutableStateOf(e.result.assessment) }
    var scores by rememberSaveable(e.id) { mutableStateOf(e.result.scores.mapValues { (_, v) -> shownNumber(v) }) }
    var rejected by rememberSaveable(e.id) { mutableStateOf(ArrayList(e.rejected)) }
    val result = c?.let { ExamResult.of(it, assessment, scores) }
    // While hidden (question whether to discard) the entered values stay
    // New scans have their own question, see [onDismiss]
    val leave = rememberLeave(rememberChanged(c, date, title, note, assessment, scores.toSortedMap(), rejected) && !ownQuestion, onDismiss)
    if (!hidden) PickerSwap { AlertDialog(onDismissRequest = { if (!busy) leave() }, title = { Text(stringResource(if (onDelete == null) R.string.doc_add else R.string.doc_edit)) },
        text = {
            LeaveColumn(leave) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (k in DocCategory.entries) FilterChip(c == k, { c = k }, label = { Text(stringResource(k.labelRes)) }) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DateButton(stringResource(R.string.doc_date), date) { date = it }
                    if (start != null) TextButton({ date = LocalDate.now() }) { Text(stringResource(R.string.doc_today)) }
                }
                if (start != null) Proposals(reading, c, date, { c = it }) { date = it }
                NewDoc.missing(date, c)?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
                c?.takeIf { it in ExamResult.CATEGORIES }?.let { k ->
                    // Without the date it is not clear which values belong to this examination
                    date?.let { d -> ExamProposals(if (start == null) e.text else reading?.full, k, d, start != null && reading?.done != true, start != null, assessment != null, scores, rejected.toSet(),
                        onAccept = { scores = scores + (it.score.token to shownNumber(it.value)) }) { rejected = ArrayList(rejected + it.key) } }
                    ExamFields(k, assessment, scores, { assessment = it }) { scores = it }
                }
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.doc_name)) }, singleLine = true)
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.flare_note)) })
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.flare_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({
            val d = date; val k = c
            if (d != null && k != null && result != null) onSave(e.copy(result = result, rejected = rejected.toSet(), category = k, date = d, title = title.trim(), note = note.trim()))
        }, enabled = !busy && NewDoc.missing(date, c) == null && result != null) { Text(stringResource(R.string.flare_save)) } },
        dismissButton = { TextButton(onDismiss, enabled = !busy) { Text(stringResource(R.string.flare_cancel)) } }) }
}

@Composable
private fun SummaryDialog(data: LabData, busy: Boolean, onDismiss: () -> Unit, onCreate: (DoctorPdf.Input) -> Unit) {
    val ctx = LocalContext.current
    var months by rememberSaveable { mutableStateOf(6) }
    var name by rememberSaveable { mutableStateOf("") }
    val weightOn = remember { BodyRepo.weightOn(ctx) }
    var parts by remember { mutableStateOf(DoctorPdf.Parts(weight = weightOn)) }
    val to = LocalDate.now(); val from = to.minusMonths(months.toLong())
    val available = remember(data, months) { data.series.filter { s -> s.points.any { !it.date.isBefore(from) } }.sortedBy { displayName(it).lowercase() } }
    var keys by remember(data, months) { mutableStateOf(DoctorSummary.preselect(data.series, from, to)) }
    var choose by remember { mutableStateOf(false) }
    val exams = remember(months) { ExamResult.inPeriod(DocRepo.entries, from, to) }
    val notes = remember { NotesChoice() }
    @Composable fun option(on: Boolean, label: String, set: (Boolean) -> Unit) = CheckRow(on, label, style = MaterialTheme.typography.bodyLarge, onChange = set)
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text(stringResource(R.string.pdf_create)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (m in listOf(3, 6, 12, 24)) FilterChip(months == m, { months = m }, label = { Text(stringResource(R.string.pdf_months, m)) })
                }
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.pdf_name)) },
                    supportingText = { Text(stringResource(R.string.pdf_name_hint)) }, singleLine = true)
                NotesOptions(notes)
                option(parts.therapies, stringResource(R.string.pdf_therapies)) { parts = parts.copy(therapies = it) }
                option(parts.flares, stringResource(R.string.pdf_flares)) { parts = parts.copy(flares = it) }
                option(parts.week, stringResource(R.string.week_title)) { parts = parts.copy(week = it) }
                option(parts.stools, stringResource(R.string.pdf_stools)) { parts = parts.copy(stools = it) }
                option(parts.symptoms, stringResource(R.string.pdf_symptoms)) { parts = parts.copy(symptoms = it) }
                if (exams.isNotEmpty()) option(parts.exams, stringResource(R.string.pdf_exams)) { parts = parts.copy(exams = it) }
                if (weightOn) option(parts.weight, stringResource(R.string.body_stats_title_weight)) { parts = parts.copy(weight = it) }
                option(parts.labs, stringResource(R.string.pdf_labs)) { parts = parts.copy(labs = it) }
                if (parts.labs) {
                    TextButton({ choose = !choose }) { Text(stringResource(R.string.pdf_choose_labs, keys.size, available.size)) }
                    if (choose) for (s in available) option(s.key in keys, displayName(s)) { keys = if (it) keys + s.key else keys - s.key }
                }
            }
        },
        confirmButton = { TextButton({
            val st = StoolStore(ctx)
            onCreate(DoctorPdf.Input(name, from, to, parts, data, keys, st.stools, st.symptoms, FlareStore(ctx).periods(),
                DayMarks.of(DayMark.LIST.entries(ctx), st.stools, st.symptoms, Fatigue.LIST.entries(ctx)),
                profile = if (notes.profile) profileLines(ctx) else emptyList(), questions = if (notes.questions) questionLines(ctx) else emptyList(),
                weightNotes = WeightNote.LIST.entries(ctx), exams = exams))
        }, enabled = !busy) { Text(stringResource(R.string.pdf_create_now)) } },
        dismissButton = { TextButton(onDismiss, enabled = !busy) { Text(stringResource(R.string.flare_cancel)) } })
}

private class DocPage(val file: File, val index: Int)

private fun share(ctx: Context, files: List<File>) {
    val uris = ArrayList(files.filter { it.isFile }.map { FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", it) })
    if (uris.isEmpty()) return
    val i = (if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris))
        .setType(files.map { DocumentFiles.mime(it.name) }.distinct().singleOrNull() ?: "*/*").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    i.clipData = ClipData.newRawUri(null, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(ClipData.Item(it)) } }
    // Stored reports need not come back in as new ones
    ctx.startActivity(Intent.createChooser(i, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(ctx, MainActivity::class.java))))
}

/** Shows the pages inside the app, so that no other app has to open the document. */
@Composable
internal fun DocViewer(d: DocEntry, onEdit: (() -> Unit)?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val category = stringResource(d.category.labelRes)
    PagesViewer(d.title.ifBlank { category }, DATE_LONG.format(d.date) + " · " + category + listOf(d.result.line(ctx), d.note).filter { it.isNotBlank() }.joinToString("") { "\n" + it },
        remember(d.files) { d.files.map { File(DocumentFiles.dir(ctx), it) } }, onBack) {
        if (onEdit != null) IconButton(onEdit) { Icon(Icons.Filled.Edit, stringResource(R.string.doc_edit)) }
    }
}

/** The PDF summary just made: share it or save it to a folder; the app keeps no copy. */
@Composable
private fun SummaryViewer(f: File, onBack: () -> Unit) {
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }
    val target = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) scope.launch {
            val said = try {
                withContext(Dispatchers.IO + NonCancellable) { (ctx.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("open")).use { o -> f.inputStream().use { it.copyTo(o) } } }
                ctx.getString(R.string.pdf_saved)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { ctx.getString(R.string.import_save_failed, e.message ?: e.javaClass.simpleName) }
            snack.showSnackbar(said)
        }
    }
    PagesViewer(stringResource(R.string.pdf_title), stringResource(R.string.pdf_not_kept), remember(f) { listOf(f) }, onBack, snack) {
        TextButton({ target.launch(f.name) }) { Text(stringResource(R.string.flare_save)) }
    }
}

@Composable
private fun PagesViewer(title: String, head: String, files: List<File>, onBack: () -> Unit, snack: SnackbarHostState? = null, actions: @Composable () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(onBack = onBack)
    val pages by produceState<List<DocPage>?>(null, files) {
        value = withContext(Dispatchers.IO) {
            files.flatMap { f ->
                if (f.extension != "pdf") listOf(DocPage(f, 0))
                else try { PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { r -> (0 until r.pageCount).map { DocPage(f, it) } } }
                    catch (e: Exception) { listOf(DocPage(f, 0)) }
            }
        }
    }
    Scaffold(snackbarHost = { if (snack != null) SnackbarHost(snack) }, topBar = { TopAppBar(title = { Text(title, maxLines = 1, modifier = Modifier.asHeading()) },
        navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } },
        actions = {
            IconButton({ share(ctx, files) }) { Icon(Icons.Filled.Share, stringResource(R.string.doc_share)) }
            actions()
        }) }) { pad ->
        var scale by remember { mutableStateOf(1f) }; var offset by remember { mutableStateOf(Offset.Zero) }
        val zoom = rememberTransformableState { z, pan, _ -> scale = (scale * z).coerceIn(1f, 5f); offset = if (scale == 1f) Offset.Zero else offset + pan }
        val l = pages
        if (l == null) Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { CircularProgressIndicator() }
        else LazyColumn(Modifier.fillMaxSize().padding(pad).clipToBounds().transformable(zoom, canPan = { scale > 1f })
            .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y),
            contentPadding = PaddingValues(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { Text(head, Modifier.padding(8.dp)) }
            items(l.size) { i -> PageImage(l[i]) }
        }
    }
}

@Composable
private fun PageImage(p: DocPage) {
    val img by produceState<Result<Bitmap>?>(null, p.file, p.index) { value = withContext(Dispatchers.IO) { runCatching { render(p) } } }
    val b = img?.getOrNull()
    when {
        img == null -> Box(Modifier.fillMaxWidth().padding(48.dp), Alignment.Center) { CircularProgressIndicator() }
        b == null -> Text(stringResource(R.string.doc_unreadable), Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error)
        else -> Image(b.asImageBitmap(), null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
    }
}

private fun render(p: DocPage): Bitmap {
    val width = 1600
    if (p.file.extension == "pdf") return PdfRenderer(ParcelFileDescriptor.open(p.file, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
        r.openPage(p.index).use { page ->
            val k = minOf(width.toDouble() / page.width.coerceAtLeast(1), 5000.0 / page.height.coerceAtLeast(1))
            Bitmap.createBitmap((page.width * k).toInt().coerceAtLeast(1), (page.height * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888).also {
                it.eraseColor(android.graphics.Color.WHITE); page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
    }
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(p.file.path, o)
    return ImageDecoder.decodeBitmap(ImageDecoder.createSource(p.file)) { d, _, _ -> d.setTargetSampleSize(maxOf(1, maxOf(o.outWidth, o.outHeight) / 2400)); d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }
}
