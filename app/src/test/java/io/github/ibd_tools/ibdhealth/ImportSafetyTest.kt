package io.github.ibd_tools.ibdhealth

import io.github.ibd_tools.ibdhealth.RowCheck.Lock
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** A wrong reading must never be saved without a question: whole import path from the words of a page to the locks. All values are invented. */
class ImportSafetyTest {
    private val dir = listOf(File("src/main/assets"), File("app/src/main/assets")).first { it.exists() }
    private val m = ParamMatcher.load(File(dir, "mapping.csv").readText(), File(dir, "loinc.csv").readText())
    private val anchor = AnchorParser(m)
    private val byName = m.mapping.groupBy { ParamMatcher.normName(it.labName) }

    /** One line at height [y]: cells at fixed positions, split at blanks as text recognition does it. */
    private fun line(y: Float, vararg cells: Pair<Float, String>, h: Float = 20f, gap: Float = 10f): List<OcrWord> = cells.flatMap { (x0, s) ->
        var x = x0
        s.split(' ').map { t -> OcrWord(t, x, y, x + 10f * t.length, y + h).also { x = it.right + gap } }
    }

    private fun read(vararg pages: List<OcrWord>, digital: Boolean = true, forceAnchor: Boolean = false): List<BefundRow> {
        val words = pages.map { EnglishLayout.clean(it) }
        val raw = pages.map { p -> RawPage(1200, 1600, p.map { RawWord(it.text, it.left, it.top, it.right, it.bottom, 0.98f, 0f, 0) }, emptyList()) }
        val old = BefundParser.parseDocument(words); val byAnchor = BefundParser.withAnchor(old, words, anchor)
        val main = PortalParser.apply(if (forceAnchor) byAnchor else ExperimentalRowAssociation.withLinePrimary(old, words, anchor), words, raw)
        val check = if (forceAnchor) null else RowRepair.apply(PortalParser.apply(byAnchor, words, raw), m)
        val done = BefundOcr.finish(main, check, raw, if (digital) pages.indices.toSet() else emptySet(), m)
        return ImportGroups.assign(listOf(done), "Labor") { emptyList() }
    }
    private fun match(r: BefundRow) = m.match(r.name, r.einheit, r.referenz, r.wert, r.labor)
    private fun check(r: BefundRow) = RowCheck.check(r, m, match(r)) { RowRepair.suggestName(it, byName) }
    /** Value as it would reach Health Connect; null if it is not written. */
    private fun saved(r: BefundRow): Double? {
        val t = RowCheck.target(r, m); val info = m.info(t.ziel) ?: return null
        return FhirBuild.observation(r, "2026-03-05", t.entry ?: return null, info, emptyList(), "")?.optJSONObject("valueQuantity")?.optDouble("value")
    }
    private fun english(vararg rows: List<Pair<Float, String>>) = line(30f, 40f to "Collected: 14-May-2026") + line(80f, 40f to "Test", 360f to "Result", 470f to "Units", 600f to "Reference Range") +
        rows.flatMapIndexed { i, r -> line(120f + 35 * i, *r.toTypedArray()) }
    private fun row(name: String, value: String, unit: String, ref: String) = listOf(40f to name, 360f to value, 470f to unit, 600f to ref).filter { it.second.isNotEmpty() }
    private fun german(vararg rows: List<Pair<Float, String>>) = line(30f, 40f to "Abnahme: 14.05.2026") + line(80f, 40f to "Untersuchung", 360f to "Ergebnis", 470f to "Einheit", 600f to "Referenzbereich") +
        rows.flatMapIndexed { i, r -> line(120f + 35 * i, *r.toTypedArray()) }

    // ---- thousands separators

    @Test fun commaGroupBesideADecimalReferenceIsAsked() {
        for ((v, ref) in listOf("1,250 H" to "<50.0", "≥1,250" to "<50", "1,250" to "<50.0")) {
            val c = check(read(english(row("Faecal Calprotectin", v, "ug/g", ref))).single())
            assertTrue(v, Lock.THOUSANDS in c.locks); assertEquals(v, "1250", c.proposal!!.wert.trimStart('>', '='))
        }
        // The name is unknown, but the reference has decimal points
        assertEquals("1250" to "<50.0", RowCheck.thousands("1.250", "<50.0", "1,250"))
        assertEquals("1250" to "<50.0", RowCheck.thousands("1.250", "<50.0"))
    }

