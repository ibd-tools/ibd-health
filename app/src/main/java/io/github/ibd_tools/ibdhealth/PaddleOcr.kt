package io.github.ibd_tools.ibdhealth

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Axis-aligned text box from the PP-OCRv5 detector (incl. PCA tilt angle in degrees). */
data class DetBox(
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val score: Float,
    val angleDeg: Float = 0f,
)

/** Result of one page from PaddleOCR PP-OCRv5 ([RawPage], [OcrWord]). */
data class PaddlePageResult(
    val raw: RawPage,
    val words: List<OcrWord>,
)

/**
 * Pure JVM post-processing for PaddleOCR PP-OCRv5 (`ch_PP-OCRv5_det_mobile` + `latin_PP-OCRv5_rec_mobile`).
 * Needs no OpenCV at all and can be tested directly with JUnit.
 */
object PaddleOcrPostProcess {

    /**
     * Extracts text line boxes from the DBNet probability map (`[mapH * mapW]`).
     * By default without dilation, with a tight vertical unclip (`unclipY=1.0`) and score averaging
     * over real text pixels only (`probMap > thresh`), so that narrow table rows don't merge.
     */
    fun extractBoxes(
        probMap: FloatArray,
        mapW: Int,
        mapH: Int,
        origW: Int,
        origH: Int,
        thresh: Float = 0.3f,
        boxThresh: Float = 0.5f,
        unclipX: Float = 1.4f,
        unclipY: Float = 1.0f,
        useDilation: Boolean = false,
    ): List<DetBox> {
        val n = mapW * mapH
        if (mapW <= 0 || mapH <= 0 || probMap.size < n) return emptyList()

        val rawBin = BooleanArray(n) { probMap[it] > thresh }
        val bin = if (!useDilation) rawBin else BooleanArray(n).also { dst ->
            for (y in 0 until mapH) {
                val row = y * mapW
                for (x in 0 until mapW) {
                    var hit = rawBin[row + x]
                    if (!hit && x + 1 < mapW) hit = rawBin[row + x + 1]
                    if (!hit && y + 1 < mapH) hit = rawBin[row + mapW + x]
                    if (!hit && x + 1 < mapW && y + 1 < mapH) hit = rawBin[row + mapW + x + 1]
                    dst[row + x] = hit
                }
            }
        }

        val visited = BooleanArray(n)
        val queue = IntArray(n)
        val scaleX = origW.toFloat() / mapW.toFloat()
        val scaleY = origH.toFloat() / mapH.toFloat()
        val out = ArrayList<DetBox>()

        for (start in 0 until n) {
            if (!bin[start] || visited[start]) continue
            var head = 0
            var tail = 0
            queue[tail++] = start
            visited[start] = true

            var minX = mapW
            var maxX = 0
            var minY = mapH
            var maxY = 0
            var scoreSum = 0.0
            var rawCount = 0
            var sumX = 0.0
            var sumY = 0.0
            var sumXX = 0.0
            var sumYY = 0.0
            var sumXY = 0.0

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % mapW
                val y = idx / mapW
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (rawBin[idx]) {
                    scoreSum += probMap[idx]
                    rawCount++
                    val dx = x.toDouble()
                    val dy = y.toDouble()
                    sumX += dx
                    sumY += dy
                    sumXX += dx * dx
                    sumYY += dy * dy
                    sumXY += dx * dy
                }

                if (x > 0 && bin[idx - 1] && !visited[idx - 1]) { visited[idx - 1] = true; queue[tail++] = idx - 1 }
                if (x + 1 < mapW && bin[idx + 1] && !visited[idx + 1]) { visited[idx + 1] = true; queue[tail++] = idx + 1 }
                if (y > 0 && bin[idx - mapW] && !visited[idx - mapW]) { visited[idx - mapW] = true; queue[tail++] = idx - mapW }
                if (y + 1 < mapH && bin[idx + mapW] && !visited[idx + mapW]) { visited[idx + mapW] = true; queue[tail++] = idx + mapW }
            }

            val bw = (maxX - minX + 1).toFloat()
            val bh = (maxY - minY + 1).toFloat()
            if (min(bw, bh) < 3f || rawCount == 0) continue

            val score = (scoreSum / rawCount).toFloat()
            if (score < boxThresh) continue

            // Principal axis angle (PCA) over the real text pixels for slightly skewed phone photos
            var angleDeg = 0f
            if (bw > bh * 2.0f && rawCount >= 12) {
                val mx = sumX / rawCount
                val my = sumY / rawCount
                val varX = sumXX / rawCount - mx * mx
                val varY = sumYY / rawCount - my * my
                val covXY = sumXY / rawCount - mx * my
                val deg = (0.5 * atan2(2.0 * covXY, varX - varY) * 180.0 / PI).toFloat()
                if (abs(deg) in 1.0f..20.0f) {
                    angleDeg = deg
                }
            }

            // Separate horizontal/vertical DBNet unclip offset: d = A * ratio / P
            val perim = 2f * (bw + bh)
            val dx = (bw * bh * unclipX) / perim
            val dy = (bw * bh * unclipY) / perim
            val ul = (minX - dx).coerceIn(0f, mapW.toFloat())
            val ut = (minY - dy).coerceIn(0f, mapH.toFloat())
            val ur = (maxX + 1f + dx).coerceIn(0f, mapW.toFloat())
            val ub = (maxY + 1f + dy).coerceIn(0f, mapH.toFloat())
            if (min(ur - ul, ub - ut) < 4f) continue

            out += DetBox(
                left = (ul * scaleX).coerceIn(0f, origW.toFloat()),
                top = (ut * scaleY).coerceIn(0f, origH.toFloat()),
                right = (ur * scaleX).coerceIn(0f, origW.toFloat()),
                bottom = (ub * scaleY).coerceIn(0f, origH.toFloat()),
                score = score,
                angleDeg = angleDeg,
            )
        }

