package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.ln

private val HOT = Color(0xFFB2182B)
private val COLD = Color(0xFF2166AC)
private val OKC = Color(0xFFD9EFD3)
private val HDR get() = if (dateLocale().language == "de") DateTimeFormatter.ofPattern("dd.MM.\nyy") else DateTimeFormatter.ofPattern("d MMM\nyy", java.util.Locale.UK)

/**
 * Position of a value relative to the reference range as a signed level L ∈ (−1, 1) (null without a reference):
 * > 0 towards „too high“, < 0 towards „too low“, 0 = middle of the range.
 *  - within the range: from about 30 % of the half-width before the edge (analogously for a one-sided range) the
 *    colouring sets in gently and reaches 0.5 at the edge – so the direction is already visible „at the edge“;
 *  - outside: from 0.5 (at the limit) to 1.0 at 4 times (or ¼ of) the limit.
 * „<x“ below the upper limit and „>x“ above the lower limit count as within the range.
 */
fun refScore(p: LabPoint, fallback: LabPoint?): Double? {
    val v = p.value ?: return null
    val lo = if (p.hasRef) p.refLow else fallback?.refLow
    val hi = if (p.hasRef) p.refHigh else fallback?.refHigh
    if (lo == null && hi == null) return null
    val cens = p.comparator
    fun inside(prox: Double) = 0.5 * ((prox - 0.3) / 0.7).coerceIn(0.0, 1.0)
    fun outside(f: Double) = 0.5 + 0.5 * (ln(f) / ln(4.0)).coerceIn(0.0, 1.0)
    return when {
        hi != null && hi > 0 && v > hi && cens?.startsWith("<") != true -> outside(v / hi)
        lo != null && v > 0 && v < lo && cens?.startsWith(">") != true -> -outside(lo / v)
        lo != null && hi != null && hi > lo -> {
            val u = (v - lo) / (hi - lo)               // 0 = lower, 1 = upper limit
            if (u >= 0.5) inside((u - 0.5) / 0.5) else -inside((0.5 - u) / 0.5)
        }
        hi != null && hi > 0 -> inside(v / hi)         // upper limit only: proximity to the limit
        lo != null && lo > 0 -> -inside((1.5 * lo - v) / (0.5 * lo))   // lower limit only: from 1.5·limit
        else -> 0.0
    }
}

/** Cell text; ▲/▼ mark values outside the range (|score| > 0.5) without relying on colour. */
fun heatCellText(display: String, score: Double?): String = when {
    score == null -> display
    score > 0.5 -> "▲$display"
    score < -0.5 -> "▼$display"
    else -> display
}

private val LIGHT_HOT = Color(0xFFF4C7C3)
private val LIGHT_COLD = Color(0xFFC6DBEF)

