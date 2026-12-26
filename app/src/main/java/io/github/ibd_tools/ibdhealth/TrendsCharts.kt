package io.github.ibd_tools.ibdhealth

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.platform.LocalContext

/** With sign, and with a real minus instead of a hyphen. */
internal fun signedNum(x: Double, dec: Int): String = String.format(Locale.getDefault(), "%+.${dec}f", x).replace('-', '−')
internal fun fmtNum(x: Double, dec: Int): String = String.format(Locale.getDefault(), "%.${dec}f", x)

// ---- History: stacked tracks with a shared time axis ----

internal class ViewWindow(val endDay: Double, val span: Double) {
    val fromDay get() = endDay - span
    val from: LocalDate get() = LocalDate.ofEpochDay(floor(fromDay).toLong())
    val to: LocalDate get() = LocalDate.ofEpochDay(ceil(endDay).toLong())
}

/** Gaps are marked by NaN separator points in the series; the layer's distance threshold is therefore unlimited. */
private const val NO_GAP = 1.0e9

/** Margins of the drawing area of [TimeChart] (compact): left 44 dp, top 6 dp, bottom 18 dp (time axis), right 8 dp. */
private val CHART_LEFT = 44.dp
private val CHART_TOP = 6.dp
private val CHART_BOTTOM = 18.dp
private val CHART_RIGHT = 8.dp

private val TRACK_PLOT_H = 84.dp

private val THERAPY_PALETTE = listOf(
    Color(0xFFFFB74D), Color(0xFF4FC3F7), Color(0xFF81C784), Color(0xFFBA68C8),
    Color(0xFFF06292), Color(0xFF4DB6AC), Color(0xFFFFF176), Color(0xFFA1887F),
)

/** One fixed colour per drug name (same therapy = same colour), assigned by first occurrence. */
internal fun therapyColors(therapies: List<Therapy>): Map<String, Color> {
    val names = therapies.sortedBy { it.start }.map { it.name }.distinct()
    return names.withIndex().associate { (i, n) -> n to THERAPY_PALETTE[i % THERAPY_PALETTE.size] }
}

/** Lane (row) per therapy, so that overlapping periods do not hide each other. */
internal fun therapyLanes(therapies: List<Therapy>, today: LocalDate): List<Pair<Therapy, Int>> {
    val ends = ArrayList<LocalDate>()
    return therapies.sortedBy { it.start }.map { t ->
        val e = t.end ?: today
        var lane = ends.indexOfFirst { it.isBefore(t.start) }
        if (lane < 0) { ends += e; lane = ends.size - 1 } else ends[lane] = e
        t to lane
    }
}

@Composable
internal fun TrackStack(
    model: TrendModel, tracks: List<String>, win: ViewWindow, zMode: Boolean, focus: String?,
    onTransform: (cx: Float, panX: Float, zoom: Float, widthPx: Float) -> Unit,
    onPlaced: (String, androidx.compose.ui.layout.LayoutCoordinates) -> Unit,
) {
    val latest = model.today.toEpochDay() + 1.0
    val domain = remember(model) {
        TimeWindow((model.earliest?.toEpochDay()?.toDouble() ?: (latest - 1500.0)) - 7.0, latest)
    }
    // Shared window of all tracks; set up anew on every change of the parent view.
    val parentWin = TimeWindow(win.fromDay, win.endDay)
    val shared = remember(parentWin, domain) { mutableStateOf(TimeAxis.clampWindow(parentWin, domain, 14.0, 1500.0)) }
    val window = shared.value
    // Window change of a track -> passed as pan/zoom (anchor left, width 1) to the parent view, which applies its own limits.
    val onWindowChange: (TimeWindow) -> Unit = { nw ->
        val cur = shared.value
        if (nw != cur && nw.span > 0.0) {
            shared.value = nw
            onTransform(0f, ((cur.from - nw.from) / nw.span).toFloat(), (cur.span / nw.span).toFloat(), 1f)
        }
    }
    val shown = tracks.filter { model.specs.containsKey(it) }
    Column(Modifier.fillMaxWidth()) {
        for (id in shown) {
            Track(
                model, id, win, zMode, window, domain, id == shown.last(), id == focus, onWindowChange,
                Modifier.onGloballyPositioned { onPlaced(id, it) },
            )
        }
    }
}