        return out.sortedWith(compareBy({ (it.top / 12f).toInt() }, { it.left }))
    }

    /**
     * CTC greedy decoder for PP-OCRv5 recognition outputs (`[timeSteps * numClasses]`).
     * `dict` must contain `"blank"` at index `0` and `" "` at the end (504 entries for `latin_PP-OCRv5_rec_mobile`).
     * The ONNX model already returns softmax probabilities in the range `[0, 1]`.
     */
    fun decodeCtc(
        probs: FloatArray,
        timeSteps: Int,
        numClasses: Int,
        dict: List<String>,
        offset: Int = 0,
    ): Pair<String, Float> {
        if (timeSteps <= 0 || numClasses <= 0 || dict.isEmpty()) return "" to 0f
        val sb = StringBuilder()
        var prevIdx = -1
        var confSum = 0.0
        var confCount = 0

        for (t in 0 until timeSteps) {
            val base = offset + t * numClasses
            if (base + numClasses > probs.size) break
            var bestIdx = 0
            var bestProb = probs[base]
            for (c in 1 until numClasses) {
                val p = probs[base + c]
                if (p > bestProb) {
                    bestProb = p
                    bestIdx = c
                }
            }
            if (bestIdx != 0 && bestIdx != prevIdx && bestIdx < dict.size) {
                sb.append(dict[bestIdx])
                confSum += bestProb
                confCount++
            }
            prevIdx = bestIdx
        }
        val text = sb.toString()
        val meanConf = if (confCount > 0) (confSum / confCount).toFloat() else 0f
        return text to meanConf
    }

    /** Splits a recognized line box proportionally at spaces into word boxes ([OcrWord]). */
    fun boxToWords(box: DetBox, text: String): List<OcrWord> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()
        val tokens = ArrayList<Triple<String, Int, Int>>()
        var pos = 0
        val len = trimmed.length
        while (pos < len) {
            while (pos < len && trimmed[pos].isWhitespace()) pos++
            if (pos >= len) break
            val start = pos
            while (pos < len && !trimmed[pos].isWhitespace()) pos++
            tokens += Triple(trimmed.substring(start, pos), start, pos)
        }
        val total = max(len, 1).toFloat()
        val width = max(box.right - box.left, 1f)
        return tokens.map { (part, s, e) ->
            OcrWord(
                text = part,
                left = box.left + width * (s / total),
                top = box.top,
                right = box.left + width * (e / total),
                bottom = box.bottom,
            )
        }
    }

    /** Builds [PaddlePageResult] with [RawPage] and [OcrWord] list for the `LineParser`. */
    fun buildPageResult(width: Int, height: Int, lineBoxes: List<Triple<DetBox, String, Float>>): PaddlePageResult {
        val words = ArrayList<OcrWord>()
        val rawWords = ArrayList<RawWord>()
        val rawLines = ArrayList<RawLine>()
        lineBoxes.forEachIndexed { lineIdx, (box, text, score) ->
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return@forEachIndexed
            val ws = boxToWords(box, trimmed)
            if (ws.isEmpty()) return@forEachIndexed
            rawLines += RawLine(trimmed, box.left, box.top, box.right, box.bottom, score)
            for (w in ws) {
                words += w
                rawWords += RawWord(w.text, w.left, w.top, w.right, w.bottom, score, box.angleDeg, lineIdx)
            }
        }
        return PaddlePageResult(
            raw = RawPage(width, height, rawWords, rawLines),
            words = words,
        )
    }

    /** Computes the detector target size (multiples of 32, short side >= 736, long side <= 1920). */
    fun detSize(origW: Int, origH: Int, minSide: Int = 736, maxSide: Int = 1920): Pair<Int, Int> {
        val w = origW.coerceAtLeast(1)
        val h = origH.coerceAtLeast(1)
        var ratio = 1f
        if (min(w, h) < minSide) {
            ratio = minSide.toFloat() / min(w, h).toFloat()
        }
        if (max(w, h) * ratio > maxSide) {
            ratio = maxSide.toFloat() / max(w, h).toFloat()
        }
        val rw = (((w * ratio) / 32f).roundToInt() * 32).coerceAtLeast(32)
        val rh = (((h * ratio) / 32f).roundToInt() * 32).coerceAtLeast(32)
        return rw to rh
    }
}

