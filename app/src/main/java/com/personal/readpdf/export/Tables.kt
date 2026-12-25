package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.Shape
import com.personal.readpdf.engine.around

private const val THIN = 3f
private const val NEAR = 3f

internal val Shape.isLine get() = isBox && minOf(area.width, area.height) <= THIN && maxOf(area.width, area.height) >= 6

/** Puts shapes that touch each other together. */
internal fun clusters(shapes: List<Shape>, within: Float): List<List<Shape>> {
    val parent = IntArray(shapes.size) { it }
    fun root(of: Int): Int { var at = of; while (parent[at] != at) { parent[at] = parent[parent[at]]; at = parent[at] }; return at }
    val order = shapes.indices.sortedBy { shapes[it].area.top }
    for ((place, one) in order.withIndex()) for (next in place + 1 until order.size) {
        val other = order[next]
        if (shapes[other].area.top > shapes[one].area.bottom + within) break
        if (shapes[one].area.touches(shapes[other].area, within)) parent[root(one)] = root(other)
    }
    return shapes.indices.groupBy(::root).values.map { group -> group.map { shapes[it] } }
}

/** A table drawn with lines: a grid of which some lines can be missing, where cells are joined. */
internal class Grid private constructor(private val xs: List<Float>, private val ys: List<Float>, private val lines: List<Shape>, private val fills: List<Shape>) {
    val area = Area(xs.first(), ys.first(), xs.last(), ys.last())

    private class Spot(val row: Int, val column: Int, val rows: Int, val columns: Int)

    private fun hasLineLeftOf(row: Int, column: Int): Boolean {
        val (x, y) = xs[column] to (ys[row] + ys[row + 1]) / 2
        return lines.any { it.area.height > it.area.width && kotlin.math.abs(it.area.centreX - x) < NEAR && y in it.area.top..it.area.bottom }
    }

    private fun hasLineAbove(row: Int, column: Int): Boolean {
        val (x, y) = (xs[column] + xs[column + 1]) / 2 to ys[row]
        return lines.any { it.area.width > it.area.height && kotlin.math.abs(it.area.centreY - y) < NEAR && x in it.area.left..it.area.right }
    }

    private fun spots(): List<Spot> {
        val (rows, columns) = ys.size - 1 to xs.size - 1
        val taken = Array(rows) { BooleanArray(columns) }
        val spots = mutableListOf<Spot>()
        for (row in 0 until rows) for (column in 0 until columns) {
            if (taken[row][column]) continue
            var wide = 1
            while (column + wide < columns && !taken[row][column + wide] && !hasLineLeftOf(row, column + wide)) wide++
            var high = 1
            while (row + high < rows && (0 until wide).none { hasLineAbove(row + high, column + it) || taken[row + high][column + it] } &&
                (1 until wide).none { hasLineLeftOf(row + high, column + it) }) high++
            for (r in 0 until high) for (c in 0 until wide) taken[row + r][column + c] = true
            spots += Spot(row, column, high, wide)
        }
        return spots
    }

    /** Often there are lines only between groups of rows. Rows that clearly are different ones get a line of their own. */
    fun withRowsOf(pieces: List<Piece>): Grid {
        val new = ys.zipWithNext().flatMap { (top, bottom) ->
            val rows = rows(pieces.filter { it.area.centreY in top..bottom }).map { row -> row.filterIsInstance<Piece>().groupBy { piece -> xs.indexOfLast { it <= piece.area.centreX } } }
            val columns = List(xs.size - 1) { column -> rows.mapNotNull { it[column] } }
            // Lines of one text only end where the next word doesn't fit
            fun haveRoom(column: Int) = columns[column].size > 1 && columns[column].zipWithNext().all { (above, below) -> xs[column + 1] - above.area().right > below[0].firstWordWidth + below[0].size }
            fun areWords(column: Int) = columns[column].size > 1 && columns[column].all { cell -> cell.none { ' ' in it.text } }
            if (rows.size < 2 || rows.any { it.size < 2 || 0 !in it } || columns.indices.none { haveRoom(it) || areWords(it) }) emptyList()
            else rows.map { it.values.flatten().area() }.zipWithNext { above, below -> (above.bottom + below.top) / 2 }
        }
        if (new.isEmpty()) return this
        return Grid(xs, (ys + new).sorted(), lines + new.map { Shape(Area(xs.first(), it, xs.last(), it), 0, true) }, fills)
    }

