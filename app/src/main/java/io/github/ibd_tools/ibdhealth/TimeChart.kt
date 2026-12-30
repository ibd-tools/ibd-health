package io.github.ibd_tools.ibdhealth

import kotlin.math.floor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import androidx.annotation.StringRes
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** y axis: automatic from the visible data (with padding) or fixed. */
sealed interface YRange {
    data class Auto(val padFrac: Double = 0.08, val snapZero: Boolean = true) : YRange
    data class Fixed(val lo: Double, val hi: Double) : YRange
}

/**
 * Drawing layers of a [TimeChart]; x always in epoch days. Series with gaps: lines and bands break at
 * distances > gapMax (missing days = not recorded, never interpolated).
 */
sealed interface ChartLayer {
    data class Line(
        val points: List<TimePt>, val color: Color, val width: Dp = 2.dp, val dashed: Boolean = false,
        val gapMax: Double = 1.0, val alpha: Float = 1f, val label: String? = null,
    ) : ChartLayer

    data class Points(val points: List<TimePt>, val color: Color, val radius: Dp = 3.dp, val label: String? = null) : ChartLayer

    /** Area between lo and hi (e.g. min/max band). */
    data class Band(val points: List<BandPt>, val color: Color, val alpha: Float = 0.15f, val gapMax: Double = 1.0) : ChartLayer

    /** Horizontal band (reference/baseline range); null = open. [limitLabels] labels the limits on the right. */
    data class HBand(
        val lo: Double?, val hi: Double?, val color: Color, val alpha: Float = 0.18f,
        val limitLines: Boolean = false, val limitLabels: Boolean = false,
    ) : ChartLayer

    /** Time range as a narrow marker below the data area. */
    data class RangeStrip(val from: Double, val to: Double, val color: Color) : ChartLayer

    /** Vertical band over the full height (flares, inflammation phases). */
    data class VBand(val from: Double, val to: Double, val color: Color, val alpha: Float = 0.12f, val label: String? = null) : ChartLayer

    /** Bars from 0 to y; [widthDays] = bar width in days. */
    data class Bars(val points: List<TimePt>, val color: Color, val widthDays: Double = 0.7, val label: String? = null) : ChartLayer
}

private class SpokenLayer(val name: String?, val points: List<TimePt>, val line: Boolean)

private class TimeFrame(val left: Float, val top: Float, val w: Float, val h: Float)

private fun Density.timeFrame(width: Float, height: Float, compact: Boolean, right: Dp, rangeStrip: Boolean): TimeFrame {
    val left = 44.dp.toPx()
    val top = (if (compact) 6.dp else 18.dp).toPx()
    val bottom = (if (rangeStrip) 22 else 18).dp.toPx()
    return TimeFrame(left, top, width - left - right.toPx(), height - top - bottom)
}

/** Formatter for a date pattern resource in the current app language. */
internal fun Context.dateFormatter(@StringRes pattern: Int): DateTimeFormatter =
    DateTimeFormatter.ofPattern(getString(pattern), Locale.getDefault())

private fun defaultValueFormat(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)

/** y values of the data layers; with [w] only those within the window (± [margin] days), otherwise all. */
private fun dataYs(layers: List<ChartLayer>, w: TimeWindow?, margin: Double): List<Double> {
    val out = ArrayList<Double>()
    fun inWin(x: Double) = w == null || (x >= w.from - margin && x <= w.to + margin)
    for (l in layers) when (l) {
        is ChartLayer.Line -> for (p in l.points) if (inWin(p.x)) out += p.y
        is ChartLayer.Points -> for (p in l.points) if (inWin(p.x)) out += p.y
        is ChartLayer.Bars -> { for (p in l.points) if (inWin(p.x)) out += p.y; if (l.points.any { inWin(it.x) }) out += 0.0 }
        is ChartLayer.Band -> for (p in l.points) if (inWin(p.x)) { out += p.lo; out += p.hi }
        else -> {}
    }
    return out
}