    @Test fun decimalNumbersWithThreePlacesAreNotAsked() {
        assertNull(RowCheck.thousands("1.250", "0.27 - 4.20")); assertNull(RowCheck.thousands("1.250", "<4.0")); assertNull(RowCheck.thousands("1.250", "<0.500"))
        // “TSH” is also an English name; the comma in the reference shows a German report
        assertNull(RowCheck.thousands("1.250", "0,270 - 4,200", "1,250", english = true))
        assertTrue(check(read(german(row("TSH", "1,250", "mU/l", "0,270 - 4,200"))).single()).locks.isEmpty())
    }

    @Test fun bothSeparatorsAreOneNumber() {
        for (v in listOf("1,250.5", "1.250,5")) {
            assertEquals("1250.5", BefundParser.normValue(v)); assertEquals(listOf(v), Layout.split(OcrWord(v, 0f, 0f, 70f, 20f)).map { it.text })
            assertEquals(Ref("range", 1050.5, 2000.0), ParamMatcher.parseRef("${v.replace("250", "050")} - 2000"))
        }
        val r = read(english(row("Faecal Calprotectin", "1,250.5", "ug/g", "<50.0"))).single()
        assertEquals("1250.5", r.wert); assertEquals("<50.0", r.referenz.replace(" ", ""))
        assertEquals(listOf("32.4", "-", "35.0"), Layout.split(OcrWord("32.435.0", 0f, 0f, 80f, 20f)).map { it.text })
    }

    @Test fun spaceAsThousandsSeparator() {
        for (anchorOnly in listOf(false, true)) for (d in listOf(false, true)) {
            val r = read(german(row("Calprotectin im Stuhl", "1 250", "µg/g", "(<50)")), digital = d, forceAnchor = anchorOnly).single()
            assertEquals("1250", r.wert); assertEquals("1 250", r.gelesen); assertTrue(Lock.SPACING in check(r).locks)
        }
        // The range of the same size confirms the reading
        val r = read(german() + line(120f, *row("Leukozyten", "5 400", "/µl", "4 000 - 10 000").toTypedArray(), gap = 7f)).single()
        assertEquals("5400|4000 - 10000", "${r.wert}|${r.referenz}"); assertFalse(Lock.SPACING in check(r).locks)
    }

    @Test fun numbersBesideEachOtherStaySeparate() {
        fun join(vararg w: Pair<Float, String>) = Layout.joinGroups(line(0f, *w), 20f).map { it.text }
        assertEquals(listOf("CRP", "5", "150", "-", "400"), join(0f to "CRP", 100f to "5 150 - 400"))
        assertEquals(listOf("CRP", "5", "150"), join(0f to "CRP", 100f to "5", 140f to "150"))
        assertEquals(listOf("Natrium", "140", "135", "145"), join(0f to "Natrium", 100f to "140", 200f to "135 145"))
        assertEquals(listOf("1 250 000"), join(0f to "1 250 000"))
    }

    /** Digits too far apart to be joined: value and bare reference may be one number. */
    @Test fun tornNumberIsAsked() {
        for ((v, ref) in listOf("250" to "1", "1" to "250"))
            assertEquals(1, PlausibilityCheck.reasons(BefundRow(1, "Calprotectin", v, "", ref, "µg/g"), byName).size)
        assertTrue(PlausibilityCheck.reasons(BefundRow(1, "Calprotectin", "250", "", "< 50", "µg/g"), byName).isEmpty())
    }

    @Test fun portalValueWithASpace() {
        val r = read(line(40f, 40f to "Latest results from 07 May 2025") + line(90f, 40f to "Faecal calprotectin", 380f to "07 May 2025", 560f to "1 250 >") + line(120f, 40f to "ug/g")).single()
        assertEquals("1250", r.wert); assertTrue(Lock.SPACING in check(r).locks)
        val card = read(line(40f, 40f to "Collected on 7 May 2025") + line(90f, 40f to "Component", 300f to "Your Value", 500f to "Standard Range") + line(125f, 40f to "Fecal calprotectin", 300f to "1 250 ug/g", 500f to "<=50 ug/g")).single()
        assertEquals("1250|ug/g", "${card.wert}|${card.einheit}"); assertTrue(Lock.SPACING in check(card).locks)
    }

