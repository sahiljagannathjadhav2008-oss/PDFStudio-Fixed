package com.sahiljadhav.pdfstudio.engine.scan

import com.sahiljadhav.pdfstudio.engine.api.RawImage
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Four corners in image pixels: top-left, top-right, bottom-right, bottom-left. */
class Quad(val tl: Pair<Float, Float>, val tr: Pair<Float, Float>, val br: Pair<Float, Float>, val bl: Pair<Float, Float>) {
    fun points() = listOf(tl, tr, br, bl)
    fun scaled(sx: Float, sy: Float) = Quad(tl.first * sx to tl.second * sy, tr.first * sx to tr.second * sy, br.first * sx to br.second * sy, bl.first * sx to bl.second * sy)
    fun area(): Float { val p = points(); var s = 0f; for (i in 0 until 4) { val a = p[i]; val b = p[(i + 1) % 4]; s += a.first * b.second - b.first * a.second }; return abs(s) / 2f }
}

/**
 * Document edge detection without OpenCV: Otsu segmentation on a downscaled grey image, largest bright (or dark) blob, then its four
 * extreme corners. Works for a page lying on a contrasting background; the UI always allows manual corner adjustment.
 */
object DocumentDetector {
    fun detect(img: RawImage): Quad? {
        if (img.width < 8 || img.height < 8 || img.argb.size < img.width * img.height) return null
        val scale = min(1f, 320f / max(img.width, img.height))
        val w = max(8, (img.width * scale).roundToInt())
        val h = max(8, (img.height * scale).roundToInt())
        val grey = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val p = img.argb[min(img.height - 1, (y / scale).toInt()) * img.width + min(img.width - 1, (x / scale).toInt())]
            grey[y * w + x] = (((p shr 16) and 0xFF) * 299 + ((p shr 8) and 0xFF) * 587 + (p and 0xFF) * 114) / 1000
        }
        val blurred = boxBlur(grey, w, h)
        val threshold = otsu(blurred)
        var best: Quad? = null
        var bestArea = 0f

        // A small threshold sweep makes the detector less sensitive to shadows,
        // antialiasing and the exact Otsu split produced by a camera image.
        val thresholds = listOf(threshold, (threshold - 18).coerceAtLeast(0), (threshold + 18).coerceAtMost(255)).distinct()
        for (t in thresholds) for (bright in listOf(true, false)) {
            val mask = BooleanArray(w * h) { if (bright) blurred[it] > t else blurred[it] <= t }
            val comp = largestComponent(mask, w, h) ?: continue
            if (comp.size < w * h * 0.05 || comp.size > w * h * 0.97) continue

            // The desk/background generally touches all four borders. Do not
            // reject a page merely because one or two of its edges reach a border.
            val sides = booleanArrayOf(
                comp.any { it % w == 0 }, comp.any { it % w == w - 1 },
                comp.any { it / w == 0 }, comp.any { it / w == h - 1 }
            )
            if (sides.count { it } == 4) continue

            val q = quadFromPixels(comp, w, scale) ?: continue
            val area = q.area()
            if (area > bestArea && isConvexQuad(q)) {
                best = q
                bestArea = area
            }

            // If antialiased text or shadows split the sheet into components,
            // use all pixels of the bright page mask as a fallback candidate.
            if (bright) {
                val allBright = mask.indices.filter { mask[it] }
                if (allBright.size in (w * h / 20)..(w * h * 97 / 100)) {
                    val fallback = quadFromPixels(allBright, w, scale)
                    if (fallback != null && isConvexQuad(fallback) && fallback.area() > bestArea) {
                        best = fallback
                        bestArea = fallback.area()
                    }
                }
            }
        }
        return best?.takeIf { bestArea >= img.width * img.height * 0.08f }
    }

    private fun quadFromPixels(pixels: List<Int>, width: Int, scale: Float): Quad? {
        if (pixels.isEmpty()) return null
        var tl = pixels[0]
        var br = pixels[0]
        var tr = pixels[0]
        var bl = pixels[0]
        for (i in pixels) {
            val x = i % width
            val y = i / width
            if (x + y < tl % width + tl / width) tl = i
            if (x + y > br % width + br / width) br = i
            if (x - y > tr % width - tr / width) tr = i
            if (x - y < bl % width - bl / width) bl = i
        }
        return Quad(
            (tl % width) / scale to (tl / width) / scale,
            (tr % width) / scale to (tr / width) / scale,
            (br % width) / scale to (br / width) / scale,
            (bl % width) / scale to (bl / width) / scale
        )
    }

    private fun isConvexQuad(q: Quad): Boolean {
        val p = q.points(); var sign = 0
        for (i in 0 until 4) {
            val a = p[i]; val b = p[(i + 1) % 4]; val c = p[(i + 2) % 4]
            val cross = (b.first - a.first) * (c.second - b.second) - (b.second - a.second) * (c.first - b.first)
            val s = if (cross > 0) 1 else if (cross < 0) -1 else 0
            if (s != 0) { if (sign == 0) sign = s else if (sign != s) return false }
        }
        return true
    }

    private fun boxBlur(g: IntArray, w: Int, h: Int): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            var s = 0; var n = 0
            for (dy in -2..2) for (dx in -2..2) { val xx = x + dx; val yy = y + dy; if (xx in 0 until w && yy in 0 until h) { s += g[yy * w + xx]; n++ } }
            out[y * w + x] = s / n
        }
        return out
    }

    fun otsu(g: IntArray): Int {
        val hist = IntArray(256); for (v in g) hist[v.coerceIn(0, 255)]++
        val total = g.size; var sum = 0L; for (i in 0 until 256) sum += i.toLong() * hist[i]
        var sumB = 0L; var wB = 0; var best = 0.0; var thr = 128
        for (t in 0 until 256) {
            wB += hist[t]; if (wB == 0) continue
            val wF = total - wB; if (wF == 0) break
            sumB += t.toLong() * hist[t]
            val mB = sumB.toDouble() / wB; val mF = (sum - sumB).toDouble() / wF
            val between = wB.toDouble() * wF * (mB - mF) * (mB - mF)
            if (between > best) { best = between; thr = t }
        }
        return thr
    }

    private fun largestComponent(mask: BooleanArray, w: Int, h: Int): List<Int>? {
        val seen = BooleanArray(w * h); var best: List<Int>? = null
        val stack = IntArray(w * h)
        for (start in mask.indices) {
            if (!mask[start] || seen[start]) continue
            var sp = 0; stack[sp++] = start; seen[start] = true
            val comp = ArrayList<Int>()
            while (sp > 0) {
                val i = stack[--sp]; comp.add(i)
                val x = i % w; val y = i / w
                // Eight-connected pixels keep antialiased page edges and narrow diagonal joins
                // in one component instead of fragmenting the detected sheet.
                for (dy in -1..1) for (dx in -1..1) {
                    if (dx == 0 && dy == 0) continue
                    val xx = x + dx; val yy = y + dy
                    if (xx in 0 until w && yy in 0 until h) {
                        val next = yy * w + xx
                        if (mask[next] && !seen[next]) {
                            seen[next] = true
                            stack[sp++] = next
                        }
                    }
                }
            }
            if (best == null || comp.size > best.size) best = comp
        }
        return best
    }
}

