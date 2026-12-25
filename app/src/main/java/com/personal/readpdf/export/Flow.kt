package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import kotlin.math.abs

/** Puts what is on a page in the order in which it is read, and finds columns and tables without lines. */
internal class Flow(val document: DocumentFacts) {

    fun blocks(items: List<Item>, left: Float, right: Float): List<Placed> {
        val rows = rows(items)
        val result = mutableListOf<Placed>()
        val plain = mutableListOf<List<Item>>()
        fun finishPlain() {
            result += plainRows(plain, left, right)
            plain.clear()
        }
        var at = 0
        while (at < rows.size) {
            val band = bandAt(rows, at)
            if (band == null || band.first == band.last && rows[at].none { it is Fixed }) plain += rows[at++] else {
                repeat(band.first - at) { plain += rows[at + it] }
                finishPlain()
                result += side(rows.subList(band.first, band.last + 1), left, right)
                at = band.last + 1
            }
        }
        finishPlain()
        return result
    }

    private fun plainRows(rows: List<List<Item>>, left: Float, right: Float): List<Placed> {
        val result = mutableListOf<Placed>()
        val lines = mutableListOf<Piece>()
        fun finishLines() {
            if (lines.isNotEmpty()) result += ParagraphMaker(left, maxOf(right, left + 1), document).make(lines)
            lines.clear()
        }
        for (row in rows) {
            val texts = row.filterIsInstance<Piece>()
            if (texts.isNotEmpty()) lines += texts.asLine()
            for (fixed in row.filterIsInstance<Fixed>()) {
                finishLines()
                result += Placed(fixed.block.placed(fixed.area, left, right), fixed.area)
                if (fixed.inner.isNotEmpty()) result += blocks(fixed.inner, left, right).onEach { it.block.before = 0f }
            }
        }
        finishLines()
        return result
    }

    private fun Block.placed(area: Area, left: Float, right: Float): Block = if (this !is PictureBlock) this else {
        val (before, after) = area.left - left to right - area.right
        val align = when {
            before > 10 && abs(before - after) < (right - left) * 0.03f -> Align.CENTRE
            before > (right - left) * 0.3f && after < 3 -> Align.END
            else -> Align.START
        }
        PictureBlock(this.area, picture, align, if (align == Align.START) before.coerceIn(0f, (right - left) * 0.8f) else 0f)
    }

    /** The empty strips from top to bottom between [items], with something at both sides. */
    private fun gutters(items: List<Area>): List<ClosedFloatingPointRange<Float>> {
        val sorted = items.sortedBy { it.left }
        val gutters = mutableListOf<ClosedFloatingPointRange<Float>>()
        var end = sorted.first().right
        for (item in sorted) {
            if (item.left - end > 6) gutters += end..item.left
            end = maxOf(end, item.right)
        }
        return gutters
    }

    /** The rows from [start] on that stand in columns, or null. Rows before the first full one belong to what is above. */
    private fun bandAt(rows: List<List<Item>>, start: Int): IntRange? {
        // Lines in columns don't have to be at the same height, so the first two rows can be the start of one column each
        val opening = rows.subList(start, minOf(rows.size, start + if (rows[start].size > 1) 1 else 2))
        val areas = opening.flatten().map { it.area }.toMutableList()
        var gutters = gutters(areas)
        if (gutters.isEmpty()) return null
        var full = 1
        var last = start + opening.size - 1
        val areColumns = areColumns(rows, start, opening.size)
        if (opening.size > 1 && !areColumns) return null
        for (at in last + 1 until rows.size) {
            val now = gutters(areas + rows[at].map { it.area })
            if (now.isEmpty() || now.size < gutters.size && full >= 3) break
            val distance = rows[at].minOf { it.area.top } - rows[last].maxOf { it.area.bottom }
            if (distance > 40 && rows[at].size < 2) break
            // One row could be anything. What goes on under it has to stand under one of its parts
            if (!areColumns && full < 2 && rows[at].size == 1 && rows.subList(start, at).flatten().none { standsUnder(it.area, rows[at][0].area) || it is Fixed && isCaption(it.area, rows[at][0].area) }) break
            areas += rows[at].map { it.area }
            gutters = now
            if (rows[at].size > 1) full++
            last = at
        }
        // Lines at the end that only go on at the left could be ordinary text again
        while (last > start && rows[last].size == 1 && rows[last][0].area.right < gutters[0].endInclusive) {
            val item = rows[last][0]
            val above = rows.subList(start, last).flatten().filter { it.area.right < gutters[0].endInclusive }.maxByOrNull { it.area.bottom } ?: break
            if (item is Piece && above is Piece && item.baseline - above.baseline < item.size * 1.7f && abs(item.size - above.size) < 0.5f) break
            last--
        }
        return start..last
    }

