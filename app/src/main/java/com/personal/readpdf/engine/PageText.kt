package com.personal.readpdf.engine

import com.artifex.mupdf.fitz.Quad
import com.artifex.mupdf.fitz.StructuredText
import java.text.Normalizer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/** [box] has eight numbers: upper left, upper right, lower left and lower right corner, seen in the text's own direction. */
internal class Letter(val code: Int, val box: FloatArray, val line: Int) {
    val x get() = (box[0] + box[6]) / 2
    val y get() = (box[1] + box[7]) / 2
    val isRightToLeft get() = isRightToLeft(code)
}

/**
 * Selected text. [a] and [b] belong to the two points it was selected with: the outer corner where a handle
 * goes, then the middle of the letter, both as x and y. [aIsFirst] is false if b comes earlier in the text.
 */
internal class SelectedText(val text: String, val quads: FloatArray, val a: FloatArray, val b: FloatArray, val aIsFirst: Boolean)

/** The letters of a page in reading order. */
internal class PageText(private val letters: List<Letter>) {
    private val starts = IntArray(letters.size + 1) // where each letter is in the text
    private val text = buildString {
        letters.forEachIndexed { at, letter ->
            if (at > 0 && letters[at - 1].line != letter.line) append('\n')
            starts[at] = length
            appendCodePoint(letter.code)
        }
        starts[letters.size] = length
    }

    fun isBlank() = text.isBlank()

    /** Whether there are only a few words at the top or bottom of the page, like those that scanning apps add. */
    fun isOnlyAtTheEdge(height: Float): Boolean {
        val seen = letters.filter { !Character.isWhitespace(it.code) }
        return seen.size <= 100 && seen.all { it.y < height * 0.12f || it.y > height * 0.88f }
    }

    /** The text in [boxes] on one line. */
    fun textIn(boxes: FloatArray): String {
        val inside = letters.indices.filter { at -> (boxes.indices step 8).any { Frame(boxes, it).distance(letters[at].x, letters[at].y) == 0f } }
        return buildString {
            inside.forEachIndexed { index, at ->
                if (index > 0 && letters[inside[index - 1]].line != letters[at].line) append(' ')
                appendCodePoint(letters[at].code)
            }
        }.replace(Regex("\\s+"), " ").trim()
    }

    /**
     * The lines of [words] in [area], or nothing if they aren't there. If they are there more than once, the ones after
     * about [share] of the text are meant. The words can come from [com.personal.readpdf.export.layOut], which joins what a hyphen
     * cut in two and leaves some things out, so only letters are compared, and the beginning and the end are enough.
     */
    fun locate(words: String, area: Area, share: Float): FloatArray {
        val wanted = lettersOnly(words)
        if (wanted.isEmpty()) return FloatArray(0)
        val from = mutableListOf<Int>() // which letter of the page each one of the text is
        val text = buildString {
            letters.forEachIndexed { at, letter ->
                if (!area.contains(letter.x, letter.y)) return@forEachIndexed
                val plain = lettersOnly(String(Character.toChars(letter.code)))
                append(plain)
                repeat(plain.length) { from += at }
            }
        }
        fun nearest(part: String, to: Float): Int? = generateSequence(text.indexOf(part)) { text.indexOf(part, it + 1) }.takeWhile { it >= 0 }.minByOrNull { abs(it - to) }
        nearest(wanted, share * text.length)?.let { return boxes(withPoints(from[it]..from[it + wanted.length - 1])) }
        for (edge in listOf(12, 8, 5)) if (wanted.length >= 2 * edge) {
            val start = nearest(wanted.take(edge), share * text.length) ?: continue
            val end = (nearest(wanted.takeLast(edge), start + wanted.length - edge.toFloat()) ?: continue) + edge
            if (end - start > wanted.length * 0.8f && end - start < wanted.length * 1.3f + 20) return boxes(withPoints(from[start]..from[end - 1]))
        }
        return FloatArray(0)
    }

