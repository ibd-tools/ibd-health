package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One save at a time for the whole app: saving continues after the screen was left. */
private val saving = java.util.concurrent.atomic.AtomicBoolean(false)

private enum class OnChange { KEEP, REPLACE, BOTH }

/** Why „Speichern“ is disabled, apart from the sync folder and unconfirmed rows. Pure. */
internal object ImportBlocks {
    enum class Kind { DATE, DATE_GUESSED, LAB, NAME, VALUE }

    /** 1-based numbers per reason: of the report for date and lab, of the row for name and value. */
    fun of(rows: List<BefundRow>): Map<Kind, List<Int>> {
        val out = LinkedHashMap<Kind, MutableList<Int>>()
        fun add(k: Kind, n: Int) { out.getOrPut(k) { ArrayList() } += n }
        ImportGroups.blocks(rows).forEachIndexed { b, range ->
            val part = rows.slice(range)
            if (part.any { !RowCheck.validDate(it.abnahme) }) add(Kind.DATE, b + 1)
            else if (part.any { it.datumGeraten }) add(Kind.DATE_GUESSED, b + 1)
            if (part.any { it.labor.isBlank() }) add(Kind.LAB, b + 1)
        }
        rows.forEachIndexed { i, r ->
            if (r.name.isBlank()) add(Kind.NAME, i + 1)
            if (r.wert.isBlank()) add(Kind.VALUE, i + 1)
        }
        return out
    }
}

private fun isoDate(d: String): String = d.split(".").let { "${it[2]}-${it[1]}-${it[0]}" }

private fun uniqueName(dir: DocumentFile, base: String, ext: String): String {
    var n = "$base.$ext"; var k = 2
    while (dir.findFile(n) != null) { n = "${base}_$k.$ext"; k++ }
    return n
}

