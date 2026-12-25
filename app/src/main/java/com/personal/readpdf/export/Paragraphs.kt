package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.BOLD
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.Span
import kotlin.math.abs

/** [area] is where it was on the page. Text has some [room] at the end of its last line, and its first word is [firstWord] wide. */
internal class Placed(val block: Block, val area: Area, val room: Float = 0f, val firstWord: Float = 0f) {
    val top get() = area.top
    val bottom get() = area.bottom
}

private val BULLET = Regex("^([•●▪■‣·➢➤◦○\uE000-\uF8FF])\\s*(?=.)")
private val INNER_BULLETS = setOf("◦", "○")
private val TYPED_MARK = Regex("^(\\(?(?:\\d{1,3}|[a-zA-Z]|[ivxIVX]{1,4})[.)]|\\[\\d{1,3}]|[-–—*□✓✔])[\\s\\t]+(?=\\S)")

private val ONLY_NUMBERS = Regex("(?=.*\\d)[\\d\\s.,:%±×·()+\\-–]+")

/** Makes paragraphs of lines that stand between [left] and [right] under each other. */
internal class ParagraphMaker(private val left: Float, private val right: Float, private val document: DocumentFacts, private val inTable: Boolean = false) {
    private val width = (right - left).coerceAtLeast(1f)

    fun make(lines: List<Piece>): List<Placed> = groups(lines).flatMap { group -> evened(paragraphs(group)).map { (lines, textStart) -> paragraph(lines, textStart) } }

    /** Where the text of list items begins is only certain for those with two lines. The others follow their neighbours. */
    private fun evened(paragraphs: List<List<Piece>>): List<Pair<List<Piece>, Float?>> {
        fun start(lines: List<Piece>) = lines[0].stops.firstOrNull() ?: lines.drop(1).minOfOrNull { it.area.left }?.takeIf { it > lines[0].area.left + 3 }
        return paragraphs.mapIndexed { at, lines ->
            if (!isListItem(lines[0])) return@mapIndexed lines to null
            val others = paragraphs.withIndex().filter { (_, other) -> isListItem(other[0]) && abs(other[0].area.left - lines[0].area.left) < 3 }.sortedBy { abs(it.index - at) }
            lines to others.firstNotNullOfOrNull { start(it.value) }
        }
    }

    /** Lines that could be one text, judged by their distance and looks. */
    private fun groups(lines: List<Piece>): List<List<Piece>> {
        val groups = mutableListOf<MutableList<Piece>>()
        for (line in lines) {
            val group = groups.lastOrNull()
            val step = group?.let { line.baseline - it.last().baseline } ?: 0f
            when {
                group == null || !looksAlike(group.last(), line) || step > 2 * line.size || step <= 0 -> groups += mutableListOf(line)
                group.size == 1 -> group += line
                step > group.step * 1.2f -> groups += mutableListOf(line)
                // The line before was nearer to this one than to those above it
                step * 1.2f < group.step && group.size == 2 -> groups += mutableListOf(group.removeAt(1), line)
                step * 1.2f < group.step -> groups += mutableListOf(line)
                else -> group += line
            }
        }
        return groups
    }

    private val List<Piece>.step get() = (last().baseline - first().baseline) / (size - 1)

    private fun looksAlike(a: Piece, b: Piece) = abs(a.size - b.size) < 0.08f * a.size && a.isBold == b.isBold && a.isRightToLeft == b.isRightToLeft
    private val Piece.isBold get() = spans.all { it.look.has(BOLD) || it.text.isBlank() }

    private fun paragraphs(group: List<Piece>): List<List<Piece>> {
        if (group.size == 1) return listOf(group)
        val farRight = group.maxOf { it.area.right }
        val groupWidth = farRight - group.minOf { it.area.left }
        val full = group.dropLast(1).count { it.area.right > farRight - groupWidth * 0.15f }
        val isWrapped = full >= (group.size - 1) * 0.7f && (group.size > 3 || groupWidth > width * 0.6f)
        val edge = if (isWrapped) farRight else maxOf(farRight, right)
        val centred = isCentred(group)
        val usualLeft = group.groupingBy { Math.round(it.area.left / 2) }.eachCount().maxBy { it.value }.key * 2f

        val result = mutableListOf(mutableListOf(group[0]))
        for ((before, line) in group.zipWithNext()) {
            val current = result.last()
            val room = if (centred) edge - group.minOf { it.area.left } - before.area.width else edge - before.area.right
            val endedEarly = room > line.firstWordWidth + line.size * 0.8f && document.hyphens.between(before.text, line.text) != Glue.DROP_HYPHEN
            val isMark = TYPED_MARK.containsMatchIn(line.text)
            val startsLikeAMark = abs(line.area.left - current[0].area.left) < 3 && (TYPED_MARK.containsMatchIn(current[0].text) || endedEarly)
            val indented = !centred && line.area.left > usualLeft + line.size * 0.8f && line.area.left > before.area.left + line.size * 0.8f && !(current.size == 1 && isListItem(before))
            // Back to the left of a list item, so the item is over
            val outdented = isListItem(current[0]) && current.size > 1 && line.area.left < before.area.left - 3
            val isRowOfNumbers = inTable && ONLY_NUMBERS.matches(before.text) && ONLY_NUMBERS.matches(line.text)
            if (endedEarly || isRowOfNumbers || BULLET.containsMatchIn(line.text) || isMark && startsLikeAMark || indented || outdented) result += mutableListOf(line)
            else current += line
        }
        return result
    }