    /** With the quotes before and the points after it. */
    private fun withPoints(range: IntRange): IntRange {
        fun isPoint(at: Int, beside: Int) = letters.getOrNull(at)?.let { it.line == letters[beside].line && !Character.isLetterOrDigit(it.code) && !Character.isWhitespace(it.code) && !Character.isSpaceChar(it.code) } ?: false
        var (first, last) = range.first to range.last
        while (isPoint(first - 1, first)) first--
        while (isPoint(last + 1, last)) last++
        return first..last
    }

    /**
     * The places of [query], line by line. For right-to-left text, because MuPDF would look for it in the order that
     * [turnedShapes] corrects. Like there, marks don't count.
     */
    fun find(query: String): List<FloatArray> {
        val wanted = withoutMarks(query).replace(Regex("\\s+"), " ").trim()
        if (wanted.isEmpty()) return emptyList()
        val from = mutableListOf<Int>() // which letter of the page each one of the text is
        val text = buildString {
            fun add(part: String, at: Int) { append(part); repeat(part.length) { from += at } }
            letters.forEachIndexed { at, letter ->
                val isSpace = Character.isWhitespace(letter.code) || Character.isSpaceChar(letter.code)
                if ((isSpace || at > 0 && letters[at - 1].line != letter.line) && !endsWith(' ')) add(" ", at)
                if (!isSpace) add(withoutMarks(String(Character.toChars(letter.code))).filterNot { it.isWhitespace() }, at)
            }
        }
        return generateSequence(text.indexOf(wanted)) { text.indexOf(wanted, it + wanted.length) }.takeWhile { it >= 0 }.map { boxes(from[it]..from[it + wanted.length - 1]) }.toList()
    }

    /** The text in [range], without the line break after it. */
    private fun textOf(range: IntRange) = text.substring(starts[range.first], endOf(range))
    private fun endOf(range: IntRange) = starts[range.last] + Character.charCount(letters[range.last].code)

    /**
     * The text in and around a match for [query] that covers [boxes]. The same place can also hold other text,
     * for example hidden under a white box, so this looks for the letters in a row that contain the query.
     */
    fun snippet(boxes: FloatArray, query: String): Snippet {
        val rows = mutableListOf<IntRange>()
        for (at in letters.indices) {
            if ((boxes.indices step 8).none { Frame(boxes, it).distance(letters[at].x, letters[at].y) == 0f }) continue
            val row = rows.lastOrNull()
            if (row != null && at - row.last <= 3) rows[rows.lastIndex] = row.first..at // a hyphen or space can be missing
            else rows += at..at
        }
        val row = rows.find { lettersOnly(textOf(it)).contains(lettersOnly(query)) }
            ?: rows.maxByOrNull { it.last - it.first }
            ?: return Snippet("", query, "")
        return snippet(text, starts[row.first], endOf(row))
    }

    /**
     * The text between the letters nearest to two points. MuPDF can do this too, but it assumes that text runs
     * from left to right and loses the first letter of Arabic words.
     */
    fun select(ax: Float, ay: Float, bx: Float, by: Float, wholeWords: Boolean): SelectedText? {
        val a = nearest(ax, ay, skipSpaces = wholeWords) ?: return null
        val b = nearest(bx, by, skipSpaces = wholeWords) ?: return null
        var range = minOf(a, b)..maxOf(a, b)
        if (wholeWords) range = wordAt(range.first).first..wordAt(range.last).last
        val start = letters[range.first].run { grip(atRight = isRightToLeft) }
        val end = letters[range.last].run { grip(atRight = !isRightToLeft) }
        return SelectedText(textOf(range), boxes(range), if (a <= b) start else end, if (a <= b) end else start, a <= b)
    }

    private fun Letter.grip(atRight: Boolean) = if (atRight) floatArrayOf(box[6], box[7], x, y) else floatArrayOf(box[4], box[5], x, y)

    private fun nearest(x: Float, y: Float, skipSpaces: Boolean): Int? = letters.indices
        .filter { !skipSpaces || !Character.isWhitespace(letters[it].code) && !Character.isSpaceChar(letters[it].code) }
        .minByOrNull { Frame(letters[it].box).distance(x, y) }

