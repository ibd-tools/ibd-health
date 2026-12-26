@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.abs

fun sig(v: Double, digits: Int = 3): String =
    if (v == 0.0 || v.isNaN() || v.isInfinite()) "0"
    else shownNumber(BigDecimal(v).round(MathContext(digits)).stripTrailingZeros().toPlainString().replace('-', '−'))   // for display: a real minus

/** Physics notation: uncertainty to 1 significant digit (2 if the first digit is 1), value to the same decimal place: "2,0 ± 0,4". */
fun plusMinus(m: Double, u: Double): String {
    if (u <= 0.0 || u.isNaN() || u.isInfinite()) return sig(m, 3)
    // first digit BEFORE rounding (0,099 → 9, not 1)
    val lead = BigDecimal(u).let { it.unscaledValue().toString().first() }
    val ur = BigDecimal(u).round(MathContext(if (lead == '1') 2 else 1))
    val scale = ur.scale()
    val mr = BigDecimal(m).setScale(scale, java.math.RoundingMode.HALF_UP)
    val us = ur.setScale(maxOf(scale, 0), java.math.RoundingMode.HALF_UP)
    return shownNumber(mr.toPlainString()) + " ± " + shownNumber(us.toPlainString())
}

fun pct(v: Double): String = (if (v >= 0) "+" else "−") + sig(abs(v) * 100, 2) + " %"
fun signed(v: Double): String = (if (v >= 0) "+" else "−") + sig(abs(v))
fun pFmt(p: Double): String = if (p < 0.001) shownNumber("< 0.001") else sig(p, 2)

@Composable
fun jumpText(j: Stats.Jump, unit: String): String = stringResource(
    R.string.stats_jump_text,
    if (j.relative) pct(j.change) else "${signed(j.change)} $unit",
    j.from.format(DATE_SHORT),
    j.to.format(DATE_SHORT),
    if (j.relative) "${pct(j.thresholdUp)} / ${pct(j.thresholdDown)}" else "±${sig(j.thresholdUp)} $unit",
)

@Composable
fun trendText(t: Stats.Trend, unit: String): String =
    stringResource(R.string.stats_trend_slope_per_year, signed(t.slopePerYear), unit) +
        (t.relPerYear?.let { stringResource(R.string.stats_trend_rel_per_year, pct(it)) } ?: "") +
        (if (t.slopeLowPerYear != null && t.slopeHighPerYear != null)
            stringResource(R.string.stats_trend_ci, signed(t.slopeLowPerYear), signed(t.slopeHighPerYear), unit)
        else stringResource(R.string.stats_trend_ci_unavailable)) +
        ", τ = ${sig(t.tau, 2)}, p = ${pFmt(t.p)}, n = ${t.n}, " +
        "${t.from.format(DATE_SHORT)}–${t.to.format(DATE_SHORT)}"

/** Flares entered by the user; reading [FlareRepo.periods] keeps the result current. */
@Composable
private fun recordedFlares(): List<Flare> {
    val ctx = LocalContext.current
    remember { FlareRepo.core(ctx) }
    return FlareRepo.periods
}

@Composable
private fun ironText(f: Stats.IronFinding): String =
    "Ferritin ${f.ferritinComparator.orEmpty()}${sig(f.ferritin)}" + (f.tsat?.let { ", TSAT ${sig(it)} %" } ?: "") +
        (f.crp?.let { ", CRP ${f.crpComparator.orEmpty()}${sig(it)}" } ?: "") +
        (f.calpro?.let { ", Calprotectin ${it.comparator.orEmpty()}${sig(it.value)}" } ?: "") +
        (if (f.flare) stringResource(R.string.stats_iron_flare) else "") +
        (if (f.hbLow == true) stringResource(R.string.stats_hb_low) else "") +
        " – " + f.verdict.map { it.text() }.joinToString("")

@Composable
private fun trendStabilityText(t: Stats.Trend): String = stringResource(
    when (t.directionStableWithoutOnePoint) {
        true -> R.string.stats_trend_stable
        false -> R.string.stats_trend_unstable
        null -> R.string.stats_trend_stability_unknown
    }
)

