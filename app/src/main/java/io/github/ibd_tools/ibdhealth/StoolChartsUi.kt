package io.github.ibd_tools.ibdhealth

import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import androidx.compose.runtime.remember
import java.time.format.DateTimeFormatter
import java.util.Locale

private val MONTH_FMT = DateTimeFormatter.ofPattern("MM/yy")

internal fun stoolDe1(v: Double): String = String.format(Locale.getDefault(), "%.1f", v)

/** Axis label of a period. */
internal fun periodLabel(s: PeriodStat, p: StoolPeriod, dayFmt: DateTimeFormatter): String =
    if (p == StoolPeriod.MONTH) MONTH_FMT.format(s.start) else dayFmt.format(s.start)

/** Detailed label: „02.03.–08.03.2026“; instead of something like „März 2026“, „03/2026“. */
@Composable
internal fun periodTitle(s: PeriodStat, p: StoolPeriod): String {
    val ctx = LocalContext.current
    val full = ctx.dateFormatter(R.string.time_chart_date_full)
    return when (p) {
        StoolPeriod.DAY -> full.format(s.start)
        StoolPeriod.WEEK -> ctx.dateFormatter(R.string.time_chart_day_month_padded).format(s.start) + "–" + full.format(s.end)
        StoolPeriod.MONTH -> DateTimeFormatter.ofPattern("MM/yyyy").format(s.start)
    }
}

/** Space below the plot for dates, recorded days and the title; grows with the font size. */
private fun axisSpace(showDays: Boolean, fontScale: Float) = (if (showDays) 48.dp else 36.dp) * fontScale.coerceAtLeast(1f)
private val STOOL_PLOT = 174.dp

/** Axis titles: y at the top left above the numbers, x centred at the bottom. */
private fun DrawScope.drawAxisTitles(tm: androidx.compose.ui.text.TextMeasurer, yTitle: String?, xTitle: String, style: TextStyle) {
    if (yTitle != null) drawText(tm.measure(yTitle, style), topLeft = Offset(2.dp.toPx(), 1.dp.toPx()))
    val l = tm.measure(xTitle, style)
    drawText(l, topLeft = Offset((size.width - l.size.width) / 2f, size.height - l.size.height - 1.dp.toPx()))
}

/** Labels the x-axis (every k-th period) and, for week/month, "recorded/all days" below. */
private fun DrawScope.drawXAxis(
    tm: androidx.compose.ui.text.TextMeasurer, stats: List<PeriodStat>, period: StoolPeriod,
    left: Float, w: Float, y: Float, style: TextStyle, showDays: Boolean, ax: StoolXAxis, dayFmt: DateTimeFormatter,
) {
    val n = stats.size
    // From the newest backwards, leaving out what would touch the label to its right (the current week or month is narrower)
    var dateLimit = Float.MAX_VALUE; var daysLimit = Float.MAX_VALUE
    val gap = 4.dp.toPx()
    for (i in n - 1 downTo 0) {
        val x = ax.x(i, left, w)
        val l = tm.measure(periodLabel(stats[i], period, dayFmt), style)
        if (x + l.size.width / 2f + gap > dateLimit) continue
        dateLimit = x - l.size.width / 2f
        drawText(l, topLeft = Offset(dateLimit, y))
        if (!showDays) continue
        val l2 = tm.measure("${stats[i].recordedDays}/${stats[i].totalDays}", style)
        if (x + l2.size.width / 2f + gap > daysLimit) continue
        daysLimit = x - l2.size.width / 2f
        drawText(l2, topLeft = Offset(daysLimit, y + 12.dp.toPx() * fontScale.coerceAtLeast(1f)))
    }
}

/** A series of values; null = period without recorded days (the line breaks off there, never 0). */
internal class StoolSeries(val values: List<Double?>, val color: Color, val dashed: Boolean = false)