    /** Whether some lines follow at both sides of the same empty strip. Their heights can differ, so few rows have something at both sides. */
    private fun areColumns(rows: List<List<Item>>, start: Int, opening: Int): Boolean {
        val areas = rows.subList(start, start + opening).flatten().map { it.area }.toMutableList()
        var gutters = gutters(areas)
        for (row in rows.subList(start + opening, minOf(rows.size, start + 40).coerceAtLeast(start + opening))) {
            gutters = gutters(areas + row.map { it.area }).ifEmpty { return enoughAround(gutters, areas) }
            areas += row.map { it.area }
        }
        return enoughAround(gutters, areas)
    }

    private fun enoughAround(gutters: List<ClosedFloatingPointRange<Float>>, areas: List<Area>): Boolean {
        val widest = gutters.maxByOrNull { it.endInclusive - it.start } ?: return false
        val left = areas.count { it.left < widest.start }
        return left > 3 && areas.size - left > 3
    }

    private fun standsUnder(above: Area, below: Area) =
        abs(above.left - below.left) < 3 || abs(above.right - below.right) < 3 || above.width > 100 && below.left > above.left - 3 && below.right < above.right + 3

    private fun isCaption(above: Area, below: Area) = below.left <= above.left && below.right >= above.right

    private fun side(rows: List<List<Item>>, left: Float, right: Float): List<Placed> {
        val items = rows.flatten()
        val gutters = gutters(items.map { it.area })
        if (gutters.isEmpty()) return plainRows(rows, left, right)
        val columns = items.groupBy { item -> gutters.count { it.start < item.area.left + 0.01f } }.toSortedMap().values.toList()
        val full = rows.count { it.size > 1 }
        val hasFixed = items.any { it is Fixed }
        val asTable = !hasFixed && !columns.all(::isRunningText) && full >= 2 && full >= columns.minOf { rows(it).size } * 0.5f
        return when {
            asTable -> listOf(table(rows, columns, gutters, left))
            rows.size == 1 && !hasFixed -> plainRows(rows, left, right)
            else -> columns.flatMap { column ->
                val area = column.area()
                blocks(column, area.left, area.right)
            }
        }
    }

    private fun isRunningText(column: List<Item>): Boolean {
        val lines = rows(column).map { row -> row.area().width to row.filterIsInstance<Piece>().sumOf { it.text.length } }
        val width = column.area().width
        return lines.map { it.first }.sorted()[lines.size / 2] > width * 0.75f && lines.map { it.second }.average() > 22
    }

    private fun alignOf(column: List<Item>): Align {
        fun spread(of: (Area) -> Float) = column.map { of(it.area) }.let { it.max() - it.min() }
        val (atLeft, atCentre, atRight) = Triple(spread { it.left }, spread { it.centreX }, spread { it.right })
        return when {
            atLeft < 3 || column.size < 2 -> Align.START
            atCentre < 3 && atCentre < atRight -> Align.CENTRE
            atRight < 3 -> Align.END
            else -> Align.START
        }
    }

    private fun table(rows: List<List<Item>>, columns: List<List<Item>>, gutters: List<ClosedFloatingPointRange<Float>>, left: Float): Placed {
        val areas = columns.map { it.area() }
        val columnOf = columns.flatMapIndexed { at, column -> column.map { it to at } }.toMap()
        // A row with only one cell, close under the one above, goes on with the text above it
        val cells = mutableListOf<Array<MutableList<Piece>>>()
        val tops = mutableListOf<Float>()
        var lastBaseline = 0f
        for (row in rows) {
            val pieces = row.filterIsInstance<Piece>()
            val goesOn = cells.isNotEmpty() && pieces.size == 1 && pieces[0].baseline - lastBaseline < pieces[0].size * 1.45f && cells.last()[columnOf.getValue(pieces[0])].isNotEmpty()
            if (!goesOn) {
                cells += Array(columns.size) { mutableListOf() }
                tops += pieces.minOf { it.area.top }
            }
            for (piece in pieces) cells.last()[columnOf.getValue(piece)] += piece
            lastBaseline = pieces[0].baseline
        }
        val aligns = columns.map(::alignOf)
        // Between two columns the border is where the next one starts, or in the middle if that one has no straight left side
        val inner = areas.zipWithNext().mapIndexed { at, (one, next) -> if (aligns[at + 1] == Align.START) next.left else (one.right + next.left) / 2 }
        val borders = listOf(areas[0].left) + inner + (areas.last().right + 4)
        val bottom = rows.last().maxOf { it.area.bottom }
        val block = TableBlock(
            borders.zipWithNext { a, b -> b - a }, (tops + bottom).zipWithNext { a, b -> b - a },
            cells.map { row ->
                row.mapIndexed { at, own ->
                    val text = cellText(own, Area(borders[at], 0f, borders[at + 1] - 4, 0f), document, keepColour = false)
                    Cell(1, false, null, if (aligns[at] == Align.START) text else text.map { it.copy(align = aligns[at], indent = 0f, firstLine = 0f) })
                }
            },
            hasLines = false, indent = areas[0].left - left, rightToLeft = rows.flatten().count { (it as Piece).isRightToLeft } * 2 > columnOf.size,
        )
        return Placed(block, Area(areas[0].left, tops[0], areas.last().right, bottom))
    }
}