    // ---- units

    @Test fun equivalentsAreConvertedByCharge() {
        assertNull(Ucum.convertFactor("mEq/L", "mmol/L")); assertEquals(1e-3, Ucum.convertFactor("ueq/L", "meq/L")!!, 1e-12)
        for (u in listOf("mEq/L", "mval/l")) {
            assertEquals(2.3, saved(read(english(row("Calcium", "4.6", u, "4.3 - 5.2"))).single())!!, 1e-9)
            assertEquals(140.0, saved(BefundRow(1, "Natrium", "140", "", "135 - 145", u, ziel = "Natrium"))!!, 1e-9)
            val p = BefundRow(1, "Phosphat", "1.8", "", "", u, ziel = "Phosphat")
            assertNull(saved(p)); assertTrue(Lock.UNIT in check(p).locks)
        }
        assertEquals(setOf("SCnc"), LoincCatalog.propertiesForUnit("ueq/L"))
    }

    @Test fun hba1cIsNotConvertedByAFactor() {
        assertNull(m.entryFor("HbA1c", "HbA1c", "mmol/mol")); assertNull(m.entryFor("HbA1c (IFCC)", "HbA1c", "%"))
        assertNotNull(m.entryFor("HbA1c", "HbA1c", "%")); assertNotNull(m.entryFor("HbA1c (IFCC)", "HbA1c", "mmol/mol"))
        val c = check(BefundRow(1, "HbA1c", "48", "", "", "mmol/mol", ziel = "HbA1c"))
        assertTrue(Lock.UNIT in c.locks); assertTrue(c.units.isEmpty())
    }

    // ---- portals

    private fun card(vararg below: String) = read(line(40f, 40f to "Collected on Apr 3, 2026") + line(90f, 40f to "C-REACTIVE PROTEIN View trends") + line(125f, 40f to "Standard range: <=0.5 mg/dL") +
        below.flatMapIndexed { i, t -> line(158f + 34 * i, 40f to t) }).single()

    @Test fun endOfTheRangeBarIsNotTheValue() {
        assertEquals("4.2|+", card("0.5", "Value: 4.2 High").let { "${it.wert}|${it.flag}" }); assertEquals("4.2", card("0.5", "4.2 High").wert)
        assertTrue(check(card("Value: 4.2 High", "0.5")).locks.isEmpty()); assertTrue(check(card("0.3")).locks.isEmpty())
        // Without label or mark it stays open which number is the value
        val r = card("0.5", "0.3"); assertEquals("0.3", r.wert); assertTrue(Lock.DISPUTED in check(r).locks)
        assertTrue(Lock.DISPUTED in check(card("0.5")).locks)
    }

    @Test fun shortLastWordOfANameStays() {
        for (n in listOf("Protein C", "Vitamin B12", "Free T4", "Troponin I")) for (icon in listOf("", " i", " ⓘ", " (i)"))
            assertEquals(n, read(line(40f, 40f to "Latest results from 05 Nov 2025") + line(90f, 40f to "$n$icon About test", 480f to "05 Nov 2025", 640f to "95 >") + line(120f, 40f to "g/L")).single().name)
    }

    // ---- order of magnitude and marks

    @Test fun lostPointIsNoticedUnderAnEnglishName() {
        for (r in listOf(row("Hemoglobin", "128 H", "g/dL", "12.0 - 16.0"), row("Potassium", "42 H", "mmol/L", "3.5 - 5.1"), row("Haemoglobin", "13.1 L", "g/L", "130 - 175")))
            assertTrue(r.toString(), Lock.DISPUTED in check(read(english(r), digital = false).single()).locks)
        for (r in listOf(row("Hemoglobin", "17.8 H", "g/dL", "12.0 - 16.0"), row("Potassium", "6.4 H", "mmol/L", "3.5 - 5.1"), row("C-Reactive Protein", "128 H", "mg/L", "<5.0"), row("Faecal Calprotectin", "980 H", "ug/g", "<50")))
            assertTrue(r.toString(), check(read(english(r), digital = false).single()).locks.isEmpty())
    }