object PerspectiveWarp {
    /** Output size that keeps the document's apparent proportions (average of opposite edge lengths), capped to [maxSide]. */
    fun outputSize(q: Quad, maxSide: Int = 3000): Pair<Int, Int> {
        fun d(a: Pair<Float, Float>, b: Pair<Float, Float>) = hypot(a.first - b.first, a.second - b.second)
        var w = (d(q.tl, q.tr) + d(q.bl, q.br)) / 2f; var h = (d(q.tl, q.bl) + d(q.tr, q.br)) / 2f
        val k = min(1f, maxSide / max(w, h)); w *= k; h *= k
        return max(16, w.roundToInt()) to max(16, h.roundToInt())
    }

    /** Rectifies the quad region into an upright [outW] x [outH] image using a homography (bilinear sampling). */
    fun warp(src: RawImage, q: Quad, outW: Int, outH: Int): RawImage {
        require(outW > 1 && outH > 1) { "Warp output must be at least 2x2 pixels" }
        val p = q.points()
        val x0 = p[0].first.toDouble(); val y0 = p[0].second.toDouble()
        val x1 = p[1].first.toDouble(); val y1 = p[1].second.toDouble()
        val x2 = p[2].first.toDouble(); val y2 = p[2].second.toDouble()
        val x3 = p[3].first.toDouble(); val y3 = p[3].second.toDouble()

        // Build the unit-square -> source-quad homography directly. This avoids
        // the poorly conditioned 8x8 solve when the output has a large aspect ratio.
        val dx1 = x1 - x2; val dx2 = x3 - x2; val dx3 = x0 - x1 + x2 - x3
        val dy1 = y1 - y2; val dy2 = y3 - y2; val dy3 = y0 - y1 + y2 - y3
        val denominator = dx1 * dy2 - dx2 * dy1
        val g: Double
        val h: Double
        if (abs(dx3) < 1e-9 && abs(dy3) < 1e-9) {
            g = 0.0
            h = 0.0
        } else if (abs(denominator) < 1e-12) {
            // Degenerate quads are handled by an affine/bilinear fallback below.
            g = Double.NaN
            h = Double.NaN
        } else {
            g = (dx3 * dy2 - dx2 * dy3) / denominator
            h = (dx1 * dy3 - dx3 * dy1) / denominator
        }
        val a = x1 - x0 + g * x1
        val b = x3 - x0 + h * x3
        val c = x0
        val d = y1 - y0 + g * y1
        val e = y3 - y0 + h * y3
        val f = y0

        val out = IntArray(outW * outH)
        val lastX = (outW - 1).toDouble()
        val lastY = (outH - 1).toDouble()
        for (y in 0 until outH) for (x in 0 until outW) {
            val sx = x / lastX
            val sy = y / lastY
            val px: Double
            val py: Double
            if (g.isFinite() && h.isFinite()) {
                val divisor = g * sx + h * sy + 1.0
                if (abs(divisor) < 1e-12) {
                    out[y * outW + x] = 0xFFFFFFFF.toInt()
                    continue
                }
                px = (a * sx + b * sy + c) / divisor
                py = (d * sx + e * sy + f) / divisor
            } else {
                // Degenerate fallback: interpolate the four selected corners.
                val topX = x0 * (1.0 - sx) + x1 * sx
                val topY = y0 * (1.0 - sx) + y1 * sx
                val bottomX = x3 * (1.0 - sx) + x2 * sx
                val bottomY = y3 * (1.0 - sx) + y2 * sx
                px = topX * (1.0 - sy) + bottomX * sy
                py = topY * (1.0 - sy) + bottomY * sy
            }
            out[y * outW + x] = sample(src, px, py)
        }
        return RawImage(outW, outH, out)
    }

