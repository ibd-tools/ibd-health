package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** Title of a section: screen readers can jump from one to the next. */
fun Modifier.asHeading(): Modifier = semantics { heading() }

/** Height of at least 48 dp for a tappable line of text, with the text in the middle. */
fun Modifier.tapHeight(): Modifier = heightIn(min = 48.dp).wrapContentHeight(Alignment.CenterVertically)

/** What a screen reader says for a drawing; [actions] stand in for gestures it cannot pass on. */
fun Modifier.drawingText(text: String, actions: List<Pair<String, () -> Unit>> = emptyList()): Modifier = semantics {
    contentDescription = text
    role = Role.Image
    if (actions.isNotEmpty()) customActions = actions.map { (label, run) -> CustomAccessibilityAction(label) { run(); true } }
}

/** First and last day, last, lowest and highest value of a chart in one sentence; null without values. */
@Composable
internal fun chartSummary(values: List<Pair<String, Double>>, name: String? = null, format: (Double) -> String): String? {
    if (values.isEmpty()) return null
    val s = stringResource(R.string.a11y_chart_summary, values.first().first, values.last().first,
        format(values.last().second), format(values.minOf { it.second }), format(values.maxOf { it.second }))
    return if (name.isNullOrEmpty()) s else "$name: $s"
}