    @Test fun printedMarkAgainstTheRangeIsAsked() {
        fun locked(v: String, ref: String = "3.5 - 5.1") = Lock.FLAG in check(read(english(row("Potassium", v, "mmol/L", ref))).single()).locks
        assertTrue(locked("5.8 L")); assertTrue(locked("4.2 H"))
        for (v in listOf("5.8 H", "3.1 L", "4.2", "5.8", "5.1 H", "3.5 L")) assertFalse(v, locked(v))
        // The proposal settles it: one question, not two
        assertEquals(listOf(Lock.THOUSANDS), check(read(english(row("Faecal Calprotectin", "1,250 H", "ug/g", "<50.0"))).single()).locks)
    }

    @Test fun contradictoryMarkIsNotExported() {
        fun code(v: String, flag: String, ref: String = "3.5 - 5.1") = FhirBuild.observation(BefundRow(1, "Kalium", v, flag, ref, "mmol/l"), "2026-03-05", m.entryFor("Kalium", "Kalium", "mmol/l")!!, m.info("Kalium")!!, emptyList(), "")!!
            .optJSONArray("interpretation")?.getJSONObject(0)?.getJSONArray("coding")?.getJSONObject(0)?.getString("code")
        assertNull(code("5.8", "-")); assertNull(code("4.2", "+")); assertEquals("H", code("5.8", "+")); assertEquals("H", code("5.1", "+")); assertEquals("L", code("3.1", "-"))
        assertEquals("H", code("5.8", "")); assertEquals("N", code("4.2", "")); assertEquals("H", code("5.8", "+", ""))
    }

    // ---- dates

    private val today = java.time.LocalDate.of(2026, 12, 1)
    private fun date(vararg l: List<OcrWord>) = BefundParser.findDateInfo(l.toList().flatten(), today)

    @Test fun dateBelowItsLabel() {
        assertEquals("14.10.2026" to false, date(line(30f, 42f to "Collected:", 400f to "Printed: 28/10/2026"), line(56f, 40f to "14/10/2026")))
        assertEquals("14.10.2026" to false, date(line(30f, 40f to "Abnahme", 160f to "Eingang", 290f to "Druck"), line(56f, 38f to "14.10.2026", 160f to "15.10.2026", 290f to "16.10.2026")))
        assertEquals("14.10.2026" to false, date(line(30f, 40f to "Eingang: 15.10.2026", 400f to "Abnahme: 14.10.2026")))
    }

    @Test fun dateOfAnotherLabelIsOnlyAGuess() {
        assertEquals("28.10.2026" to true, date(line(30f, 40f to "Collected:", 400f to "Printed: 28/10/2026")))
        assertEquals("28.10.2026" to true, date(line(30f, 40f to "28.10.2026", 400f to "Abnahme:")))
    }

    @Test fun dateOfThreeWordsInAnyOrder() {
        val ws = line(30f, 40f to "Collected: 14 Oct 2026") + line(60f, 40f to "Printed: 20.10.2026")
        assertEquals("14.10.2026" to false, date(ws)); assertEquals("14.10.2026" to false, date(ws.sortedByDescending { it.left })); assertEquals("14.10.2026" to false, date(ws.sortedBy { it.text }))
    }

    @Test fun portalPageWithoutDateDoesNotInheritSilently() {
        val first = line(40f, 40f to "Test date: 14 Oct 2026") + line(80f, 40f to "Haemoglobin: 136 g/L (normal range: 130 - 175)")
        val second = line(40f, 40f to "Component", 300f to "Your Value", 500f to "Standard Range") + line(80f, 40f to "CRP", 300f to "2.4 mg/dL", 500f to "<=0.5 mg/dL")
        assertEquals(listOf("14.10.2026" to false, "14.10.2026" to true), read(first, second).map { it.abnahme to it.datumGeraten })
        // Following page of a printed report: as before
        val a = english(row("Potassium", "4.2", "mmol/L", "3.5 - 5.1"), row("Sodium", "139", "mmol/L", "135 - 145"))
        assertEquals(listOf(false), read(a, a.filter { it.top > 60f }).map { it.datumGeraten }.distinct())
    }

    // ---- rows shifted by a line

    private val liver = english(row("Aspartate aminotransferase", "29", "U/L", "<35"), row("GGT", "118", "U/L", "<40"), row("Total bilirubin", "12", "umol/L", "0 - 21"), row("Albumin", "41", "g/L", "35 - 50"))

