package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** Row pairing, reference repair and RowRepair with invented values. */
class BefundRepairTest {
    private fun matcher(): ParamMatcher {
        val dir = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
        return ParamMatcher.load(File(dir, "mapping.csv").readText(), File(dir, "loinc.csv").readText())
    }
    private fun repair(r: BefundRow): BefundRow {
        val m = matcher()
        return RowRepair.apply(listOf(BefundPage("", listOf(r), emptyList())), m).single().rows.single()
    }

    @Test fun fixRefInsertsMissingDash() {
        assertEquals("135 - 145" to "", BefundParser.fixRef("135 145"))
        assertEquals("4.50 - 5.80" to "", BefundParser.fixRef("4.5O 5.80"))
        assertEquals("< 60" to "", BefundParser.fixRef("v 60"))
        assertEquals("2.50 - 4.50" to "mg/dl", BefundParser.fixRef("2.50 4.50 mg/dl S"))
        assertEquals("bis 7.2" to "mg/dl", BefundParser.fixRef("bis 7.2 mg/dl"))
        assertEquals("negativ" to "", BefundParser.fixRef("negativ"))
    }

    @Test fun pairRowsUsesOrderNotNearestDistance() {
        // Names 12 px above the values, row spacing 16: the nearest neighbour would be the wrong row
        val names = listOf(100f, 116f, 132f, 148f)
        val values = listOf(112f, 128f, 144f, 160f)
        assertEquals(listOf(0 to 0, 1 to 1, 2 to 2, 3 to 3), BefundParser.pairRows(names, values, 10f))
        // A heading without a value in the middle is skipped
        assertEquals(listOf(0 to 0, 1 to -1, 2 to 1), BefundParser.pairRows(listOf(100f, 116f, 132f), listOf(112f, 144f), 10f))
    }

    @Test fun repairsUnitAndMissingOperatorButNotTheName() {
        val r = repair(BefundRow(1, "Kalium", "4.6", "", "3.5 - 5.0", "mmo/"))
        assertEquals("mmol/l", ParamMatcher.normUnit(r.einheit).let { if (it == "mmol/l") "mmol/l" else r.einheit })
        val g = repair(BefundRow(1, "GOT (ASAT)", "33", "", "50", "UN"))
        assertEquals("U/l", g.einheit)
        assertEquals(true, g.referenz.contains("<") || g.referenz.startsWith("bis"))
        val n = repair(BefundRow(1, "Transferin", "275", "", "200 - 360", "mg/dl"))
        assertEquals("Transferin", n.name)   // only proposed, see RowCheckTest
    }

    @Test fun repairsRangeDigitAndUnitFromReference() {
        val b = repair(BefundRow(1, "Vitamin B12", "600", "", "197 - 77", "ng/l"))
        assertEquals("197 - 771", b.referenz)
        val e = repair(BefundRow(1, "Albumin", "61.0", "", "55.8 - 66.1", ""))
        assertEquals("%", e.einheit)
    }

    @Test fun plausibleValueRejectsCommentText() {
        assertEquals(true, BefundParser.plausibleValue("4.2"))
        assertEquals(true, BefundParser.plausibleValue("nicht nachweisbar"))
        assertEquals(true, BefundParser.plausibleValue("+ (ca. 30 - 99 mg/dl Hb)"))
        assertEquals(false, BefundParser.plausibleValue("Mustermann"))
        assertEquals(false, BefundParser.plausibleValue("bei der letzten Blutentnahme wird empfohlen alle"))
    }

    private fun w(t: String, l: Float, y: Float, r: Float = l + t.length * 14f, h: Float = 30f) =
        OcrWord(t, l, y - h / 2, r, y + h / 2)

    @Test fun neverChangesValue() {
        val r = repair(BefundRow(1, "Kalium", "39", "", "3.5 - 5.0", "mmol/l"))
        assertEquals("39", r.wert)
    }

