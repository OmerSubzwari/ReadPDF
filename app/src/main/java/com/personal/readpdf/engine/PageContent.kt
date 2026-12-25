package com.personal.readpdf.engine

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile

/** What is on a page, for exporting. Places are in points from the top-left corner of the page as drawn. */
class PageContent(val width: Float, val height: Float, val lines: List<TextLine>, val shapes: List<Shape>, val pictures: List<Picture>)

data class Area(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    val width get() = right - left
    val height get() = bottom - top
    val centreX get() = (left + right) / 2
    val centreY get() = (top + bottom) / 2

    fun contains(x: Float, y: Float) = x in left..right && y in top..bottom
    fun touches(other: Area, within: Float = 0f) =
        left <= other.right + within && other.left <= right + within && top <= other.bottom + within && other.top <= bottom + within
    fun with(other: Area) = Area(minOf(left, other.left), minOf(top, other.top), maxOf(right, other.right), maxOf(bottom, other.bottom))
    fun within(other: Area) = Area(maxOf(left, other.left), maxOf(top, other.top), minOf(right, other.right), minOf(bottom, other.bottom))
}

fun List<Area>.around() = reduce(Area::with)

const val BOLD = 1
const val ITALIC = 2
const val UNDERLINE = 4
const val STRIKEOUT = 8
const val RAISED = 16 // like the 2 in m²
const val LOWERED = 32 // like the 2 in H₂O
const val SERIF = 64
const val MONO = 128

/** [colour] is 0xRRGGBB. */
data class Look(val font: String, val size: Float, val colour: Int, val style: Int) {
    fun has(style: Int) = this.style and style != 0
}

/** Letters in a row that look the same. */
data class Span(val text: String, val look: Look)

/** A piece of a line: MuPDF starts a new one after a wide gap. Not [straight] means turned or written downwards, [isTyped] that it is in a text box on top of the page. */
data class TextLine(val area: Area, val baseline: Float, val straight: Boolean, val spans: List<Span>, val isTyped: Boolean = false) {
    val text get() = spans.joinToString("") { it.text }
}

/** A filled box or a straight line if [isBox], otherwise something drawn that fits in [area]. */
data class Shape(val area: Area, val colour: Int, val isBox: Boolean)

/** [read] gives a JPEG if [isPhoto], otherwise a PNG. */
class Picture(val area: Area, val isPhoto: Boolean, val read: () -> ByteArray)

private const val START = 0x52504331
private const val MOST = 1_000_000 // of anything on one page

fun PageContent.writeTo(out: DataOutputStream) {
    fun write(area: Area) = area.run { out.writeFloat(left); out.writeFloat(top); out.writeFloat(right); out.writeFloat(bottom) }
    out.writeInt(START)
    out.writeFloat(width)
    out.writeFloat(height)
    out.writeInt(lines.size)
    for (line in lines) {
        write(line.area)
        out.writeFloat(line.baseline)
        out.writeBoolean(line.straight)
        out.writeBoolean(line.isTyped)
        out.writeInt(line.spans.size)
        for ((text, look) in line.spans) {
            out.writeUTF(text)
            out.writeUTF(look.font)
            out.writeFloat(look.size)
            out.writeInt(look.colour)
            out.writeInt(look.style)
        }
    }
    out.writeInt(shapes.size)
    for (shape in shapes) {
        write(shape.area)
        out.writeInt(shape.colour)
        out.writeBoolean(shape.isBox)
    }
    out.writeInt(pictures.size)
    for (picture in pictures) {
        val bytes = picture.read() // one at a time, because together they can be large
        write(picture.area)
        out.writeBoolean(picture.isPhoto)
        out.writeInt(bytes.size)
        out.write(bytes)
    }
}

/** Pictures are only read when they are needed, so [file] has to stay until then. */
fun readPageContent(file: File): PageContent {
    val counting = Counting(file.inputStream().buffered())
    return DataInputStream(counting).use { input ->
        fun number() = input.readFloat().also { if (!it.isFinite()) throw IOException("Not a number") }
        fun area() = Area(number(), number(), number(), number())
        fun <T> list(one: () -> T): List<T> {
            val count = input.readInt()
            if (count !in 0..MOST) throw IOException("Impossible count")
            return ArrayList<T>().apply { repeat(count) { add(one()) } }
        }
        if (input.readInt() != START) throw IOException("Not what is on a page")
        val (width, height) = number() to number()
        val lines = list {
            val (area, baseline) = area() to number()
            val (straight, isTyped) = input.readBoolean() to input.readBoolean()
            TextLine(area, baseline, straight, list { Span(input.readUTF(), Look(input.readUTF(), number(), input.readInt(), input.readInt())) }, isTyped)
        }
        val shapes = list { Shape(area(), input.readInt(), input.readBoolean()) }
        val pictures = list {
            val (area, isPhoto) = area() to input.readBoolean()
            val size = input.readInt()
            val start = counting.count
            if (size < 0 || start + size > file.length()) throw IOException("The picture isn't complete")
            input.skipNBytesOf(size)
            Picture(area, isPhoto) { ByteArray(size).also { bytes -> RandomAccessFile(file, "r").use { it.seek(start); it.readFully(bytes) } } }
        }
        PageContent(width, height, lines, shapes, pictures)
    }
}

private fun DataInputStream.skipNBytesOf(size: Int) {
    var left = size
    while (left > 0) left -= skipBytes(left).also { if (it <= 0) throw IOException("The file ends too early") }
}

private class Counting(input: InputStream) : FilterInputStream(input) {
    var count = 0L
        private set

    override fun read() = super.read().also { if (it >= 0) count++ }
    override fun read(bytes: ByteArray, from: Int, size: Int) = super.read(bytes, from, size).also { if (it > 0) count += it }
    override fun skip(size: Long) = super.skip(size).also { count += it }
}