private fun DrawScope.drawSdBand(
    means: List<Double?>, sds: List<Double?>, color: Color, ax: StoolXAxis,
    left: Float, w: Float, top: Float, h: Float, lo: Double, hi: Double,
) {
    fun py(v: Double) = top + h - ((v.coerceIn(lo, hi) - lo) / (hi - lo)).toFloat() * h
    val n = means.size
    var i0 = 0
    while (i0 < n) {
        if (means[i0] == null) { i0++; continue }
        var i1 = i0
        while (i1 + 1 < n && means[i1 + 1] != null) i1++
        if (i1 > i0) {
            val band = androidx.compose.ui.graphics.Path()
            for (i in i0..i1) {
                val m = means[i] ?: continue; val sd = sds.getOrNull(i) ?: 0.0
                val p = Offset(ax.x(i, left, w), py(m + sd))
                if (i == i0) band.moveTo(p.x, p.y) else band.lineTo(p.x, p.y)
            }
            for (i in i1 downTo i0) {
                val m = means[i] ?: continue; val sd = sds.getOrNull(i) ?: 0.0
                band.lineTo(ax.x(i, left, w), py(m - sd))
            }
            band.close()
            drawPath(band, color.copy(alpha = 0.18f))
        } else {
            val m = means[i0] ?: 0.0; val sd = sds.getOrNull(i0)
            if (sd != null) {
                val x = ax.x(i0, left, w)
                drawLine(color.copy(alpha = 0.3f), Offset(x, py(m + sd)), Offset(x, py(m - sd)), strokeWidth = 6.dp.toPx())
            }
        }
        i0 = i1 + 1
    }
}

private fun DrawScope.drawSeries(s: StoolSeries, ax: StoolXAxis, left: Float, w: Float, top: Float, h: Float, lo: Double, hi: Double, dot: Float) {
    val n = s.values.size
    fun py(v: Double) = top + h - ((v - lo) / (hi - lo)).toFloat() * h
    var prev: Offset? = null
    for (i in 0 until n) {
        val v = s.values[i]
        if (v == null) { prev = null; continue }
        val o = Offset(ax.x(i, left, w), py(v))
        prev?.let {
            drawLine(s.color, it, o, strokeWidth = 2.dp.toPx(),
                pathEffect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx())) else null)
        }
        drawCircle(s.color, dot, o)
        prev = o
    }
}

private fun DrawScope.drawStoolMarks(m: ChartMarks?, c: MarkColors, stats: List<PeriodStat>, ax: StoolXAxis, left: Float, w: Float, bottom: Float) {
    if (m == null || stats.isEmpty()) return
    drawMarks(m, c, left, left + w, bottom, LocalDate.ofEpochDay(ax.lo.toLong()), m.today) { ax.xOfDay(it, -0.5, left, w) }
}

@Composable
private fun Modifier.stoolMarkTaps(m: ChartMarks?, stats: List<PeriodStat>, ax: StoolXAxis, left: androidx.compose.ui.unit.Dp, bottomOf: androidx.compose.ui.unit.Density.(Float) -> Float): Modifier {
    val d = androidx.compose.ui.platform.LocalDensity.current
    val l = with(d) { left.toPx() }; val r = with(d) { 6.dp.toPx() }
    // Days before the axis starts are not drawn and must not catch taps at its left end
    val shown = remember(m, ax.lo) { m?.let { ChartMarks(it.flares, it.reports.filter { e -> e.date.toEpochDay() >= ax.lo }, it.today, it.onReport) } }
    return markTaps(shown, stats, { d.bottomOf(it) }) { day, w -> ax.xOfDay(day, -0.5, l, w - r - l) }
}