@Composable
private fun StatRow(label: String, value: String, highlight: Boolean = false, note: String? = null) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium,
            color = if (highlight) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal)
        if (note != null) Text(note, style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Statistics card in the detail view. */
@Composable
fun StatsCard(s: LabSeries, therapies: List<Therapy>) {
    val statsOpts = LocalStatsOpts.current
    val st = remember(s, therapies, statsOpts) { Stats.seriesStats(s, therapies, statsOpts) } ?: return
    val u = s.shownUnit
    ElevatedCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Text(stringResource(R.string.stats_card_title), Modifier.padding(start = 16.dp, top = 14.dp, bottom = 4.dp),
            style = MaterialTheme.typography.titleMedium)
        StatRow(stringResource(R.string.stats_distribution),
            stringResource(R.string.stats_distribution_value, sig(st.median), u, sig(st.q1), sig(st.q3), st.n))
        when {
            st.cvIndividual != null -> StatRow(stringResource(R.string.stats_usual_variation), "±${sig(st.cvIndividual * 100, 2)} %",
                note = stringResource(R.string.stats_variation_note))
            st.sdIndividual != null -> StatRow(stringResource(R.string.stats_usual_variation), "±${sig(st.sdIndividual)} $u")
        }
        st.jump?.let { j ->
            StatRow(stringResource(R.string.stats_last_change), jumpText(j, u), highlight = j.significant,
                note = stringResource(if (j.significant) R.string.stats_change_significant else R.string.stats_change_within) +
                    (if (j.labChange) stringResource(R.string.stats_change_lab_note) else ""))
        }
        if (st.nextLow != null && st.nextHigh != null) {
            StatRow(stringResource(R.string.stats_next_range), "${sig(st.nextLow)}–${sig(st.nextHigh)} $u",
                note = stringResource(R.string.stats_next_range_note))
        }
        if (st.labChanges > 0) {
            StatRow(stringResource(R.string.stats_lab_changes), stringResource(R.string.stats_lab_changes_value, st.labChanges),
                note = stringResource(R.string.stats_lab_changes_note))
        }
        st.baseline?.let { b ->
            StatRow(stringResource(R.string.stats_baseline_distance),
                stringResource(R.string.stats_baseline_distance_value, signed(b.z), sig(b.median), u),
                highlight = b.far,
                note = pluralStringResource(R.plurals.stats_baseline_note, b.n, b.label.text(), b.n, b.from.format(DATE_SHORT),
                    if (st.cvIndividual != null) stringResource(R.string.stats_on_log_scale) else ""))
        }
        st.trend?.let { t ->
            StatRow(stringResource(R.string.stats_trend_last_months, Stats.TREND_MONTHS), trendText(t, u), highlight = t.p < 0.05,
                note = stringResource(if (t.p < 0.05) R.string.stats_trend_note_significant else R.string.stats_trend_note_not_significant) +
                    stringResource(R.string.stats_trend_note_autocorrelation) +
                    trendStabilityText(t))
        }
        if (st.therapies.size > 1) {
            Text(stringResource(R.string.stats_by_therapy), Modifier.padding(start = 16.dp, top = 8.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            st.therapies.forEach { t ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp)) {
                    Text(t.name ?: stringResource(R.string.stats_no_therapy), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text("${sig(t.median)} (${sig(t.q1)}–${sig(t.q3)}), n = ${t.n}",
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
            st.effects.forEach { e ->
                val v = if (e.relative) pct(e.shift) else "${signed(e.shift)} $u"
                val ci = if (e.low != null && e.high != null)
                    stringResource(R.string.stats_effect_ci,
                        if (e.relative) pct(e.low) else signed(e.low), if (e.relative) pct(e.high) else signed(e.high))
                else stringResource(R.string.stats_effect_ci_too_few)
                val clear = e.low != null && e.high != null && (e.low > 0 || e.high < 0)
                StatRow(stringResource(R.string.stats_vs_no_therapy, e.name), v + ci, highlight = clear,
                    note = stringResource(R.string.stats_effect_note,
                        if (e.relative) stringResource(R.string.stats_as_ratio) else "",
                        e.nTherapy, e.nWithout, Stats.INDUCTION_DAYS / 7))
            }
            Text(stringResource(R.string.stats_therapy_caveat),
                Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(stringResource(R.string.stats_censored_note),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        SourcesLink(Modifier.padding(start = 4.dp, bottom = 6.dp))
    }
}

// ---------------------------------------------------------------- Overall analysis

@Composable
fun AnalysisScreen(
    data: LabData,
    analysis: Stats.Analysis?,
    onOpen: (LabSeries) -> Unit,
    onMulti: (String, List<String>) -> Unit,
    onHeatmap: () -> Unit,
    onTimeHeatmap: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(stringResource(R.string.stats_analysis_title)) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.stats_back)) } })
    }) { pad ->
        if (analysis == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        val byKey = remember(data) { data.series.associateBy { it.key } }
        val st = analysis.stats.mapNotNull { (k, v) -> byKey[k]?.let { it to v } }
        val jumps = st.filter { it.second.jump?.significant == true }.sortedByDescending { it.second.jump!!.ratio }
        val far = st.filter { it.second.baseline?.far == true }.sortedByDescending { abs(it.second.baseline!!.z) }
        val trends = st.filter { (it.second.trend?.p ?: 1.0) < 0.05 }.sortedBy { it.second.trend!!.p }
        val corr = analysis.correlations.filter { it.q < 0.10 }.sortedByDescending { abs(it.rho) }

        val flares = recordedFlares()
        val iron = remember(data, flares) { Stats.ironStatus(data, flares).take(4) }
        val context = LocalContext.current
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(bottom = 24.dp)) {
            item(key = "heatmap") {
                androidx.compose.material3.OutlinedButton(onHeatmap, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Text(stringResource(R.string.stats_correlation_heatmap))
                }
            }
            item(key = "timeheatmap") {
                androidx.compose.material3.OutlinedButton(onTimeHeatmap, Modifier.padding(horizontal = 16.dp)) {
                    Text(stringResource(R.string.stats_time_heatmap))
                }
            }
            val nJ = st.count { it.second.jump != null }
            val nB = st.count { it.second.baseline != null }
            section(context.getString(R.string.stats_jumps_title),
                context.resources.getQuantityString(R.plurals.stats_jumps_explain, nJ, nJ, sig(nJ * Stats.JUMP_CHANCE, 1)), jumps.isEmpty())
            items(jumps, key = { "j" + it.first.key }) { (s, x) ->
                Item(displayName(s), jumpText(x.jump!!, s.shownUnit)) { onOpen(s) }
            }
            section(context.getString(R.string.stats_far_title),
                context.resources.getQuantityString(R.plurals.stats_far_explain, nB, Stats.BASELINE_MONTHS, nB, sig(nB * Stats.FAR_CHANCE, 1)),
                far.isEmpty())
            items(far, key = { "b" + it.first.key }) { (s, x) ->
                val b = x.baseline!!
                Item(displayName(s), stringResource(R.string.stats_far_value, s.latest.shown, s.shownUnit, signed(b.z), sig(b.median), b.n)) { onOpen(s) }
            }
            section(context.getString(R.string.stats_trends_title, Stats.TREND_MONTHS),
                context.resources.getQuantityString(R.plurals.stats_trends_explain, analysis.trendQ.size, analysis.trendQ.size),
                trends.isEmpty())
            items(trends, key = { "t" + it.first.key }) { (s, x) ->
                val q = analysis.trendQ[s.key] ?: 1.0
                Item(displayName(s), trendText(x.trend!!, s.shownUnit) + ", q = ${pFmt(q)}" +
                    (if (q >= 0.10) stringResource(R.string.stats_not_robust) else "")) { onOpen(s) }
            }
            section(context.getString(R.string.stats_iron_title),
                context.resources.getQuantityString(R.plurals.stats_iron_explain, iron.size, iron.size), iron.isEmpty())
            items(iron, key = { "fe" + it.date }) { f ->
                Item(f.date.format(DATE_SHORT) + if (f.alert) " ⚠" else "",
                    ironText(f)) {
                    Presets.find("Ferritin", data.series)?.let(onOpen)
                }
            }
            section(context.getString(R.string.stats_correlations_title),
                context.resources.getQuantityString(R.plurals.stats_correlations_explain, analysis.testedPairs, analysis.testedPairs),
                corr.isEmpty())
            items(corr, key = { "c" + it.a.key + it.b.key }) { c ->
                Item("${displayName(c.a)} ↔ ${displayName(c.b)}",
                    "ρ = ${sig(c.rho, 2)}, n = ${c.n}, p = ${pFmt(c.p)}, q = ${pFmt(c.q)}" +
                        (c.rhoDiff?.let { ", Δ: ρ = ${sig(it, 2)}" } ?: "")) {
                    onMulti("${displayName(c.a)} ↔ ${displayName(c.b)}", listOf(c.a.key, c.b.key))
                }
            }
            item {
                Text(
                    stringResource(R.string.stats_general_notes),
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Start,
                )
                SourcesLink(Modifier.padding(start = 4.dp))
            }
        }
    }
}

