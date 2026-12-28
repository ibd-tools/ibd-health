package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** All reports here are invented. */
class LayoutExportTest {
    private val table = ParamMatcher.parseCsv(File("src/main/assets/mapping.csv").readText()).drop(1)
    private val vocabulary = LayoutExport.Vocabulary(table.map { it[0] }, table.mapNotNull { it.getOrNull(1) })
    /** „ | “ separates columns, further words follow closely. */
    private fun page(vararg rows: String): RawPage {
        val words = rows.flatMapIndexed { y, r -> r.split(" | ").flatMapIndexed { c, cell ->
            var x = 40f + c * 220
            cell.split(' ').filter { it.isNotEmpty() }.map { t -> val w = t.length * 7f; RawWord(t, x, 100f + y * 30, x + w, 114f + y * 30, 1f, 0f, y).also { x += w + 5 } }
        } }
        return RawPage(1000, 1400, words, emptyList())
    }
    private fun texts(p: RawPage, released: Set<String> = emptySet()) = LayoutExport.lines(listOf(p), vocabulary, released).map { l -> l.text.split('|').joinToString("|") { it.substringAfter(':') } }

    private val report = page(
        "Laborpraxis Musterstadt | Beispielweg 12 | 54321 Musterstadt", "Patient: | Erika Beispielfrau | geb. 01.02.1983 | W", "Auftragsnummer: 4711008 | Dr. med. Quick | Eingang 03.04.2030 08:15",
        "Untersuchung | Ergebnis | Einheit | Referenzbereich", "Kleines Blutbild",
        "Leukozyten | 13,7 + | G/l | 4,0 - 10,0", "CRP | <0,6 | mg/l | < 5,0", "Vitamin D | 21 L | ng/ml | > 30", "Zonulin | 88 | ng/ml | 0 - 55", "HBs-Antigen | negativ", "Ferritin | 9,1* | µg/l | Frauen 15 - 150",
        "Bei Frau Beispielfrau besteht der Verdacht auf Eisen Mangel, bitte Kontrolle von Ferritin in 6 Wochen mit Hepatitis Serologie", "Validiert von Wolf Musterarzt",
    )

    @Test fun nothingPersonalAndNoValueGetsThrough() {
        val all = texts(report).joinToString("\n"); assertFalse(all, all.any { it.isDigit() })
        for (w in "Musterstadt Laborpraxis Beispielweg Erika Beispielfrau Quick med Frau Frauen Verdacht Mangel Kontrolle Wochen Wolf Musterarzt negativ Zonulin Bei W L + *".split(' '))
            assertFalse("$w in $all", w in all.split(Regex("[\\s|]+")))
        // The remark names tests, but it is about the person
        assertFalse(texts(report).any { "Eisen" in it || "Hepatitis" in it })
    }

    @Test fun theLayoutStays() {
        val t = texts(report)
        for (x in listOf("Untersuchung|Ergebnis|Einheit|Referenzbereich", "Leukozyten|#,#|G/l|#,# - #,#", "CRP|#,#|mg/l|< #,#", "Vitamin D|#|ng/ml|> #", "Xxxx|#|ng/ml|# - #", "Xxxx|WERT", "Ferritin|#,#|µg/l|Xxxx # - #")) assertTrue("$x in $t", x in t)
        assertEquals(13, t.size)   // every printed line
    }

    @Test fun onlyPossibleParametersAreOfferedAndReleased() {
        val offered = LayoutExport.lines(listOf(report), vocabulary).flatMap { it.hidden }
        assertTrue("Zonulin" in offered); assertFalse(offered.any { it in listOf("Erika", "Beispielfrau", "Musterstadt", "Musterarzt", "Wolf", "Frauen", "negativ", "Verdacht") })
        assertTrue("Zonulin|#|ng/ml|# - #" in texts(report, setOf("zonulin")))
        // Releasing a word never opens a line about people
        assertFalse(texts(report, setOf("erika", "beispielfrau")).any { "Erika" in it || "Beispielfrau" in it })
    }

    @Test fun namesThatTellTooMuchAreHiddenUntilReleased() {
        val p = page("Infliximab-Spiegel | 5 | µg/ml", "Adalimumab | 5 | µg/ml", "Anti-HCV | negativ", "HIV-Ak/Ag | negativ", "TPMT-Gen | normal", "HBsAg | negativ", "HbA1c | 5 | %", "Hepatitis | negativ")
        val t = texts(p).toString().lowercase()
        for (w in listOf("mab", "hcv", "hiv", "tpmt", "hbsag", "hepatitis")) assertFalse("$w in $t", w in t)
        assertTrue("HBsAg" in LayoutExport.lines(listOf(p), vocabulary).flatMap { it.hidden }); assertTrue("Adalimumab|#|µg/ml" in texts(p, setOf("adalimumab")))
    }