/** Chart 1: Bristol mean ± standard deviation per period, threshold line. */
@Composable
internal fun BristolChart(stats: List<PeriodStat>, period: StoolPeriod, threshold: Int, modifier: Modifier = Modifier, entries: List<StoolEntry> = emptyList()) {
    val marks = LocalChartMarks.current; val markColors = markColors()
    val tm = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val grid = cs.outlineVariant; val main = cs.primary; val warn = cs.error
    val style = TextStyle(fontSize = 9.sp, color = cs.onSurfaceVariant)
    val showDays = period != StoolPeriod.DAY
    val ax = StoolXAxis(stats, period, rememberToday().value)
    val dayFmt = LocalContext.current.dateFormatter(R.string.time_chart_day_month_padded)
    val xTitle = stringResource(periodAxisName(period))
    val yTitle = stringResource(R.string.stool_charts_bristol_axis)
    val said = chartSummary(stats.mapNotNull { s -> s.meanBristol?.let { periodLabel(s, period, dayFmt) to it } }, yTitle) { stoolDe1(it) } ?: stringResource(R.string.time_chart_empty)
    Canvas(modifier.drawingText(said).fillMaxWidth().height(STOOL_PLOT + axisSpace(showDays, LocalDensity.current.fontScale)).stoolMarkTaps(marks, stats, ax, 22.dp) { it - axisSpace(showDays, fontScale).toPx() }) {
        val left = 22.dp.toPx(); val right = size.width - 6.dp.toPx(); val w = right - left
        val top = 18.dp.toPx(); val bottom = size.height - axisSpace(showDays, fontScale).toPx(); val h = bottom - top
        fun py(v: Double) = top + h - ((v - 1.0) / 6.0).toFloat() * h
        for (b in 1..7) {
            val y = py(b.toDouble())
            drawLine(grid, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
            val l = tm.measure("$b", style)
            drawText(l, topLeft = Offset(left - l.size.width - 4.dp.toPx(), y - l.size.height / 2f))
        }
        val ty = py(threshold.toDouble())
        drawLine(warn, Offset(left, ty), Offset(right, ty), strokeWidth = 1.5.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f)))
        // Individual measurements as faint small points on their actual day (also show the direction of the spread)
        if (entries.isNotEmpty() && stats.isNotEmpty()) {
            val from = stats.first().start; val to = stats.last().end
            for (e in entries) {
                if (e.deleted) continue
                val d = StoolStats.localDate(e.time, e.zoneId)
                if (d.isBefore(from) || d.isAfter(to)) continue
                drawCircle(main.copy(alpha = 0.55f), 3.dp.toPx(),
                    Offset(ax.xOfDay(d, stoolJitter(e.id), left, w), py(e.bristol.toDouble())))
            }
        }
        val n = stats.size
        // ±SD as a band (fill between) around the mean; interrupted where a period is not recorded
        drawSdBand(stats.map { it.meanBristol }, stats.map { it.sdBristol }, main, ax, left, w, top, h, 1.0, 7.0)
        var prev: Offset? = null
        for (i in 0 until n) {
            val m = stats[i].meanBristol
            if (m == null) { prev = null; continue }
            val o = Offset(ax.x(i, left, w), py(m))
            prev?.let { drawLine(main, it, o, strokeWidth = 2.dp.toPx()) }
            drawCircle(main, 4.dp.toPx(), o)
            prev = o
        }
        drawStoolMarks(marks, markColors, stats, ax, left, w, bottom)
        drawXAxis(tm, stats, period, left, w, bottom + 4.dp.toPx(), style, showDays, ax, dayFmt)
        drawAxisTitles(tm, yTitle, xTitle, style)
    }
}