/** Layers of a track for [TimeChart]; gaps (NaN separator points) break the line. */
private fun trackLayers(
    model: TrendModel, data: TrackData, line: Color, dot: Color, bad: Color, band: Color, ref: Color, flareCol: Color, dens: Float,
    valueLabel: String,
): List<ChartLayer> {
    fun pts(l: List<Pt>): List<TimePt> = l.map { TimePt(it.x, it.y) }
    val out = ArrayList<ChartLayer>()
    // inflammation phases and flares across all tracks
    for ((a, b) in model.phases) out += ChartLayer.VBand(a.toEpochDay().toDouble(), b.toEpochDay() + 1.0, bad, 0.12f)
    for (f in model.flares) out += ChartLayer.RangeStrip(
        f.start.toEpochDay().toDouble(), f.effectiveEnd(model.today).toEpochDay() + 1.0, flareCol,
    )
    data.band?.let { (lo, hi) -> out += ChartLayer.HBand(lo, hi, band, 0.09f) }
    if (data.lab && (data.refLow != null || data.ref != null)) {
        out += ChartLayer.HBand(data.refLow, data.ref, ref, 0f, limitLines = true)
    }
    if (data.lab) {
        if (data.line.size > 1) {
            out += ChartLayer.Line(pts(data.line), line, (2f / dens).dp, dashed = true, gapMax = NO_GAP, alpha = 0.5f)
        }
        val normal = ArrayList<TimePt>()
        val flagged = ArrayList<TimePt>()
        data.dots.forEachIndexed { i, p ->
            val isBad = data.flags.getOrNull(i) ?: (data.ref != null && p.y > data.ref)
            if (isBad) flagged.add(TimePt(p.x, p.y)) else normal.add(TimePt(p.x, p.y))
        }
        out += ChartLayer.Points(normal, line, 2.5.dp)
        out += ChartLayer.Points(flagged, bad, 2.5.dp)
    } else {
        // daily values or incomplete weeks/months (faded)
        out += ChartLayer.Points(pts(data.dots), dot, 1.1.dp, label = valueLabel)
        if (data.sdBand.isNotEmpty()) out += ChartLayer.Band(
            data.sdBand, line, 0.15f, gapMax = when (data.res) { Res.DAY -> 1.5; Res.WEEK -> 10.5; else -> 46.0 },
        )
        out += ChartLayer.Line(pts(data.line), line, 1.25.dp, gapMax = NO_GAP, label = "Ø")
    }
    return out
}

