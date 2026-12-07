package com.sahiljadhav.pdfstudio.engine.convert

import com.sahiljadhav.pdfstudio.engine.pdfutil.PageGeometry
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSNumber
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Filled and/or stroked rectangle in page points, origin top-left as the reader sees it. Colours are 0xRRGGBB or null. */
class VecRect(val x: Float, val y: Float, val w: Float, val h: Float, val fill: Int?, val stroke: Int?, val strokeWidth: Float)

/** Straight line segment, same coordinates. */
class VecLine(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val color: Int, val width: Float) {
    val horizontal: Boolean get() = abs(y1 - y2) <= 1.0f && abs(x1 - x2) > 2f
    val vertical: Boolean get() = abs(x1 - x2) <= 1.0f && abs(y1 - y2) > 2f
}

class PageVectors(val rects: List<VecRect>, val lines: List<VecLine>, val skippedCurves: Int) {
    val isEmpty: Boolean get() = rects.isEmpty() && lines.isEmpty()
    companion object { val EMPTY = PageVectors(emptyList(), emptyList(), 0) }
}

/**
 * Reads the page's drawing operators (rectangles, straight lines, filled boxes, thin rule-rectangles) with a small content-stream
 * interpreter. Curved shapes are not reproduced, except rounded rectangles which are approximated by their bounding box.
 * No platform classes are used, so it behaves identically on desktop and Android.
 */
internal object VectorExtractor {
    private const val MAX_SHAPES = 4000
    private const val MAX_DEPTH = 4

    private class Gs(var m: DoubleArray, var fill: Int?, var stroke: Int?, var lw: Double) {
        fun copy() = Gs(m.copyOf(), fill, stroke, lw)
    }

    private fun mul(a: DoubleArray, b: DoubleArray) = doubleArrayOf( // a x b (row vectors): apply a first, then b
        a[0] * b[0] + a[1] * b[2], a[0] * b[1] + a[1] * b[3],
        a[2] * b[0] + a[3] * b[2], a[2] * b[1] + a[3] * b[3],
        a[4] * b[0] + a[5] * b[2] + b[4], a[4] * b[1] + a[5] * b[3] + b[5],
    )

    private fun rgb(r: Double, g: Double, b: Double) = ((r.coerceIn(0.0, 1.0) * 255).toInt() shl 16) or ((g.coerceIn(0.0, 1.0) * 255).toInt() shl 8) or (b.coerceIn(0.0, 1.0) * 255).toInt()
    private fun gray(g: Double) = rgb(g, g, g)
    private fun cmyk(c: Double, m: Double, y: Double, k: Double) = rgb((1 - min(1.0, c + k)), (1 - min(1.0, m + k)), (1 - min(1.0, y + k)))

