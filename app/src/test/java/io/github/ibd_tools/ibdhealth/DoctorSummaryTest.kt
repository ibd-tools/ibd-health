package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** All values are invented. */
class DoctorSummaryTest {
    private fun d(s: String) = LocalDate.parse(s)
    private fun w(s: String, v: Double) = DayVal(d(s), v)

    @Test fun aWeightLossThatWasMadeUpForIsStillShown() {
        val a = w("2030-01-05", 80.0); val low = w("2030-04-10", 71.3); val high = w("2030-08-01", 82.4); val z = w("2030-11-20", 79.5)
        assertEquals(DoctorSummary.Weights(a, z, low, high), DoctorSummary.weights(listOf(a, low, high, z)))
        // Nothing is said twice, not even if it only looks the same when rounded
        assertEquals(DoctorSummary.Weights(a, low, null, null), DoctorSummary.weights(listOf(a, w("2030-02-01", 75.0), low)))
        assertEquals(DoctorSummary.Weights(a, z, null, null), DoctorSummary.weights(listOf(a, w("2030-02-01", 80.04), w("2030-03-01", 79.46), z)))
        assertEquals(DoctorSummary.Weights(a, a, null, null), DoctorSummary.weights(listOf(a))); assertEquals(null, DoctorSummary.weights(emptyList()))
    }

    private fun p(v: Double, cmp: String? = null, lo: Double? = null, hi: Double? = 50.0, flag: String? = null) = LabPoint(d("2030-01-01"), v, cmp, "", lo, hi, flag)

    @Test fun pointsDifferInShapeNotOnlyInColour() {
        assertEquals(listOf(DoctorSummary.Marker.DOT, DoctorSummary.Marker.RINGED, DoctorSummary.Marker.RINGED, DoctorSummary.Marker.UP, DoctorSummary.Marker.UP, DoctorSummary.Marker.DOWN),
            listOf(p(20.0), p(900.0), p(20.0, flag = "A"), p(1000.0, ">"), p(1000.0, ">="), p(28.0, "<")).map(DoctorSummary::marker))
    }

    @Test fun theScaleCoversValuesAndReference() {
        val s = DoctorSummary.scale(listOf(p(120.0), p(900.0)))!!; assertEquals(50.0, s.low, 0.0); assertEquals(900.0, s.high, 0.0)
        assertEquals(0.0, s.at(50.0), 0.0); assertEquals(1.0, s.at(900.0), 0.0)
        assertEquals(0.5, DoctorSummary.scale(listOf(p(7.0, hi = null)))!!.at(7.0), 0.0); assertEquals(null, DoctorSummary.scale(emptyList()))
    }

    @Test fun dateLabelsStayInsideAndApart() {
        assertEquals(80f to 380f, DoctorSummary.dateLabels(100f, 40f, 400f, 40f, 50f, 500f))
        for ((a, b) in listOf(55f to 60f, 490f to 495f, 200f to 210f, 52f to 498f)) {
            val (x, y) = DoctorSummary.dateLabels(a, 40f, b, 40f, 50f, 500f)
            assertTrue("$a $b: $x $y", x >= 50f && x + 46f <= y && y + 40f <= 500f)
        }
    }

    @Test fun valuesBeyondTheMeasuringLimitGetAnArrowToo() {
        assertEquals(listOf("↑", "↓", "↑", "↓", "!"), listOf(p(50.0, ">"), p(12.0, "<", lo = 12.0), p(51.0), p(9.0, lo = 12.0), p(20.0, flag = "A")).map(DoctorSummary::mark))
    }

    @Test fun criticalAndUnspecificFlagsShowTheDirectionToo() {
        assertEquals(listOf("↑", "↓", "↑", "↓", "!"), listOf(p(51.0, flag = "HH"), p(9.0, flag = "LL"), p(51.0, flag = "A"), p(9.0, lo = 12.0, flag = "A"), p(20.0, flag = "A")).map(DoctorSummary::mark))
    }

    @Test fun tablesKeepTitleHeadingsAndFirstRowTogether() {
        val rows = List(5) { 20f }
        assertEquals(listOf(0..4), DoctorSummary.pages(rows, 30f, 10f, 200f, 200f))
        // Title and headings fit, the first row does not
        assertEquals(listOf(0 until 0, 0..4), DoctorSummary.pages(rows, 30f, 10f, 45f, 200f))
        // The headings take their space on the next page as well
        assertEquals(listOf(0..1, 2..3, 4..4), DoctorSummary.pages(rows, 30f, 10f, 70f, 65f))
        // A row larger than a page does not run forever
        assertEquals(listOf(0..0, 1..1), DoctorSummary.pages(listOf(500f, 20f), 30f, 10f, 200f, 200f))
    }

    private fun lab(s: String, v: Double?, lab: String?) = LabPoint(d(s), v, null, "", null, 50.0, null, lab)
    private fun series(name: String, loinc: String? = null, vararg p: LabPoint) = LabSeries("k:$name", name, loinc, "", emptyList(), p.toList())

    @Test fun aChangeOfLaboratoryShowsForCalprotectinOnlyUnlessAskedFor() {
        val p = arrayOf(lab("2030-01-01", 100.0, "Labor A"), lab("2030-02-01", null, "Labor A"), lab("2030-03-01", 400.0, "Labor B"), lab("2030-04-01", 300.0, "Labor B"))
        val l = listOf(series("Calprotectin", null, *p), series("Stool marker", "38445-3", *p), series("Ferritin", null, *p)); val keys = l.mapTo(HashSet()) { it.key }
        fun rows(o: Stats.Opts) = DoctorSummary.labs(l, keys, d("2030-01-01"), d("2030-12-31"), o)
        assertEquals(listOf(setOf(2), setOf(2), emptySet()), rows(Stats.Opts()).map { it.changes })
        assertEquals(listOf(1, 2), rows(Stats.Opts())[0].segments().map { it.size }); assertEquals(listOf(3), rows(Stats.Opts())[2].segments().map { it.size })
        assertEquals(setOf(2), rows(Stats.Opts(ignoreLabChanges = false))[2].changes)
    }

    @Test fun englishNamesArePreselected() {
        val p = LabPoint(d("2030-01-01"), 1.0, null, "", null, null, "N")
        val yes = listOf("C-reactive protein", "Hemoglobin", "White blood cells", "Platelets", "Faecal calprotectin", "Serum ferritin", "Leukozyten").map { series(it, null, p) } + series("Anything", "718-7", p)
        val no = listOf("Hemoglobin A1c", "Sodium", "Mean platelet volume", "Potassium").map { series(it, null, p) }
        assertEquals(yes.mapTo(HashSet()) { it.key }, DoctorSummary.preselect(yes + no, d("2029-01-01"), d("2030-12-31")))
    }

    @Test fun currentMedicationsComeFirst() {
        fun t(n: String, s: String, e: String?) = Therapy(n, d(s), e?.let(::d), "")
        val l = listOf(t("Ended", "2030-03-01", "2030-03-01"), t("Long", "2029-01-01", null), t("Planned end", "2030-02-01", "2031-01-01"), t("Earlier", "2030-01-01", "2030-01-20"))
        assertEquals(listOf("Planned end", "Long", "Ended", "Earlier"), DoctorSummary.therapies(l, d("2030-01-01"), d("2030-06-30")).map { it.name })
    }
}
