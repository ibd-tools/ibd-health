package io.github.ibd_tools.ibdhealth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.tan

class PaddleOcrTest {

    @Test
    fun bundledPaddleLatinAssetsAndDictionaryMatchModelDimensions() {
        val dir = listOf("src/main/assets/paddle", "app/src/main/assets/paddle").map(::File).first { it.isDirectory }
        val det = File(dir, "ch_PP-OCRv5_det_mobile.onnx")
        val latinRec = File(dir, "latin_PP-OCRv5_rec_mobile.onnx")
        val latinDict = File(dir, "latin_dict.txt")
        assertTrue("Missing det model", det.exists() && det.length() > 1_000_000L)
        assertTrue("Missing latin rec model", latinRec.exists() && latinRec.length() > 1_000_000L)
        assertTrue("Missing latin dict file", latinDict.exists())
        val latinLines = latinDict.readLines(Charsets.UTF_8)
        assertEquals("Expected 502 raw latin dictionary lines (504 classes with blank + space)", 502, latinLines.size)
        assertTrue("German umlaut ä missing in latin", "ä" in latinLines)
        assertTrue("German ß missing in latin", "ß" in latinLines)
        assertTrue("Micro sign µ missing in latin", "µ" in latinLines)
    }

    @Test
    fun extractBoxesFindsTwoComponentsFiltersNoiseAndScalesToOriginal() {
        val mapW = 100
        val mapH = 80
        val prob = FloatArray(mapW * mapH)
        fun fill(x1: Int, y1: Int, x2: Int, y2: Int, v: Float) {
            for (y in y1..y2) for (x in x1..x2) prob[y * mapW + x] = v
        }
        fill(10, 10, 35, 18, 0.9f)   // valid box 1
        fill(50, 40, 80, 48, 0.85f)  // valid box 2
        fill(5, 60, 20, 66, 0.35f)   // below boxThresh (0.5) -> ignored
        fill(90, 5, 91, 6, 0.95f)    // too small (< 3 px) -> ignored

        val boxes = PaddleOcrPostProcess.extractBoxes(prob, mapW, mapH, origW = 1000, origH = 800)
        assertEquals(2, boxes.size)
        assertTrue(boxes[0].top < boxes[1].top)
        assertTrue(boxes[0].left < 100f && boxes[0].right > 360f)
        assertTrue(boxes[1].left < 500f && boxes[1].right > 810f)
        // Horizontal components keep 0 deg angle
        assertEquals(0f, boxes[0].angleDeg, 0.01f)
    }

    @Test
    fun extractBoxesDetectsTiltAngleForSlantedTextLine() {
        val mapW = 140
        val mapH = 80
        val prob = FloatArray(mapW * mapH)
        val slope = tan(Math.toRadians(6.0))
        for (x in 15..120) {
            val cy = 35.0 + (x - 67.0) * slope
            for (dy in -2..2) {
                val y = (cy + dy).toInt()
                if (y in 0 until mapH) prob[y * mapW + x] = 0.92f
            }
        }
        val boxes = PaddleOcrPostProcess.extractBoxes(prob, mapW, mapH, origW = 1400, origH = 800)
        assertEquals(1, boxes.size)
        assertTrue("Expected angle around +6 deg, got ${boxes[0].angleDeg}", boxes[0].angleDeg in 4.0f..8.0f)
    }

    @Test
    fun decodeCtcSkipsBlanksCollapsesDuplicatesAndDecodesUmlauts() {
        val dict = listOf("blank", "µ", "g", "/", "l", "ä", " ")
        val numClasses = dict.size
        val seq = intArrayOf(0, 1, 1, 0, 2, 3, 4, 0, 6, 5)
        val probs = FloatArray(seq.size * numClasses)
        seq.forEachIndexed { t, cls ->
            probs[t * numClasses + cls] = 0.9f
        }
        val (text, conf) = PaddleOcrPostProcess.decodeCtc(probs, seq.size, numClasses, dict)
        assertEquals("µg/l ä", text)
        assertEquals(0.9f, conf, 1e-4f)
    }

    @Test
    fun boxToWordsSplitsWhitespaceProportionally() {
        val box = DetBox(left = 100f, top = 200f, right = 500f, bottom = 230f, score = 0.92f)
        val words = PaddleOcrPostProcess.boxToWords(box, "Kalium 4,2 mmol/l")
        assertEquals(listOf("Kalium", "4,2", "mmol/l"), words.map { it.text })
        assertTrue(words[0].left == 100f)
        assertTrue(words[0].right < words[1].left)
        assertTrue(words[1].right < words[2].left)
        assertEquals(500f, words[2].right, 0.01f)
    }

    @Test
    fun detSizeKeepsMultiplesOf32AndRaisesMaxSideTo1920() {
        val (w, h) = PaddleOcrPostProcess.detSize(2200, 3911)
        assertEquals(0, w % 32)
        assertEquals(0, h % 32)
        assertTrue(minOf(w, h) >= 736)
        assertTrue(maxOf(w, h) <= 1920)
        assertTrue("Tall phone scan should keep height >= 1888, got $h", h >= 1888)
    }
}
