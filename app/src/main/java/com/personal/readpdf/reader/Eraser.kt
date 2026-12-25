package com.personal.readpdf.reader

import kotlin.math.ceil
import kotlin.math.hypot

/** The strokes of a drawing: x and y of all points, and how many points each stroke has. */
class Strokes(val points: FloatArray, val sizes: IntArray)

/** What is left of a drawing where an eraser of this [radius] went along [path]. Null if it touched nothing. */
fun erase(drawing: Strokes, path: FloatArray, radius: Float): Strokes? {
    val left = mutableListOf<List<Float>>()
    var touched = false
    var start = 0
    for (size in drawing.sizes) {
        val stroke = drawing.points.copyOfRange(start * 2, (start + size) * 2)
        start += size
        val parts = splitStroke(stroke, path, radius)
        if (parts == null) left += stroke.toList() else {
            touched = true
            left += parts
        }
    }
    return if (touched) Strokes(left.flatten().toFloatArray(), IntArray(left.size) { left[it].size / 2 }) else null
}

/** The parts outside the path, or null if all of it is outside. */
private fun splitStroke(stroke: FloatArray, path: FloatArray, radius: Float): List<List<Float>>? {
    fun isErased(x: Float, y: Float) = distance(x, y, path) <= radius
    val parts = mutableListOf(mutableListOf<Float>())
    var touched = false
    fun visit(x: Float, y: Float) {
        if (isErased(x, y)) {
            touched = true
            if (parts.last().isNotEmpty()) parts += mutableListOf<Float>()
        } else parts.last() += listOf(x, y)
    }
    visit(stroke[0], stroke[1])
    for (at in 2 until stroke.size step 2) {
        val fromX = stroke[at - 2]
        val fromY = stroke[at - 1]
        // A long line has points only at its ends, so it is looked at in small steps
        val steps = ceil(hypot(stroke[at] - fromX, stroke[at + 1] - fromY) / (radius / 2)).toInt().coerceAtLeast(1)
        val between = (1 until steps).map { step -> fromX + (stroke[at] - fromX) * step / steps to fromY + (stroke[at + 1] - fromY) * step / steps }
        if (between.any { (x, y) -> isErased(x, y) }) between.forEach { (x, y) -> visit(x, y) }
        visit(stroke[at], stroke[at + 1])
    }
    return if (touched) parts.filter { it.size >= 4 } else null
}

private fun distance(x: Float, y: Float, path: FloatArray): Float {
    if (path.size == 2) return hypot(x - path[0], y - path[1])
    return (2 until path.size step 2).minOf { at ->
        val (ax, ay) = path[at - 2] to path[at - 1]
        val (dx, dy) = path[at] - ax to path[at + 1] - ay
        val length = dx * dx + dy * dy
        val along = if (length == 0f) 0f else (((x - ax) * dx + (y - ay) * dy) / length).coerceIn(0f, 1f)
        hypot(x - ax - along * dx, y - ay - along * dy)
    }
}
