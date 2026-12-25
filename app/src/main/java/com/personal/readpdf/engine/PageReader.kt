package com.personal.readpdf.engine

import android.graphics.Bitmap
import com.artifex.mupdf.fitz.ColorSpace
import com.artifex.mupdf.fitz.DisplayList
import com.artifex.mupdf.fitz.DisplayListDevice
import com.artifex.mupdf.fitz.Font
import com.artifex.mupdf.fitz.Image
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.Page
import com.artifex.mupdf.fitz.Point
import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.Rect
import com.artifex.mupdf.fitz.StructuredText
import com.artifex.mupdf.fitz.StructuredTextWalker
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val PIXELS_PER_POINT = 200 / 72f
private const val MAX_PICTURE_PIXELS = 16_000_000
private const val LARGE_PNG_PIXELS = 250_000
private const val MAX_IMAGES = 1000

// What MuPDF says about a letter (FZ_STEXT_...)
private const val STRUCK_OUT = 1
private const val UNDERLINED = 2
private const val LOOKS_BOLD = 8

private const val SAME_SPOT = 0.1f // of the size of a letter

/** Collects what is on a page, for exporting. */
internal class PageReader(private val page: Page, private val withPictures: Boolean) {
    private val lines = mutableListOf<TextLine>()
    private val images = mutableListOf<PlacedImage>()

    fun read(): PageContent {
        val bounds = page.bounds
        val text = Collector(isTyped = false)
        read(page.toStructuredText(if (withPictures) "preserve-images,collect-styles,clip" else "collect-styles,clip"), text)
        if (text.hasShapes) {
            // Looking for styles, MuPDF leaves out letters that have a shape of several letters beside them. So only the styles count
            lines.clear()
            read(page.toStructuredText("clip"), Collector(isTyped = false, styles = text.seen))
        }
        // Text boxes and filled-in fields aren't part of the page's own text
        readOnTop(bounds, areTyped = true) { page.runPageAnnots(it, Matrix(), null) }
        readOnTop(bounds, areTyped = false) { page.runPageWidgets(it, Matrix(), null) }
        val shapes = ShapeCollector(bounds.toArea()).run {
            page.runPageContents(this, Matrix(), null)
            close()
            destroy()
            shapes
        }
        return PageContent(bounds.x1 - bounds.x0, bounds.y1 - bounds.y0, lines, shapes, joined(images).map(::picture))
    }

    /** Where its pictures are. */
    fun pictureAreas(): List<Area> {
        read(page.toStructuredText("preserve-images,clip"), Collector(isTyped = false))
        return joined(images).map { parts -> parts.map { it.area }.around() }
    }

    private fun readOnTop(bounds: Rect, areTyped: Boolean, draw: (DisplayListDevice) -> Unit) {
        val list = DisplayList(bounds)
        val device = DisplayListDevice(list)
        try {
            draw(device)
            device.close()
            read(list.toStructuredText(), Collector(areTyped))
        } finally {
            device.destroy()
            list.destroy()
        }
    }

    private fun read(text: StructuredText, into: Collector) = try {
        text.walk(into)
    } finally {
        text.destroy()
    }

    private class PlacedImage(val area: Area, val transform: Matrix, val image: Image)

    /** Some programs cut a picture into strips, or put layers on top of each other. */
    private fun joined(images: List<PlacedImage>): List<List<PlacedImage>> {
        val groups = mutableListOf<MutableList<PlacedImage>>()
        for (image in images.take(MAX_IMAGES)) {
            val fitting = groups.filter { group -> belongTogether(group.map { it.area }.around(), image.area) }
            groups.removeAll(fitting)
            groups += (fitting.flatten() + image).toMutableList()
        }
        return groups.filter { group -> group.map { it.area }.around().run { width >= 1 && height >= 1 } }
    }

    private fun belongTogether(a: Area, b: Area): Boolean {
        fun same(x: Float, y: Float) = abs(x - y) < 1
        if (!a.touches(b, within = 1f)) return false
        val shared = a.within(b).run { maxOf(0f, width) * maxOf(0f, height) }
        val smaller = minOf(a.width * a.height, b.width * b.height)
        return same(a.left, b.left) && same(a.right, b.right) || same(a.top, b.top) && same(a.bottom, b.bottom) || shared > smaller * 0.9f
    }

    private fun picture(images: List<PlacedImage>): Picture {
        val area = images.map { it.area }.around()
        // No more pixels than it has, no more than are useful on paper
        val sharpest = images.maxOf { it.image.width / hypot(it.transform.a, it.transform.b).coerceAtLeast(0.01f) }
        val scale = sharpest.coerceIn(0.5f, PIXELS_PER_POINT)
        val width = ceil(area.width * scale).toInt().coerceIn(1, 4000)
        val height = ceil(area.height * scale).toInt().coerceIn(1, MAX_PICTURE_PIXELS / width)
        val isPhoto = width * height > LARGE_PNG_PIXELS
        return Picture(area, isPhoto) {
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val device = AndroidDrawDevice(bitmap)
            try {
                for (one in images) {
                    val (x, y) = width / area.width to height / area.height
                    val place = one.transform.run { Matrix(a * x, b * y, c * x, d * y, (e - area.left) * x, (f - area.top) * y) }
                    if (one.image.imageMask) device.fillImageMask(one.image, place, ColorSpace.DeviceGray, floatArrayOf(0f), 1f, 0)
                    else device.fillImage(one.image, place, 1f, 0)
                }
                device.close()
            } finally {
                device.destroy()
            }
            ByteArrayOutputStream().also {
                bitmap.compress(if (isPhoto) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 90, it)
                bitmap.recycle()
            }.toByteArray()
        }
    }

