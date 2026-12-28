@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

/** The day whose check-in is to be opened, set by the notification or the button on the symptoms page. */
object CheckInPage { var wanted by mutableStateOf<LocalDate?>(null) }

/**
 * Shows the check-in as a page above everything else, in a window of its own: whatever is open below, also a half-filled form, stays as it is.
 * After saving, the confirmation with „Undo“ appears at the bottom of the app.
 */
@Composable
fun CheckInHost() {
    val ctx = LocalContext.current
    var day by rememberSaveable { mutableStateOf<LocalDate?>(null) }
    var dirty by remember { mutableStateOf(false) }
    val snack = remember { SnackbarHostState() }; val scope = rememberCoroutineScope()
    val wanted = CheckInPage.wanted
    // Another day waits until answers that are not saved yet are saved or given up
    LaunchedEffect(wanted, day, dirty) { if (wanted != null && (day == null || day == wanted || !dirty)) { day = wanted; CheckInPage.wanted = null } }
    Box(Modifier.fillMaxSize(), Alignment.BottomCenter) { SnackbarHost(snack, Modifier.navigationBarsPadding().padding(bottom = 72.dp)) }
    val d = day ?: return
    fun close() { day = null; dirty = false }
    key(d) {
        CheckInForm(d, onDirty = { dirty = it }, onClose = ::close) { undo ->
            close()
            scope.launch {
                snack.currentSnackbarData?.dismiss()
                val r = snack.showSnackbar(ctx.getString(if (undo == null) R.string.checkin_unchanged else R.string.checkin_saved),
                    actionLabel = if (undo == null) null else ctx.getString(R.string.stool_ui_undo), duration = if (undo == null) SnackbarDuration.Short else SnackbarDuration.Long)
                if (r == SnackbarResult.ActionPerformed) undo?.invoke()?.let { snack.showSnackbar(it.resolveNested(ctx), duration = SnackbarDuration.Long) }
            }
        }
    }
}

