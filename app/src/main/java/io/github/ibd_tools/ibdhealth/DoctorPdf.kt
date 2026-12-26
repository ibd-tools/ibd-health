package io.github.ibd_tools.ibdhealth

import android.content.Context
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
                     val week: Boolean = true, val weight: Boolean = false)
    class Input(val name: String, val from: LocalDate, val to: LocalDate, val parts: Parts, val data: LabData, val labKeys: Set<String>,
                val stools: List<StoolEntry>, val symptoms: List<SymptomEntry>, val flares: List<Flare>,
                val marks: DayMarks = DayMarks.NONE,
                /** Own notes printed at the top, already as text; empty = left out. */
                val profile: List<String> = emptyList(), val questions: List<String> = emptyList(),
                /** Weight losses the user called intended or unintended. */
                val weightNotes: List<WeightNote> = emptyList())

    private const val W = 595; private const val H = 842; private const val M = 42f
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
            fun text(t: String, tp: TextPaint = normal) {
                val l = layout(t, tp, W - 2 * M); p.need(l.height.toFloat())
                p.canvas.save(); p.canvas.translate(M, p.y); l.draw(p.canvas); p.canvas.restore(); p.y += l.height + 4f
            }
            fun row(cells: List<Pair<String, TextPaint>>, weights: List<Float>) {
                val sum = weights.sum(); val ls = cells.mapIndexed { i, (t, tp) -> layout(t, tp, (W - 2 * M) * weights[i] / sum - 6f) }
                val h = ls.maxOf { it.height } + 5f; p.need(h)
                var cx = M
                ls.forEachIndexed { i, l -> p.canvas.save(); p.canvas.translate(cx, p.y); l.draw(p.canvas); p.canvas.restore(); cx += (W - 2 * M) * weights[i] / sum }
                p.y += h
                p.canvas.drawLine(M, p.y - 2.5f, W - M, p.y - 2.5f, Paint().apply { color = Color.LTGRAY; strokeWidth = .5f })
            }
            fun section(id: Int) { p.need(60f); p.y += 10f; text(s(id), head) }

            p.next()
            text(s(R.string.pdf_title), paint(18f, true))
            if (x.name.isNotBlank()) text(x.name.trim(), bold)
            text(s(R.string.pdf_period, df.format(x.from), df.format(x.to)))
            text(s(R.string.pdf_source), p.small)

            // Free text can be longer than a page, so it is drawn line by line
            fun flow(t: String) {
                val l = layout(t, normal, W - 2 * M)
                for (i in 0 until l.lineCount) {
                    val h = (l.getLineBottom(i) - l.getLineTop(i)).toFloat(); p.need(h)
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
                for (t in l) row(listOf(t.name to bold, listOfNotNull(therapyDetails(ctx, t.form, t.dosage, t.longTerm).ifEmpty { null }, rhythm(t)).joinToString(" · ") to normal, "${df.format(t.start)} – ${t.end?.let { df.format(it) } ?: s(R.string.flare_running)}" to normal), listOf(3f, 4f, 4f))
            }
            if (x.parts.flares) {
                section(R.string.pdf_flares)
                val l = DoctorSummary.flares(x.flares, x.from, x.to)
                if (l.isEmpty()) text(s(R.string.pdf_none))
                for (f in l) row(listOf("${df.format(f.start)} – ${f.end?.let { df.format(it) } ?: s(R.string.flare_running)}" to bold,
                    s(FlareDefaults.severityLabelRes(f.severity)) + " · " + flareKinds(ctx, f.kinds) to normal, f.note to normal), listOf(4f, 4f, 4f))
            }
            if (x.parts.labs) {
                section(R.string.pdf_labs)
                val l = DoctorSummary.labs(x.data.series, x.labKeys, x.from, x.to)
                if (l.isEmpty()) text(s(R.string.pdf_none))
                for (r in l) {
                    p.need(if (r.points.count { it.value != null } >= 3) 120f else 48f)
                    text(r.name + (if (r.unit.isBlank()) "" else " (${prettyUnit(r.unit)})") + (if (r.ref.isEmpty()) "" else " · " + s(R.string.pdf_reference, r.ref)), bold)
                    val last = r.points.takeLast(MAX_COLUMNS)
                    row(last.map { df.format(it.date) + "\n" + it.shown + (if (it.abnormal) " " + mark(it) else "") to if (it.abnormal) red else normal } +
                        List(MAX_COLUMNS - last.size) { "" to normal }, List(MAX_COLUMNS) { 1f })
                    if (r.points.count { it.value != null } >= 3) { chart(p.canvas, r.points, x.from, x.to, p.y + 2f); p.y += 64f }
                }
            }
            val weightNotes = WeightNote.within(x.weightNotes, x.from, x.to)
            if (x.parts.weight && (weight == null || weight.isNotEmpty() || weightNotes.isNotEmpty())) {
                section(R.string.body_stats_title_weight)
                if (weight == null) text(s(R.string.pdf_weight_unread))
                else if (weight.isNotEmpty()) text(listOf(weight.first(), weight.last()).distinct().joinToString("   –   ") { df.format(it.date) + ": " + "%.1f kg".format(it.v) })
                for (n in weightNotes) text(WeightNote.describe(ctx, n))
            }
            if (x.parts.week) {
                section(R.string.week_title)
                WeekSummary.table(ctx, x.stools, x.symptoms, x.marks, x.to).forEachIndexed { i, r ->
                    row(r.mapIndexed { j, t -> t to if (i == 0 || j == 0) bold else normal }, listOf(5f, 4f, 4f))
                }
                text(WeekSummary.note(ctx), p.small)
            }
            if (x.parts.stools) {
                section(R.string.pdf_stools)
                val l = DoctorSummary.stools(x.stools, x.from, x.to, x.marks.noStool, x.symptoms)
                if (l.isEmpty()) text(s(R.string.pdf_none)) else {
                    val extras = l.any { it.nightDays + it.urgentDays + it.lateDays > 0 }
                    val w = listOf(3f, 2f, 3f, 2f, 3f) + if (extras) List(3) { 2.8f } else emptyList()
                    row(listOf(R.string.pdf_month, R.string.pdf_logged_days, R.string.pdf_per_day, R.string.pdf_blood_days, R.string.pdf_loose).plus(
                        if (extras) listOf(R.string.week_col_night, R.string.week_col_urgent, R.string.week_col_late) else emptyList()).map { s(it) to bold }, w)
                    val mf = DateTimeFormatter.ofPattern("LLLL yyyy")
                    for (m in l) row(listOf(mf.format(m.month), "${m.loggedDays}", m.perDay?.let { "%.1f".format(it) } ?: "–", "${m.bloodDays}", "${m.loose} / ${m.total}").plus(
                        if (extras) listOf(m.nightDays, m.urgentDays, m.lateDays).map { if (it == 0) "–" else "$it" } else emptyList()).map { it to normal }, w)
                    if (extras) text(s(R.string.week_month_note), p.small)
                }
            }
            if (x.parts.symptoms) {
                section(R.string.pdf_symptoms)
                val l = DoctorSummary.symptoms(x.symptoms, x.from, x.to, x.stools)
                val free = x.marks.symptomFree.count { !it.isBefore(x.from) && !it.isAfter(x.to) }
                if (free > 0) text(s(R.string.week_free_total, free))
                if (l.isEmpty()) { if (free == 0) text(s(R.string.pdf_none)) } else {
                    row(listOf(R.string.pdf_symptom, R.string.pdf_days, R.string.pdf_intensity).map { s(it) to bold }, listOf(4f, 2f, 4f))
                    for (r in l) row(listOf(StoolDefaults.label(ctx, r.category), "${r.days}", r.meanIntensity?.let { "%.1f".format(it) } ?: "–").map { it to normal }, listOf(4f, 2f, 4f))
                }
            }
            p.finish()
            target.outputStream().use { doc.writeTo(it) }
        } finally { doc.close() }
    }

    private fun mark(p: LabPoint) = when (p.flag) {
        "H" -> "↑"; "L" -> "↓"
        null -> if (p.value != null && p.refHigh != null && p.value > p.refHigh) "↑" else if (p.value != null && p.refLow != null && p.value < p.refLow) "↓" else "!"
        else -> "!"
    }

    /** Line of all measurements; grey area = reference range of the last measurement that has one. */
    private fun chart(c: Canvas, points: List<LabPoint>, from: LocalDate, to: LocalDate, top: Float) {
        val h = 54f; val left = M; val right = W - M; val v = points.filter { it.value != null }
        val ref = points.lastOrNull { it.hasRef }
        val lo = minOf(v.minOf { it.value!! }, ref?.refLow ?: Double.MAX_VALUE); val hi = maxOf(v.maxOf { it.value!! }, ref?.refHigh ?: -Double.MAX_VALUE)
        val span = (hi - lo).takeIf { it > 0 } ?: 1.0
        fun y(a: Double) = top + h - 4f - ((a - lo) / span * (h - 8f)).toFloat()
        val days = ChronoUnit.DAYS.between(from, to).coerceAtLeast(1)
        fun x(d: LocalDate) = left + 4f + (right - left - 8f) * ChronoUnit.DAYS.between(from, d) / days
        c.drawRect(left, top, right, top + h, Paint().apply { style = Paint.Style.STROKE; color = Color.LTGRAY; strokeWidth = .5f })
        if (ref != null) c.drawRect(left, ref.refHigh?.let(::y) ?: top, right, ref.refLow?.let(::y) ?: (top + h), Paint().apply { color = Color.rgb(232, 236, 232) })
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = Color.rgb(40, 70, 130); strokeWidth = 1.2f }
        val path = Path(); v.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.date), y(p.value!!)) else path.lineTo(x(p.date), y(p.value!!)) }
        c.drawPath(path, line)
        for (p in v) c.drawCircle(x(p.date), y(p.value!!), 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = if (p.abnormal) Color.rgb(170, 20, 20) else line.color })
    }
}
