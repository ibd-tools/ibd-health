@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material3.TextButton
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Top bar of the root tabs: title, actions of the tab, settings always last. */
@Composable
fun RootTopBar(title: String, onSettings: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) =
    TopAppBar(title = { Text(title, Modifier.asHeading()) }, actions = {
        actions()
        IconButton(onSettings) { Icon(Icons.Filled.Settings, stringResource(R.string.tabs_ui_settings)) }
    })

/** Entry of a list: a tap opens it, holding it shows a cross that deletes it, and another tap hides the cross. [onDelete] null: cannot be deleted here. */
@Composable
fun EntryItem(onClick: () -> Unit, onDelete: (() -> Unit)?, modifier: Modifier = Modifier, onClickLabel: String? = null, content: @Composable () -> Unit) {
    var armed by remember { mutableStateOf(false) }
    val delete = stringResource(R.string.flare_delete)
    // The cross lies on top, so that nothing moves
    Box(modifier.fillMaxWidth().combinedClickable(onClickLabel = onClickLabel, onLongClickLabel = if (onDelete != null) delete else null,
        onLongClick = if (onDelete != null) ({ armed = true }) else null) { if (armed) armed = false else onClick() }
        .semantics { if (onDelete != null) customActions = listOf(CustomAccessibilityAction(delete) { onDelete(); true }) }) {
        content()
        // Small to look at, but the whole corner reacts; it takes the size of the entry, so that a low row does not grow
        if (armed && onDelete != null) Box(Modifier.matchParentSize()) {
            Box(Modifier.align(Alignment.TopEnd).size(48.dp).clickable(onClickLabel = delete, role = Role.Button) { armed = false; onDelete() }.padding(6.dp), Alignment.TopEnd) {
                Icon(Icons.Filled.Close, delete, Modifier.size(22.dp).background(MaterialTheme.colorScheme.error, CircleShape).padding(4.dp), MaterialTheme.colorScheme.onError)
            }
        }
    }
}

/** Checkbox with label; the whole row reacts, not only the box. */
@Composable
fun CheckRow(checked: Boolean, label: String, modifier: Modifier = Modifier, enabled: Boolean = true,
             style: TextStyle = MaterialTheme.typography.bodyMedium, onChange: (Boolean) -> Unit) =
    Row(modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked, null, Modifier.padding(12.dp), enabled = enabled); Text(label, style = style)
    }

/** Small print such as „no diagnosis“: always there, below what it is about, but quieter than it. Warnings about emergencies do not belong here. */
@Composable
fun FinePrint(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.labelSmall.copy(fontStyle = FontStyle.Italic, lineHeight = MaterialTheme.typography.labelSmall.fontSize * 1.25f),
        color = MaterialTheme.colorScheme.onSurfaceVariant)

/** Setting with a switch at the end; the whole row reacts. [below] is for further lines under the hint. */
@Composable
fun SwitchRow(checked: Boolean, title: String, modifier: Modifier = Modifier, hint: String? = null,
              style: TextStyle = MaterialTheme.typography.bodyLarge, below: @Composable () -> Unit = {}, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange).then(modifier), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = style)
            hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            below()
        }
        Switch(checked, null)
    }

private typealias Picker = @Composable (close: () -> Unit) -> Unit

class PickerHost { internal var picker by mutableStateOf<Picker?>(null) }

private val LocalPickerHost = compositionLocalOf<PickerHost?> { null }

/**
 * Dialogs never lie on top of each other: while a picker opened with [pickerOpener] inside [dialog] is open, it takes the
 * place of the dialog. Values entered in the dialog must therefore be remembered outside of [dialog].
 */
@Composable
fun PickerSwap(dialog: @Composable () -> Unit) {
    val host = remember { PickerHost() }
    val picker = host.picker
    if (picker != null) picker { host.picker = null }
    else CompositionLocalProvider(LocalPickerHost provides host, content = dialog)
}

/** Returns the function that opens [picker]: in place of the surrounding [PickerSwap] dialog, or on its own on a screen. */
@Composable
fun pickerOpener(picker: @Composable (close: () -> Unit) -> Unit): () -> Unit {
    val host = LocalPickerHost.current
    var open by remember { mutableStateOf(false) }
    if (open) picker { open = false }
    return { if (host != null) host.picker = picker else open = true }
}

/** Inside a dialog that fills the screen: not dimming what is behind it, otherwise the system bars turn grey or their icons white on white. */
@Composable
fun NoDim() {
    val window = (androidx.compose.ui.platform.LocalView.current.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window
    androidx.compose.runtime.SideEffect { window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) }
}

/**
 * Steps of a scale in one row over the full width, however narrow the dialog is; chips would wrap. [said]: for screen readers, [word]: small
 * below the number. Tapping the chosen step again calls [onChange] as well.
 */
@Composable
fun StepRow(steps: List<Int>, chosen: Int?, said: (Int) -> String, word: ((Int) -> String)? = null, onChange: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(IntrinsicSize.Min).selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (k in steps) {
            val on = k == chosen; val shape = RoundedCornerShape(8.dp); val color = if (on) cs.onPrimary else cs.onSurface; val text = said(k)
            Column(Modifier.weight(1f).fillMaxHeight().heightIn(min = 48.dp).clip(shape).background(if (on) cs.primary else Color.Transparent)
                .border(1.dp, if (on) cs.primary else cs.outline, shape).selectable(on, role = Role.RadioButton) { onChange(k) }
                .semantics { contentDescription = text }.padding(2.dp, 4.dp), Arrangement.Center, Alignment.CenterHorizontally) {
                Text("$k", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium, color = color)
                if (word != null) Text(word(k), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelSmall, color = color, textAlign = TextAlign.Center)
            }
        }
    }
}

/**
 * Closes a dialog, but asks inside it first if something was entered: the back gesture must not lose the input. A second one, or „Discard“,
 * closes it. For [onDismissRequest]; a „Cancel“ button says what it does and needs no question. Show the content in [LeaveColumn].
 */
class Leave internal constructor(private val dirty: Boolean, private val asked: MutableState<Boolean>, internal val close: () -> Unit) : () -> Unit {
    internal val asking get() = dirty && asked.value
    override fun invoke() { if (!dirty || asked.value) close() else asked.value = true }
}

@Composable
fun rememberLeave(dirty: Boolean, close: () -> Unit): Leave {
    val asked = remember { mutableStateOf(false) }
    LaunchedEffect(dirty) { if (!dirty) asked.value = false }
    return Leave(dirty, asked, close)
}

/** True once one of [values] is no longer as it was when the dialog opened. Compared as text, which also survives a restart by Android. */
@Composable
fun rememberChanged(vararg values: Any?): Boolean {
    val now = values.contentToString()
    return rememberSaveable { now } != now
}

/** Content of a dialog that scrolls, with the question of [leave] always visible below it. */
@Composable
fun LeaveColumn(leave: Leave, spacing: Dp = 8.dp, content: @Composable ColumnScope.() -> Unit) = Column {
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), Arrangement.spacedBy(spacing), content = content)
    LeaveQuestion(leave)
}

@Composable
fun LeaveQuestion(leave: Leave) {
    if (leave.asking) FlowRow(itemVerticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.checkin_unsaved), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodyMedium)
        TextButton(leave.close) { Text(stringResource(R.string.doc_discard)) }
    }
}
