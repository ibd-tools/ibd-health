package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import io.github.ibd_tools.ibdhealth.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

private val DATE_RE = Regex("""\d{2}\.\d{2}\.\d{4}""")
private val DE = DateTimeFormatter.ofPattern("dd.MM.uuuu")

private fun extFor(s: ReadSource) = when { s.mime == "application/pdf" -> "pdf"; s.mime.contains("png") -> "png"; else -> "jpg" }

private fun exportSources(sources: List<ReadSource>): List<ExportSource> =
    sources.mapIndexed { i, s -> ExportSource("scans/quelle_${i + 1}.${extFor(s)}", s.mime, s.pages, s.raw) }

private fun collectRows(
    sources: List<ReadSource>,
    named: List<ExportSource>,
    select: (ReadSource) -> List<BefundPage>,
): List<ParsedRow> =
    sources.indices.flatMap { i ->
        var last = ""   // pages without their own date inherit that of the previous page of the same file
        select(sources[i]).flatMap { p -> if (p.abnahme.isNotEmpty()) last = p.abnahme; val ab = last; p.rows.map { ParsedRow(named[i].name, it, ab) } }
    }

/** Builds the debug zip in the cache and returns the file and the report text. */
private fun buildZip(
    ctx: Context,
    sources: List<ReadSource>,
    date: LocalDate?,
    data: LabData,
    matcher: ParamMatcher,
): Pair<File, String> {
    val named = exportSources(sources)
    val rows = collectRows(sources, named) { it.pages }
    val cmp = OcrSelfTest.compareAll(rows, date, data, matcher)
    val dates = cmp.map { it.datum }.filter { it.isNotEmpty() }.distinct()
    val pi = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
    val pdfTextTotal = sources.sumOf { it.pdfTextPages }
    val ocrTotal = sources.sumOf { it.ocrPages }
    val engineDetails = sources.map { it.ocrEngineLabel }.filter { it.isNotEmpty() }.joinToString(" | ")
    val env = linkedMapOf(
        "App" to "${ctx.packageName} ${pi?.versionName ?: "?"}",
        "Gerät" to "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
        "Texterkennung" to "PDF-Textebene (pdfbox-android) / PaddleOCR PP-OCRv5 latin, Foto max. 4096 px, PDF 2200 px Breite",
        "Seiten-Quellen" to ("PDF-Textebene: $pdfTextTotal, OCR: $ocrTotal" + if (engineDetails.isNotEmpty()) " ($engineDetails)" else ""),
        "Erstellt" to java.time.LocalDateTime.now().toString(),
    )
    val warnings = sources.flatMapIndexed { i, s -> s.pages.flatMap { p -> p.warnings.map { "Quelle ${i + 1}: $it" } } }
    var report = OcrSelfTest.reportMd(env, if (dates.isEmpty()) (date?.format(DE) ?: "keines erkannt") else dates.joinToString(", "), named.map { it.name }, cmp, warnings)
    // old column parser as shadow (for one version): same evaluation, separate file
    val legacyNamed = sources.mapIndexed { i, s -> ExportSource(named[i].name, s.mime, s.legacy, s.raw) }
    val hasLegacy = sources.any { it.legacy.isNotEmpty() }
    if (hasLegacy) {
        val lrows = collectRows(sources, named) { it.legacy }
        report += OcrSelfTest.shadowMd("Alter Spaltenparser (Vergleich)", cmp, OcrSelfTest.compareAll(lrows, date, data, matcher))
    }
    val anchorCompNamed = sources.mapIndexed { i, s -> ExportSource(named[i].name, s.mime, s.anchorComparison, s.raw) }
    val hasAnchorComparison = sources.any { it.anchorComparison.isNotEmpty() }
    if (hasAnchorComparison) {
        val arows = collectRows(sources, named) { it.anchorComparison }
        // Anchor runs on the same words as the import: name the engine, otherwise the comparison mixes parser and OCR effects
        val anchorTitle = "Bisheriger Anchor-Parser (Vergleich, gleiche Wörter wie Import" + (if (engineDetails.isNotEmpty()) ": $engineDetails" else "") + ")"
        report += OcrSelfTest.shadowMd(anchorTitle, cmp, OcrSelfTest.compareAll(arows, date, data, matcher))
    }
    val hasPaddleComp = sources.any { it.paddleComparisonPages.isNotEmpty() }
    val paddleCompNamed = sources.mapIndexed { i, s -> ExportSource(named[i].name, s.mime, s.paddleComparisonPages, s.paddleComparisonRaw) }
    if (hasPaddleComp) {
        val prows = collectRows(sources, named) { it.paddleComparisonPages }
        report += OcrSelfTest.shadowMd("PaddleOCR (PP-OCRv5 latin) + LineParser", cmp, OcrSelfTest.compareAll(prows, date, data, matcher))
        val pWarn = sources.flatMapIndexed { i, s -> s.paddleComparisonPages.flatMap { p -> p.warnings.filter { "PaddleOCR" in it }.map { "Quelle ${i + 1}: $it" } } }
        if (pWarn.isNotEmpty()) {
            report += "\n### PaddleOCR-latin-Warnungen\n" + pWarn.joinToString("\n") { "- $it" } + "\n"
        }
    }
    val dir = File(ctx.cacheDir, "debug").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
    val ts = java.time.LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss"))
    val zip = File(dir, "ocr_$ts.zip")
    ZipOutputStream(zip.outputStream().buffered()).use { z ->
        fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
        put("report.md", report.toByteArray())
        put("comparison.csv", OcrSelfTest.csv(cmp).toByteArray())
        put("ocr_words.json", OcrSelfTest.wordsJson(named).toString(1).toByteArray())
        put("parsed_rows.json", OcrSelfTest.rowsJson(named).toString(1).toByteArray())
        if (hasLegacy) put("parsed_rows_alt.json", OcrSelfTest.rowsJson(legacyNamed).toString(1).toByteArray())
        if (hasAnchorComparison) put("parsed_rows_anchor.json", OcrSelfTest.rowsJson(anchorCompNamed).toString(1).toByteArray())
        if (hasPaddleComp) {
            put("ocr_words_paddle.json", OcrSelfTest.wordsJson(paddleCompNamed).toString(1).toByteArray())
            put("parsed_rows_paddle.json", OcrSelfTest.rowsJson(paddleCompNamed).toString(1).toByteArray())
        }
        for ((i, s) in sources.withIndex()) {
            z.putNextEntry(ZipEntry(named[i].name))
            ctx.contentResolver.openInputStream(s.uri)?.use { it.copyTo(z) }
            z.closeEntry()
        }
    }
    return zip to report
}