    @Test fun partlyKnownNamesKeepTheirOwnLine() {
        assertEquals("118", read(liver, forceAnchor = true).single { it.name == "GGT" }.wert)
        assertEquals(listOf("", "", "", ""), read(liver).map { it.uneinig })
        // Names 1 and 3 of 5, names and values slightly offset and uneven
        assertEquals(listOf(-1 to 0, 0 to 1, -1 to 2, 1 to 3, -1 to 4), BefundParser.pairRows(listOf(136f, 207f), listOf(103f, 138f, 172f, 209f, 243f), 20f))
    }

    @Test fun realOffsetOfAWholeLineIsStillFound() {
        val names = List(30) { 100f + 35 * it }
        assertEquals(names.indices.map { it to it }, BefundParser.pairRows(names, names.map { it + 35 }, 20f)); assertEquals(names.indices.map { it to it }, BefundParser.pairRows(names, names.map { it - 18 }, 20f))
    }

    // ---- specimen

    @Test fun dayUrineIsNotBlood() {
        for (h in listOf("24h-Urin", "24-Stunden-Urin", "24 Std. Urin", "Sammelurin (24 h)", "24-Hour Urine", "24 h urine", "Urinstatus")) {
            val r = read(line(30f, 40f to "Abnahme: 14.05.2026") + line(70f, 40f to h) + line(105f, 40f to "Parameter", 360f to "Ergebnis", 470f to "Einheit") +
                line(140f, 40f to "Calcium", 360f to "4,2", 470f to "mmol/l") + line(175f, 40f to "Natrium", 360f to "138", 470f to "mmol/l") +
                line(230f, 40f to "Klinische Chemie") + line(265f, 40f to "Kalium", 360f to "4,1", 470f to "mmol/l"))
            assertEquals(h, listOf("Calcium|Urin", "Natrium|Urin", "Kalium|"), r.map { "${it.name}|${it.material}" })
            assertTrue(h, r.take(2).all { Lock.SPECIMEN in check(it).locks }); assertTrue(h, check(r[2]).locks.isEmpty())
        }
    }

    // ---- one column per date

    private val cumulative = line(30f, 40f to "Abnahme: 08.11.2026") + line(80f, 40f to "Parameter", 260f to "Einheit", 360f to "Referenz", 520f to "12.08.2026", 660f to "08.11.2026", 800f to "03.05.2026") +
        line(120f, 40f to "CRP", 260f to "mg/l", 360f to "<5,0", 520f to "6,1", 660f to "14,2 +", 800f to "2,3") + line(155f, 40f to "Hämoglobin", 260f to "g/dl", 360f to "12,0 - 16,0", 520f to "13,1", 660f to "12,4", 800f to "13,6") +
        line(190f, 40f to "Ferritin", 260f to "ng/ml", 360f to "15 - 150", 520f to "38", 660f to "11", 800f to "55") + line(225f, 40f to "Kalium", 260f to "mmol/l", 360f to "3,5 - 5,1", 520f to "4,2", 800f to "4,4")
    private fun text(r: BefundRow) = "${r.name}|${r.wert}|${r.flag}|${r.einheit}|${r.referenz.replace(" ", "")}|${r.abnahme}"

    @Test fun newestColumnOfACumulativeReport() {
        for (d in listOf(true, false)) for (a in listOf(true, false)) {
            val r = read(cumulative, digital = d, forceAnchor = a)
            // Potassium was not measured on the newest day
            assertEquals(listOf("CRP|14.2|+|mg/l|<5,0|08.11.2026", "Hämoglobin|12.4||g/dl|12,0-16,0|08.11.2026", "Ferritin|11|-|ng/ml|15-150|08.11.2026"), r.map(::text))
            assertTrue(r.all { check(it).locks.isEmpty() })
        }
    }

    @Test fun cumulativeReportWithDatesInALineOfTheirOwn() {
        val r = read(line(50f, 400f to "14 Oct 2026", 560f to "3 Jul 2026") + line(80f, 40f to "Test", 260f to "Units", 740f to "Reference Range") +
            line(120f, 40f to "Potassium", 260f to "mmol/L", 400f to "4.2", 560f to "4.8", 740f to "3.5 - 5.1") + line(155f, 40f to "Sodium", 260f to "mmol/L", 400f to "139", 560f to "141", 740f to "135 - 145"))
        assertEquals(listOf("Potassium|4.2||mmol/L|3.5-5.1|14.10.2026", "Sodium|139||mmol/L|135-145|14.10.2026"), r.map(::text))
    }

