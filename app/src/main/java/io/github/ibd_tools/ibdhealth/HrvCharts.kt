package io.github.ibd_tools.ibdhealth

import androidx.compose.runtime.remember
import kotlin.math.roundToInt
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import java.time.LocalDate

private fun mmss(sec: Double): String { val t = sec.toInt().coerceAtLeast(0); return "%d:%02d".format(t / 60, t % 60) }

/**
 * Beat-by-beat heart rate (60000/RR) over time. The area between curve and mean is
 * primary when the rate is above the mean (faster), tertiary below it (slower). Skipped beats: ring in error.
 * The settling zone (up to [shadeUntilS]) is hatched.
 */
@Composable
fun HrvHrCurve(rr: List<Double>, keep: BooleanArray, fromS: Double, toS: Double, shadeUntilS: Double = 0.0, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val up = cs.primary; val down = cs.tertiary; val bad = cs.error
    val lineC = cs.onSurface; val axisC = cs.outline
    val tm = rememberTextMeasurer()
    val lab = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    val settling = stringResource(R.string.hrv_charts_settling)
    val said = remember(rr, keep) { rr.indices.filter { keep[it] }.map { 60000.0 / rr[it] } }.let { bpm ->
        if (bpm.isEmpty()) stringResource(R.string.time_chart_empty)
        else stringResource(R.string.a11y_heart_rate, bpm.average().roundToInt(), bpm.min().roundToInt(), bpm.max().roundToInt())
    }
    Canvas(modifier.drawingText(said).fillMaxWidth().height(190.dp)) {
        val l = 40.dp.toPx(); val b = 22.dp.toPx(); val tp = 6.dp.toPx(); val r = 4.dp.toPx()
        val w = size.width - l - r; val h = size.height - tp - b
        var t = 0.0
        val pts = ArrayList<Triple<Double, Double, Boolean>>()
        for (i in rr.indices) { t += rr[i] / 1000.0; if (t in fromS..toS) pts += Triple(t, 60000.0 / rr[i], keep[i]) }
        val good = pts.filter { it.third }
        if (good.size < 2) return@Canvas
        val mean = good.map { it.second }.average()
        val lo = Math.floor(good.minOf { it.second } - 2); val hi = Math.ceil(good.maxOf { it.second } + 2)
        fun x(s: Double) = l + ((s - fromS) / (toS - fromS)).toFloat().coerceIn(0f, 1f) * w
        fun y(v: Double) = tp + (h * (1 - (v.coerceIn(lo, hi) - lo) / (hi - lo))).toFloat()
        val ym = y(mean)
        // Settling zone hatched
        if (shadeUntilS > fromS) {
            val x1 = x(minOf(shadeUntilS, toS))
            clipRect(l, tp, x1, tp + h) {
                drawRect(axisC.copy(alpha = 0.10f), Offset(l, tp), Size(x1 - l, h))
                var k = l - h
                while (k < x1) { drawLine(axisC.copy(alpha = 0.35f), Offset(k, tp + h), Offset(k + h, tp), strokeWidth = 1.5f); k += 10.dp.toPx() }
            }
            drawText(tm, settling, Offset(l + 4.dp.toPx(), tp + 2.dp.toPx()), lab)
        }
        // Grid, mean, y labels (bpm)
        for (v in listOf(lo, hi)) { drawLine(axisC.copy(alpha = 0.3f), Offset(l, y(v)), Offset(l + w, y(v)), 1f); }
        drawLine(axisC.copy(alpha = 0.6f), Offset(l, ym), Offset(l + w, ym), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        for (v in listOf(lo, mean, hi)) {
            val txt = tm.measure("%.0f".format(v), lab)
            drawText(txt, topLeft = Offset(l - txt.size.width - 6.dp.toPx(), y(v) - txt.size.height / 2f))
        }
        drawText(tm, "bpm", Offset(2.dp.toPx(), size.height - b + 4.dp.toPx()), lab)
        // Areas
        fun poly(c: androidx.compose.ui.graphics.Color, p: List<Offset>) {
            val path = Path().apply { moveTo(p[0].x, p[0].y); for (k in 1 until p.size) lineTo(p[k].x, p[k].y); close() }
            drawPath(path, c.copy(alpha = 0.38f))
        }
        for (k in 1 until good.size) {
            val a = good[k - 1]; val c = good[k]
            val da = a.second - mean; val dc = c.second - mean
            val xa = x(a.first); val xc = x(c.first)
            if (da * dc >= 0) poly(if (da + dc >= 0) up else down, listOf(Offset(xa, ym), Offset(xa, y(a.second)), Offset(xc, y(c.second)), Offset(xc, ym)))
            else {
                val u = (da / (da - dc)).toFloat(); val xx = xa + u * (xc - xa)
                poly(if (da > 0) up else down, listOf(Offset(xa, ym), Offset(xa, y(a.second)), Offset(xx, ym)))
                poly(if (dc > 0) up else down, listOf(Offset(xx, ym), Offset(xc, y(c.second)), Offset(xc, ym)))
            }
        }
        val line = Path().apply { good.forEachIndexed { k, p -> if (k == 0) moveTo(x(p.first), y(p.second)) else lineTo(x(p.first), y(p.second)) } }
        drawPath(line, lineC, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        for (p in pts) if (!p.third) drawCircle(bad, 4.dp.toPx(), Offset(x(p.first), y(p.second)), style = Stroke(2.dp.toPx()))
        // x labels (time)
        for ((sec, align) in listOf(fromS to 0, (fromS + toS) / 2 to 1, toS to 2)) {
            val txt = tm.measure(mmss(sec - 0.0), lab)
            val cx = x(sec)
            drawText(txt, topLeft = Offset(when (align) { 0 -> cx; 1 -> cx - txt.size.width / 2f; else -> cx - txt.size.width }, size.height - b + 4.dp.toPx()))
        }
    }
}

/** Poincaré plot: each beat against the next (RR in ms). Skipped pairs as a ring in error. */
@Composable
fun HrvPoincare(rr: List<Double>, keep: BooleanArray, fromIdx: Int, toIdx: Int, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val ok = cs.primary.copy(alpha = 0.75f); val bad = cs.error; val axis = cs.outline
    val tm = rememberTextMeasurer()
    val lab = MaterialTheme.typography.labelSmall.copy(color = cs.onSurfaceVariant)
    Canvas(modifier.drawingText(stringResource(R.string.a11y_poincare)).aspectRatio(1f)) {
        val l = 36.dp.toPx(); val b = 20.dp.toPx(); val pad = 4.dp.toPx()
        val w = size.width - l - pad; val h = size.height - b - pad
        val idx = (maxOf(1, fromIdx) until minOf(rr.size, toIdx))
        val good = idx.filter { keep[it] && keep[it - 1] }
        if (good.size < 10) return@Canvas
        val vals = good.flatMap { listOf(rr[it - 1], rr[it]) }.sorted()
        val q1 = vals[(vals.size * 0.01).toInt()]; val q99 = vals[(vals.size * 0.99).toInt().coerceAtMost(vals.size - 1)]
        val padv = maxOf(40.0, (q99 - q1) * 0.25)
        val lo = Math.floor((q1 - padv) / 10) * 10; val hi = Math.ceil((q99 + padv) / 10) * 10
        fun sx(v: Double) = l + ((v.coerceIn(lo, hi) - lo) / (hi - lo)).toFloat() * w
        fun sy(v: Double) = pad + h - ((v.coerceIn(lo, hi) - lo) / (hi - lo)).toFloat() * h
        drawRect(axis.copy(alpha = 0.5f), Offset(l, pad), Size(w, h), style = Stroke(1.5f))
        drawLine(axis.copy(alpha = 0.5f), Offset(l, pad + h), Offset(l + w, pad), 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f)))
        for (i in idx) {
            val both = keep[i] && keep[i - 1]
            val c = Offset(sx(rr[i - 1]), sy(rr[i]))
            if (both) drawCircle(ok, 3.dp.toPx(), c) else drawCircle(bad, 4.dp.toPx(), c, style = Stroke(1.5.dp.toPx()))
        }
        for (v in listOf(lo, hi)) {
            val t1 = tm.measure("%.0f".format(v), lab)
            drawText(t1, topLeft = Offset(l - t1.size.width - 4.dp.toPx(), sy(v) - t1.size.height / 2f))
            drawText(t1, topLeft = Offset(sx(v) - t1.size.width / 2f, pad + h + 3.dp.toPx()))
        }
    }
}

