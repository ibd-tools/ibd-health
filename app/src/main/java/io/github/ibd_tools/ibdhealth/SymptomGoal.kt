@file:OptIn(ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate

enum class IbdKind(@StringRes val label: Int) { CROHN(R.string.goal_crohn), UC(R.string.goal_uc), UNCLEAR(R.string.goal_unclear);

    /** One choice for the whole app: next to the treatment target and in the profile. */
    companion object {
        private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)
        fun saved(ctx: Context) = entries.firstOrNull { it.name == prefs(ctx).getString(SymptomGoal.K, null) }
        fun save(ctx: Context, k: IbdKind?) = prefs(ctx).edit().apply { if (k == null) remove(SymptomGoal.K) else putString(SymptomGoal.K, k.name) }.apply()
    }
}

/**
 * The two items of the PRO2 next to their targets for clinical remission in adults (STRIDE-II, Turner et al., Gastroenterology
 * 2021;160:1570-1583, doi:10.1053/j.gastro.2020.12.031, table 2). Crohn's disease: abdominal pain ≤ 1 and stool frequency ≤ 3, both as
 * 7-day means, counting liquid or very soft stools (Khanna et al., doi:10.1111/apt.13001). Ulcerative colitis: no bleeding, and as many
 * stools as normal for the person, which only the user can judge. No score and no statement about remission.
 */
object SymptomGoal {
    const val K = "ibd_kind"
    const val DAYS = 7
    /** Fewer recorded days give no figure (own choice). */
    const val MIN_DAYS = 4
    const val MAX_PAIN = 1.0
    const val MAX_LOOSE = 3.0
    /** Bristol types that count as liquid or very soft; independent of the threshold in the settings. */
    private const val LOOSE_FROM = 6

    /** Each figure is null with fewer than [MIN_DAYS] recorded days. [painAssumed]: days in [pain] that only have a bowel movement and count as 0. */
    data class Figures(val pain: Double?, val loosePerDay: Double?, val bloodDays: Int?, val stoolsPerDay: Double?, val painAssumed: Int = 0)

    /** The [DAYS] days before [today], which is not over yet. */
    fun of(stools: List<StoolEntry>, symptoms: List<SymptomEntry>, marks: DayMarks, today: LocalDate): Figures {
        val from = today.minusDays(DAYS.toLong())
        fun inside(d: LocalDate) = !d.isBefore(from) && d.isBefore(today)
        val st = stools.filter { !it.deleted }.map { StoolStats.localDate(it.time, it.zoneId) to it }.filter { inside(it.first) }
        val sy = symptoms.filter { !it.deleted }.map { StoolStats.localDate(it.time, it.zoneId) to it }.filter { inside(it.first) }
        val blood = FindingDays.of(stools, symptoms).blood.filter(::inside)
        val withStool = st.map { it.first }.toSet()
        val stoolDays = withStool + marks.noStool.filter(::inside)
        // Without any symptom entry or mark in these days nobody knows about pain: a bowel movement alone does not say "no pain"
        // (blood and mucus are findings of the stool and do not count here either)
        val asked = sy.filter { Finding.of(it.second.category) == null }.map { it.first }.toSet() + marks.symptomFree.filter(::inside)
        val painDays = if (asked.isEmpty()) asked else withStool + asked
        val pain = sy.filter { it.second.category.equals(WeekSummary.PAIN, true) }.groupBy({ it.first }, { it.second.intensity }).values.sumOf { it.max() }
        fun perDay(n: Int, days: Set<LocalDate>) = if (days.size < MIN_DAYS) null else n.toDouble() / days.size
        val painMean = perDay(pain, painDays)
        return Figures(painMean, perDay(st.count { it.second.bristol >= LOOSE_FROM }, stoolDays),
            // Blood is known even if little else was recorded; "none" needs enough days
            blood.size.takeIf { it > 0 || stoolDays.size >= MIN_DAYS }, perDay(st.size, stoolDays),
            if (painMean == null) 0 else (painDays - asked).size)
    }
}

/** Nothing preselected: the app does not know the diagnosis. One tap, then it is remembered. */
@Composable
internal fun GoalCard(stools: List<StoolEntry>, symptoms: List<SymptomEntry>, marks: DayMarks, today: LocalDate) {
    val ctx = LocalContext.current
    var kind by remember { mutableStateOf(IbdKind.saved(ctx)) }
    // The limits were not made for a stoma, a pouch or after removal of a part of the bowel: show the figures without a judgement
    val special = PastEvent.changesStools(PastEvent.LIST.entries(ctx))
    val judged = !special && kind != IbdKind.UNCLEAR
    val exams = remember { DocRepo.core(ctx); DocRepo }.entries.let { l -> remember(l, today) { ExamResult.latest(l, today) } }
    val f = remember(stools, symptoms, marks, today) { SymptomGoal.of(stools, symptoms, marks, today) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.goal_title), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (k in IbdKind.entries) FilterChip(kind == k, { kind = k; IbdKind.save(ctx, k) }, label = { Text(stringResource(k.label)) })
            }
            // Without a judgement the targets are left out as well
            @Composable fun pain() {
                GoalRow(R.string.goal_pain, f.pain?.let { fmtNum(it, 1) }?.let { if (judged) stringResource(R.string.goal_at_most, it, "1") else it }, judged && (f.pain ?: 0.0) > SymptomGoal.MAX_PAIN)
                if (f.painAssumed > 0) Text(pluralStringResource(R.plurals.goal_pain_assumed, f.painAssumed, f.painAssumed), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            @Composable fun loose() = GoalRow(R.string.goal_loose, f.loosePerDay?.let { fmtNum(it, 1) }?.let { if (judged) stringResource(R.string.goal_at_most, it, "3") else it },
                judged && (f.loosePerDay ?: 0.0) > SymptomGoal.MAX_LOOSE)
            @Composable fun blood() = GoalRow(R.string.goal_blood, f.bloodDays?.let { if (judged) stringResource(R.string.goal_none, "$it") else "$it" }, judged && (f.bloodDays ?: 0) > 0)
            @Composable fun count() = GoalRow(R.string.goal_stools, f.stoolsPerDay?.let { fmtNum(it, 1) }?.let { if (judged) stringResource(R.string.goal_usual, it) else it }, false)
            when (kind) {
                IbdKind.CROHN -> { pain(); loose() }
                IbdKind.UC -> { blood(); count() }
                IbdKind.UNCLEAR -> { pain(); loose(); blood(); count() }
                null -> {}
            }
            if (kind != null) {
                for (e in exams) Column(Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.exam_last, stringResource(e.category.labelRes), DATE_LONG.format(e.date)), style = MaterialTheme.typography.bodySmall)
                    Text(e.result.line(ctx) { judged && it.kind == kind }, style = MaterialTheme.typography.bodyMedium)
                }
                if (special) Text(stringResource(R.string.goal_special), style = MaterialTheme.typography.bodyMedium)
                else if (!judged) Text(stringResource(R.string.goal_unclear_note), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.goal_note), style = MaterialTheme.typography.bodySmall)
                SourcesLink()
            }
        }
    }
}

@Composable
private fun GoalRow(@StringRes label: Int, value: String?, missed: Boolean) = Column(Modifier.fillMaxWidth()) {
    Text(stringResource(label), style = MaterialTheme.typography.bodySmall)
    Text(value ?: stringResource(R.string.trends_too_little_data), style = MaterialTheme.typography.bodyMedium,
        color = if (value == null) MaterialTheme.colorScheme.onSurfaceVariant else if (missed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
}