    @Test fun unclearColumnIsAsked() {
        // The number stands between two dates
        val moved = cumulative.map { if (it.text == "12,4") it.copy(left = 628f, right = 655f) else it }.filterNot { it.text == "13,1" } + line(155f, 662f to "13,1")
        assertTrue(read(moved).single { it.name == "Hämoglobin" }.uneinig.isNotEmpty())
        // Day and month could be swapped: which column is the newest is unknown
        val us = line(80f, 40f to "Test", 260f to "Units", 360f to "Reference", 520f to "03/04/2026", 660f to "05/02/2026") + line(120f, 40f to "Potassium", 260f to "mmol/L", 360f to "3.5 - 5.1", 520f to "4.2", 660f to "4.8") +
            line(155f, 40f to "Sodium", 260f to "mmol/L", 360f to "135 - 145", 520f to "139", 660f to "141")
        val r = read(us); assertTrue(r.all { Lock.DISPUTED in check(it).locks })
    }

    @Test fun otherTablesWithDatesStay() {
        assertNull(CumulativeTable.parse(german(row("CRP", "2,1", "mg/l", "< 5")) + line(200f, 40f to "Untersuchung vom 08.11.2026 bis 09.11.2026"), 1))
        assertNull(CumulativeTable.parse(line(30f, 40f to "Abnahme: 08.11.2026", 400f to "Eingang: 09.11.2026") + german(row("CRP", "2,1", "mg/l", "< 5")), 1))
    }

    // ---- unit and range are not changed for the worse

    @Test fun lowerCaseEnzymeUnitStays() {
        for (n in listOf("Alanine aminotransferase", "ALT", "GGT")) {
            val r = read(english(row(n, "32", "u/l", "0 - 41"))).single()
            assertEquals(n, "u/l", r.einheit.lowercase()); assertNotNull(n, match(r).best)
        }
        // A misread µg/l is still repaired where the table knows it
        assertEquals("µg/l", read(german(row("Ferritin", "85", "u/l", "30 - 400"))).single().einheit)
    }

    @Test fun printedRangeIsNotReplacedByACoarserOne() {
        assertEquals("2.15 - 2.60", read(english(row("Calcium", "2.35", "mmol/L", "2.15 - 2.60"))).single().referenz)
        val e = MapEntry("Testwert", "g/l", "Testwert", 1.0, "187 - 883", ParamMatcher.parseRef("187 - 883"))
        val own = ParamMatcher(listOf(e, e.copy(labName = "Zweitwert", labRef = "2.1 - 2.6", ref = ParamMatcher.parseRef("2.1 - 2.6"))), emptyMap())
        fun fixed(n: String, ref: String) = RowRepair.apply(listOf(BefundPage("", listOf(BefundRow(1, n, "2.2", "", ref, "g/l")), emptyList())), own)[0].rows[0].referenz
        assertEquals("187 - 883", fixed("Testwert", "187 - 88")); assertEquals("2.15 - 2.6", fixed("Zweitwert", "2.15 - 2.6"))
    }

    // ---- misread numbers

    @Test fun misreadNumberIsShownAndLocked() {
        val r = read(english(row("Haemoglobin", "13O", "g/L", "130 - 175"), row("CRP", "S.4 H", "mg/L", "0 - 5"), row("Platelets", "2l5", "x10^9/L", "150 - 400"), row("Ferritin", "38", "ug/L", "30 - 400"), row("Vitamin B12", "3O5", "ng/L", "180 - 900")), digital = false)
        assertEquals(listOf("Haemoglobin|13O", "CRP|S.4", "Platelets|2l5", "Ferritin|38", "Vitamin B12|3O5"), r.map { "${it.name}|${it.wert}" })
        assertEquals(listOf("130", "5.4", "215", null, "305"), r.map { check(it).proposal?.wert })
        for (x in r) assertEquals(x.name, x.name != "Ferritin", Lock.MISREAD in check(x).locks)
        val done = check(r[0]).proposal!!; assertFalse(Lock.MISREAD in check(done).locks); assertEquals(13.0, saved(done)!!, 1e-9)
        assertEquals("13O", read(german(row("Hämoglobin", "13O", "g/l", "120 - 160"))).single().wert)
    }