/** One page for one day. [onSaved] gets the way back, or null if nothing was changed. */
@Composable
private fun CheckInForm(day: LocalDate, onDirty: (Boolean) -> Unit, onClose: () -> Unit, onSaved: (undo: (() -> UiText?)?) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { StoolStore(ctx) }; val today by rememberToday()
    val cats = remember { UserPrefs(ctx).allSymptomCategories }
    val before = rememberSaveable { CheckIn.recorded(day, cats, store.symptoms, Fatigue.LIST.entries(ctx), DayMark.LIST.entries(ctx), store.stools) }
    var draft by rememberSaveable { mutableStateOf(before) }
    var more by rememberSaveable { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<UiText?>(null) }
    val all = remember { cats + before.levels.keys.filter { it !in cats } }
    // Fixed while the page is open, so that no line moves
    val direct = remember { CheckIn.direct(cats, CheckInPrefs.symptoms(ctx), store.symptoms, LocalDate.now()).toSet() + before.levels.keys + listOfNotNull(Fatigue.CATEGORY.takeIf { before.fatigue != null }) }
    val counts = remember { CheckIn.entriesOf(day, store.symptoms).let { l -> all.associateWith { c -> CheckIn.entriesOf(c, l).size } } }
    val found = FindingDays.of(store.stools, emptyList())
    val blocked = CheckIn.blocked(day, store.stools, store.symptoms)
    LaunchedEffect(draft) { onDirty(draft != before); if (draft == before) leaving = false }

    fun save(after: Answers) {
        val to = DiaryCheckIn(ctx, day); val was = Reminders.isChecked(ctx, day)
        val undo = CheckIn.save(before, after, CheckIn.entriesOf(day, store.symptoms), to)
        // All or nothing: what was not written must not look saved, and a second attempt must not add anything twice
        to.errors.firstOrNull()?.let { e -> undo.forEach { it() }; error = e; return }
        Reminders.setChecked(ctx, day, true)
        onSaved(if (undo.isEmpty()) null else ({ undo.forEach { it() }; if (!was) Reminders.setChecked(ctx, day, false); to.errors.firstOrNull() }))
    }
    fun leave() { if (draft == before || leaving) onClose() else leaving = true }

    Dialog(::leave, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        NoDim()
        Scaffold(
            topBar = { TopAppBar(title = { Text(stringResource(R.string.checkin_title), Modifier.asHeading()) },
                navigationIcon = { IconButton(::leave) { Icon(Icons.Filled.Close, stringResource(R.string.screens_close)) } }) },
            bottomBar = {
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp, 8.dp)) {
                        error?.let { Text(it.text(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                        if (leaving) FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(stringResource(R.string.checkin_unsaved), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
                            TextButton(onClose) { Text(stringResource(R.string.doc_discard)) }
                        }
                        Button({ save(draft) }, Modifier.fillMaxWidth(), enabled = !draft.blank || !before.blank) { Text(stringResource(R.string.stool_ui_save)) }
                    }
                }
            },
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).verticalScroll(rememberScrollState()).padding(16.dp, 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val name = when (day) { today -> stringResource(R.string.diary_today); today.minusDays(1) -> stringResource(R.string.diary_yesterday); else -> null }
                Text(listOfNotNull(name, DATE_LONG.format(day)).joinToString(", "), Modifier.asHeading(), style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.checkin_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Column {
                    FilterChip(draft.free, { if (draft.free) draft = draft.copy(free = false) else save(draft.copy(free = true)) }, enabled = !blocked && !draft.complaints,
                        label = { Text(stringResource(R.string.diary_symptom_free)) }, leadingIcon = if (draft.free) ({ Icon(Icons.Filled.Check, null) }) else null)
                    Text(stringResource(R.string.checkin_free_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                @Composable fun row(c: String) = Column {
                    val label = StoolDefaults.label(ctx, c)
                    Text(label, Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
                    if (c == Fatigue.CATEGORY) {
                        FatigueChips(draft.fatigue, clearable = true, label) { l -> draft = draft.copy(fatigue = l, free = draft.free && (l ?: 0) == 0) }
                        FinePrint(stringResource(R.string.fatigue_hint))
                    } else {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(R.string.stool_ui_level_1, R.string.stool_ui_level_2, R.string.stool_ui_level_3).forEachIndexed { i, res ->
                                val on = draft.levels[c] == i + 1; val text = stringResource(res)
                                FilterChip(on, { draft = if (on) draft.copy(levels = draft.levels - c) else draft.copy(levels = draft.levels + (c to i + 1), free = false) },
                                    label = { Text(text) }, modifier = Modifier.semantics { contentDescription = "$label: $text" })
                            }
                        }
                        val n = counts[c] ?: 0
                        if (n > 1) Text(stringResource(R.string.checkin_several, n), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val atStool = when (Finding.of(c)) { Finding.BLOOD -> day in found.blood; Finding.MUCUS -> day in found.mucus; null -> false }
                        if (atStool) Text(stringResource(R.string.checkin_at_stool), style = MaterialTheme.typography.bodySmall)
                    }
                }
                for (c in all) if (c in direct) row(c)
                val rest = all.filter { it !in direct }
                if (rest.isNotEmpty() && !more) TextButton({ more = true }) { Text(stringResource(R.string.checkin_more)) }
                if (more) for (c in rest) row(c)
            }
        }
    }
}

/** Opens the check-in without waiting for the notification; before noon for the day before, like the question itself. */
@Composable
internal fun CheckInButton() {
    val now = LocalDateTime.now(); val day = CheckIn.dayAt(now)
    OutlinedButton({ CheckInPage.wanted = day }) {
        Text(stringResource(R.string.checkin_title) + ": " + stringResource(if (day == now.toLocalDate()) R.string.diary_today else R.string.diary_yesterday))
    }
}

/** Settings of the daily question: off at first; the permission is asked for only when it is switched on. */
@Composable
internal fun CheckInCard() {
    val ctx = LocalContext.current; val request = rememberNotificationRequest()
    var on by remember { mutableStateOf(CheckInPrefs.on(ctx)) }; var time by remember { mutableStateOf(CheckInPrefs.time(ctx)) }
    var chosen by remember { mutableStateOf(CheckInPrefs.symptoms(ctx)) }; var choose by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth()) {
        SwitchRow(on, stringResource(R.string.checkin_setting), Modifier.padding(12.dp), stringResource(R.string.checkin_setting_hint)) { on = it; CheckInPrefs.setOn(ctx, it); if (it) request() }
        if (on) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
            TimeButton(stringResource(R.string.reminder_time), time) { time = it; CheckInPrefs.setTime(ctx, it) }
            Text(stringResource(if (CheckIn.asksDayBefore(time)) R.string.checkin_asks_yesterday else R.string.checkin_asks_today), style = MaterialTheme.typography.bodySmall)
            TextButton({ choose = !choose }) { Text(stringResource(R.string.checkin_choose)) }
            if (choose) {
                val all = remember { UserPrefs(ctx).allSymptomCategories }; val store = remember { StoolStore(ctx) }
                val shown = CheckIn.direct(all, chosen, store.symptoms, LocalDate.now())
                Text(stringResource(R.string.checkin_choose_hint), style = MaterialTheme.typography.bodySmall)
                fun set(l: List<String>?) { chosen = l; CheckInPrefs.setSymptoms(ctx, l) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (c in all) FilterChip(c in shown, { set(if (c in shown) shown - c else shown + c) }, label = { Text(StoolDefaults.label(ctx, c)) },
                        leadingIcon = if (c in shown) ({ Icon(Icons.Filled.Check, null) }) else null)
                }
                TextButton({ set(null) }, enabled = chosen != null) { Text(stringResource(R.string.checkin_auto)) }
            }
        }
    }
}
