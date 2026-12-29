@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

/** The form for questions and errors, opened in the browser: the app itself has no internet access. */
object Feedback {
    /** Link for taking part, not for editing. Empty hides everything that leads to it. */
    const val FORM = "https://cryptpad.fr/form/#/2/form/view/pAFzFaCUOJTYHcCwZbym0ecpfMVgnX9UfKpLdZWIJmc/"
    fun open(ctx: Context) {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(FORM))) } catch (e: Exception) { Toast.makeText(ctx, FORM, Toast.LENGTH_LONG).show() }
    }
}

/** Shows exactly what would be sent. Nothing leaves the app here except by copying. */
@Composable
fun LayoutExportScreen(sources: List<ReadSource>, onBack: () -> Unit) {
    var checking by remember { mutableStateOf(false) }; val list = rememberLazyListState()
    val back = { if (checking) checking = false else onBack() }
    BackHandler(onBack = back)
    val ctx = LocalContext.current
    val vocabulary = remember {
        val m = ParamMatcher.parseCsv(ctx.assets.open("mapping.csv").bufferedReader().use { it.readText() }).drop(1)
        LayoutExport.Vocabulary(m.map { it[0] }, m.mapNotNull { it.getOrNull(1) })
    }
    var released by remember { mutableStateOf(emptySet<String>()) }; var dropped by remember { mutableStateOf(emptySet<Pair<Int, Int>>()) }
    val pages = remember(sources) { sources.flatMap { it.raw } }
    val hidden = remember(pages) { LayoutExport.lines(pages, vocabulary).flatMap { it.hidden }.distinctBy { it.lowercase() } }
    val lines = remember(pages, released) { LayoutExport.lines(pages, vocabulary, released) }
    val head = remember(sources) {
        val version = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull()
        sources.flatMap { s -> s.raw.indices.map { i -> val p = s.pages.getOrNull(i)
            "IBD Health $version, ${if (i in s.digital) "PDF" else "Foto"}, Labor ${if (p?.labor.isNullOrEmpty()) "nicht erkannt" else "erkannt"}, ${p?.rows?.size ?: 0} Zeilen gelesen" } }
            .mapIndexed { i, t -> "Seite ${i + 1}: $t" }
    }
    val parts = LayoutExport.parts(head, lines.filter { (it.page to it.y) !in dropped })
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.layout_title), modifier = Modifier.asHeading()) },
        navigationIcon = { IconButton(back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } }) }) { pad ->
        if (checking) {
            // The result as it is copied; what is changed here is what gets copied
            val texts = remember { mutableStateListOf(*parts.toTypedArray()) }
            Column(Modifier.padding(pad).imePadding().verticalScroll(rememberScrollState()).padding(16.dp, 8.dp, 16.dp, 32.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.layout_check), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.layout_check_hint), style = MaterialTheme.typography.bodyMedium)
                texts.forEachIndexed { i, t ->
                    OutlinedTextField(t, { texts[i] = it.take(LayoutExport.PART) }, Modifier.fillMaxWidth(), textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace))
                    Button({ ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("IBD Health", t)) }, enabled = t.isNotBlank()) {
                        Text(if (texts.size == 1) stringResource(R.string.layout_copy) else stringResource(R.string.layout_copy_part, i + 1, texts.size))
                    }
                }
                if (Feedback.FORM.isNotEmpty()) OutlinedButton({ Feedback.open(ctx) }) { Text(stringResource(R.string.feedback_open)) }
            }
            return@Scaffold
        }
        LazyColumn(Modifier.padding(pad), list, contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 32.dp)) {
            item { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.layout_intro), style = MaterialTheme.typography.bodyMedium)
                if (hidden.isNotEmpty()) {
                    Text(stringResource(R.string.layout_hidden), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.layout_hidden_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (w in hidden) w.lowercase().let { k -> FilterChip(k in released, { released = if (k in released) released - k else released + k }, label = { Text(w) }) }
                    }
                }
                Text(stringResource(R.string.layout_preview), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.layout_preview_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } }
            itemsIndexed(lines) { i, l ->
                val key = l.page to l.y; val off = key in dropped
                Column(Modifier.fillMaxWidth()) {
                    if (i == 0 || lines[i - 1].page != l.page) Text(head.getOrElse(l.page) { "" }, Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.bodySmall)
                    Text(l.text, Modifier.fillMaxWidth().toggleable(!off, role = Role.Checkbox) { dropped = if (off) dropped - key else dropped + key }.tapHeight(), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                        textDecoration = if (off) TextDecoration.LineThrough else null, color = if (off) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                }
            }
            item { Button({ checking = true }, Modifier.padding(top = 12.dp), enabled = lines.any { (it.page to it.y) !in dropped }) { Text(stringResource(R.string.layout_next)) } }
        }
    }
}
