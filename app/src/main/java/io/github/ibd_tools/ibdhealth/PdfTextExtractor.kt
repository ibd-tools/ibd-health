package io.github.ibd_tools.ibdhealth

import android.content.Context
import android.net.Uri
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import kotlin.math.abs

/**
 * Pure JVM logic for merging individual PDF glyph boxes into [OcrWord] and [RawPage] structures.
 * Coordinates are scaled from PDF points into the target pixel space (`targetWidthPx`).
 */
object PdfWordAssembler {
    data class GlyphBox(val text: String, val left: Float, val top: Float, val right: Float, val bottom: Float)
    data class PdfPageWords(val words: List<OcrWord>, val raw: RawPage)

    fun assemble(
        glyphs: List<GlyphBox>,
        pageWidthPt: Float,
        pageHeightPt: Float,
        targetWidthPx: Int = 2200,
    ): PdfPageWords {
        val widthPx = targetWidthPx.coerceAtLeast(1)
        val safeW = if (pageWidthPt.isFinite() && pageWidthPt > 0f) pageWidthPt else 1f
        val safeH = if (pageHeightPt.isFinite() && pageHeightPt > 0f) pageHeightPt else 1f
        val scale = widthPx.toFloat() / safeW.coerceAtLeast(1f)
        val heightPx = (safeH * scale).toInt().coerceAtLeast(1)

        val words = ArrayList<OcrWord>()
        val curText = StringBuilder()
        var wordLeft = 0f
        var wordTop = 0f
        var wordRight = 0f
        var wordBottom = 0f

        fun flushWord() {
            if (curText.isEmpty()) return
            words.add(
                OcrWord(
                    text = curText.toString(),
                    left = wordLeft * scale,
                    top = wordTop * scale,
                    right = wordRight * scale,
                    bottom = wordBottom * scale,
                ),
            )
            curText.setLength(0)
        }

        for (g in glyphs) {
            val raw = g.text
            if (raw.isEmpty()) continue
            val hasLeadingWs = raw.first().isWhitespace() || raw.first().isISOControl()
            val hasTrailingWs = raw.last().isWhitespace() || raw.last().isISOControl()
            val cleaned = raw.filterNot { it.isISOControl() }
            if (cleaned.isBlank()) {
                flushWord()
                continue
            }
            if (!g.left.isFinite() || !g.top.isFinite() || !g.right.isFinite() || !g.bottom.isFinite()) {
                flushWord()
                continue
            }

            if (hasLeadingWs) {
                flushWord()
            }

            val gLeft = minOf(g.left, g.right)
            val gRight = maxOf(g.left, g.right)
            val gTop = minOf(g.top, g.bottom)
            val gBottom = maxOf(g.top, g.bottom)
            val piece = cleaned.trim()

            if (curText.isNotEmpty()) {
                val prevH = (wordBottom - wordTop).coerceAtLeast(0f)
                val curH = (gBottom - gTop).coerceAtLeast(0f)
                val refH = maxOf(prevH, curH)
                val prevCy = (wordTop + wordBottom) / 2f
                val curCy = (gTop + gBottom) / 2f
                val gap = gLeft - wordRight
                val lineJump = abs(curCy - prevCy) > 0.5f * refH
                val backwardsX = gLeft < wordLeft - 0.5f * refH
                val wideGap = gap > 0.35f * refH
                if (lineJump || backwardsX || wideGap) {
                    flushWord()
                }
            }

            if (curText.isEmpty()) {
                wordLeft = gLeft
                wordTop = gTop
                wordRight = gRight
                wordBottom = gBottom
            } else {
                wordLeft = minOf(wordLeft, gLeft)
                wordTop = minOf(wordTop, gTop)
                wordRight = maxOf(wordRight, gRight)
                wordBottom = maxOf(wordBottom, gBottom)
            }
            curText.append(piece)

            if (hasTrailingWs) {
                flushWord()
            }
        }
        flushWord()

        val rawWords = ArrayList<RawWord>(words.size)
        val rawLines = ArrayList<RawLine>()
        if (words.isNotEmpty()) {
            var lineIdx = 0
            val lineWords = ArrayList<OcrWord>()
            var lineLeft = words[0].left
            var lineTop = words[0].top
            var lineRight = words[0].right
            var lineBottom = words[0].bottom

            fun flushLine() {
                if (lineWords.isEmpty()) return
                rawLines.add(
                    RawLine(
                        text = lineWords.joinToString(" ") { it.text },
                        left = lineLeft,
                        top = lineTop,
                        right = lineRight,
                        bottom = lineBottom,
                        confidence = 1f,
                    ),
                )
                lineWords.clear()
            }

            for ((i, w) in words.withIndex()) {
                if (i > 0) {
                    val prevLineCy = (lineTop + lineBottom) / 2f
                    val prevLineH = (lineBottom - lineTop).coerceAtLeast(0f)
                    val refH = maxOf(prevLineH, w.h.coerceAtLeast(0f))
                    if (abs(w.cy - prevLineCy) > 0.5f * refH) {
                        flushLine()
                        lineIdx++
                        lineLeft = w.left
                        lineTop = w.top
                        lineRight = w.right
                        lineBottom = w.bottom
                    } else {
                        lineLeft = minOf(lineLeft, w.left)
                        lineTop = minOf(lineTop, w.top)
                        lineRight = maxOf(lineRight, w.right)
                        lineBottom = maxOf(lineBottom, w.bottom)
                    }
                }
                lineWords.add(w)
                rawWords.add(
                    RawWord(
                        text = w.text,
                        left = w.left,
                        top = w.top,
                        right = w.right,
                        bottom = w.bottom,
                        confidence = 1f,
                        angle = 0f,
                        line = lineIdx,
                    ),
                )
            }
            flushLine()
        }

        return PdfPageWords(
            words = words,
            raw = RawPage(width = widthPx, height = heightPx, words = rawWords, lines = rawLines),
        )
    }

