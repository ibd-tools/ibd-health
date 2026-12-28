package io.github.ibd_tools.ibdhealth

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import org.json.JSONObject
import java.time.LocalDate

/**
 * Fatigue of one day in five steps, 0 (none) to 4. The ID comes from the day, so that two devices or a backup never lead to two values
 * for one day. Older entries of the category [CATEGORY] have intensities from 1 to 3: they stay as they are and are never converted.
 */
data class FatigueEntry(
    override val id: String, val day: LocalDate, val level: Int, override val modified: Long, override val deleted: Boolean = false,
) : Stamped {
    override fun emptied() = FatigueEntry(id, LocalDate.EPOCH, 0, modified, true)
}

object Fatigue {
    const val FILE = "fatigue.json"
    /** Stored name of the symptom, see [StoolDefaults.SYMPTOM_CATEGORIES]. */
    const val CATEGORY = "Müdigkeit"
    val LEVELS = 0..4

    fun id(day: LocalDate) = "fatigue-$day"
    fun of(day: LocalDate, level: Int) = FatigueEntry(id(day), day, level.also { require(it in LEVELS) { "0–4" } }, 0)

    fun toJson(e: FatigueEntry): JSONObject = JSONObject().put("id", e.id).put("day", e.day.toString()).put("l", e.level).put("m", e.modified).put("d", e.deleted)
    fun fromJson(o: JSONObject) = FatigueEntry(o.getString("id"), LocalDate.parse(o.getString("day")),
        o.getInt("l").also { require(it in LEVELS) { "0–4" } }, o.getLong("m"), o.optBoolean("d"))

    val LIST: ExtraList<FatigueEntry> = ExtraList(FILE, R.string.fatigue_scale, ::fromJson, ::toJson, { it.day.toEpochDay() },
        { e, m, d -> e.copy(modified = m, deleted = d) }, { c, e -> c.getString(R.string.fatigue_scale) + ": " + c.getString(levelRes(e.level)) to DATE_LONG.format(e.day) })

    /** Recorded values; a day that is missing here was not recorded. */
    fun perDay(l: List<FatigueEntry>): Map<LocalDate, Int> = l.filter { !it.deleted }.sortedBy { it.modified }.associate { it.day to it.level }
    /**
     * For figures and charts: days marked as symptom-free count as 0 from the first value on; before that, nobody was asked about fatigue.
     * Every other day without a value stays open.
     */
    fun counted(l: List<FatigueEntry>, free: Set<LocalDate>): Map<LocalDate, Int> {
        val own = perDay(l); val first = own.keys.minOrNull() ?: return emptyMap()
        return free.filter { !it.isBefore(first) }.associateWith { 0 } + own
    }
    /** Days with fatigue. 0 says that there was none and is no complaint. */
    fun daysWith(l: List<FatigueEntry>): Set<LocalDate> = perDay(l).filterValues { it > 0 }.keys

    @StringRes fun levelRes(level: Int) = when (level) {
        0 -> R.string.fatigue_0; 1 -> R.string.fatigue_1; 2 -> R.string.fatigue_2; 3 -> R.string.fatigue_3; else -> R.string.fatigue_4
    }

    /** Figures for the PDF: days with a value, how many of them without fatigue, mean and highest value. */
    data class Summary(val days: Int, val none: Int, val mean: Double, val max: Int)
    fun summary(l: List<FatigueEntry>, from: LocalDate, to: LocalDate, free: Set<LocalDate>): Summary? {
        val v = counted(l, free).filterKeys { !it.isBefore(from) && !it.isAfter(to) }.values
        return if (v.isEmpty()) null else Summary(v.size, v.count { it == 0 }, v.average(), v.max())
    }
}

/** The five steps in one row; tapping the chosen one again takes it back if [clearable]. With very large fonts the words need chips that wrap. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FatigueChips(level: Int?, clearable: Boolean, name: String, onChange: (Int?) -> Unit) {
    val ctx = LocalContext.current
    fun change(k: Int) = onChange(if (level == k && clearable) null else k)
    if (LocalDensity.current.fontScale <= 1.3f) StepRow(Fatigue.LEVELS.toList(), level, { "$name: ${ctx.getString(Fatigue.levelRes(it))}" },
        { ctx.getString(Fatigue.levelRes(it)).substringAfter(' ') }, ::change)
    else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (k in Fatigue.LEVELS) {
            val text = stringResource(Fatigue.levelRes(k))
            FilterChip(level == k, { change(k) }, label = { Text(text) }, modifier = Modifier.semantics { contentDescription = "$name: $text" })
        }
    }
}

/** One value for one day. [initial]: change this one, its day stays; null: a new one, today at first. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FatigueDialog(initial: FatigueEntry?, known: Map<LocalDate, Int>, onDismiss: () -> Unit, onDelete: (() -> Unit)?, onSave: (LocalDate, Int) -> Unit) {
    var day by rememberSaveable { mutableStateOf(initial?.day ?: LocalDate.now()) }
    var chosen by rememberSaveable { mutableStateOf<Int?>(null) }
    // A day has only one value: choosing a day that has one shows it
    val level = chosen ?: known[day]
    PickerSwap { AlertDialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.symptom_fatigue)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FatigueChips(level, clearable = false, stringResource(R.string.symptom_fatigue)) { chosen = it }
                FinePrint(stringResource(R.string.fatigue_hint))
                if (initial != null) Text(DATE_LONG.format(day)) else {
                    val today = LocalDate.now(); val yesterday = today.minusDays(1)
                    val pick = pickerOpener { close -> DatePick(day, close) { if (!it.isAfter(LocalDate.now())) day = it } }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(pick) { Text(DATE_LONG.format(day)) }
                        FilterChip(day == yesterday, { day = if (day == yesterday) today else yesterday }, label = { Text(stringResource(R.string.diary_yesterday)) })
                    }
                }
            }
        },
        confirmButton = { TextButton({ if (level != null) onSave(day, level) }, enabled = level != null) { Text(stringResource(R.string.stool_ui_save)) } },
        dismissButton = {
            Row {
                if (onDelete != null) TextButton(onDelete) { Text(stringResource(R.string.stool_ui_delete)) }
                TextButton(onDismiss) { Text(stringResource(R.string.stool_ui_cancel)) }
            }
        },
    ) }
}