/**
 * Import a report: pick/take a PDF or photo → on-device text recognition → review view (everything editable)
 * → confirm: writes befunde/befund_JJJJ-MM-TT.csv and scans/… into the sync folder.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ImportScreen(data: LabData, onRefresh: () -> Unit, onBack: () -> Unit, onSelfTest: () -> Unit = {}, given: List<Uri> = emptyList(), onGivenTaken: () -> Unit = {}) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("import", Context.MODE_PRIVATE) }
    var tree by remember { mutableStateOf(prefs.getString("tree", null)?.let { Uri.parse(it) }) }
    var busy by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var done by remember { mutableStateOf<String?>(null) }
    // Values that Health Connect rejected (e.g. ID collision: same parameter on the same day from another lab)
    var doneFailed by remember { mutableStateOf<List<String>>(emptyList()) }
    var sources by remember { mutableStateOf<List<ReadSource>>(emptyList()) }
    val rows = remember { mutableStateListOf<BefundRow>() }
    // Removed rows with their position, newest last, for „Rückgängig“
    val removed = remember { mutableStateListOf<Pair<Int, BefundRow>>() }
    // Parser texts follow the app language
    ctx.applicationContext.let { app -> ParserText.resolve = { res, args -> if (args.isEmpty()) app.getString(res) else app.getString(res, *args) } }
    val forceAnchorParser = remember(ctx) {
        ExperimentalFeaturePrefs(ctx).enabled(ExperimentalFeature.LEGACY_ANCHOR_PARSER)
    }
    val usePaddleOcr = remember(ctx) {
        !FlavorOcr.HAS_MLKIT || ExperimentalFeaturePrefs(ctx).enabled(ExperimentalFeature.EXPERIMENTAL_PADDLE_OCR)
    }
    val debugTools = remember(ctx) { ExperimentalFeaturePrefs(ctx).enabled(ExperimentalFeature.DEBUG_TOOLS) }
    val userParamStore = remember(ctx) { UserParamStore(ctx) }
    // mapping.csv/loinc.csv plus user-defined parameters from „Wert hinzufügen“
    var matcher by remember { mutableStateOf(MatcherFactory.create(ctx)) }
    var paramsChanged by remember { mutableStateOf(false) }
    var adding by rememberSaveable { mutableStateOf(false) }
    var newParamRow by remember { mutableStateOf<Int?>(null) }
    var newParamError by remember { mutableStateOf<UiText?>(null) }
    val labStore = remember { LabStore(ctx) }
    val seriesByName = remember(data) { data.series.associateBy { it.name } }
    val allZiele = remember(matcher, data) { ParamNames.sorted((matcher.zielNames + data.series.map { it.name }).distinct()) }
    var pickIndex by remember { mutableStateOf<Int?>(null) }
    /** Lab for pages on which none was detected (the last one used). */
    val defaultLab = remember { prefs.getString("lab", "") ?: "" }
    // An unfinished import survives leaving the screen and the end of the process
    var draftNote by remember { mutableStateOf<String?>(null) }
    var draftReady by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(Unit) {
        while (saving.get()) kotlinx.coroutines.delay(200)   // left while saving: the rows being saved must not come back
        withContext(Dispatchers.IO) { ImportDraft.load(ctx) }?.let { (d, src) ->
            if (rows.isEmpty() && busy == null) {
                rows += d.rows; sources = src
                draftNote = ctx.getString(R.string.import_draft_resumed, java.time.format.DateTimeFormatter.ofLocalizedDateTime(java.time.format.FormatStyle.SHORT).withLocale(dateLocale())
                    .format(java.time.Instant.ofEpochMilli(d.saved).atZone(java.time.ZoneId.systemDefault())))
            }
        }
        draftReady = true
        androidx.compose.runtime.snapshotFlow { rows.toList() to sources }.collectLatest { (r, s) ->
            kotlinx.coroutines.delay(400)
            withContext(Dispatchers.IO) { runCatching { ImportDraft.save(ctx, r, s) } }
        }
    }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { if (draftReady) runCatching { ImportDraft.save(ctx, rows.toList(), sources) } } }
    var camUri by rememberSaveable { mutableStateOf<Uri?>(null) }

    /** Read a page despite „kein Laborbefund“ (column model of the other pages of the same file, if any). */
    fun forcePage(si: Int, pi: Int) {
        val s = sources.getOrNull(si) ?: return
        val words = s.raw.map { rp -> EnglishLayout.clean(rp.words.map { OcrWord(it.text, it.left, it.top, it.right, it.bottom) }) }
        if (pi !in words.indices) return
        BefundParser.knownBirth = Profile.current(ctx)?.birth
        val parsed = BefundParser.parseDocument(words, 1, setOf(pi))
        val association = if (forceAnchorParser) {
            BefundParser.withAnchor(parsed, words, AnchorParser(matcher), 1, setOf(pi))
        } else {
            ExperimentalRowAssociation.withLinePrimary(parsed, words, AnchorParser(matcher), 1, setOf(pi))
        }
        val check = if (forceAnchorParser) null else runCatching { RowRepair.apply(PortalParser.apply(BefundParser.withAnchor(parsed, words, AnchorParser(matcher), 1, setOf(pi)), words, s.raw), matcher) }.getOrNull()
        val np = BefundOcr.finish(PortalParser.apply(association, words, s.raw), check, s.raw, s.digital, matcher)[pi]
        sources = sources.toMutableList().also { l -> l[si] = s.copy(pages = s.pages.toMutableList().also { it[pi] = np }) }
        val pagesNow = sources[si].pages
        rows += ImportGroups.withDerived(ImportGroups.assignSource(si, pagesNow, defaultLab, only = pi)) { ElphDerive.derive(it, matcher) }
        problem = np.warnings.takeIf { it.isNotEmpty() }?.joinToString(" ")
    }

    fun process(uris: List<Uri>, append: Boolean = false) {
        if (busy != null || saving.get()) return
        busy = ctx.getString(R.string.import_starting)
        scope.launch {
            problem = null; done = null; doneFailed = emptyList(); busy = ctx.getString(R.string.import_starting)
            try {
                BefundParser.knownBirth = withContext(Dispatchers.IO) { Profile.current(ctx)?.birth }
                val res = BefundOcr.read(
                    ctx,
                    uris,
                    forceAnchorParser = forceAnchorParser,
                    usePaddle = usePaddleOcr,
                ) { busy = it }
                // own date/lab per page; absolute electrophoresis fractions per report (marked as „berechnet“)
                val read = ImportGroups.assign(res.map { it.pages }, defaultLab) { ElphDerive.derive(it, matcher) }
                val before = if (append) sources else emptyList()
                // Nothing found: rows already checked stay untouched
                if (read.isNotEmpty() || rows.isEmpty()) {
                    val adopted = withContext(Dispatchers.IO) { ImportDraft.adopt(ctx, res, keep = before) }
                    if (!append) { rows.clear(); removed.clear(); draftNote = null }
                    sources = before + adopted
                    rows += read.map { if (it.quelle >= 0) it.copy(quelle = it.quelle + before.size) else it }
                }
                // the UI lists pages without result structure individually with „Trotzdem lesen“; don't repeat their warnings as errors
                val warn = res.flatMap { it.pages.filter { p -> p.kind == PageKind.BEFUND }.flatMap { p -> p.warnings } }
                val skippedPages = res.sumOf { it.pages.count { p -> p.kind == PageKind.KEIN_BEFUND } }
                if (read.isEmpty()) problem = (if (skippedPages > 0) ctx.getString(R.string.import_no_report_detected) else ctx.getString(R.string.import_no_rows_detected)) + (if (warn.isNotEmpty()) " " + warn.joinToString(" ") else "")
                else if (warn.isNotEmpty()) problem = warn.joinToString(" ")
            } catch (e: Exception) {
                problem = ctx.getString(R.string.import_read_failed, "${e.message}")
            } finally { busy = null }
        }
    }

    // A second file while rows are still being checked: ask instead of dropping them
    var askAppend by remember { mutableStateOf<List<Uri>>(emptyList()) }
    // Files shared by another app: only once an unfinished import is back, so that its rows are not replaced
    androidx.compose.runtime.LaunchedEffect(given, draftReady) {
        if (given.isNotEmpty() && draftReady) { onGivenTaken(); if (rows.isEmpty()) process(given) else askAppend = given }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) { if (rows.isEmpty()) process(uris) else askAppend = uris }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val u = camUri
        if (ok && u != null) { if (rows.isEmpty()) process(listOf(u)) else askAppend = listOf(u) }
    }
    fun simpleCamera() {
        val dir = File(ctx.cacheDir, "fotos").apply { mkdirs() }
        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", File(dir, "befund_${System.currentTimeMillis()}.jpg"))
        camUri = u
        camera.launch(u)
    }
    var scanning by remember { mutableStateOf(false) }
    var reporting by remember { mutableStateOf(false) }
    fun scan() { scanning = true }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            CsvMirror.setTree(ctx, uri)
            tree = uri
        }
    }

    val writer = remember { HealthWriter(ctx) }
    var writeHc by remember { mutableStateOf(prefs.getBoolean("write_hc", true)) }

    /** Rows → FHIR Observation; rows that can't be written, with reason. */
    fun buildResources(part: List<BefundRow>, date: String, lab: String, idRows: MutableMap<String, BefundRow>? = null): Pair<List<String>, List<String>> {
        val ok = LinkedHashMap<String, String>(); val skipped = ArrayList<String>()
        val iso = isoDate(date)
        for (r in part) {
            val m = matcher.match(r.name, r.einheit, r.referenz, r.wert, r.labor)
            val target = RowCheck.target(r, matcher, r.labor, m); val ziel = target.ziel
            if (target.reason == RowCheck.Lock.UNIT) { skipped += ctx.getString(R.string.import_skip_unit, r.name, r.einheit.ifBlank { "–" }); continue }
            if (target.reason == RowCheck.Lock.SPECIMEN) { skipped += ctx.getString(R.string.import_skip_specimen, r.name, r.material); continue }
            if (ziel.isEmpty()) { skipped += "${r.name}: ${if (r.manuell) ctx.getString(R.string.import_skip_manual_no_param) else if (m.status == MatchStatus.NEU) ctx.getString(R.string.import_skip_new_param) else ctx.getString(R.string.import_skip_no_value)}"; continue }
            val entry = target.entry
            val info = matcher.info(ziel)
            if (r.berechnet.isNotEmpty()) { skipped += ctx.getString(R.string.import_skip_derived, r.name); continue }
            if (entry == null || info == null || !info.export) { skipped += ctx.getString(R.string.import_skip_not_exported, r.name); continue }
            val categories = (seriesByName[ziel]?.categories.orEmpty() + info.categories).distinct()
            val obs = FhirBuild.observation(r, iso, entry, info, categories, lab)
            if (obs == null) { skipped += ctx.getString(R.string.import_skip_unreadable, r.name); continue }
            val id = obs.getString("id")
            if (id in ok) { skipped += ctx.getString(R.string.import_skip_duplicate, r.name, id); continue }
            ok[id] = obs.toString(); idRows?.put(id, r)
        }
        return ok.values.toList() to skipped
    }

    fun doSave(toHc: Boolean, onChange: OnChange = OnChange.KEEP) {
        val t = tree ?: return
        if (!saving.compareAndSet(false, true)) return
        scope.launch { withContext(kotlinx.coroutines.NonCancellable) {   // leaving the screen must not stop halfway
            busy = ctx.getString(R.string.import_saving); problem = null; removed.clear()
            val lines = ArrayList<String>()
            try {
                val groups = ImportGroups.groups(rows.toList())
                prefs.edit().putString("lab", groups.last().first.first).putBoolean("write_hc", writeHc).apply()
                var scansComplete = true
                var hcOk = 0; val hcFailed = ArrayList<String>(); val hcSkipped = ArrayList<String>()
                for ((key, part) in groups) {
                    val (lab, date) = key
                    var logCsv = ""; val logScans = ArrayList<String>()
                    // The identical report is already stored with its files (e.g. the app ended while saving): only Health Connect is brought up to date
                    val stored = withContext(Dispatchers.IO) {
                        val csv = LocalLabDatabase(ctx).use { it.storedCsv(lab, date, part) }.orEmpty()
                        csv.takeIf { it.isNotEmpty() && DocumentFile.fromTreeUri(ctx, t)?.findFile("befunde")?.findFile(it) != null }
                    }
                    if (stored != null) logCsv = stored
                    val msg = if (stored != null) ctx.getString(R.string.import_already_stored, lab, date, stored) else withContext(Dispatchers.IO) {
                        val root = DocumentFile.fromTreeUri(ctx, t) ?: error(ctx.getString(R.string.import_folder_unreadable))
                        val iso = isoDate(date)
                        val dirB = root.findFile("befunde") ?: root.createDirectory("befunde") ?: error(ctx.getString(R.string.import_befunde_dir_failed))
                        val csvName = uniqueName(dirB, "befund_$iso", "csv")
                        check(RowCheck.validDate(date)) { date }
                        val f = dirB.createFile("application/octet-stream", csvName) ?: error(ctx.getString(R.string.import_csv_create_failed))
                        logCsv = f.name ?: csvName
                        ctx.contentResolver.openOutputStream(f.uri)?.use {
                            it.write(BefundParser.toCsv(date, part, lab).toByteArray())
                        } ?: error(ctx.getString(R.string.import_csv_open_failed))
                        val localDatabase = LocalLabDatabase(ctx)
                        val localDbResult = try {
                            localDatabase.saveReviewedImport(lab, date, csvName, part, matcher, seriesByName)
                        } finally {
                            localDatabase.close()
                        }
                        val dbMessage = when (localDbResult) {
                            is LocalLabDatabase.SaveResult.Stored ->
                                ctx.resources.getQuantityString(R.plurals.import_db_stored, localDbResult.rowCount, localDbResult.rowCount) +
                                    if (localDbResult.retainedEarlierReport) " " + ctx.getString(R.string.import_db_earlier_kept) else ""
                            is LocalLabDatabase.SaveResult.AlreadyStored ->
                                ctx.resources.getQuantityString(R.plurals.import_db_already_stored, localDbResult.rowCount, localDbResult.rowCount)
                        }
                        val phoneExport = try {
                            ctx.getString(R.string.import_laptop_sync, LocalLabReportExport.DIRECTORY, LocalLabReportExport.write(ctx, t, lab, date, part))
                        } catch (e: java.io.IOException) {
                            ctx.getString(R.string.import_laptop_sync_failed, "${e.message}")
                        }
                        // Scans are named like their CSV: befund_<Datum>[_k]_s<n>.<ext>; per report, the files its rows come from
                        val tag = csvName.removeSuffix(".csv")
                        // CSV and database are written by now: a scan that cannot be copied is reported, it does not abort the import
                        val dirS = root.findFile("scans") ?: root.createDirectory("scans")
                        var n = 0; val scanErrors = ArrayList<String>()
                        if (dirS == null) scanErrors += ctx.getString(R.string.import_scans_dir_failed)
                        val used = part.map { it.quelle }.filter { it >= 0 }.toSet().ifEmpty { sources.indices.toSet() }
                        for ((i, s) in sources.withIndex()) {
                            if (i !in used || dirS == null) continue
                            val ext = when { s.mime == "application/pdf" -> "pdf"; s.mime.contains("png") -> "png"; else -> "jpg" }
                            val sn = uniqueName(dirS, "${tag}_s${i + 1}", ext)
                            var sf: DocumentFile? = null
                            try {
                                sf = dirS.createFile(if (ext == "pdf") "application/pdf" else if (ext == "png") "image/png" else "image/jpeg", sn)
                                val copied = sf?.let { target -> ctx.contentResolver.openInputStream(s.uri)?.use { inp ->
                                    ctx.contentResolver.openOutputStream(target.uri)?.use { out -> inp.copyTo(out) }
                                } }
                                checkNotNull(copied) { sn }
                                logScans += sf?.name ?: sn; n++
                            } catch (e: Exception) { runCatching { sf?.delete() }; scanErrors += e.message ?: sn }
                        }
                        if (scanErrors.isNotEmpty()) scansComplete = false
                        ctx.getString(R.string.import_saved_report, lab, date, "${f.name}", ctx.resources.getQuantityString(R.plurals.import_row_count, part.size, part.size), ctx.resources.getQuantityString(R.plurals.import_scan_count, n, n)) + "\n$dbMessage\n$phoneExport" +
                            if (scanErrors.isEmpty()) "" else "\n" + ctx.getString(R.string.import_scan_failed, scanErrors.joinToString("; "))
                    }
                    lines += msg
                    if (toHc) {
                        val idRows = HashMap<String, BefundRow>()
                        val (built, skipped) = buildResources(part, date, lab, idRows)
                        var jsons = built; var overwrite = emptySet<String>()
                        val r = try {
                            if (onChange != OnChange.KEEP) {
                                val own = writer.readOwnObservations(); val changed = FhirBuild.changes(built, own).map { it.id }.toSet()
                                if (onChange == OnChange.REPLACE) overwrite = changed
                                else {
                                    val taken = own.map { org.json.JSONObject(it).optString("id") }.toSet()
                                    jsons = built.map { j -> val id = org.json.JSONObject(j).optString("id")
                                        if (id !in changed) j else FhirBuild.withFreeId(j, taken).also { n -> idRows.remove(id)?.let { row -> idRows[org.json.JSONObject(n).optString("id")] = row } } }
                                }
                            }
                            writer.upsertWithIds(jsons, overwrite)
                        } catch (e: Exception) {
                            // Already saved as CSV: list every value as not written instead of aborting without a log entry
                            HealthWriter.UpsertResult(0, idRows.keys.map { "$it: ${e.message ?: e.javaClass.simpleName}" }, emptyList())
                        }
                        val (ok, failed) = r.written to r.failed
                        hcOk += ok; hcSkipped += skipped
                        hcFailed += failed.map { f -> idRows[f.substringBefore(":").trim()]?.let { row -> "${ParamNames.label(row.ziel.ifBlank { row.name })} ${row.wert} ($lab · $date): ${f.substringAfter(":").trim()}" } ?: f }
                        // Log only what is really in Health Connect; rejected values don't count as imported
                        val failedIds = failed.map { it.substringBefore(":").trim() }.toSet()
                        val logged = if (failedIds.isEmpty()) part else part.filter { row -> idRows.none { (id, rr) -> rr === row && id in failedIds } }
                        ImportLog.recordBatch(ctx, if (failedIds.isEmpty()) "import" else "import-unvollständig", lab, date, logCsv.ifEmpty { null }, logScans, r.refs,
                            ImportLogCore.itemsFromRows(logged), LocalLabImportIdentity.fingerprint(lab, date, part))
                    } else {
                        ImportLog.recordBatch(ctx, "import", lab, date, logCsv.ifEmpty { null }, logScans, emptyList(), ImportLogCore.itemsFromRows(part), LocalLabImportIdentity.fingerprint(lab, date, part))
                    }
                    rows.removeAll(part)   // saved: if a later report fails, trying again must not save this one twice
                    // Written here and not only by the observer below, which no longer runs once the screen was left
                    withContext(Dispatchers.IO) { runCatching { ImportDraft.save(ctx, rows.toList(), sources) } }
                }
                var text = ctx.getString(R.string.import_saved_header) + "\n" + lines.joinToString("\n")
                if (paramsChanged) {
                    text += try { withContext(Dispatchers.IO) { writeNewParamCsv(ctx, t, UserParamStore(ctx).all()) }; paramsChanged = false; "\n" + ctx.getString(R.string.import_new_params_written) }
                    catch (e: Exception) { "\n" + ctx.getString(R.string.import_new_params_failed, "${e.message}") }
                }
                if (toHc) {
                    text += "\n" + ctx.resources.getQuantityString(R.plurals.import_hc_written, hcOk, hcOk) + (if (hcFailed.isNotEmpty()) ", " + ctx.resources.getQuantityString(R.plurals.import_hc_rejected, hcFailed.size, hcFailed.size) else "") + "."
                    if (hcSkipped.isNotEmpty()) text += "\n" + ctx.getString(R.string.import_hc_not_written, hcSkipped.size) + " " + hcSkipped.take(8).joinToString("; ") + (if (hcSkipped.size > 8) " …" else "")
                    if (hcOk > 0) onRefresh()
                }
                done = text; doneFailed = hcFailed.toList()
                if (scansComplete) { CaptureCache.delete(ctx, sources.map { it.uri }); ImportDraft.clear(ctx) }
                draftNote = null
                rows.clear(); sources = emptyList()
            } catch (e: Exception) {
                problem = ctx.getString(R.string.import_save_failed, "${e.message}")
                if (lines.isNotEmpty()) done = ctx.getString(R.string.import_saved_header) + "\n" + lines.joinToString("\n")
            } finally { busy = null; saving.set(false) }
        } }
    }

    /** Asks first if Health Connect already holds other values for the same tests and days. */
    var changes by remember { mutableStateOf<List<FhirBuild.Change>>(emptyList()) }
    fun checkAndSave() {
        if (busy != null) return
        busy = ctx.getString(R.string.import_saving)
        scope.launch {
            val found = try {
                val jsons = ImportGroups.groups(rows.toList()).flatMap { (k, part) -> buildResources(part, k.second, k.first).first }
                withContext(Dispatchers.IO) { FhirBuild.changes(jsons, writer.readOwnObservations()) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { problem = ctx.getString(R.string.import_save_failed, "${e.message}"); busy = null; return@launch }
            busy = null
            if (found.isEmpty()) doSave(true) else changes = found
        }
    }

    val hcPermission = rememberLauncherForActivityResult(
        androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        if (HealthWriter.WRITE in granted) checkAndSave()
        else { problem = ctx.getString(R.string.import_hc_permission_missing); }
    }

    fun save() {
        if (busy != null || saving.get()) return
        if (!writeHc) { doSave(false); return }
        scope.launch {
            if (!writer.available()) { problem = ctx.getString(R.string.import_hc_unavailable); return@launch }
            if (writer.hasPermission()) checkAndSave() else hcPermission.launch(setOf(HealthWriter.WRITE))
        }
    }

    // Rows with a proposal or an open question that the user has not yet confirmed; saving is blocked while > 0.
    val byLabName = remember(matcher) { matcher.mapping.groupBy { ParamMatcher.normName(it.labName) } }
    val suggestions = remember(matcher) { HashMap<String, String?>() }
    fun checkRow(r: BefundRow, m: MatchResult) = RowCheck.check(r, matcher, m) { n -> suggestions.getOrPut(n) { RowRepair.suggestName(n, byLabName) } }
    val openUneinig = rows.count { r -> !r.uneinigOk && checkRow(r, matcher.match(r.name, r.einheit, r.referenz, r.wert, r.labor)).locks.isNotEmpty() }
    /** Edits one row by hand: a derived flag follows the value, an earlier confirmation no longer applies. */
    fun edit(i: Int, n: BefundRow) {
        rows[i] = RowCheck.reflag(n).copy(uneinigOk = false)
        RowCheck.rederive(rows, i) { ElphDerive.derive(it, matcher) }
    }
    var askDiscard by remember { mutableStateOf(false) }
    if (askDiscard) androidx.compose.material3.AlertDialog(
        onDismissRequest = { askDiscard = false },
        title = { Text(stringResource(R.string.import_discard_title)) },
        text = { Text(pluralStringResource(R.plurals.import_discard_text, rows.size, rows.size)) },
        confirmButton = { TextButton({ askDiscard = false; rows.clear(); removed.clear(); sources = emptyList(); draftNote = null; ImportDraft.clear(ctx) }) { Text(stringResource(R.string.import_draft_discard), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton({ askDiscard = false }) { Text(stringResource(R.string.import_cancel)) } },
    )
    if (changes.isNotEmpty()) androidx.compose.material3.AlertDialog(
        onDismissRequest = { changes = emptyList() },
        title = { Text(stringResource(R.string.import_changes_title)) },
        text = { LazyColumn(Modifier.height(280.dp)) {
            item { Text(stringResource(R.string.import_changes_text)) }
            itemsIndexed(changes) { _, c -> Text(stringResource(R.string.import_changes_line, c.old, c.new), Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodySmall) }
        } },
        confirmButton = { Column {
            TextButton({ changes = emptyList(); doSave(true, OnChange.BOTH) }) { Text(stringResource(R.string.import_changes_both)) }
            TextButton({ changes = emptyList(); doSave(true, OnChange.REPLACE) }) { Text(stringResource(R.string.import_changes_replace)) }
            TextButton({ changes = emptyList(); doSave(true, OnChange.KEEP) }) { Text(stringResource(R.string.import_changes_keep)) }
        } },
        dismissButton = { TextButton({ changes = emptyList() }) { Text(stringResource(R.string.import_cancel)) } },
    )
    if (askAppend.isNotEmpty()) androidx.compose.material3.AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.import_append_title)) },
        text = { Text(stringResource(R.string.import_append_text)) },
        confirmButton = { TextButton({ val u = askAppend; askAppend = emptyList(); process(u, append = true) }) { Text(stringResource(R.string.import_append_yes)) } },
        dismissButton = { Row {
            TextButton({ val u = askAppend; askAppend = emptyList(); process(u) }) { Text(stringResource(R.string.import_append_replace), color = MaterialTheme.colorScheme.error) }
            TextButton({ CaptureCache.delete(ctx, askAppend); askAppend = emptyList() }) { Text(stringResource(R.string.import_cancel)) }
        } },
    )
    val openAmbiguous = rows.count { r ->
        r.ziel.isEmpty() && (r.manuell || matcher.match(r.name, r.einheit, r.referenz, r.wert, r.labor).status in setOf(MatchStatus.MEHRDEUTIG, MatchStatus.UNSICHER))
    }
    pickIndex?.let { idx ->
        PickDialog(allZiele, onPick = { z -> rows.getOrNull(idx)?.let { rows[idx] = it.copy(ziel = z) }; pickIndex = null }, onDismiss = { pickIndex = null })
    }

    if (adding) {
        // dialog shared with the list's „Wert hinzufügen“; date/lab prefilled from the last report, the row goes into its block
        val last = rows.lastOrNull()
        AddValueDialog(
            series = null, parameterNames = ParamNames.sorted((matcher.zielNames + data.series.map { it.name }).distinct()),
            labs = labStore.allNames(data.series.flatMap { s -> s.points.mapNotNull { it.lab } }),
            matcher = matcher, categories = data.series.flatMap { it.categories }.distinct(), allSeries = data.series,
            onSubmit = { v -> rows += v.row.copy(abnahme = v.dateDdMmYyyy, labor = v.lab, quelle = -1); adding = false },
            onDismiss = { adding = false },
            initialDate = last?.abnahme?.takeIf { RowCheck.validDate(it) }, initialLab = last?.labor ?: defaultLab,
            onParamsChanged = { paramsChanged = true; matcher = MatcherFactory.create(ctx) },
        )
    }

    newParamRow?.let { index ->
        val source = rows.getOrNull(index)
        if (source == null) {
            newParamRow = null
        } else {
            NewParamDialog(
                existingNames = (matcher.zielNames + data.series.map { it.name }).distinct(),
                categories = data.series.flatMap { it.categories }.distinct(),
                series = data.series,
                initialName = source.name,
                initialUnit = source.einheit,
                initialRef = "",
                error = newParamError,
                onCreate = { parameter ->
                    val learned = parameter.copy(
                        sources = listOf(UserParamSource(source.labor, source.name, source.einheit, source.referenz)),
                    )
                    val error = userParamStore.add(learned, matcher.zielNames + data.series.map { it.name })
                    if (error != null) {
                        newParamError = error
                    } else {
                        paramsChanged = true
                        matcher = MatcherFactory.create(ctx, extra = userParamStore.all())
                        rows[index] = source.copy(ziel = parameter.name)
                        newParamRow = null
                        newParamError = null
                    }
                },
                onDismiss = {
                    newParamRow = null
                    newParamError = null
                },
            )
        }
    }

    if (reporting) { LayoutExportScreen(sources) { reporting = false }; return }
    if (scanning) {
        ScannerScreen(onDone = { uris -> scanning = false; if (uris.isNotEmpty()) { if (rows.isEmpty()) process(uris) else askAppend = uris } }, onCancel = { scanning = false })
        return
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.import_title), modifier = Modifier.asHeading()) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.import_back)) } })
    }, bottomBar = {
        if (busy != null || problem != null || removed.isNotEmpty()) Surface(tonalElevation = 3.dp) {
            Column(Modifier.fillMaxWidth().navigationBarsPadding().heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                busy?.let {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.width(24.dp).height(24.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(12.dp)); Text(it)
                    }
                }
                problem?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.error) }
                removed.lastOrNull()?.let { (at, row) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.import_row_removed, row.name.ifBlank { "–" }), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ removed.removeAt(removed.lastIndex); rows.add(at.coerceAtMost(rows.size), row) }, enabled = busy == null) { Text(stringResource(R.string.import_undo)) }
                    }
                }
            }
        }
    }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (openUneinig > 0) {
                        Text(
                            pluralStringResource(R.plurals.import_check_hint, openUneinig, openUneinig),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    if (forceAnchorParser) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
                        ) {
                            Text(
                                stringResource(R.string.import_anchor_parser_note),
                                modifier = Modifier.padding(12.dp),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ pick.launch(arrayOf("application/pdf", "image/*")) }, enabled = busy == null) { Text(stringResource(R.string.import_pick_file)) }
                        OutlinedButton(::scan, enabled = busy == null) { Text(stringResource(R.string.import_scan_camera)) }
                    }
                    TextButton(::simpleCamera, enabled = busy == null) { Text(stringResource(R.string.import_simple_photo)) }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val treeName = remember(tree) { tree?.let { DocumentFile.fromTreeUri(ctx, it)?.name ?: it.lastPathSegment } }
                        Text(if (tree == null) stringResource(R.string.import_sync_folder_none) else stringResource(R.string.import_sync_folder, "$treeName"),
                            Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton({ treePicker.launch(null) }) { Text(if (tree == null) stringResource(R.string.import_choose_folder) else stringResource(R.string.import_change_folder)) }
                    }
                    if (busy == null && sources.any { s -> s.raw.any { it.words.isNotEmpty() } }) TextButton({ reporting = true }) { Text(stringResource(R.string.layout_open)) }
                    if (debugTools && rows.isEmpty() && busy == null) TextButton(onSelfTest) { Text(stringResource(R.string.import_ocr_selftest)) }
                    if (data.series.isEmpty() && rows.isNotEmpty()) {
                        Text(
                            stringResource(R.string.import_first_import_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    draftNote?.let { Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(it, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton({ askDiscard = true }, enabled = busy == null) { Text(stringResource(R.string.import_draft_discard)) }
                    } }
                    for ((si, s) in sources.withIndex()) for ((pi, p) in s.pages.withIndex()) if (p.kind == PageKind.KEIN_BEFUND) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(R.string.import_page_skipped, si + 1, pi + 1),
                                    style = MaterialTheme.typography.bodyMedium)
                                OutlinedButton({ forcePage(si, pi) }, enabled = busy == null) { Text(stringResource(R.string.import_read_anyway)) }
                            }
                        }
                    }
                    for ((si, s) in sources.withIndex()) if (s.skippedPages.isNotEmpty())
                        Text(stringResource(R.string.import_draft_skipped, si + 1, s.skippedPages.joinToString(", ")), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                    done?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    if (doneFailed.isNotEmpty()) Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(pluralStringResource(R.plurals.import_hc_failed_title, doneFailed.size, doneFailed.size), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                            Text(stringResource(R.string.import_hc_failed_explanation),
                                style = MaterialTheme.typography.bodySmall)
                            doneFailed.forEach { Text("• $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    if (rows.isEmpty() && done == null && busy == null) {
                        Text(stringResource(R.string.import_intro),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (rows.isNotEmpty()) {
                itemsIndexed(rows, key = { i, _ -> i }) { i, r ->
                    // Header per report: lab · sampling date; applies to all following rows with the same lab and date
                    if (i == 0 || ImportGroups.key(rows[i - 1]) != ImportGroups.key(r)) {
                        val end = (i until rows.size).takeWhile { ImportGroups.key(rows[it]) == ImportGroups.key(r) }.last()
                        fun setAll(f: (BefundRow) -> BefundRow) { for (j in i..end) rows[j] = f(rows[j]) }
                        Column(Modifier.fillMaxWidth().padding(top = if (i == 0) 0.dp else 14.dp, bottom = 6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.import_report_header, ImportGroups.blocks(rows).indexOfFirst { i in it } + 1, r.labor, r.abnahme.ifEmpty { stringResource(R.string.import_date_missing) }),
                                style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(r.labor, { v -> setAll { it.copy(labor = v) } }, label = { Text(stringResource(R.string.import_lab)) }, singleLine = true,
                                    isError = r.labor.isBlank(), modifier = Modifier.weight(1f))
                                OutlinedTextField(r.abnahme, { v -> setAll { it.copy(abnahme = v, datumGeraten = false) } }, label = { Text(stringResource(R.string.import_sample_date)) }, singleLine = true,
                                    isError = !RowCheck.validDate(r.abnahme) || r.datumGeraten, modifier = Modifier.width(150.dp))
                            }
                            if (!RowCheck.validDate(r.abnahme)) Text(stringResource(R.string.import_date_format), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            if (r.datumGeraten) Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.import_date_guessed), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                TextButton({ setAll { it.copy(datumGeraten = false) } }) { Text(stringResource(R.string.import_date_ok)) }
                            }
                            if (r.kopfGeerbt) Text(stringResource(R.string.import_header_inherited),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                        }
                    }
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                OutlinedTextField(r.name, { edit(i, r.copy(name = it)) }, label = { Text(stringResource(R.string.import_parameter)) },
                                    isError = r.name.isBlank(), modifier = Modifier.weight(1f))
                                IconButton({ removed += i to rows.removeAt(i) }, enabled = busy == null) { Icon(Icons.Filled.Close, stringResource(R.string.import_delete_row)) }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(r.wert, { edit(i, r.copy(wert = it, gelesen = "")) }, label = { Text(stringResource(R.string.import_value)) },
                                    singleLine = true, isError = r.wert.isBlank(), modifier = Modifier.weight(1f))
                                OutlinedTextField(r.flag, { rows[i] = r.copy(flag = it.take(1), flagAbgeleitet = false) }, label = { Text("+/−") },
                                    singleLine = true, modifier = Modifier.width(72.dp))
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedTextField(r.referenz, { edit(i, r.copy(referenz = it)) }, label = { Text(stringResource(R.string.import_reference)) },
                                    singleLine = true, modifier = Modifier.weight(1f))
                                OutlinedTextField(r.einheit, { edit(i, r.copy(einheit = it)) }, label = { Text(stringResource(R.string.import_unit)) },
                                    singleLine = true, modifier = Modifier.width(110.dp))
                            }
                            if (r.gelesen.isNotEmpty()) {
                                Text(stringResource(R.string.import_ocr_changed, r.gelesen, r.wert),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                            if (r.berechnet.isNotEmpty()) {
                                Text(stringResource(R.string.import_derived_check, r.berechnet),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                            val m = remember(matcher, r.name, r.einheit, r.referenz, r.wert, r.labor) {
                                matcher.match(r.name, r.einheit, r.referenz, r.wert, r.labor)
                            }
                            val ck = remember(matcher, r) { checkRow(r, m) }
                            if (ck.locks.isNotEmpty()) {
                                val col = if (r.uneinigOk) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error
                                val p = ck.proposal
                                for (l in ck.locks) Text(when (l) {
                                    RowCheck.Lock.DISPUTED -> stringResource(R.string.import_disputed_check, r.uneinig)
                                    RowCheck.Lock.MISREAD -> stringResource(R.string.import_lock_misread, r.wert, p?.wert.orEmpty())
                                    RowCheck.Lock.DECIMAL -> stringResource(R.string.import_lock_decimal, r.wert, p?.wert.orEmpty())
                                    RowCheck.Lock.THOUSANDS -> stringResource(R.string.import_lock_thousands, p?.wert.orEmpty(), p?.referenz?.ifBlank { "–" } ?: "–")
                                    RowCheck.Lock.SPACING -> stringResource(R.string.import_lock_spacing, r.gelesen, r.wert)
                                    RowCheck.Lock.COMPARATOR -> stringResource(R.string.import_lock_comparator, p?.wert.orEmpty())
                                    RowCheck.Lock.NAME -> stringResource(R.string.import_lock_name, r.name, p?.name.orEmpty())
                                    RowCheck.Lock.UNIT -> stringResource(R.string.import_lock_unit, r.einheit.ifBlank { "–" }, ParamNames.label(r.ziel.ifEmpty { m.best?.ziel.orEmpty() }))
                                    RowCheck.Lock.SPECIMEN -> stringResource(R.string.import_lock_specimen, r.material, ParamNames.label(m.best?.ziel.orEmpty()))
                                    RowCheck.Lock.REFERENCE -> stringResource(R.string.import_lock_reference, ParamNames.label(m.best?.ziel.orEmpty()))
                                    RowCheck.Lock.FLAG -> stringResource(R.string.import_lock_flag, r.flag)
                                }, style = MaterialTheme.typography.bodySmall, color = col)
                                if (!r.uneinigOk && p != null) OutlinedButton({
                                    val n = if (p.name != r.name && p.wert == r.wert) RowRepair.apply(listOf(BefundPage("", listOf(p), emptyList())), matcher)[0].rows[0] else p
                                    edit(i, n)
                                }) { Text(if (RowCheck.Lock.NAME in ck.locks) stringResource(R.string.import_accept_name, p.name) else stringResource(R.string.import_accept_value, p.wert)) }
                                if (!r.uneinigOk && ck.units.isNotEmpty()) androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    ck.units.forEach { u -> OutlinedButton({ edit(i, r.copy(einheit = u)) }) { Text(u) } }
                                }
                                if (RowCheck.Lock.MISREAD !in ck.locks) CheckRow(r.uneinigOk, stringResource(if (RowCheck.Lock.UNIT in ck.locks || RowCheck.Lock.SPECIMEN in ck.locks) R.string.import_row_csv_only else R.string.import_row_confirmed)) { rows[i] = r.copy(uneinigOk = it) }
                            }
                            if (r.korrigiert.isNotEmpty()) {
                                Text(stringResource(R.string.import_auto_corrected, r.korrigiert),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                            }
                            MatchInfo(m, r, matcher, seriesByName,
                                onChoose = { z -> rows[i] = r.copy(ziel = z) },
                                onOther = { pickIndex = i },
                                onNew = { newParamRow = i; newParamError = null },
                            )
                            (if (r.berechnet.isEmpty() && RowCheck.Lock.FLAG !in ck.locks) BefundParser.flagWarning(r) else null)?.let {
                                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton({ adding = true }) { Text(stringResource(R.string.import_add_value)) }
                        CheckRow(writeHc, stringResource(R.string.import_write_hc)) { writeHc = it }
                        val blocks = ImportBlocks.of(rows)
                        Button(::save, enabled = busy == null && tree != null && blocks.isEmpty() && openAmbiguous == 0 && openUneinig == 0,
                            modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_save)) }
                        if (tree == null) Text(stringResource(R.string.import_need_sync_folder), style = MaterialTheme.typography.bodySmall)
                        for ((kind, numbers) in blocks) {
                            val perReport = kind != ImportBlocks.Kind.NAME && kind != ImportBlocks.Kind.VALUE
                            val where = numbers.take(5).map { n ->
                                val name = if (perReport) "" else rows.getOrNull(n - 1)?.name.orEmpty()
                                if (perReport) stringResource(R.string.import_block_report, n)
                                else if (name.isBlank()) stringResource(R.string.import_block_row, n) else stringResource(R.string.import_block_row_named, n, name)
                            }.joinToString(", ") + if (numbers.size > 5) " …" else ""
                            Text(stringResource(when (kind) {
                                ImportBlocks.Kind.DATE -> R.string.import_block_date
                                ImportBlocks.Kind.DATE_GUESSED -> R.string.import_block_date_guessed
                                ImportBlocks.Kind.LAB -> R.string.import_block_lab
                                ImportBlocks.Kind.NAME -> R.string.import_block_name
                                ImportBlocks.Kind.VALUE -> R.string.import_block_value
                            }, where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                        if (openAmbiguous > 0) Text(pluralStringResource(R.plurals.import_ambiguous_rows, openAmbiguous, openAmbiguous),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        if (openUneinig > 0) Text(pluralStringResource(R.plurals.import_unconfirmed_rows, openUneinig, openUneinig),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

/** Shows per row: known parameter (with LOINC and history), new, ambiguous (selection) or a mere note. */
@Composable
private fun MatchInfo(
    m: MatchResult, r: BefundRow, matcher: ParamMatcher, series: Map<String, LabSeries>,
    onChoose: (String) -> Unit, onOther: () -> Unit, onNew: () -> Unit,
) {
    @Composable
    fun describe(ziel: String): String {
        val s = series[ziel]
        val l = matcher.loinc(ziel)
        val same = matcher.sameLoinc(ziel)
        return buildString {
            append(stringResource(R.string.import_desc_loinc, ParamNames.label(ziel), l ?: stringResource(R.string.import_none)))
            if (s != null) append(" · ").append(pluralStringResource(R.plurals.import_desc_values, s.points.size, s.points.size, s.latest.date.format(DATE_SHORT))) else append(" · ").append(stringResource(R.string.import_desc_no_values))
            if (same.isNotEmpty()) append("\n").append(stringResource(R.string.import_desc_same_loinc, same.joinToString(", ") { ParamNames.label(it) }))
        }
    }
    val small = MaterialTheme.typography.bodySmall
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        when {
            // entered manually („Wert hinzufügen“): parameter comes from the dialog, never „Hinweis“ – the name check applies only to read rows
            r.manuell && r.ziel.isNotEmpty() -> {
                Text(stringResource(R.string.import_entered_by_you, describe(r.ziel)), style = small, color = MaterialTheme.colorScheme.primary)
                TextButton({ onOther() }) { Text(stringResource(R.string.import_choose_other_param)) }
            }
            r.manuell -> {
                Text(stringResource(R.string.import_entered_choose), style = small, color = MaterialTheme.colorScheme.error)
                TextButton({ onOther() }) { Text(stringResource(R.string.import_choose_param)) }
            }
            r.ziel.isNotEmpty() -> {
                Text(stringResource(R.string.import_assigned_by_you, describe(r.ziel)), style = small, color = MaterialTheme.colorScheme.primary)
                Row { TextButton({ onOther() }) { Text(stringResource(R.string.import_choose_other)) }; TextButton({ onChoose("") }) { Text(stringResource(R.string.import_undo_choice)) } }
            }
            m.status == MatchStatus.BEKANNT || m.status == MatchStatus.REFERENZ -> {
                Text(stringResource(R.string.import_known, describe(m.best!!.ziel)), style = small, color = MaterialTheme.colorScheme.primary)
                m.note?.let { Text(it, style = small, color = if (m.status == MatchStatus.REFERENZ) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant) }
                TextButton({ onOther() }) { Text(stringResource(R.string.import_choose_other_param)) }
            }
            m.status == MatchStatus.MEHRDEUTIG -> {
                Text(stringResource(R.string.import_ambiguous_choose), style = small, color = MaterialTheme.colorScheme.error)
                m.candidates.forEach { c ->
                    OutlinedButton({ onChoose(c.ziel) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_candidate, ParamNames.label(c.ziel), matcher.loinc(c.ziel) ?: stringResource(R.string.import_none))) }
                }
                TextButton({ onOther() }) { Text(stringResource(R.string.import_choose_other_param)) }
            }
            m.status == MatchStatus.UNSICHER -> {
                val c = m.candidates.first()
                Text(stringResource(when (m.unsure) {
                    Unsure.NO_UNIT -> R.string.import_unsure_no_unit
                    Unsure.OTHER_UNIT -> R.string.import_unsure_other_unit
                    Unsure.NO_RANGE -> R.string.import_unsure_no_range
                    Unsure.OTHER_RANGE -> R.string.import_unsure_other_range
                    Unsure.OTHER_TEST -> R.string.import_unsure_specimen
                    Unsure.NAME, null -> R.string.import_unsure_confirm
                }, ParamNames.label(c.ziel)), style = small, color = MaterialTheme.colorScheme.error)
                OutlinedButton({ onChoose(c.ziel) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.import_unsure_yes, ParamNames.label(c.ziel))) }
                Row {
                    TextButton({ onOther() }) { Text(stringResource(R.string.import_choose_other_param)) }
                    TextButton(onNew) { Text(stringResource(R.string.import_create_param)) }
                }
            }
            m.status == MatchStatus.NEU -> {
                Text(stringResource(R.string.import_not_in_list),
                    style = small, color = MaterialTheme.colorScheme.tertiary)
                Row {
                    TextButton(onNew) { Text(stringResource(R.string.import_create_param)) }
                    TextButton({ onOther() }) { Text(stringResource(R.string.import_assign_existing)) }
                }
            }
            else -> Text(stringResource(R.string.import_note_without_value), style = small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun PickDialog(options: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    var q by remember { mutableStateOf("") }
    val shown = options.filter { ParamNames.matches(it, q) }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.import_cancel)) } },
        title = { Text(stringResource(R.string.import_choose_param)) },
        text = {
            Column {
                OutlinedTextField(q, { q = it }, label = { Text(stringResource(R.string.import_search)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                LazyColumn(Modifier.height(320.dp)) {
                    itemsIndexed(shown) { _, z -> TextButton({ onPick(z) }, Modifier.fillMaxWidth()) { Text(ParamNames.label(z)) } }
                }
            }
        },
    )
}