    private fun isListItem(line: Piece) = BULLET.containsMatchIn(line.text) || TYPED_MARK.containsMatchIn(line.text)

    private fun isCentred(lines: List<Piece>): Boolean {
        fun Piece.lopsided() = abs((area.left - left) - (right - area.right))
        return lines.all { it.lopsided() < maxOf(3f, width * 0.012f) } && lines.minOf { it.area.left } - left > width * 0.04f
    }

    private fun isAtTheEnd(lines: List<Piece>): Boolean {
        if (lines.any { right - it.area.right > 2 }) return false
        val leftmost = lines.minOf { it.area.left }
        if (lines.size < 3) return leftmost - left > width * 0.3f // otherwise it could be the indent of a first line
        return lines.count { it.area.left - leftmost < 3 } < lines.size / 2
    }

    private fun paragraph(lines: List<Piece>, listText: Float?): Placed {
        val first = lines[0]
        val lineHeight = if (lines.size > 1) lines.step else first.size * 1.2f
        val spans = lines.map { it.spans }.reduce(document.hyphens::join)
        val rest = if (lines.size > 1) lines.drop(1).minOf { it.area.left } else first.area.left
        val align = when {
            isCentred(lines) -> Align.CENTRE
            isAtTheEnd(lines) -> Align.END
            lines.size > 2 && lines.dropLast(1).let { all -> all.maxOf { it.area.right } - all.minOf { it.area.right } < 1.5f } -> Align.BOTH
            else -> Align.START
        }
        var indent = if (align == Align.CENTRE || align == Align.END) 0f else (rest - left).coerceIn(0f, width * 0.6f)
        var firstLine = if (align == Align.CENTRE || align == Align.END) 0f else (first.area.left - left).coerceIn(0f, width * 0.8f) - indent
        val stops = first.stops.map { it - left }
        var bullet = 0
        var content = spans

        val text = spans.joinToString("") { it.text }
        val real = BULLET.find(text)
        val typed = TYPED_MARK.find(text).takeIf { real == null }
        if (real != null || typed != null) {
            val mark = (real ?: typed)!!.groupValues[1]
            if (align != Align.CENTRE && align != Align.END) {
                val start = first.area.left - left
                val textStart = if (listText != null) listText - left else start + first.size * (if (real != null) 1.2f else 0.6f + 0.6f * mark.length)
                indent = textStart.coerceIn(0f, width * 0.6f)
                firstLine = (start - indent).coerceAtMost(0f)
            }
            content = spans.without((real ?: typed)!!.value.length)
            if (real != null) bullet = if (mark in INNER_BULLETS) 2 else 1
            else content = (listOf(Span("$mark\t", spans[0].look)) + content).joined()
        }
        val heading = if (!inTable && bullet == 0 && lines.size <= 3 && text.length <= 200) document.headingSizes.indexOfFirst { abs(it - first.size) < 0.6f } + 1 else 0
        val paragraph = Paragraph(
            content, lineHeight, align, indent, firstLine,
            tabs = if (real != null || typed != null) stops.drop(1) else stops,
            heading = minOf(heading, 3), bullet = bullet, rightToLeft = first.isRightToLeft,
        )
        val area = Area(lines.minOf { it.area.left }, first.baseline - lineHeight * 0.8f, lines.maxOf { it.area.right }, lines.last().baseline + lineHeight * 0.2f)
        return Placed(paragraph, area, room = right - lines.last().area.right - first.size * 0.8f, firstWord = first.firstWordWidth)
    }

    private fun List<Span>.without(letters: Int): List<Span> {
        var left = letters
        return mapNotNull { span ->
            val cut = minOf(left, span.text.length)
            left -= cut
            span.copy(text = span.text.drop(cut)).takeIf { it.text.isNotEmpty() }
        }
    }
}

/** Sizes that are clearly larger than most of the text, the largest first. */
internal fun headingSizes(pieces: List<Piece>): List<Float> {
    val letters = pieces.groupingBy { it.size }.fold(0) { sum, piece -> sum + piece.text.length }
    val usual = letters.maxByOrNull { it.value }?.key ?: return emptyList()
    return letters.keys.filter { it > usual * 1.12f }.sortedDescending().fold(mutableListOf()) { all, size ->
        if (all.isEmpty() || all.last() - size > 0.6f) all += size
        all
    }
}

/** What is only known after looking at all pages. */
internal class DocumentFacts(val headingSizes: List<Float>, val hyphens: Hyphens)

internal fun Look.readable() = if (colour.isLight()) copy(colour = 0) else this
internal fun Int.isLight() = (this shr 16 and 255) * 0.3f + (this shr 8 and 255) * 0.59f + (this and 255) * 0.11f > 215
