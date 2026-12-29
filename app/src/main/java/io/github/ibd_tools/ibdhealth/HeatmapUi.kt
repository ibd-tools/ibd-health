package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource

private class HCell(val rho: Double?, val n: Int, val trivial: Boolean, p: () -> Double? = { null }) {
    val p by lazy(p)   // only needed for the tapped cell
}

private fun hCell(a: LabSeries, b: LabSeries): HCell {
    if (a.key == b.key) return HCell(1.0, a.points.count { it.value != null }, false)
    if (Stats.definitional(a.name, b.name)) return HCell(null, 0, true)
    val pr = Stats.paired(a, b)
    if (pr.size < 5) return HCell(null, pr.size, false)
    val x = pr.map { it.second }; val y = pr.map { it.third }
    val rho = Stats.spearman(x, y) ?: return HCell(null, pr.size, false)
    return HCell(rho, pr.size, false) { Stats.spearmanP(x, y) }
}

/** Heatmap series: no relative shares/unit duplicates and no series with < 6 values (e.g. BSG). */
private fun independent(ss: List<LabSeries>, minN: Int = 6): List<LabSeries> =
    ss.filter { s -> !Stats.redundant(s.name) && s.points.count { it.value != null } >= minN }

/** Meaningful if ≥ 3 series and ≥ 3 evaluable (non-trivial) pairs remain. */
private fun meaningful(ss: List<LabSeries>): Boolean {
    if (ss.size < 3) return false
    var usable = 0
    for (i in ss.indices) for (j in i + 1 until ss.size) if (hCell(ss[i], ss[j]).rho != null) usable++
    return usable >= 3
}

private val NEG = Color(0xFF2166AC)
private val POS = Color(0xFFB2182B)

/** Diverging blue (−1) – white (0) – red (+1). */
private fun heat(rho: Double): Color {
    val f = abs(rho).coerceIn(0.0, 1.0).toFloat()
    return lerp(Color.White, if (rho >= 0) POS else NEG, f)
}

/** Black or white, whichever is easier to read on [bg]. */
internal fun readableOn(bg: Color): Color = if (bg.luminance() > 0.179f) Color.Black else Color.White