    @Test fun misreadUnitsAreNamedButNotShown() {
        val t = texts(page("Untersuchung | Ergebnis | Einheit | Referenz", "GOT | 31 | UII | bis 50", "GPT | 32 | U/1 | <=50", "CRP | 5 | mg/i | unter 5", "LDL-Cholesterin | 5 | mgdl | < 100", "Lipase | 5 | Wolf | 13-60", "Ferritin | 5 | µg/l | 1 - 2"))
        for (x in listOf("GOT|#|~U/l|bis #", "GPT|#|~U/l|<=#", "CRP|#|~mg/l|unter #", "LDL-Cholesterin|#|~mg/dl|< #", "Lipase|#|Xxxx|#-#", "Ferritin|#|µg/l|# - #")) assertTrue("$x in $t", x in t)
    }

    @Test fun markingsNextToTheResultStayHidden() {
        for (head in listOf("Untersuchung | Ergebnis | Referenz | Einheit", "Leukozyten | 5 | 4 - 10 | G/l")) for (flag in listOf("-", "<", ">", "↓")) {
            val t = texts(page(head, "Ferritin | $flag 9 | 15 - 150 | µg/l", "CRP | 9 $flag | 0 - 5 | mg/l")).drop(1)
            assertEquals("$flag: $t", listOf("#|# - #|µg/l", "#|# - #|mg/l"), t.map { it.substringAfter('|') })
        }
        // In a column of their own
        for (head in listOf("Untersuchung | Ergebnis |  | Referenz | Einheit", "Leukozyten | 5 |  | 4 - 10 | G/l")) for (flag in listOf("-", "<", ">"))
            assertEquals("CRP|#|# - #|mg/l", texts(page(head, "CRP | 9 | $flag | 0 - 5 | mg/l")).last())
    }

    @Test fun awkwardWords() {
        val t = texts(page("CRP | 5,3mg/l | 0-5", "ANA | 1:320 | Titer | <1:80", "HLA-DRB1*01:03 | positiv", "GOT/AST | 31 | U/l", "Calprotectin | 1.250 | mg/kg | 12345678", "Max.Muster@example.org | 5 | mg/l"))
        assertFalse(t.toString(), t.any { l -> l.any { it.isDigit() } }); assertTrue(t.toString(), "GOT/AST|#|U/l" in t)
        assertFalse(t.toString(), t.any { "Muster" in it || "DRB" in it || "example" in it || "positiv" in it })
    }

    private val head = "Untersuchung | Ergebnis | Einheit | Referenzbereich"

    @Test fun nothingIsLeftOfANameThatTellsTooMuch() {
        val rows = listOf("PSA | 1,2 | ng/ml", "Prostataspezifisches Antigen | 1,2 | ng/ml", "HIV 1/2-Antikörper + Antigen | negativ", "Hepatitis C-Ak | negativ", "Hepatitis-B Oberflächen Antigen | negativ", "Hepatitis B IgG | 5 | IU/l",
            "Adalimumab Spiegel | 8,4 | µg/ml", "Infliximab-Ak (ADA) | 12 | U/ml", "QuantiFERON-TB Gold Test (TBC) | negativ", "CMV IgG | 5 | U/ml", "Epstein-Barr-Virus IgM | 5 | U/ml", "HFE Gen C282Y | normal", "Masern IgG | 5 | U/ml", "Testosteron frei | 5 | pg/ml")
        val t = texts(page(head, "CRP | 5 | mg/l | < 5", *rows.toTypedArray(), "Ferritin | 5 | µg/l | 1 - 2"))
        for (w in "PSA Antigen Antikörper C-Ak Oberflächen IgG IgM Spiegel ADA Gold TBC Virus Gen frei".split(' ')) assertFalse("$w in $t", t.any { l -> w.lowercase() in l.lowercase().split(Regex("[\\s|]+")) })
        // Released, the whole name is back
        val p = page(head, "Hepatitis IgG | 5 | U/ml", "PSA | 5 | ng/ml"); assertTrue("PSA" in LayoutExport.lines(listOf(p), vocabulary).flatMap { it.hidden })
        assertEquals(listOf("Hepatitis IgG|#|U/ml", "PSA|#|ng/ml"), texts(p, setOf("hepatitis", "psa")).drop(1))
    }

