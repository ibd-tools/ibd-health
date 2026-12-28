@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** „SES-CD 4“ */
internal fun ExamText.Suggestion.shown(ctx: android.content.Context) = ExamResult(scores = mapOf(score.token to value)).line(ctx)

/** All examinations of one kind, newest first: what was entered, the conclusion as written in the report, and suggestions from its text. */
@Composable
internal fun ExamHistoryScreen(
    category: DocCategory, docs: List<DocEntry>, list: LazyListState, snack: SnackbarHostState, onBack: () -> Unit,
    onOpen: (DocEntry) -> Unit, onDelete: (DocEntry) -> Unit, onAccept: (DocEntry, ExamText.Suggestion) -> Unit, onReject: (DocEntry, ExamText.Suggestion) -> Unit,
) {
    BackHandler(onBack = onBack)
    val shown = remember(docs, category) { ExamHistory.of(docs, category) }
    // Read before anything is shown, so that the list does not move afterwards
    val found by produceState<Map<String, ExamText.Found>?>(null, shown.map { Triple(it.id, it.date, it.text) }) {
        value = withContext(Dispatchers.Default) { shown.associate { it.id to ExamText.find(it.text.orEmpty(), category, it.date) } }
    }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        TopAppBar(title = { Text(stringResource(R.string.exam_history_title, stringResource(category.labelRes)), Modifier.asHeading(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } })
    }) { pad ->
        val read = found
        if (read == null) Box(Modifier.fillMaxSize().padding(pad), Alignment.Center) { CircularProgressIndicator() }
        else LazyColumn(Modifier.padding(pad), list, PaddingValues(16.dp, 8.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item(key = "head") {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (shown.isEmpty()) Text(stringResource(R.string.doc_search_none), style = MaterialTheme.typography.bodyMedium)
                    ExamChart(shown)
                }
            }
            items(shown, key = { it.id }) { d -> ExamCard(d, read[d.id], { onOpen(d) }, { onDelete(d) }, { onAccept(d, it) }) { onReject(d, it) } }
            if (shown.isNotEmpty()) item(key = "note") { FinePrint(stringResource(R.string.exam_history_note)) }
        }
    }
}

@Composable
private fun ExamCard(d: DocEntry, found: ExamText.Found?, onOpen: () -> Unit, onDelete: () -> Unit, onAccept: (ExamText.Suggestion) -> Unit, onReject: (ExamText.Suggestion) -> Unit) {
    val ctx = LocalContext.current
    Card(Modifier.fillMaxWidth()) {
        EntryItem(onOpen, onDelete, onClickLabel = stringResource(R.string.exam_open_report)) {
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(DATE_LONG.format(d.date), style = MaterialTheme.typography.titleMedium)
                if (d.title.isNotBlank()) Text(d.title, style = MaterialTheme.typography.bodyMedium)
                d.result.line(ctx).let { if (it.isNotEmpty()) Text(it, style = MaterialTheme.typography.bodyLarge) }
                if (d.text == null) Text(stringResource(R.string.doc_reading), style = MaterialTheme.typography.bodySmall)
                found?.quote?.let { ExamQuote(it) }
            }
        }
        val open = ExamHistory.open(found?.suggestions.orEmpty(), d.result.scores, d.rejected)
        // Beside the tappable part, so that a missed tap does not open the report
        if (open.isNotEmpty()) Column(Modifier.padding(12.dp, 0.dp, 12.dp, 4.dp)) { ExamSuggestions(open, onAccept, onReject) }
    }
}

/** Words of the report, marked as recognised. */
@Composable
private fun ExamQuote(text: String, maxLines: Int = Int.MAX_VALUE) = Column {
    Text(stringResource(R.string.exam_from_report), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(stringResource(R.string.exam_quoted, text), style = MaterialTheme.typography.bodySmall, maxLines = maxLines, overflow = TextOverflow.Ellipsis)
}

/** Scores found in the text, each with its passage. Nothing is entered without a tap. */
@Composable
private fun ExamSuggestions(l: List<ExamText.Suggestion>, onAccept: (ExamText.Suggestion) -> Unit, onReject: (ExamText.Suggestion) -> Unit) {
    val ctx = LocalContext.current
    for (s in l) Column(Modifier.fillMaxWidth()) {
        val what = s.shown(ctx)
        Text(stringResource(R.string.exam_suggested, what), style = MaterialTheme.typography.bodyMedium)
        Text(stringResource(R.string.exam_quoted, s.passage), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Several suggestions have the same buttons: a screen reader also says which value is meant
            val accept = stringResource(R.string.exam_accept); val reject = stringResource(R.string.exam_reject)
            TextButton({ onAccept(s) }) { Text(accept, Modifier.clearAndSetSemantics { contentDescription = "$accept: $what" }) }
            TextButton({ onReject(s) }) { Text(reject, Modifier.clearAndSetSemantics { contentDescription = "$reject: $what" }) }
        }
    }
}

/**
 * Conclusion and suggestions in the form of a report. [reading]: its text is still being read; [fresh]: a new report, for which
 * the place is kept free, so that the fields below do not move.
 */
@Composable
internal fun ExamProposals(text: String?, category: DocCategory, date: LocalDate, reading: Boolean, fresh: Boolean, assessed: Boolean, scores: Map<String, String>, rejected: Set<String>,
                           onAccept: (ExamText.Suggestion) -> Unit, onReject: (ExamText.Suggestion) -> Unit) {
    val found by produceState<ExamText.Found?>(null, text, category, date) { value = text?.let { t -> withContext(Dispatchers.Default) { ExamText.find(t, category, date) } } }
    val f = found; val open = ExamHistory.open(f?.suggestions.orEmpty(), scores, rejected); val quote = f?.quote?.takeIf { !assessed }
    if (!fresh && open.isEmpty() && quote == null) return
    Column(Modifier.fillMaxWidth().heightIn(min = if (fresh) 96.dp else 0.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (reading) Text(stringResource(R.string.doc_reading), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        else if (f != null && f.suggestions.isEmpty()) Text(stringResource(R.string.exam_no_score), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        quote?.let { ExamQuote(it, 4) }
        ExamSuggestions(open, onAccept, onReject)
    }
}

/** Course of one score; with several of them one is chosen, they are never drawn together. */
@Composable
private fun ExamChart(docs: List<DocEntry>) {
    val ctx = LocalContext.current
    val scores = remember(docs) { ExamHistory.charted(docs) }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val s = scores.firstOrNull { it.token == chosen } ?: scores.firstOrNull() ?: return
    fun name(x: ExamScore) = x.label(ctx) + if (x == ExamScore.WALL) " (mm)" else ""
    if (scores.size == 1) Text(name(s), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (x in scores) FilterChip(x == s, { chosen = x.token }, label = { Text(name(x)) }) }
    val points = remember(docs, s) { ExamHistory.points(docs, s).map { (d, v) -> TimePt(d.toEpochDay().toDouble(), v) } }
    val window = remember(points) { val margin = maxOf(3.0, (points.last().x - points.first().x) * 0.05); TimeWindow(points.first().x - margin, points.last().x + margin) }
    val color = MaterialTheme.colorScheme.primary
    TimeChart(Modifier.fillMaxWidth().height(160.dp), window, window,
        listOf(ChartLayer.Line(points, color, gapMax = Double.MAX_VALUE, label = name(s)), ChartLayer.Points(points, color, 4.dp)),
        yRange = YRange.Fixed(0.0, maxOf(1.0, points.maxOf { it.y } * 1.1)), interactive = false, valueFormat = { fmtShown(it) })
}