/** Which lab values move together: first in words, the figures and the matrix only on request. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CorrelationsScreen(data: LabData, analysis: Stats.Analysis?, minN: Int, onMulti: (String, List<String>) -> Unit, onBack: () -> Unit, packages: List<Preset>) {
    var figures by rememberSaveable { mutableStateOf(false) }
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.heatmap_title), modifier = Modifier.asHeading()) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.heatmap_back)) } })
    }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Text(stringResource(R.string.heatmap_caveat), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            if (analysis == null) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(strokeWidth = 2.dp)
                    Text(stringResource(R.string.stats_corr_computing), style = MaterialTheme.typography.bodySmall)
                }
                return@Column
            }
            val found = remember(analysis) { analysis.correlations.filter { it.notable }.sortedByDescending { abs(it.rho) } }
            if (found.isEmpty()) Text(stringResource(R.string.stats_nothing_notable), Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
            for (c in found) {
                val a = displayName(c.a); val b = displayName(c.b)
                ListItem(
                    modifier = Modifier.clickable { onMulti("$a ↔ $b", listOf(c.a.key, c.b.key)) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(pluralStringResource(if (c.rho >= 0) R.plurals.heatmap_together else R.plurals.heatmap_opposite, c.n, a, b, c.n), style = MaterialTheme.typography.bodyLarge) },
                    supportingContent = if (!figures) null else ({
                        Text("ρ = ${sig(c.rho, 2)}, n = ${c.n}, p = ${pFmt(c.p)}, q = ${pFmt(c.q)}" + (c.rhoDiff?.let { ", Δ: ρ = ${sig(it, 2)}" } ?: ""))
                    }),
                )
                HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
            }
            TextButton({ figures = !figures }, Modifier.padding(horizontal = 4.dp)) { Text(stringResource(if (figures) R.string.heatmap_figures_hide else R.string.heatmap_figures_show)) }
            if (figures) {
                Text(pluralStringResource(R.plurals.stats_corr_significant_explain, analysis.testedPairs, analysis.testedPairs), Modifier.padding(horizontal = 16.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SourcesLink(Modifier.padding(horizontal = 4.dp))
                CorrelationMatrix(data, minN, onMulti, packages)
            }
        }
    }
}

@Composable
private fun CorrelationMatrix(data: LabData, minN: Int, onMulti: (String, List<String>) -> Unit, packages: List<Preset>) {
    val ctx = LocalContext.current
    val inflammationTitle = packages.firstOrNull { it.id == Presets.INFLAMMATION_ID }?.displayTitle(ctx)
    val groups = remember(data, minN, packages) {
        val pk = packages.filter { it.id != "routine" }.map { it.displayTitle(ctx) to Presets.resolve(it, data.series) }
        val cs = data.series.flatMap { it.categories }.distinct().sortedBy(Presets::categorySortKey)
            .map { c -> categoryLabel(ctx, c) to data.series.filter { c in it.categories && it.numeric }.byLabel() }
        // Only groups with an informative matrix: enough computationally independent pairs with data
        (pk + cs).map { (t, ss) -> t to independent(ss, minN) }.filter { (_, ss) -> meaningful(ss) }
    }
    var gi by rememberSaveable {
        mutableStateOf(groups.indexOfFirst { it.first == inflammationTitle }.coerceAtLeast(0))
    }
    var picked by remember(gi) { mutableStateOf<Pair<Int, Int>?>(null) }

    if (groups.isEmpty()) {
        Text(stringResource(R.string.heatmap_too_little_data), Modifier.padding(16.dp))
        return
    }
    val g = groups[gi.coerceIn(groups.indices)]
    val series = g.second
    val m = remember(series) { series.map { a -> series.map { b -> hCell(a, b) } } }
    // the active group is always leftmost in the chip row
    val chipState = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(gi) { chipState.animateScrollToItem(gi.coerceIn(groups.indices)) }
    Column(Modifier.fillMaxWidth()) {
        LazyRow(state = chipState, contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            itemsIndexed(groups) { i, (title, _) ->
                FilterChip(gi == i, { gi = i }, label = { Text(title) }, modifier = Modifier.padding(end = 8.dp))
            }
        }
        val screenW = androidx.compose.ui.platform.LocalConfiguration.current.screenWidthDp
        val nameW = 112
        // Cells grow with the font size, the matrix scrolls
        val cellDp = ((screenW - 16 - nameW) / series.size.coerceAtLeast(1)).coerceIn(22, 48).dp *
            androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceAtLeast(1f)
        val fs = (cellDp.value * 0.3f).coerceIn(7f, 12f).sp
        Column(Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
            Row {
                Box(Modifier.width(112.dp))
                series.indices.forEach { j ->
                    Box(Modifier.size(cellDp), contentAlignment = Alignment.Center) {
                        Text("${j + 1}", Modifier.unspoken(), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            series.forEachIndexed { i, a ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}  ${displayName(a)}", Modifier.width(112.dp).padding(end = 6.dp), maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    series.indices.forEach { j ->
                        val c = m[i][j]
                        val bg = when {
                            c.rho != null -> heat(c.rho)
                            c.trivial -> Color.Transparent
                            else -> MaterialTheme.colorScheme.surfaceContainerLow
                        }
                        val names = "${displayName(a)} ↔ ${displayName(series[j])}"
                        val said = names + ": " + when {
                            c.trivial -> stringResource(R.string.heatmap_pair_trivial)
                            c.rho == null -> stringResource(R.string.heatmap_pair_too_few, c.n)
                            else -> sig(c.rho, 2)
                        }
                        Box(
                            Modifier.size(cellDp).padding(1.dp).background(bg)
                                .then(if (i == j) Modifier else Modifier.clickable { picked = i to j }.semantics { contentDescription = said })
                                .then(if (i < j) Modifier else Modifier.unspoken()),   // every pair is there twice
                            contentAlignment = Alignment.Center,
                        ) {
                            val txt = when {
                                i == j -> ""
                                c.rho != null -> sig(c.rho, 2)
                                else -> "·"
                            }
                            Text(txt, fontSize = 9.sp, textAlign = TextAlign.Center,
                                color = when {
                                    c.rho == null -> MaterialTheme.colorScheme.onSurfaceVariant
                                    else -> readableOn(bg)
                                })
                        }
                    }
                }
            }
        }
        picked?.let { (i, j) ->
            val a = series[i]; val b = series[j]; val c = m[i][j]
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(6.dp)) {
                Text("${displayName(a)} ↔ ${displayName(b)}", Modifier.asHeading().announced(), style = MaterialTheme.typography.titleSmall)
                Text(
                    when {
                        c.trivial -> stringResource(R.string.heatmap_pair_trivial)
                        c.rho == null -> stringResource(R.string.heatmap_pair_too_few, c.n)
                        else -> stringResource(R.string.heatmap_pair_result, sig(c.rho, 2), c.n, pFmt(c.p ?: 1.0))
                    }, style = MaterialTheme.typography.bodyMedium)
                Button({ onMulti("${displayName(a)} ↔ ${displayName(b)}", listOf(a.key, b.key)) }) { Text(stringResource(R.string.heatmap_show_together)) }
            }
        }
        val pairs = series.size * (series.size - 1) / 2
        Text(
            listOf(
                stringResource(R.string.heatmap_note_method),
                pluralStringResource(R.plurals.heatmap_note_multiple, pairs, pairs),
            ).joinToString(" "),
            Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
