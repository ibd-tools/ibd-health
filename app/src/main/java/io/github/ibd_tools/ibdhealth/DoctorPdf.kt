package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.temporal.ChronoUnit

/** Draws the PDF summary for a doctor's visit (A4, light, printable). */
object DoctorPdf {
    data class Parts(val therapies: Boolean = true, val flares: Boolean = true, val labs: Boolean = true, val stools: Boolean = true, val symptoms: Boolean = true,
                     val week: Boolean = true, val weight: Boolean = false, val exams: Boolean = true)
    class Input(val name: String, val from: LocalDate, val to: LocalDate, val parts: Parts, val data: LabData, val labKeys: Set<String>,
                val stools: List<StoolEntry>, val symptoms: List<SymptomEntry>, val flares: List<Flare>,
                val marks: DayMarks = DayMarks.NONE,
                /** Own notes printed at the top, already as text; empty = left out. */
                val profile: List<String> = emptyList(), val questions: List<String> = emptyList(),
                /** Weight losses the user called intended or unintended. */
                val weightNotes: List<WeightNote> = emptyList(),
                /** Reports with a result, see [ExamResult.inPeriod]. */
                val exams: List<DocEntry> = emptyList())

    private const val W = 595; private const val H = 842; private const val M = 42f
    private const val PLOT = 54f
    private const val MAX_COLUMNS = 5   // measurements per parameter in the table; the chart shows all

