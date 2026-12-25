package com.personal.readpdf.engine

import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.DefaultColorSpaces
import com.artifex.mupdf.fitz.Device
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Path
import com.artifex.mupdf.fitz.PathWalker
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.Shade
import com.artifex.mupdf.fitz.StrokeState
import com.artifex.mupdf.fitz.Text
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val MAX_SHAPES = 5000
private const val FAINT = 0.1f

/**
 * Notes where a page has lines, boxes and curves. MuPDF's structured text can do that too, but in 1.28.5 its boxes
 * around curves are far too large.
 */
internal class ShapeCollector(private val page: Area) : Device() {
    val shapes = mutableListOf<Shape>()
    private val clips = mutableListOf(page)
    private var tiles = 0

    override fun fillPath(path: Path, evenOdd: Boolean, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) {
        if (alpha < FAINT) return
        val colour = rgb(color)
        for (part in parts(path, ctm)) if (part.points.size > 2) add(part.area, colour, part.isStraight)
    }

    override fun strokePath(path: Path, stroke: StrokeState, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) {
        if (alpha < FAINT) return
        val colour = rgb(color)
        val half = stroke.lineWidth * hypot(ctm.a, ctm.b) / 2
        for (part in parts(path, ctm)) {
            if (!part.isStraight) add(part.area.wider(half), colour, isBox = false)
            else part.points.zipWithNext { (ax, ay), (bx, by) -> add(Area(minOf(ax, bx), minOf(ay, by), maxOf(ax, bx), maxOf(ay, by)).wider(half), colour, isBox = true) }
        }
    }

    private fun Area.wider(by: Float) = Area(left - by, top - by, right + by, bottom + by)

    private fun add(area: Area, colour: Int, isBox: Boolean) {
        if (tiles > 0) return // a pattern
        val seen = area.within(clips.last())
        if (seen.width < 0 || seen.height < 0 || !(seen.width + seen.height).isFinite()) return
        if (shapes.size < MAX_SHAPES) shapes += Shape(seen, colour, isBox)
        else shapes[MAX_SHAPES - 1] = Shape(shapes.last().area.with(seen), colour, isBox = false)
    }

    /** One line that goes on without lifting the pen. */
    private class Part(val points: MutableList<Pair<Float, Float>>) {
        var hasCurve = false
        val area get() = Area(points.minOf { it.first }, points.minOf { it.second }, points.maxOf { it.first }, points.maxOf { it.second })
        val isStraight get() = !hasCurve && points.zipWithNext { (ax, ay), (bx, by) -> abs(ax - bx) < 0.1f || abs(ay - by) < 0.1f }.all { it }
    }

    private fun parts(path: Path, ctm: Matrix): List<Part> {
        val parts = mutableListOf<Part>()
        fun placed(x: Float, y: Float) = x * ctm.a + y * ctm.c + ctm.e to x * ctm.b + y * ctm.d + ctm.f
        path.walk(object : PathWalker {
            override fun moveTo(x: Float, y: Float) { parts += Part(mutableListOf(placed(x, y))) }
            override fun lineTo(x: Float, y: Float) { parts.lastOrNull()?.points?.add(placed(x, y)) }
            override fun curveTo(cx1: Float, cy1: Float, cx2: Float, cy2: Float, ex: Float, ey: Float) {
                val part = parts.lastOrNull() ?: return
                part.hasCurve = true
                // The control points can lie far outside; points on the curve don't
                val (start, one, two, end) = listOf(part.points.last(), placed(cx1, cy1), placed(cx2, cy2), placed(ex, ey))
                for (step in 1..8) {
                    val t = step / 8f
                    fun on(a: Float, b: Float, c: Float, d: Float) = (1 - t) * (1 - t) * (1 - t) * a + 3 * (1 - t) * (1 - t) * t * b + 3 * (1 - t) * t * t * c + t * t * t * d
                    part.points += on(start.first, one.first, two.first, end.first) to on(start.second, one.second, two.second, end.second)
                }
            }
            override fun closePath() { parts.lastOrNull()?.run { points += points.first() } }
        })
        return parts
    }

    private fun rgb(color: FloatArray?): Int {
        fun mix(r: Float, g: Float, b: Float) = listOf(r, g, b).fold(0) { all, part -> all shl 8 or (part.coerceIn(0f, 1f) * 255).roundToInt() }
        return when (color?.size) {
            1 -> mix(color[0], color[0], color[0])
            3 -> mix(color[0], color[1], color[2])
            4 -> mix((1 - color[0]) * (1 - color[3]), (1 - color[1]) * (1 - color[3]), (1 - color[2]) * (1 - color[3]))
            else -> 0x808080
        }
    }

    // What is cut off can't be seen
    private fun clip(area: Area) { clips += area.within(clips.last()) }
    override fun clipPath(path: Path, evenOdd: Boolean, ctm: Matrix) = clip(parts(path, ctm).map { it.area }.ifEmpty { listOf(Area(0f, 0f, 0f, 0f)) }.around())
    override fun clipStrokePath(path: Path, stroke: StrokeState, ctm: Matrix) = clip(page)
    override fun clipText(text: Text, ctm: Matrix) = clip(page)
    override fun clipStrokeText(text: Text, stroke: StrokeState, ctm: Matrix) = clip(page)
    override fun clipImageMask(img: Image, ctm: Matrix) = clip(page)
    override fun popClip() { if (clips.size > 1) clips.removeAt(clips.lastIndex) }
    override fun beginMask(area: Rect, luminosity: Boolean, cs: ColorSpace?, bc: FloatArray?, cp: Int) { tiles++ } // what is drawn now only decides what shows of the rest
    override fun endMask() { tiles--; clip(page) }
    override fun beginTile(area: Rect, view: Rect, xstep: Float, ystep: Float, ctm: Matrix, id: Int, doc_id: Int): Int { tiles++; return 0 }
    override fun endTile() { tiles-- }

    override fun close() = Unit
    override fun fillText(text: Text, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) = Unit
    override fun strokeText(text: Text, stroke: StrokeState, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) = Unit
    override fun ignoreText(text: Text, ctm: Matrix) = Unit
    override fun fillShade(shd: Shade, ctm: Matrix, alpha: Float, cp: Int) = Unit
    override fun fillImage(img: Image, ctm: Matrix, alpha: Float, cp: Int) = Unit
    override fun fillImageMask(img: Image, ctm: Matrix, cs: ColorSpace?, color: FloatArray?, alpha: Float, cp: Int) = Unit
    override fun beginGroup(area: Rect, cs: ColorSpace?, isolated: Boolean, knockout: Boolean, blendmode: Int, alpha: Float) = Unit
    override fun endGroup() = Unit
    override fun renderFlags(set: Int, clear: Int) = Unit
    override fun setDefaultColorSpaces(dcs: DefaultColorSpaces?) = Unit
    override fun beginLayer(name: String?) = Unit
    override fun endLayer() = Unit
    override fun beginStructure(standard: Int, raw: String?, idx: Int) = Unit
    override fun endStructure() = Unit
    override fun beginMetatext(meta: Int, text: String?) = Unit
    override fun endMetatext() = Unit
}
