package io.github.ibd_tools.ibdhealth

import io.github.ibd_tools.ibdhealth.DocCategory.*
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate

/** Conclusion and scores in the text of a report. All reports are invented. */
class ExamTextTest {
    private val day = LocalDate.of(2030, 1, 5)
    private fun find(t: String, c: DocCategory = ENDOSCOPY) = ExamText.find(t, c, day)
    private fun values(t: String, c: DocCategory = ENDOSCOPY) = find(t, c).suggestions.associate { it.score.token to it.value }
    private fun ses(value: String?, vararg texts: String) { for (t in texts) assertEquals(t, value, values(t)["ses_cd"]) }
    private fun none(c: DocCategory, vararg texts: String) { for (t in texts) assertEquals(t, emptyMap<String, String>(), values(t, c)) }
    private fun one(c: DocCategory, token: String, value: String, vararg texts: String) { for (t in texts) assertEquals(t, mapOf(token to value), values(t, c)) }

    @Test fun usualSpellingsOfNameAndValue() = ses("4", "SES-CD: 4", "SES-CD-Score 4", "SES-CD 4", "SES CD = 4", "SES-CD\u00A04", "SES\u2013CD: 4.", "SES-CD (0-56): 4", "SES-CD 4 (0\u201356)",
        "SES-CD (Simple Endoscopic Score for Crohn's Disease): 4", "Simple Endoscopic Score (SES-CD): 4", "The SES-CD score was 4.", "Der SES-CD beträgt aktuell 4 Punkte.", "SES-CD insgesamt 4, keine Stenose", "(SES-CD 4)")

    @Test fun lineBreaksAndNoiseBetweenNameAndValue() = ses("4", "SES-CD\n4", "SES-CD:\n4\n", "SES-CD ........ 4", "SES-CD | 4 |", "SES-CD Score :  4", "SES-CD _ 4", "Beurteilung:\nSES-\nCD 4".replace("-\n", "-"))

    @Test fun otherSignsAroundTheNumberMeanNoSuggestion() = ses(null, "SES-CD 1O", "SES-CD 4?", "SES-CD l2", "SES-CD ca. 4", "SES-CD: -", "SES-CD 4/56", "SES-CD 4 von 56", "SES-CD 4 (von 56)", "SES-CD 4 out of 56",
        "SES-CD 4-6", "SES-CD 4 bis 6", "SES-CD 4 7", "SES-CD 4 (7)", "SES-CD 4,5", "SES-CD 99", "SES-CD 2030", "SES-CD 4 %", "SES-CD: 5 Segmente untersucht", "SES-CD\n1. Ileum gerötet", "SES-CD\n\n4", "SES-CD Ileum 3", "SES-CD -4")

    @Test fun decimals() {
        one(ENDOSCOPY, "cdeis", "8.5", "CDEIS 8,5", "CDEIS: 8.5")
        one(ULTRASOUND, "buss", "5.2", "BUSS 5,2")
        one(ULTRASOUND, "muc", "7.3", "MUC: 7,3", "Milan Ultrasound Criteria 7.3")
    }

    @Test fun goalsAndScalesAreNotResults() {
        ses(null, "SES-CD < 3", "SES-CD ≤ 2", "SES-CD unter 3", "SES-CD >= 4", "Ziel: SES-CD 2", "Target SES-CD of 2", "Therapieziele:\n- SES-CD 2\n- CRP normal", "SES-CD 0-2 Remission, 3-6 mild", "SES-CD 2 oder weniger", "SES-CD 2 or less", "A SES-CD of 2 would be ideal", "Zielbereich: SES-CD 2",
            "Remission ist definiert als SES-CD 2", "SES-CD 0 = keine Entzündung", "Legende:\nSES-CD 3 leicht", "SES-CD (0-56)", "SES-CD 0–56")
        ses("4", "SES-CD 4\nZiel: SES-CD < 3", "SES-CD: 4\nSkala: SES-CD 0-56", "SES-CD 4. Ziel ist ein SES-CD unter 3.")
        none(ENDOSCOPY, "Mayo 0 = normal, Mayo 1 = Erythem, Mayo 2 = Erosionen")
    }

    @Test fun negations() = ses(null, "SES-CD nicht bestimmbar", "Kein SES-CD erhoben", "SES-CD not calculated", "Nicht SES-CD 4", "SES-CD 4 nicht erreicht")

    @Test fun differentValuesOfOneScore() {
        ses(null, "SES-CD 4\nBeurteilung: SES-CD 6", "SES-CD 12 -> 4", "SES-CD von 12 auf 4 gesunken", "SES-CD 12, jetzt 4", "SES-CD improved from 12 to 4", "SES-CD 4 statt 12", "SES-CD 4\nSES-CD wurde aus 5 Segmenten berechnet")
        ses("4", "SES-CD 4\nBeurteilung: SES-CD 4")
    }

