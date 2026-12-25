package io.github.ibd_tools.ibdhealth

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Corners of a detected sheet, normalised (0..1) in upright image orientation: top left, top right, bottom right, bottom left. */
data class Quad(val x: FloatArray, val y: FloatArray) {
    fun maxShift(o: Quad): Float = (0..3).maxOf { max(abs(x[it] - o.x[it]), abs(y[it] - o.y[it])) }
    val area: Float get() { var a = 0f; for (i in 0..3) { val j = (i + 1) % 4; a += x[i] * y[j] - x[j] * y[i] }; return abs(a) / 2 }
}

/**
 * Simple sheet detection without libraries (runs on the camera preview frames): bright area via Otsu threshold,
 * largest connected area, its four corner points. Plus a sharpness measure (variance of the Laplace filter).
 */
object DocDetect {
    private const val GW = 96

    /** Luma (Y plane) downscaled and rotated upright. rotation = degrees by which the image must be rotated clockwise. */
    internal fun small(y: ByteArray, w: Int, h: Int, stride: Int, rotation: Int): Triple<FloatArray, Int, Int> {
        val rot = ((rotation % 360) + 360) % 360
        val uw = if (rot % 180 == 0) w else h; val uh = if (rot % 180 == 0) h else w
        val gw = GW; val gh = max(8, Math.round(uh.toFloat() * gw / uw))
        val g = FloatArray(gw * gh)
        val bx = uw.toFloat() / gw; val by = uh.toFloat() / gh
        for (gy in 0 until gh) for (gx in 0 until gw) {
            var sum = 0f; var n = 0
            val x0 = (gx * bx).toInt(); val x1 = max(x0 + 1, ((gx + 1) * bx).toInt())
            val y0 = (gy * by).toInt(); val y1 = max(y0 + 1, ((gy + 1) * by).toInt())
            var uy = y0
            while (uy < y1) {
                var ux = x0
                while (ux < x1) {
                    val sx: Int; val sy: Int
                    when (rot) { 90 -> { sx = uy; sy = h - 1 - ux }; 180 -> { sx = w - 1 - ux; sy = h - 1 - uy }
                        270 -> { sx = w - 1 - uy; sy = ux }; else -> { sx = ux; sy = uy } }
                    if (sx in 0 until w && sy in 0 until h) { sum += (y[sy * stride + sx].toInt() and 0xFF); n++ }
                    ux += max(1, (x1 - x0) / 3)
                }
                uy += max(1, (y1 - y0) / 3)
            }
            g[gy * gw + gx] = if (n > 0) sum / n else 0f
        }
        return Triple(g, gw, gh)
    }

    private fun otsu(g: FloatArray): Float {
        val hist = IntArray(256); for (v in g) hist[min(255, max(0, v.toInt()))]++
        val total = g.size; var sumAll = 0.0; for (i in 0..255) sumAll += i * hist[i].toDouble()
        var wB = 0; var sumB = 0.0; var best = 0.0; var t = 128
        for (i in 0..255) {
            wB += hist[i]; if (wB == 0) continue
            val wF = total - wB; if (wF == 0) break
            sumB += i * hist[i].toDouble()
            val mB = sumB / wB; val mF = (sumAll - sumB) / wF
            val v = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (v > best) { best = v; t = i }
        }
        return t.toFloat()
    }

    /** Detects the largest bright sheet; null if none is convincing. */
    fun findQuad(y: ByteArray, w: Int, h: Int, stride: Int, rotation: Int): Quad? {
        val (g, gw, gh) = small(y, w, h, stride, rotation)
        return findQuadSmall(g, gw, gh)
    }

