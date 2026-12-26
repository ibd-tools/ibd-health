package io.github.ibd_tools.ibdhealth

import io.github.ibd_tools.ibdhealth.RowCheck.Lock
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** All values are invented. Runs against the real mapping.csv, because the errors came from the interplay with it. */
class RowCheckTest {
    private val dir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
    private val m = ParamMatcher.load(File(dir, "mapping.csv").readText(), File(dir, "loinc.csv").readText())
    private val byName = m.mapping.groupBy { ParamMatcher.normName(it.labName) }
    private fun row(name: String, wert: String, ref: String = "", unit: String = "", flag: String = "") = BefundRow(1, name, wert, flag, ref, unit)
    private fun repaired(r: BefundRow) = RowRepair.apply(listOf(BefundPage("", listOf(r), emptyList())), m)[0].rows[0]
    private fun check(r: BefundRow) = RowCheck.check(r, m, m.match(r.name, r.einheit, r.referenz, r.wert, r.labor)) { RowRepair.suggestName(it, byName) }

    @Test fun highValuesStayAndAreOnlyQuestioned() {
        for ((v, p) in listOf("45" to "4.5", "150" to "1.50")) {
            val r = repaired(row("CRP", v, "< 5", "mg/l"))
            assertEquals(v, r.wert)
            assertEquals(p, check(r).proposal?.wert); assertTrue(Lock.DECIMAL in check(r).locks)
        }
        assertFalse(Lock.DECIMAL in check(row("CRP", "45", "< 5", "mg/l", "+")).locks)                   // printed flag
        assertFalse(Lock.DECIMAL in check(row("CRP", "45", "< 5", "mg/l").copy(digital = true)).locks)   // text layer
    }

    @Test fun groupingPointIsAsked() {
        assertEquals("1250" to "< 50", RowCheck.thousands("1.250", "< 50"))
        assertEquals("5400" to "4000 - 10000", RowCheck.thousands("5.400", "4.000 - 10.000"))
        assertEquals("900" to "1000 - 2000", RowCheck.thousands("900", "1.000 - 2.000"))
        assertNull(RowCheck.thousands("1.250", "0.270 - 4.200"))
        assertNull(RowCheck.thousands("1.250", "< 50", gelesen = "1,250"))
        assertNull(RowCheck.thousands("0.125", "")); assertNull(RowCheck.thousands("12.5", "10 - 20"))
        assertEquals("1250", check(row("Calprotectin", "1.250", "< 50", "µg/g")).proposal?.wert)
    }

    @Test fun unknownUnitGetsNoForeignFactor() {
        assertNull(m.entryFor("Natrium", "Natrium", "mg/dl"))
        assertNull(m.entryFor("CRP", "CRP", ""))
        val c = check(row("Natrium", "320", "", "mg/dl").copy(ziel = "Natrium"))
        assertTrue(Lock.UNIT in c.locks); assertTrue(c.units.any { ParamMatcher.normUnit(it) == "mmol/l" })
        // same quantity: converted exactly; 3 µg/ml = 3 mg/l
        val e = m.entryFor("CRP", "CRP", "µg/ml")!!
        val o = FhirBuild.observation(row("CRP", "3", "", "µg/ml"), "2026-03-05", e, m.info("CRP")!!, emptyList(), "")!!.getJSONObject("valueQuantity")
        assertEquals("mg/L", o.getString("unit")); assertEquals(3.0, o.getDouble("value"), 1e-9)
        assertNotNull(m.entryFor("CRP", "CRP", "", numeric = false))
    }

    @Test fun similarNamesAreNotTheSameTest() {
        for (n in listOf("Anti-HAV", "Anti-HEV", "Masern IgM", "c-ANCA", "Protein C", "Protein S")) {
            val r = repaired(row(n, "positiv", "negativ"))
            assertEquals(n, r.name); assertNull(n, RowRepair.suggestName(n, byName))
            assertNotEquals(n, MatchStatus.BEKANNT, m.match(r.name, r.einheit, r.referenz, r.wert).status)
        }
        assertEquals("Transferrin", RowRepair.suggestName("Transferin", byName))
        val c = check(row("Transferin", "275", "", "mg/dl")); assertTrue(Lock.NAME in c.locks); assertEquals("Transferrin", c.proposal?.name)
    }

