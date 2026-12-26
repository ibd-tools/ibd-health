package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToLong

// Display formats, evaluated per use so a change of the app language applies; German keeps the exact old patterns.
private val DE_SHORT: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yy")
private val DE_LONG: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")
/** Locale for dates. The app language “English” has no country, which Java formats the US way (6/24/26); the app writes UK English. */
fun dateLocale(l: java.util.Locale = java.util.Locale.getDefault()): java.util.Locale = if (l.language == "en" && l.country.isEmpty()) java.util.Locale.UK else l
val DATE_SHORT: DateTimeFormatter
    get() = if (java.util.Locale.getDefault().language == "de") DE_SHORT
    else DateTimeFormatter.ofPattern("d MMM yy", dateLocale())   // short, and not to be mistaken for month/day
val DATE_LONG: DateTimeFormatter
    get() = if (java.util.Locale.getDefault().language == "de") DE_LONG
    else DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM).withLocale(dateLocale())

data class DateRange(val start: LocalDate, val end: LocalDate) {
    val days: Long get() = (end.toEpochDay() - start.toEpochDay()).coerceAtLeast(1)

    /** Pan by [delta] days without leaving the overall range [full]. */
    fun panBy(delta: Long, full: DateRange): DateRange {
        val d = delta.coerceIn(full.start.toEpochDay() - start.toEpochDay(), full.end.toEpochDay() - end.toEpochDay())
        return DateRange(start.plusDays(d), end.plusDays(d))
    }

    /** Zoom by [factor] (>1 = in) around the anchor point [anchor] ∈ [0,1]; at least [MIN_DAYS] days. */
    fun zoomBy(factor: Float, anchor: Float, full: DateRange): DateRange {
        val newDays = (days / factor.toDouble()).roundToLong().coerceIn(minOf(MIN_DAYS, full.days), full.days)
        val anchorDay = start.toEpochDay() + anchor * days
        var s = (anchorDay - anchor * newDays).roundToLong()
        s = s.coerceIn(full.start.toEpochDay(), full.end.toEpochDay() - newDays)
        return DateRange(LocalDate.ofEpochDay(s), LocalDate.ofEpochDay(s + newDays))
    }

    companion object { const val MIN_DAYS = 30L }
}

enum class Span(val label: String, @StringRes val labelRes: Int, val months: Long?) {
    ALL("Alles", R.string.trends_range_all, null), Y3("3 J", R.string.chart_span_3y, 36),
    Y1("1 J", R.string.chart_span_1y, 12), M6("6 M", R.string.chart_span_6m, 6)
}

/** Time axis across all series; 45-day margin on the right (ongoing therapies extend to there). */
fun rangeFor(series: List<LabSeries>, span: Span): DateRange {
    val dates = series.flatMap { s -> s.points.filter { it.value != null }.map { it.date } }
    val last = dates.maxOrNull() ?: LocalDate.now()
    val end = last.plusDays(45)
    val first = dates.minOrNull() ?: last.minusYears(1)
    val fullStart = first.minusDays(max(7L, (last.toEpochDay() - first.toEpochDay()) / 50))
    val start = when (val m = span.months) {
        null -> fullStart
        else -> maxOf(end.minusMonths(m), fullStart)
    }
    return DateRange(start, end)
}

fun therapyColor(name: String): Color {
    val n = name.lowercase()
    return when {
        "adalimumab" in n -> Color(0xFF2E7D32)
        "vedolizumab" in n -> Color(0xFF8E24AA)
        "prednisolon" in n || "prednison" in n -> Color(0xFFC62828)
        "budesonid" in n -> Color(0xFF283593)
        "infliximab" in n -> Color(0xFF00838F)
        "ustekinumab" in n -> Color(0xFFEF6C00)
        "azathioprin" in n -> Color(0xFF6D4C41)
        else -> listOf(Color(0xFF00897B), Color(0xFF5E35B1), Color(0xFFF9A825), Color(0xFF546E7A))[abs(n.hashCode()) % 4]
    }
}

/** Green for the reference range, lighter in dark mode. */
@Composable
fun refGreen(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() < 0.5f) Color(0xFF81C784) else Color(0xFF2E7D32)

/** Nice axis ticks: step 1, 2 or 5 × 10^k (logic in [TimeAxis]). */
fun niceTicks(lo: Double, hi: Double, n: Int): Pair<List<Double>, Double> = TimeAxis.niceTicks(lo, hi, n)

fun tickLabel(v: Double, step: Double): String = TimeAxis.tickLabel(v, step)

