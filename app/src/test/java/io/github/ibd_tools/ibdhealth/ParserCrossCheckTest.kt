package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ParserCrossCheckTest {
    private fun row(name: String, wert: String, ref: String = "1 - 5", unit: String = "mg/l") =
        BefundRow(1, name, wert, "", ref, unit)

    private fun page(vararg r: BefundRow) = BefundPage("01.01.2026", r.toList(), emptyList())

    @Test
    fun agreeingRowsStayUnmarked() {
        val main = listOf(page(row("Testwert A", "2,5"), row("Testwert B", "10", "bis 20", "µg/l")))
        val check = listOf(page(row("Testwert A", "2.5"), row("Testwert B", "10.0", "< 20", "ug/l")))
        val out = ParserCrossCheck.annotate(main, check)
        assertTrue(out[0].rows.all { it.uneinig.isEmpty() })
    }

    @Test
    fun differingValueUnitOrReferenceIsMarked() {
        val main = listOf(page(row("Testwert A", "25"), row("Testwert B", "3", unit = "pg/l"), row("Testwert C", "4", ref = "1 - 9")))
        val check = listOf(page(row("Testwert A", "2.5"), row("Testwert B", "3", unit = "µg/l"), row("Testwert C", "4", ref = "1 - 5")))
        val out = ParserCrossCheck.annotate(main, check)[0].rows
        assertEquals("Gegenprobe (Anchor-Parser) las Wert „2.5“", out[0].uneinig)
        assertTrue(out[1].uneinig.contains("Einheit"))
        assertTrue(out[2].uneinig.contains("Referenz"))
        // Value and the rest stay unchanged: the cross-check never replaces anything
        assertEquals("25", out[0].wert)
    }

    @Test
    fun strayFlagInReferenceIsNoAlarm() {
        assertTrue(ParserCrossCheck.sameRef("10 - 20", "- 10 20"))
        assertTrue(ParserCrossCheck.sameRef("bis 20", "< 20"))
        assertTrue(!ParserCrossCheck.sameRef("10 - 20", "10 - 30"))
        assertTrue(!ParserCrossCheck.sameRef("< 20", "> 20"))
        assertTrue(!ParserCrossCheck.sameRef("", "- 10 20"))
    }

    @Test
    fun missingRowOrPageInCheckIsNoAlarm() {
        val main = listOf(page(row("Testwert A", "2")), page(row("Testwert B", "3")))
        val check = listOf(page(row("Anderer Wert", "9")))
        val out = ParserCrossCheck.annotate(main, check)
        assertTrue(out.flatMap { it.rows }.all { it.uneinig.isEmpty() })
    }

    @Test
    fun duplicateNamesAgreeIfAnyCandidateMatches() {
        val main = listOf(page(row("Testwert A", "2")))
        val check = listOf(page(row("Testwert A", "7"), row("Testwert A", "2")))
        assertTrue(ParserCrossCheck.annotate(main, check)[0].rows[0].uneinig.isEmpty())
    }
}