@Composable
private fun Track(
    model: TrendModel, id: String, win: ViewWindow, zMode: Boolean, window: TimeWindow, domain: TimeWindow,
    last: Boolean, focused: Boolean, onWindowChange: (TimeWindow) -> Unit, modifier: Modifier,
) {
    val spec = model.specs[id] ?: return
    val data = remember(model, id, win.from, win.to, zMode) { trackOf(spec, win.from, win.to, zMode) }
    val line = MaterialTheme.colorScheme.primary
    val dot = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.3f)
    val bad = MaterialTheme.colorScheme.error
    val band = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f)
    val ref = refGreen()
    val grid = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val tColors = remember(model.therapies) { therapyColors(model.therapies) }
    val tLanes = remember(model.therapies, model.today) { therapyLanes(model.therapies, model.today) }
    val flareCol = MaterialTheme.colorScheme.secondary
    val dash = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))
    val dens = LocalDensity.current.density
    // nearly constant series: minimum range so that the axis ticks remain distinguishable
    val dec = if (data.zMode) 1 else spec.decimals
    val minSpan = if (data.lab && data.log && !data.zMode) 0.3 else 3.0 * Math.pow(10.0, -dec.toDouble())
    val yMid = (data.yMin + data.yMax) / 2
    val yLo = if (data.yMax - data.yMin < minSpan) yMid - minSpan / 2 else data.yMin
    val yHi = if (data.yMax - data.yMin < minSpan) yMid + minSpan / 2 else data.yMax
    fun yLabel(y: Double): String {
        val v = if (data.lab && data.log && !data.zMode) exp(y) else y
        val q = if (kotlin.math.abs(v) < 0.5 * Math.pow(10.0, -dec.toDouble())) 0.0 else v   // no „-0“
        return fmtNum(q, dec)
    }
    // latest measurement directly in the track header, so values are visible without tapping
    val context = LocalContext.current
    val lastTxt = remember(spec, context) {
        val ld: Pair<LocalDate, Double>? = if (spec.lab) spec.samples.lastOrNull()?.let { it.date to it.value }
        else spec.daily.maxByOrNull { it.key.toEpochDay() }?.let { it.key to it.value }
        ld?.let {
            val u = context.resOr(spec.unitRes, spec.unit)
            val value = fmtNum(it.second, spec.decimals) + if (u.isNotEmpty()) " $u" else ""
            "  ·  " + context.getString(R.string.trends_charts_last_value, value, it.first.format(context.dateFormatter(R.string.time_chart_day_month)))
        }.orEmpty()
    }
    val valueLabel = stringResource(R.string.trends_charts_value)
    val layers = remember(model, data, line, dot, bad, band, ref, flareCol, dens, valueLabel) {
        trackLayers(model, data, line, dot, bad, band, ref, flareCol, dens, valueLabel)
    }
    val dayMonth = stringResource(R.string.time_chart_day_month)
    // The time axis of TimeChart occupies the bottom 18 dp; only the last track shows it, for the others it is clipped.
    Box(modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Box(
            Modifier.fillMaxWidth().clipToBounds().layout { measurable, constraints ->
                val full = (TRACK_PLOT_H + CHART_BOTTOM).roundToPx()
                val p = measurable.measure(constraints.copy(minHeight = full, maxHeight = full))
                val visible = if (last) full else full - CHART_BOTTOM.roundToPx()
                layout(p.width, visible) { p.place(0, 0) }
            },
        ) {
            // vertical grid at the axis ticks and therapy changes (beneath the chart)
            Canvas(Modifier.matchParentSize()) {
                val left = CHART_LEFT.toPx()
                val top = CHART_TOP.toPx()
                val pw = size.width - left - CHART_RIGHT.toPx()
                val ph = size.height - top - CHART_BOTTOM.toPx()
                if (pw > 0f && ph > 0f) {
                    val target = (pw / 64.dp.toPx()).toInt().coerceIn(2, 8)
                    for (t in TimeAxis.dateTicks(window, target, dayMonthPattern = dayMonth)) {
                        val x = TimeAxis.toPx(t.x, window, left, pw)
                        drawLine(grid, Offset(x, top), Offset(x, top + ph), 1f)
                    }
                    for ((t, lane) in tLanes) {
                        val col = tColors[t.name] ?: Color.Gray
                        val x0 = TimeAxis.toPx(t.start.toEpochDay().toDouble(), window, left, pw)
                        val x1 = TimeAxis.toPx((t.end ?: model.today).toEpochDay() + 1.0, window, left, pw)
                        // period as a coloured strip at the top (one row per overlapping therapy), start as a vertical line
                        val a = x0.coerceIn(left, left + pw); val b = x1.coerceIn(left, left + pw)
                        if (b > a) drawRect(col.copy(alpha = 0.9f), Offset(a, top + lane * 4.dp.toPx()), Size(b - a, 3.dp.toPx()))
                        if (x0 >= left && x0 <= left + pw) drawLine(col.copy(alpha = 0.8f), Offset(x0, top), Offset(x0, top + ph), 1.5f * dens / 2f, pathEffect = dash)
                    }
                }
            }
            TimeChart(
                modifier = Modifier.matchParentSize(),
                domain = domain,
                initialWindow = window,
                layers = layers,
                yRange = YRange.Fixed(yLo, yHi),
                yLabel = { v -> yLabel(v) },
                compact = true,
                onWindowChange = onWindowChange,
                minSpanDays = 14.0,
                maxSpanDays = 1500.0,
                valueFormat = { v -> yLabel(v) },
                emptyText = stringResource(R.string.trends_charts_no_data),
                marks = if (last) LocalChartMarks.current?.reportsOnly() else null,   // flares are layers here, the axis belongs to the last track
            )
            Text(
                context.resOr(spec.labelRes, spec.label) + (context.resOr(spec.unitRes, spec.unit).let { u -> if (data.zMode) " (z)" else if (u.isNotEmpty()) " ($u)" else "" }) + lastTxt,
                fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (focused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.align(Alignment.TopStart).padding(start = CHART_LEFT + 2.dp)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)),
            )
        }
    }
}