    @Test fun earlierFindings() {
        ses(null, "Vorbefund: SES-CD 12", "Voruntersuchung vom 03.02.2028:\nUlzera im Ileum.\nSES-CD 12", "SES-CD 12 im Vorbefund", "SES-CD 12 lt. Vorbefund", "SES-CD 12. Vorbefund", "SES-CD (Vorbefund) 12", "Zuletzt SES-CD 12",
            "Anamnese: bekannter M. Crohn,\nSES-CD 12", "Previous colonoscopy: SES-CD 12", "Compared with the prior examination, SES-CD 12", "SES-CD 12 at the last colonoscopy", "Vor 2 Jahren SES-CD 12", "SES-CD 12 two years ago",
            "Im Vergleich zur Voruntersuchung SES-CD 12", "Voruntersuchung 2028\nBefund: SES-CD 12", "SES-CD 4, vorher 12", "SES-CD 12 vor Therapiebeginn", "SES-CD 12 before treatment", "Letzter SES-CD 12", "SES-CD bei Erstdiagnose 12", "Aktuell SES-CD 4, Voruntersuchung SES-CD 12")
        ses("4", "Indikation: Vergleich zur Voruntersuchung bei M. Crohn, Kontrolle nach Therapiewechsel und Absprache mit der Praxis\nBefund:\nSES-CD 4", "SES-CD 4. Im Vergleich zum Vorbefund gebessert.")
        ses(null, "Befund: SES-CD 4\nVorbefund: SES-CD 12")
    }

    @Test fun datesOfOtherExaminations() {
        ses(null, "Koloskopie vom 03.02.2028: SES-CD 12", "SES-CD 12 (2028)", "SES-CD 12 (02/2028)", "SES-CD 12 am 3. Februar 2028", "Colonoscopy 3 February 2028\nFindings:\nSES-CD 12", "03.02.2028 Koloskopie\nBefund: SES-CD 12", "SES-CD 12 in February 2028", "2028: SES-CD 12")
        ses("4", "Koloskopie vom 05.01.2030: SES-CD 4", "Koloskopie 2030\nSES-CD 4", "Examination 5 January 2030\nSES-CD 4", "Koloskopie 05/01/2030\nSES-CD 4", "geb. 01.02.1980\nKoloskopie vom 05.01.2030, Druck 07.01.2030\nBefund:\nSES-CD 4")
    }

    @Test fun endoscopicMayoOnly() {
        one(ENDOSCOPY, "mayo_endo", "1", "Mayo 1", "Colitis ulcerosa, Mayo 1", "Endoskopischer Mayo-Score: 1", "Mayo endoscopic subscore 1", "MES 1", "Mayo Grad 1", "Endoscopic Mayo score (MES) of 1", "Total Mayo score 8, endoscopic Mayo subscore 1")
        none(ENDOSCOPY, "Mayo 8", "Total Mayo score 2", "Gesamt-Mayo-Score 2", "Mayo-Gesamtscore 2", "Partial Mayo score 2", "Partieller Mayo-Score 2", "Mayo Clinic Score 2", "Mayo Clinic 2", "Mayo Clinic, 3 Muster Street", "Mayo 2-3", "Mayo 2 von 3", "Mayo 2 von 12",
            "Mayo-Score 2\nMayo-Gesamtscore 8", "Stuhlfrequenz 1, Mayo-Score 3", "Mayo II", "Mayo 1,5", "Mayo 2 im Rektum, 1 im Sigma", "Rektum Mayo 2, Sigma Mayo 1", "Mes 1")
    }

    @Test fun rutgeertsIsAGrade() {
        one(ENDOSCOPY, "rutgeerts", "i2a", "Rutgeerts i2a", "Rutgeerts-Score: i2a", "Rutgeerts I2a", "Rutgeerts score i2a.", "Anastomose reizlos, Rezidiv i2a nach Rutgeerts", "i2a (Rutgeerts)", "Modifizierter Rutgeerts-Score i2a")
        one(ENDOSCOPY, "rutgeerts", "i3", "Rutgeerts 3", "Rutgeerts Grad i3")
        none(ENDOSCOPY, "Rutgeerts 12a", "Rutgeerts i5", "Rutgeerts i3a", "Rutgeerts i0-i4", "Rutgeerts ≥ i2", "≥ i2 nach Rutgeerts", "Rutgeerts i1-i2", "i1-i2 nach Rutgeerts", "Rutgeerts i2a/b", "ab i2 nach Rutgeerts", "Rutgeerts i1 oder i2")
    }