    @Test fun otherSpecimenIsNotABloodValue() {
        val r = row("Natrium", "90", "40 - 220", "mmol/l")
        assertTrue(Lock.REFERENCE in check(r).locks)
        val u = r.copy(material = "Urin")
        assertEquals("", RowCheck.target(u, m).ziel); assertTrue(Lock.SPECIMEN in check(u).locks)
        assertEquals("Calprotectin", RowCheck.target(row("Calprotectin", "40", "< 50", "µg/g").copy(material = "Stuhl"), m).ziel)
        assertTrue(check(row("Natrium", "139", "136 - 145", "mmol/l")).locks.isEmpty())
    }

    @Test fun specimenAndScoreComeFromThePage() {
        fun w(t: String, x: Float, y: Float, conf: Float = 0.99f) = RawWord(t, x, y, x + 10f * t.length, y + 20f, conf, 0f, 0)
        val page = RawPage(1000, 1000, listOf(
            w("Kalium", 10f, 100f), w("4.1", 300f, 100f, 0.55f), w("mmol/l", 400f, 100f),
            w("Natrium", 10f, 140f), w("90", 300f, 140f), w("mmol/l", 400f, 140f), w("UR", 600f, 140f),
            w("Urinstatus", 10f, 200f), w("Glucose", 10f, 240f), w("3", 300f, 240f),
            w("Klinische", 10f, 300f), w("Chemie", 120f, 300f), w("Eisen", 10f, 340f), w("80", 300f, 340f)), emptyList())
        val rows = listOf(row("Kalium", "4.1"), row("Natrium", "90"), row("Glucose", "3"), row("Eisen", "80"))
        val a = RowContext.annotate(rows, page, digital = false)
        assertEquals(listOf("", "Urin", "Urin", ""), a.map { it.material })
        assertTrue(a[0].uneinig.contains("55 %")); assertTrue(a.drop(1).all { it.uneinig.isEmpty() })
        assertEquals("", RowContext.annotate(rows, page, digital = true)[0].uneinig)
    }

    @Test fun comparisonSigns() {
        val c = check(row("CRP <", "5", "< 5", "mg/l"))
        assertEquals("<5", c.proposal?.wert); assertEquals("CRP", c.proposal?.name)
        assertEquals(">=90", BefundParser.normValue("≥90")); assertEquals("<=0.5", BefundParser.normValue("≤ 0,5"))
        assertTrue(FhirBuild.isNumeric("≥ 90")); assertFalse(FhirBuild.isNumeric("positiv"))
    }

    @Test fun derivedFlagFollowsTheValue() {
        val r = row("Kalium", "5.9", "3.5 - 5.0", "mmol/l", "+").copy(flagAbgeleitet = true)
        assertEquals("", RowCheck.reflag(r.copy(wert = "3.9")).flag)
        assertEquals("+", RowCheck.reflag(r.copy(wert = "3.9", flagAbgeleitet = false)).flag)
    }

    @Test fun derivedRowsAreRecalculated() {
        val rows = mutableListOf(row("A", "2"), row("B", "4").copy(berechnet = "A × 2"))
        rows[0] = rows[0].copy(wert = "3")
        RowCheck.rederive(rows, 0) { src -> src.map { row("B", (it.wert.toInt() * 2).toString()).copy(berechnet = "A × 2") } }
        assertEquals(listOf("3", "6"), rows.map { it.wert })
    }

    @Test fun datesMustExistAndNotBeInTheFuture() {
        val t = LocalDate.of(2026, 5, 1)
        assertTrue(RowCheck.validDate("30.04.2026", t))
        for (d in listOf("31.04.2026", "45.13.2026", "12.03.2062", "", "1.4.26")) assertFalse(d, RowCheck.validDate(d, t))
    }

    @Test fun collectionDateIsNotThePrintDate() {
        fun w(t: String, x: Float, y: Float) = OcrWord(t, x, y, x + 10f * t.length, y + 20f)
        val t = LocalDate.of(2026, 5, 1)
        val ws = listOf(w("Druck", 10f, 10f), w("14.03.2026", 100f, 10f), w("Entnahmedatum", 10f, 60f), w("10.03.2026", 200f, 60f))
        assertEquals("10.03.2026" to false, BefundParser.findDateInfo(ws, t))
        assertEquals("14.03.2026" to true, BefundParser.findDateInfo(ws.take(2), t))
    }

