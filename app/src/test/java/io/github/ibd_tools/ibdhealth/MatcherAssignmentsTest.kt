package io.github.ibd_tools.ibdhealth

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MatcherAssignmentsTest {
    private val base = ParamMatcher.load(
        "lab_name,lab_unit,ziel,faktor,lab_ref\nCRP,mg/L,CRP,1,bis 5\nZink,µg/l,Zink,1,\nLDL-Cholesterin,mg/dl,LDL-Cholesterin,1,\n",
        "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\nCRP,1988-5,,mg/L,1,1,\nLDL-Cholesterin,,13457-7,mg/dL,1,0,\n")

    @Test fun fillsMissingCodeOnly() {
        val m = MatcherFactory.withAssignments(base, mapOf("Zink" to "2345-7", "CRP" to "2345-7"))
        val z = m.info("Zink")!!
        assertEquals("2345-7", z.loinc); assertTrue(z.export); assertEquals(1.0, z.faktor, 0.0)
        assertEquals("ug/L", z.ucum)
        assertEquals("1988-5", m.info("CRP")!!.loinc)   // the csv code stays
    }

    @Test fun suggestionAndInvalidNotUsed() {
        val m = MatcherFactory.withAssignments(base, mapOf("Zink" to "2345-8", "Unbekannt" to "2345-7"))
        assertSame(base, m)
        assertEquals("", base.info("LDL-Cholesterin")!!.loinc)
        assertFalse(base.info("LDL-Cholesterin")!!.export)
    }

    @Test fun existingEntryWithoutCodeGetsExport() {
        val m = MatcherFactory.withAssignments(base, mapOf("LDL Cholesterin" to "2345-7"))
        val i = m.info("LDL-Cholesterin")!!
        assertEquals("2345-7", i.loinc); assertTrue(i.export); assertEquals("mg/dL", i.ucum)
    }

    @Test fun confirmedAliasRequiresCompatibleUnitContext() {
        val alias = listOf(LoincAssignment("Zink", "2345-7", "µg/L", "d", listOf("Zn")))
        val aliasBase = ParamMatcher.load(
            "lab_name,lab_unit,ziel,faktor,lab_ref\nZn,µg/L,Zn,1,\n",
            "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\nZn,,,µg/L,1,1,\n",
        )
        val scoped = MatcherFactory.withAssignmentRecords(aliasBase, alias)
        assertEquals("2345-7", scoped.info("Zn")!!.loinc)

        val sameNameWithDifferentUnits = ParamMatcher.load(
            "lab_name,lab_unit,ziel,faktor,lab_ref\nAnalyte,mg/dL,Analyte,1,\nAnalyte,mmol/L,Analyte,1,\n",
            "parameter,loinc,loinc_vorschlag,ucum,faktor,export,geprueft\nAnalyte,,,mg/dL,1,1,\n",
        )
        val oneContextOnly = MatcherFactory.withAssignmentRecords(
            sameNameWithDifferentUnits, listOf(LoincAssignment("Analyte", "2345-7", "mg/dL", "d")),
        )
        assertEquals("", oneContextOnly.info("Analyte")!!.loinc)
    }

    @Test fun fhirUsesLoincSystem() {
        val m = MatcherFactory.withAssignments(base, mapOf("Zink" to "2345-7"))
        val entry = base.mapping.first { it.ziel == "Zink" }
        val o = FhirBuild.observation(BefundRow(1, "Zink", "80", "", "", ""), "2026-03-05", entry, m.info("Zink")!!, emptyList(), "")!!
        val c = o.getJSONObject("code").getJSONArray("coding").getJSONObject(0)
        assertEquals("http://loinc.org", c.getString("system")); assertEquals("2345-7", c.getString("code"))
    }
}
