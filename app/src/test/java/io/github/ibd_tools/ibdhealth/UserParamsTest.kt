package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UserParamsTest {
    private class MemStore : PrefsStore {
        val m = HashMap<String, String>()
        override fun getString(key: String) = m[key]
        override fun putString(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    private fun p(name: String, loinc: String = "", ok: Boolean = false) = UserParam(name, "mg/L", "Sonstiges", loinc, ok, "< 5")

    @Test fun loincCheckDigit() {
        for (c in listOf("2345-7", "1988-5", "777-3", "38445-3", "4537-7")) assertTrue(c, loincValid(c))
        for (c in listOf("2345-8", "1988-4", "777-0", "2345", "abc-1", "", "2345-77", "-7")) assertFalse(c, loincValid(c))
    }

    @Test fun addRemoveAndDuplicates() {
        val core = UserParamCore(MemStore())
        assertNull(core.add(p("Vitamin K")))
        assertNotNull(core.add(p("vitamin-k")))              // same normName
        assertNotNull(core.add(p("CRP"), listOf("CRP")))     // collides with an existing target
        assertNotNull(core.add(p("X", "2345-8", true)))      // verified, but wrong check digit
        assertNull(core.add(p("Zink", "2345-7", true)))
        assertEquals(listOf("Vitamin K", "Zink"), core.all().map { it.name })
        assertTrue(core.all()[1].loincVerified)
        core.remove("VITAMIN K")
        assertEquals(listOf("Zink"), core.all().map { it.name })
    }

    @Test fun csvExport() {
        val s = toCsv(listOf(UserParam("A, B", "mg/L", "Kat", "2345-7", true, "1 - 2"), p("Q\"x")))
        val lines = s.trim().split("\n")
        assertEquals(
            "name,einheit,kategorie,loinc,loinc_geprueft,referenz,geprueft_am," +
                "source_laboratory,source_name,source_unit,source_reference",
            lines[0],
        )
        assertEquals("\"A, B\",mg/L,Kat,2345-7,1,1 - 2,,,\"A, B\",mg/L,1 - 2", lines[1])
        assertEquals("\"Q\"\"x\",mg/L,Sonstiges,,0,< 5,,,\"Q\"\"x\",mg/L,< 5", lines[2])
    }

    @Test fun suggestOnlyFromCsv() {
        val csv = "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\n" +
            "CRP,1988-5,,mg/L,1,1,NLM\nLDL-Cholesterin,,13457-7,mg/dL,1,1,\nFalsch,,1234-0,x,1,0,\n"
        assertEquals(listOf("1988-5"), suggestLoinc("CRP", "mg/L", csv))
        assertEquals(listOf("13457-7"), suggestLoinc("LDL Cholesterin", "", csv))
        assertEquals(emptyList<String>(), suggestLoinc("Unbekannt", "", csv))
        assertEquals(emptyList<String>(), suggestLoinc("Falsch", "", csv))   // an invalid check digit is never suggested
    }

    @Test fun matcherWithUserParams() {
        val base = ParamMatcher.load("lab_name,lab_unit,ziel,faktor,lab_ref\nCRP,mg/L,CRP,1,bis 5\n",
            "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\nCRP,1988-5,,mg/L,1,1,\n")
        val m = MatcherFactory.withUserParams(base, listOf(p("Zink", "2345-7", true), p("Selen", "1234-5", false)))
        assertEquals(MatchStatus.BEKANNT, m.match("Zink", "mg/L", "< 5", "3").status)
        assertTrue(m.info("Zink")!!.export); assertEquals("2345-7", m.info("Zink")!!.loinc)
        assertFalse(m.info("Selen")!!.export); assertEquals("", m.info("Selen")!!.loinc)
        assertEquals(1.0, m.info("Zink")!!.faktor, 0.0)
        assertEquals("1988-5", m.info("CRP")!!.loinc)
    }

    @Test fun confirmationDateRecorded() {
        val st = MemStore(); val core = UserParamCore(st)
        assertNull(core.add(p("A", "2345-7", true), today = "2030-01-02"))
        assertNull(core.add(p("B", "2345-7", false), today = "2030-01-02"))
        val m = core.all().associateBy { it.name }
        assertEquals("2030-01-02", m["A"]!!.geprueftAm)
        assertEquals("", m["B"]!!.geprueftAm)
        // old JSON without geprueftAm remains readable
        st.m[UserParamCore.KEY] = """[{"name":"Alt","unit":"u","category":"c","loinc":"","loincVerified":false,"referenz":""}]"""
        assertEquals("", UserParamCore(st).all().single().geprueftAm)
    }

    @Test fun sourceMappingsRoundTripAndMatchOnlyForTheirLaboratory() {
        val store = MemStore()
        val core = UserParamCore(store)
        val source = UserParamSource("Labor Nord", "25-OH Vitamin D", "ng/mL", "20 - 50")
        val custom = UserParam("Vitamin D", "ng/mL", "Vitamine", "", false, "", sources = listOf(source))

        assertNull(core.add(custom))
        assertEquals(listOf(source), UserParamCore(store).all().single().sources)

        val base = ParamMatcher.load(
            "lab_name,lab_unit,ziel,faktor,lab_ref\n",
            "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\n",
        )
        val matcher = MatcherFactory.withUserParams(base, core.all())
        assertEquals(MatchStatus.BEKANNT, matcher.match("25-OH Vitamin D", "ng/mL", "20 - 50", "32", "Labor Nord").status)
        assertEquals(MatchStatus.NEU, matcher.match("25-OH Vitamin D", "ng/mL", "20 - 50", "32", "Labor Süd").status)
        assertEquals(MatchStatus.REFERENZ, matcher.match("25-OH Vitamin D", "ng/mL", "25 - 60", "32", "Labor Nord").status)
        assertEquals(listOf("Vitamine"), matcher.info("Vitamin D")!!.categories)
        assertNotNull(core.add(custom.copy(name = "Anderes Ziel")))
    }

    @Test fun legacyParameterJsonLoadsWithoutSourceMappings() {
        val store = MemStore()
        store.m[UserParamCore.KEY] =
            """[{"name":"Alt","unit":"u","category":"c","loinc":"","loincVerified":false,"referenz":""}]"""
        assertEquals(emptyList<UserParamSource>(), UserParamCore(store).all().single().sources)
    }

    @Test fun entryForPrefersExactUnitBeforeLaborScopedFallback() {
        val entries = listOf(
            MapEntry("Legacy marker", "mg/dL", "Target", 1.0, "", null),
            MapEntry("New marker", "ng/mL", "Target", 1.0, "", null, "Labor Nord"),
        )
        val matcher = ParamMatcher(entries, emptyMap())

        assertEquals("Legacy marker", matcher.entryFor("Target", "Legacy marker", "mg/dL", "Labor Nord")?.labName)
        assertEquals("New marker", matcher.entryFor("Target", "New marker", "ng/mL", "Labor Nord")?.labName)
    }
}