    @Test fun misreadNumberNeedsNameUnitRangeAndColumn() {
        for (x in listOf(row("Sample number", "13O", "g/L", "130 - 175"), row("Haemoglobin", "13O", "", "130 - 175"), row("Haemoglobin", "13O", "g/L", ""), listOf(40f to "Haemoglobin", 250f to "13O", 470f to "g/L", 600f to "130 - 175")))
            assertEquals(x.toString(), listOf("38"), read(english(x, row("Ferritin", "38", "ug/L", "30 - 400"))).map { it.wert })
        for (t in listOf("B", "IgG", "SO", "130", "HLA", "12:1O")) assertNull(t, MisreadRows.corrected(t))
    }

    // ---- names and reasons

    @Test fun usualShortNamesAndUnits() {
        fun best(n: String, u: String, ref: String) = m.match(n, u, ref, "5").best?.let { "${it.ziel}|${m.loinc(it.ziel)}" }
        for ((n, u, ref, z) in listOf("WCC;x10^9/L;4.0 - 11.0;Leukozyten|6690-2", "RCC;x10^12/L;4.50 - 6.50;Erythrozyten|789-8", "WBC;x E9/L;4.0 - 11.0;Leukozyten|6690-2", "Transferrin Sat;%;20 - 50;Transferrinsättigung|2502-3",
            "CRP, Quantitative;mg/L;0 - 10;CRP|1988-5", "ESR;mm/hr;0 - 20;BSG|4537-7", "BSG;mm/h;< 20;BSG|4537-7", "Serum Folate;ug/L;> 3.0;Folsäure|2284-8", "FOLATE, SERUM;ng/mL;> 5.4;Folsäure|2284-8", "Serum Vitamin D;nmol/L;> 50;25-OH-Vitamin D|62292-8",
            "Bilirubin;umol/L;0 - 21;Bilirubin|1975-2", "Leukozyten;Gpt/l;4,0 - 10,0;Leukozyten|6690-2", "Neutrophile absolut;Gpt/l;1,80 - 7,50;Neutrophile absolut|751-8", "Erythrozyten;Tpt/l;4,1 - 5,1;Erythrozyten|789-8").map { it.split(';') })
            assertEquals(n, z, best(n, u, ref))
        // 8 ng/ml of folate are 8 µg/l, 6.5 Gpt/l are 6.5 · 10^9/l
        assertEquals(8.0, saved(BefundRow(1, "Serum Folate", "8", "", "> 3.0", "ng/mL"))!!, 1e-9); assertEquals(6.5, saved(BefundRow(1, "Leukozyten", "6.5", "", "4,0 - 10,0", "Gpt/l"))!!, 1e-9)
        assertEquals(18.0, saved(BefundRow(1, "ESR", "18", "", "0 - 20", "mm/hr"))!!, 1e-9)
    }

    @Test fun nameOfTwoTestsStaysAQuestion() {
        fun why(n: String, u: String, ref: String, v: String = "5") = m.match(n, u, ref, v).let { assertNull(n, it.best); it.unsure }
        assertEquals(Unsure.OTHER_TEST, why("Folate", "ug/L", "> 3.0")); assertEquals(Unsure.OTHER_TEST, why("Folsäure", "ng/ml", "3,9 - 26,8")); assertEquals(Unsure.NO_RANGE, why("Vitamin D", "nmol/L", ""))
        assertEquals(Unsure.OTHER_RANGE, why("Bilirubin", "umol/L", "< 5")); assertEquals(Unsure.OTHER_RANGE, why("Serum Vitamin D", "pg/mL", "20 - 80"))
        assertEquals(Unsure.NO_UNIT, why("Haemoglobin", "", "130 - 175", "138")); assertEquals(Unsure.NO_RANGE, why("Haemoglobin", "g/L", "", "138")); assertEquals(Unsure.OTHER_RANGE, why("Potassium", "mmol/L", "25 - 125", "42"))
        assertEquals(Unsure.OTHER_TEST, why("Glucose", "mg/dL", "Negative", "Negative")); assertNull(m.match("Bilirubin, Direct", "mg/dL", "< 0.3", "0.2").best)
        assertNull(m.match("Red cell folate", "ug/L", "150 - 600", "300").best)
    }

