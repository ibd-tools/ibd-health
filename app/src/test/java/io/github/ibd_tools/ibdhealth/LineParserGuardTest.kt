package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Guards the page mapping in [ExperimentalRowAssociation] (index mismatch, KEIN_BEFUND guard). */
class LineParserGuardTest {
    private fun word(text: String, x: Float, y: Float) =
        OcrWord(text, x, y, x + 12f * text.length, y + 20f)

    private fun row(name: String, value: String, unit: String, lo: String, hi: String, y: Float) = listOf(
        word(name, 40f, y), word(value, 500f, y), word(unit, 650f, y),
        word(lo, 900f, y), word("-", 940f, y), word(hi, 960f, y),
    )

    private val oneRow = row("Hämoglobin", "12.5", "g/dL", "12", "16", 100f)
    private val twoRows = oneRow + row("Ferritin", "80", "ng/mL", "20", "200", 180f)

    private fun page(kind: PageKind) = BefundPage("01.01.2026", emptyList(), emptyList(), kind = kind)

    @Test fun oldLongerThanPagesDoesNotThrowAndKeepsExtraPages() {
        val old = listOf(page(PageKind.BEFUND), page(PageKind.KEIN_BEFUND))
        val primary = ExperimentalRowAssociation.withLinePrimary(old, listOf(twoRows), null)
        assertEquals(2, primary.size)
        assertEquals(old[1], primary[1])
        val line = ExperimentalRowAssociation.withLineParser(old, listOf(twoRows))
        assertEquals(2, line.size)
        assertEquals(old[1], line[1])
    }

    @Test fun keinBefundPageNeedsReliableStructureForPrimary() {
        val old = listOf(page(PageKind.KEIN_BEFUND))
        val weak = ExperimentalRowAssociation.withLinePrimary(old, listOf(oneRow), null).single()
        assertEquals(PageKind.KEIN_BEFUND, weak.kind)
        assertTrue(weak.rows.isEmpty())
        val strong = ExperimentalRowAssociation.withLinePrimary(old, listOf(twoRows), null).single()
        assertEquals(PageKind.BEFUND, strong.kind)
        assertEquals(2, strong.rows.size)
    }

    @Test fun forcedKeinBefundPageStillAcceptsSingleRow() {
        val old = listOf(page(PageKind.KEIN_BEFUND))
        val forced = ExperimentalRowAssociation.withLinePrimary(old, listOf(oneRow), null, force = setOf(0)).single()
        assertEquals(PageKind.BEFUND, forced.kind)
        assertEquals(1, forced.rows.size)
    }

    @Test fun befundPageKeepsSingleRowInPrimary() {
        val old = listOf(page(PageKind.BEFUND))
        val r = ExperimentalRowAssociation.withLinePrimary(old, listOf(oneRow), null).single()
        assertEquals(1, r.rows.size)
    }
}