@Composable
fun LabAlertsCard(data: LabData?, analysis: Stats.Analysis?, onOpen: (LabSeries) -> Unit) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (data == null || analysis == null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.stats_alerts_computing), style = MaterialTheme.typography.bodySmall)
                }
                return@ElevatedCard
            }
            val byKey = remember(data) { data.series.associateBy { it.key } }
            val st = remember(data, analysis) { analysis.stats.mapNotNull { (k, v) -> byKey[k]?.let { it to v } } }
            val jumps = st.filter { it.second.jump?.significant == true }.sortedByDescending { it.second.jump!!.ratio }
            val far = st.filter { it.second.baseline?.far == true }.sortedByDescending { abs(it.second.baseline!!.z) }
            val nJ = st.count { it.second.jump != null }
            val nB = st.count { it.second.baseline != null }
            if (jumps.isEmpty() && far.isEmpty()) {
                Text(stringResource(R.string.stats_alerts_none), style = MaterialTheme.typography.titleSmall)
                Text(
                    pluralStringResource(R.plurals.stats_alerts_checked, nJ, nJ, nB),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(stringResource(R.string.stats_alerts_count, jumps.size + far.size), style = MaterialTheme.typography.titleSmall)
                if (jumps.isNotEmpty()) {
                    Text(
                        stringResource(R.string.stats_alerts_jumps_header, sig(nJ * Stats.JUMP_CHANCE, 1)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    for ((s, x) in jumps) {
                        Column(
                            Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(vertical = 2.dp),
                        ) {
                            Text(displayName(s), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(jumpText(x.jump!!, s.shownUnit), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                if (far.isNotEmpty()) {
                    if (jumps.isNotEmpty()) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    Text(
                        stringResource(R.string.stats_alerts_far_header, sig(nB * Stats.FAR_CHANCE, 1)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    for ((s, x) in far) {
                        val b = x.baseline!!
                        Column(
                            Modifier.fillMaxWidth().clickable { onOpen(s) }.padding(vertical = 2.dp),
                        ) {
                            Text(displayName(s), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.stats_far_value, s.latest.shown, s.shownUnit, signed(b.z), sig(b.median), b.n),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SignificantCorrelationsSection(analysis: Stats.Analysis?, onMulti: (String, List<String>) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
        HorizontalDivider(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        if (analysis == null) {
            Row(
                Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CircularProgressIndicator(strokeWidth = 2.dp)
                Text(stringResource(R.string.stats_corr_computing), style = MaterialTheme.typography.bodySmall)
            }
            return@Column
        }
        val corr = remember(analysis) { analysis.correlations.filter { it.q < 0.10 }.sortedByDescending { abs(it.rho) } }
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.stats_corr_significant), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(
                pluralStringResource(R.plurals.stats_corr_significant_explain, analysis.testedPairs, analysis.testedPairs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SourcesLink()
            if (corr.isEmpty()) Text(stringResource(R.string.stats_nothing_notable), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
        }
        for (c in corr) {
            Item(
                "${displayName(c.a)} ↔ ${displayName(c.b)}",
                "ρ = ${sig(c.rho, 2)}, n = ${c.n}, p = ${pFmt(c.p)}, q = ${pFmt(c.q)}" +
                    (c.rhoDiff?.let { ", Δ: ρ = ${sig(it, 2)}" } ?: ""),
            ) {
                onMulti("${displayName(c.a)} ↔ ${displayName(c.b)}", listOf(c.a.key, c.b.key))
            }
        }
    }
}

@Composable
fun LongTermAndIronContent(
    data: LabData,
    analysis: Stats.Analysis?,
    onOpen: (LabSeries) -> Unit,
    modifier: Modifier = Modifier,
) {
    val flares = recordedFlares()
    val iron = remember(data, flares) { Stats.ironStatus(data, flares).take(4) }
    val hasIronAlert = remember(iron) { iron.any { it.alert } }
    val byKey = remember(data) { data.series.associateBy { it.key } }
    val trends = remember(data, analysis) {
        analysis?.stats?.mapNotNull { (k, v) -> byKey[k]?.let { it to v } }
            ?.filter { (it.second.trend?.p ?: 1.0) < 0.05 }
            ?.sortedBy { it.second.trend!!.p }
            .orEmpty()
    }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "iron") {
            ElevatedCard(
                Modifier.fillMaxWidth(),
                colors = if (hasIronAlert) {
                    androidx.compose.material3.CardDefaults.elevatedCardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer,
                        contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    )
                } else {
                    androidx.compose.material3.CardDefaults.elevatedCardColors()
                },
            ) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.stats_iron_title), style = MaterialTheme.typography.titleMedium)
                    Text(
                        pluralStringResource(R.plurals.stats_iron_explain, iron.size, iron.size),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    SourcesLink()
                    if (iron.isEmpty()) {
                        Text(stringResource(R.string.stats_iron_none), style = MaterialTheme.typography.bodyMedium)
                    } else {
                        for (f in iron) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                            Column(
                                Modifier.fillMaxWidth()
                                    .clickable { Presets.find("Ferritin", data.series)?.let(onOpen) }
                                    .padding(vertical = 4.dp),
                            ) {
                                Text(
                                    f.date.format(DATE_SHORT) + if (f.alert) " ⚠" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Text(
                                    ironText(f),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
        item(key = "trends12m") {
            ElevatedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.stats_trends_title, Stats.TREND_MONTHS), style = MaterialTheme.typography.titleMedium)
                    if (analysis == null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(strokeWidth = 2.dp)
                            Text(stringResource(R.string.stats_trends_computing), style = MaterialTheme.typography.bodySmall)
                        }
                    } else {
                        Text(
                            pluralStringResource(R.plurals.stats_trends_explain, analysis.trendQ.size, analysis.trendQ.size),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (trends.isEmpty()) {
                            Text(stringResource(R.string.stats_nothing_notable), style = MaterialTheme.typography.bodyMedium)
                        } else {
                            for ((s, x) in trends) {
                                val q = analysis.trendQ[s.key] ?: 1.0
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                                Column(
                                    Modifier.fillMaxWidth()
                                        .clickable { onOpen(s) }
                                        .padding(vertical = 4.dp),
                                ) {
                                    Text(displayName(s), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                    Text(
                                        trendText(x.trend!!, s.shownUnit) + ", q = ${pFmt(q)}" +
                                            (if (q >= 0.10) stringResource(R.string.stats_not_robust) else ""),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        item(key = "notes") {
            Text(
                stringResource(R.string.stats_general_notes),
                Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Start,
            )
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.section(title: String, explain: String, empty: Boolean) {
    item(key = "s$title") {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            Text(explain, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (empty) Text(stringResource(R.string.stats_nothing_notable), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun Item(title: String, text: String, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(onClick = onClick),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        headlineContent = { Text(title) },
        supportingContent = { Text(text) },
    )
    HorizontalDivider(Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}
