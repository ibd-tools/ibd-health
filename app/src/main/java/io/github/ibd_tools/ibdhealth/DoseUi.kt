@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import java.time.LocalTime
import androidx.activity.compose.BackHandler
import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

/** Whose doses are shown: a medication, or the plan whose medication cannot be found. */
class DoseTarget(val med: Med?, val planId: String = "")

/** Date picker for a dose: nothing after today. */
@Composable
private fun PastDatePicker(date: LocalDate, onClose: () -> Unit, onPick: (LocalDate) -> Unit) {
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate()
    val st = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), selectableDates = object : SelectableDates {
        override fun isSelectableDate(utcTimeMillis: Long) = !day(utcTimeMillis).isAfter(LocalDate.now())
        override fun isSelectableYear(year: Int) = year <= LocalDate.now().year
    })
    DatePickerDialog(onDismissRequest = onClose, confirmButton = { TextButton({ onClose(); st.selectedDateMillis?.let { onPick(day(it)) } }) { Text(stringResource(R.string.flare_ok)) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.flare_cancel)) } }) { DatePicker(st) }
}

/** The dose just recorded with one tap: a few seconds to undo it or to change its date. */
class JustGiven {
    var doses by mutableStateOf<List<Dose>>(emptyList())
    fun set(d: Dose?) { doses = listOfNotNull(d) }
}

@Composable
fun JustGivenBar(state: JustGiven, say: (UiText) -> Unit) {
    val all = state.doses; val d = all.firstOrNull() ?: return; val ctx = LocalContext.current
    var pick by remember(d.id) { mutableStateOf(false) }
    LaunchedEffect(d, pick) { if (!pick) { delay(10_000); state.doses = emptyList() } }
    Card(Modifier.fillMaxWidth().padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite }) {
        Column(Modifier.padding(start = 16.dp, top = 12.dp, end = 8.dp)) {
            Text(if (all.size == 1) stringResource(R.string.dose_saved, DATE_LONG.format(d.date)) else pluralStringResource(R.plurals.dose_saved_several, all.size, all.size))
            FlowRow {
                TextButton({ state.doses = emptyList(); DoseLog.doses.putAll(ctx, all, deleted = true)?.let(say) }) { Text(stringResource(R.string.flare_undo)) }
                if (all.size == 1) TextButton({ pick = true }) { Text(stringResource(R.string.dose_change_date)) }
            }
        }
    }
    if (pick) PastDatePicker(d.date, { pick = false }) { x ->
        val n = DoseCore.log(d.plan, DoseLog.plans.entries(ctx), DoseLog.doses.entries(ctx)).dated(d, x)
        val e = DoseLog.doses.put(ctx, n); if (e == null) state.set(n) else say(e)
    }
}

/** One tap records what the plan expected: the open date, or all of them if several have passed. Without an open date the dose of today, unless it is not due for long. */
@Composable
private fun GivenButton(med: Med, meds: List<Med>, log: DoseCore.Log, given: JustGiven, say: (UiText) -> Unit) {
    val ctx = LocalContext.current; val today = LocalDate.now(); val open = log.open(med, today)
    fun give(l: List<DoseCore.Next>) { val (d, e) = DoseLog.givePlanned(ctx, med, meds, l); given.doses = d; e?.let(say) }
    @Composable fun date(d: LocalDate) = if (d == today) stringResource(R.string.dose_given) else stringResource(R.string.dose_given_on, DATE_LONG.format(d))
    if (open.size > 1) {
        Button({ give(open) }) { ButtonFor(stringResource(R.string.dose_given_all, open.size), med.name) }
        TextButton({ give(listOf(open.last())) }) { ButtonFor(stringResource(R.string.dose_given_only, DATE_LONG.format(open.last().date)), med.name) }
    } else if (open.size == 1) Button({ give(open) }) { ButtonFor(date(open[0].date), med.name) }
    else {
        val full = log.doses.count { it.date == today && !it.extra } >= (log.plan?.dayFull ?: 1)
        val far = log.plan?.let { !DoseCore.byClock(it, log.doses, today) } == true && log.next(med, today)?.date?.isAfter(today.plusDays(EARLY_DAYS)) == true
        if (full || !far) Button({ val (d, e) = DoseLog.give(ctx, med, meds, today); given.set(d); e?.let(say) }, enabled = !full) { ButtonFor(stringResource(if (full) R.string.dose_given_today else R.string.dose_given), med.name) }
    }
}
/** So many days ahead of its date the button for a dose is offered. */
private const val EARLY_DAYS = 7L

