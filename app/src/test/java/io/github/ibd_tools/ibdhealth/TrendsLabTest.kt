package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Synthetic values only. */
class TrendsLabTest {
    private fun pt(d: Int, v: Double?, cmp: String? = null, hi: Double? = null) =
        LabPoint(LocalDate.of(2026, 1, d), v, cmp, "", null, hi, null)
    private fun ser(name: String, unit: String, loinc: String? = null, vararg p: LabPoint) =
        LabSeries("k$name$unit", name, loinc, unit, emptyList(), p.toList())

    @Test fun matchingPrefersLoincAndExcludes() {
        assertTrue(matchesSpec("Irgendein Name", "1988-5", LabSpecs.CRP))
        assertTrue(matchesSpec("CRP", null, LabSpecs.CRP))
        assertTrue(matchesSpec("C-reaktives Protein", null, LabSpecs.CRP))
        assertFalse(matchesSpec("Anti-CRP", null, LabSpecs.CRP))
        assertFalse(matchesSpec("Albumin im Urin", null, LabSpecs.ALBUMIN))
        assertFalse(matchesSpec("Albumin/Kreatinin-Quotient", null, LabSpecs.ALBUMIN))
        assertTrue(matchesSpec("Albumin", null, LabSpecs.ALBUMIN))
        assertFalse(matchesSpec("HbA1c", null, LabSpecs.HB))
        assertFalse(matchesSpec("Hämoglobin A1c", null, LabSpecs.HB))
        assertTrue(matchesSpec("Hämoglobin", null, LabSpecs.HB))
        assertTrue(matchesSpec("Hb", null, LabSpecs.HB))
        assertFalse(matchesSpec("Hba2", null, LabSpecs.HB))
        assertFalse(matchesSpec("Leukozyten im Urin", null, LabSpecs.LEUKO))
        assertFalse(matchesSpec("Leukozytenesterase", null, LabSpecs.LEUKO))
        assertTrue(matchesSpec("Leukozyten", null, LabSpecs.LEUKO))
    }

    @Test fun crpIsConvertedToMgPerL() {
        val s = ser("CRP", "mg/dL", null, pt(1, 0.5, hi = 0.5), pt(2, 1.0, hi = 0.5))
        val (_, smp) = pickLab(listOf(s), LabSpecs.CRP)!!
        assertEquals(5.0, smp[0].value, 1e-6)
        assertEquals(10.0, smp[1].value, 1e-6)
        assertEquals(5.0, smp[0].refHigh!!, 1e-6)
        assertTrue(smp[1].high)
    }

    @Test fun unknownOrIncompatibleUnitIsDiscarded() {
        assertNull(pickLab(listOf(ser("CRP", "mmol/L", null, pt(1, 1.0))), LabSpecs.CRP))
        assertNull(pickLab(listOf(ser("CRP", "", null, pt(1, 1.0))), LabSpecs.CRP))
    }

    @Test fun censoredValuesAreMarked() {
        val (_, smp) = pickLab(listOf(ser("CRP", "mg/L", null, pt(1, 0.6, "<", 5.0), pt(2, 7.0, null, 5.0))), LabSpecs.CRP)!!
        assertTrue(smp[0].censored)
        assertFalse(smp[0].high)
        assertFalse(smp[1].censored)
        assertTrue(smp[1].high)
    }

    @Test fun calprotectinUnitsAreEquivalent() {
        val (_, a) = pickLab(listOf(ser("Calprotectin", "µg/g", null, pt(1, 120.0))), LabSpecs.CALPRO)!!
        val (_, b) = pickLab(listOf(ser("Calprotectin", "mg/kg", null, pt(1, 120.0))), LabSpecs.CALPRO)!!
        assertEquals(a[0].value, b[0].value, 1e-9)
        assertEquals(120.0, a[0].value, 1e-9)
        assertNotNull(pickLab(listOf(ser("Calprotectin im Stuhl", "ug/g", null, pt(1, 5.0))), LabSpecs.CALPRO))
    }

    @Test fun flagLabKeepsOriginalUnit() {
        val s = ser("Leukozyten", "G/l", null, pt(1, 12.0, hi = 10.0))
        val (ser1, smp) = pickLab(listOf(s), LabSpec("Leukozyten", LabSpecs.LEUKO.loincs, LabSpecs.LEUKO.nameStarts, LabSpecs.LEUKO.excludes, null))!!
        assertEquals("G/l", ser1.unit)
        assertTrue(smp[0].high)
    }
}
