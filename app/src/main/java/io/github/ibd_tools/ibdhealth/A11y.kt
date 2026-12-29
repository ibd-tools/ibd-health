package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Text
import androidx.compose.material3.MaterialTheme
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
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

/** Read as one piece: one swipe instead of one for each text. Buttons inside stay on their own. */
fun Modifier.asOneBlock(): Modifier = semantics(mergeDescendants = true) {}

/** Read out as soon as it appears or changes, wherever the reader is at that moment: for errors and other short messages. */
fun Modifier.announced(): Modifier = semantics { liveRegion = LiveRegionMode.Polite }

/** Not there for screen readers, because something next to it says the same in one piece: single cells of a table, numbers on an axis. */
fun Modifier.unspoken(): Modifier = clearAndSetSemantics {}

/** A button of which there are several on the screen, such as „Restore“: says to what it belongs. */
@Composable
internal fun ButtonFor(label: String, what: String) = Text(label, Modifier.clearAndSetSemantics { contentDescription = "$label: $what" })

/** Entry of a legend. Only the square has the colour: as text many of them would be too faint, and a screen reader would say „black square“. */
@Composable
internal fun LegendEntry(color: Color, label: String, modifier: Modifier = Modifier, style: TextStyle = MaterialTheme.typography.labelMedium) =
    Text(buildAnnotatedString { withStyle(SpanStyle(color = color)) { append("■ ") }; append(label) }, modifier.semantics { contentDescription = label }, style = style)

/** Arrow of a change in words. */
@StringRes
internal fun arrowWord(z: Double): Int = if (kotlin.math.abs(z) < 0.3) R.string.a11y_level else if (z > 0) R.string.a11y_rising else R.string.a11y_falling

/** Shape of a series of values, as somebody looking at the chart would sum it up. */
internal object ChartCourse {
    /** Up to this many values are read out one by one. */
    const val LISTED = 5
    /** Changes smaller than this share of the span between lowest and highest value count as level. */
    private const val LEVEL = 0.25
    enum class Step(@StringRes val word: Int) { UP(R.string.a11y_rising), DOWN(R.string.a11y_falling), LEVEL(R.string.a11y_level) }
    /** One step, or two if the direction changes; medians of the first, middle and last third of the values. */
    data class Course(val steps: List<Step>, val medians: List<Double>)

    /** [v] in order of time; null for so few values that they are read out anyway. */
    fun of(v: List<Double>): Course? {
        if (v.size <= LISTED) return null
        val m = (0..2).map { Stats.median(v.subList(it * v.size / 3, (it + 1) * v.size / 3)) }
        val band = (v.max() - v.min()) * LEVEL
        fun step(a: Double, b: Double) = if (b - a > band) Step.UP else if (a - b > band) Step.DOWN else Step.LEVEL
        val first = step(m[0], m[1]); val second = step(m[1], m[2])
        // Two small steps in the same direction can add up to a clear one
        return Course(if (first != second) listOf(first, second) else listOf(if (first == Step.LEVEL) step(m[0], m[2]) else first), m)
    }
}

/** The course in one or two sentences; null for few values. */
@Composable
internal fun courseText(values: List<Double>, format: (Double) -> String): String? {
    val c = ChartCourse.of(values) ?: return null
    val words = c.steps.map { stringResource(it.word) }
    val shape = if (words.size == 1) words[0] else stringResource(R.string.a11y_first_then, words[0], words[1])
    return stringResource(R.string.a11y_course, shape, format(c.medians[0]), format(c.medians[1]), format(c.medians[2]))
}

/** Reference range in words; null without limits. */
@Composable
internal fun referenceText(low: String?, high: String?): String? = when {
    low != null && high != null -> stringResource(R.string.a11y_reference, low, high)
    high != null -> stringResource(R.string.a11y_reference_up_to, high)
    low != null -> stringResource(R.string.a11y_reference_from, low)
    else -> null
}

/**
 * What a chart shows, in sentences; null without values. [values] in order of time, each with its day or period.
 * Few values are read out one by one, otherwise period, last, lowest and highest value and with [course] the shape.
 */
@Composable
internal fun chartSummary(values: List<Pair<String, Double>>, name: String? = null, course: Boolean = true, format: (Double) -> String): String? {
    if (values.isEmpty()) return null
    val s = if (course && values.size <= ChartCourse.LISTED) values.joinToString("; ", postfix = ".") { "${it.first}: ${format(it.second)}" } else {
        val low = values.minBy { it.second }; val high = values.maxBy { it.second }
        val sum = stringResource(R.string.a11y_chart_summary, values.first().first, values.last().first,
            format(values.last().second), format(low.second), low.first, format(high.second), high.first)
        listOfNotNull(sum, if (course) courseText(values.map { it.second }, format) else null).joinToString(" ")
    }
    return if (name.isNullOrEmpty()) s else "$name: $s"
}

/** Whether a lab value is above, below or otherwise outside its range, in words; null if it is not marked. */
@StringRes
internal fun outsideWord(p: LabPoint): Int? = when (abnormalMark(p)) {
    "" -> null
    "↑", "H", "HH" -> R.string.a11y_above
    "↓", "L", "LL" -> R.string.a11y_below
    else -> R.string.screens_outside_reference
}

/** Chart of a lab value: [points] are the visible ones with a value, in order of time. */
@Composable
internal fun labChartText(series: LabSeries, points: List<LabPoint>): String {
    val last = points.lastOrNull() ?: return stringResource(R.string.chart_no_values_in_range)
    @Composable fun said(p: LabPoint) = listOfNotNull("${p.shown} ${series.shownUnit}".trim(), outsideWord(p)?.let { stringResource(it) }).joinToString(", ")
    val out = ArrayList<String>()
    out += pluralStringResource(R.plurals.chart_description, points.size, points.size, displayName(series), said(last), last.date.format(DATE_LONG)) + "."
    val ref = series.latestRef
    (referenceText(ref?.refLow?.let(::fmtShown), ref?.refHigh?.let(::fmtShown)) ?: stringResource(R.string.a11y_reference_none)).let { out += it }
    if (points.size in 2..ChartCourse.LISTED) {
        val all = ArrayList<String>()
        for (p in points) all += "${p.date.format(DATE_LONG)}: ${said(p)}"
        out += all.joinToString("; ", postfix = ".")
    } else if (points.size > 1) {
        val low = points.minBy { it.value!! }; val high = points.maxBy { it.value!! }
        out += stringResource(R.string.a11y_lowest_highest, low.shown, low.date.format(DATE_LONG), high.shown, high.date.format(DATE_LONG))
        val outside = points.count { it.abnormal }
        if (ref != null || outside > 0) out += stringResource(R.string.a11y_outside_count, outside, points.size)
        courseText(points.map { it.value!! }) { sig(it) }?.let { out += it }
    }
    return out.joinToString(" ")
}