/** Ring with progress (remaining time in the center). */
@Composable
fun HrvRing(progress: Float, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val track = MaterialTheme.colorScheme.outline.copy(alpha = 0.25f)
    val arc = MaterialTheme.colorScheme.primary
    androidx.compose.foundation.layout.Box(modifier, contentAlignment = androidx.compose.ui.Alignment.Center) {
        Canvas(androidx.compose.ui.Modifier.fillMaxSize()) {
            val sw = 12.dp.toPx(); val d = size.minDimension - sw
            val tl = Offset((size.width - d) / 2, (size.height - d) / 2)
            drawArc(track, 0f, 360f, false, tl, Size(d, d), style = Stroke(sw))
            drawArc(arc, -90f, 360f * progress.coerceIn(0f, 1f), false, tl, Size(d, d), style = Stroke(sw, cap = StrokeCap.Round))
        }
        content()
    }
}

/** lnRMSSD trend: morning values as points with 7-day mean; spot measurements only as faint marks (not counted). */
@Composable
fun HrvTrendChart(morning: List<HrvDayPoint>, spots: List<HrvDayPoint>, today: LocalDate, spanDays: Int = 60, modifier: Modifier = Modifier) {
    val dot = MaterialTheme.colorScheme.primary
    val line = MaterialTheme.colorScheme.tertiary
    val faint = MaterialTheme.colorScheme.outline.copy(alpha = 0.45f)
    val start = today.minusDays(spanDays - 1L)
    val m = morning.filter { !it.day.isBefore(start) }
    val sp = spots.filter { !it.day.isBefore(start) }
    val all = (m + sp).map { it.ln }
    if (all.isEmpty()) return
    val r = HrvSeries.rolling(morning, 7, minN = 3).filter { !it.day.isBefore(start) }
    val band = HrvSeries.rollingSd(morning, 7, minN = 3).filter { !LocalDate.ofEpochDay(it.x.toLong()).isBefore(start) }
    val ys = all + if (band.size >= 2) band.flatMap { listOf(it.lo, it.hi) } else emptyList()
    // Window adapts to the available data (at least 7 days, at most spanDays), half a day of margin on each side
    val earliest = (m + sp).minOf { it.day }
    val minWinStart = today.minusDays((spanDays - 1L).coerceAtMost(6L))
    val winStart = earliest.minusDays(1L).coerceIn(start, minWinStart)
    val win = TimeWindow(winStart.toEpochDay() - 0.5, today.toEpochDay() + 0.5)
    val avgLabel = stringResource(R.string.hrv_charts_avg7)
    val spotLabel = stringResource(R.string.hrv_charts_spot)
    val morningLabel = stringResource(R.string.hrv_charts_morning)
    val mPts = m.map { TimePt(it.day.toEpochDay().toDouble(), it.ln) }
    val layers = buildList<ChartLayer> {
        if (band.size >= 2) add(ChartLayer.Band(band, line, 0.16f, gapMax = 7.0))
        if (r.size >= 2) add(ChartLayer.Line(r.map { TimePt(it.day.toEpochDay().toDouble(), it.ln) }, line, 2.dp, gapMax = 7.0, label = avgLabel))
        add(ChartLayer.Points(sp.map { TimePt(it.day.toEpochDay() + it.dayFraction, it.ln) }, faint, 3.dp, label = spotLabel))
        if (mPts.size >= 2) add(ChartLayer.Line(mPts, dot, 1.5.dp, gapMax = 7.0, alpha = 0.75f))
        add(ChartLayer.Points(mPts, dot, 3.5.dp, label = morningLabel))
    }
    TimeChart(
        modifier = modifier.fillMaxWidth().height(150.dp),
        domain = win,
        initialWindow = win,
        layers = layers,
        yRange = YRange.Fixed(ys.min() - 0.15, ys.max() + 0.15),
        interactive = false,
        marks = LocalChartMarks.current,
        minSpanDays = 1.0,
        valueFormat = { v -> String.format(java.util.Locale.getDefault(), "%.2f", v) },
    )
}
