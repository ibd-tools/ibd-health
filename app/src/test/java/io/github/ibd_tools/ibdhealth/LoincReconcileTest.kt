package io.github.ibd_tools.ibdhealth

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Synthetic catalog with made-up codes (valid check digit), no real LOINC data. */
class LoincReconcileTest {
    private class MemStore : PrefsStore {
        val m = HashMap<String, String>()
        override fun getString(key: String) = m[key]
        override fun putString(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    private fun code(n: Int): String = (0..9).map { "$n-$it" }.first { loincValid(it) }
    private val cK1 = code(9200001)
    private val cK2 = code(9200002)
    private val cHb = code(9200003)
    private val cOrd = code(9200004)
    private val cFhir = code(9200005)

    private val cat = listOf(
        CatalogEntry(cK1, "Potassium", "SCnc", "Ser/Plas", "Potassium [Moles/volume] in Serum or Plasma", scale = "Qn", ucum = "mmol/L",
            deLong = "Kalium im Serum oder Plasma", deComponent = "Kalium", deSystem = "Serum/Plasma"),
        CatalogEntry(cK2, "Potassium", "SCnc", "Bld", "Potassium [Moles/volume] in Blood", scale = "Qn", ucum = "mmol/L",
            deLong = "Kalium im Blut", deComponent = "Kalium", deSystem = "Blut"),
        CatalogEntry(cHb, "Hemoglobin", "MCnc", "Bld", "Hemoglobin [Mass/volume] in Blood", rank = 5, scale = "Qn", ucum = "g/dL",
            deLong = "Hämoglobin im Blut", deComponent = "Hämoglobin", deSystem = "Blut"),
        CatalogEntry(cOrd, "Hemoglobin", "Pr", "Urine", "Hemoglobin [Presence] in Urine", scale = "Ord", deLong = "Hämoglobin im Urin"),
    )

    private fun s(name: String, unit: String, loinc: String? = null, key: String = "k:$name") =
        LabSeries(key, name, loinc, unit, listOf("Labor"), listOf(LabPoint(LocalDate.of(2025, 1, 1), 1.0, null, "1", null, null, null)))

    private val series = listOf(
        s("Kalium", "mmol/L"), s("Hämoglobin", "g/dL"), s("Zzzxqy", "mg/L"),
        s("Mit Code", "mg/L", cFhir), s("NLR", ""), s("Ratio", "", key = "derived:ratio"),
    )

    @Test fun classifiesAndSorts() {
        val r = LoincReconcile.analyse(series, cat, emptyMap(), byDesign = setOf(ParamMatcher.normName("NLR")))
        assertEquals(listOf("Kalium", "Hämoglobin", "Zzzxqy"), r.items.map { it.name })
        assertEquals(listOf(LoincReconcile.Kind.MEHRDEUTIG, LoincReconcile.Kind.EINDEUTIG, LoincReconcile.Kind.KEINE), r.items.map { it.kind })
        assertTrue(r.items[0].candidates.size >= 2)
        assertEquals(cHb, r.items[1].candidates.first().entry.code)
        assertTrue(r.items[2].candidates.isEmpty())
        assertEquals(1, r.mitLoinc); assertEquals(3, r.ohneLoinc); assertEquals(0, r.zugeordnet)
    }

    @Test fun assignmentsMoveItemsToDone() {
        val r = LoincReconcile.analyse(series, cat, mapOf("kalium" to cK1, "Zzzxqy" to "9200009-1"), byDesign = setOf("nlr"))
        assertEquals(listOf("Hämoglobin", "Zzzxqy"), r.items.map { it.name })   // invalid code does not count
        assertEquals(2, r.mitLoinc); assertEquals(2, r.ohneLoinc); assertEquals(1, r.zugeordnet)
        assertEquals(Triple(2, 2, 1), LoincReconcile.counts(series, mapOf("Kalium" to cK1), setOf("nlr")))
    }

    @Test fun preparedIsReusable() {
        val p = LoincReconcile.prepare(series, cat, setOf("nlr"))
        assertEquals(3, p.resolve(emptyMap()).ohneLoinc)
        assertEquals(2, p.resolve(mapOf("Kalium" to cK1)).ohneLoinc)
    }

    @Test fun unitFit() {
        val e = cat[2]   // g/dL
        assertEquals(LoincReconcile.UnitFit.PASST, LoincReconcile.unitFit("g/L", e))
        assertEquals(LoincReconcile.UnitFit.MOLMASSE, LoincReconcile.unitFit("mmol/L", e))
        assertEquals(LoincReconcile.UnitFit.PASST_NICHT, LoincReconcile.unitFit("U/L", e))
        assertEquals(LoincReconcile.UnitFit.UNBEKANNT, LoincReconcile.unitFit("", e))
    }

    @Test fun byDesignFromCsv() {
        val csv = "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\nNLR,,,,1,0,\nCRP,1988-5,,mg/L,1,1,x\nX,,2345-7,mg/L,1,0,\nY,,,mg/L,1,1,\n"
        assertEquals(setOf("nlr"), LoincReconcile.byDesignNames(csv))
    }

    @Test fun storeAndCsv() {
        val core = LoincAssignmentCore(MemStore())
        assertNotNull(core.assign("Kalium", "2345-8", "mmol/L"))      // wrong check digit
        assertNull(core.assign("Kalium", cK1, "mmol/L", "2030-01-02"))
        assertNull(core.addAlias("Kalium", "mmol/L", "K"))
        assertNull(core.assign("Name, mit \"Komma\"", cHb, "g/dL", "2030-01-03"))
        assertNull(core.assign("kalium", cK2, "mmol/L", "2030-01-04"))  // replaced
        assertEquals(2, core.all().size)
        assertEquals(listOf("K"), core.all().first { it.name == "kalium" }.aliases)
        val lines = core.csv().trim().split("\n")
        assertEquals("parameter,loinc,einheit,geprueft_am,aliase", lines[0])
        assertEquals("\"Name, mit \"\"Komma\"\"\",$cHb,g/dL,2030-01-03,[]", lines[1])
        assertEquals("kalium,$cK2,mmol/L,2030-01-04,\"[\"\"K\"\"]\"", lines[2])
        core.remove("KALIUM")
        assertEquals(1, core.all().size)
    }

    @Test fun overlayFillsMissingOnly() {
        val a = listOf(LoincAssignment("Kalium", cK1, "mmol/L", "d"), LoincAssignment("Mit Code", cK2, "", "d"))
        val o = LoincReconcile.overlay(series, a)
        assertEquals(cK1, o.first { it.name == "Kalium" }.loinc)
        assertEquals(cFhir, o.first { it.name == "Mit Code" }.loinc)
        assertNull(o.first { it.name == "Zzzxqy" }.loinc)
    }

    @Test fun derivedElphAbsoluteFractionsAreOfferedAsSuggestionsOnly() {
        val cb1 = code(9200011); val cb2 = code(9200012); val cOther = code(9200013)
        val tsv = "LOINC_NUM\tCOMPONENT\tPROPERTY\tSYSTEM\tSCALE_TYP\tCLASS\tLONG_COMMON_NAME\tEXAMPLE_UCUM_UNITS\tCOMMON_TEST_RANK\tdeDE15_LONG_COMMON_NAME\tdeDE15_COMPONENT\tdeDE15_SYSTEM\n" +
            "$cb1\tBeta 1 globulin\tMCnc\tSer/Plas\tQn\tCHEM\tBeta 1 globulin [Mass/volume] in Serum or Plasma by Electrophoresis\tg/dL\t\tBeta-1-Globulin im Serum oder Plasma per Elektrophorese\tBeta-1-Globulin\tSerum/Plasma\n" +
            "$cb2\tBeta 1 globulin\tMCnc\tSer/Plas\tQn\tCHEM\tBeta 1 globulin [Mass/volume] in Serum or Plasma by Electrophoresis (variant)\tg/dL\t\tBeta-1-Globulin im Serum oder Plasma per Elektrophorese, Variante\tBeta-1-Globulin\tSerum/Plasma\n" +
            "$cOther\tSodium\tSCnc\tSer/Plas\tQn\tCHEM\tSodium [Moles/volume] in Serum or Plasma\tmmol/L\t\tNatrium im Serum oder Plasma\tNatrium\tSerum/Plasma\n"
        val catalog = LoincCatalog.parseTsv(java.io.StringReader(tsv))
        assertEquals(3, catalog.size)
        val loincCsv = "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\n" +
            "Elektrophorese-beta-1-Globulin absolut,,,g/L,1,1,\nElektrophorese-Albumin absolut,,2862-1,g/L,1,1,\nNLR,,,,1,0,\n"
        val byDesign = LoincReconcile.byDesignNames(loincCsv)
        assertEquals(setOf("nlr"), byDesign)   // export=1 without code: suggestion pending, not „intentionally without code“
        val ser = listOf(
            s("Elektrophorese-beta-1-Globulin absolut", "g/L"),
            s("beta-1-Globulin absolut (berechnet)", "g/L"),
            s("NLR", ""),
        )
        val p = LoincReconcile.prepare(ser, catalog, byDesign)
        val r = p.resolve(emptyMap())
        assertEquals(listOf("Elektrophorese-beta-1-Globulin absolut", "beta-1-Globulin absolut (berechnet)"), r.items.map { it.name }.sortedBy { if (it.startsWith("E")) 0 else 1 })
        assertEquals(0, r.mitLoinc); assertEquals(2, r.ohneLoinc); assertEquals(0, r.zugeordnet)   // nothing assigned automatically
        val it0 = r.items.first { it.name.startsWith("Elektrophorese") }
        assertTrue(it0.kind == LoincReconcile.Kind.MEHRDEUTIG || it0.kind == LoincReconcile.Kind.EINDEUTIG)
        assertTrue(it0.candidates.any { it.entry.code == cb1 })
        assertTrue(it0.candidates.none { it.entry.code == cOther && it.score >= LoincReconcile.STRONG })
        assertEquals(LoincReconcile.UnitFit.PASST, it0.candidates.first { it.entry.code == cb1 }.fit)   // g/L fits g/dL
        // Only the user assigns
        assertEquals(1, p.resolve(mapOf("Elektrophorese-beta-1-Globulin absolut" to cb1)).zugeordnet)
    }

    @Test fun onlyOpenSeriesAreComputed() {
        val ser = listOf(
            s("F1", "mg/L", cFhir), s("F2", "mg/L", cFhir), s("F3", "mg/L", cFhir),
            s("Kalium", "mmol/L"), s("Hämoglobin", "g/dL"),            // assigned by the user
            s("Open1", "mg/L"), s("Open2", "mg/L"), s("Open3", "mg/L"), s("Open4", "mg/L"),
        )
        val assign = mapOf("Kalium" to cK1, "hämoglobin" to cHb)
        val seen = ArrayList<Int>()
        val cache = HashMap<String, LoincReconcile.Item>()
        val p = LoincReconcile.prepare(ser, cat, emptySet(), assign, cache) { _, t -> seen += t }
        assertEquals(4, cache.size)                 // only open ones computed
        assertEquals(setOf(4), seen.toSet())        // progress counts only 4
        val r = p.resolve(assign)
        assertEquals(listOf("Open1", "Open2", "Open3", "Open4"), r.items.map { it.name })
        assertEquals(listOf("Hämoglobin", "Kalium"), r.assigned.map { it.name })
        assertEquals(cHb, r.assigned[0].code)
        assertEquals(5, r.mitLoinc); assertEquals(4, r.ohneLoinc); assertEquals(2, r.zugeordnet)
        assertEquals(Triple(5, 4, 2), LoincReconcile.counts(ser, assign, emptySet()))
        // assignment removed: series becomes open, cache of the others stays
        val p2 = LoincReconcile.prepare(ser, cat, emptySet(), mapOf("Kalium" to cK1), cache)
        assertEquals(5, cache.size)
        assertEquals(5, p2.resolve(mapOf("Kalium" to cK1)).ohneLoinc)
    }

    @Test fun matchReasonsDistinguishMatchMismatchAndUnknown() {
        val hb = cat[2]   // Hemoglobin, MCnc, Bld, Qn, g/dL
        val rExact = LoincReconcile.matchReasons("Hämoglobin", "g/dL", hb)
        fun st(rs: List<LoincReconcile.MatchReason>, d: LoincReconcile.ReasonDimension) = rs.first { it.dimension == d }
        assertEquals(LoincReconcile.ReasonStatus.MATCH, st(rExact, LoincReconcile.ReasonDimension.NAME).status)
        assertEquals(LoincReconcile.ReasonStatus.UNKNOWN, st(rExact, LoincReconcile.ReasonDimension.SYSTEM).status)   // report gives no information
        assertEquals(LoincReconcile.ReasonStatus.MATCH, st(rExact, LoincReconcile.ReasonDimension.PROPERTY).status)
        assertEquals(LoincReconcile.ReasonStatus.MATCH, st(rExact, LoincReconcile.ReasonDimension.SCALE).status)
        assertEquals(LoincReconcile.ReasonStatus.UNKNOWN, st(rExact, LoincReconcile.ReasonDimension.METHOD).status)
        assertEquals(LoincReconcile.ReasonStatus.MATCH, st(rExact, LoincReconcile.ReasonDimension.UNIT).status)
        assertTrue(st(rExact, LoincReconcile.ReasonDimension.UNIT).detail.res == R.string.loinc_reconcile_unit_example)

        val rConv = LoincReconcile.matchReasons("Hämoglobin", "g/L", hb)
        assertEquals(LoincReconcile.ReasonStatus.MATCH, st(rConv, LoincReconcile.ReasonDimension.UNIT).status)
        assertTrue(st(rConv, LoincReconcile.ReasonDimension.UNIT).detail.res == R.string.loinc_reconcile_unit_convertible)

        val rMol = LoincReconcile.matchReasons("Hämoglobin", "mmol/L", hb)
        assertEquals(LoincReconcile.ReasonStatus.MISMATCH, st(rMol, LoincReconcile.ReasonDimension.PROPERTY).status)
        assertEquals(LoincReconcile.ReasonStatus.UNKNOWN, st(rMol, LoincReconcile.ReasonDimension.UNIT).status)

        val rSpecOk = LoincReconcile.matchReasons("Kalium Serum", "mmol/L", cat[0])
        assertEquals(LoincReconcile.ReasonStatus.MATCH, st(rSpecOk, LoincReconcile.ReasonDimension.SYSTEM).status)
        val rSpecBad = LoincReconcile.matchReasons("Kalium Urin", "mmol/L", cat[0])
        assertEquals(LoincReconcile.ReasonStatus.MISMATCH, st(rSpecBad, LoincReconcile.ReasonDimension.SYSTEM).status)

        val rScaleBad = LoincReconcile.matchReasons("Hämoglobin", "g/dL", cat[3])   // Ord with unit g/dL
        assertEquals(LoincReconcile.ReasonStatus.MISMATCH, st(rScaleBad, LoincReconcile.ReasonDimension.SCALE).status)
    }

    @Test fun singleLeadingCandidateWithDimensionMismatchIsNotStrong() {
        val cSingle = code(9200021)
        val onlyMismatch = listOf(
            CatalogEntry(cSingle, "Ferritin", "MCnc", "Ser/Plas", "Ferritin [Mass/volume] in Serum or Plasma",
                rank = 10, scale = "Qn", ucum = "ug/L", deLong = "Ferritin im Serum oder Plasma", deComponent = "Ferritin", deSystem = "Serum/Plasma"),
        )
        // High name similarity, but unit U/L fits neither MCnc nor ug/L → KEINE (not EINDEUTIG), candidate stays visible
        val item = LoincReconcile.itemFor("Ferritin", "k:ferritin", "U/L", onlyMismatch)
        assertEquals(LoincReconcile.Kind.KEINE, item.kind)
        assertEquals(1, item.candidates.size)
        assertTrue(LoincReconcile.hasDimensionMismatch(item.candidates.first()))

        // Same parameter, compatible unit ng/mL (convertible with ug/L) → EINDEUTIG
        val ok = LoincReconcile.itemFor("Ferritin", "k:ferritin", "ng/mL", onlyMismatch)
        assertEquals(LoincReconcile.Kind.EINDEUTIG, ok.kind)
    }

    @Test fun closeScoringCandidatesRemainAmbiguous() {
        val second = cat[0].copy(code = code(9200022))
        val item = LoincReconcile.itemFor("Kalium", "k:kalium", "mmol/L", listOf(cat[0], second))
        assertEquals(LoincReconcile.Kind.MEHRDEUTIG, item.kind)
        assertTrue(item.candidates.size >= 2)
        assertTrue(item.candidates[0].score - item.candidates[1].score < LoincReconcile.GAP)
    }

    @Test fun assignmentsAreScopedByNameAndUnitAndAliasesStayScoped() {
        val hbMass = s("Hämoglobin", "g/dL", key = "text:hb|g/dL")
        val hbMol = s("Hämoglobin", "mmol/L", key = "text:hb|mmol/L")
        val overlaid = LoincReconcile.overlay(listOf(hbMass, hbMol), listOf(LoincAssignment("Hämoglobin", cHb, "g/dL", "2026-12-19")))
        assertEquals(cHb, overlaid[0].loinc)
        assertNull(overlaid[1].loinc)

        val prefs = MemStore()
        val core = LoincAssignmentCore(prefs)
        assertNull(core.assign("Hämoglobin", cHb, "g/dL", "2026-12-19"))
        assertNull(core.assign("Hämoglobin", cK1, "mmol/L", "2026-12-19"))
        assertEquals(2, core.all().size)
        assertEquals(setOf(cHb, cK1), core.all().map { it.code }.toSet())
        assertNull(core.addAlias("Hämoglobin", "g/dL", "Hb alt"))
        assertNull(core.addAlias("Hämoglobin", "mmol/L", "Hb alt"))
        assertEquals(cHb, LoincReconcile.assignmentFor("Hb alt", "g/dL", core.all())?.code)
        assertEquals(cK1, LoincReconcile.assignmentFor("Hb alt", "mmol/L", core.all())?.code)
        assertEquals(cHb, LoincReconcile.overlay(listOf(s("Hb alt", "g/dL")), core.all()).single().loinc)
        assertEquals(cK1, LoincReconcile.overlay(listOf(s("Hb alt", "mmol/L")), core.all()).single().loinc)
        assertEquals(core.all(), LoincAssignmentCore(prefs).all())
    }

    @Test fun oldStoredAssignmentsWithoutAliasesStillLoad() {
        val prefs = MemStore()
        prefs.putString(LoincAssignmentCore.KEY, """[{"name":"Hämoglobin","code":"$cHb","unit":"g/dL","date":"2026-12-19"}]""")
        val assignment = LoincAssignmentCore(prefs).all().single()
        assertTrue(assignment.aliases.isEmpty())
        assertEquals(cHb, LoincReconcile.overlay(listOf(s("Hämoglobin", "g/dL")), listOf(assignment)).single().loinc)
    }

    @Test fun observationSummaryAndLoincDetailsShowComparisonFields() {
        val ser = LabSeries(
            key = "text:Ferritin|ng/mL",
            name = "Ferritin",
            loinc = null,
            unit = "ng/mL",
            categories = listOf("Eisen"),
            points = listOf(
                LabPoint(LocalDate.of(2026, 1, 10), 40.0, null, "40", 30.0, 400.0, "N", lab = "Labor Eins"),
                LabPoint(LocalDate.of(2026, 11, 12), 18.0, null, "18", null, null, "L", lab = "Labor Eins"),
            ),
        )
        val prev = java.util.Locale.getDefault()
        java.util.Locale.setDefault(java.util.Locale.GERMANY) // display dates follow the app language
        val obs = try { LoincReconcile.observationSummary(ser)!! } finally { java.util.Locale.setDefault(prev) }
        assertEquals("18 ng/mL", obs.valueWithUnit)
        assertEquals("12.11.26", obs.dateText)
        assertEquals("30–400", obs.reference)
        assertEquals("10.01.26", obs.referenceDate)
        assertEquals("L", obs.flag)
        assertEquals("Labor Eins", obs.lab)
        assertEquals("Eisen", obs.categories)
        assertEquals(2, obs.count)

        val e = CatalogEntry(
            code = cHb, component = "Hemoglobin", property = "MCnc", system = "Bld",
            longName = "Hemoglobin [Mass/volume] in Blood", scale = "Qn", clazz = "HEM/BC",
            ucum = "g/dL;g/L", deLong = "Hämoglobin im Blut", deSystem = "Blut",
        )
        val det = LoincReconcile.loincDetails(e, "Hämoglobin im Blut")
        assertEquals(cHb, det.code)
        assertEquals("Hemoglobin [Mass/volume] in Blood", det.englishName)
        assertEquals("Blut (Bld)", det.system)
        assertEquals("Massenkonzentration (MCnc)", det.property)
        assertEquals("quantitativ (Qn)", det.scale)
        assertEquals("HEM/BC", det.clazz)
        assertTrue(det.units!!.contains("g/dL") && det.units!!.contains("g/L"))

        assertEquals(ser, LoincReconcile.seriesForAssignment("ferritin", "µg/L", listOf(ser)))
        assertNull(LoincReconcile.seriesForAssignment("ferritin", "mmol/L", listOf(ser)))
    }
}