    /** True if a page contains enough text with letters and digits for direct extraction. */
    fun hasUsableTextLayer(words: List<OcrWord>): Boolean =
        words.size >= 15 &&
            words.count { w -> w.text.any { it.isLetter() } } >= 5 &&
            words.count { w -> w.text.any { it.isDigit() } } >= 2
}

/**
 * Offline extraction of the embedded PDF text layer via pdfbox-android (Apache-2.0).
 * Returns null or 0 for encrypted or broken PDFs, so that it falls back to OCR.
 */
object PdfTextExtractor {
    private var initialized = false

    private fun ensureInitialized(context: Context) {
        synchronized(this) {
            if (!initialized) {
                PDFBoxResourceLoader.init(context.applicationContext)
                initialized = true
            }
        }
    }

    fun openDocument(context: Context, uri: Uri): PDDocument? = try {
        ensureInitialized(context)
        context.contentResolver.openInputStream(uri)?.use { stream ->
            PDDocument.load(stream)
        }
    } catch (_: Exception) {
        null
    }

    fun extractPageCount(context: Context, uri: Uri): Int = try {
        openDocument(context, uri)?.use { it.numberOfPages } ?: 0
    } catch (_: Exception) {
        0
    }

    fun extractPage(
        context: Context,
        doc: PDDocument,
        pageIndexZeroBased: Int,
        targetWidthPx: Int = 2200,
    ): PdfWordAssembler.PdfPageWords {
        ensureInitialized(context)
        val page = doc.getPage(pageIndexZeroBased)
        val box = page.cropBox ?: page.mediaBox
        val rotation = ((page.rotation % 360) + 360) % 360
        val pageWidthPt = if (rotation == 90 || rotation == 270) box.height else box.width
        val pageHeightPt = if (rotation == 90 || rotation == 270) box.width else box.height

        val glyphs = ArrayList<PdfWordAssembler.GlyphBox>()
        val wsSentinel = PdfWordAssembler.GlyphBox(" ", 0f, 0f, 0f, 0f)
        val stripper = object : PDFTextStripper() {
            override fun writeString(text: String?, textPositions: MutableList<TextPosition>?) {
                if (textPositions == null) return
                for (tp in textPositions) {
                    val unicode = tp.unicode ?: continue
                    if (unicode.isEmpty()) continue
                    val x = tp.xDirAdj
                    val y = tp.yDirAdj
                    val w = tp.widthDirAdj
                    val h = tp.heightDir
                    if (!x.isFinite() || !y.isFinite() || !w.isFinite() || !h.isFinite()) continue
                    glyphs.add(
                        PdfWordAssembler.GlyphBox(
                            text = unicode,
                            left = x,
                            top = y - h,
                            right = x + w,
                            bottom = y,
                        ),
                    )
                }
            }

            override fun writeWordSeparator() {
                glyphs.add(wsSentinel)
            }

            override fun writeLineSeparator() {
                glyphs.add(wsSentinel)
            }
        }
        stripper.sortByPosition = true
        val pageNum = pageIndexZeroBased + 1
        stripper.startPage = pageNum
        stripper.endPage = pageNum
        stripper.getText(doc)
        return PdfWordAssembler.assemble(glyphs, pageWidthPt, pageHeightPt, targetWidthPx)
    }

    fun extractAllPages(
        context: Context,
        uri: Uri,
        targetWidthPx: Int = 2200,
    ): List<PdfWordAssembler.PdfPageWords>? = try {
        openDocument(context, uri)?.use { doc ->
            (0 until doc.numberOfPages).map { pageIndex ->
                extractPage(context, doc, pageIndex, targetWidthPx)
            }
        }
    } catch (_: Exception) {
        null
    }
}