    // ---- tables with several dates that are not understood

    private val datesUnclear = ParserText.of(ParserText.Msg.DATES_UNCLEAR)
    private fun rows(vararg values: String) = values.toList().chunked(2).let { v ->
        line(120f, 40f to "CRP", 260f to "mg/l", 360f to "<5,0", 520f to v[0][0], 660f to v[0][1]) + line(155f, 40f to "Hämoglobin", 260f to "g/dl", 360f to "12,0 - 16,0", 520f to v[1][0], 660f to v[1][1]) }

    @Test fun unknownWordInTheHeadOfSeveralDatesLocks() {
        val body = rows("14,2", "6,1", "12,4", "13,1")
        for (h in listOf(line(80f, 40f to "Parameter", 260f to "Einheit", 360f to "Referenz", 520f to "08.11.2026", 660f to "12.08.2026", 800f to "Kommentar"), line(80f, 40f to "Laborblatt", 520f to "08.11.2026", 660f to "12.08.2026"),
            line(80f, 40f to "Abnahmedatum", 520f to "08.11.2026", 660f to "12.08.2026"), line(80f, 40f to "Parameter", 260f to "Einheit", 360f to "Referenz", 500f to "Wert 08.11.", 640f to "Wert 12.08."))) {
            val r = read(h + body); assertTrue(h.toString(), r.isNotEmpty())
            for (x in r) assertTrue("$h $x", Lock.DISPUTED in check(x).locks && x.uneinig.startsWith(datesUnclear))
        }
        // The next page goes on without a head
        val r = read(line(80f, 40f to "Laborblatt", 520f to "08.11.2026", 660f to "12.08.2026") + body, body)
        assertTrue(r.any { it.seite == 2 } && r.all { it.uneinig.isNotEmpty() })
    }

    @Test fun resultColumnBesidePreviousValuesIsNotAsked() {
        val r = read(line(30f, 40f to "Abnahme: 08.11.2026") + line(80f, 40f to "Untersuchung", 260f to "Ergebnis", 360f to "Einheit", 470f to "Referenzbereich", 700f to "Vorwerte", 800f to "12.08.2026", 940f to "03.05.2026") +
            line(120f, 40f to "CRP", 260f to "4,2", 360f to "mg/l", 470f to "<5,0", 800f to "6,1", 940f to "2,3") + line(155f, 40f to "Kalium", 260f to "4,1", 360f to "mmol/l", 470f to "3,5 - 5,1", 800f to "4,4", 940f to "4,6"))
        assertEquals(listOf("4.2", "4.1"), r.map { it.wert }); assertTrue(r.none { it.uneinig.contains(datesUnclear) })
    }

    @Test fun datesInTheHeadOfAnOrdinaryReportDoNotLock() {
        val table = german(row("CRP", "4,2", "mg/l", "< 5"), row("Kalium", "4,1", "mmol/l", "3,5 - 5,1")).filter { it.top > 60f }
        val plain = table.filter { it.top > 100f }                                                     // without column headings
        for (h in listOf(line(30f, 40f to "Abnahme: 08.11.2026", 350f to "Druckdatum: 10.11.2026"), line(30f, 40f to "Collected 14/10/2026", 330f to "Printed 16/10/2026"),
            line(30f, 40f to "Geb.: 01.02.1980", 340f to "Entnahme:", 480f to "08.11.2026", 640f to "Eingang: 09.11.2026"), line(30f, 40f to "Befund vom 08.11.2026", 350f to "08.11.2026 - 10.11.2026"),
            line(20f, 40f to "Abnahme", 340f to "Eingang", 580f to "Druck") + line(44f, 40f to "08.11.2026", 340f to "09.11.2026", 580f to "10.11.2026"), line(30f, 40f to "Zeitraum", 340f to "01.11.2026 - 08.11.2026")))
            for (t in listOf(table, plain)) { val r = read(h + t); assertEquals("$h", listOf("4.2", "4.1"), r.map { it.wert }); assertTrue("$h", r.none { it.uneinig.contains(datesUnclear) }) }
    }
}