    private class Pages(val doc: PdfDocument, val footer: (Int) -> String) {
        var page: PdfDocument.Page? = null; var y = M; var n = 0
        val canvas: Canvas get() = page!!.canvas
        val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 8f; color = Color.DKGRAY }
        fun next() { finish(); page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++n).create()); y = M }
        fun finish() { page?.let { canvas.drawText(footer(n), M, H - 24f, small); doc.finishPage(it) }; page = null }
        fun need(h: Float) { if (page == null || y + h > H - M) next() }
    }

    private fun paint(size: Float, bold: Boolean = false, c: Int = Color.BLACK) = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size; color = c; typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
    }

    /** [weight]: values per day in the period; null = could not be read. */
    fun write(ctx: Context, x: Input, target: File, weight: List<DayVal>? = emptyList()) {
        val df = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(dateLocale())
        fun s(id: Int, vararg a: Any) = ctx.getString(id, *a)
        val doc = PdfDocument()
        try {
            val p = Pages(doc) { s(R.string.pdf_footer, df.format(LocalDate.now()), it) }
            val normal = paint(9.5f); val bold = paint(9.5f, true); val head = paint(12.5f, true); val red = paint(9.5f, true, Color.rgb(170, 20, 20))
            fun layout(t: String, tp: TextPaint, w: Float) = StaticLayout.Builder.obtain(t, 0, t.length, tp, w.toInt().coerceAtLeast(10)).setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
            // The title of a section waits for its first line, so that it never stands alone at the end of a page
            var title: String? = null
            fun titleHeight() = title?.let { layout(it, head, W - 2 * M).height + 14f } ?: 0f
            fun draw(l: StaticLayout, x: Float) { p.canvas.save(); p.canvas.translate(x, p.y); l.draw(p.canvas); p.canvas.restore() }
            /** Makes room for [h] and draws the waiting title. */
            fun begin(h: Float) {
                p.need(titleHeight() + h)
                title?.let { t -> val l = layout(t, head, W - 2 * M); p.y += 10f; draw(l, M); p.y += l.height + 4f }; title = null
            }
            fun text(t: String, tp: TextPaint = normal) { val l = layout(t, tp, W - 2 * M); begin(l.height.toFloat()); draw(l, M); p.y += l.height + 4f }
            fun cells(c: List<Pair<String, TextPaint>>, weights: List<Float>) = c.mapIndexed { i, (t, tp) -> layout(t, tp, (W - 2 * M) * weights[i] / weights.sum() - 6f) }
            fun height(l: List<StaticLayout>) = l.maxOf { it.height } + 5f
            fun drawRow(ls: List<StaticLayout>, weights: List<Float>) {
                var cx = M
                ls.forEachIndexed { i, l -> draw(l, cx); cx += (W - 2 * M) * weights[i] / weights.sum() }
                p.y += height(ls)
                p.canvas.drawLine(M, p.y - 2.5f, W - M, p.y - 2.5f, Paint().apply { color = Color.LTGRAY; strokeWidth = .5f })
            }
            /** [header] is repeated on every page the table goes on. */
            fun table(header: List<String>?, rows: List<List<Pair<String, TextPaint>>>, weights: List<Float>) {
                if (rows.isEmpty()) return
                val top = header?.let { h -> cells(h.map { it to bold }, weights) }; val body = rows.map { cells(it, weights) }; val th = top?.let(::height) ?: 0f
                DoctorSummary.pages(body.map(::height), titleHeight() + th, th, H - M - p.y, H - 2 * M).forEachIndexed { i, range ->
                    if (i > 0) p.next()
                    if (range.isEmpty()) return@forEachIndexed
                    begin(0f); top?.let { drawRow(it, weights) }; for (k in range) drawRow(body[k], weights)
                }
            }
            fun section(id: Int) { title = s(id) }

            val fatigue = Fatigue.LIST.entries(ctx); val free = x.marks.symptomFree

            p.next()
            text(s(R.string.pdf_title), paint(18f, true))
            if (x.name.isNotBlank()) text(x.name.trim(), bold)
            text(s(R.string.pdf_period, df.format(x.from), df.format(x.to)))
            text(s(R.string.pdf_source), p.small)

            // Free text can be longer than a page, so it is drawn line by line
            fun flow(t: String) {
                val l = layout(t, normal, W - 2 * M)
                for (i in 0 until l.lineCount) {
                    val h = (l.getLineBottom(i) - l.getLineTop(i)).toFloat(); begin(h)
                    p.canvas.drawText(t.substring(l.getLineStart(i), l.getLineEnd(i)).trimEnd(), M, p.y + l.getLineBaseline(i) - l.getLineTop(i), normal); p.y += h
                }
                p.y += 4f
            }
            for ((id, lines) in listOf(R.string.profile_title to x.profile, R.string.questions_title to x.questions)) if (lines.isNotEmpty()) {
                section(id); lines.forEach(::flow)
            }

            if (x.parts.therapies) {
                section(R.string.pdf_therapies)
                val l = DoctorSummary.therapies(x.data.therapies, x.from, x.to)
                if (l.isEmpty()) text(s(R.string.pdf_none))
                TherapyRepo.core(ctx); val meds = Med.all(x.data.therapies, TherapyRepo.entries); val plans = DoseLog.plans.entries(ctx)
                fun rhythm(t: Therapy) = meds.firstOrNull { it.name == t.name && it.start == t.start }?.let { DoseCore.log(it, meds, plans, emptyList()).plan }?.takeIf { it.every.on }?.let { rhythmWords(ctx, it) }
                table(null, l.map { t -> listOf(t.name to bold, listOfNotNull(therapyDetails(ctx, t.form, t.dosage, t.longTerm).ifEmpty { null }, rhythm(t)).joinToString(" · ") to normal, "${df.format(t.start)} – ${t.end?.let { df.format(it) } ?: s(R.string.flare_running)}" to normal) }, listOf(3f, 4f, 4f))
            }
            if (x.parts.flares) {
                section(R.string.pdf_flares)
                val l = DoctorSummary.flares(x.flares, x.from, x.to)
                if (l.isEmpty()) text(s(R.string.pdf_none))
                table(null, l.map { f -> listOf("${df.format(f.start)} – ${f.end?.let { df.format(it) } ?: s(R.string.flare_running)}" to bold,
                    s(FlareDefaults.severityLabelRes(f.severity)) + " · " + flareKinds(ctx, f.kinds) to normal, f.note to normal) }, listOf(4f, 4f, 4f))
            }
            if (x.parts.exams && x.exams.isNotEmpty()) {
                section(R.string.pdf_exams)
                table(null, x.exams.map { e -> listOf(df.format(e.date) to bold, s(e.category.labelRes) to normal, e.result.line(ctx) to normal) }, listOf(2.5f, 3f, 6f))
                text(s(R.string.pdf_exams_note), p.small)
            }
            if (x.parts.labs) {
                section(R.string.pdf_labs)
                val l = DoctorSummary.labs(x.data.series, x.labKeys, x.from, x.to, Stats.Opts(UserPrefs(ctx).ignoreLabChanges))
                if (l.isEmpty()) text(s(R.string.pdf_none))
                fun charted(r: DoctorSummary.LabRow) = r.points.count { it.value != null } >= 3
                for (r in l) {
                    val name = r.name + (if (r.unit.isBlank()) "" else " (${prettyUnit(r.unit)})") + (if (r.ref.isEmpty()) "" else " · " + s(R.string.pdf_reference, r.ref))
                    // Where a change of laboratory matters, each value says where it comes from
                    val last = r.points.takeLast(MAX_COLUMNS).map { df.format(it.date) + "\n" + it.shown + (if (it.abnormal) " " + DoctorSummary.mark(it) else "") +
                        (if (r.changes.isEmpty()) "" else it.lab?.let { n -> "\n" + n }.orEmpty()) to if (it.abnormal) red else normal }
                    val weights = List(MAX_COLUMNS) { 1f }; val values = cells(last + List(MAX_COLUMNS - last.size) { "" to normal }, weights)
                    val note = if (r.changes.isEmpty()) null else s(if (charted(r)) R.string.pdf_lab_change_line else R.string.pdf_lab_change)
                    begin(layout(name, bold, W - 2 * M).height + 4f + height(values) + (note?.let { layout(it, p.small, W - 2 * M).height + 4f } ?: 0f) + if (charted(r)) PLOT + 18f else 0f)
                    text(name, bold); drawRow(values, weights); note?.let { text(it, p.small) }
                    if (charted(r)) { chart(p.canvas, r, x.from, x.to, p.y + 2f, p.small, df::format); p.y += PLOT + 18f }
                }
                if (l.any(::charted)) text(s(R.string.pdf_chart_note), p.small)
            }
            val weightNotes = WeightNote.within(x.weightNotes, x.from, x.to)
            if (x.parts.weight) {
                section(R.string.body_stats_title_weight)
                if (weight == null) text(s(R.string.pdf_weight_unread))
                else if (weight.isEmpty()) { if (ctx.checkSelfPermission(BodyRepo.WEIGHT) != PackageManager.PERMISSION_GRANTED) text(s(R.string.pdf_weight_no_access)) else if (weightNotes.isEmpty()) text(s(R.string.pdf_none)) }
                else DoctorSummary.weights(weight)?.let { w ->
                    fun shown(d: DayVal) = df.format(d.date) + ": " + "%.1f kg".format(d.v)
                    text(listOf(w.first, w.last).distinct().joinToString("   –   ", transform = ::shown))
                    val between = listOfNotNull(w.lowest?.let { s(R.string.pdf_weight_lowest, shown(it)) }, w.highest?.let { s(R.string.pdf_weight_highest, shown(it)) })
                    if (between.isNotEmpty()) text(between.joinToString("   ·   "))
                }
                for (n in weightNotes) text(WeightNote.describe(ctx, n))
            }
            if (x.parts.week) {
                section(R.string.week_title)
                val rows = WeekSummary.table(ctx, x.stools, x.symptoms, x.marks, x.to, fatigue)
                table(rows.first(), rows.drop(1).map { r -> r.mapIndexed { j, t -> t to if (j == 0) bold else normal } }, listOf(5f, 4f, 4f))
                text(WeekSummary.note(ctx), p.small)
            }
            if (x.parts.stools) {
                section(R.string.pdf_stools)
                val l = DoctorSummary.stools(x.stools, x.from, x.to, x.marks.noStool, x.symptoms)
                if (l.isEmpty()) text(s(R.string.pdf_none)) else {
                    val extras = l.any { it.nightDays + it.urgentDays + it.lateDays > 0 }
                    val w = listOf(3f, 2f, 3f, 2f, 3f) + if (extras) List(3) { 2.8f } else emptyList()
                    val header = listOf(R.string.pdf_month, R.string.pdf_logged_days, R.string.pdf_per_day, R.string.pdf_blood_days, R.string.pdf_loose).plus(
                        if (extras) listOf(R.string.week_col_night, R.string.week_col_urgent, R.string.week_col_late) else emptyList()).map { s(it) }
                    val mf = DateTimeFormatter.ofPattern("LLLL yyyy")
                    table(header, l.map { m -> listOf(mf.format(m.month), "${m.loggedDays}", m.perDay?.let { "%.1f".format(it) } ?: "–", "${m.bloodDays}", "${m.loose} / ${m.total}").plus(
                        if (extras) listOf(m.nightDays, m.urgentDays, m.lateDays).map { if (it == 0) "–" else "$it" } else emptyList()).map { it to normal } }, w)
                    if (extras) text(s(R.string.week_month_note), p.small)
                }
            }
            if (x.parts.symptoms) {
                section(R.string.pdf_symptoms)
                val l = DoctorSummary.symptoms(x.symptoms, x.from, x.to, x.stools)
                val freeDays = free.count { !it.isBefore(x.from) && !it.isAfter(x.to) }; val tired = Fatigue.summary(fatigue, x.from, x.to, free)
                if (freeDays > 0) text(s(R.string.week_free_total, freeDays))
                tired?.let { text(s(R.string.pdf_fatigue, it.days, it.none, "%.1f".format(it.mean), it.max)); text(s(R.string.fatigue_hint), p.small) }
                if (l.isEmpty()) { if (freeDays == 0 && tired == null) text(s(R.string.pdf_none)) } else {
                    table(listOf(R.string.pdf_symptom, R.string.pdf_days, R.string.pdf_intensity).map { s(it) }, l.map { r -> listOf(StoolDefaults.entryLabel(ctx, r.category), "${r.days}", r.meanIntensity?.let { "%.1f".format(it) } ?: "–").map { it to normal } }, listOf(4f, 2f, 4f))
                }
            }
            p.finish()
            target.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
    }

    /** Line of all measurements with the range of values and the first and last date, interrupted where the laboratory changed; grey area = reference range of the last measurement that has one. */
    private fun chart(c: Canvas, row: DoctorSummary.LabRow, from: LocalDate, to: LocalDate, top: Float, small: TextPaint, date: (LocalDate) -> String) {
        val parts = row.segments(); val v = parts.flatten(); val scale = DoctorSummary.scale(v) ?: return
        val h = PLOT; val left = M + 36f; val right = W - M
        fun y(a: Double) = top + h - 6f - (scale.at(a) * (h - 12f)).toFloat()
        val days = ChronoUnit.DAYS.between(from, to).coerceAtLeast(1)
        fun x(d: LocalDate) = left + 6f + (right - left - 12f) * ChronoUnit.DAYS.between(from, d) / days
        c.drawRect(left, top, right, top + h, Paint().apply { style = Paint.Style.STROKE; color = Color.LTGRAY; strokeWidth = .5f })
        scale.ref?.let { r -> c.drawRect(if (parts.size > 1) x(parts.last().first().date) - 5f else left, r.refHigh?.let(::y) ?: top, right, r.refLow?.let(::y) ?: (top + h), Paint().apply { color = Color.rgb(232, 236, 232) }) }
        for (a in setOf(scale.high, scale.low)) sig(a, 4).let { t ->
            c.drawText(t, left - 4f - small.measureText(t), y(a) + 3f, small); c.drawLine(left - 2.5f, y(a), left, y(a), Paint().apply { color = Color.GRAY; strokeWidth = .5f })
        }
        val first = date(v.first().date); val last = date(v.last().date); val base = top + h + 9f
        if (v.first().date == v.last().date) c.drawText(first, DoctorSummary.dateLabels(x(v[0].date), small.measureText(first), right, 0f, left, right).first, base, small)
        else DoctorSummary.dateLabels(x(v.first().date), small.measureText(first), x(v.last().date), small.measureText(last), left, right).let { (a, b) -> c.drawText(first, a, base, small); c.drawText(last, b, base, small) }
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.rgb(40, 70, 130); strokeWidth = 1.2f }
        val path = Path(); for (part in parts) part.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.date), y(p.value!!)) else path.lineTo(x(p.date), y(p.value!!)) }
        c.drawPath(path, line)
        for (p in v) marker(c, DoctorSummary.marker(p), x(p.date), y(p.value!!), if (p.abnormal) Color.rgb(170, 20, 20) else line.color)
    }

    private fun marker(c: Canvas, m: DoctorSummary.Marker, x: Float, y: Float, color: Int) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }; val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = Color.WHITE }
        val stroke = Paint(fill).apply { style = Paint.Style.STROKE; strokeWidth = 1f }
        when (m) {
            DoctorSummary.Marker.DOT -> c.drawCircle(x, y, 1.8f, fill)
            DoctorSummary.Marker.RINGED -> { c.drawCircle(x, y, 4f, white); c.drawCircle(x, y, 4f, stroke); c.drawCircle(x, y, 2f, fill) }
            DoctorSummary.Marker.UP, DoctorSummary.Marker.DOWN -> {
                val s = if (m == DoctorSummary.Marker.UP) 3.6f else -3.6f
                val t = Path().apply { moveTo(x - 3.6f, y + s * .6f); lineTo(x + 3.6f, y + s * .6f); lineTo(x, y - s); close() }
                c.drawPath(t, white); c.drawPath(t, stroke)
            }
        }
    }
}
