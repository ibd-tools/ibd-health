package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PlausibilityCheckTest {
    // Synthetic mapping and values only.
    private fun entry(name: String, unit: String, ref: String) =
        MapEntry(name, unit, name, 1.0, ref, ParamMatcher.parseRef(ref))

    private val byName = listOf(
        entry("Testsalz", "mmol/l", "135-145"),        // narrow range
        entry("Testenzym", "U/l", "10-50"),            // wide range
        entry("Testzellen", "%", "<2.0"),
        entry("Testzellen", "Tsd./µl", "0.01-0.08"),   // same name, other unit
    ).groupBy { ParamMatcher.normName(it.labName) }

    private fun row(name: String, wert: String, ref: String = "", unit: String = "") = BefundRow(1, name, wert, "", ref, unit)

    @Test
    fun truncatedValue() {
        assertTrue(PlausibilityCheck.reasons(row("Irgendwas", "29.", "10 - 30", "µmol/l"), byName).single().contains("unvollständig"))
        assertTrue(PlausibilityCheck.reasons(row("Irgendwas", "29.1", "10 - 30", "µmol/l"), byName).isEmpty())
    }

    @Test
    fun magnitude() {
        assertEquals(1, PlausibilityCheck.reasons(row("Testsalz", "14", "135 - 145", "mmol/l"), byName).size)
        assertEquals(1, PlausibilityCheck.reasons(row("Testenzym", "300", "10 - 50", "U/l"), byName).size)
        // low values in a wide range are legitimate
        assertTrue(PlausibilityCheck.reasons(row("Testenzym", "1", "10 - 50", "U/l"), byName).isEmpty())
        // a percentage must not be compared with the absolute count's range
        assertTrue(PlausibilityCheck.reasons(row("Testzellen", "0.8", "bis 2.0", "%"), byName).isEmpty())
        assertTrue(PlausibilityCheck.reasons(row("Testsalz", "140", "135 - 145", "mmol/l"), byName).isEmpty())
    }

    @Test
    fun splitValue() {
        assertTrue(PlausibilityCheck.reasons(row("Irgendwas (X) 135 175", "15", "5"), byName).single().contains("zerrissen"))
        assertTrue(PlausibilityCheck.reasons(row("Irgendwas", "15", "5", "g/dl"), byName).isEmpty())
    }

    @Test
    fun annotateAppendsToCrossCheck() {
        val m = ParamMatcher(byName.values.flatten(), emptyMap())
        val p = BefundPage("01.01.2026", listOf(row("Testsalz", "14", "135 - 145", "mmol/l").copy(uneinig = "Gegenprobe las Wert „141“")), emptyList())
        val out = PlausibilityCheck.annotate(listOf(p), m)[0].rows[0].uneinig
        assertTrue(out.startsWith("Gegenprobe las Wert „141“; Plausibilität: "))
        val clean = PlausibilityCheck.annotate(listOf(p.copy(rows = listOf(row("Testsalz", "140", "135 - 145", "mmol/l")))), m)
        assertEquals("", clean[0].rows[0].uneinig)
    }

    @Test
    fun numbersInNameWithoutUnit() {
        fun r(name: String, unit: String) = BefundRow(1, name, "317", "", "", unit)
        assertTrue(PlausibilityCheck.reasons(r("Testzellen 12.5 40", ""), emptyMap()).any { it.startsWith("Zahlen im Namen") })
        assertTrue(PlausibilityCheck.reasons(r("Testzellen 12.5 40", "%"), emptyMap()).isEmpty())
        assertTrue(PlausibilityCheck.reasons(r("Testvitamin B12", ""), emptyMap()).isEmpty())
        assertTrue(PlausibilityCheck.reasons(r("Testindex", ""), emptyMap()).isEmpty())
    }
}