    @Test fun rejectsGoaeCodesNonUnitWordsAndAddressRows() {
        val m = ParamMatcher.load(
            """
            lab_name,lab_unit,ziel,faktor,lab_ref
            AlphaTest,mmol/l,AlphaTest,1,3.5-5.0
            BetaTest,U/l,BetaTest,1,<50
            GammaTest,mg/dl,GammaTest,1,70-180
            """.trimIndent(),
            "parameter,loinc,ucum,faktor,export\n",
        )
        val ws = listOf(
            w("1111H1", 60f, 200f), w("AlphaTest", 180f, 200f), w("4.2", 700f, 200f, 742f),
            w("(", 950f, 200f), w("3.5", 970f, 200f), w("-", 1020f, 200f), w("5.0", 1040f, 200f), w(")", 1090f, 200f), w("1111H1", 1150f, 200f),
            w("2222Ht", 60f, 250f), w("BetaTest", 180f, 250f), w("25", 714f, 250f, 742f),
            w("(", 950f, 250f), w("<", 970f, 250f), w("50", 995f, 250f), w(")", 1035f, 250f), w("2222Ht", 1150f, 250f),
            w("GammaTest", 180f, 300f), w("110", 700f, 300f, 742f),
            w("(", 950f, 300f), w("70", 970f, 300f), w("-", 1010f, 300f), w("180", 1030f, 300f), w(")", 1080f, 300f), w("geronnen", 1150f, 300f),
            w("Musterstr.", 180f, 350f), w("10", 340f, 350f), w("Fax:", 380f, 350f), w("123", 700f, 350f, 742f),
            w("030", 950f, 350f), w("-", 1000f, 350f), w("456", 1020f, 350f), w("mg/dl", 1150f, 350f),
            w("Probe", 180f, 400f), w("hämolytisch", 270f, 400f), w("12", 714f, 400f, 742f),
            w("1", 950f, 400f), w("-", 975f, 400f), w("20", 995f, 400f), w("U/l", 1150f, 400f),
        )
        val rows = AnchorParser(m).parse(ws, 1)
        assertEquals(listOf("AlphaTest", "BetaTest", "GammaTest"), rows.map { it.name })
        assertEquals("", rows[0].einheit)
        assertEquals("", rows[1].einheit)
        assertEquals("", rows[2].einheit)
    }

    @Test fun prefersDecimalFixFor472OverGluedPlusFlagButKeeps4183() {
        val m = ParamMatcher.load(
            """
            lab_name,lab_unit,ziel,faktor,lab_ref
            ElectrolyteTest,mmol/l,ElectrolyteTest,1,3.5-5.0
            NormalTest,mmol/l,NormalTest,1,3.0-6.0
            NormalTest2,mmol/l,NormalTest2,1,3.0-6.0
            HematokritTest,%,HematokritTest,1,40.0-49.4
            EnzymeTest,U/l,EnzymeTest,1,70-180
            """.trimIndent(),
            "parameter,loinc,ucum,faktor,export\n",
        )
        val h = 20f
        val ws = listOf(
            w("ElectrolyteTest", 100f, 200f, h = h), w("4.2", 740f, 200f, 780f, h), w("3.5", 900f, 200f, h = h), w("-", 950f, 200f, h = h), w("5.0", 970f, 200f, h = h), w("mmol/l", 1050f, 200f, h = h),
            w("NormalTest", 100f, 240f, h = h), w("5.1", 740f, 240f, 780f, h), w("3.0", 900f, 240f, h = h), w("-", 950f, 240f, h = h), w("6.0", 970f, 240f, h = h), w("mmol/l", 1050f, 240f, h = h),
            w("NormalTest2", 100f, 280f, h = h), w("5.5", 740f, 280f, 780f, h), w("3.0", 900f, 280f, h = h), w("-", 950f, 280f, h = h), w("6.0", 970f, 280f, h = h), w("mmol/l", 1050f, 280f, h = h),
            w("HematokritTest", 100f, 320f, h = h), w("472", 670f, 320f, 710f, h), w("40.0", 900f, 320f, h = h), w("-", 950f, 320f, h = h), w("49.4", 970f, 320f, h = h), w("%", 1050f, 320f, h = h),
            w("EnzymeTest", 100f, 360f, h = h), w("4183", 660f, 360f, 710f, h), w("70", 900f, 360f, h = h), w("-", 950f, 360f, h = h), w("180", 970f, 360f, h = h), w("U/l", 1050f, 360f, h = h),
        )
        val rows = AnchorParser(m).parse(ws, 1).associateBy { it.name }
        assertEquals("472", rows["HematokritTest"]?.wert)
        assertEquals("47.2", RowCheck.lostDecimal(rows["HematokritTest"]!!))
        assertEquals("", rows["HematokritTest"]?.flag)
        assertEquals("183", rows["EnzymeTest"]?.wert)
        assertEquals("+", rows["EnzymeTest"]?.flag)
    }