    internal fun findQuadSmall(g: FloatArray, gw: Int, gh: Int): Quad? {
        val t = otsu(g)
        val mask = BooleanArray(g.size) { g[it] > t }
        // largest connected bright area
        val seen = BooleanArray(g.size); var best: IntArray? = null; var bestN = 0
        val stack = IntArray(g.size)
        for (s in g.indices) {
            if (!mask[s] || seen[s]) continue
            var sp = 0; stack[sp++] = s; seen[s] = true; var n = 0
            val members = ArrayList<Int>()
            while (sp > 0) {
                val p = stack[--sp]; n++; members += p
                val px = p % gw; val py = p / gw
                if (px > 0 && mask[p - 1] && !seen[p - 1]) { seen[p - 1] = true; stack[sp++] = p - 1 }
                if (px < gw - 1 && mask[p + 1] && !seen[p + 1]) { seen[p + 1] = true; stack[sp++] = p + 1 }
                if (py > 0 && mask[p - gw] && !seen[p - gw]) { seen[p - gw] = true; stack[sp++] = p - gw }
                if (py < gh - 1 && mask[p + gw] && !seen[p + gw]) { seen[p + gw] = true; stack[sp++] = p + gw }
            }
            if (n > bestN) { bestN = n; best = members.toIntArray() }
        }
        val comp = best ?: return null
        val frac = bestN.toFloat() / g.size
        if (frac < 0.15f || frac > 0.97f) return null
        // corner points: extremes of x+y and x−y respectively
        var tl = comp[0]; var tr = comp[0]; var br = comp[0]; var bl = comp[0]
        fun sx(p: Int) = p % gw
        fun sy(p: Int) = p / gw
        for (p in comp) {
            val s = sx(p) + sy(p); val d = sx(p) - sy(p)
            if (s < sx(tl) + sy(tl)) tl = p
            if (s > sx(br) + sy(br)) br = p
            if (d > sx(tr) - sy(tr)) tr = p
            if (d < sx(bl) - sy(bl)) bl = p
        }
        val q = Quad(listOf(sx(tl), sx(tr), sx(br), sx(bl)).map { (it + 0.5f) / gw }.toFloatArray(),
            listOf(sy(tl), sy(tr), sy(br), sy(bl)).map { (it + 0.5f) / gh }.toFloatArray())
        val qa = q.area * gw * gh
        if (qa <= 0f || bestN / qa < 0.72f) return null          // not a quadrilateral shape (e.g. ragged area)
        return q
    }

    /** Sharpness measure: variance of the Laplace filter on the central half of the image (every second pixel). */
    fun sharpness(y: ByteArray, w: Int, h: Int, stride: Int): Double {
        val x0 = w / 5; val x1 = w - w / 5; val y0 = h / 5; val y1 = h - h / 5
        var sum = 0.0; var sum2 = 0.0; var n = 0
        var yy = y0 + 1
        while (yy < y1 - 1) {
            var xx = x0 + 1
            while (xx < x1 - 1) {
                val c = y[yy * stride + xx].toInt() and 0xFF
                val l = 4 * c - (y[yy * stride + xx - 1].toInt() and 0xFF) - (y[yy * stride + xx + 1].toInt() and 0xFF) -
                    (y[(yy - 1) * stride + xx].toInt() and 0xFF) - (y[(yy + 1) * stride + xx].toInt() and 0xFF)
                sum += l; sum2 += l.toDouble() * l; n++
                xx += 2
            }
            yy += 2
        }
        if (n == 0) return 0.0
        val mean = sum / n
        return sum2 / n - mean * mean
    }
}

/**
 * Decides on automatic triggering: sheet detected, corners steady for ≥ 0.9 s, image close to the sharpest value of the
 * steady period (autofocus has locked) and not blurry in absolute terms.
 */
class AutoCapture(private val minStableMs: Long = 900, private val minSharp: Double = 25.0) {
    private var last: Quad? = null
    private var stableSince = 0L
    private var bestSharp = 0.0
    private var cooldownUntil = 0L

    data class Result(val message: String, val capture: Boolean, val ready: Boolean)

    fun reset(now: Long, cooldownMs: Long = 0) { last = null; stableSince = 0; bestSharp = 0.0; cooldownUntil = now + cooldownMs }

    fun feed(now: Long, quad: Quad?, sharp: Double): Result {
        if (quad == null) { last = null; stableSince = 0; bestSharp = 0.0; return Result("Blatt vor dunklen Untergrund halten …", false, false) }
        val prev = last; last = quad
        if (prev == null || quad.maxShift(prev) > 0.03f) { stableSince = now; bestSharp = sharp; return Result("Ruhig halten …", false, false) }
        bestSharp = max(bestSharp, sharp)
        val stableMs = now - stableSince
        if (stableMs < minStableMs) return Result("Ruhig halten …", false, false)
        if (sharp < minSharp || sharp < 0.85 * bestSharp) return Result("Fokussiert …", false, true)
        if (now < cooldownUntil) return Result("Bereit", false, true)
        return Result("Auslösen", true, true)
    }
}