    private fun wordAt(at: Int): IntRange {
        if (!isInWord(at)) return at..at
        var first = at
        var last = at
        while (first > 0 && letters[first - 1].line == letters[at].line && isInWord(first - 1)) first--
        while (last < letters.lastIndex && letters[last + 1].line == letters[at].line && isInWord(last + 1)) last++
        return first..last
    }

    private fun isInWord(at: Int): Boolean {
        val code = letters[at].code
        if (code == '\''.code || code == '’'.code) return isLetter(at - 1) && isLetter(at + 1) // as in "don't"
        return Character.isLetterOrDigit(code) || Character.getType(code) == Character.NON_SPACING_MARK.toInt()
    }

    private fun isLetter(at: Int) = letters.getOrNull(at)?.let { Character.isLetter(it.code) } ?: false

    /** One box for each line. */
    private fun boxes(range: IntRange): FloatArray = range.groupBy { letters[it].line }.values
        .map { line -> Frame(letters[line.first()].box).around(line.map { letters[it].box }) }
        .fold(FloatArray(0)) { all, box -> all + box }
}

/** Measures along a line of text and down from it, whichever way the text is turned. */
private class Frame(private val box: FloatArray, private val at: Int = 0) {
    private val width = length(box[at + 2] - box[at], box[at + 3] - box[at + 1])
    private val height = length(box[at + 4] - box[at], box[at + 5] - box[at + 1])
    private val alongX = if (width > 0) (box[at + 2] - box[at]) / width else 1f
    private val alongY = if (width > 0) (box[at + 3] - box[at + 1]) / width else 0f
    private val downX = if (height > 0) (box[at + 4] - box[at]) / height else -alongY
    private val downY = if (height > 0) (box[at + 5] - box[at + 1]) / height else alongX

    private fun along(x: Float, y: Float) = (x - box[at]) * alongX + (y - box[at + 1]) * alongY
    private fun down(x: Float, y: Float) = (x - box[at]) * downX + (y - box[at + 1]) * downY

    /** 0 inside the box. Being on another line counts for more than being further along the same line. */
    fun distance(x: Float, y: Float): Float {
        val along = along(x, y).let { max(0f, max(-it, it - width)) }
        val down = down(x, y).let { max(0f, max(-it, it - height)) }
        return length(along, down * 8)
    }

    /** The smallest box in this direction that holds all [boxes]. */
    fun around(boxes: List<FloatArray>): FloatArray {
        val corners = boxes.flatMap { box -> (0 until 8 step 2).map { box[it] to box[it + 1] } }
        val along = corners.map { (x, y) -> along(x, y) }
        val down = corners.map { (x, y) -> down(x, y) }
        val result = FloatArray(8)
        listOf(along.min() to down.min(), along.max() to down.min(), along.min() to down.max(), along.max() to down.max())
            .forEachIndexed { index, (a, d) ->
                result[index * 2] = box[at] + a * alongX + d * downX
                result[index * 2 + 1] = box[at + 1] + a * alongY + d * downY
            }
        return result
    }

    private fun length(x: Float, y: Float) = sqrt(x * x + y * y)
}

private val marks = Regex("[\\p{Mn}\u0640]") // and the stroke that only makes a word longer
private fun withoutMarks(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(marks, "").lowercase()

private val notLetters = Regex("[^\\p{L}\\p{N}]")
private fun lettersOnly(text: String) = Normalizer.normalize(text, Normalizer.Form.NFKD).replace(notLetters, "").lowercase()

internal fun readLetters(page: StructuredText): List<Letter> = buildList {
    var number = 0
    for (block in page.blocks) for (line in block.lines ?: continue) {
        addAll(inReadingOrder(line.chars.map { Letter(it.c, arrayOf(it.quad).toNumbers(), number) }))
        number++
    }
}

internal fun Array<Quad>.toNumbers() = FloatArray(size * 8).also { all ->
    forEachIndexed { index, it ->
        floatArrayOf(it.ul_x, it.ul_y, it.ur_x, it.ur_y, it.ll_x, it.ll_y, it.lr_x, it.lr_y).copyInto(all, index * 8)
    }
}
