package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.LOWERED
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.RAISED
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.TextLine
import com.personal.readpdf.engine.around
import kotlin.math.abs

/** Something with a place on the page: a piece of a line of text, or a picture or table that is kept in one. */
internal sealed interface Item { val area: Area }

/** [stops] are the places where text goes on after a wide gap; the spans have a tab there. */
internal class Piece(override val area: Area, val baseline: Float, val spans: List<Span>, val stops: List<Float> = emptyList()) : Item {
    val text = spans.joinToString("") { it.text }
    /** The look of most of its letters. */
    val look: Look = spans.groupBy { it.look }.maxBy { (_, same) -> same.sumOf { it.text.length } }.key
    val size get() = look.size
    val isRightToLeft get() = text.isRightToLeft()
    val firstWordWidth get() = area.width * text.trim().substringBefore(' ').width() / text.width().coerceAtLeast(1f)

    fun plus(next: Piece, between: String, stop: Float? = null): Piece {
        val glue = if (between.isEmpty()) emptyList() else listOf(Span(between, spans.last().look))
        return Piece(area.with(next.area), baseline, (spans + glue + next.spans).joined(), stops + listOfNotNull(stop) + next.stops)
    }
}

/** Roughly, in ordinary letters: an m takes three times the space of an i. */
private fun String.width() = fold(0f) { sum, letter ->
    sum + when {
        letter in "iljtfrI.,;:'!|()[] -" -> 0.55f
        letter in "mwMW@%" -> 1.5f
        letter.isUpperCase() -> 1.25f
        else -> 1f
    }
}

/** A picture, drawing or table with lines, already finished. [inner] is text that lies on a picture. */
internal class Fixed(override val area: Area, val block: Block, val inner: List<Piece> = emptyList()) : Item

internal fun List<Span>.joined(): List<Span> = fold(mutableListOf()) { all, span ->
    val last = all.lastOrNull()
    if (last?.look == span.look) all[all.lastIndex] = Span(last.text + span.text, last.look) else all += span
    all
}

internal fun String.isRightToLeft(): Boolean {
    var balance = 0
    for (at in codePoints()) when (Character.getDirectionality(at)) {
        Character.DIRECTIONALITY_RIGHT_TO_LEFT, Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> balance++
        Character.DIRECTIONALITY_LEFT_TO_RIGHT -> balance--
    }
    return balance > 0
}

/** The lines of a page as pieces, from left to right or [mirrored], joined where MuPDF cut off a small gap or a raised number, but not over [borders], the upright lines of tables. */
internal fun pieces(lines: List<TextLine>, mirrored: Boolean = false, borders: List<Area> = emptyList()): List<Piece> {
    val all = lines.filter { it.text.isNotBlank() }.map { line -> Piece(line.area, line.baseline, line.spans.trimmed()) }
    val result = mutableListOf<Piece>()
    for (piece in all.sortedWith(compareBy({ it.baseline }, { it.area.left }))) {
        // Only the lines just above can be on the same row
        val at = result.indices.reversed().asSequence().takeWhile { piece.baseline - result[it].baseline < 60 }.firstOrNull { belongTogether(result[it], piece) && !isBetween(borders, result[it].area, piece.area) }
        if (at == null) result += piece else {
            val other = result.removeAt(at)
            val joined = join(other, piece, mirrored)
            val place = result.binarySearchBy(joined.baseline) { it.baseline }.let { if (it < 0) -it - 1 else it }
            result.add(place, joined)
        }
    }
    return withMarks(result, mirrored)
}

private val ONLY_A_MARK = Regex("[•●▪■‣·➢➤◦○*–—\\-□✓✔\uE000-\uF8FF]|\\(?(\\d{1,3}|[a-zA-Z]|[ivxIVX]{2,4})[.)]|\\[\\d{1,3}]")

