package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentalRowAssociationTest {
    private fun word(text: String, x: Float, y: Float) =
        OcrWord(text, x, y, x + 12f * text.length, y + 20f)

    @Test fun parsesGeometryFirstRowsWithoutEnablingProductionPath() {
        val words = listOf(
            word("Hämoglobin", 40f, 100f), word("12.5", 500f, 100f), word("g/dL", 650f, 100f),
            word("12", 900f, 100f), word("-", 940f, 100f), word("16", 960f, 100f),
            word("Ferritin", 40f, 180f), word("80", 500f, 180f), word("ng/mL", 650f, 180f),
            word("20", 900f, 180f), word("-", 940f, 180f), word("200", 960f, 180f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words), firstSeite = 7).single()

        assertEquals(2, rows.size)
        assertEquals(listOf(7, 7), rows.map { it.seite })
        assertEquals(listOf("Hämoglobin", "Ferritin"), rows.map { it.name })
        assertEquals(listOf("12.5", "80"), rows.map { it.wert })
    }

    @Test fun abstainsWhenThereIsNoStrongReferenceEvidence() {
        val words = listOf(word("Unbekannter", 40f, 100f), word("12.5", 500f, 100f), word("mg/L", 650f, 100f))

        assertEquals(emptyList<BefundRow>(), ExperimentalRowAssociation.parsePages(listOf(words)).single())
    }

    @Test fun withLineParserSuppressesDonorFormsUnlessForced() {
        val donorWords = listOf(
            word("Plasmaspende", 40f, 40f),
            word("Spender", 240f, 40f),
            word("Hämoglobin", 40f, 100f), word("13.5", 500f, 100f), word("g/dL", 650f, 100f),
            word("12", 900f, 100f), word("-", 940f, 100f), word("16", 960f, 100f),
        )
        val old = listOf(
            BefundPage(
                abnahme = "15.03.2026",
                rows = emptyList(),
                warnings = emptyList(),
                kind = PageKind.BEFUND,
                labor = "Spendezentrum",
            ),
        )

        val suppressed = ExperimentalRowAssociation.withLineParser(old, listOf(donorWords)).single()
        assertEquals(PageKind.KEIN_BEFUND, suppressed.kind)
        assertEquals(emptyList<BefundRow>(), suppressed.rows)
        assertEquals("15.03.2026", suppressed.abnahme)
        assertEquals("Spendezentrum", suppressed.labor)
        assertTrue(suppressed.warnings.any { "Spendebogen" in it })

        val forced = ExperimentalRowAssociation.withLineParser(old, listOf(donorWords), force = setOf(0)).single()
        assertEquals(PageKind.BEFUND, forced.kind)
        assertEquals(1, forced.rows.size)
        assertEquals("Hämoglobin", forced.rows.single().name)
    }

    @Test fun withLineParserKeepsKeinBefundWhenLineParserFindsNoRows() {
        val words = listOf(word("Unbekannter", 40f, 100f), word("12.5", 500f, 100f), word("mg/L", 650f, 100f))
        val old = listOf(
            BefundPage(
                abnahme = "01.02.2026",
                rows = emptyList(),
                warnings = listOf("Seite 1: kein Laborbefund"),
                kind = PageKind.KEIN_BEFUND,
                labor = "Labor Beispiel",
            ),
        )

        val result = ExperimentalRowAssociation.withLineParser(old, listOf(words)).single()
        assertEquals(old.single(), result)
    }

    @Test fun withLineParserPreservesMetadataAndClearsColumnModelsWhenRowsParsed() {
        val words = listOf(
            word("Hämoglobin", 40f, 100f), word("12.5", 500f, 100f), word("g/dL", 650f, 100f),
            word("12", 900f, 100f), word("-", 940f, 100f), word("16", 960f, 100f),
        )
        val old = listOf(
            BefundPage(
                abnahme = "20.04.2026",
                rows = emptyList(),
                warnings = listOf("Seite 3: Spalten der Vorseite passten nicht", "Seite 3: Hinweis bleibt"),
                columns = Columns(0.0, 500f, 900f, 650f, 1100f, 2000f, 20f),
                kind = PageKind.KEIN_BEFUND,
                generic = GenericCols(500f, 650f, 900f, 20f),
                labor = "Labor Eins",
            ),
        )

        val result = ExperimentalRowAssociation.withLineParser(old, listOf(words), firstSeite = 3).single()
        assertEquals(PageKind.BEFUND, result.kind)
        assertEquals("20.04.2026", result.abnahme)
        assertEquals("Labor Eins", result.labor)
        assertNull(result.columns)
        assertNull(result.generic)
        assertEquals(listOf("Seite 3: Hinweis bleibt"), result.warnings)
        assertEquals(1, result.rows.size)
        assertEquals(3, result.rows.single().seite)
    }

    @Test fun parsesDottedOcrConfusedAndGluedUnits() {
        val words = listOf(
            word("Erythrozyten", 40f, 100f), word("4.8", 500f, 100f), word("Mio./µl", 650f, 100f),
            word("4.2", 900f, 100f), word("-", 945f, 100f), word("5.4", 965f, 100f),
            word("Leukozyten", 40f, 180f), word("6.4", 500f, 180f), word("Tsd./µl", 650f, 180f),
            word("4.0", 900f, 180f), word("-", 945f, 180f), word("10.0", 965f, 180f),
            word("Kalium", 40f, 260f), word("4.1", 500f, 260f), word("mmo1/l", 650f, 260f),
            word("3.6", 900f, 260f), word("-", 945f, 260f), word("5.0", 965f, 260f),
            word("Hämoglobin", 40f, 340f), word("14.7g/dl", 500f, 340f),
            word("12.0", 900f, 340f), word("-", 955f, 340f), word("16.0", 975f, 340f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(4, rows.size)
        assertEquals(listOf("Erythrozyten", "Leukozyten", "Kalium", "Hämoglobin"), rows.map { it.name })
        assertEquals(listOf("4.8", "6.4", "4.1", "14.7"), rows.map { it.wert })
        assertEquals(listOf("Mio./µl", "Tsd./µl", "mmo1/l", "g/dl"), rows.map { it.einheit })
        assertEquals(listOf("4.2 - 5.4", "4.0 - 10.0", "3.6 - 5.0", "12.0 - 16.0"), rows.map { it.referenz })
    }

    @Test fun parsesFlagAfterValueAndGluedNegativeFlag() {
        val words = listOf(
            word("Natrium", 40f, 100f), word("148", 500f, 100f), word("+", 550f, 100f),
            word("mmol/l", 650f, 100f), word("135", 900f, 100f), word("-", 945f, 100f), word("145", 965f, 100f),
            word("Chlorid", 40f, 180f), word("94", 500f, 180f), word("-", 540f, 180f),
            word("mmol/l", 650f, 180f), word("98", 900f, 180f), word("-", 935f, 180f), word("107", 955f, 180f),
            word("Kalium", 40f, 260f), word("-3.4", 488f, 260f),
            word("mmol/l", 650f, 260f), word("3.6", 900f, 260f), word("-", 945f, 260f), word("5.0", 965f, 260f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(3, rows.size)
        assertEquals(listOf("Natrium", "Chlorid", "Kalium"), rows.map { it.name })
        assertEquals(listOf("148", "94", "3.4"), rows.map { it.wert })
        assertEquals(listOf("+", "-", "-"), rows.map { it.flag })
        assertEquals(listOf("mmol/l", "mmol/l", "mmol/l"), rows.map { it.einheit })
        assertEquals(listOf("135 - 145", "98 - 107", "3.6 - 5.0"), rows.map { it.referenz })
    }

    @Test fun parsesCensoredSplitValuesAndQualitativeSerology() {
        val words = listOf(
            word("CRP", 40f, 100f), word("<", 480f, 100f), word("0.5", 500f, 100f),
            word("mg/l", 650f, 100f), word("<", 900f, 100f), word("5.0", 920f, 100f),
            word("Anti-HBs", 40f, 180f), word("negativ", 500f, 180f), word("negativ", 900f, 180f),
            word("HIV-Ag/Ak", 40f, 260f), word("nicht", 500f, 260f), word("reaktiv", 570f, 260f),
            word("nicht", 900f, 260f), word("reaktiv", 970f, 260f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(3, rows.size)
        assertEquals(listOf("CRP", "Anti-HBs", "HIV-Ag/Ak"), rows.map { it.name })
        assertEquals(listOf("<0.5", "negativ", "nicht reaktiv"), rows.map { it.wert })
        assertEquals(listOf("< 5.0", "negativ", "nicht reaktiv"), rows.map { it.referenz })
        assertEquals(listOf("mg/l", "", ""), rows.map { it.einheit })
    }

    @Test fun recoversVerticalColumnOffsetBetweenNamesAndValues() {
        fun w30(text: String, x: Float, y: Float) =
            OcrWord(text, x, y, x + 15f * text.length, y + 30f)

        val dv = 22f
        val words = listOf(
            w30("Hämoglobin", 40f, 100f),
            w30("13.8", 500f, 100f + dv), w30("g/dl", 650f, 100f + dv),
            w30("12.0", 900f, 100f + dv), w30("-", 970f, 100f + dv), w30("16.0", 995f, 100f + dv),
            w30("Leukozyten", 40f, 190f),
            w30("7.2", 500f, 190f + dv), w30("Tsd./µl", 650f, 190f + dv),
            w30("4.0", 900f, 190f + dv), w30("-", 955f, 190f + dv), w30("10.0", 980f, 190f + dv),
            w30("Ferritin", 40f, 280f),
            w30("95", 500f, 280f + dv), w30("ng/ml", 650f, 280f + dv),
            w30("20", 900f, 280f + dv), w30("-", 940f, 280f + dv), w30("200", 965f, 280f + dv),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(3, rows.size)
        assertEquals(listOf("Hämoglobin", "Leukozyten", "Ferritin"), rows.map { it.name })
        assertEquals(listOf("13.8", "7.2", "95"), rows.map { it.wert })
        assertEquals(listOf("g/dl", "Tsd./µl", "ng/ml"), rows.map { it.einheit })
        assertEquals(listOf("12.0 - 16.0", "4.0 - 10.0", "20 - 200"), rows.map { it.referenz })
    }

    @Test fun keepsInNamePlusInsideParameterName() {
        val words = listOf(
            word("HIV", 40f, 100f), word("1/2-Antikörper", 86f, 100f), word("+", 262f, 100f), word("Antigen", 282f, 100f),
            word("negativ", 500f, 100f), word("negativ", 900f, 100f),
            word("HBs-Antigen", 40f, 180f), word("negativ", 500f, 180f), word("negativ", 900f, 180f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(2, rows.size)
        assertEquals("HIV 1/2-Antikörper + Antigen", rows[0].name)
        assertEquals("", rows[0].flag)
        assertEquals("negativ", rows[0].wert)
        assertEquals("negativ", rows[0].referenz)
    }

    @Test fun parsesIndexLeadingSlashAndSplitUnits() {
        val words = listOf(
            word("HOMA-Index", 40f, 100f), word("1.8", 500f, 100f), word("Index", 650f, 100f),
            word("<", 900f, 100f), word("2.0", 920f, 100f),
            word("Leukozyten", 40f, 180f), word("6400", 500f, 180f), word("/µl", 650f, 180f),
            word("4000", 900f, 180f), word("-", 960f, 180f), word("10000", 980f, 180f),
            word("Calprotectin", 40f, 260f), word("32", 500f, 260f), word("ug'g", 650f, 260f),
            word("<", 900f, 260f), word("50", 920f, 260f),
            word("Thrombozyten", 40f, 340f), word("245", 500f, 340f), word("x10^9/L", 650f, 340f),
            word("150", 900f, 340f), word("-", 950f, 340f), word("400", 970f, 340f),
            word("Quick-Zeit", 40f, 420f), word("12.5", 500f, 420f), word("second", 650f, 420f), word("(s)", 730f, 420f),
            word("10.0", 900f, 420f), word("-", 960f, 420f), word("14.0", 980f, 420f),
            word("Dosierung", 40f, 500f), word("15", 500f, 500f), word("mg", 650f, 500f), word("/kg", 682f, 500f),
            word("10", 900f, 500f), word("-", 940f, 500f), word("20", 960f, 500f),
            word("Neutrophile", 40f, 580f), word("3.8", 500f, 580f), word("10^9", 650f, 580f), word("/l", 706f, 580f),
            word("1.8", 900f, 580f), word("-", 950f, 580f), word("7.7", 970f, 580f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(7, rows.size)
        assertEquals(
            listOf("HOMA-Index", "Leukozyten", "Calprotectin", "Thrombozyten", "Quick-Zeit", "Dosierung", "Neutrophile"),
            rows.map { it.name },
        )
        assertEquals(listOf("1.8", "6400", "32", "245", "12.5", "15", "3.8"), rows.map { it.wert })
        assertEquals(
            listOf("Index", "/µl", "ug'g", "x10^9/L", "second(s)", "mg/kg", "10^9/l"),
            rows.map { it.einheit },
        )
        assertEquals(
            listOf("< 2.0", "4000 - 10000", "< 50", "150 - 400", "10.0 - 14.0", "10 - 20", "1.8 - 7.7"),
            rows.map { it.referenz },
        )
    }

    @Test fun ignoresMaterialColumnWordsInRest() {
        val words = listOf(
            word("Ferritin", 40f, 100f), word("85", 500f, 100f), word("ng/ml", 650f, 100f),
            word("20", 900f, 100f), word("-", 940f, 100f), word("200", 960f, 100f), word("Serum", 1100f, 100f),
            word("Hämoglobin", 40f, 180f), word("14.2", 500f, 180f), word("g/dl", 650f, 180f),
            word("12.0", 900f, 180f), word("-", 960f, 180f), word("16.0", 980f, 180f), word("EDTA", 1100f, 180f),
            word("Calprotectin", 40f, 260f), word("im", 196f, 260f), word("Stuhl", 232f, 260f),
            word("42", 500f, 260f), word("µg/g", 650f, 260f),
            word("<", 900f, 260f), word("50", 920f, 260f), word("Stuhl", 1100f, 260f),
            word("Kreatinin", 40f, 340f), word("0.9", 500f, 340f), word("mg/dl", 650f, 340f),
            word("0.7", 900f, 340f), word("-", 950f, 340f), word("1.2", 970f, 340f), word("Vollblut", 1100f, 340f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(4, rows.size)
        assertEquals(listOf("Ferritin", "Hämoglobin", "Calprotectin im Stuhl", "Kreatinin"), rows.map { it.name })
        assertEquals(listOf("85", "14.2", "42", "0.9"), rows.map { it.wert })
        assertEquals(listOf("ng/ml", "g/dl", "µg/g", "mg/dl"), rows.map { it.einheit })
        assertEquals(listOf("20 - 200", "12.0 - 16.0", "< 50", "0.7 - 1.2"), rows.map { it.referenz })
    }

    @Test fun parsesValueAfterReferenceLayout() {
        val afterRefWords = listOf(
            word("Hämoglobin", 40f, 100f), word("g/dl", 300f, 100f),
            word("(12.0", 500f, 100f), word("-", 570f, 100f), word("16.0)", 590f, 100f),
            word("13.8", 800f, 100f),
            word("Ferritin", 40f, 180f), word("ng/ml", 300f, 180f),
            word("20", 500f, 180f), word("-", 535f, 180f), word("200", 555f, 180f),
            word("95", 800f, 180f),
            word("CRP", 40f, 260f), word("mg/l", 300f, 260f),
            word("<", 500f, 260f), word("5.0", 520f, 260f),
            word("8.4", 800f, 260f), word("+", 845f, 260f),
        )
        val normalCensoredWords = listOf(
            word("CRP", 40f, 100f), word("<", 480f, 100f), word("0.5", 500f, 100f),
            word("mg/l", 650f, 100f), word("<", 900f, 100f), word("5.0", 920f, 100f),
        )

        val (afterRefRows, normalRows) = ExperimentalRowAssociation.parsePages(listOf(afterRefWords, normalCensoredWords))

        assertEquals(3, afterRefRows.size)
        assertEquals(listOf("Hämoglobin", "Ferritin", "CRP"), afterRefRows.map { it.name })
        assertEquals(listOf("13.8", "95", "8.4"), afterRefRows.map { it.wert })
        assertEquals(listOf("", "", "+"), afterRefRows.map { it.flag })
        assertEquals(listOf("g/dl", "ng/ml", "mg/l"), afterRefRows.map { it.einheit })
        assertEquals(listOf("12.0 - 16.0", "20 - 200", "< 5.0"), afterRefRows.map { it.referenz })

        assertEquals(1, normalRows.size)
        assertEquals("<0.5", normalRows.single().wert)
        assertEquals("< 5.0", normalRows.single().referenz)
    }

    @Test fun parsesGluedRangeInValueAfterRefAndRest() {
        val afterRefWords = listOf(
            word("Natrium", 40f, 100f), word("mmol/l", 300f, 100f),
            word("135—145", 500f, 100f), word("140", 800f, 100f),
            word("Kreatinin", 40f, 180f), word("mg/dl", 300f, 180f),
            word("0.70-1.20", 500f, 180f), word("0.90", 800f, 180f),
        )
        val restWords = listOf(
            word("Ferritin", 40f, 100f), word("85", 500f, 100f),
            word("ng/ml", 650f, 100f), word("30—400", 900f, 100f),
            word("TSH", 40f, 180f), word("2.1", 500f, 180f),
            word("mU/l", 650f, 180f), word("0.4-4.0", 900f, 180f),
            word("CA-Ag", 40f, 260f), word("19—9", 104f, 260f), word("12.0", 500f, 260f),
            word("U/ml", 650f, 260f), word("<", 900f, 260f), word("37", 920f, 260f),
        )

        val (afterRefRows, restRows) = ExperimentalRowAssociation.parsePages(listOf(afterRefWords, restWords))

        assertEquals(2, afterRefRows.size)
        assertEquals(listOf("Natrium", "Kreatinin"), afterRefRows.map { it.name })
        assertEquals(listOf("140", "0.90"), afterRefRows.map { it.wert })
        assertEquals(listOf("135 - 145", "0.70 - 1.20"), afterRefRows.map { it.referenz })
        assertEquals(listOf("mmol/l", "mg/dl"), afterRefRows.map { it.einheit })

        assertEquals(3, restRows.size)
        assertEquals(listOf("Ferritin", "TSH", "CA-Ag 19—9"), restRows.map { it.name })
        assertEquals(listOf("85", "2.1", "12.0"), restRows.map { it.wert })
        assertEquals(listOf("30 - 400", "0.4 - 4.0", "< 37"), restRows.map { it.referenz })
        assertEquals(listOf("ng/ml", "mU/l", "U/ml"), restRows.map { it.einheit })
    }

    @Test fun truncatesTrailingHistoryColumnAfterWideGap() {
        val words = listOf(
            word("Hämoglobin", 40f, 100f), word("14.2", 500f, 100f), word("g/dl", 650f, 100f),
            word("12.0", 800f, 100f), word("-", 860f, 100f), word("16.0", 884f, 100f),
            word("13.9", 1050f, 100f), word("01.02.2025", 1110f, 100f), word("Vorwert", 1250f, 100f),
            word("Natrium", 40f, 180f), word("140", 500f, 180f),
            word("135", 800f, 180f), word("-", 848f, 180f), word("145", 872f, 180f),
            word("mmol/l", 1000f, 180f), word("138", 1170f, 180f), word("Vorwert", 1220f, 180f),
            word("Kalium", 40f, 260f), word("4.2", 500f, 260f),
            word("mn", 650f, 260f), word("ol", 686f, 260f),
            word("3.6", 800f, 260f), word("-", 848f, 260f), word("5.0", 872f, 260f),
            word("Belastung", 40f, 340f), word("5", 500f, 340f),
            word("min", 530f, 340f), word("pro", 580f, 340f), word("Tag", 630f, 340f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(3, rows.size)
        assertEquals(listOf("Hämoglobin", "Natrium", "Kalium"), rows.map { it.name })
        assertEquals(listOf("14.2", "140", "4.2"), rows.map { it.wert })
        assertEquals(listOf("g/dl", "mmol/l", ""), rows.map { it.einheit })
        assertEquals(listOf("12.0 - 16.0", "135 - 145", "3.6 - 5.0"), rows.map { it.referenz })
    }

    @Test fun doesNotSwallowLineOnUnclosedParen() {
        val words = listOf(
            word("Vitamin", 40f, 100f), word("D", 136f, 100f), word("(25-OH", 160f, 100f),
            word("42.0", 500f, 100f), word("ng/ml", 650f, 100f),
            word("30", 900f, 100f), word("-", 936f, 100f), word("100", 960f, 100f),
            word("Calcium", 40f, 180f), word("(2)", 136f, 180f),
            word("2.4", 500f, 180f), word("mmol/l", 650f, 180f),
            word("2.1", 900f, 180f), word("-", 948f, 180f), word("2.6", 972f, 180f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(2, rows.size)
        assertEquals("42.0", rows[0].wert)
        assertEquals("ng/ml", rows[0].einheit)
        assertEquals("30 - 100", rows[0].referenz)
        assertEquals("Calcium ( 2 )", rows[1].name)
        assertEquals("2.4", rows[1].wert)
        assertEquals("mmol/l", rows[1].einheit)
        assertEquals("2.1 - 2.6", rows[1].referenz)
    }

    @Test fun parsesOcrDamagedSciAndTrailingSlashUnits() {
        val words = listOf(
            word("Leukozyten", 40f, 100f), word("6.4", 500f, 100f), word("103/ul", 650f, 100f),
            word("4.0", 900f, 100f), word("-", 948f, 100f), word("10.0", 972f, 100f),
            word("Erythrozyten", 40f, 180f), word("4.8", 500f, 180f), word("106/ul", 650f, 180f),
            word("4.2", 900f, 180f), word("-", 948f, 180f), word("5.4", 972f, 180f),
            word("Calprotectin", 40f, 260f), word("32", 500f, 260f), word("ug/", 650f, 260f),
            word("<", 900f, 260f), word("50", 924f, 260f),
            word("Thrombozyten", 40f, 340f), word("245", 500f, 340f), word("10^6/", 650f, 340f),
            word("150", 900f, 340f), word("-", 948f, 340f), word("400", 972f, 340f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(4, rows.size)
        assertEquals(listOf("Leukozyten", "Erythrozyten", "Calprotectin", "Thrombozyten"), rows.map { it.name })
        assertEquals(listOf("6.4", "4.8", "32", "245"), rows.map { it.wert })
        assertEquals(listOf("103/ul", "106/ul", "ug/", "10^6/"), rows.map { it.einheit })
        assertEquals(listOf("4.0 - 10.0", "4.2 - 5.4", "< 50", "150 - 400"), rows.map { it.referenz })
    }

    @Test fun parsesPeerSupportedCroppedMarginLines() {
        val croppedWords = listOf(
            word("Hämoglobin", 40f, 100f), word("14.2", 500f, 100f), word("(", 650f, 100f), word("bis", 670f, 100f),
            word("Erythrozyten", 40f, 180f), word("4.8", 500f, 180f),
            word("Leukozyten", 40f, 260f), word("6.5", 500f, 260f),
            word("Hinweis", 40f, 340f), word("1", 500f, 340f), word("pro", 530f, 340f),
        )
        val noEvidenceWords = listOf(
            word("ParameterA", 40f, 100f), word("14.2", 500f, 100f),
            word("ParameterB", 40f, 180f), word("4.8", 500f, 180f),
        )

        val (croppedRows, noEvidenceRows) = ExperimentalRowAssociation.parsePages(listOf(croppedWords, noEvidenceWords))

        assertEquals(3, croppedRows.size)
        assertEquals(listOf("Hämoglobin", "Erythrozyten", "Leukozyten"), croppedRows.map { it.name })
        assertEquals(listOf("14.2", "4.8", "6.5"), croppedRows.map { it.wert })
        assertEquals(emptyList<BefundRow>(), noEvidenceRows)
    }

    @Test fun parsesMultiWordPerAndIntUnits() {
        val words = listOf(
            word("Natrium", 40f, 100f), word("140", 500f, 100f),
            word("mmol", 650f, 100f), word("per", 708f, 100f), word("L", 754f, 100f),
            word("135", 900f, 100f), word("-", 945f, 100f), word("145", 965f, 100f),
            word("Ferritin", 40f, 180f), word("85", 500f, 180f),
            word("microgram", 650f, 180f), word("per", 768f, 180f), word("L", 814f, 180f),
            word("20", 900f, 180f), word("-", 945f, 180f), word("200", 965f, 180f),
            word("GOT", 40f, 260f), word("28", 500f, 260f),
            word("Int", 650f, 260f), word("Unit/L", 696f, 260f),
            word("10", 900f, 260f), word("-", 945f, 260f), word("50", 965f, 260f),
            word("CK-MB", 40f, 340f), word("110", 500f, 340f),
            word("Int", 650f, 340f), word("Unit/mL", 696f, 340f),
            word("<", 900f, 340f), word("170", 924f, 340f),
            word("Calprotectin", 40f, 420f), word("32", 500f, 420f),
            word("ug/g Stuhl", 650f, 420f),
            word("<", 900f, 420f), word("50", 924f, 420f),
        )

        val rows = ExperimentalRowAssociation.parsePages(listOf(words)).single()

        assertEquals(5, rows.size)
        assertEquals(listOf("Natrium", "Ferritin", "GOT", "CK-MB", "Calprotectin"), rows.map { it.name })
        assertEquals(listOf("140", "85", "28", "110", "32"), rows.map { it.wert })
        assertEquals(
            listOf("mmol per L", "microgram per L", "Int Unit/L", "Int Unit/mL", "ug/g Stuhl"),
            rows.map { it.einheit },
        )
        assertEquals(listOf("135 - 145", "20 - 200", "10 - 50", "< 170", "< 50"), rows.map { it.referenz })
    }

    @Test fun recoversLongNameTouchingAlignedValueColumnAndGluedPlusFlag() {
        val page1 = listOf(
            word("Hämoglobin", 40f, 100f), word("14.2", 500f, 100f), word("g/dl", 650f, 100f),
            word("12.0", 900f, 100f), word("-", 960f, 100f), word("16.0", 980f, 100f),
            word("Leukozyten", 40f, 180f), word("6.8", 500f, 180f), word("Tsd./µl", 650f, 180f),
            word("4.0", 900f, 180f), word("-", 960f, 180f), word("10.0", 980f, 180f),
            word("Verteilungsbreite", 40f, 260f), word("der", 250f, 260f), word("Ery.", 292f, 260f),
            word("(", 346f, 260f), word("RDW", 360f, 260f), word(")", 398f, 260f),
            word("Blut", 416f, 260f), word("(", 474f, 260f), word("B", 486f, 260f), word(")", 498f, 260f),
            word("13.5", 500f, 260f), word("%", 650f, 260f),
            word("11.5", 900f, 260f), word("-", 960f, 260f), word("14.5", 980f, 260f),
            word("Kalium", 40f, 340f), word("+5.6", 488f, 340f), word("(B)", 560f, 340f),
            word("mmol/l", 650f, 340f), word("3.6", 900f, 340f), word("-", 945f, 340f), word("5.0", 965f, 340f),
        )
        val page2 = listOf(
            word("Natrium", 40f, 100f), word("mmol/l", 300f, 100f),
            word("135", 500f, 100f), word("-", 545f, 100f), word("145", 565f, 100f),
            word("+152", 750f, 100f), word("(", 810f, 100f), word("S", 825f, 100f), word(")", 840f, 100f),
        )

        val (rows1, rows2) = ExperimentalRowAssociation.parsePages(listOf(page1, page2))

        assertEquals(4, rows1.size)
        assertEquals(
            listOf("Hämoglobin", "Leukozyten", "Verteilungsbreite der Ery. ( RDW ) Blut ( B )", "Kalium"),
            rows1.map { it.name },
        )
        assertEquals(listOf("14.2", "6.8", "13.5", "5.6"), rows1.map { it.wert })
        assertEquals(listOf("", "", "", "+"), rows1.map { it.flag })
        assertEquals(listOf("g/dl", "Tsd./µl", "%", "mmol/l"), rows1.map { it.einheit })
        assertEquals(listOf("12.0 - 16.0", "4.0 - 10.0", "11.5 - 14.5", "3.6 - 5.0"), rows1.map { it.referenz })

        assertEquals(1, rows2.size)
        assertEquals("Natrium", rows2.single().name)
        assertEquals("152", rows2.single().wert)
        assertEquals("+", rows2.single().flag)
        assertEquals("mmol/l", rows2.single().einheit)
        assertEquals("135 - 145", rows2.single().referenz)
    }

    @Test fun proposesDecimalFixAndTruncatesTrailingProseInValueAfterRef() {
        val page1 = listOf(
            word("Hämatokrit", 40f, 100f), word("472", 500f, 100f), word("%", 650f, 100f),
            word("35.0", 900f, 100f), word("-", 960f, 100f), word("48.0", 980f, 100f),
            word("CRP", 40f, 180f), word("180", 500f, 180f), word("+", 548f, 180f), word("mg/l", 650f, 180f),
            word("<", 900f, 180f), word("5.0", 924f, 180f),
        )
        val page2 = listOf(
            word("fT4-Wert", 40f, 100f), word("pmol/l", 200f, 100f),
            word("12.0", 350f, 100f), word("-", 410f, 100f), word("22.0", 430f, 100f),
            word("15.6", 600f, 100f), word("Kontrolle", 800f, 100f), word("empfohlen", 920f, 100f),
            word("TSH", 40f, 180f), word("mU/l", 200f, 180f),
            word("0.40", 350f, 180f), word("4.00", 418f, 180f), word("1.85", 600f, 180f),
        )

        val (rows1, rows2) = ExperimentalRowAssociation.parsePages(listOf(page1, page2))

        assertEquals(2, rows1.size)
        assertEquals(listOf("472", "180"), rows1.map { it.wert })   // never changed silently
        assertEquals("47.2", RowCheck.lostDecimal(rows1[0]))
        assertEquals(listOf("", "+"), rows1.map { it.flag })
        assertEquals(listOf("", ""), rows1.map { it.gelesen })

        assertEquals(2, rows2.size)
        assertEquals(listOf("fT4-Wert", "TSH"), rows2.map { it.name })
        assertEquals(listOf("15.6", "1.85"), rows2.map { it.wert })
        assertEquals(listOf("pmol/l", "mU/l"), rows2.map { it.einheit })
        assertEquals(listOf("12.0 - 22.0", "0.40 - 4.00"), rows2.map { it.referenz })
    }
}