    @Test fun keepsCensoredSerologyValueWhenOpeningParenDropped() {
        val m = ParamMatcher.load(
            """
            lab_name,lab_unit,ziel,faktor,lab_ref
            SeroAlpha,U/ml,SeroAlpha,1,<0.85
            SeroBeta,U/ml,SeroBeta,1,<6
            """.trimIndent(),
            "parameter,loinc,ucum,faktor,export\n",
        )
        val ws = listOf(
            w("Ergebnis", 700f, 340f), w("Referenzbereich", 1000f, 340f), w("Einheit", 1330f, 340f),
            w("SeroAlpha", 120f, 420f), w("<0.85", 700f, 420f, 770f), w("0.85", 1035f, 420f, 1090f), w(")", 1095f, 420f, 1107f), w("U/ml", 1330f, 420f),
            w("SeroBeta", 120f, 470f), w("<6", 700f, 470f, 735f), w("6", 1070f, 470f, 1090f), w(")", 1095f, 470f, 1107f), w("U/ml", 1330f, 470f),
        )
        val rows = AnchorParser(m).parse(ws, 1).associateBy { it.name }
        assertEquals("<0.85", rows["SeroAlpha"]?.wert)
        assertEquals("<6", rows["SeroBeta"]?.wert)
        assertEquals("6", rows["SeroBeta"]?.referenz)
    }

    @Test fun lowFlagBeforeSeparateLimitColumnsIsNotReference() {
        // layout with lower and upper limit in separate columns and no dash: „145  -  mg/dl  174  364“
        val m = ParamMatcher.load(
            """
            lab_name,lab_unit,ziel,faktor,lab_ref
            LipidTest,mg/dl,LipidTest,1,174-364
            SugarTest,mg/dl,SugarTest,1,70-100
            IronTest,%,IronTest,1,2.9-4.9
            ZincTest,g/dl,ZincTest,1,30-36
            """.trimIndent(),
            "parameter,loinc,ucum,faktor,export\n",
        )
        val ws = listOf(
            w("Untersuchung", 124f, 450f), w("Ergebnis", 698f, 450f), w("Einheit", 946f, 450f), w("Normalwert", 1193f, 450f),
            w("LipidTest", 123f, 550f), w("145", 698f, 550f, 747f), w("-", 856f, 550f, 873f), w("mg/dl", 946f, 550f), w("174", 1193f, 550f, 1243f), w("364", 1292f, 550f, 1341f),
            w("IronTest", 122f, 700f), w("4.5", 697f, 700f, 746f), w("%", 945f, 700f), w("2.9", 1193f, 700f, 1243f), w("-", 1259f, 700f, 1275f), w("4.9", 1292f, 700f, 1341f),
            w("ZincTest", 122f, 750f), w("33", 696f, 750f, 728f), w("g/dl", 944f, 750f), w("30", 1193f, 750f, 1226f), w("-", 1242f, 750f, 1259f), w("36", 1275f, 750f, 1308f),
            w("SugarTest", 122f, 650f), w("85", 714f, 650f, 747f), w("mg/dl", 945f, 650f), w("70", 1193f, 650f, 1226f), w("-", 1242f, 650f, 1259f), w("100", 1275f, 650f, 1325f),
        )
        val rows = AnchorParser(m).parse(ws, 1).associateBy { it.name }
        assertEquals("145", rows["LipidTest"]?.wert)
        assertEquals("-", rows["LipidTest"]?.flag)
        assertEquals(false, rows["LipidTest"]?.referenz.orEmpty().startsWith("-"))
        assertEquals("", rows["SugarTest"]?.flag)
    }

    @Test fun proposesDecimalFixAfterRepairingReference() {
        val r = repair(BefundRow(1, "alpha-1-Globulin", "32", "", "29 - 4.9", "%"))
        assertEquals("2.9 - 4.9", r.referenz)
        assertEquals("32", r.wert)
        assertEquals("3.2", RowCheck.lostDecimal(r))
        assertEquals("", RowCheck.reflag(r.copy(wert = "3.2")).flag)
    }