/**
 * Local offline OCR engine based on PaddleOCR PP-OCRv5 mobile latin (ONNX Runtime, no Internet/OpenCV).
 * Uses `ch_PP-OCRv5_det_mobile.onnx` (4.6 MB) + `latin_PP-OCRv5_rec_mobile.onnx` (7.6 MB, incl. äöüÄÖÜßµμ²³≤≥<>%).
 */
class PaddleOcrEngine(private val context: Context) : AutoCloseable {
    private var env: OrtEnvironment? = null
    private var detSession: OrtSession? = null
    private var recSession: OrtSession? = null
    private var dict: List<String> = emptyList()
    private val filterPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)

    private fun ensureInit() {
        if (detSession != null && recSession != null) return
        val detFile = ensureAssetFile(context, DET_ASSET, DET_FILE)
        val recFile = ensureAssetFile(context, REC_ASSET, REC_FILE)
        val rawLines = context.assets.open(DICT_ASSET).bufferedReader(Charsets.UTF_8).useLines { seq ->
            seq.toList()
        }
        dict = buildList(rawLines.size + 2) {
            add("blank")
            addAll(rawLines)
            add(" ")
        }

        val ortEnv = OrtEnvironment.getEnvironment()
        val opts = OrtSession.SessionOptions().apply { setIntraOpNumThreads(4) }
        val det = ortEnv.createSession(detFile.absolutePath, opts)
        val rec = try {
            ortEnv.createSession(recFile.absolutePath, opts)
        } catch (e: Exception) {
            runCatching { det.close() }
            runCatching { opts.close() }
            throw e
        }
        runCatching { opts.close() }
        env = ortEnv
        detSession = det
        recSession = rec
    }

    fun recognize(bitmap: Bitmap): PaddlePageResult {
        ensureInit()
        val ortEnv = checkNotNull(env)
        val det = checkNotNull(detSession)
        val rec = checkNotNull(recSession)

        val argb = if (bitmap.config == Bitmap.Config.ARGB_8888) bitmap
        else bitmap.copy(Bitmap.Config.ARGB_8888, false)
            ?: error(ParserText.of(ParserText.Msg.BITMAP_FAILED))
        try {
            val boxes = detect(ortEnv, det, argb)
            if (boxes.isEmpty()) return PaddlePageResult(RawPage(argb.width, argb.height, emptyList(), emptyList()), emptyList())
            val recognized = recognizeBoxes(ortEnv, rec, argb, boxes)
            return PaddleOcrPostProcess.buildPageResult(argb.width, argb.height, recognized)
        } finally {
            if (argb !== bitmap) argb.recycle()
        }
    }

    private fun detect(ortEnv: OrtEnvironment, det: OrtSession, bmp: Bitmap): List<DetBox> {
        val (dw, dh) = PaddleOcrPostProcess.detSize(bmp.width, bmp.height)
        val scaled = if (bmp.width == dw && bmp.height == dh) bmp else Bitmap.createScaledBitmap(bmp, dw, dh, true)
        val plane = dw * dh
        // Written straight into the buffer the model reads, row by row: a large page would otherwise be in memory three times
        val input = java.nio.ByteBuffer.allocateDirect(3 * plane * 4).order(java.nio.ByteOrder.nativeOrder()).asFloatBuffer()
        try {
            val row = IntArray(dw)
            for (y in 0 until dh) {
                scaled.getPixels(row, 0, dw, 0, y, dw, 1)
                for (x in 0 until dw) {
                    val i = y * dw + x
                    val px = row[x]
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    // RapidOCR/PaddleOCR expects BGR channel order, normalized with (x/255 - 0.5) / 0.5
                    input.put(i, (b / 255f - 0.5f) / 0.5f)
                    input.put(plane + i, (g / 255f - 0.5f) / 0.5f)
                    input.put(2 * plane + i, (r / 255f - 0.5f) / 0.5f)
                }
            }
        } finally {
            if (scaled !== bmp) scaled.recycle()
        }

        val shape = longArrayOf(1L, 3L, dh.toLong(), dw.toLong())
        val inputName = det.inputNames.first()
        val (mapData, mapW, mapH) = OnnxTensor.createTensor(ortEnv, input, shape).use { tensor ->
            det.run(mapOf(inputName to tensor)).use { results ->
                val outTensor = results[0] as OnnxTensor
                val outShape = outTensor.info.shape
                Triple(floats(outTensor.floatBuffer), outShape.getOrNull(outShape.size - 1)?.toInt() ?: dw, outShape.getOrNull(outShape.size - 2)?.toInt() ?: dh)
            }
        }
        return PaddleOcrPostProcess.extractBoxes(mapData, mapW, mapH, bmp.width, bmp.height)
    }

    /** The runtime already returns a copy on the heap; only copy again if it does not. */
    private fun floats(fb: FloatBuffer): FloatArray =
        if (fb.hasArray() && fb.arrayOffset() == 0 && fb.position() == 0 && fb.remaining() == fb.array().size) fb.array()
        else FloatArray(fb.remaining()).also { fb.get(it) }

    private fun recognizeBoxes(
        ortEnv: OrtEnvironment,
        rec: OrtSession,
        bmp: Bitmap,
        boxes: List<DetBox>,
    ): List<Triple<DetBox, String, Float>> {
        val sorted = boxes.sortedBy {
            val bh = (it.bottom - it.top).coerceAtLeast(1f)
            (it.right - it.left) / bh
        }
        val results = ArrayList<Triple<DetBox, String, Float>>(sorted.size)
        val inputName = rec.inputNames.first()

        var idx = 0
        while (idx < sorted.size) {
            val end = min(idx + REC_BATCH_SIZE, sorted.size)
            val batch = sorted.subList(idx, end)
            idx = end

            val crops = ArrayList<Bitmap>(batch.size)
            try {
                var batchMaxW = 320
                for (box in batch) {
                    val crop = cropAndScaleToHeight(bmp, box, REC_HEIGHT)
                    crops += crop
                    if (crop.width > batchMaxW) batchMaxW = crop.width
                }
                batchMaxW = batchMaxW.coerceAtMost(REC_MAX_WIDTH)
                val bs = crops.size
                val plane = REC_HEIGHT * batchMaxW
                val batchData = FloatArray(bs * 3 * plane)
                val rowPixels = IntArray(REC_HEIGHT * batchMaxW)

                for (b in 0 until bs) {
                    val crop = crops[b]
                    val cw = min(crop.width, batchMaxW)
                    crop.getPixels(rowPixels, 0, cw, 0, 0, cw, REC_HEIGHT)
                    val baseOffset = b * 3 * plane
                    for (y in 0 until REC_HEIGHT) {
                        val srcRow = y * cw
                        val dstRow = y * batchMaxW
                        for (x in 0 until cw) {
                            val px = rowPixels[srcRow + x]
                            val r = (px shr 16) and 0xFF
                            val g = (px shr 8) and 0xFF
                            val bl = px and 0xFF
                            batchData[baseOffset + dstRow + x] = (bl / 255f - 0.5f) / 0.5f
                            batchData[baseOffset + plane + dstRow + x] = (g / 255f - 0.5f) / 0.5f
                            batchData[baseOffset + 2 * plane + dstRow + x] = (r / 255f - 0.5f) / 0.5f
                        }
                    }
                }

                val shape = longArrayOf(bs.toLong(), 3L, REC_HEIGHT.toLong(), batchMaxW.toLong())
                OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(batchData), shape).use { tensor ->
                    rec.run(mapOf(inputName to tensor)).use { ortRes ->
                        val outTensor = ortRes[0] as OnnxTensor
                        val outShape = outTensor.info.shape
                        val timeSteps = outShape[1].toInt()
                        val numClasses = outShape[2].toInt()
                        val probs = floats(outTensor.floatBuffer)
                        val stride = timeSteps * numClasses
                        for (b in 0 until bs) {
                            val (text, score) = PaddleOcrPostProcess.decodeCtc(
                                probs = probs,
                                timeSteps = timeSteps,
                                numClasses = numClasses,
                                dict = dict,
                                offset = b * stride,
                            )
                            if (text.isNotBlank() && score >= REC_MIN_SCORE) {
                                results += Triple(batch[b], text, score)
                            }
                        }
                    }
                }
            } finally {
                for (c in crops) c.recycle()
            }
        }
        return results
    }

    private fun cropAndScaleToHeight(bmp: Bitmap, box: DetBox, targetH: Int): Bitmap {
        val pad = 2
        val l = (box.left.toInt() - pad).coerceIn(0, bmp.width - 1)
        val t = (box.top.toInt() - pad).coerceIn(0, bmp.height - 1)
        val r = (ceil(box.right).toInt() + pad).coerceIn(l + 1, bmp.width)
        val b = (ceil(box.bottom).toInt() + pad).coerceIn(t + 1, bmp.height)
        val cw = (r - l).coerceAtLeast(1)
        val ch = (b - t).coerceAtLeast(1)
        val targetW = ceil(targetH * (cw.toFloat() / ch.toFloat())).toInt().coerceIn(8, REC_MAX_WIDTH)
        val out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        if (abs(box.angleDeg) >= 1.0f) {
            val scale = targetH.toFloat() / ch.toFloat()
            val cx = (l + r) * 0.5f
            val cy = (t + b) * 0.5f
            val matrix = Matrix().apply {
                postTranslate(-cx, -cy)
                postRotate(-box.angleDeg)
                postScale(scale, scale)
                postTranslate(targetW * 0.5f, targetH * 0.5f)
            }
            canvas.drawBitmap(bmp, matrix, filterPaint)
        } else {
            canvas.drawBitmap(bmp, Rect(l, t, r, b), RectF(0f, 0f, targetW.toFloat(), targetH.toFloat()), filterPaint)
        }
        return out
    }

    override fun close() {
        val d = detSession; detSession = null
        val r = recSession; recSession = null
        runCatching { d?.close() }
        runCatching { r?.close() }
    }

    companion object {
        private const val DET_ASSET = "paddle/ch_PP-OCRv5_det_mobile.onnx"
        private const val REC_ASSET = "paddle/latin_PP-OCRv5_rec_mobile.onnx"
        private const val DICT_ASSET = "paddle/latin_dict.txt"
        private const val DET_FILE = "ch_PP-OCRv5_det_mobile.onnx"
        private const val REC_FILE = "latin_PP-OCRv5_rec_mobile.onnx"
        private const val REC_HEIGHT = 48
        private const val REC_MAX_WIDTH = 1280
        private const val REC_BATCH_SIZE = 8
        private const val REC_MIN_SCORE = 0.5f

        fun configSummary(): String =
            "PaddleOCR PP-OCRv5 mobile latin (det max1920 + PCA-deskew + bilinear, ONNX Runtime 1.24.3)"

        private fun ensureAssetFile(context: Context, assetPath: String, fileName: String): File {
            val dir = File(context.filesDir, "paddle").apply { mkdirs() }
            val target = File(dir, fileName)
            val fdSize = runCatching { context.assets.openFd(assetPath).use { it.length } }.getOrNull()
            if (fdSize != null && fdSize > 0L && target.exists() && target.length() == fdSize) {
                return target
            }
            val tmp = File(dir, "$fileName.tmp")
            context.assets.open(assetPath).use { inp ->
                tmp.outputStream().use { out -> inp.copyTo(out) }
            }
            check(tmp.length() > 0L) { ParserText.of(ParserText.Msg.ASSET_EMPTY, assetPath) }
            if (!target.exists() || target.length() != tmp.length()) {
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
            } else {
                tmp.delete()
            }
            check(target.exists() && target.length() > 0L) {
                ParserText.of(ParserText.Msg.COPY_FAILED, fileName, target.absolutePath)
            }
            return target
        }
    }
}