/** The mark of a list item often stands far before its text. Together they are one line. */
private fun withMarks(pieces: List<Piece>, mirrored: Boolean): List<Piece> {
    val marks = pieces.filter { ONLY_A_MARK.matches(it.text) }
    if (marks.isEmpty()) return pieces
    val gone = mutableSetOf<Piece>()
    val joined = mutableMapOf<Piece, Piece>()
    for (mark in marks) {
        val rightToLeft = pieces.any { it !== mark && it.isRightToLeft && abs(it.baseline - mark.baseline) < mark.size }
        val text = pieces.filter { it !== mark && it !in gone && abs(it.baseline - mark.baseline) < 0.3f * it.size && (it.area.left > mark.area.left) == (rightToLeft == mirrored) }.minByOrNull { gap(mark.area, it.area) }
        if (text == null || gap(mark.area, text.area) > 40) continue
        joined[text] = mark.plus(text, "\t", text.area.left)
        gone += mark
    }
    return pieces.filter { it !in gone }.map { joined[it] ?: it }
}

private fun List<Span>.trimmed(): List<Span> {
    val spans = dropWhile { it.text.isBlank() }.dropLastWhile { it.text.isBlank() }.toMutableList()
    spans[0] = spans[0].let { it.copy(text = it.text.trimStart()) }
    spans[spans.lastIndex] = spans.last().let { it.copy(text = it.text.trimEnd()) }
    return spans
}

private fun isBetween(borders: List<Area>, a: Area, b: Area): Boolean {
    val (one, other) = if (a.left <= b.left) a to b else b to a
    return borders.any { it.centreX > one.right - 1 && it.centreX < other.left + 1 && it.top < one.centreY && it.bottom > one.centreY }
}

private fun gap(a: Area, b: Area) = maxOf(b.left - a.right, a.left - b.right)

private fun belongTogether(a: Piece, b: Piece): Boolean {
    if (ONLY_A_MARK.matches(a.text) || ONLY_A_MARK.matches(b.text)) return false
    val (large, small) = if (a.size >= b.size) a to b else b to a
    val gap = gap(a.area, b.area)
    if (small.size > large.size * 0.85f) return abs(a.baseline - b.baseline) < large.size * 0.15f && gap > -large.size * 0.5f && gap < large.size * 1.2f
    return small.area.centreY in large.area.top - small.size * 0.3f..large.area.bottom + small.size * 0.3f && gap > -large.size * 0.3f && gap < large.size * 0.5f && small.text.length < 12
}

private fun join(a: Piece, b: Piece, mirrored: Boolean): Piece {
    val (large, small) = if (a.size >= b.size) a to b else b to a
    var (one, other) = a to b
    if (small.size <= large.size * 0.85f) {
        val down = small.baseline - large.baseline
        val style = if (down < -0.1f * large.size) RAISED else if (down > 0.05f * large.size) LOWERED else 0
        val placed = Piece(small.area, large.baseline, small.spans.map { span -> if (style == 0) span else span.copy(look = span.look.copy(size = large.size, style = span.look.style or style)) })
        if (a === small) one = placed else other = placed
    }
    val (first, second) = if ((one.area.left <= other.area.left) == (large.isRightToLeft == mirrored)) one to other else other to one
    return first.plus(second, if (gap(a.area, b.area) > large.size * 0.15f) " " else "").let { if (it.baseline == large.baseline) it else Piece(it.area, large.baseline, it.spans, it.stops) }
}

/** What stands next to each other, from the top of the page to the bottom. */
internal fun rows(items: List<Item>): List<List<Item>> {
    val rows = mutableListOf<MutableList<Item>>()
    for (item in items.sortedBy { (it as? Piece)?.baseline ?: it.area.top }) {
        val row = rows.lastOrNull()
        if (row != null && row.any { sameRow(it, item) }) row += item else rows += mutableListOf(item)
    }
    return rows.map { row -> row.sortedBy { it.area.left } }
}

private fun sameRow(a: Item, b: Item) = if (a is Piece && b is Piece) abs(a.baseline - b.baseline) < 0.3f * minOf(a.size, b.size)
    else a.area.within(b.area).height > 0.5f * minOf(a.area.height, b.area.height)

/** One line with tabs in the gaps. Lines that end at the right side can have gaps that are only wide spaces. */
internal fun List<Piece>.asLine(): Piece = reduce { all, next ->
    if (next.area.left - all.area.right < 2.5f * all.size) all.plus(next, " ") else all.plus(next, "\t", next.area.left)
}

internal fun List<Item>.area() = map { it.area }.around()