    @Test fun otherEndoscopicScores() {
        one(ENDOSCOPY, "uceis", "3", "UCEIS 3", "UCEIS-Score: 3", "UCEIS (0-8) 3")
        none(ENDOSCOPY, "UCEIS 9", "UCEIS 3/8", "MM-SES-CD 4", "PDAI 4", "Perianaler Befund, kein Pouch. PDAI 4")
        one(ENDOSCOPY, "pdai", "4", "Pouchoskopie: Pouch reizlos. PDAI 4")
        assertEquals(mapOf("ses_cd" to "4", "cdeis" to "6.2"), values("SES-CD: 4\nCDEIS: 6,2"))
        none(ENDOSCOPY, "SES-CD UCEIS Mayo\n4 3 2", "SES-CD CDEIS\n4 6")
    }

    @Test fun ultrasoundScores() {
        one(ULTRASOUND, "ibus_sas", "42", "IBUS-SAS 42", "IBUS-SAS: 42 (0-100)")
        one(ULTRASOUND, "sus_cd", "2", "SUS-CD 2")
        none(ULTRASOUND, "IBUS-SAS 142", "IBUS 4", "SUS-CD 7", "MUC > 6,2", "Buss 5", "Dr. Buss 3", "MUC-2 positiv", "BUSS Ileum 5,2, Sigma 3,1", "BUSS 5,2 im Ileum, 3,1 im Sigma")
    }

    @Test fun wallThickness() {
        one(ULTRASOUND, "wanddicke", "6", "Darmwanddicke 6 mm", "Wanddicke im terminalen Ileum 6 mm", "Wanddicke: 6mm", "Wanddicke maximal 6 mm", "Wanddicke max. 6 mm", "Bowel wall thickness of the terminal ileum is 6 mm.", "BWT 6 mm",
            "Wanddicke 6 mm (Norm < 3 mm)", "Wandverdickung des Sigmas auf 6 mm", "Wanddicke des terminalen\nIleums 6 mm")
        one(ULTRASOUND, "wanddicke", "4.5", "Wanddicke 4,5 mm")
        none(ULTRASOUND, "Wanddicke: Ileum 6 mm, Sigma 3 mm", "Wanddicke 6 mm im Ileum, 3 mm im Sigma", "Wanddicke 6 mm im Ileum. Sigma 3 mm.", "Wanddicke 6", "Wanddicke 0,6 cm", "Wanddicke 5-6 mm", "Wanddicke < 3 mm", "Wanddicke unter 3 mm", "Wanddicke bis 3 mm normal",
            "Gallenblasenwanddicke 3 mm", "Gallenblase: Wanddicke 3 mm", "Wanddicke normal, Lymphknoten 8 mm", "Wanddicke 6 x 4 mm", "Wanddicke 6 mm, vorher 9 mm", "Ileum Wanddicke 6 mm\nSigma Wanddicke 3 mm", "Wanddicke 60 mm", "Harnblase mit Wanddicke 5 mm")
    }

    @Test fun mriScores() {
        one(MRI, "maria", "12", "MaRIA 12", "MaRIA-Score: 12", "MARIA score 12")
        one(MRI, "smaria", "2", "sMaRIA 2", "simplified MaRIA (sMaRIA) 2", "s-MaRIA: 2", "sMARIA 2")
        assertEquals(mapOf("maria" to "12", "smaria" to "2"), values("MaRIA 12\nsMaRIA 2", MRI))
        none(MRI, "Maria 12", "Maria Muster, 45 Jahre", "Station Maria 4", "simplified MaRIA 2", "vereinfachter MaRIA 2", "MaRIA Ileum 12, Sigma 7", "MaRIA 12 im Ileum, 7 im Sigma", "MaRIA > 11")
    }

    @Test fun histologyScores() {
        one(HISTOLOGY, "nancy", "2", "Nancy-Index 2", "Nancy histological index: 2", "Nancy Grad 2")
        one(HISTOLOGY, "geboes", "3.1", "Geboes 3.1", "Geboes-Score: 3,1", "Geboes grade 3.1")
        one(HISTOLOGY, "robarts", "6", "Robarts Histopathology Index 6", "RHI: 6")
        none(HISTOLOGY, "Nancy 5", "Geboes 2B.1", "Geboes 3.1, 4.1", "Geboes Grad 3, Subgrad 3.1", "Geboes 0.1-5.4", "Geboes 12", "Geboes 3.1/5.4", "Nancy 0-4")
    }

