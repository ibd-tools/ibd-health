package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.temporal.ChronoUnit

object LastChecked {
    /** From this many days on the age is given in months. */
    private const val MONTHS_FROM = 60

    /** Age of a date: number and whether it counts months. */
    fun age(d: LocalDate, today: LocalDate): Pair<Int, Boolean> {
        val days = ChronoUnit.DAYS.between(d, today).toInt().coerceAtLeast(0)
        return if (days < MONTHS_FROM) days to false else ChronoUnit.MONTHS.between(d, today).toInt() to true
    }

    /** Recorded flares of which at least one day lies in the last 12 months. */
    fun flares(l: List<Flare>, today: LocalDate): Int =
        l.count { !it.deleted && !it.start.isAfter(today) && it.effectiveEnd(today).isAfter(today.minusMonths(12)) }
}

@Composable
private fun dated(d: LocalDate, today: LocalDate): String {
    val (n, months) = LastChecked.age(d, today); val date = DATE_LONG.format(d)
    return if (n == 0) stringResource(R.string.trends_date_today, date) else pluralStringResource(if (months) R.plurals.trends_months_ago else R.plurals.trends_days_ago, n, date, n)
}

/** When something was last checked, and what was written down then. Deliberately no colours, limits or reminders: only what is stored. */
@Composable
internal fun LastCheckedCard(model: TrendModel, data: LabData?, waiting: Boolean, onOpen: (LabSeries) -> Unit, onReport: (String) -> Unit) {
    val ctx = LocalContext.current; val today = model.today
    val docs = remember { DocRepo.core(ctx); DocRepo }.entries
    val done = remember(docs, today) { ExamResult.lastDone(docs, today) }; val results = remember(docs, today) { ExamResult.latest(docs, today) }
    val periods = remember { FlareRepo.core(ctx); FlareRepo }.periods
    if (!waiting && model.labStatuses.isEmpty() && done.isEmpty() && periods.isEmpty()) return
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.last_checked_title), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
            for ((m, spec) in listOf(TrendMetric.CALPRO to LabSpecs.CALPRO, TrendMetric.CRP to LabSpecs.CRP)) {
                val last = model.labStatuses.firstOrNull { it.metric == m }?.last
                val series = remember(data) { data?.let { pickLab(it.series, spec)?.first } }
                val unit = remember(data) { if (m == TrendMetric.CALPRO) calproUnitAsWritten(data?.series.orEmpty()) else null } ?: ctx.resOr(m.unitRes, m.unit)
                // Both lines are always there, so that nothing moves when the lab values arrive
                CheckedRow(stringResource(m.labelRes), last?.let { dated(it.date, today) } ?: stringResource(R.string.last_checked_no_value),
                    last?.let { "${it.comparator.orEmpty()}${fmtNum(it.value, m.decimals)} $unit" }, series?.let { { onOpen(it) } })
            }
            for (e in done) {
                val older = results.firstOrNull { it.category == e.category && it.id != e.id }
                CheckedRow(stringResource(e.category.labelRes), dated(e.date, today),
                    if (older == null) e.result.line(ctx).ifEmpty { null } else stringResource(R.string.last_checked_result, DATE_LONG.format(older.date), older.result.line(ctx))) { onReport(e.id) }
            }
            CheckedRow(stringResource(R.string.last_checked_flares), LastChecked.flares(periods, today).let { if (it == 0) stringResource(R.string.last_checked_no_flares) else "$it" }, null, null)
        }
    }
}

@Composable
private fun CheckedRow(label: String, date: String, value: String?, onClick: (() -> Unit)?) =
    Column(Modifier.fillMaxWidth().then(if (onClick == null) Modifier.asOneBlock() else Modifier.clickable(onClick = onClick)).heightIn(min = 48.dp).padding(vertical = 4.dp), Arrangement.Center) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Text(date, style = MaterialTheme.typography.bodyMedium)
        if (value != null) Text(value, style = MaterialTheme.typography.bodyMedium)
    }