fun dateTicks(r: DateRange): List<Pair<LocalDate, String>> {
    val months = r.days / 30.4
    val step = when {
        months > 48 -> 12
        months > 20 -> 6
        months > 8 -> 3
        else -> 1
    }
    val fmt = DateTimeFormatter.ofPattern(if (step == 12) "yyyy" else "MM/yy")
    var d = r.start.withDayOfMonth(1)
    while ((d.monthValue - 1) % step != 0 || d.isBefore(r.start)) d = d.plusMonths(1)
    val out = ArrayList<Pair<LocalDate, String>>()
    while (!d.isAfter(r.end)) {
        out += d to d.format(fmt)
        d = d.plusMonths(step.toLong())
    }
    return out
}

private class Frame(val left: Float, val top: Float, val w: Float, val h: Float)

private fun Density.frame(width: Float, height: Float, compact: Boolean, strip: Boolean): Frame {
    val left = 44.dp.toPx()
    val top = (if (compact) 6.dp else 18.dp).toPx()
    val bottom = (if (strip) 22.dp else 18.dp).toPx()
    val right = (if (compact) 30.dp else 36.dp).toPx()   // room for the reference limits
    return Frame(left, top, width - left - right, height - top - bottom)
}

/**
 * Time series of one parameter. Reference range: green band with dashed limit lines and
 * limit values on the right (most recent known range). Therapies as colored periods, censored values
 * (“<0.6”) as triangles, values outside the range red with a ring. Tapping shows date and value;
 * with [onRangeChange]: dragging horizontally pans, two fingers zoom.
 */