private fun scoreColor(s: Double): Color {
    val a = kotlin.math.abs(s).toFloat()
    val (light, full) = if (s >= 0) LIGHT_HOT to HOT else LIGHT_COLD to COLD
    return if (a <= 0.5f) lerp(OKC, light, a / 0.5f) else lerp(light, full, (a - 0.5f) / 0.5f)
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TimeHeatmapScreen(data: LabData, onOpen: (LabSeries) -> Unit, onMulti: (String, List<String>) -> Unit, onBack: () -> Unit,
    packages: List<Preset> = Presets.DEFAULT) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.time_heatmap_title)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.screens_back)) } })
    }) { pad ->
        TimeHeatmapContent(data, onOpen = onOpen, onMulti = onMulti, packages = packages, modifier = Modifier.padding(pad))
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun TimeHeatmapContent(
    data: LabData,
    onOpen: (LabSeries) -> Unit,
    onMulti: (String, List<String>) -> Unit,
    packages: List<Preset> = Presets.DEFAULT,
    modifier: Modifier = Modifier,
    groupSwipeEnabled: Boolean = true,
) {
    var selected by remember { mutableStateOf(listOf<String>()) }
    fun toggle(s: LabSeries) { selected = if (s.key in selected) selected - s.key else selected + s.key }
    val ctx = LocalContext.current
    val inflammationTitle = packages.firstOrNull { it.id == Presets.INFLAMMATION_ID }?.displayTitle(ctx)
    val groups = remember(data, packages) {
        val withRef = { ss: List<LabSeries> -> ss.filter { s -> s.numeric && s.points.any { it.hasRef } && s.points.size >= 2 } }
        val pk = packages.filter { it.id != "routine" }.map { it.displayTitle(ctx) to withRef(Presets.resolve(it, data.series)) }
        val cs = data.series.flatMap { it.categories }.distinct().sortedBy(Presets::categorySortKey)
            .map { c -> categoryLabel(ctx, c) to withRef(data.series.filter { c in it.categories }.byLabel()) }
        (pk + cs).filter { it.second.size >= 2 }
    }
    var gi by rememberSaveable { mutableStateOf(groups.indexOfFirst { it.first == inflammationTitle }.coerceAtLeast(0)) }

    Box(modifier.fillMaxSize()) {
        if (groups.isEmpty()) {
            Text(stringResource(R.string.time_heatmap_too_little_data), Modifier.padding(16.dp))
            return@Box
        }
        val series = groups[gi.coerceIn(groups.indices)].second
        val dates: List<LocalDate> = remember(series) { series.flatMap { s -> s.points.map { it.date } }.distinct().sorted() }
        val hScroll = rememberScrollState()
        LaunchedEffect(series) { hScroll.scrollTo(hScroll.maxValue) }   // newest dates visible
        // the active group is always leftmost in the chip bar
        val chipState = androidx.compose.foundation.lazy.rememberLazyListState()
        LaunchedEffect(gi) { chipState.animateScrollToItem(gi.coerceIn(groups.indices)) }
        // swiping left/right outside the matrix (the matrix scrolls itself) switches the group
        var dragX by remember { mutableStateOf(0f) }
        val swipeMod = if (groupSwipeEnabled) {
            Modifier.pointerInput(groups.size) {
                detectHorizontalDragGestures(
                    onDragStart = { dragX = 0f },
                    onDragEnd = {
                        val next = when { dragX < -150f -> gi + 1; dragX > 150f -> gi - 1; else -> gi }
                        if (next in groups.indices && next != gi) gi = next
                    },
                    onHorizontalDrag = { _, d -> dragX += d },
                )
            }
        } else {
            Modifier
        }
        // Cells fit the widest value at the current font size, so no number is cut off unnoticed
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val fontScale = density.fontScale.coerceAtLeast(1f)
        val cellW = remember(series, density) {
            val texts = series.flatMap { s -> s.points.map { heatCellText(it.display, refScore(it, s.latestRef)) } } + "00.00."
            val widest = texts.maxOf { measurer.measure(it, TextStyle(fontSize = 9.sp)).size.width }
            with(density) { (widest.toDp() + 6.dp).coerceIn(40.dp, 96.dp * fontScale) }
        }
        val cellH = 34.dp * fontScale
        Column(Modifier.fillMaxSize().then(swipeMod).verticalScroll(rememberScrollState()).padding(bottom = if (selected.isNotEmpty()) 80.dp else 0.dp)) {
            if (selected.isNotEmpty()) {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        pluralStringResource(R.plurals.time_heatmap_selected, selected.size, selected.size),
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.weight(1f),
                    )
                    androidx.compose.material3.TextButton({ selected = emptyList() }) { Text(stringResource(R.string.time_heatmap_clear_selection)) }
                }
            }
            LazyRow(state = chipState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                itemsIndexed(groups) { i, (title, _) ->
                    FilterChip(gi == i, { gi = i }, label = { Text(title) }, modifier = Modifier.padding(end = 8.dp))
                }
            }
            Row(Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp)) {
                // fixed name column
                Column {
                    Box(Modifier.height(cellH))
                    series.forEach { s ->
                        Box(Modifier.width(118.dp).height(cellH)
                            .background(if (s.key in selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                            .combinedClickable(onClick = { if (selected.isNotEmpty()) toggle(s) else onOpen(s) }, onLongClick = { toggle(s) }), contentAlignment = Alignment.CenterStart) {
                            Text(displayName(s), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
                val hdr = HDR
                Column(Modifier.horizontalScroll(hScroll)) {
                    Row {
                        dates.forEach { d ->
                            Box(Modifier.size(width = cellW, height = cellH), contentAlignment = Alignment.Center) {
                                Text(d.format(hdr), fontSize = 9.sp, lineHeight = 10.sp, textAlign = TextAlign.Center,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    series.forEach { s ->
                        val byDate = s.points.associateBy { it.date }
                        val fb = s.latestRef
                        Row {
                            dates.forEach { d ->
                                val p = byDate[d]
                                val sc = p?.let { refScore(it, fb) }
                                val bg = when {
                                    p == null -> MaterialTheme.colorScheme.surfaceContainerLow
                                    sc == null -> MaterialTheme.colorScheme.surfaceContainerHighest
                                    else -> scoreColor(sc)
                                }
                                Box(Modifier.size(width = cellW, height = cellH).padding(1.dp).background(bg)
                                    .combinedClickable(enabled = p != null, onClick = { if (selected.isNotEmpty()) toggle(s) else onOpen(s) }, onLongClick = { toggle(s) }), contentAlignment = Alignment.Center) {
                                    if (p != null) Text(heatCellText(p.display, sc), fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                        color = when {
                                            sc == null -> MaterialTheme.colorScheme.onSurface
                                            kotlin.math.abs(sc) > 0.8 -> Color.White
                                            else -> Color.Black
                                        })
                                }
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.time_heatmap_help),
                Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (selected.isNotEmpty()) {
            val selectionTitle = stringResource(R.string.time_heatmap_selection_title)
            ExtendedFloatingActionButton(
                onClick = { onMulti(selectionTitle, selected); selected = emptyList() },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
            ) { Text(pluralStringResource(R.plurals.time_heatmap_show_together, selected.size, selected.size)) }
        }
    }
}
