package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Derived absolute electrophoresis fractions (made-up values). */
class ElphDeriveTest {
    private fun matcher(): ParamMatcher {
        val dir = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
        return ParamMatcher.load(File(dir, "mapping.csv").readText(), File(dir, "loinc.csv").readText())
    }

    private val total = BefundRow(1, "Eiweiß, Gesamt-", "70.0", "", "64 - 83", "g/l")
    private val alb = BefundRow(1, "Albumin", "60.0", "", "55.8 - 66.1", "%")
    private val a1 = BefundRow(1, "alpha-1-Globulin", "4.0", "", "", "%")

    @Test fun derivesAbsoluteFractionWithoutReference() {
        val d = ElphDerive.derive(listOf(total, alb, a1), matcher())
        assertEquals(2, d.size)
        val a = d[0]
        assertEquals("Albumin absolut (berechnet)", a.name)
        assertEquals("42.0", a.wert)          // 60 % of 70 g/l
        assertEquals("g/l", a.einheit)
        assertEquals("", a.referenz)   // product of the limits is statistically not a reference range
        assertTrue(a.berechnet.isNotEmpty())
        assertEquals("", d[1].referenz)       // never a reference
        assertEquals("2.8", d[1].wert)
    }

    @Test fun derivedRowsMatchMappingAndLoinc() {
        val m = matcher()
        for (r in ElphDerive.derive(listOf(total, alb, a1), m)) {
            val res = m.match(r.name, r.einheit, r.referenz, r.wert)
            assertEquals(r.name, MatchStatus.BEKANNT, res.status)
            val ziel = res.best!!.ziel
            assertTrue(ziel.endsWith("absolut"))
            assertEquals("g/L", m.info(ziel)!!.ucum)
        }
        // LOINC only where confirmed: the absolute fractions are not yet checked (only a suggestion in loinc.csv)
        assertEquals(null, m.loinc("Elektrophorese-Albumin absolut"))
    }

    @Test fun noTotalProteinNoDerivation() {
        assertEquals(emptyList<BefundRow>(), ElphDerive.derive(listOf(alb, a1), matcher()))
    }

    @Test fun doesNotDuplicateAndHandlesGramPerDecilitre() {
        val m = matcher()
        val once = ElphDerive.derive(listOf(total, alb), m)
        assertEquals(1, once.size)
        assertEquals(emptyList<BefundRow>(), ElphDerive.derive(listOf(total, alb) + once, m))
        val dl = ElphDerive.derive(listOf(total.copy(wert = "7.0", einheit = "g/dl", referenz = "", ziel = "Gesamteiweiß"), alb), m)
        assertEquals("42.0", dl.single().wert)
    }

    @Test fun nonNumericOrOtherUnitIsSkipped() {
        val m = matcher()
        assertEquals(emptyList<BefundRow>(), ElphDerive.derive(listOf(total, alb.copy(wert = "n.n.")), m))
        assertEquals(emptyList<BefundRow>(), ElphDerive.derive(listOf(total, alb.copy(einheit = "g/l")), m))
    }
}
