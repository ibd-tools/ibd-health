package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ln
import kotlin.random.Random

/**
 * Fills the app with an invented course of disease for screenshots. No value comes from a real person.
 * Runs on an emulator only: on a phone it would mix invented values into real ones, also in Health Connect.
 * Started by tools/demo_emulator.sh, which passes `demo=true`; skipped in ordinary test runs.
 */
@RunWith(AndroidJUnit4::class)
class DemoData {
    private val zone = ZoneId.systemDefault()
    private val today = LocalDate.now()
    private val rnd = Random(20260101)
    private val flareStart = today.minusDays(290)
    private val flareEnd = today.minusDays(215)

    private fun millis(d: LocalDate, h: Int, m: Int) = d.atTime(LocalTime.of(h, m)).atZone(zone).toInstant().toEpochMilli()

    /** 0 = quiet, 1 = height of the invented flare; rises for three weeks and fades out after the end. */
    private fun activity(d: LocalDate): Double {
        val up = (d.toEpochDay() - flareStart.toEpochDay() + 14) / 35.0
        val down = 1 - (d.toEpochDay() - flareEnd.toEpochDay() + 35) / 80.0
        return minOf(up, down, 1.0).coerceAtLeast(0.0)
    }

    @Test fun fill() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("demo") == "true")
        check(Build.HARDWARE in setOf("ranchu", "goldfish")) { "Emulator only" }
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        Welcome.done(ctx)
        diary(ctx); reports(ctx); medications(ctx); hrv(ctx); labs(ctx)
    }

    private fun diary(ctx: Context) {
        val stools = ArrayList<StoolEntry>(); val symptoms = ArrayList<SymptomEntry>(); val fatigue = ArrayList<FatigueEntry>()
        for (back in 400L downTo 0L) {
            val d = today.minusDays(back); val a = activity(d)
            val n = if (back == 0L) 1 else 1 + (a * 5).toInt() + (if (rnd.nextDouble() < 0.35) 1 else 0)
            for (i in 0 until n) {
                val bristol = if (a > 0.3) listOf(5, 6, 6, 7).random(rnd) else listOf(3, 4, 4, 4, 5).random(rnd)
                stools += StoolEntry("demo-s-$back-$i", millis(d, 7 + i * 14 / n, rnd.nextInt(60)), zone.id, bristol,
                    blood = rnd.nextDouble() < a * 0.5, note = "", modified = 1, mucus = rnd.nextDouble() < a * 0.4)
            }
            for ((k, name) in listOf("Bauchschmerz", "Blähungen").withIndex())
                if (back > 0 && rnd.nextDouble() < 0.06 + a * 0.6)
                    symptoms += SymptomEntry("demo-y-$back-$k", millis(d, 10 + k * 3, rnd.nextInt(60)), zone.id, name, (1 + a * 2.4).toInt().coerceIn(1, 3), "", 1)
        }
        for (back in 400L downTo 1L) if (rnd.nextDouble() < 0.8) today.minusDays(back).let { d -> fatigue += Fatigue.of(d, (activity(d) * 3 + rnd.nextDouble(0.0, 1.8)).toInt().coerceIn(0, 4)) }
        assertEquals(null, Fatigue.LIST.putAll(ctx, fatigue))
        StoolRepo.core(ctx).run { mergeStools(stools); mergeSymptoms(symptoms); assertEquals(null, lastError) }
        FlareRepo.core(ctx).run {
            merge(listOf(Flare("demo-f-1", flareStart, flareEnd, 2, setOf(FlareKind.SYMPTOMATISCH, FlareKind.LABOR), "", 1)))
            assertEquals(null, lastError)
        }
    }

    /** Reports without a file, only with their recognised text. The newest one has no result yet, so that a suggestion is shown. */
    private fun reports(ctx: Context) {
        val german = InstrumentationRegistry.getArguments().getString("lang") == "de"
        fun doc(n: Int, back: Long, score: Int, conclusion: Pair<String, String>, assessment: Assessment?) = today.minusDays(back).let { d ->
            val said = if (german) conclusion.first else conclusion.second
            DocEntry("demo-r-$n", d, DocCategory.ENDOSCOPY, if (german) "Koloskopie" else "Colonoscopy", "", emptyList(), 1,
                text = if (german) "Koloskopie\nBefund:\nSES-CD $score\nBeurteilung:\n$said" else "Colonoscopy\nFindings:\nSES-CD $score\nConclusion:\n$said",
                result = if (assessment == null) ExamResult.NONE else ExamResult(assessment.token, mapOf(ExamScore.SES_CD.token to "$score")))
        }
        DocRepo.core(ctx).run {
            merge(listOf(doc(1, 690, 5, "Einzelne Aphthen im terminalen Ileum." to "A few aphthae in the terminal ileum.", Assessment.ACTIVE),
                doc(2, 270, 14, "Ulzerationen im terminalen Ileum und im Zökum." to "Ulcers in the terminal ileum and caecum.", Assessment.ACTIVE),
                doc(3, 120, 4, "Deutlich weniger Entzündung, kleine Aphthen im Ileum." to "Much less inflammation, small aphthae in the ileum.", Assessment.RESPONSE),
                doc(4, 9, 2, "Weitgehend unauffällige Schleimhaut." to "Largely normal mucosa.", null)))
            assertEquals(null, lastError)
        }
        DocRepo.refresh(ctx)
    }

    private fun medications(ctx: Context) {
        val start = today.minusDays(262)
        val german = InstrumentationRegistry.getArguments().getString("lang") == "de"
        val meds = listOf(
            TherapyEntry("demo-t-1", if (german) "Mesalazin" else "Mesalazine", "3 g", today.minusDays(700), null, 1, longTerm = true, form = Route.ORAL),
            TherapyEntry("demo-t-2", if (german) "Budesonid" else "Budesonide", "9 mg", today.minusDays(280), today.minusDays(224), 1, longTerm = false, form = Route.ORAL),
            TherapyEntry("demo-t-3", "Adalimumab", "40 mg", start, null, 1, longTerm = true, form = Route.SC),
        )
        TherapyRepo.core(ctx).run { merge(meds); assertEquals(null, lastError) }
        val med = Med.all(emptyList(), meds).first { it.name == "Adalimumab" }
        val plan = DoseCore.newPlan(med, emptyList()).copy(every = Repeat(2, RepeatUnit.WEEKS), route = Route.SC)
        assertEquals(null, DoseLog.plans.put(ctx, plan))
        val doses = generateSequence(start) { it.plusWeeks(2) }.takeWhile { it.isBefore(today) }
            .mapIndexed { i, d -> Dose("demo-d-$i", plan.id, d, Route.SC) }.toList()
        assertEquals(null, DoseLog.doses.putAll(ctx, doses))
    }

    private fun hrv(ctx: Context) = HrvStore.mergeIn(ctx, (0L..120L).filter { rnd.nextDouble() < 0.8 }.map { back ->
        val rmssd = 42 + rnd.nextDouble(-9.0, 9.0)
        HrvRecord(millis(today.minusDays(back), 7, rnd.nextInt(30)), zone.id, 60,
            HrvStats(rmssd, ln(rmssd), rmssd * 1.25, 58 + rnd.nextDouble(-4.0, 4.0), 0.5, 230, 229, 240.0))
    })

    private suspend fun labs(ctx: Context) {
        /** Name, unit, reference, quiet value, value at the height of the flare, decimals, category (English, German). */
        class P(val name: String, val unit: String, val ref: String, val quiet: Double, val flare: Double, val digits: Int, val category: Pair<String, String>)
        val inflammation = "Inflammation" to "Entzündung"; val blood = "Blood count" to "Blutbild"; val nutrition = "Nutrition" to "Ernährung"
        val params = listOf(
            P("Calprotectin", "µg/g", "<50", 38.0, 910.0, 0, inflammation), P("CRP", "mg/l", "<5", 1.6, 31.0, 1, inflammation),
            P("Hämoglobin", "g/dl", "12.0-15.6", 13.9, 11.2, 1, blood), P("Leukozyten", "/nl", "4.0-10.0", 6.4, 11.3, 1, blood),
            P("Thrombozyten", "/nl", "150-400", 265.0, 455.0, 0, blood), P("Ferritin", "µg/l", "15-150", 74.0, 14.0, 0, nutrition),
            P("Albumin", "g/dl", "3.5-5.2", 4.5, 3.4, 1, nutrition),
        )
        val german = InstrumentationRegistry.getArguments().getString("lang") == "de"
        val series = params.associate { it.name to LabSeries(it.name, it.name, null, it.unit, listOf(if (german) it.category.second else it.category.first), emptyList()) }
        val matcher = MatcherFactory.create(ctx)
        val dates = generateSequence(today.minusDays(728)) { it.plusDays(if (activity(it) > 0.0) 24 else 56) }.takeWhile { it.isBefore(today) }
        for (d in dates) {
            val a = activity(d)
            val rows = params.map { p ->
                val v = (p.quiet + (p.flare - p.quiet) * a) * rnd.nextDouble(0.93, 1.07)
                BefundRow(1, p.name, String.format(Locale.ROOT, "%.${p.digits}f", v), "", p.ref, p.unit, labor = "Example Lab")
            }
            val r = ImportSaver(ctx).save(null, true, matcher, series, "Example Lab", d.format(DateTimeFormatter.ofPattern("dd.MM.yyyy")), rows)
            assertEquals(emptyList<String>(), r.hcFailed); assertEquals(emptyList<String>(), r.hcSkipped)
        }
    }
}
