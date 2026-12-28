package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Search and proposals for stored reports, with invented texts. */
class DocSearchTest {
    private val today = LocalDate.of(2031, 6, 1)
    private fun d(s: String) = LocalDate.parse(s)
    private fun dates(t: String) = DocSuggest.find(t, today).dates

    @Test fun searchIgnoresCaseAndAccentsAndNeedsAllWords() {
        val t = DocSearch.fold("Koloskopie: Schleimhaut unauffällig,\nkein Hinweis auf Entzündung")
        assertTrue(DocSearch.matches(t, DocSearch.words("ENTZUNDUNG kolo")))
        assertTrue(DocSearch.matches(t, DocSearch.words("Unauffällig")))
        assertFalse(DocSearch.matches(t, DocSearch.words("kolo stenose")))
        assertEquals("Größe Ä İx".length, DocSearch.fold("Größe Ä İx").length)
    }

    @Test fun snippetShowsTheSurroundingsOfTheMatch() {
        val t = "Anfang " + "wort ".repeat(40) + "Befund der\nSchleimhaut " + "ende ".repeat(40)
        val s = DocSearch.snippet(t, DocSearch.words("schleimhaut"))!!
        assertTrue(s, s.startsWith("… ") && s.endsWith(" …") && "Befund der Schleimhaut ende" in s)
        assertEquals("Kurz", DocSearch.snippet("Kurz", listOf("kurz")))
        assertNull(DocSearch.snippet("Kurz", listOf("lang")))
    }

    @Test fun examinationDateComesFirstAndBirthDateNever() {
        val t = "Praxis Muster, Druckdatum: 20.03.2030\nPatient: Muster, geb. 01.02.1980\nUntersuchung vom 12.03.2030\nVorbefund 05.01.2029, * 01.02.1980 (01.02.1980)"
        assertEquals(listOf(d("2030-03-12"), d("2029-01-05"), d("2030-03-20")), dates(t))
    }

    @Test fun readsUsualSpellingsAndSkipsImpossibleDates() {
        assertEquals(listOf(d("2030-03-12")), dates("Datum: 12. März 2030"))
        assertEquals(listOf(d("2030-03-12")), dates("Examination date: March 12, 2030"))
        assertEquals(listOf(d("2030-03-12")), dates("12 March 2030"))
        assertEquals(listOf(d("2030-03-12")), dates("am 12.03.30"))
        assertEquals(listOf(d("2030-03-12")), dates("2030-03-12"))
        assertEquals(emptyList<LocalDate>(), dates("31.02.2030, 12.03.2040, 01.01.1900, Tel. 0123.45.678901, 12 Tage 2030"))
    }

    @Test fun categoryComesFromTheHeadingOrStaysOpen() {
        fun c(t: String) = DocSuggest.find(t, today).category
        assertEquals(DocCategory.ENDOSCOPY, c("Koloskopiebericht\n" + "Text\n".repeat(20) + "Histologie folgt\nMRT empfohlen"))
        assertEquals(DocCategory.HISTOLOGY, c("Institut für Pathologie\nHistologischer Befund\nMaterial aus der Koloskopie"))
        assertEquals(DocCategory.MRI, c("MRT des Dünndarms"))
        assertEquals(DocCategory.ULTRASOUND, c("Sonografie des Darms"))
        assertNull(c("Koloskopie und Sonografie geplant"))
        assertNull(c("Rechnung"))
    }

    @Test fun linesFollowThePrintAndJoinDividedWords() {
        fun w(t: String, l: Float, y: Float) = OcrWord(t, l, y - 10, l + 50, y + 10)
        assertEquals("Datum: 12.03.2030\nEntzündung klein", DocSuggest.lines(listOf(w("klein", 60f, 151f), w("12.03.2030", 200f, 102f), w("Datum:", 0f, 100f), w("Entzün-", 0f, 125f), w("dung", 0f, 150f))))
    }

    @Test fun textIsKeptUntilTheReportIsDeletedForGood() {
        val e = DocEntry("a", d("2030-03-12"), DocCategory.MRI, "", "", emptyList(), 1)
        for (t in listOf(null, "", "Befund\n„x“")) assertEquals(t, DocEntry.fromJson(DocEntry.toJson(e.copy(text = t))).text)
        assertNull(e.copy(text = "Befund").emptied().text)
    }