    private fun sample(src: RawImage, u: Double, v: Double): Int {
        if (!u.isFinite() || !v.isFinite()) return 0xFFFFFFFF.toInt()
        // Homography arithmetic can produce a tiny negative/over-edge value for
        // points that mathematically lie exactly on the selected page boundary.
        if (u < -1e-6 || v < -1e-6 || u > src.width - 1 + 1e-6 || v > src.height - 1 + 1e-6) {
            return 0xFFFFFFFF.toInt()
        }
        val sx = u.coerceIn(0.0, (src.width - 1).toDouble())
        val sy = v.coerceIn(0.0, (src.height - 1).toDouble())
        val x0 = sx.toInt(); val y0 = sy.toInt(); val x1 = min(x0 + 1, src.width - 1); val y1 = min(y0 + 1, src.height - 1)
        val fx = (sx - x0).toFloat(); val fy = (sy - y0).toFloat()
        fun ch(shift: Int): Int {
            val a = (src.argb[y0 * src.width + x0] shr shift) and 0xFF; val b = (src.argb[y0 * src.width + x1] shr shift) and 0xFF
            val c = (src.argb[y1 * src.width + x0] shr shift) and 0xFF; val d = (src.argb[y1 * src.width + x1] shr shift) and 0xFF
            return ((a * (1 - fx) + b * fx) * (1 - fy) + (c * (1 - fx) + d * fx) * fy).roundToInt()
        }
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}

enum class ScanFilter { ORIGINAL, GRAYSCALE, BLACK_AND_WHITE }

object ScanEnhance {
    /** [brightness] -1..1, [contrast] 0.5..2 (1 = unchanged). */
    fun apply(img: RawImage, filter: ScanFilter, brightness: Float = 0f, contrast: Float = 1f): RawImage {
        val out = IntArray(img.argb.size)
        val grey = filter != ScanFilter.ORIGINAL
        for (i in img.argb.indices) {
            val p = img.argb[i]
            var r = (p shr 16) and 0xFF; var g = (p shr 8) and 0xFF; var b = p and 0xFF
            if (grey) { val y = (r * 299 + g * 587 + b * 114) / 1000; r = y; g = y; b = y }
            fun adj(c: Int) = (((c / 255f - 0.5f) * contrast + 0.5f + brightness) * 255f).roundToInt().coerceIn(0, 255)
            out[i] = (0xFF shl 24) or (adj(r) shl 16) or (adj(g) shl 8) or adj(b)
        }
        val res = RawImage(img.width, img.height, out)
        return if (filter == ScanFilter.BLACK_AND_WHITE) adaptiveThreshold(res) else res
    }

    /** Local-mean threshold via an integral image: removes uneven lighting and shadows, giving clean document-style black and white. */
    fun adaptiveThreshold(img: RawImage, windowFraction: Float = 0.08f, bias: Int = 10): RawImage {
        val w = img.width; val h = img.height
        val integral = LongArray((w + 1) * (h + 1))
        for (y in 0 until h) { var row = 0L; for (x in 0 until w) { row += img.argb[y * w + x] and 0xFF; integral[(y + 1) * (w + 1) + x + 1] = integral[y * (w + 1) + x + 1] + row } }
        val r = max(3, (max(w, h) * windowFraction).toInt() / 2)
        val out = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val x0 = max(0, x - r); val x1 = min(w, x + r + 1); val y0 = max(0, y - r); val y1 = min(h, y + r + 1)
            val sum = integral[y1 * (w + 1) + x1] - integral[y0 * (w + 1) + x1] - integral[y1 * (w + 1) + x0] + integral[y0 * (w + 1) + x0]
            val mean = sum / ((x1 - x0) * (y1 - y0))
            out[y * w + x] = if ((img.argb[y * w + x] and 0xFF) < mean - bias) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
        }
        return RawImage(w, h, out)
    }

    fun rotate90(img: RawImage, quarterTurnsClockwise: Int): RawImage {
        var cur = img
        repeat(((quarterTurnsClockwise % 4) + 4) % 4) {
            val out = IntArray(cur.argb.size)
            for (y in 0 until cur.height) for (x in 0 until cur.width) out[x * cur.height + (cur.height - 1 - y)] = cur.argb[y * cur.width + x]
            cur = RawImage(cur.height, cur.width, out)
        }
        return cur
    }
}