    private class Letter(val code: Int, val x: Float, val y: Float, val look: Look, val flags: Int, val box: FloatArray)

    /** Letters by where they are. */
    private class Places {
        private val letters = HashMap<Int, MutableList<Letter>>()

        fun add(letter: Letter) {
            letters.getOrPut(letter.code) { mutableListOf() } += letter
        }

        fun at(code: Int, x: Float, y: Float, size: Float): Letter? = letters[code]?.firstOrNull { hypot(it.x - x, it.y - y) < SAME_SPOT * size }
    }

    /** With [styles], the text was read without looking for them, and they come from there. */
    private inner class Collector(private val isTyped: Boolean, private val styles: Places? = null) : StructuredTextWalker {
        /** Whether there are shapes that stand for several letters in the wrong order. */
        var hasShapes = false
            private set
        val seen = Places()
        private val letters = mutableListOf<Letter>()
        private var area = Area(0f, 0f, 0f, 0f)
        private var straight = true

        override fun onImageBlock(bbox: Rect, transform: Matrix, image: Image) {
            images += PlacedImage(bbox.toArea(), transform, image)
        }

        override fun beginLine(bbox: Rect, wmode: Int, dir: Point) {
            letters.clear()
            area = bbox.toArea()
            straight = wmode == 0 && dir.x > 0.99f
        }

        override fun onChar(c: Int, origin: Point, font: Font, size: Float, q: Quad, argb: Int, flags: Int, bidi: Int) {
            if (!Character.isValidCodePoint(c)) return
            val before = letters.lastOrNull()
            val style = if (styles == null) flags else (styles.at(c, origin.x, origin.y, size) ?: before)?.flags ?: 0
            // A space looks like the word before it, so it doesn't cut the text into more pieces
            val look = before?.look?.takeIf { Character.isWhitespace(c) && it.size >= size - 0.1f }
            letters += Letter(c, origin.x, if (look != null) before.y else origin.y, look ?: look(font, size, argb, style), style, arrayOf(q).toNumbers())
        }

        private fun look(font: Font, size: Float, argb: Int, flags: Int): Look {
            val name = font.name.orEmpty().substringAfter('+')
            var style = 0
            if (font.isBold || flags and LOOKS_BOLD != 0 || name.contains("bold", ignoreCase = true)) style = style or BOLD
            if (font.isItalic || name.contains("italic", ignoreCase = true) || name.contains("oblique", ignoreCase = true)) style = style or ITALIC
            if (flags and UNDERLINED != 0) style = style or UNDERLINE
            if (flags and STRUCK_OUT != 0) style = style or STRIKEOUT
            if (font.isSerif) style = style or SERIF
            if (font.isMono) style = style or MONO
            return Look(name.take(100), (size * 10).roundToInt() / 10f, argb and 0xffffff, style)
        }

        override fun endLine() {
            if (letters.isEmpty()) return
            arrange()
            if (letters.isEmpty()) return
            val size = letters.groupingBy { it.look.size }.eachCount().maxBy { it.value }.key
            val baseline = letters.filter { it.look.size == size }.groupingBy { it.y }.eachCount().maxBy { it.value }.key
            val spans = mutableListOf<Pair<Look, StringBuilder>>()
            for (letter in letters) {
                val look = if (straight) letter.look.beside(size, letter.y - baseline) else letter.look
                if (spans.lastOrNull()?.first != look) spans += look to StringBuilder()
                spans.last().second.appendCodePoint(letter.code)
            }
            lines += TextLine(area, baseline, straight, spans.map { (look, text) -> Span(text.toString(), look) }, isTyped)
        }

        /** Puts the letters of each shape in reading order. */
        private fun arrange() {
            val shapes = turnedShapes(letters.size, { letters[it].code }) { letters[it].box }
            if (shapes.isNotEmpty()) hasShapes = true
            val doubled = mutableListOf<IntRange>()
            var next = 0
            for (shape in shapes + listOf(letters.size..letters.size)) {
                for (at in next until shape.first) if (isDoubled(letters[at])) doubled += at..at
                next = shape.last + 1
                val whole = letters.getOrNull(shape.last) ?: break
                if (isDoubled(whole)) doubled += shape
                val turned = shape.reversed().map { letters[it].run { Letter(code, x, whole.y, whole.look, whole.flags, box) } }
                for (at in shape) letters[at] = turned[at - shape.first]
            }
            for (range in doubled.asReversed()) letters.subList(range.first, range.last + 1).clear()
        }

        /** Some programs print a letter twice to make it bold. MuPDF leaves out the second one only when it looks for styles. */
        private fun isDoubled(letter: Letter): Boolean {
            if (styles != null && !Character.isWhitespace(letter.code) && seen.at(letter.code, letter.x, letter.y, letter.look.size) != null) return true
            seen.add(letter)
            return false
        }

        private fun Look.beside(lineSize: Float, down: Float) = when {
            size > lineSize * 0.85f -> this
            down < -0.1f * lineSize -> copy(size = lineSize, style = style or RAISED)
            down > 0.05f * lineSize -> copy(size = lineSize, style = style or LOWERED)
            else -> this
        }

        override fun beginTextBlock(bbox: Rect, flags: Int) = Unit
        override fun endTextBlock() = Unit
        override fun beginStruct(standard: String?, raw: String?, index: Int) = Unit
        override fun endStruct() = Unit
        override fun onVector(bbox: Rect, info: StructuredTextWalker.VectorInfo, argb: Int) = Unit
    }
}

internal fun Rect.toArea() = Area(x0, y0, x1, y1)