    fun extract(page: PDPage): PageVectors {
        val view = PageGeometry.view(page)
        val rects = ArrayList<VecRect>(); val lines = ArrayList<VecLine>()
        var curves = 0
        // user space -> viewer (bottom-left origin) -> top-left origin
        fun toTop(ux: Double, uy: Double): Pair<Float, Float> {
            val dx = ux - view.e; val dy = uy - view.f
            val vx = view.a * dx + view.b * dy
            val vy = view.c * dx + view.d * dy
            return vx.toFloat() to (view.height - vy).toFloat()
        }
        val ctx = Ctx(::toTop, rects, lines, view.width, view.height)
        try {
            run(PDFStreamParser(page).also { it.parse() }.tokens, page.resources, Gs(doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0), 0x000000, 0x000000, 1.0), ctx, 0)
        } catch (e: Exception) { /* partial results are still useful */ }
        curves = ctx.curves
        return PageVectors(dedupe(rects), lines.distinctBy { listOf(it.x1.toInt(), it.y1.toInt(), it.x2.toInt(), it.y2.toInt(), it.color) }, curves)
    }

    private fun dedupe(r: List<VecRect>) = r.distinctBy { listOf((it.x * 2).toInt(), (it.y * 2).toInt(), (it.w * 2).toInt(), (it.h * 2).toInt(), it.fill, it.stroke) }

    private class Ctx(val toTop: (Double, Double) -> Pair<Float, Float>, val rects: MutableList<VecRect>, val lines: MutableList<VecLine>, val pw: Float, val ph: Float) { var curves = 0; var shapes = 0 }

    private class Sub(val pts: ArrayList<DoubleArray> = ArrayList(), var closed: Boolean = false, var isRect: Boolean = false, var curves: Int = 0)

    private fun num(o: COSBase?): Double? = (o as? COSNumber)?.doubleValue()

    private fun run(tokens: List<Any>, res: PDResources?, start: Gs, ctx: Ctx, depth: Int) {
        var gs = start
        val stack = ArrayList<Gs>()
        val operands = ArrayList<COSBase>()
        var path = ArrayList<Sub>()
        fun pt(x: Double, y: Double): DoubleArray = doubleArrayOf(x * gs.m[0] + y * gs.m[2] + gs.m[4], x * gs.m[1] + y * gs.m[3] + gs.m[5])
        fun cur(): Sub { if (path.isEmpty()) path.add(Sub()); return path.last() }

        fun paint(fill: Boolean, stroke: Boolean) {
            val fc = if (fill) gs.fill else null; val sc = if (stroke) gs.stroke else null
            val scale = sqrt(abs(gs.m[0] * gs.m[3] - gs.m[1] * gs.m[2])).toFloat()
            val sw = (gs.lw * scale).toFloat().coerceAtLeast(0.25f)
            for (s in path) {
                if (ctx.shapes >= MAX_SHAPES) break
                if (s.pts.size < 2) continue
                val tp = s.pts.map { ctx.toTop(it[0], it[1]) }
                val xs = tp.map { it.first }; val ys = tp.map { it.second }
                val x0 = xs.min(); val x1 = xs.max(); val y0 = ys.min(); val y1 = ys.max()
                val axisRect = s.isRect || (s.pts.size in 4..5 && s.closed && tp.zipWithNext().all { (a, b) -> abs(a.first - b.first) < 0.5f || abs(a.second - b.second) < 0.5f })
                val roundedRect = s.curves in 1..8 && s.pts.size >= 6 && s.closed
                if (axisRect || roundedRect) {
                    val w = x1 - x0; val h = y1 - y0
                    if (w < 0.3f && h < 0.3f) continue
                    val pageBg = fc == 0xFFFFFF && w >= ctx.pw * 0.95f && h >= ctx.ph * 0.95f
                    if (fc != null && !pageBg) {
                        if (min(w, h) < 1.6f) ctx.lines.add(if (w >= h) VecLine(x0, (y0 + y1) / 2, x1, (y0 + y1) / 2, fc, max(min(w, h), 0.5f)) else VecLine((x0 + x1) / 2, y0, (x0 + x1) / 2, y1, fc, max(min(w, h), 0.5f)))
                        else ctx.rects.add(VecRect(x0, y0, w, h, fc, sc, sw))
                    } else if (sc != null) ctx.rects.add(VecRect(x0, y0, w, h, null, sc, sw))
                    ctx.shapes++
                } else if (s.curves > 0) {
                    ctx.curves++
                } else if (sc != null) {
                    for (i in 0 until tp.size - 1) ctx.lines.add(VecLine(tp[i].first, tp[i].second, tp[i + 1].first, tp[i + 1].second, sc, sw))
                    if (s.closed && tp.size > 2) ctx.lines.add(VecLine(tp.last().first, tp.last().second, tp[0].first, tp[0].second, sc, sw))
                    ctx.shapes++
                }
            }
            path = ArrayList()
        }

        for (t in tokens) {
            if (t !is Operator) { if (t is COSBase) operands.add(t); continue }
            val o = operands
            try {
                when (t.name) {
                    "q" -> stack.add(gs.copy())
                    "Q" -> if (stack.isNotEmpty()) gs = stack.removeAt(stack.size - 1)
                    "cm" -> if (o.size >= 6) gs.m = mul(doubleArrayOf(num(o[0])!!, num(o[1])!!, num(o[2])!!, num(o[3])!!, num(o[4])!!, num(o[5])!!), gs.m)
                    "w" -> num(o.firstOrNull())?.let { gs.lw = it }
                    "g" -> num(o.firstOrNull())?.let { gs.fill = gray(it) }
                    "G" -> num(o.firstOrNull())?.let { gs.stroke = gray(it) }
                    "rg" -> if (o.size >= 3) gs.fill = rgb(num(o[0])!!, num(o[1])!!, num(o[2])!!)
                    "RG" -> if (o.size >= 3) gs.stroke = rgb(num(o[0])!!, num(o[1])!!, num(o[2])!!)
                    "k" -> if (o.size >= 4) gs.fill = cmyk(num(o[0])!!, num(o[1])!!, num(o[2])!!, num(o[3])!!)
                    "K" -> if (o.size >= 4) gs.stroke = cmyk(num(o[0])!!, num(o[1])!!, num(o[2])!!, num(o[3])!!)
                    "sc", "scn" -> { val v = o.mapNotNull { num(it) }; if (v.size == o.size) when (v.size) { 1 -> gs.fill = gray(v[0]); 3 -> gs.fill = rgb(v[0], v[1], v[2]); 4 -> gs.fill = cmyk(v[0], v[1], v[2], v[3]) } else gs.fill = null }
                    "SC", "SCN" -> { val v = o.mapNotNull { num(it) }; if (v.size == o.size) when (v.size) { 1 -> gs.stroke = gray(v[0]); 3 -> gs.stroke = rgb(v[0], v[1], v[2]); 4 -> gs.stroke = cmyk(v[0], v[1], v[2], v[3]) } else gs.stroke = null }
                    "re" -> if (o.size >= 4) {
                        val x = num(o[0])!!; val y = num(o[1])!!; val w = num(o[2])!!; val h = num(o[3])!!
                        path.add(Sub(arrayListOf(pt(x, y), pt(x + w, y), pt(x + w, y + h), pt(x, y + h)), closed = true, isRect = true))
                    }
                    "m" -> if (o.size >= 2) path.add(Sub(arrayListOf(pt(num(o[0])!!, num(o[1])!!))))
                    "l" -> if (o.size >= 2) cur().pts.add(pt(num(o[0])!!, num(o[1])!!))
                    "c" -> if (o.size >= 6) { cur().pts.add(pt(num(o[4])!!, num(o[5])!!)); cur().curves++ }
                    "v", "y" -> if (o.size >= 4) { cur().pts.add(pt(num(o[2])!!, num(o[3])!!)); cur().curves++ }
                    "h" -> if (path.isNotEmpty()) path.last().closed = true
                    "S" -> paint(false, true)
                    "s" -> { if (path.isNotEmpty()) path.last().closed = true; paint(false, true) }
                    "f", "F", "f*" -> paint(true, false)
                    "B", "B*" -> paint(true, true)
                    "b", "b*" -> { if (path.isNotEmpty()) path.last().closed = true; paint(true, true) }
                    "n" -> path = ArrayList()
                    "Do" -> if (depth < MAX_DEPTH) {
                        val x = (o.firstOrNull() as? COSName)?.let { res?.getXObject(it) }
                        if (x is PDFormXObject) {
                            val fm = x.matrix
                            val formM = doubleArrayOf(fm.getValue(0, 0).toDouble(), fm.getValue(0, 1).toDouble(), fm.getValue(1, 0).toDouble(), fm.getValue(1, 1).toDouble(), fm.getValue(2, 0).toDouble(), fm.getValue(2, 1).toDouble())
                            val child = gs.copy().also { it.m = mul(formM, gs.m) }
                            run(PDFStreamParser(x).also { it.parse() }.tokens, x.resources ?: res, child, ctx, depth + 1)
                        }
                    }
                }
            } catch (e: Exception) { /* malformed operator: skip it */ }
            operands.clear()
        }
    }
}