/** Day and time of the next dose, e.g. as arranged with the infusion centre. */
@Composable
private fun AppointmentButton(med: Med, meds: List<Med>, log: DoseCore.Log, say: (UiText) -> Unit) {
    val ctx = LocalContext.current; val today = LocalDate.now(); val p = log.plan ?: return
    val n = log.next(med, today)?.takeIf { !DoseCore.byClock(p, log.doses, today) } ?: return
    var day by remember { mutableStateOf<LocalDate?>(null) }
    TextButton(pickerOpener { close -> DatePick(maxOf(n.date, today), close) { day = it } }) { Text(stringResource(R.string.dose_appointment_set)) }
    day?.let { d -> TimePick(n.time ?: p.clock.first(), { day = null }) { t -> DoseLog.savePlan(ctx, med, meds) { it.copy(appointment = Appointment(n.planned, d.atTime(t))) }.second?.let(say) } }
}

/** Rhythm in words, e.g. „twice a week (Mon, Thu)“. */
fun rhythmWords(ctx: Context, p: DosePlan): String = ctx.resources.let { r ->
    when {
        p.daily && p.perDay > 1 -> r.getQuantityString(R.plurals.rhythm_per_day, p.perDay, p.perDay)
        p.days.isNotEmpty() -> r.getQuantityString(R.plurals.rhythm_per_week, p.days.size, p.days.size) + " (" + p.days.sorted().joinToString { it.short() } + ")"
        p.every.on -> r.getQuantityString(p.every.unit.every, p.every.n, p.every.n)
        else -> r.getString(R.string.repeat_none)
    }
}
private fun DayOfWeek.short(): String = getDisplayName(java.time.format.TextStyle.SHORT_STANDALONE, java.util.Locale.getDefault()).removeSuffix(".")

/** Rhythm in words with the usual abbreviation beside it. */
@Composable
private fun RhythmText(p: DosePlan, style: TextStyle = MaterialTheme.typography.bodyMedium) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.dose_interval, rhythmWords(LocalContext.current, p)), Modifier.weight(1f, false), style = style)
        if (p.code.isNotEmpty()) Text(p.code, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DoseDates(log: DoseCore.Log, med: Med) {
    val end = med.end
    log.doses.firstOrNull()?.let { Text(stringResource(R.string.dose_last, DATE_LONG.format(it.date) + if (it.extra) " (" + stringResource(R.string.dose_extra_beside) + ")" else ""), style = MaterialTheme.typography.bodyMedium) }
    val p = log.plan ?: return; val today = LocalDate.now()
    DoseCore.nextWeekday(p, log.doses, today, med.start, end)?.let { Text(stringResource(R.string.dose_next, DATE_LONG.format(it)), style = MaterialTheme.typography.bodyMedium) }
    // With a daily rhythm „next“ would only say tomorrow, or count days on which nothing had to be recorded
    if (!DoseCore.byClock(p, log.doses, today)) log.next(med, today)?.let {
        val d = DATE_LONG.format(it.date) + (it.time?.let { t -> ", " + HHMM.format(t) } ?: "") + if (it.point == null) "" else " (" + stringResource(R.string.scheme_week, it.point) + ")"
        Text(stringResource(if (it.date.isBefore(today)) R.string.dose_next_past else if (it.time != null) R.string.dose_appointment else R.string.dose_next, d), style = MaterialTheme.typography.bodyMedium)
    }
}

/** Plan, last and next dose on the card of a medication. „Given“ only while it is taken and once doses or a rhythm are entered for it. */
@Composable
fun DoseSummary(med: Med, meds: List<Med>, given: JustGiven, say: (UiText) -> Unit, onOpen: () -> Unit) {
    val log = DoseLog.log(LocalContext.current, med, meds)
    log.plan?.takeIf { it.every.on }?.let { RhythmText(it) }
    DoseDates(log, med)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (med.current(LocalDate.now()) && (log.last != null || log.plan?.scheduled == true)) GivenButton(med, meds, log, given, say)
        if (med.current(LocalDate.now()) && log.plan?.let { it.calendar || it.route == Route.IV } == true) AppointmentButton(med, meds, log, say)
        TextButton(onOpen) { ButtonFor(stringResource(R.string.dose_title), med.name) }
    }
}