/**
 * OCR self-test: pick photos/PDFs of reports that are already in the database. The app reads them as during
 * import, compares each row with the value in Health Connect on the same day and packs images, raw words,
 * parser result and report into a zip in the cache. It leaves the cache only on request: by sharing or by the button that copies
 * it to the sync folder under debug/. Nothing is written to Health Connect or the CSV and nothing is sent (the app has no internet).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SelfTestScreen(data: LabData, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs = remember { ctx.getSharedPreferences("import", Context.MODE_PRIVATE) }
    val matcher = remember {
        fun asset(n: String) = ctx.assets.open(n).bufferedReader(Charsets.UTF_8).use { it.readText() }
        ParamMatcher.load(MappingExtra.mappingCsv(ctx), asset("loinc.csv"))
    }
    var busy by remember { mutableStateOf<String?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var sources by remember { mutableStateOf<List<ReadSource>>(emptyList()) }
    var date by remember { mutableStateOf("") }
    var zip by remember { mutableStateOf<File?>(null) }
    var report by remember { mutableStateOf<String?>(null) }
    var saved by remember { mutableStateOf<String?>(null) }
    // Debug: run the old column reader alongside for comparison (parsed_rows_alt.json + table in the report)
    var withLegacy by remember { mutableStateOf(prefs.getBoolean("selftest_legacy", false)) }
    var withAnchorComp by remember { mutableStateOf(prefs.getBoolean("selftest_anchor_comp", false)) }
    var withPaddle by remember { mutableStateOf(prefs.getBoolean("selftest_paddle", false)) }

    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            problem = null; zip = null; report = null; saved = null; busy = ctx.getString(R.string.selftest_starting)
            try {
                val res = BefundOcr.read(
                    ctx,
                    uris,
                    legacy = withLegacy,
                    withAnchorComparison = withAnchorComp,
                    withPaddleComparison = withPaddle,
                ) { busy = it }
                sources = res
                date = ""   // only a fallback date for pages without a detected date
                if (res.all { s -> s.pages.all { it.rows.isEmpty() } }) problem = ctx.getString(R.string.selftest_no_rows)
            } catch (e: Exception) { problem = ctx.getString(R.string.selftest_read_failed, e.message) } finally { busy = null }
        }
    }

    fun run() {
        val d = if (date.isBlank()) null else runCatching { LocalDate.parse(date, DE) }.getOrNull() ?: run { problem = ctx.getString(R.string.selftest_date_format); return }
        scope.launch {
            problem = null; saved = null; busy = ctx.getString(R.string.selftest_comparing)
            try {
                val (f, rep) = withContext(Dispatchers.Default) {
                    buildZip(ctx, sources, d, data, matcher)
                }
                zip = f; report = rep
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                problem = ctx.getString(R.string.selftest_failed, e.message)
            } finally {
                busy = null
            }
        }
    }

    /** Only on request: the zip holds complete reports and the folder may be synced to other devices. */
    fun saveToSync(f: File, t: Uri) {
        scope.launch {
            busy = ctx.getString(R.string.selftest_saving)
            try {
                saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val root = DocumentFile.fromTreeUri(ctx, t) ?: error(ctx.getString(R.string.selftest_folder_unreadable))
                        val dir = root.findFile("debug") ?: root.createDirectory("debug") ?: error(ctx.getString(R.string.selftest_debug_dir_failed))
                        val out = dir.createFile("application/zip", f.name) ?: error(ctx.getString(R.string.selftest_zip_create_failed))
                        ctx.contentResolver.openOutputStream(out.uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
                        ctx.getString(R.string.selftest_saved_to_sync, out.name)
                    }.getOrElse { ctx.getString(R.string.selftest_sync_error, it.message) }
                }
            } finally { busy = null }
        }
    }

    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.selftest_title), modifier = Modifier.asHeading()) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.selftest_back)) } })
    }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.selftest_intro),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            CheckRow(withLegacy, stringResource(R.string.selftest_with_legacy)) { withLegacy = it; prefs.edit().putBoolean("selftest_legacy", it).apply() }
            CheckRow(withAnchorComp, stringResource(R.string.selftest_with_anchor)) { withAnchorComp = it; prefs.edit().putBoolean("selftest_anchor_comp", it).apply() }
            Button({ pick.launch(arrayOf("application/pdf", "image/*")) }, enabled = busy == null) { Text(stringResource(R.string.selftest_pick_files)) }
            busy?.let {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.width(24.dp).height(24.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp)); Text(it)
                }
            }
            problem?.let { Text(it, Modifier.announced(), color = MaterialTheme.colorScheme.error) }
            if (sources.isNotEmpty()) {
                val rowCount = sources.sumOf { s -> s.pages.sumOf { it.rows.size } }
                Text(stringResource(R.string.selftest_read_summary, pluralStringResource(R.plurals.selftest_files_read, sources.size, sources.size), pluralStringResource(R.plurals.selftest_rows, rowCount, rowCount)))
                val found = sources.flatMap { s -> s.pages.map { it.abnahme } }.filter { it.isNotEmpty() }.distinct()
                Text(if (found.isEmpty()) stringResource(R.string.selftest_no_date) else stringResource(R.string.selftest_dates_found, found.joinToString(", ")))
                OutlinedTextField(date, { date = it }, label = { Text(stringResource(R.string.selftest_fallback_date)) }, singleLine = true,
                    isError = date.isNotEmpty() && !DATE_RE.matches(date), modifier = Modifier.fillMaxWidth())
                Button({ run() }, enabled = busy == null && (date.isEmpty() || DATE_RE.matches(date))) { Text(stringResource(R.string.selftest_compare)) }
            }
            report?.let { r ->
                saved?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                zip?.let { f ->
                    OutlinedButton({
                        val u = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
                        val i = Intent(Intent.ACTION_SEND).setType("application/zip").putExtra(Intent.EXTRA_STREAM, u)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        ctx.startActivity(Intent.createChooser(i, ctx.getString(R.string.selftest_chooser_zip)))
                    }) { Text(stringResource(R.string.selftest_share_zip)) }
                    val tree = remember { prefs.getString("tree", null)?.let { Uri.parse(it) } }
                    if (tree != null) {
                        OutlinedButton({ saveToSync(f, tree) }, enabled = busy == null) { Text(stringResource(R.string.selftest_save_to_sync)) }
                        Text(stringResource(R.string.selftest_save_to_sync_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(r, fontFamily = FontFamily.Monospace, fontSize = 11.sp)
            }
        }
    }
}