    @Test fun onlyScoresOfTheCategory() {
        none(HISTOLOGY, "SES-CD 4"); none(MRI, "SES-CD 4", "Darmwanddicke 6 mm"); none(ENDOSCOPY, "Nancy 2", "IBUS-SAS 42"); none(DOCTOR, "SES-CD 4"); none(OTHER, "SES-CD 4")
        assertNull(find("Beurteilung: ruhig", DOCTOR).quote)
    }

    @Test fun severalScoresInOneReport() = assertEquals(mapOf("mayo_endo" to "2", "uceis" to "4"),
        values("Praxis Muster\nKoloskopie vom 05.01.2030\nIndikation: Colitis ulcerosa seit 2021, letzte Koloskopie 2028\nBefund:\nRötung bis zur linken Flexur, Mayo 2, UCEIS 4.\nBeurteilung:\nLinksseitige Colitis, Mayo 2."))

    @Test fun passageShowsWhereTheValueStands() {
        val p = find("Befund:\nGeringe Rötung im terminalen Ileum mit einzelnen Aphthen, übriges Kolon unauffällig bei guter Vorbereitung. Der SES-CD beträgt 4. Keine Stenose.").suggestions.single().passage
        assertTrue(p, "SES-CD beträgt 4" in p && p.length < 130)
        assertTrue("4" in find("SES-CD\n4").suggestions.single().passage)
    }

    @Test fun keyOfASuggestionStaysTheSame() = assertEquals("ses_cd=4", find("SES-CD 4").suggestions.single().key)

    @Test fun quotesTheConclusionWordForWord() {
        assertEquals("Geringe Entzündung im terminalen Ileum.", find("Befund:\nAphthen im Ileum.\nBeurteilung:\nGeringe Entzündung im\nterminalen Ileum.\nEmpfehlung:\nKontrolle").quote)
        assertEquals("Mild inflammation.", find("Findings: Aphthae.\n\nImpression: Mild inflammation.\nRecommendations: none").quote)
        assertEquals("No activity.", find("CONCLUSION\nNo activity.\nDr. Muster".let { "Practice\nExample\nReport\n$it" }).quote)
        assertEquals("Aphthen im Ileum.", find("Befund: Aphthen im Ileum.\nProcedere: Kontrolle").quote)
        assertEquals("Ruhige Schleimhaut.", find("Befund und Beurteilung: Ruhige Schleimhaut.").quote)
    }

    @Test fun noQuoteWhenItIsNotClear() {
        for (t in listOf("", "Schleimhaut ruhig", "Beurteilung:", "Vorbefund: Aphthen", "Beurteilung der Voruntersuchung: Aphthen", "Beurteilung: ruhig\nHistologie: x\nBeurteilung: aktiv",
            "Koloskopie vom 03.02.2028\nBeurteilung: aktiv", "Voruntersuchung 2028\nBeurteilung: aktiv", "In der Beurteilung: ruhig")) assertNull(t, find(t).quote)
    }

    @Test fun longConclusionIsCutBetweenWords() {
        val q = find("Beurteilung: " + "Schleimhaut ".repeat(80)).quote!!
        assertTrue(q.length <= 302 && q.endsWith("Schleimhaut …"))
    }

    @Test fun oddTextsDoNotFail() {
        for (t in listOf("\n", "\n\n\n", ".", "SES-CD", "SES-CD\n", "SES-CD 4\n", "\nSES-CD 4", "Rutgeerts", "i2 Rutgeerts", "Wanddicke", "Wanddicke 6 mm", "MES", "Beurteilung", "SES-CD (", "SES-CD 4 (", "ẞßİ SES-CD 4", "SES-CD 4\r\n", "99.99.9999 SES-CD 4"))
            for (c in DocCategory.entries) find(t, c)
        val long = "Schleimhaut unauffällig, Wanddicke normal. SES-CD ".repeat(6000)
        val t0 = System.nanoTime(); find(long); find(long, ULTRASOUND)
        assertTrue("slow", System.nanoTime() - t0 < 20_000_000_000)
    }

    @Test fun datesInSentences() {
        fun n(t: String) = ExamText.dates(DocSearch.fold(t)).map { it.fits(day) }
        assertEquals(listOf(true), n("05.01.2030")); assertEquals(listOf(true), n("5. Januar 2030")); assertEquals(listOf(true), n("January 5, 2030")); assertEquals(listOf(true), n("2030-01-05")); assertEquals(listOf(true), n("01/2030"))
        assertEquals(listOf(false), n("März 2030")); assertEquals(listOf(false, true), n("06.01.2030 und 2030")); assertEquals(emptyList<Boolean>(), n("Score 4, 12 mm"))
    }
}
