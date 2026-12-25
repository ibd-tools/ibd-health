package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Referenztexte in allen gedruckten/OCR-Schreibweisen (rein synthetische Zahlen). */
class RefParseTest {
    private fun max(h: Double) = Ref("max", null, h)
    private fun min(l: Double) = Ref("min", l, null)
    private fun range(l: Double, h: Double) = Ref("range", l, h)

    @Test fun parseRefTable() {
        val cases = listOf(
            "bis 5" to max(5.0), "Bis 5" to max(5.0), "bis5" to max(5.0), "< 5" to max(5.0), "<5,0" to max(5.0),
            "<= 5" to max(5.0), "≤ 5" to max(5.0), "unter 5" to max(5.0), "Unter 5" to max(5.0),
            "> 8" to min(8.0), ">8" to min(8.0), ">=8" to min(8.0), "ab 8" to min(8.0), "≥ 8" to min(8.0), "über 8" to min(8.0),
            "5 - 10" to range(5.0, 10.0), "5-10" to range(5.0, 10.0), "5,0 – 10,0" to range(5.0, 10.0), "5,0 — 10,0" to range(5.0, 10.0),
            "0.5 bis 1.5" to range(0.5, 1.5), "0,5 bis 1,5" to range(0.5, 1.5), "(0,5 - 1,5)" to range(0.5, 1.5),
            "-1 - 5" to range(-1.0, 5.0),
            // OCR: O/0, l/1 within numbers, spaces in numbers
            "bis O.5" to max(0.5), "bis O,5" to max(0.5), "l0 - 2O" to range(10.0, 20.0), "bis l5" to max(15.0),
            "< 1O" to max(10.0), "5 , 0 - 10, 0" to range(5.0, 10.0), "bis 1 000" to max(1000.0), "> 1 000" to min(1000.0),
        )
        for ((s, exp) in cases) assertEquals(s, exp, ParamMatcher.parseRef(s))
    }

    @Test fun adalimumabGreaterThanEightIsLowBound() {
        for (s in listOf(">8", "> 8", "> 8,0", "über 8", "ab 8", "≥ 8")) {
            val r = ParamMatcher.parseRef(s)!!
            assertEquals(s, "min", r.kind); assertEquals(s, 8.0, r.lo); assertNull(s, r.hi)
        }
    }

    @Test fun nonNumericStaysText() {
        assertEquals(Ref("?", null, null, "negativ"), ParamMatcher.parseRef("negativ"))
        assertEquals(Ref("?", null, null, "<1:100"), ParamMatcher.parseRef("< 1:100"))
        assertNull(ParamMatcher.parseRef(""))
        assertNull(ParamMatcher.parseRef(null))
    }

    @Test fun normalizeRefTable() {
        val cases = listOf(
            "bis 5" to "bis 5", "unter 5" to "< 5", "<5,0" to "< 5.0", "über 8" to "> 8", ">8" to "> 8", "ab 8" to "ab 8", "≥ 8" to "≥ 8",
            "5-10" to "5 - 10", "5,0 – 10,0" to "5.0 - 10.0", "0.5 bis 1.5" to "0.5 - 1.5", "bis O.5" to "bis 0.5",
            "negativ" to "negativ",
        )
        for ((s, exp) in cases) assertEquals(s, exp, ParamMatcher.normalizeRef(s))
    }

    @Test fun fixRefHandlesWordsAndDashes() {
        assertEquals("< 5" to "", BefundParser.fixRef("unter 5"))
        assertEquals("> 8" to "mg/l", BefundParser.fixRef("über 8 mg/l"))
        assertEquals("5,0 - 10,0" to "mg/dl", BefundParser.fixRef("5,0 – 10,0 mg/dl"))
        assertEquals("0.5 - 1.5" to "", BefundParser.fixRef("0.5 bis 1.5"))
        assertEquals("> 8" to "", BefundParser.fixRef(">8"))
        assertEquals("bis 5" to "", BefundParser.fixRef("bis 5"))
    }

    @Test fun expectedFlagUsesSharedParser() {
        assertEquals("", BefundParser.expectedFlag("9", "> 8"))
        assertEquals("-", BefundParser.expectedFlag("7", ">8"))
        assertEquals("-", BefundParser.expectedFlag("7", "ab 8"))
        assertEquals("+", BefundParser.expectedFlag("6", "bis 5"))
        assertEquals("", BefundParser.expectedFlag("5", "unter 5"))
        assertEquals("+", BefundParser.expectedFlag("11", "5,0 – 10,0"))
        assertNull(BefundParser.expectedFlag("5", "negativ"))
    }
}
