package io.github.ibd_tools.ibdhealth

import io.github.ibd_tools.ibdhealth.PdfWordAssembler.GlyphBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure JVM tests for [PdfWordAssembler] (coordinate scaling, word/line grouping, usability check). */
class PdfTextExtractorTest {

    private fun glyphRow(
        text: String,
        startX: Float,
        top: Float,
        charWidth: Float = 6f,
        height: Float = 10f,
        advance: Float = charWidth,
    ): List<GlyphBox> = text.mapIndexed { i, ch ->
        val left = startX + i * advance
        GlyphBox(ch.toString(), left, top, left + charWidth, top + height)
    }

    @Test fun joinsAdjacentGlyphsAndScalesToTargetWidth() {
        val pageW = 595f
        val pageH = 842f
        val targetW = 2200
        val scale = targetW / pageW
        val glyphs = glyphRow("Natrium", startX = 50f, top = 100f, charWidth = 6f, height = 10f)

        val result = PdfWordAssembler.assemble(glyphs, pageW, pageH, targetW)

        assertEquals(1, result.words.size)
        val w = result.words.single()
        assertEquals("Natrium", w.text)
        assertEquals(50f * scale, w.left, 0.01f)
        assertEquals(100f * scale, w.top, 0.01f)
        assertEquals((50f + 7 * 6f) * scale, w.right, 0.01f)
        assertEquals(110f * scale, w.bottom, 0.01f)

        assertEquals(targetW, result.raw.width)
        assertEquals((pageH * scale).toInt(), result.raw.height)
        assertEquals(1, result.raw.words.size)
        assertEquals(1f, result.raw.words[0].confidence, 0f)
        assertEquals(0f, result.raw.words[0].angle, 0f)
        assertEquals(0, result.raw.words[0].line)
        assertEquals(1, result.raw.lines.size)
        assertEquals("Natrium", result.raw.lines[0].text)
        assertEquals(1f, result.raw.lines[0].confidence, 0f)
    }

    @Test fun splitsOnWhitespaceGlyphs() {
        val glyphs = glyphRow("139", 100f, 50f) +
            GlyphBox(" ", 118f, 50f, 120f, 60f) +
            glyphRow("mmol/l", 120f, 50f)

        val result = PdfWordAssembler.assemble(glyphs, 595f, 842f, 595)

        assertEquals(listOf("139", "mmol/l"), result.words.map { it.text })
        assertEquals(listOf(0, 0), result.raw.words.map { it.line })
        assertEquals(listOf("139 mmol/l"), result.raw.lines.map { it.text })
    }

    @Test fun splitsOnHorizontalGapAboveThresholdAndKeepsSmallerGap() {
        val smallGap = glyphRow("a", 10f, 50f, charWidth = 6f, height = 10f) +
            glyphRow("b", 19.0f, 50f, charWidth = 6f, height = 10f) // gap = 3.0 <= 0.35 * 10 = 3.5
        val bigGap = glyphRow("c", 50f, 50f, charWidth = 6f, height = 10f) +
            glyphRow("d", 60.0f, 50f, charWidth = 6f, height = 10f) // gap = 4.0 > 0.35 * 10 = 3.5

        val result = PdfWordAssembler.assemble(smallGap + bigGap, 595f, 842f, 595)

        assertEquals(listOf("ab", "c", "d"), result.words.map { it.text })
        assertEquals(1, result.raw.lines.size)
        assertEquals("ab c d", result.raw.lines[0].text)
    }

    @Test fun splitsOnLineChangeAndGroupsRawLines() {
        val line1 = glyphRow("Natrium", 50f, 100f, height = 10f) +
            glyphRow("139", 200f, 100f, height = 10f)
        val line2 = glyphRow("Kalium", 50f, 114f, height = 10f) + // |cy diff| = 14 > 0.5 * 10
            glyphRow("4.2", 200f, 114f, height = 10f)

        val result = PdfWordAssembler.assemble(line1 + line2, 595f, 842f, 595)

        assertEquals(listOf("Natrium", "139", "Kalium", "4.2"), result.words.map { it.text })
        assertEquals(listOf(0, 0, 1, 1), result.raw.words.map { it.line })
        assertEquals(listOf("Natrium 139", "Kalium 4.2"), result.raw.lines.map { it.text })
        assertEquals(50f, result.raw.lines[0].left, 0.01f)
        assertEquals(218f, result.raw.lines[0].right, 0.01f)
        assertEquals(100f, result.raw.lines[0].top, 0.01f)
        assertEquals(110f, result.raw.lines[0].bottom, 0.01f)
    }

    @Test fun handlesEmptyBlankNanAndBackwardsJump() {
        val empty = PdfWordAssembler.assemble(emptyList(), 595f, 842f, 2200)
        assertTrue(empty.words.isEmpty())
        assertTrue(empty.raw.words.isEmpty())
        assertTrue(empty.raw.lines.isEmpty())
        assertEquals(2200, empty.raw.width)
        assertTrue(empty.raw.height > 0)

        val messy = listOf(
            GlyphBox("", 0f, 0f, 1f, 10f),
            GlyphBox("A", 200f, 50f, 206f, 60f),
            GlyphBox("\u0000", 206f, 50f, 207f, 60f),
            GlyphBox("B", 207f, 50f, 213f, 60f),
            GlyphBox("X", Float.NaN, 50f, 220f, 60f),
            GlyphBox("C", 220f, 50f, 226f, 60f),
            // Backwards X jump on same Y line (50 < 220 - 0.5 * 10)
            GlyphBox("D", 50f, 50f, 56f, 60f),
            GlyphBox("   ", 56f, 50f, 62f, 60f),
            GlyphBox("E", 62f, 50f, 68f, 60f),
        )
        val result = PdfWordAssembler.assemble(messy, 595f, 842f, 595)
        assertEquals(listOf("A", "B", "C", "D", "E"), result.words.map { it.text })
    }

    @Test fun usabilityCheckRejectsTinyWatermarksAndAcceptsLabReport() {
        assertFalse(PdfWordAssembler.hasUsableTextLayer(emptyList()))

        val watermark = listOf("Scan", "by", "Scanner", "2026", "01").mapIndexed { i, t ->
            OcrWord(t, i * 40f, 10f, i * 40f + 30f, 20f)
        }
        assertFalse(PdfWordAssembler.hasUsableTextLayer(watermark))

        val noDigits = (1..20).map { i -> OcrWord("Word", i * 10f, 10f, i * 10f + 8f, 20f) }
        assertFalse(PdfWordAssembler.hasUsableTextLayer(noDigits))

        val tooFewLetters = ((1..4).map { "Param" } + (1..15).map { "123" }).mapIndexed { i, t ->
            OcrWord(t, i * 10f, 10f, i * 10f + 8f, 20f)
        }
        assertFalse(PdfWordAssembler.hasUsableTextLayer(tooFewLetters))

        val labReport = listOf(
            "Laborbefund", "Parameter", "Ergebnis", "Einheit", "Referenzbereich",
            "Natrium", "139", "mmol/l", "135", "-", "145",
            "Kalium", "4.2", "mmol/l", "3.5", "-", "5.0",
            "Kreatinin", "0.9", "mg/dl",
        ).mapIndexed { i, t ->
            OcrWord(t, (i % 5) * 80f, (i / 5) * 20f, (i % 5) * 80f + 60f, (i / 5) * 20f + 12f)
        }
        assertTrue(PdfWordAssembler.hasUsableTextLayer(labReport))
    }
}
