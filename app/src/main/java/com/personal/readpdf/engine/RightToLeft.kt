package com.personal.readpdf.engine

import kotlin.math.hypot

private const val HAS_NO_WIDTH = 0.05f
private const val IS_THERE = 0.3f

internal fun isRightToLeft(code: Int): Boolean =
    Character.getDirectionality(code).let { it == Character.DIRECTIONALITY_RIGHT_TO_LEFT || it == Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC }

/**
 * The places in a line where one shape of the font stands for several letters that are in the wrong order. Most fonts for
 * Urdu have such shapes. Programs write a line from left to right, and MuPDF turns right-to-left text around as a whole,
 * also the letters inside a shape. MuPDF gives all its width to its first letter and puts the others at the right edge
 * of that one, so after the turning they come just before it.
 */
internal fun turnedShapes(size: Int, code: (Int) -> Int, box: (Int) -> FloatArray): List<IntRange> = buildList {
    fun hasNoWidth(at: Int) = box(at).let { hypot(it[2] - it[0], it[3] - it[1]) < HAS_NO_WIDTH }
    fun isSign(at: Int) = code(at) in 0x653..0x655 // madda and hamza, which can be a letter together with an alef
    var at = 0
    while (at < size) {
        var first = at
        while (at < size && (isRightToLeft(code(at)) || isSign(at)) && hasNoWidth(at)) at++
        if (at == first) {
            at++
            continue
        }
        if (first > 0 && isRightToLeft(code(first - 1))) while (first < at && isSign(first)) first++ // it belongs to the letter before it
        if (at == size || first == at || !isRightToLeft(code(at)) || hasNoWidth(at)) continue
        val shape = box(at)
        if ((first until at).all { box(it).let { zero -> hypot(zero[0] - shape[2], zero[1] - shape[3]) < IS_THERE } }) add(first..at)
        at++
    }
}

/** The letters of one line. Each letter of a shape gets a part of it, or only one of them could be selected. */
internal fun inReadingOrder(line: List<Letter>): List<Letter> {
    val result = line.toMutableList()
    for (range in turnedShapes(line.size, { line[it].code }) { line[it].box }) {
        val shape = line[range.last].box
        val count = range.last - range.first + 1
        fun part(number: Int, from: Int): Float = shape[from + 2] + (shape[from] - shape[from + 2]) * number / count // from the right
        for (number in 0 until count) {
            val box = floatArrayOf(part(number + 1, 0), part(number + 1, 1), part(number, 0), part(number, 1), part(number + 1, 4), part(number + 1, 5), part(number, 4), part(number, 5))
            result[range.first + number] = Letter(line[range.last - number].code, box, line[range.last].line)
        }
    }
    return result
}
