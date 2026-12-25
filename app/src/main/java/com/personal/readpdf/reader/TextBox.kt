package com.personal.readpdf.reader

import android.graphics.Paint
import android.graphics.Typeface
import android.text.StaticLayout
import android.text.TextPaint
import com.personal.readpdf.engine.NOTE_PICTURE
import com.personal.readpdf.engine.NOTE_TEXT
import com.personal.readpdf.engine.Note
import com.personal.readpdf.engine.PageSize
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

private const val EDGE = 2f // points around the text
private const val ROOM = 1.08f // MuPDF's letters are a little wider than Android's
private const val SMALLEST = 24f
private const val PICTURE_WIDTH = 150f

/** Something with a frame that can be moved. */
val Note.isBox get() = kind == NOTE_TEXT || kind == NOTE_PICTURE

/** The space that text takes in a box: as wide as its longest line, or [width] if that is less. */
private fun measure(text: String, size: Float, width: Float): Pair<Float, Float> {
    val scale = 10 // Android measures whole pixels
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF; textSize = size * scale }
    val available = (width - 2 * EDGE) / ROOM
    val longest = text.lines().maxOf { paint.measureText(it) } / scale
    val lines = StaticLayout.Builder.obtain(text, 0, text.length, paint, ceil(available * scale).toInt().coerceAtLeast(1)).build().lineCount
    return min(width, ceil(longest * ROOM + 2 * EDGE + 1)) to lines * size * 1.2f + size * 0.4f + 2 * EDGE
}

fun newTextBox(at: PagePoint, text: String, colour: Int, size: Float, page: PageSize) = newNote(NOTE_TEXT, at.page, colour, text = text).apply {
    width = size
    left = at.x
    top = (at.y - size * 0.7f).coerceAtLeast(0f)
    fitText(page, anew = true)
}

/** Up to the edge of the page, or half a page if it is close to the edge. */
private fun Note.roomFor(page: PageSize) = max(page.width - left, page.width / 2)

/** As high as its text needs. With [anew] also as wide, because the text or its size is different. */
fun Note.fitText(page: PageSize, anew: Boolean): Note = apply {
    val (wide, high) = measure(text, width, if (anew) roomFor(page) else right - left)
    if (anew) right = left + wide
    bottom = top + high
    keepOn(page)
}

/** Moved by [dx] and [dy], and [wider] on the right. Pictures keep their shape. */
fun Note.placed(dx: Float, dy: Float, wider: Float, page: PageSize): Note = copy().also { new ->
    val shape = (bottom - top) / (right - left)
    val wide = (right - left + wider).coerceIn(SMALLEST, max(SMALLEST, page.width - left))
    new.left = left + dx
    new.top = top + dy
    new.right = new.left + wide
    new.bottom = new.top + if (kind == NOTE_PICTURE) wide * shape else bottom - top
    if (kind == NOTE_TEXT && wider != 0f) new.fitText(page, anew = false) else new.keepOn(page)
}

fun newPicture(at: PagePoint, shape: Float, page: PageSize) = newNote(NOTE_PICTURE, at.page, 0).apply {
    val wide = min(PICTURE_WIDTH, page.width / 2)
    left = at.x - wide / 2
    top = at.y - wide * shape / 2
    right = left + wide
    bottom = top + wide * shape
    keepOn(page)
}

private fun Note.keepOn(page: PageSize) {
    val dx = left.coerceIn(0f, max(0f, page.width - (right - left))) - left
    val dy = top.coerceIn(0f, max(0f, page.height - (bottom - top))) - top
    left += dx; right += dx; top += dy; bottom += dy
}
