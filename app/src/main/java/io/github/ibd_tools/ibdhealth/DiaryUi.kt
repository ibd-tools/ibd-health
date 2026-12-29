package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import java.time.LocalDate

/** Chip whose selection also shows as a tick, not only as a colour. */
@Composable
private fun TickChip(on: Boolean, label: String, enabled: Boolean = true, onClick: () -> Unit) =
    FilterChip(on, onClick, enabled = enabled, label = { Text(label) }, leadingIcon = if (on) ({ Icon(Icons.Filled.Check, null) }) else null)

/** Marks a day without an entry as recorded, for today and yesterday. Not available on [taken] days, where an entry says otherwise. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DayMarkButtons(kind: String, today: LocalDate, marked: Set<LocalDate>, taken: Set<LocalDate>) {
    val ctx = LocalContext.current
    var error by remember { mutableStateOf<UiText?>(null) }
    Column(Modifier.padding(top = 12.dp)) {
        Text(stringResource(DayMark.labelRes(kind)), Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((day, label) in listOf(today to R.string.diary_today, today.minusDays(1) to R.string.diary_yesterday))
                TickChip(day in marked, stringResource(label), day !in taken) { error = DayMark.set(ctx, day, kind, day !in marked) }
        }
        Text(stringResource(R.string.diary_marks_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        error?.let { Text(it.text(), Modifier.announced(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
internal fun DayMarkRow(kind: String, onRemove: () -> Unit) = Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
    Text(stringResource(DayMark.labelRes(kind)), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
    TextButton(onRemove) { ButtonFor(stringResource(R.string.diary_remove), stringResource(DayMark.labelRes(kind))) }
}

/** The recorded additions as text, only those answered with yes. */
@Composable
internal fun StoolExtras.text(): String = listOfNotNull(
    R.string.diary_night.takeIf { night == true }, R.string.diary_urgent.takeIf { urgent == true }, R.string.diary_late.takeIf { late == true },
).map { stringResource(it) }.joinToString("") { " · $it" }

/** One tick each; without a tick it counts as not recorded, never as "no". */
@Composable
internal fun StoolExtrasFields(x: StoolExtras, onChange: (StoolExtras) -> Unit) {
    @Composable fun field(label: Int, v: Boolean?, set: (Boolean?) -> Unit) =
        Row(Modifier.fillMaxWidth().toggleable(v == true, role = Role.Checkbox) { set(if (it) true else null) }, verticalAlignment = Alignment.CenterVertically) {
            Checkbox(v == true, null, Modifier.padding(12.dp)); Text(stringResource(label))
        }
    field(R.string.diary_night, x.night) { onChange(x.copy(night = it)) }
    field(R.string.diary_urgent, x.urgent) { onChange(x.copy(urgent = it)) }
    field(R.string.diary_late, x.late) { onChange(x.copy(late = it)) }
}