    @Test fun rowRepairGuardsPreserveValidForeignLabValues() {
        // Digit mismatch prevents "Vitamin B1 (VB)" -> "Vitamin B12"
        val b1 = repair(BefundRow(1, "Vitamin B1 (VB)", "64.5", "", "41.4-88.6", "µg/l"))
        assertEquals("Vitamin B1 (VB)", b1.name)
        assertEquals("µg/l", b1.einheit)
        // Valid foreign-lab units must not be rewritten (l/l -> %, g/l -> /µl)
        val hkt = repair(BefundRow(1, "Hämatokrit", "0.42", "", "0.40-0.52", "l/l"))
        assertEquals("l/l", hkt.einheit)
        val lymph = repair(BefundRow(1, "Lymphozyten", "2.64", "", "0.80-3.50", "g/l"))
        assertEquals("g/l", lymph.einheit)
        // Equal-length different reference bounds must not be overwritten (200-380 -> 200-360)
        val tf = repair(BefundRow(1, "Transferrin", "272.0", "", "200.0-380.0", "mg/dl"))
        assertEquals("200.0-380.0", tf.referenz)
        // OCR unit typos with '1' for 'l' (e.g. mg/d1, 1/l, mu/I) are still repaired
        val k = repair(BefundRow(1, "Kalium", "4.2", "", "3.5 - 5.0", "mmo1/l"))
        assertEquals("mmol/l", ParamMatcher.normUnit(k.einheit))   // the table contains mmol/l and mmol/L
        val tsh = repair(BefundRow(1, "TSH basal", "1.85", "", "0.27 - 4.20", "mu/I"))
        assertEquals("mu/l", tsh.einheit)
    }

    @Test fun repairsTruncatedAndMlKitUnitsSafely() {
        assertEquals("µg/l", repair(BefundRow(1, "Zirkonium", "0.12", "", "< 0.5", "ug/")).einheit)
        assertEquals("G/l", repair(BefundRow(1, "Thrombozyten (Impedanzmessung)", "210", "", "140 - 360", "G/")).einheit)
        assertEquals("kU/l", repair(BefundRow(1, "Aprikose IgE", "<0.35", "", "< 0,35", "kU/")).einheit)
        assertEquals("µIU/ml", repair(BefundRow(1, "TSH", "1.8", "", "0.4 - 4.0", "ulU/ml")).einheit)
        assertEquals("µg/l", repair(BefundRow(1, "Vitamin B2", "220", "", "180 - 300", "Hg/l")).einheit)
        assertEquals("mmol/l", repair(BefundRow(1, "Natrium", "140", "", "136 - 145", "mmo/l")).einheit)
        assertEquals("mg/dl", repair(BefundRow(1, "LDL-5 (Kapillarblut)", "12", "", "< 30", "mg/a")).einheit)
        assertEquals("µmol/l", repair(BefundRow(1, "HomocysteinX", "10", "", "< 15", "umol")).einheit)
        // Safety guards: valid mg/dl untouched, mg/d (24h urine) untouched for unknown param, Hämatokrit l/l scale mismatch not filled with %
        assertEquals("mg/dl", repair(BefundRow(1, "Kreatinin", "0.9", "", "0.6 - 1.2", "mg/dl")).einheit)
        assertEquals("mg/d", repair(BefundRow(1, "Unbekannt24hUrin", "120", "", "50 - 200", "mg/d")).einheit)
        assertEquals("", repair(BefundRow(1, "Hämatokrit", "0.36", "", "0.35 - 0.46", "")).einheit)
        // Parenthetical method suffix keeps original name while allowing unit lookup
        val leuko = repair(BefundRow(1, "Leukozyten (Durchflusszytometrie)", "10.4", "", "3.9 - 10.4", "G/"))
        assertEquals("Leukozyten (Durchflusszytometrie)", leuko.name)
        assertEquals("G/l", leuko.einheit)
        // Pixel 9 Pro regression guards: G/1 must become G/l (never /µl 1000x mismatch), I/I -> l/l, Hg/ & μ/l -> µg/l, lgE -> IgE
        assertEquals("G/l", repair(BefundRow(1, "Basophile (FCM)", "0.04", "", "0.01 - 0.08", "G/1")).einheit)
        assertEquals("l/l", repair(BefundRow(1, "Hämatokrit (Impedanzmessung)", "0.39", "", "0.36 - 0.48", "I/I")).einheit)
        assertEquals("µg/l", repair(BefundRow(1, "Vitamin B2 (Riboflavin)", "220", "", "180 - 300", "Hg/")).einheit)
        assertEquals("µg/l", repair(BefundRow(1, "Cadmium (Vollblut)", "0.4", "", "< 1.0", "μ/l")).einheit)
        assertEquals("Aprikose IgE", repair(BefundRow(1, "Aprikose lgE", "<0.35", "", "< 0,35", "kU/l")).name)
    }
}