/** Chart 2: bowel movements per recorded day and of those the number ≥ threshold (day: count, week/month: mean per recorded day). */
@Composable
internal fun CountChart(stats: List<PeriodStat>, period: StoolPeriod, modifier: Modifier = Modifier) {
    val marks = LocalChartMarks.current; val markColors = markColors()
    val tm = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val grid = cs.outlineVariant
    val a = StoolSeries(stats.map { it.stoolsPerRecordedDay }, cs.primary)
    val b = StoolSeries(stats.map { it.highPerRecordedDay }, cs.error, dashed = true)
    val aSd = stats.map { it.sdStoolsPerRecordedDay }
    val bSd = stats.map { it.sdHighPerRecordedDay }
    val style = TextStyle(fontSize = 9.sp, color = cs.onSurfaceVariant)
    val showDays = period != StoolPeriod.DAY
    val ax = StoolXAxis(stats, period, rememberToday().value)
    val bandHi = if (showDays) {
        stats.mapNotNull { it.stoolsPerRecordedDay?.let { m -> m + (it.sdStoolsPerRecordedDay ?: 0.0) } } +
            stats.mapNotNull { it.highPerRecordedDay?.let { m -> m + (it.sdHighPerRecordedDay ?: 0.0) } }
    } else emptyList()
    val maxV = (a.values + b.values).filterNotNull().plus(bandHi).maxOrNull() ?: 1.0
    val (ticks, step) = niceTicks(0.0, maxOf(maxV, 1.0) * 1.05, 4)
    val hi = maxOf(ticks.lastOrNull() ?: 1.0, maxV)
    val dayFmt = LocalContext.current.dateFormatter(R.string.time_chart_day_month_padded)
    val xTitle = stringResource(periodAxisName(period))
    val yTitle = stringResource(if (period == StoolPeriod.DAY) R.string.stool_charts_per_day else R.string.stool_charts_per_recorded_day)
    val said = chartSummary(stats.mapNotNull { s -> s.stoolsPerRecordedDay?.let { periodLabel(s, period, dayFmt) to it } }, yTitle) { stoolDe1(it) } ?: stringResource(R.string.time_chart_empty)
    Canvas(modifier.drawingText(said).fillMaxWidth().height(STOOL_PLOT + axisSpace(showDays, LocalDensity.current.fontScale)).stoolMarkTaps(marks, stats, ax, 28.dp) { it - axisSpace(showDays, fontScale).toPx() }) {
        val left = 28.dp.toPx(); val right = size.width - 6.dp.toPx(); val w = right - left
        val top = 18.dp.toPx(); val bottom = size.height - axisSpace(showDays, fontScale).toPx(); val h = bottom - top
        for (t in ticks) {
            val y = top + h - (t / hi).toFloat() * h
            drawLine(grid, Offset(left, y), Offset(right, y), strokeWidth = 1.dp.toPx())
            val l = tm.measure(tickLabel(t, step), style)
            drawText(l, topLeft = Offset(left - l.size.width - 4.dp.toPx(), y - l.size.height / 2f))
        }
        if (showDays) {
            drawSdBand(b.values, bSd, b.color, ax, left, w, top, h, 0.0, hi)
            drawSdBand(a.values, aSd, a.color, ax, left, w, top, h, 0.0, hi)
        }
        drawSeries(b, ax, left, w, top, h, 0.0, hi, 3.dp.toPx())
        drawSeries(a, ax, left, w, top, h, 0.0, hi, 4.dp.toPx())
        drawStoolMarks(marks, markColors, stats, ax, left, w, bottom)
        drawXAxis(tm, stats, period, left, w, bottom + 4.dp.toPx(), style, showDays, ax, dayFmt)
        drawAxisTitles(tm, yTitle, xTitle, style)
    }
}