/** Doses whose medication was deleted or cannot be read at the moment. */
@Composable
fun OrphanDoses(meds: List<Med>, onOpen: (DoseTarget) -> Unit) {
    val ctx = LocalContext.current
    for (id in DoseCore.orphans(meds, DoseLog.plans.entries(ctx), DoseLog.doses.entries(ctx))) Card(Modifier.fillMaxWidth().clickable { onOpen(DoseTarget(null, id)) }) {
        Column(Modifier.padding(12.dp)) {
            Text(stringResource(R.string.dose_of, DoseLog.name(ctx, id)), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.dose_orphan), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
internal fun RouteChips(@StringRes label: Int, route: Route?, onChange: (Route?) -> Unit) {
    Text(stringResource(label), style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (r in Route.entries) FilterChip(route == r, { onChange(if (route == r) null else r) }, label = { Text(stringResource(r.label)) })
    }
}

/** Corrects a recorded dose. A new date also proposes the point of the induction anew. */
@Composable
private fun DoseDialog(d: Dose, log: DoseCore.Log, onDismiss: () -> Unit, onDelete: () -> Unit, onSave: (Dose) -> Unit) {
    var x by rememberSaveable { mutableStateOf(d) }; var pick by remember { mutableStateOf(false) }
    val leave = rememberLeave(x != d, onDismiss)
    if (!pick) AlertDialog(onDismissRequest = leave, title = { Text(stringResource(R.string.dose_edit)) },
        text = {
            LeaveColumn(leave) {
                OutlinedButton({ pick = true }) { Text(stringResource(R.string.reminder_date) + ": " + DATE_LONG.format(x.date)) }
                if (log.plan?.scheduled == true || x.extra) SwitchRow(x.extra, stringResource(R.string.dose_extra)) { on -> x = log.dated(x.copy(extra = on), x.date).copy(route = x.route) }
                if (!x.extra) log.plan?.induction?.let { i ->
                    val taken = log.doses.filter { it.id != d.id }.mapNotNullTo(HashSet()) { it.point }
                    Text(stringResource(R.string.scheme_title), style = MaterialTheme.typography.bodyMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (w in i.weeks) if (w !in taken || w == x.point) FilterChip(x.point == w, { x = x.copy(point = w) }, label = { Text(stringResource(R.string.scheme_week, w)) })
                        FilterChip(x.point == null, { x = x.copy(point = null) }, label = { Text(stringResource(R.string.scheme_no_point)) })
                    }
                }
                RouteChips(R.string.route_label, x.route) { x = x.copy(route = it) }
                TextButton(onDelete) { Text(stringResource(R.string.flare_delete), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton({ onSave(x) }) { Text(stringResource(R.string.flare_save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.flare_cancel)) } })
    if (pick) PastDatePicker(x.date, { pick = false }) { x = if (it == d.date) x.copy(date = it, point = d.point) else x.copy(date = it, point = log.dated(x, it).point) }
}

private enum class Rhythm(@StringRes val label: Int, val unit: RepeatUnit?, val max: Int) {
    DAYS(R.string.repeat_days, RepeatUnit.DAYS, Repeat.MAX), WEEKS(R.string.repeat_weeks, RepeatUnit.WEEKS, Repeat.MAX), MONTHS(R.string.repeat_months, RepeatUnit.MONTHS, Repeat.MAX),
    PER_DAY(R.string.rhythm_times, null, DosePlan.MAX_PER_DAY), PER_WEEK(R.string.rhythm_times_week, null, 7)
}

@Composable
fun rememberPlanInput(old: DosePlan, doses: List<Dose>): PlanInput =
    androidx.compose.runtime.saveable.rememberSaveable(saver = PlanInput.saver(old, doses)) { PlanInput(old, doses) }

/** What is entered about the plan while a medication is edited. Nothing is preset by medication. */
class PlanInput(private val old: DosePlan, private val doses: List<Dose>) {
    private var kind by mutableStateOf(when {
        !old.every.on || old.daily -> Rhythm.PER_DAY
        old.days.isNotEmpty() -> Rhythm.PER_WEEK
        else -> Rhythm.entries.firstOrNull { it.unit == old.every.unit } ?: Rhythm.MONTHS
    })
    private var n by mutableStateOf(when { !old.every.on -> ""; old.daily -> old.perDay.toString(); old.days.isNotEmpty() -> old.days.size.toString()
        old.every.unit == RepeatUnit.YEARS -> (old.every.n * 12).toString(); else -> old.every.n.toString() })
    private var days by mutableStateOf(old.days)
    private var induction by mutableStateOf(old.induction != null)
    private var list by mutableStateOf(old.induction?.weeks?.joinToString(", ") ?: "")
    private var then by mutableStateOf(old.induction?.then?.toString() ?: "")
    private var first by mutableStateOf(old.induction?.route)
    private var from by mutableStateOf(old.induction?.start)
    private var remind by mutableStateOf(old.remind)
    private var calendar by mutableStateOf(old.calendar)
    private var times by mutableStateOf(old.times)

    private fun save(): ArrayList<Any?> = arrayListOf(kind, n, HashSet(days), induction, list, first, from, remind, calendar, ArrayList(times), then)
    /** All input as text, to see whether something was changed. */
    val entered: String get() = save().also { it[2] = days.sorted() }.toString()
    @Suppress("UNCHECKED_CAST")
    private fun restore(l: List<Any?>) = apply {
        kind = l[0] as Rhythm; n = l[1] as String; days = l[2] as Set<DayOfWeek>; induction = l[3] as Boolean; list = l[4] as String
        first = l[5] as Route?; from = l[6] as LocalDate?; remind = l[7] as Boolean; calendar = l[8] as Boolean; times = l[9] as List<LocalTime>; then = l.getOrNull(10) as String? ?: ""
    }
    companion object {
        /** Keeps the input when Android ends the app in the background. */
        fun saver(old: DosePlan, doses: List<Dose>): androidx.compose.runtime.saveable.Saver<PlanInput, ArrayList<Any?>> =
            androidx.compose.runtime.saveable.Saver({ it.save() }, { PlanInput(old, doses).restore(it) })
    }

    private val number get() = n.toIntOrNull()?.takeIf { it in 1..kind.max }

    private fun thenBad(weeks: List<Int>) = number != null && then.isNotEmpty() && then.toIntOrNull()?.let { it > (weeks.lastOrNull() ?: 0) && it <= Repeat.MAX } != true

    /** null while something is not usable. [start] of the medication = first dose of the induction unless another day is chosen. */
    fun plan(route: Route?, start: LocalDate): DosePlan? {
        val k = number; if (k == null && n.isNotEmpty()) return null
        val (weeks, problem) = Induction.parse(list); if (induction && (problem != null || thenBad(weeks))) return null
        val every = when { k == null -> Repeat(); kind == Rhythm.PER_DAY -> Repeat(1, RepeatUnit.DAYS); kind == Rhythm.PER_WEEK -> DosePlan.WEEKLY; else -> Repeat(k, kind.unit!!) }
        return old.copy(route = route, every = every, perDay = if (k != null && kind == Rhythm.PER_DAY) k else 1, days = if (k != null && kind == Rhythm.PER_WEEK) days else emptySet(),
            induction = if (induction) Induction(from ?: start, weeks, first, then.toIntOrNull()?.takeIf { k != null }) else null, times = times).let { it.copy(remind = remind && it.scheduled, calendar = calendar && it.dated) }
    }

    /** „every 2 weeks“, „twice a week“: a number and what it counts. */
    @Composable
    fun Frequency(start: LocalDate) {
        fun set(text: String, r: Rhythm) {
            if (r == Rhythm.PER_WEEK && (text != n || r != kind)) days = DosePlan.spread(start.dayOfWeek, text.toIntOrNull()?.takeIf { it <= 7 } ?: 0)
            n = text; kind = r
        }
        val bad = n.isNotEmpty() && number == null
        OutlinedTextField(n, { t -> set(t.filter { it.isDigit() }.take(3), kind) }, Modifier.fillMaxWidth(), singleLine = true, isError = bad, label = { Text(stringResource(R.string.rhythm_label)) },
            prefix = if (kind.unit == null) null else ({ Text(stringResource(R.string.rhythm_every) + " ") }),
            supportingText = if (bad) ({ Text(stringResource(R.string.rhythm_times_hint, kind.max)) }) else null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (r in Rhythm.entries) FilterChip(kind == r, { set(n, r) }, label = { Text(stringResource(r.label)) }) }
        if (kind == Rhythm.PER_WEEK && number != null) {
            Text(stringResource(R.string.rhythm_weekdays), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (d in DayOfWeek.entries) FilterChip(d in days, { days = if (d in days) days - d else days + d; n = if (days.isEmpty()) "" else days.size.toString() }, label = { Text(d.short()) })
            }
        }
    }

    /** Only offered where it is usual, for injections and infusions. */
    @Composable
    fun InductionFields(route: Route?, start: LocalDate, end: LocalDate?) {
        if (!induction && route != Route.SC && route != Route.IV) return
        SwitchRow(induction, stringResource(R.string.scheme_switch)) { induction = it }
        if (!induction) return
        val bad = Induction.parse(list).second?.takeIf { list.isNotBlank() }
        OutlinedTextField(list, { list = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.scheme_label)) },
            isError = bad != null, supportingText = { Text(stringResource(bad?.text ?: R.string.scheme_example)) })
        // Only of use with a rhythm afterwards
        if (number != null) {
            val wrong = bad == null && list.isNotBlank() && thenBad(Induction.parse(list).first)
            OutlinedTextField(then, { t -> then = t.filter { it.isDigit() }.take(3) }, Modifier.fillMaxWidth(), singleLine = true, label = { Text(stringResource(R.string.scheme_then)) }, isError = wrong,
                supportingText = { Text(stringResource(if (wrong) R.string.scheme_then_bad else R.string.scheme_then_hint)) }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        DateButton(stringResource(R.string.scheme_start), from ?: start) { from = it }
        RouteChips(R.string.route_induction, first) { first = it }
        val new = plan(route, start) ?: return
        val p = DoseCore.preview(new, doses, end, new.induction!!.weeks.size + 2)
        if (p.isNotEmpty()) Text(stringResource(R.string.dose_preview), style = MaterialTheme.typography.bodyMedium)
        for (x in p) Text("• " + DATE_LONG.format(x.date) + if (x.point == null) "" else " · " + stringResource(R.string.scheme_week, x.point), style = MaterialTheme.typography.bodyMedium)
    }

    @Composable
    fun ReminderFields(route: Route?, start: LocalDate) {
        val p = plan(route, start)?.takeIf { it.scheduled } ?: return
        SwitchRow(remind, stringResource(R.string.dose_remind)) { remind = it }
        if (p.dated) SwitchRow(calendar, stringResource(R.string.calendar_enter)) { calendar = it }
        if (remind || calendar && p.dated) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val clock = p.clock
            clock.forEachIndexed { k, time -> TimeButton(stringResource(R.string.reminder_time) + if (clock.size > 1) " ${k + 1}" else "", time) { t -> times = clock.toMutableList().also { it[k] = t } } }
        }
    }
}

@Composable
private fun InductionPoints(log: DoseCore.Log) {
    val today = LocalDate.now(); if (log.points.isEmpty()) return
    Text(stringResource(R.string.scheme_title) + (log.plan?.induction?.route?.let { ": " + stringResource(it.label) } ?: ""), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
    for (x in log.points) Text(stringResource(R.string.scheme_week, x.week) + ": " + when {
        x.given == null && x.planned.isBefore(today) -> stringResource(R.string.scheme_missing, DATE_LONG.format(x.planned))
        x.given == null -> stringResource(R.string.scheme_planned, DATE_LONG.format(x.planned))
        x.given.date == x.planned -> stringResource(R.string.scheme_given, DATE_LONG.format(x.planned))
        else -> stringResource(R.string.scheme_given_other, DATE_LONG.format(x.given.date), DATE_LONG.format(x.planned))
    }, style = MaterialTheme.typography.bodyMedium)
}

/** Plan and all recorded doses of one medication. The plan is changed together with the medication. */
@Composable
fun DoseScreen(target: DoseTarget, meds: List<Med>, onBack: () -> Unit) {
    BackHandler(onBack = onBack)
    val ctx = LocalContext.current; val scope = rememberCoroutineScope(); val snack = remember { SnackbarHostState() }; val given = remember { JustGiven() }
    val med = target.med
    val log = if (med != null) DoseLog.log(ctx, med, meds) else DoseCore.log(target.planId, DoseLog.plans.entries(ctx), DoseLog.doses.entries(ctx))
    var assign by remember { mutableStateOf(false) }; var pick by remember { mutableStateOf<Boolean?>(null) }   // value: outside the plan
    var edit by rememberSaveable { mutableStateOf<Dose?>(null) }
    fun say(e: UiText) { scope.launch { snack.showSnackbar(e.resolveNested(ctx), duration = SnackbarDuration.Long) } }
    fun remove(d: Dose) {
        val e = DoseLog.doses.delete(ctx, d.id)
        if (e != null) say(e) else scope.launch {
            if (snack.showSnackbar(ctx.getString(R.string.dose_deleted), ctx.getString(R.string.flare_undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed)
                DoseLog.doses.undoDelete(ctx, d.id)?.let(::say)
        }
    }
    Scaffold(
        topBar = { TopAppBar(title = { Text(stringResource(R.string.dose_of, med?.name ?: DoseLog.name(ctx, target.planId)), modifier = Modifier.asHeading()) },
            navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.flare_back)) } }) },
        snackbarHost = { Column { JustGivenBar(given, ::say); SnackbarHost(snack) } },
    ) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 120.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (l in listOf(DoseLog.plans, DoseLog.doses)) l.core(ctx).loadError?.let { e -> item { Text(e.text(), color = MaterialTheme.colorScheme.error) } }
            if (med == null) item {
                Text(stringResource(R.string.dose_orphan)); if (meds.isNotEmpty()) TextButton({ assign = true }) { Text(stringResource(R.string.dose_assign)) }
            } else item {
                val plan = log.plan
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (plan?.every?.on == true) RhythmText(plan, MaterialTheme.typography.titleMedium)
                    plan?.route?.let { Text(stringResource(it.label), style = MaterialTheme.typography.bodyMedium) }
                    InductionPoints(log)
                    DoseDates(log, med)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GivenButton(med, meds, log, given, ::say)
                        TextButton({ pick = false }) { Text(stringResource(R.string.dose_other_day)) }
                        if (plan?.scheduled == true) TextButton({ pick = true }) { Text(stringResource(R.string.dose_extra)) }
                        AppointmentButton(med, meds, log, ::say)
                    }
                    if (plan != null && plan.scheduled) {
                        Text(stringResource(R.string.dose_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (plan.remind) NotificationCard()
                    }
                }
            }
            items(log.doses, key = { it.id }) { d ->
                Card(Modifier.fillMaxWidth()) { EntryItem({ edit = d }, { remove(d) }) {
                    Column(Modifier.fillMaxWidth().padding(12.dp)) {
                        Text(DATE_LONG.format(d.date), style = MaterialTheme.typography.titleMedium)
                        // Only what differs from the plan
                        if (d.extra) Text(stringResource(R.string.dose_extra), style = MaterialTheme.typography.bodyMedium)
                        if (d.route != null && d.route != log.plan?.routeAt(d.point)) Text(stringResource(d.route.label), style = MaterialTheme.typography.bodyMedium)
                    }
                } }
            }
        }
    }
    pick?.let { extra -> if (med != null) PastDatePicker(LocalDate.now(), { pick = null }) { x -> val (d, e) = DoseLog.give(ctx, med, meds, x, extra); given.set(d); e?.let(::say) } }
    edit?.let { d ->
        DoseDialog(d, log, { edit = null }, {
            edit = null; remove(d)
        }) { n -> DoseLog.doses.put(ctx, n)?.let(::say); edit = null }
    }
    if (assign) AlertDialog({ assign = false }, title = { Text(stringResource(R.string.dose_assign)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            for (m in meds) TextButton({ val e = DoseLog.assign(ctx, target.planId, m, meds); assign = false; if (e != null) say(e) else onBack() }) { Text(m.name + " · " + DATE_LONG.format(m.start)) }
        } },
        confirmButton = { TextButton({ assign = false }) { Text(stringResource(R.string.flare_cancel)) } })
}

/** Days on which the substance measured by this parameter was given; empty for everything that is not a drug level. */
@Composable
fun rememberDoseDays(s: LabSeries, therapies: List<Therapy>): List<LocalDate> {
    val ctx = LocalContext.current; TherapyRepo.core(ctx)
    val own = TherapyRepo.entries; val plans = DoseLog.plans.entries(ctx); val doses = DoseLog.doses.entries(ctx)
    return remember(s, therapies, own, plans, doses) { DrugLevel.doseDays(s.name, Med.all(therapies, own), plans, doses) }
}

@Composable
fun SinceDoseText(sample: LocalDate, doseDays: List<LocalDate>) {
    val s = DrugLevel.since(sample, doseDays) ?: return
    Text(when {
        s.days == null -> stringResource(R.string.dose_level_same_day)
        s.sameDay -> stringResource(R.string.dose_level_same_day) + " " + pluralStringResource(R.plurals.dose_level_previous, s.days, s.days)
        else -> stringResource(R.string.dose_level_since, s.days)
    })
}