    @Test fun anotherValueOnTheSameDayIsReported() {
        val e = m.entryFor("CRP", "CRP", "mg/l")!!; val i = m.info("CRP")!!
        fun o(v: String) = FhirBuild.observation(row("CRP", v, "", "mg/l"), "2026-03-05", e, i, emptyList(), "Labor A")!!.toString()
        assertTrue(FhirBuild.changes(listOf(o("120")), listOf(o("120.0"))).isEmpty())
        val c = FhirBuild.changes(listOf(o("95")), listOf(o("120"))).single()
        assertTrue(c.old.contains("120")); assertTrue(c.new.startsWith("95"))
        assertEquals("${c.id}-3", org.json.JSONObject(FhirBuild.withFreeId(o("95"), setOf(c.id, "${c.id}-2"))).getString("id"))
    }

    @Test fun mappingTargets() {
        assertEquals("Pankreas-Amylase", m.match("P-Amylase", "U/L", "13 - 53", "30").best?.ziel)
        assertEquals("ANCA (Suchtest)", m.match("ANCA", "", "negativ", "positiv").best?.ziel)
        assertTrue(m.mapping.filter { it.labUnit == "Index" }.all { m.info(it.ziel)?.ucum.orEmpty() in setOf("", "{index}") })
    }

    @Test fun draftKeepsTheNewFields() {
        val r = row("CRP", "5").copy(flagAbgeleitet = true, digital = true, material = "Urin", datumGeraten = true)
        val d = ImportDraftJson.Draft(1, listOf(r), listOf(ImportDraftJson.Source("a", "application/pdf", listOf(2, 3))))
        assertEquals(d, ImportDraftJson.read(ImportDraftJson.write(d)))
    }

    @Test fun valuesBeyondTheMeasuringLimit() {
        val d = LocalDate.of(2026, 3, 1)
        assertTrue(isHigh(1800.0, ">", 50.0)); assertFalse(isHigh(20.0, ">", 50.0)); assertFalse(isHigh(100.0, "<", 50.0))
        assertTrue(isLow(5.0, "<", 30.0)); assertFalse(isLow(5.0, ">", 30.0))
        val top = LabSample(d, 1800.0, true, 50.0, censored = true, comparator = ">")
        assertEquals(1, inflammationPhases(listOf(top)).size)
        val normal = listOf(25.0, 30.0, 40.0).mapIndexed { i, v -> LabSample(d.minusDays(10L + i), v, false) }
        assertEquals(3, labBaseline(normal + top, d, 0.1)!!.n)
    }

    private fun series(name: String, unit: String, d: LocalDate, v: Double, cmp: String?, lo: Double?, hi: Double?) = LabSeries(
        key = name, name = name, unit = unit, loinc = null, categories = emptyList(),
        points = listOf(LabPoint(d, v, cmp, cmp.orEmpty() + v, lo, hi, null, null)))

    @Test fun ironStatusUsesLimits() {
        val d = LocalDate.of(2026, 3, 1)
        fun verdict(f: LabSeries, c: LabSeries) = Stats.ironStatus(LabData(listOf(f, c), emptyList(), 0)).single().verdict.first()
        val crpHigh = series("CRP", "mg/L", d, 200.0, ">", null, 5.0); val crpLow = series("CRP", "mg/L", d, 1.0, null, null, 5.0)
        assertEquals(UiText(R.string.stats_verdict_deficiency), verdict(series("Ferritin", "ug/L", d, 5.0, "<", 30.0, 400.0), crpLow))
        assertEquals(UiText(R.string.stats_verdict_possible), verdict(series("Ferritin", "ug/L", d, 80.0, null, 30.0, 400.0), crpHigh))
        assertEquals(UiText(R.string.stats_verdict_unclear), verdict(series("Ferritin", "ug/L", d, 50.0, "<", 30.0, 400.0), crpLow))
    }
}