    @Test fun searchFindsSharpSAndDividedWords() {
        fun hit(text: String, query: String) = DocSearch.matches(DocSearch.index(text), DocSearch.words(query))
        assertTrue(hit("großflächige Maßnahme", "grossflachig MASSNAHME")); assertTrue(hit("grossflächig", "groß"))
        for (h in listOf("-", "\u00AD", "\u2010", "\u2011")) assertTrue(hit("Entzün$h\ndung", "Entzündung"))
        assertTrue(hit("Ent\u00ADzündung", "Entzündung")); assertTrue(hit("Crohn-\nPatient 2-3", "crohn- patient 2-3"))
        assertFalse(hit("Masse", "Maße nicht"))
        val t = "ß".repeat(60) + " Anfang " + "wort ".repeat(20) + "die Entzün\u00AD\ndung ende"
        assertTrue(DocSearch.snippet(t, DocSearch.words("entzundung"))!!.endsWith("wort die Entzündung ende"))
    }

    @Test fun searchFindsCategoryAndYear() {
        val head = DocSearch.index("Endoskopie 04.03.2024 2024"); val text = DocSearch.index("Ileum unauffällig")
        assertTrue(DocSearch.matches(text, DocSearch.words("endoskopie 2024 ileum"), head))
        assertFalse(DocSearch.matches(text, DocSearch.words("endoskopie 2023"), head))
    }

    @Test fun linesJoinWordsAtTypographicHyphens() {
        fun w(t: String, y: Float) = OcrWord(t, 0f, y - 10, 50f, y + 10)
        for (h in listOf("-", "\u00AD", "\u2010")) assertEquals("Entzündung", DocSuggest.lines(listOf(w("Entzün$h", 100f), w("dung", 125f))))
    }

    @Test fun birthDatesAreFoundInOtherSpellings() {
        assertEquals(listOf(d("2030-01-19")), dates("19th January 2030\nRe: Sample, Kim  D.O.B.: 03.12.1982"))
        assertEquals(listOf(d("2030-01-25")), dates("Patient: Muster, Kim\nGeburtsdatum:\n03.11.1978\nEntlassung am 25.01.2030"))
        assertEquals(listOf(d("2030-01-25")), dates("geb.\n03.11.1978\n25.01.2030"))
    }

    @Test fun earlierReportsComeAfterTheOwnDate() {
        assertEquals(listOf(d("2030-02-10"), d("2029-06-14")), dates("Vorbefund vom 14.06.2029\nMusterstadt, 10.02.2030"))
        assertEquals(listOf(d("2030-02-10"), d("2029-06-14")), dates("Compared with MRI performed 14 June 2029\n10 February 2030"))
    }

    @Test fun slashDatesOnlyWhenUnambiguous() {
        assertEquals(listOf(d("2030-02-22")), dates("Date: 22/02/2030")); assertEquals(listOf(d("2030-02-22")), dates("Date: 02/22/2030"))
        assertEquals(listOf(d("2030-04-04")), dates("Date: 04/04/2030"))
        assertEquals(emptyList<LocalDate>(), dates("Date: 03/04/2026, 22/22/2030, 30/02/2030, 1/22/02/2030"))
        assertEquals(emptyList<LocalDate>(), dates("Date: 03/04/2026\nPrinted 04/03/2026"))
        assertEquals(listOf(d("2030-03-01")), dates("March 1st, 2030"))
    }

    @Test fun lettersKeepTheirCategoryWhateverTheyMention() {
        fun c(t: String) = DocSuggest.find(t, today).category
        assertEquals(DocCategory.DOCTOR, c("Outpatient Clinic Letter\nColonoscopy in 2029\nRepeat colonoscopy planned\nMRI normal"))
        assertEquals(DocCategory.DOCTOR, c("Ambulanzbericht\nIleokoloskopie unauffällig\nKoloskopie geplant"))
        assertEquals(DocCategory.MRI, c("MR-Sellink")); assertEquals(DocCategory.MRI, c("MR Enterography (MRE)"))
        assertEquals(DocCategory.ULTRASOUND, c("IUS-Befund")); assertEquals(DocCategory.ULTRASOUND, c("Darmsono"))
        assertEquals(DocCategory.ENDOSCOPY, c("ÖGD-Befund"))
    }
}