@Composable
fun LabChart(
    series: LabSeries,
    therapies: List<Therapy>,
    range: DateRange,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    full: DateRange? = null,
    onRangeChange: ((DateRange) -> Unit)? = null,
) {
    val tm = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val lineColor = cs.primary
    val badColor = cs.error
    val gridColor = cs.outlineVariant
    val green = refGreen()
    val ringColor = cs.surface
    val tipBg = cs.inverseSurface
    val labelStyle = TextStyle(fontSize = if (compact) 9.sp else 10.sp, color = cs.onSurfaceVariant)
    val refStyle = labelStyle.copy(color = green, fontWeight = FontWeight.Bold)
    val tipStyle = TextStyle(fontSize = 12.sp, color = cs.inverseOnSurface)

    val all = series.points.filter { it.value != null }
    val pts = all.filter { !it.date.isBefore(range.start) && !it.date.isAfter(range.end) }
    val ref = series.latestRef
    // y axis over all values (stable while panning) plus reference range
    val ys = all.map { it.value!! } + listOfNotNull(ref?.refLow, ref?.refHigh)
    var lo = ys.minOrNull() ?: 0.0
    var hi = ys.maxOrNull() ?: 1.0
    if (hi - lo < 1e-9) {
        val d = if (abs(hi) > 0) abs(hi) * 0.1 else 1.0
        lo -= d; hi += d
    }
    val pad = (hi - lo) * 0.08
    lo -= pad; hi += pad
    if (ys.all { it >= 0 } && lo < 0) lo = 0.0
    val (yTicks, yStep) = niceTicks(lo, hi, if (compact) 3 else 5)
    val xTicks = dateTicks(range)
    val yLo = lo
    val yHi = hi

    var selected by remember(series) { mutableStateOf<LabPoint?>(null) }
    val currentRange by rememberUpdatedState(range)
    val currentPts by rememberUpdatedState(pts)
    val marks = LocalChartMarks.current
    val currentMarks by rememberUpdatedState(marks)
    val markColors = markColors()
    val strip = marks?.flares?.isNotEmpty() == true

    var gestures = Modifier.pointerInput(series.key) {
        detectTapGestures { off ->
            val r = currentRange
            val f = frame(size.width.toFloat(), size.height.toFloat(), compact, currentMarks?.flares?.isNotEmpty() == true)
            val m = currentMarks
            if (m != null && abs(off.y - f.top - f.h) < 24.dp.toPx()) {
                m.reportAt(off.x, 20.dp.toPx()) { f.left + (it.toEpochDay() - r.start.toEpochDay()).toFloat() / r.days * f.w }?.let { m.onReport(it.id); return@detectTapGestures }
            }
            fun px(p: LabPoint) = f.left + (p.date.toEpochDay() - r.start.toEpochDay()).toFloat() / r.days * f.w
            val nearest = currentPts.minByOrNull { abs(px(it) - off.x) }
            selected = if (nearest != null && abs(px(nearest) - off.x) < 28.dp.toPx() && selected != nearest) nearest else null
        }
    }
    if (onRangeChange != null && full != null) {
        gestures = gestures
            .pointerInput(full) {
                var carry = 0.0   // carry fractions of days across drag events
                detectHorizontalDragGestures(onDragStart = { carry = 0.0 }) { change, drag ->
                    change.consume()
                    val f = frame(size.width.toFloat(), size.height.toFloat(), compact, currentMarks?.flares?.isNotEmpty() == true)
                    carry += -drag / f.w * currentRange.days
                    val whole = carry.toLong()
                    if (whole != 0L) {
                        carry -= whole
                        onRangeChange(currentRange.panBy(whole, full))
                    }
                }
            }
            .pointerInput(full) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        if (ev.changes.count { it.pressed } >= 2) {
                            val z = ev.calculateZoom()
                            if (z != 1f) {
                                val f = frame(size.width.toFloat(), size.height.toFloat(), compact, currentMarks?.flares?.isNotEmpty() == true)
                                val anchor = ((ev.calculateCentroid().x - f.left) / f.w).coerceIn(0f, 1f)
                                onRangeChange(currentRange.zoomBy(z, anchor, full))
                                ev.changes.forEach { it.consume() }
                            }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            }
    }

    Box(modifier) {
        if (pts.isEmpty()) {
            Text(stringResource(R.string.chart_no_values_in_range), Modifier.align(Alignment.Center),
                style = MaterialTheme.typography.bodySmall)
        }
        val description = pts.lastOrNull().let { last ->
            if (last == null) stringResource(R.string.chart_no_values_in_range)
            else pluralStringResource(R.plurals.chart_description, pts.size, pts.size, displayName(series),
                "${last.shown} ${series.shownUnit}".trim() + abnormalMark(last).let { if (it.isEmpty()) "" else " $it" },
                last.date.format(DATE_LONG))
        }
        Canvas(Modifier.matchParentSize().semantics { contentDescription = description }.then(gestures)) {
            val f = frame(size.width, size.height, compact, strip)
            fun x(d: LocalDate) = f.left + (d.toEpochDay() - range.start.toEpochDay()).toFloat() / range.days * f.w
            fun y(v: Double) = f.top + ((yHi - v) / (yHi - yLo)).toFloat() * f.h
            val bottom = f.top + f.h
            val right = f.left + f.w

            // Therapies: pale area + strong bar at the top
            for (t in therapies) {
                val s = max(x(t.start), f.left)
                val e = minOf(x(t.end ?: range.end), right)
                if (e <= s) continue
                val c = therapyColor(t.name)
                drawRect(c.copy(alpha = 0.07f), Offset(s, f.top), Size(e - s, f.h))
                val barH = (if (compact) 3.dp else 4.dp).toPx()
                drawRect(c.copy(alpha = 0.75f), Offset(s, f.top - barH - 1.dp.toPx()), Size(e - s, barH))
            }

            // Reference range: band + dashed limits + limit values on the right
            if (ref != null) {
                val yt = (ref.refHigh?.let { y(it) } ?: f.top).coerceIn(f.top, bottom)
                val yb = (ref.refLow?.let { y(it) } ?: bottom).coerceIn(f.top, bottom)
                if (yb > yt) drawRect(green.copy(alpha = 0.18f), Offset(f.left, yt), Size(f.w, yb - yt))
                val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 6f))
                for (v in listOfNotNull(ref.refLow, ref.refHigh)) {
                    val yy = y(v)
                    if (yy < f.top || yy > bottom) continue
                    drawLine(green, Offset(f.left, yy), Offset(right, yy), strokeWidth = 1.5.dp.toPx(), pathEffect = dash)
                    val l = tm.measure(fmtShown(v), refStyle)
                    drawText(l, topLeft = Offset(right + 3.dp.toPx(), yy - l.size.height / 2f))
                }
            }

            // Grid + y labels
            for (t in yTicks) {
                val yy = y(t)
                if (yy < f.top - 1 || yy > bottom + 1) continue
                drawLine(gridColor.copy(alpha = 0.6f), Offset(f.left, yy), Offset(right, yy), strokeWidth = 1f)
                val l = tm.measure(tickLabel(t, yStep), labelStyle)
                drawText(l, topLeft = Offset(f.left - l.size.width - 4.dp.toPx(), yy - l.size.height / 2f))
            }
            // x axis
            drawLine(gridColor, Offset(f.left, bottom), Offset(right, bottom), strokeWidth = 1.5f)
            var lastRight = -1f
            for ((d, s) in xTicks) {
                val xx = x(d)
                drawLine(gridColor, Offset(xx, bottom), Offset(xx, bottom + 3.dp.toPx()), strokeWidth = 1f)
                val l = tm.measure(s, labelStyle)
                val lx = (xx - l.size.width / 2f).coerceIn(0f, size.width - l.size.width)
                if (lx > lastRight + 4.dp.toPx()) {
                    drawText(l, topLeft = Offset(lx, bottom + (if (strip) 5.dp else 3.dp).toPx()))
                    lastRight = lx + l.size.width
                }
            }

            // Trend line (also to the first point outside, so the line does not break off at the edge)
            val i0 = (all.indexOfFirst { !it.date.isBefore(range.start) } - 1).coerceAtLeast(0)
            val i1 = all.indexOfLast { !it.date.isAfter(range.end) }.let { if (it < 0) -1 else minOf(it + 1, all.size - 1) }
            if (i1 >= i0) {
                val seg = all.subList(i0, i1 + 1)
                val path = Path()
                seg.forEachIndexed { i, p ->
                    if (i == 0) path.moveTo(x(p.date), y(p.value!!)) else path.lineTo(x(p.date), y(p.value!!))
                }
                clipRect(f.left, 0f, right, size.height) {
                    drawPath(path, lineColor.copy(alpha = 0.8f), style = Stroke(width = (if (compact) 1.5.dp else 2.dp).toPx()))
                }
            }

            // Points
            val r = (if (compact) 2.5.dp else 3.5.dp).toPx()
            for (p in pts) {
                val cx = x(p.date)
                val cy = y(p.value!!)
                if (p.censored) {
                    // Triangle points toward the unknown true value
                    val c = if (p.abnormal) badColor else lineColor
                    val down = p.comparator!!.startsWith("<")
                    val s = r * 1.5f
                    val tri = Path().apply {
                        if (down) {
                            moveTo(cx - s, cy - s * 0.6f); lineTo(cx + s, cy - s * 0.6f); lineTo(cx, cy + s)
                        } else {
                            moveTo(cx - s, cy + s * 0.6f); lineTo(cx + s, cy + s * 0.6f); lineTo(cx, cy - s)
                        }
                        close()
                    }
                    drawPath(tri, c, style = Stroke(width = 1.5.dp.toPx()))
                } else if (p.abnormal) {
                    drawCircle(badColor, radius = r * 1.35f, center = Offset(cx, cy))
                    drawCircle(ringColor, radius = r * 1.35f, center = Offset(cx, cy), style = Stroke(1.5.dp.toPx()))
                } else {
                    drawCircle(lineColor, radius = r, center = Offset(cx, cy))
                }
            }

            if (marks != null) drawMarks(marks, markColors, f.left, right, bottom, range.start, range.end) { x(it) }

            // Selection
            selected?.takeIf { it in pts }?.let { p ->
                val cx = x(p.date)
                drawLine(cs.onSurface.copy(alpha = 0.5f), Offset(cx, f.top), Offset(cx, bottom),
                    strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                val txt = "${p.date.format(DATE_LONG)}: ${p.shown} ${series.shownUnit}".trim() +
                    (if (p.flag != null && p.flag != "N") " (${p.flag})" else "")
                val l = tm.measure(txt, tipStyle)
                val padPx = 6.dp.toPx()
                val bx = (cx - l.size.width / 2f - padPx).coerceIn(0f, size.width - l.size.width - 2 * padPx)
                drawRoundRect(tipBg, Offset(bx, 0f), Size(l.size.width + 2 * padPx, l.size.height + padPx),
                    cornerRadius = CornerRadius(6.dp.toPx()))
                drawText(l, topLeft = Offset(bx + padPx, padPx / 2))
            }
        }
    }
}

