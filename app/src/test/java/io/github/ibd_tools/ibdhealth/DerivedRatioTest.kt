package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

/** Computed ratios PLR/LMR (synthetic values). */
class DerivedRatioTest {
    private fun d(day: Int) = LocalDate.of(2030, 1, day)
    private fun pt(day: Int, v: Double?, cmp: String? = null) =
        LabPoint(d(day), v, cmp, if (v == null) "" else fmt(v), null, null, null)

    private fun series(name: String, vararg pts: LabPoint) =
        LabSeries(name, name, null, "u", listOf("X"), pts.toList())

    private fun byName(res: List<LabSeries>, n: String) = res.firstOrNull { it.name == "$n (berechnet)" }

    @Test fun plrUndLmr() {
        val all = listOf(
            series("Thrombozyten", pt(1, 300.0), pt(2, 250.0), pt(5, 200.0)),
            series("Lymphozyten absolut", pt(1, 2.0), pt(2, 0.0), pt(3, 1.5)),
            series("Monozyten absolut", pt(1, 0.5), pt(3, 0.6)),
        )
        val res = Fhir.derived(all)
        val plr = byName(res, "PLR")!!
        // 1st: 300/2 = 150; 2nd: denominator 0 skipped; 5th: no lymphocyte value on the same day
        assertEquals(listOf(d(1)), plr.points.map { it.date })
        assertEquals(150.0, plr.points[0].value!!, 1e-12)
        assertEquals("150", plr.points[0].display)
        assertEquals(listOf("Differentialblutbild", "Entzündung"), plr.categories)

        val lmr = byName(res, "LMR")!!
        // 1st: 2/0.5 = 4; 3rd: no monocyte value... yes there is, 1.5/0.6 = 2.5; 2nd: no monocytes
        assertEquals(listOf(d(1), d(3)), lmr.points.map { it.date })
        assertEquals("4", lmr.points[0].display)
        assertEquals("2.5", lmr.points[1].display)
    }

    @Test fun zensierteUndFehlendeEingaenge() {
        val all = listOf(
            series("Thrombozyten", pt(1, 100.0, "<"), pt(2, 210.0)),
            series("Lymphozyten absolut", pt(1, 2.0), pt(2, 1.5, ">")),
        )
        assertNull(byName(Fhir.derived(all), "PLR"))     // everything censored or without partner
        assertNull(byName(Fhir.derived(all), "LMR"))     // monocytes missing completely
    }

    @Test fun rundungAufDreiStellen() {
        val all = listOf(
            series("Thrombozyten", pt(1, 251.0)),
            series("Lymphozyten absolut", pt(1, 1.7)),
        )
        val p = byName(Fhir.derived(all), "PLR")!!.points[0]
        assertEquals("148", p.display)                    // 147.647 -> 3 significant digits
        assertEquals(251.0 / 1.7, p.value!!, 1e-12)
    }

    @Test fun presetFindetBerechneteReihen() {
        val all = Fhir.derived(listOf(
            series("Thrombozyten", pt(1, 300.0)),
            series("Lymphozyten absolut", pt(1, 2.0)),
            series("Monozyten absolut", pt(1, 0.5)),
        ))
        assertNotNull(Presets.find("PLR", all))
        assertNotNull(Presets.find("LMR", all))
    }
}
