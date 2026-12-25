package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ParamMatcherTest {
    private fun matcher(): ParamMatcher {
        val dir = listOf("src/main/assets", "app/src/main/assets").map(::File).first { it.isDirectory }
        return ParamMatcher.load(File(dir, "mapping.csv").readText(), File(dir, "loinc.csv").readText())
    }

    @Test fun knownRowsMatchTheirOwnMappingEntry() {
        val m = matcher()
        assertTrue(m.mapping.size > 100)
        // Every mapping entry matches with its own name, unit and reference (never NEU/HINWEIS)
        val bad = m.mapping.filter { e ->
            val r = m.match(e.labName, e.labUnit, e.labRef, "1").status
            r == MatchStatus.NEU || r == MatchStatus.HINWEIS
        }
        assertEquals(emptyList<MapEntry>(), bad)
    }

    @Test fun unknownIsNew() {
        val r = matcher().match("Phantasieparameter", "xyz/l", "1 - 2", "5")
        assertEquals(MatchStatus.NEU, r.status)
    }

    @Test fun textWithoutUnitIsNote() {
        assertEquals(MatchStatus.HINWEIS, matcher().match("Befundhinweis", "", "", "siehe Anmerkung").status)
    }

    @Test fun parseRefAndNorm() {
        assertEquals(Ref("range", 20.0, 250.0), ParamMatcher.parseRef("20 - 250"))
        assertEquals(Ref("max", null, 5.0), ParamMatcher.parseRef("bis 5"))
        assertEquals(Ref("min", 30.0, null), ParamMatcher.parseRef("> 30.0"))
        assertEquals("kreatininjaffe", ParamMatcher.normName("Kreatinin (Jaffé)").replace("(", ""))
        assertEquals("ug/l", ParamMatcher.normUnit("µg/l"))
    }

    @Test fun loincLookup() {
        val m = matcher()
        assertNotNull(m.loinc("CRP"))
        val csv = ParamMatcher.parseCsv("a,b\n1,\"x,y\"\n")
        assertEquals(listOf(listOf("a", "b"), listOf("1", "x,y")), csv)
    }

    /** Known name, range of another parameter: ask, with both as candidates (invented rows). */
    @Test fun knownNameWithForeignRangeIsAmbiguous() {
        val m = ParamMatcher.load(
            "lab_name,lab_unit,ziel,faktor,lab_ref\nKreatinin,mg/dl,Kreatinin,1,0.7-1.2\nBilirubin,mg/dl,Bilirubin,1,<1.1\n",
            "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\n",
        )
        val r = m.match("Kreatinin", "mg/dl", "< 1.1", "0.9")
        assertEquals(MatchStatus.MEHRDEUTIG, r.status)
        assertEquals(null, r.best)
        assertEquals(listOf("Kreatinin", "Bilirubin"), r.candidates.map { it.ziel })
        // a range no other parameter has: the name decides, with a hint
        assertEquals(MatchStatus.REFERENZ, m.match("Kreatinin", "mg/dl", "< 1.3", "0.9").status)
    }

    /** Unknown name, only unit + range fit: a suggestion, never an automatic assignment. */
    @Test fun unknownNameNeedsConfirmation() {
        val m = ParamMatcher.load(
            "lab_name,lab_unit,ziel,faktor,lab_ref\nBilirubin,mg/dl,Bilirubin,1,<1.1\n",
            "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\n",
        )
        val r = m.match("Unbekannt", "mg/dl", "< 1.1", "0.9")
        assertEquals(MatchStatus.UNSICHER, r.status)
        assertEquals(null, r.best)
        assertEquals(listOf("Bilirubin"), r.candidates.map { it.ziel })
    }

    /** The bundled table maps every name + unit to exactly one parameter and every parameter has a row in loinc.csv. */
    @Test fun bundledMappingIsConsistent() {
        val m = matcher()
        m.mapping.groupBy { ParamMatcher.normName(it.labName) to ParamMatcher.normUnit(it.labUnit) }
            .forEach { (k, v) -> assertEquals("$k", 1, v.map { it.ziel to it.faktor }.toSet().size) }
        for (z in m.zielNames) assertNotNull(z, m.info(z))
        for (d in listOf("Infliximab", "Adalimumab", "Vedolizumab", "Ustekinumab"))
            assertEquals("$d-Spiegel", m.match("$d-Spiegel", "µg/ml", "", "7.5").best?.ziel)
    }

    @Test fun specimenAndMethodMarkersAreIgnoredOnlyIfTheFullNameIsUnknown() {
        assertEquals("Kalium", ParamMatcher.plainName("Kalium (P)"))
        assertEquals("Calprotectin", ParamMatcher.plainName("Calprotectin ( EIA )"))
        assertEquals("Leukozyten", ParamMatcher.plainName("B-Leukozyten"))
        assertEquals("Kreatinin (U)", ParamMatcher.plainName("Kreatinin (U)"))
        assertEquals("B-Zellen".removePrefix("B-"), ParamMatcher.plainName("B-Zellen"))
        val m = ParamMatcher.load("lab_name,lab_unit,ziel,faktor,lab_ref\nKalium,mmol/l,Kalium,1,\nKalium (B),mmol/l,Kalium im Blut,1,\n", "parameter,loinc,ucum,faktor,export\n")
        assertEquals("Kalium", m.match("Kalium (P)", "mmol/l", "", "4").best?.ziel)
        assertEquals("Kalium im Blut", m.match("Kalium (B)", "mmol/l", "", "4").best?.ziel)
        assertEquals(MatchStatus.NEU, m.match("Kalium (U)", "mmol/l", "", "4").status)
    }
}