    fun table(pieces: List<Piece>, rightToLeft: Boolean, document: DocumentFacts): TableBlock {
        val spots = spots()
        val areas = spots.map { Area(xs[it.column], ys[it.row], xs[it.column + it.columns], ys[it.row + it.rows]) }
        val texts = pieces.groupBy { piece ->
            val inside = areas.indexOfFirst { it.contains(piece.area.centreX, piece.area.centreY) }
            if (inside >= 0) inside else areas.indices.minBy { areas[it].run { maxOf(this.left - piece.area.centreX, piece.area.centreX - right, 0f) + maxOf(top - piece.area.centreY, piece.area.centreY - bottom, 0f) } }
        }
        val rows = List(ys.size - 1) { row ->
            spots.withIndex().filter { (_, spot) -> row in spot.row until spot.row + spot.rows }.sortedBy { it.value.column }.map { (at, spot) ->
                val area = areas[at]
                val colour = fills.lastOrNull { it.area.contains(area.centreX, area.centreY) && it.area.width > area.width * 0.8f && it.area.height > area.height * 0.5f }?.colour?.takeIf { it != 0xffffff }
                val own = if (row == spot.row) texts[at].orEmpty() else emptyList()
                val middle = own.isNotEmpty() && own.area().run { top - area.top > 4 && kotlin.math.abs((top - area.top) - (area.bottom - bottom)) < area.height * 0.2f }
                Cell(spot.columns, row > spot.row, colour, cellText(own, area, document, keepColour = colour != null), middle)
            }
        }
        return TableBlock(xs.zipWithNext { a, b -> b - a }, ys.zipWithNext { a, b -> b - a }, rows, hasLines = true, indent = area.left, rightToLeft = rightToLeft)
    }

    companion object {
        fun of(cluster: List<Shape>, fills: List<Shape>): Grid? {
            val lines = cluster.filter { it.isLine }
            val (upright, flat) = lines.partition { it.area.height > it.area.width }
            if (upright.isEmpty() || flat.isEmpty()) return null
            val xs = places(upright.map { it.area.centreX } + listOf(flat.minOf { it.area.left }, flat.maxOf { it.area.right }))
            val ys = places(flat.map { it.area.centreY } + listOf(upright.minOf { it.area.top }, upright.maxOf { it.area.bottom }))
            if (xs.size < 2 || ys.size < 2 || (xs.size - 1) * (ys.size - 1) < 2 || xs.size > 64) return null
            val area = lines.map { it.area }.around()
            return Grid(xs, ys, lines, fills.filter { it.area.touches(area) })
        }

        /** Numbers that nearly are the same become one. */
        private fun places(all: List<Float>): List<Float> {
            val groups = mutableListOf<MutableList<Float>>()
            for (place in all.sorted()) if (groups.isEmpty() || place - groups.last().first() > NEAR) groups += mutableListOf(place) else groups.last() += place
            return groups.map { it.average().toFloat() }
        }
    }
}

/** The text of a cell, which has [area] around it. */
internal fun cellText(pieces: List<Piece>, area: Area, document: DocumentFacts, keepColour: Boolean): List<Paragraph> {
    if (pieces.isEmpty()) return emptyList()
    val seen = if (keepColour) pieces else pieces.map { it.readable() }
    val room = (seen.area().left - area.left).coerceIn(0f, 8f)
    val lines = rows(seen).map { row -> row.filterIsInstance<Piece>().asLine() }
    val placed = ParagraphMaker(area.left + room, area.right - room, document, inTable = true).make(lines)
    placed.zipWithNext { above, below -> below.block.before = (below.top - above.bottom).coerceIn(0f, 40f) }
    return placed.map { it.block as Paragraph }
}

internal fun Piece.readable() = if (spans.any { it.look.colour.isLight() }) Piece(area, baseline, spans.map { it.copy(look = it.look.readable()) }.joined(), stops) else this