/** Chart 3: blood/mucus days, symptoms (point size = highest intensity) and, if marked, symptom-free days per period. */
@Composable
internal fun SymptomDotChart(stats: List<PeriodStat>, period: StoolPeriod, categories: List<String>, modifier: Modifier = Modifier) {
    val marks = LocalChartMarks.current; val markColors = markColors()
    val tm = rememberTextMeasurer()
    val cs = MaterialTheme.colorScheme
    val grid = cs.outlineVariant
    val style = TextStyle(fontSize = 10.sp, color = cs.onSurfaceVariant)
    val small = TextStyle(fontSize = 9.sp, color = cs.onSurfaceVariant)
    val ctx = LocalContext.current
    val rows = listOf(stringResource(R.string.stool_charts_blood), stringResource(R.string.stool_charts_mucus)) + categories.map { StoolDefaults.entryLabel(ctx, it) } +
        (if (stats.any { it.fatigue != null }) listOf(stringResource(R.string.fatigue_scale)) else emptyList()) +
        if (stats.any { it.symptomFreeDays > 0 }) listOf(stringResource(R.string.diary_symptom_free)) else emptyList()
    val fatigueRow = if (stats.any { it.fatigue != null }) categories.size + 2 else -1
    val freeRow = categories.size + if (fatigueRow < 0) 2 else 3
    val dayFmt = LocalContext.current.dateFormatter(R.string.time_chart_day_month_padded)
    val xTitle = stringResource(periodAxisName(period))
    val rowH = 24.dp
    val showDays = period != StoolPeriod.DAY
    val ax = StoolXAxis(stats, period, rememberToday().value)
    val symColor = cs.tertiary; val bloodColor = cs.error; val mucusColor = cs.secondary; val freeColor = cs.primary
    // How many of the shown days, weeks or months have a dot in each row
    val counts = rows.mapIndexed { r, name -> name to stats.count { p -> when (r) {
        0 -> p.bloodDays > 0
        1 -> p.mucusDays > 0
        fatigueRow -> (p.fatigue ?: 0) > 0
        freeRow -> p.symptomFreeDays > 0
        else -> p.symptoms[categories[r - 2]] != null
    } } }
    val said = if (stats.isEmpty()) stringResource(R.string.time_chart_empty) else stringResource(R.string.a11y_dots, xTitle, stats.size, counts.joinToString { "${it.first} ${it.second}" })
    Canvas(modifier.drawingText(said).fillMaxWidth().height(rowH * rows.size + 8.dp + axisSpace(showDays, LocalDensity.current.fontScale)).stoolMarkTaps(marks, stats, ax, 92.dp) { 4.dp.toPx() + rowH.toPx() * rows.size }) {
        val left = 92.dp.toPx(); val right = size.width - 6.dp.toPx(); val w = right - left
        val rh = rowH.toPx(); val top = 4.dp.toPx()
        val n = stats.size
        for (r in rows.indices) {
            val cy = top + rh * r + rh / 2
            drawLine(grid, Offset(left, cy), Offset(right, cy), strokeWidth = 1.dp.toPx())
            val l = tm.measure(rows[r].take(14), style)
            drawText(l, topLeft = Offset(left - l.size.width - 6.dp.toPx(), cy - l.size.height / 2f))
            for (i in 0 until n) {
                val x = ax.x(i, left, w)
                if (r == 0) {
                    if (stats[i].bloodDays > 0) drawCircle(bloodColor, 6.dp.toPx(), Offset(x, cy))
                } else if (r == 1) {
                    if (stats[i].mucusDays > 0) drawCircle(mucusColor, 6.dp.toPx(), Offset(x, cy))
                } else if (r == fatigueRow) {
                    // An empty circle: asked, and there was none
                    stats[i].fatigue?.let { if (it > 0) drawCircle(symColor, (3 + it * 1.2f).dp.toPx(), Offset(x, cy)) else drawCircle(symColor, 3.dp.toPx(), Offset(x, cy), style = Stroke(1.dp.toPx())) }
                } else if (r == freeRow) {
                    if (stats[i].symptomFreeDays > 0) drawCircle(freeColor, 6.dp.toPx(), Offset(x, cy))
                } else {
                    val agg = stats[i].symptoms[categories[r - 2]] ?: continue
                    drawCircle(symColor, (3 + agg.maxIntensity * 1.5f).dp.toPx(), Offset(x, cy))
                }
            }
        }
        drawStoolMarks(marks, markColors, stats, ax, left, w, top + rh * rows.size)
        drawXAxis(tm, stats, period, left, w, top + rh * rows.size + 4.dp.toPx(), small, showDays, ax, dayFmt)
        drawAxisTitles(tm, null, xTitle, small)
    }
}

@Composable
internal fun ChartTitle(text: String, hint: String? = null) {
    Column(Modifier.padding(top = 12.dp, bottom = 2.dp)) {
        Text(text, Modifier.asHeading(), style = MaterialTheme.typography.titleSmall)
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
