package com.personal.readpdf.engine

import kotlin.math.abs

/**
 * Finds the printed part of a page in a small picture of it: left, top, right, bottom as a share of the page.
 * It works on pictures, so scans work like any other page. A blank page counts as fully printed.
 */
fun contentBox(pixels: IntArray, width: Int, height: Int): FloatArray {
    val green = IntArray(pixels.size) { pixels[it] shr 8 and 0xFF } // stands in for brightness
    val paper = paperBrightness(green, width, height)
    val inRow = IntArray(height)
    val inColumn = IntArray(width)
    for (y in 0 until height) for (x in 0 until width) if (abs(green[y * width + x] - paper) > 40) {
        inRow[y]++
        inColumn[x]++
    }
    // More than 1 % of a row or column, so that dust in a scan doesn't count
    val rows = inRow.indices.filter { inRow[it] * 100 > width }
    val columns = inColumn.indices.filter { inColumn[it] * 100 > height }
    if (rows.isEmpty() || columns.isEmpty()) return floatArrayOf(0f, 0f, 1f, 1f)
    fun share(at: Int, of: Int, space: Float) = (at.toFloat() / of + space).coerceIn(0f, 1f)
    return floatArrayOf(
        share(columns.first(), width, -0.02f), share(rows.first(), height, -0.02f),
        share(columns.last() + 1, width, 0.02f), share(rows.last() + 1, height, 0.02f),
    )
}

/** The most common brightness along the page's edge, in steps of 16. */
private fun paperBrightness(green: IntArray, width: Int, height: Int): Int {
    val edge = (0 until width).flatMap { listOf(it, (height - 1) * width + it) } + (0 until height).flatMap { listOf(it * width, it * width + width - 1) }
    return edge.map { green[it] }.groupBy { it / 16 }.values.maxBy { it.size }.average().toInt()
}

/** The width that shows the text of all these pages. Full-page pictures such as covers are left out. Null if none have margins. */
fun commonTextWidth(boxes: List<FloatArray>): ClosedFloatingPointRange<Float>? {
    val withMargins = boxes.filter { it[2] - it[0] < 0.95f }
    if (withMargins.isEmpty()) return null
    return withMargins.minOf { it[0] }..withMargins.maxOf { it[2] }
}
