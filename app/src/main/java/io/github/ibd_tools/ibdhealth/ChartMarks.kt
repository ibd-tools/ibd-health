package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import android.content.Context
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import kotlin.math.abs

/** Flares (strip below the axis) and reports (mark on the axis, a tap opens it) on the time axis of the charts. */
class ChartMarks(val flares: List<Flare>, val reports: List<DocEntry>, val today: LocalDate, val onReport: (String) -> Unit) {
    fun reportsOnly() = ChartMarks(emptyList(), reports, today, onReport)

    /** The report whose mark is closest to [x], at most [reach] away. */
    fun reportAt(x: Float, reach: Float, xOf: (LocalDate) -> Float): DocEntry? =
        reports.minByOrNull { abs(xOf(it.date) - x) }?.takeIf { abs(xOf(it.date) - x) <= reach }

    companion object {
        const val K = "chart_marks"
        private var state by mutableStateOf<Boolean?>(null)
        private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("ui", Context.MODE_PRIVATE)
        fun on(ctx: Context): Boolean = state ?: prefs(ctx).getBoolean(K, true)
        fun set(ctx: Context, v: Boolean) { prefs(ctx).edit().putBoolean(K, v).apply(); state = v }
    }
}

/** null = switched off. */
val LocalChartMarks = staticCompositionLocalOf<ChartMarks?> { null }

class MarkColors(val flare: Color, val report: Color, val ring: Color)

@Composable
fun markColors() = MaterialTheme.colorScheme.let { MarkColors(it.secondary, it.tertiary, it.surface) }

/** Draws the marks at the axis at y = [bottom]; days outside [from]..[to] are left out. */
internal fun DrawScope.drawMarks(m: ChartMarks, c: MarkColors, left: Float, right: Float, bottom: Float, from: LocalDate, to: LocalDate, xOf: (LocalDate) -> Float) {
    for (f in m.flares) {
        if (f.start.isAfter(to) || f.effectiveEnd(m.today).isBefore(from)) continue
        val a = xOf(f.start).coerceIn(left, right); val b = xOf(f.effectiveEnd(m.today).plusDays(1)).coerceIn(left, right)
        if (b > a) drawRect(c.flare, Offset(a, bottom + 0.5.dp.toPx()), Size(b - a, 3.dp.toPx()))
    }
    val r = 4.5.dp.toPx(); val cy = bottom - 5.dp.toPx()
    for (d in m.reports) {
        if (d.date.isBefore(from) || d.date.isAfter(to)) continue
        val x = xOf(d.date)
        val p = Path().apply { moveTo(x, cy - r); lineTo(x + r, cy); lineTo(x, cy + r); lineTo(x - r, cy); close() }
        drawPath(p, c.report); drawPath(p, c.ring, style = Stroke(1.dp.toPx()))
    }
}

/** Taps on report marks for the charts without gestures of their own; [xOf] and [bottomOf] get the size in pixels. */
@Composable
internal fun Modifier.markTaps(m: ChartMarks?, key: Any?, bottomOf: (Float) -> Float, xOf: (LocalDate, Float) -> Float): Modifier {
    val marks by rememberUpdatedState(m); val x by rememberUpdatedState(xOf); val b by rememberUpdatedState(bottomOf)
    if (m == null || m.reports.isEmpty()) return this
    return pointerInput(key) {
        detectTapGestures { off ->
            val w = size.width.toFloat(); val cur = marks ?: return@detectTapGestures
            if (abs(off.y - b(size.height.toFloat())) < 24.dp.toPx()) cur.reportAt(off.x, 20.dp.toPx()) { x(it, w) }?.let { cur.onReport(it.id) }
        }
    }
}

/** What the marks mean; empty if there are none at all, so nothing changes while the chart is moved. */
@Composable
fun MarksLegend(modifier: Modifier = Modifier, m: ChartMarks? = LocalChartMarks.current) {
    if (m == null || m.flares.isEmpty() && m.reports.isEmpty()) return
    val c = markColors(); val flare = stringResource(R.string.marks_flare); val report = stringResource(R.string.marks_report)
    // A screen reader cannot tap a mark in the chart: it gets the periods, and the reports are on their own tab
    val said = m.flares.sortedBy { it.start }.takeLast(3).joinToString("; ", "$flare: ") { it.start.format(DATE_LONG) + " – " + it.effectiveEnd(m.today).format(DATE_LONG) }
    Text(buildAnnotatedString {
        if (m.flares.isNotEmpty()) { withStyle(SpanStyle(color = c.flare)) { append("▬ ") }; append(flare) }
        if (m.flares.isNotEmpty() && m.reports.isNotEmpty()) append("    ")
        if (m.reports.isNotEmpty()) { withStyle(SpanStyle(color = c.report)) { append("◆ ") }; append(report) }
    }, (if (m.flares.isEmpty()) modifier.unspoken() else modifier.semantics { contentDescription = said }).padding(vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
}