    /** Everything that is sent, with positions. */
    private fun sent(vararg rows: String) = LayoutExport.lines(listOf(page(*rows)), vocabulary).map { it.text }
    @Test fun markedAndNormalValuesLookTheSame() {
        for (h in listOf(head, "Leukozyten | 5 | G/l | 4 - 10")) {
            fun sent(v: String) = sent(h, "Kalium | $v | mmol/l | 3,5 - 5,1", "Ferritin | 5 | µg/l | 1 - 2")
            for (v in listOf("5,8H", "5,8h", "5,8L", "5,8+", "5,8*", "5,8!", "5,8HH", "5,8(H)", "5,8↑", "5,8 H", "5,8 h", "5,8 l", "5,8 HH", "5,8 LL", "5,8 (H)", "5,8 HI", "5,8 ++", "5,8 ↑↑", "5,8 ▲", "5,8 !!", "5,8 erhöht", "5,8 high", "5,8 Krit.", "5,8 seltsam", "5,8 Alarm", ">5,8", "< 5,8", "H 5,8", "↑ 5,8", "H5,8", "erhöht 5,8"))
                assertEquals(v, sent("4,2"), sent(v))
        }
        // Without a unit, and with a date in the row
        assertEquals(sent(head, "INR | 1,1", "CRP | 5 | mg/l"), sent(head, "INR | 1,1H", "CRP | 5 | mg/l"))
        assertEquals(sent(head, "CRP | 5 | mg/l", "03.04.2030 | 5 | mg/l"), sent(head, "CRP | 5 | mg/l", "03.04.2030 | 5 H | mg/l"))
        assertEquals(sent(head, "CRP | 5 | mg/l", "Ferritin | 9 | µg/l"), sent(head, "CRP | 5 | mg/l", "erhöht", "Ferritin | 9 | µg/l"))
    }

    @Test fun resultsInWordsLookTheSame() {
        fun sent(v: String) = sent(head, "Ferritin | 5 | µg/l | 1 - 2", "ANCA | $v |  | negativ")
        for (v in listOf("positiv", "nicht nachweisbar", "nachweisbar", "schwach positiv", "+", "++", "(+)", "1+", "-", "grenzwertig", "positiv H", "positiv auffällig")) assertEquals(v, sent("negativ"), sent(v))
    }

    @Test fun surnamesThatAreAlsoKnownWordsStayHidden() {
        val names = listOf("Max Eisen", "Eisen, Max", "Eisen", "Patient-ID 98765 Anna Gold", "Patient-ID 98765 Anna Eisen", "Patientenname Eisen", "Eisen Max 98765", "Eisen 98765", "DOB: Eisen", "Ward 5 Eisen", "Eisen Max 98765 Stuhl")
        val table = arrayOf(head, "CRP | 2,1 | mg/l | < 5,0", "Kalium | 4,2 | mmol/l | 3 - 5")
        for (n in names) {
            for (p in listOf(page(n, *table), page(*table, n))) assertFalse("$n: ${texts(p)}", texts(p).any { "Eisen" in it || "Gold" in it })
        }
        for (n in listOf("Max Eisen", "Eisen Max 98765")) texts(page(table[0], table[1], n, table[2])).let { t -> assertFalse("$n: $t", t.any { "Eisen" in it }) }
        // Whoever signed a value
        assertFalse(texts(page(*table, "Ferritin | 5 | µg/l | 1 - 2 Eisen")).any { "Eisen" in it })
        // The parameter itself stays
        assertTrue("Eisen|#|µg/dl|# - #" in texts(page(*table, "Eisen | 90 | µg/dl | 60 - 150")))
    }

    @Test fun partsFitIntoTheForm() {
        val l = List(400) { LayoutExport.Line(it / 200, it % 200, "5:Leukozyten|45:#,#|60:G/l|72:#,# - #,#", emptyList()) }; val p = LayoutExport.parts(listOf("Seite 1: A", "Seite 2: B"), l)
        assertTrue(p.size > 1); assertTrue(p.all { it.length <= LayoutExport.PART }); assertEquals(400, p.sumOf { it.lines().count { x -> "Leukozyten" in x } })
        assertTrue(p.all { x -> x.lines().filter { "Leukozyten" in it }.all { it.startsWith("¶") } })
        assertEquals(1, LayoutExport.parts(listOf("A"), l.take(3)).size)
    }
}