private fun pointXs(layers: List<ChartLayer>): List<Double> {
    val out = ArrayList<Double>()
    for (l in layers) when (l) {
        is ChartLayer.Line -> l.points.forEach { out += it.x }
        is ChartLayer.Points -> l.points.forEach { out += it.x }
        is ChartLayer.Bars -> l.points.forEach { out += it.x }
        else -> {}
    }
    return out
}

/**
 * Shared time-axis chart (see [TimeAxis]): nice y ticks, date ticks depending on the span, dragging
 * pans (vertical swipes remain page scrolling), two fingers zoom, tapping shows date and values.
 * The window stays within [domain]. If [initialWindow] (or [domain]) changes, the view jumps there.
 * [interactive] = false: fixed view without gestures.
 */
@Composable
fun TimeChart(
    modifier: Modifier = Modifier,
    domain: TimeWindow,
    initialWindow: TimeWindow,
    layers: List<ChartLayer>,
    yRange: YRange = YRange.Auto(),
    yLabel: ((Double) -> String)? = null,
    /** Own ticks for the visible range (lo, hi, at most n), e.g. for a logarithmic axis. */
    ticks: ((Double, Double, Int) -> List<Double>)? = null,
    compact: Boolean = false,
    onWindowChange: ((TimeWindow) -> Unit)? = null,
    interactive: Boolean = true,
    minSpanDays: Double = 3.0,
    maxSpanDays: Double = Double.MAX_VALUE,
    valueFormat: (Double) -> String = { v -> defaultValueFormat(v) },
    emptyText: String? = null,
    marks: ChartMarks? = null,
) {
    val currentMarks by rememberUpdatedState(marks)
    val markColors = markColors()
    val tm = rememberTextMeasurer()
    val context = LocalContext.current
    val empty = emptyText ?: stringResource(R.string.time_chart_empty)
    val tipDate = context.dateFormatter(R.string.time_chart_date_full)
    val dayMonth = stringResource(R.string.time_chart_day_month)
    val cs = MaterialTheme.colorScheme
    val gridColor = cs.outlineVariant
    val selColor = cs.onSurface
    val tipBg = cs.inverseSurface
    val labelStyle = TextStyle(fontSize = if (compact) 9.sp else 10.sp, color = cs.onSurfaceVariant)
    val tipStyle = TextStyle(fontSize = 12.sp, color = cs.inverseOnSurface)
    val touchSlop = LocalViewConfiguration.current.touchSlop

    // Window state is recreated for a new initial window/domain; gestures always read the current holder.
    val holder = remember(domain, initialWindow, minSpanDays, maxSpanDays) {
        mutableStateOf(TimeAxis.clampWindow(initialWindow, domain, minSpanDays, maxSpanDays))
    }
    val currentHolder by rememberUpdatedState(holder)
    val currentOnChange by rememberUpdatedState(onWindowChange)
    val currentLayers by rememberUpdatedState(layers)
    val hasRangeStrip = layers.any { it is ChartLayer.RangeStrip } || marks?.flares?.isNotEmpty() == true
    val currentStrip by rememberUpdatedState(hasRangeStrip)
    val window = holder.value
    var selected by remember(domain) { mutableStateOf<Double?>(null) }

    val hasLimits = layers.any { it is ChartLayer.HBand && it.limitLabels }
    val rightPad: Dp = if (hasLimits) (if (compact) 30.dp else 36.dp) else 8.dp

    // y range over the visible data (none in the window: over all), band limits always count
    val visible = dataYs(layers, window, 1.0)
    val dataForRange = if (visible.isNotEmpty()) visible else dataYs(layers, null, 0.0)
    val bandYs = ArrayList<Double>()
    for (l in layers) if (l is ChartLayer.HBand) { l.lo?.let { bandYs += it }; l.hi?.let { bandYs += it } }
    val autoRange: Pair<Double, Double> = when (yRange) {
        is YRange.Fixed -> yRange.lo to yRange.hi
        is YRange.Auto -> TimeAxis.yRangeFor(dataForRange + bandYs, yRange.padFrac, yRange.snapZero) ?: (0.0 to 1.0)
    }
    val degenerate = autoRange.second - autoRange.first < 1e-12
    val yLo: Double = if (degenerate) autoRange.first - 1.0 else autoRange.first
    val yHi: Double = if (degenerate) autoRange.second + 1.0 else autoRange.second
    val (evenTicks, yStep) = TimeAxis.niceTicks(yLo, yHi, if (compact) 3 else 5)
    val yTicks = ticks?.invoke(yLo, yHi, if (compact) 4 else 6) ?: evenTicks
    val fmtY: (Double) -> String = yLabel ?: { v -> TimeAxis.tickLabel(v, yStep) }
    val hasData = layers.any { l ->
        when (l) {
            is ChartLayer.Line -> l.points.any { it.x in window }
            is ChartLayer.Points -> l.points.any { it.x in window }
            is ChartLayer.Bars -> l.points.any { it.x in window }
            is ChartLayer.Band -> l.points.any { it.x in window }
            else -> false
        }
    }

    var gestures: Modifier = Modifier.pointerInput(domain) {
        detectTapGestures { off ->
            val w = currentHolder
            val f = timeFrame(size.width.toFloat(), size.height.toFloat(), compact, rightPad, currentStrip)
            val win = w.value
            val m = currentMarks
            if (m != null && abs(off.y - f.top - f.h) < 24.dp.toPx()) {
                m.reportAt(off.x, 20.dp.toPx()) { TimeAxis.toPx(it.toEpochDay().toDouble(), win, f.left, f.w) }?.let { m.onReport(it.id); return@detectTapGestures }
            }
            val xs = pointXs(currentLayers).filter { it in win }
            val near = TimeAxis.nearestX(xs, TimeAxis.fromPx(off.x, win, f.left, f.w))
            val dist = near?.let { abs(TimeAxis.toPx(it, win, f.left, f.w) - off.x) } ?: Float.MAX_VALUE
            selected = if (near != null && dist < 28.dp.toPx() && selected != near) near else null
        }
    }
    if (interactive) {
        gestures = gestures.pointerInput(domain, minSpanDays, maxSpanDays) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                var accX = 0f
                var accY = 0f
                var horiz = false
                var vertical = false
                do {
                    val ev = awaitPointerEvent()
                    val f = timeFrame(size.width.toFloat(), size.height.toFloat(), compact, rightPad, currentStrip)
                    val st = currentHolder
                    var nw = st.value
                    var changed = false
                    if (ev.changes.count { it.pressed } >= 2) {
                        val z = ev.calculateZoom()
                        val pan = ev.calculatePan()
                        val c = ev.calculateCentroid()
                        if (z != 1f) {
                            val frac = ((c.x - f.left) / f.w).toDouble()
                            nw = TimeAxis.zoomAbout(nw, frac, z.toDouble(), domain, minSpanDays, maxSpanDays)
                            changed = true
                        }
                        if (pan.x != 0f) {
                            nw = TimeAxis.pan(nw, -pan.x.toDouble() / f.w, domain, minSpanDays)
                            changed = true
                        }
                        ev.changes.forEach { it.consume() }
                        horiz = true
                    } else if (!vertical) {
                        val pan = ev.calculatePan()
                        accX += pan.x
                        accY += pan.y
                        if (!horiz) {
                            if (abs(accY) > touchSlop && abs(accY) > abs(accX)) vertical = true
                            else if (abs(accX) > touchSlop) horiz = true
                        }
                        if (horiz) {
                            if (pan.x != 0f) {
                                nw = TimeAxis.pan(nw, -pan.x.toDouble() / f.w, domain, minSpanDays)
                                changed = true
                            }
                            ev.changes.forEach { it.consume() }
                        }
                    }
                    if (changed && nw != st.value) {
                        st.value = nw
                        currentOnChange?.invoke(nw)
                    }
                } while (ev.changes.any { it.pressed })
            }
        }
    }

    Box(modifier) {
        if (!hasData) {
            Text(empty, Modifier.align(Alignment.Center), style = MaterialTheme.typography.bodySmall)
        }
        // A small overview belongs to a card that already says its value
        val spoken = if (compact && !interactive) Modifier else {
            val all = layers.mapNotNull { l ->
                when (l) {
                    is ChartLayer.Line -> SpokenLayer(l.label, l.points, true)
                    is ChartLayer.Bars -> SpokenLayer(l.label, l.points, false)
                    is ChartLayer.Points -> SpokenLayer(l.label, l.points, false)
                    else -> null
                }
            }.map { l -> SpokenLayer(l.name, l.points.filter { it.x in window && !it.y.isNaN() }.sortedBy { it.x }, l.line) }.filter { it.points.isNotEmpty() }
            // The course is told once, for the main line: more would take too long to listen to
            val shown = all.filter { it.name != null }.ifEmpty { all.take(1) }
            val main = shown.firstOrNull { it.line } ?: shown.firstOrNull()
            val said = shown.map { l ->
                chartSummary(l.points.map { LocalDate.ofEpochDay(floor(it.x).toLong()).format(DATE_LONG) to it.y }, l.name, l === main, valueFormat)
            } + (if (shown.isEmpty()) emptyList() else layers.filterIsInstance<ChartLayer.HBand>()).filter { it.limitLines || it.limitLabels }.map { b -> referenceText(b.lo?.let(valueFormat), b.hi?.let(valueFormat)) }
            fun move(f: (TimeWindow) -> TimeWindow) { val nw = f(holder.value); if (nw != holder.value) { holder.value = nw; onWindowChange?.invoke(nw) } }
            Modifier.drawingText(said.filterNotNull().joinToString(" ").ifEmpty { empty }, if (!interactive) emptyList() else listOf(
                stringResource(R.string.a11y_earlier) to { move { TimeAxis.pan(it, -0.5, domain, minSpanDays) } },
                stringResource(R.string.a11y_later) to { move { TimeAxis.pan(it, 0.5, domain, minSpanDays) } },
                stringResource(R.string.a11y_shorter) to { move { TimeAxis.zoomAbout(it, 1.0, 2.0, domain, minSpanDays, maxSpanDays) } },
                stringResource(R.string.a11y_longer) to { move { TimeAxis.zoomAbout(it, 1.0, 0.5, domain, minSpanDays, maxSpanDays) } },
            ))
        }
        Canvas(Modifier.matchParentSize().then(spoken).then(gestures)) {
            val f = timeFrame(size.width, size.height, compact, rightPad, hasRangeStrip)
            val bottom = f.top + f.h
            val right = f.left + f.w
            val yl = yLo
            val yh = yHi
            fun px(x: Double): Float = TimeAxis.toPx(x, window, f.left, f.w)
            fun py(v: Double): Float = f.top + ((yh - v) / (yh - yl)).toFloat() * f.h
            val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))

            // vertical bands
            for (l in layers) if (l is ChartLayer.VBand) {
                val x0 = px(l.from).coerceIn(f.left, right)
                val x1 = px(l.to).coerceIn(f.left, right)
                if (x1 <= x0) continue
                drawRect(l.color.copy(alpha = l.alpha), Offset(x0, f.top), Size(x1 - x0, f.h))
                val txt = l.label
                if (txt != null) {
                    val m = tm.measure(txt, labelStyle)
                    if (m.size.width <= x1 - x0) drawText(m, topLeft = Offset(x0 + 2.dp.toPx(), f.top + 1.dp.toPx()))
                }
            }

            // horizontal bands (reference/baseline) with limit lines and limit values
            for (l in layers) if (l is ChartLayer.HBand) {
                val yt = (l.hi?.let { py(it) } ?: f.top).coerceIn(f.top, bottom)
                val yb = (l.lo?.let { py(it) } ?: bottom).coerceIn(f.top, bottom)
                if (yb > yt) drawRect(l.color.copy(alpha = l.alpha), Offset(f.left, yt), Size(f.w, yb - yt))
                if (l.limitLines || l.limitLabels) {
                    for (v in listOfNotNull(l.lo, l.hi)) {
                        val yy = py(v)
                        if (yy < f.top || yy > bottom) continue
                        if (l.limitLines) drawLine(l.color, Offset(f.left, yy), Offset(right, yy), strokeWidth = 1.5.dp.toPx(), pathEffect = dash)
                        if (l.limitLabels) {
                            val m = tm.measure(fmtY(v), labelStyle.copy(color = l.color, fontWeight = FontWeight.Bold))
                            drawText(m, topLeft = Offset(right + 3.dp.toPx(), yy - m.size.height / 2f))
                        }
                    }
                }
            }

            // grid + y labels
            for (t in yTicks) {
                val yy = py(t)
                if (yy < f.top - 1 || yy > bottom + 1) continue
                drawLine(gridColor.copy(alpha = 0.6f), Offset(f.left, yy), Offset(right, yy), strokeWidth = 1f)
                val m = tm.measure(fmtY(t), labelStyle)
                drawText(m, topLeft = Offset(f.left - m.size.width - 4.dp.toPx(), yy - m.size.height / 2f))
            }

            // x axis
            drawLine(gridColor, Offset(f.left, bottom), Offset(right, bottom), strokeWidth = 1.5f)
            val target = (f.w / 64.dp.toPx()).toInt().coerceIn(2, 8)
            var lastRight = -1f
            for (t in TimeAxis.dateTicks(window, target, dayMonthPattern = dayMonth)) {
                val xx = px(t.x)
                drawLine(gridColor, Offset(xx, bottom), Offset(xx, bottom + 3.dp.toPx()), strokeWidth = 1f)
                val m = tm.measure(t.label, labelStyle)
                val lx = (xx - m.size.width / 2f).coerceIn(0f, max(0f, size.width - m.size.width))
                if (lx > lastRight + 4.dp.toPx()) {
                    drawText(m, topLeft = Offset(lx, bottom + (if (hasRangeStrip) 5.dp else 3.dp).toPx()))
                    lastRight = lx + m.size.width
                }
            }

            clipRect(f.left, 0f, right, size.height) {
                // areas (min/max band)
                for (l in layers) if (l is ChartLayer.Band) {
                    val pts = l.points.sortedBy { it.x }
                    for (seg in TimeAxis.segments(pts.map { it.x }, l.gapMax)) {
                        if (pts[seg.last].x < window.from || pts[seg.first].x > window.to) continue
                        if (seg.first == seg.last) {
                            val p = pts[seg.first]
                            drawLine(l.color.copy(alpha = l.alpha), Offset(px(p.x), py(p.hi)), Offset(px(p.x), py(p.lo)), strokeWidth = 1.5.dp.toPx())
                            continue
                        }
                        val path = Path()
                        for (i in seg) { val p = pts[i]; if (i == seg.first) path.moveTo(px(p.x), py(p.hi)) else path.lineTo(px(p.x), py(p.hi)) }
                        for (i in seg.reversed()) path.lineTo(px(pts[i].x), py(pts[i].lo))
                        path.close()
                        drawPath(path, l.color.copy(alpha = l.alpha))
                    }
                }
                // bars
                for (l in layers) if (l is ChartLayer.Bars) {
                    val bw = (l.widthDays / window.span * f.w).toFloat().coerceIn(2f, 40.dp.toPx())
                    val y0 = py(0.0).coerceIn(f.top, bottom)
                    for (p in l.points) {
                        if (p.x < window.from - l.widthDays || p.x > window.to + l.widthDays || !p.y.isFinite()) continue
                        val y1 = py(p.y).coerceIn(f.top, bottom)
                        drawRect(l.color, Offset(px(p.x) - bw / 2f, min(y0, y1)), Size(bw, abs(y0 - y1)))
                    }
                }
                // lines: split at gaps, single points drawn as a dot
                for (l in layers) if (l is ChartLayer.Line) {
                    val col = l.color.copy(alpha = l.alpha)
                    val sw = l.width.toPx()
                    for (seg in TimeAxis.splitAtGaps(l.points, l.gapMax)) {
                        if (seg.last().x < window.from || seg.first().x > window.to) continue
                        if (seg.size == 1) {
                            drawCircle(col, sw * 0.75f, Offset(px(seg[0].x), py(seg[0].y)))
                            continue
                        }
                        // also up to the first point outside, so the line does not stop short at the edge
                        val i0 = (seg.indexOfFirst { it.x >= window.from } - 1).coerceAtLeast(0)
                        val last = seg.indexOfLast { it.x <= window.to }
                        val i1 = min(last + 1, seg.size - 1)
                        val path = Path()
                        for (i in i0..i1) { val p = seg[i]; if (i == i0) path.moveTo(px(p.x), py(p.y)) else path.lineTo(px(p.x), py(p.y)) }
                        drawPath(path, col, style = Stroke(width = sw, pathEffect = if (l.dashed) dash else null))
                    }
                }
                // points
                for (l in layers) if (l is ChartLayer.Points) {
                    val r = l.radius.toPx()
                    for (p in l.points) {
                        if (p.x < window.from || p.x > window.to || !p.y.isFinite()) continue
                        drawCircle(l.color, r, Offset(px(p.x), py(p.y)))
                    }
                }
                for (l in layers) if (l is ChartLayer.RangeStrip) {
                    val x0 = px(l.from).coerceIn(f.left, right)
                    val x1 = px(l.to).coerceIn(f.left, right)
                    if (x1 > x0) {
                        val stripTop = bottom + 0.5.dp.toPx()
                        drawRect(l.color, Offset(x0, stripTop), Size(x1 - x0, 3.dp.toPx()))
                    }
                }
            }

            if (marks != null) drawMarks(marks, markColors, f.left, right, bottom, LocalDate.ofEpochDay(kotlin.math.ceil(window.from).toLong()), LocalDate.ofEpochDay(kotlin.math.floor(window.to).toLong())) { px(it.toEpochDay().toDouble()) }

            // selection: dashed line + tooltip
            val sel = selected
            if (sel != null && sel in window) {
                val cx = px(sel)
                drawLine(selColor.copy(alpha = 0.5f), Offset(cx, f.top), Offset(cx, bottom),
                    strokeWidth = 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)))
                val vals = ArrayList<String>()
                fun add(label: String?, pts: List<TimePt>) {
                    val p = pts.firstOrNull { abs(it.x - sel) < 1e-6 } ?: return
                    vals += (if (label != null) "$label " else "") + valueFormat(p.y)
                }
                for (l in layers) when (l) {
                    is ChartLayer.Line -> add(l.label, l.points)
                    is ChartLayer.Points -> if (layers.none { it is ChartLayer.Line && it.points === l.points }) add(l.label, l.points)   // dots of a line: said already
                    is ChartLayer.Bars -> add(l.label, l.points)
                    else -> {}
                }
                val txt = LocalDate.ofEpochDay(Math.round(sel)).format(tipDate) + "  " + vals.joinToString(" · ")
                val m = tm.measure(txt.trim(), tipStyle)
                val padPx = 6.dp.toPx()
                val bx = (cx - m.size.width / 2f - padPx).coerceIn(0f, max(0f, size.width - m.size.width - 2 * padPx))
                drawRoundRect(tipBg, Offset(bx, 0f), Size(m.size.width + 2 * padPx, m.size.height + padPx),
                    cornerRadius = CornerRadius(6.dp.toPx()))
                drawText(m, topLeft = Offset(bx + padPx, padPx / 2))
            }
        }
    }
}
