package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.Span

/** Headers, footers and page numbers: the same words at the same place on nearly every page. */
internal class RunningLines(val header: Running? = null, val footer: Running? = null, val firstNumber: Int = 1, val firstPageIsPlain: Boolean = false)

private const val EDGE = 0.12f // of the height of the page

private data class Row(val baseline: Int, val words: String, val atTop: Boolean)

private val NUMBER = Regex("\\d+")

/** Finds them and takes them off the pages. */
internal fun findRunning(pages: List<PageItems>): RunningLines {
    if (pages.size < 3) return RunningLines()
    val inARow = pages.zipWithNext().all { (a, b) -> b.number == a.number + 1 }
    val found = mutableMapOf<Row, MutableList<Pair<PageItems, Piece>>>()
    for (page in pages) for (piece in page.pieces) {
        val atTop = piece.area.bottom < page.height * EDGE
        if (!atTop && piece.area.top < page.height * (1 - EDGE)) continue
        found.getOrPut(Row(Math.round(piece.baseline / 3), NUMBER.replace(piece.text, "#"), atTop)) { mutableListOf() } += page to piece
    }
    var offset: Int? = null
    val running = found.flatMap { (row, all) -> all.atTheSamePlace().map { row to it } }.filter { (row, on) ->
        if (on.size < maxOf(3f, pages.size * 0.75f) || "#" !in row.words && on.values.distinctBy { it.text }.size > 1) return@filter false
        val numbers = on.map { (page, piece) -> page.number to NUMBER.findAll(piece.text).map { it.value.toIntOrNull() ?: -1 }.toList() }
        val changes = numbers[0].second.indices.filter { at -> numbers.any { it.second[at] != numbers[0].second[at] } }
        if (changes.isEmpty()) return@filter true
        val differences = numbers.map { (page, all) -> all[changes[0]] - page }.distinct()
        (changes.size == 1 && inARow && differences.size == 1 && (offset == null || offset == differences[0])).also { if (it) offset = differences[0] }
    }
    if (running.isEmpty()) return RunningLines()
    val size = pages[0]
    if (pages.any { it.width != size.width || it.height != size.height }) return RunningLines() // the place would be wrong on other pages

    val gone = running.flatMap { (_, on) -> on.values }.toSet()
    for (page in pages) page.remove(gone)
    val left = pages.mapNotNull { page -> page.items().minOfOrNull { it.area.left } }.minOrNull() ?: 0f
    val right = pages.mapNotNull { page -> page.items().maxOfOrNull { it.area.right } }.maxOrNull() ?: size.width

    fun lines(atTop: Boolean): Running? {
        val pieces = running.filter { (row, _) -> row.atTop == atTop }.map { (_, on) ->
            val (page, piece) = on.entries.first()
            Piece(piece.area, piece.baseline, piece.spans.withPageNumber(offset?.let { page.number + it }.takeIf { on.values.distinctBy { it.text }.size > 1 }))
        }
        if (pieces.isEmpty()) return null
        val area = pieces.area()
        val lines = rows(pieces).map { row -> row.filterIsInstance<Piece>().asLine() }
        val placed = ParagraphMaker(minOf(left, area.left), maxOf(right, area.right), DocumentFacts(emptyList(), Hyphens())).make(lines)
        return Running(placed.map { it.block as Paragraph }, if (atTop) area.top else size.height - area.bottom)
    }
    val header = lines(atTop = true)
    val footer = lines(atTop = false)
    return RunningLines(header, footer, (offset ?: 1) + pages[0].number, firstPageIsPlain = running.none { (_, on) -> pages[0] in on })
}

/** A line with a number gets longer at page 10 and 100, so only its start, its middle or its end stays where it is. */
private fun List<Pair<PageItems, Piece>>.atTheSamePlace(): List<Map<PageItems, Piece>> {
    val ways = listOf<(Area) -> Float>({ it.centreX }, { it.left }, { it.right }).map { x -> groupBy { (_, piece) -> Math.round(x(piece.area) / 8) }.values }
    return ways.maxBy { way -> way.maxOf { it.size } }.map { it.toMap() }
}

private fun List<Span>.withPageNumber(number: Int?): List<Span> {
    if (number == null) return this
    val at = indexOfLast { span -> NUMBER.findAll(span.text).any { it.value.toIntOrNull() == number } }
    return mapIndexed { index, span -> if (index != at) span else span.copy(text = NUMBER.replace(span.text) { if (it.value.toIntOrNull() == number) PAGE_NUMBER else it.value }) }
}