// ---- Weekly overview (heatmap) ----

private val CELL_W = 24.dp
private val CELL_H = 28.dp
private val LABEL_W = 118.dp

@Composable
internal fun Heatmap(
    model: TrendModel, sel: Pair<TrendMetric, LocalDate>?, zOn: Double, onSel: (Pair<TrendMetric, LocalDate>?) -> Unit,
) {
    val metrics = model.metrics.filter { model.weekly.containsKey(it) }
    val weeks = model.weeks
    val scroll = rememberScrollState()
    val weekFmt = LocalContext.current.dateFormatter(R.string.time_chart_day_month)
    LaunchedEffect(weeks.size) { scroll.scrollTo(scroll.maxValue) }
    val bad = MaterialTheme.colorScheme.error
    val neutral = MaterialTheme.colorScheme.surfaceVariant
    val infl = remember(model) { weeks.filter { w -> model.phases.any { (a, b) -> !w.plusDays(6).isBefore(a) && !w.isAfter(b) } }.toSet() }
    Row(Modifier.fillMaxWidth()) {
        Column(Modifier.width(LABEL_W)) {
            Box(Modifier.height(CELL_H), contentAlignment = Alignment.CenterStart) { Text(stringResource(R.string.trends_charts_week_from), style = MaterialTheme.typography.labelSmall) }
            Box(Modifier.height(CELL_H), contentAlignment = Alignment.CenterStart) { Text(stringResource(R.string.trends_charts_inflammation_phase), fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            for (m in metrics) Box(Modifier.height(CELL_H), contentAlignment = Alignment.CenterStart) {
                Text(stringResource(m.labelRes), fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Column(Modifier.horizontalScroll(scroll)) {
            Row {
                weeks.forEachIndexed { i, w ->
                    Box(Modifier.size(CELL_W, CELL_H), contentAlignment = Alignment.CenterEnd) {
                        // Wider than the cell: grows to the left over the cells without a label, so the last week is not cut off
                        if ((weeks.size - 1 - i) % 4 == 0) Text(modifier = Modifier.wrapContentWidth(Alignment.End, unbounded = true), text = w.format(weekFmt), fontSize = 9.sp, maxLines = 1, softWrap = false)
                    }
                }
            }
            Row {
                for (w in weeks) Box(Modifier.size(CELL_W, CELL_H).padding(1.dp), contentAlignment = Alignment.Center) {
                    if (w in infl) Box(Modifier.fillMaxWidth().height(6.dp).background(MaterialTheme.colorScheme.outline, RoundedCornerShape(3.dp)))
                }
            }
            for (m in metrics) Row {
                for (w in weeks) {
                    val c = model.weekly[m]?.get(w)
                    val picked = sel == (m to w)
                    var mod = Modifier.size(CELL_W, CELL_H).padding(1.dp)
                    if (c != null) {
                        val u = unfavourable(m, c.z)
                        val a = (u / 3.0).coerceIn(0.0, 1.0).toFloat()
                        mod = mod.background(if (u >= zOn) bad.copy(alpha = 0.25f + 0.75f * a) else neutral.copy(alpha = 0.5f), RoundedCornerShape(3.dp))
                        if (picked) mod = mod.border(BorderStroke(2.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(3.dp))
                        mod = mod.clickable { onSel(if (picked) null else m to w) }
                    } else {
                        mod = mod.border(BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)), RoundedCornerShape(3.dp))
                    }
                    Box(mod)
                }
            }
        }
    }
}

// ---- Before lab values ----

@Composable
internal fun EventChart(
    m: TrendMetric, lines: List<EventLine>, minK: Int = -TrendParams.EVENT_WEEKS, maxK: Int = 0, endLabel: String = stringResource(R.string.trends_charts_measurement),
    flare: Boolean = false, groupHigh: String = stringResource(R.string.trends_charts_group_high),
    groupNorm: String = stringResource(R.string.trends_charts_group_normal),
) {
    val bad = MaterialTheme.colorScheme.error
    val ok = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    val nHigh = lines.count { it.high }; val nNorm = lines.size - nHigh
    val nHighBy = eventMeans(lines, true); val nNormBy = eventMeans(lines, false)
    Column {
        Text(
            stringResource(m.labelRes) + "  (" + (if (flare) pluralStringResource(R.plurals.trends_charts_n_flares, lines.size, lines.size)
                else stringResource(R.string.trends_charts_n_groups, nHigh, groupHigh, nNorm, groupNorm)) + ")",
            fontSize = 12.sp,
        )
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val w = size.width; val h = size.height
            val lo = -3.0; val hi = 3.0
            fun px(k: Int) = ((k - minK) / (maxK - minK).toDouble() * w).toFloat()
            fun py(z: Double) = (h - (z.coerceIn(lo, hi) - lo) / (hi - lo) * h).toFloat()
            drawLine(grid, Offset(0f, py(0.0)), Offset(w, py(0.0)), 1.5f)
            drawLine(grid.copy(alpha = 0.5f), Offset(0f, py(1.0)), Offset(w, py(1.0)), 1f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
            for (k in minK..maxK) drawLine(grid.copy(alpha = 0.3f), Offset(px(k), 0f), Offset(px(k), h), 1f)
            fun poly(v: Map<Int, Double>, c: Color, sw: Float) {
                val pts = v.entries.sortedBy { it.key }
                var i = 0
                while (i < pts.size) {   // connect contiguous offsets, do not bridge gaps
                    var j = i
                    while (j + 1 < pts.size && pts[j + 1].key == pts[j].key + 1) j++
                    if (j > i) {
                        val p = Path()
                        for (q in i..j) if (q == i) p.moveTo(px(pts[q].key), py(pts[q].value)) else p.lineTo(px(pts[q].key), py(pts[q].value))
                        drawPath(p, c, style = Stroke(sw))
                    } else drawCircle(c, sw * 1.5f, Offset(px(pts[i].key), py(pts[i].value)))
                    i = j + 1
                }
            }
            for (l in lines) poly(l.values, (if (l.high) bad else ok).copy(alpha = 0.35f), 2f)
            for (high in listOf(false, true)) {
                val stats = eventStats(lines, high).filterValues { it.third >= TrendParams.EVENT_MIN_N }
                val col = if (high) bad else ok
                val pts = stats.entries.sortedBy { it.key }
                var i = 0
                while (i < pts.size) {
                    var j = i
                    while (j + 1 < pts.size && pts[j + 1].key == pts[j].key + 1) j++
                    if (j > i) {
                        val band = Path()
                        for (q in i..j) {
                            val (m, sd, _) = pts[q].value
                            val p = Offset(px(pts[q].key), py(m + (sd ?: 0.0)))
                            if (q == i) band.moveTo(p.x, p.y) else band.lineTo(p.x, p.y)
                        }
                        for (q in j downTo i) {
                            val (m, sd, _) = pts[q].value
                            band.lineTo(px(pts[q].key), py(m - (sd ?: 0.0)))
                        }
                        band.close()
                        drawPath(band, col.copy(alpha = 0.16f))
                    } else {
                        val (m, sd, _) = pts[i].value
                        if (sd != null) drawLine(col.copy(alpha = 0.3f), Offset(px(pts[i].key), py(m + sd)), Offset(px(pts[i].key), py(m - sd)), strokeWidth = 6f)
                    }
                    i = j + 1
                }
                val mean = stats.mapValues { it.value.first }
                if (mean.isNotEmpty()) poly(mean, col, 6f)
            }
        }
        Row(Modifier.fillMaxWidth()) {
            Text(pluralStringResource(R.plurals.trends_charts_weeks, kotlin.math.abs(minK), minK), fontSize = 9.sp, modifier = Modifier.weight(1f))
            Text(endLabel, fontSize = 9.sp)
        }
        val nTxt = (minK..maxK).joinToString(" ") { k -> (nHighBy[k]?.second ?: 0).toString() }
        val highLabel = if (flare) stringResource(R.string.trends_charts_flares) else groupHigh
        Text(stringResource(R.string.trends_charts_n_per_week, highLabel, nTxt), fontSize = 9.sp)
        if (!flare && nNormBy.isNotEmpty()) Text(
            stringResource(R.string.trends_charts_n_per_week, groupNorm, (minK..maxK).joinToString(" ") { k -> (nNormBy[k]?.second ?: 0).toString() }),
            fontSize = 9.sp,
        )
    }
}
