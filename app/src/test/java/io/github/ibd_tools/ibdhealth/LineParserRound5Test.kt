package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LineParserRound5Test {
    private fun row(y: Float, vararg toks: Triple<String, Float, Float>): List<OcrWord> =
        toks.map { (txt, l, r) -> OcrWord(txt, l, y, r, y + 20f) }

    @Test fun recognizesOcrDotUnitsLikeMioUl() {
        val words = row(
            100f,
            Triple("Erythrozyten", 100f, 300f),
            Triple("4.92", 600f, 660f),
            Triple("(", 900f, 910f),
            Triple("4.40", 920f, 980f),
            Triple("-", 1000f, 1010f),
            Triple("5.90", 1030f, 1090f),
            Triple(")", 1100f, 1110f),
            Triple("Mio.ul", 1130f, 1230f),
        ) + row(
            140f,
            Triple("Hämoglobin", 100f, 290f),
            Triple("15.3", 600f, 660f),
            Triple("(", 900f, 910f),
            Triple("13.5", 920f, 980f),
            Triple("-", 1000f, 1010f),
            Triple("17.5", 1030f, 1090f),
            Triple(")", 1100f, 1110f),
            Triple("g/dl", 1130f, 1200f),
        )
        val parsed = LineParser.parse(words, 1)
        assertEquals(2, parsed.size)
        val ery = parsed.first { it.name == "Erythrozyten" }
        assertEquals("4.92", ery.wert)
        assertEquals("Mio.ul", ery.einheit)
        assertEquals("4.40 - 5.90", ery.referenz)
    }

    @Test fun acceptsWhitelistedTwoLetterLabNamesOnlyWithUnitOrRef() {
        val words = row(
            100f,
            Triple("CK", 100f, 140f),
            Triple("90", 600f, 635f),
            Triple("U/l", 700f, 745f),
            Triple("<", 900f, 915f),
            Triple("190", 930f, 980f),
        ) + row(
            140f,
            Triple("Hb", 100f, 140f),
            Triple("14.2", 600f, 660f),
            Triple("g/dl", 700f, 760f),
            Triple("13.5", 900f, 960f),
            Triple("-", 980f, 995f),
            Triple("17.5", 1015f, 1075f),
        ) + row(
            180f,
            Triple("fT4", 100f, 150f),
            Triple("1.2", 600f, 650f),
            Triple("ng/dl", 700f, 770f),
            Triple("0.8", 900f, 950f),
            Triple("-", 970f, 985f),
            Triple("1.8", 1005f, 1055f),
        ) + row(
            220f,
            Triple("ab", 100f, 135f),
            Triple("12", 600f, 635f),
        )
        val parsed = LineParser.parse(words, 1)
        assertEquals(listOf("CK", "Hb", "fT4"), parsed.map { it.name })
        assertFalse(parsed.any { it.name == "ab" })
    }

    @Test fun stripsAlignedTrailingKuerzelColumnOnlyWithAtLeastThreeRows() {
        val aligned = row(
            100f,
            Triple("Kalium", 100f, 240f),
            Triple("K", 500f, 520f),
            Triple("4.4", 700f, 750f),
            Triple("mmol/l", 880f, 970f),
            Triple("3.5", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("5.1", 1195f, 1245f),
        ) + row(
            140f,
            Triple("Ferritin", 100f, 260f),
            Triple("FERR", 500f, 560f),
            Triple("88", 700f, 750f),
            Triple("ng/ml", 880f, 960f),
            Triple("30", 1100f, 1140f),
            Triple("-", 1160f, 1175f),
            Triple("400", 1195f, 1245f),
        ) + row(
            180f,
            Triple("Hämoglobin", 100f, 310f),
            Triple("HB", 500f, 540f),
            Triple("14.1", 700f, 760f),
            Triple("g/dl", 880f, 940f),
            Triple("13.5", 1100f, 1160f),
            Triple("-", 1175f, 1190f),
            Triple("17.5", 1205f, 1265f),
        )
        val parsedAligned = LineParser.parse(aligned, 1)
        assertEquals(listOf("Kalium", "Ferritin", "Hämoglobin"), parsedAligned.map { it.name })

        // Single row with a wide gap must NOT strip
        val singleWide = row(
            100f,
            Triple("Kalium", 100f, 240f),
            Triple("K", 500f, 520f),
            Triple("4.4", 700f, 750f),
            Triple("mmol/l", 880f, 970f),
            Triple("3.5", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("5.1", 1195f, 1245f),
        ) + row(
            140f,
            Triple("Natrium", 100f, 250f),
            Triple("140", 700f, 750f),
            Triple("mmol/l", 880f, 970f),
            Triple("135", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("145", 1195f, 1245f),
        )
        val parsedSingle = LineParser.parse(singleWide, 1)
        assertTrue(parsedSingle.any { it.name == "Kalium K" })
    }

    @Test fun stripsAlignedLeadingEbmColumnOnlyWithAtLeastThreeRows() {
        val page = row(
            100f,
            Triple("B111H1", 20f, 90f),
            Triple("GPT", 110f, 165f),
            Triple("(ALAT)", 175f, 255f),
            Triple("23", 700f, 735f),
            Triple("U/l", 880f, 930f),
            Triple("<", 1100f, 1115f),
            Triple("50", 1130f, 1165f),
        ) + row(
            140f,
            Triple("222H1", 20f, 90f),
            Triple("GOT", 110f, 165f),
            Triple("(ASAT)", 175f, 260f),
            Triple("31", 700f, 735f),
            Triple("U/l", 880f, 930f),
            Triple("<", 1100f, 1115f),
            Triple("50", 1130f, 1165f),
        ) + row(
            180f,
            Triple("333", 20f, 55f),
            Triple("H1", 60f, 90f),
            Triple("Bilirubin", 110f, 220f),
            Triple("gesamt", 230f, 320f),
            Triple("0.6", 700f, 745f),
            Triple("mg/dl", 880f, 960f),
            Triple("<", 1100f, 1115f),
            Triple("1.2", 1130f, 1175f),
        ) + row(
            220f,
            Triple("444", 20f, 65f),
            Triple("Natrium", 110f, 210f),
            Triple("138", 700f, 750f),
            Triple("mmol/l", 880f, 970f),
            Triple("136", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("145", 1195f, 1245f),
        )
        val parsed = LineParser.parse(page, 1)
        assertEquals(listOf("GPT (ALAT)", "GOT (ASAT)", "Bilirubin gesamt", "Natrium"), parsed.map { it.name })

        // Single EBM row must NOT strip
        val single = row(
            100f,
            Triple("222H1", 20f, 90f),
            Triple("GOT", 110f, 165f),
            Triple("(ASAT)", 175f, 260f),
            Triple("31", 700f, 735f),
            Triple("U/l", 880f, 930f),
            Triple("<", 1100f, 1115f),
            Triple("50", 1130f, 1165f),
        ) + row(
            140f,
            Triple("Natrium", 110f, 210f),
            Triple("138", 700f, 750f),
            Triple("mmol/l", 880f, 970f),
            Triple("136", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("145", 1195f, 1245f),
        )
        val parsedSingle = LineParser.parse(single, 1)
        assertTrue(parsedSingle.any { it.name == "222H1 GOT (ASAT)" })
    }

    @Test fun rejectsTelefonDruckdatumAndUnitOnlyNames() {
        val page = row(
            100f,
            Triple("Kalium", 100f, 240f),
            Triple("4.4", 700f, 750f),
            Triple("mmol/l", 880f, 970f),
            Triple("3.5", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("5.1", 1195f, 1245f),
        ) + row(
            140f,
            Triple("LABOR", 100f, 190f),
            Triple("MVZ", 200f, 260f),
            Triple("TELEFON:", 270f, 390f),
            Triple("030", 700f, 750f),
            Triple("123", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("456", 1195f, 1245f),
        ) + row(
            180f,
            Triple("Druckdatum:", 100f, 250f),
            Triple("01.0", 700f, 750f),
            Triple("-", 1165f, 1180f),
            Triple("1.2026", 1195f, 1280f),
        ) + row(
            220f,
            Triple("mg/dl", 100f, 180f),
            Triple("0.70", 190f, 250f),
            Triple("1.20", 700f, 760f),
            Triple("0.7", 1100f, 1140f),
            Triple("-", 1160f, 1175f),
            Triple("1.2", 1190f, 1235f),
        )
        val parsed = LineParser.parse(page, 1)
        assertEquals(listOf("Kalium"), parsed.map { it.name })
    }

    @Test fun recognizesGeneticQualitativeValuesAlignedWithNumericAnchor() {
        val page = row(
            100f,
            Triple("X100Y-Mutation", 100f, 290f),
            Triple("im", 300f, 325f),
            Triple("ABC-Gen", 335f, 450f),
            Triple("nicht", 700f, 760f),
            Triple("nachg.", 770f, 850f),
        ) + row(
            140f,
            Triple("Z20W-Mutation", 100f, 290f),
            Triple("im", 300f, 325f),
            Triple("ABC-Gen", 335f, 450f),
            Triple("heterozygot", 700f, 840f),
        ) + row(
            180f,
            Triple("CRP", 100f, 160f),
            Triple("<1", 700f, 740f),
            Triple("mg/l", 880f, 940f),
            Triple("bis", 1100f, 1140f),
            Triple("5", 1155f, 1175f),
        ) + row(
            220f,
            Triple("Ferritin", 100f, 200f),
            Triple("120", 700f, 750f),
            Triple("ng/ml", 880f, 960f),
            Triple("30", 1100f, 1140f),
            Triple("-", 1155f, 1170f),
            Triple("400", 1185f, 1245f),
        )
        val parsed = LineParser.parse(page, 1)
        assertTrue(parsed.any { it.name == "X100Y-Mutation im ABC-Gen" && it.wert == "nicht nachg." })
        assertTrue(parsed.any { it.name == "Z20W-Mutation im ABC-Gen" && it.wert == "heterozygot" })
    }

    @Test fun relaxesTrailingKuerzelGapOnceColumnIsEstablished() {
        val page = row(
            100f,
            Triple("Kalium", 100f, 240f),
            Triple("K", 400f, 420f),
            Triple("4.4", 700f, 750f),
            Triple("mmol/l", 880f, 970f),
            Triple("3.5", 1100f, 1150f),
            Triple("-", 1165f, 1180f),
            Triple("5.1", 1195f, 1245f),
        ) + row(
            140f,
            Triple("Ferritin", 100f, 260f),
            Triple("FERR", 400f, 460f),
            Triple("88", 700f, 750f),
            Triple("ng/ml", 880f, 960f),
            Triple("30", 1100f, 1140f),
            Triple("-", 1160f, 1175f),
            Triple("400", 1195f, 1245f),
        ) + row(
            180f,
            Triple("Hämoglobin", 100f, 300f),
            Triple("HB", 400f, 440f),
            Triple("14.1", 700f, 760f),
            Triple("g/dl", 880f, 940f),
            Triple("13.5", 1100f, 1160f),
            Triple("-", 1175f, 1190f),
            Triple("17.5", 1205f, 1265f),
        ) + row(
            // Tighter 2.0*mh (40px) gap after wide name, aligned at x=400
            220f,
            Triple("Creatinin", 100f, 240f),
            Triple("(Jaffé)", 250f, 360f),
            Triple("KREA", 400f, 460f),
            Triple("0.93", 700f, 755f),
            Triple("mg/dl", 880f, 960f),
            Triple("<", 1100f, 1115f),
            Triple("1.20", 1130f, 1190f),
        )
        val parsed = LineParser.parse(page, 1)
        assertEquals(listOf("Kalium", "Ferritin", "Hämoglobin", "Creatinin (Jaffé)"), parsed.map { it.name })
    }

    @Test fun handlesHeaderUnitsNegativeRangesPriorDateAndGluedArrows() {
        val page = row(
            60f,
            Triple("Analyt", 100f, 180f),
            Triple("Messwert", 500f, 620f),
        ) + row(
            85f,
            Triple("[µg/l]", 515f, 595f),
        ) + row(
            130f,
            Triple("Aluminium", 100f, 230f),
            Triple("15,1", 520f, 580f),
            Triple("<", 750f, 765f),
            Triple("17", 780f, 810f),
        ) + row(
            170f,
            Triple("Kreatinin", 100f, 220f),
            Triple("[g/l]", 230f, 290f),
            Triple("0,21", 520f, 580f),
            Triple("0,29", 750f, 810f),
            Triple("-", 825f, 835f),
            Triple("2,26", 850f, 910f),
        ) + row(
            210f,
            Triple("Natrium", 100f, 210f),
            Triple("-0.7", 520f, 580f),
            Triple("-10,0", 750f, 820f),
            Triple("bis", 835f, 875f),
            Triple("10,0", 890f, 950f),
            Triple("%", 1020f, 1045f),
        ) + row(
            250f,
            Triple("Phosphor", 100f, 220f),
            Triple("15.7A", 520f, 595f),
            Triple("-15,0", 750f, 820f),
            Triple("bis", 835f, 875f),
            Triple("15,0", 890f, 950f),
            Triple("%", 1020f, 1045f),
        ) + row(
            290f,
            Triple("Jodid", 100f, 175f),
            Triple("i.", 185f, 200f),
            Triple("Urin", 210f, 265f),
            Triple("70,8", 520f, 580f),
            Triple("µg/g", 600f, 665f),
            Triple("Kreatinin", 675f, 795f),
            Triple("1,00", 890f, 950f),
            Triple("(", 960f, 970f),
            Triple("1.2.20", 972f, 1060f),
            Triple(")", 1062f, 1072f),
            Triple(">", 1140f, 1155f),
            Triple("105", 1170f, 1220f),
        ) + listOf(
            // Vertically rotated margin text must be ignored
            OcrWord("Referenznummer:", 40f, 200f, 58f, 380f),
        )
        val parsed = LineParser.parse(page, 1).associateBy { it.name }
        assertEquals("µg/l", parsed["Aluminium"]?.einheit)
        assertEquals("g/l", parsed["Kreatinin"]?.einheit)
        assertEquals("-0.7", parsed["Natrium"]?.wert)
        assertEquals("", parsed["Natrium"]?.flag)
        assertEquals("-10,0 - 10,0", parsed["Natrium"]?.referenz)
        assertEquals("15.7", parsed["Phosphor"]?.wert)
        assertEquals("+", parsed["Phosphor"]?.flag)
        assertEquals("µg/g Kreatinin", parsed["Jodid i. Urin"]?.einheit)
        assertEquals("> 105", parsed["Jodid i. Urin"]?.referenz)
        assertFalse(parsed.keys.any { "Referenznummer" in it })
    }
}