/** Mini trend for the list, with reference band. */
@Composable
fun Sparkline(series: LabSeries, modifier: Modifier = Modifier) {
    val pts = series.points.filter { it.value != null }
    val line = MaterialTheme.colorScheme.primary
    val bad = MaterialTheme.colorScheme.error
    val green = refGreen()
    val ref = series.latestRef
    Canvas(modifier) {
        if (pts.size < 2) return@Canvas
        val t0 = pts.first().date.toEpochDay().toFloat()
        val t1 = pts.last().date.toEpochDay().toFloat()
        val v = pts.map { it.value!! }
        val lo = v.min()
        val hi = v.max()
        val span = if (hi - lo < 1e-12) 1.0 else hi - lo
        val r = 2.dp.toPx()
        fun yv(x: Double) = r + ((hi - x) / span).toFloat() * (size.height - 2 * r)
        if (ref != null) {
            val yt = (ref.refHigh?.let { yv(it) } ?: 0f).coerceIn(0f, size.height)
            val yb = (ref.refLow?.let { yv(it) } ?: size.height).coerceIn(0f, size.height)
            if (yb > yt) drawRect(green.copy(alpha = 0.2f), Offset(0f, yt), Size(size.width, yb - yt))
        }
        fun x(p: LabPoint) = r + (p.date.toEpochDay() - t0) / max(1f, t1 - t0) * (size.width - 2 * r)
        val path = Path()
        pts.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p), yv(p.value!!)) else path.lineTo(x(p), yv(p.value!!)) }
        drawPath(path, line.copy(alpha = 0.7f), style = Stroke(width = 1.5.dp.toPx()))
        val last = pts.last()
        drawCircle(if (last.abnormal) bad else line, radius = r, center = Offset(x(last), yv(last.value!!)))
    }
}
