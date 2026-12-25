package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.engine.Shape
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.around
import com.personal.readpdf.engine.TextLine
import com.personal.readpdf.engine.UNDERLINE

/**
 * Turns places on pages into a text that can be edited. [pages] have their number in the PDF, counted from 0.
 * Nothing is lost: what isn't recognised as something special becomes an ordinary paragraph.
 * With [only], the other pages are just there to compare with, for example to recognise headers.
 */
fun layOut(pages: List<Pair<Int, PageContent>>, only: IntRange? = null): Laid {
    val all = pages.map { (number, content) -> PageItems(number, content) }
    val running = findRunning(all)
    val pieces = all.flatMap { it.pieces }
    val document = DocumentFacts(headingSizes(pieces), Hyphens(pieces))
    for (page in all) page.findTablesAndPictures(document)
    val flow = Flow(document)

    val sections = all.fold(mutableListOf<MutableList<PageItems>>()) { sections, page ->
        val before = sections.lastOrNull()?.last()
        if (before != null && before.width == page.width && before.height == page.height) sections.last() += page else sections += mutableListOf(page)
        sections
    }.mapNotNull { section ->
        if (only != null && section.none { it.number in only }) return@mapNotNull null
        val areas = section.mapNotNull { page -> page.items().takeIf { it.isNotEmpty() }?.area() }
        val page = Area(0f, 0f, section[0].width, section[0].height)
        val text = if (areas.isEmpty()) page else areas.around().within(page)
        val left = text.left.coerceIn(0f, page.width * 0.4f)
        val right = text.right.coerceIn(page.width * 0.6f, page.width)
        val mirrored = section.count { it.rightToLeft } * 2 > section.size
        Section(
            Margins(if (mirrored) page.width - right else left, text.top.coerceIn(0f, page.height * 0.7f), if (mirrored) left else page.width - right, (page.height - text.bottom).coerceIn(0f, page.height * 0.2f)),
            flowingOn(section, section.map { it.blocks(flow, left, right, text.top) }, text, document.hyphens, only),
        )
    }
    return Laid(sections, running.header, running.footer, running.firstNumber, running.firstPageIsPlain).also { it.hyphens = document.hyphens }
}

/** After a full page the text just goes on, so a line more or less in Word doesn't leave a nearly empty page behind. */
private fun flowingOn(pages: List<PageItems>, blocks: List<List<Block>>, text: Area, hyphens: Hyphens, only: IntRange?): List<PageBlocks> {
    fun isWanted(at: Int) = only == null || pages[at].number in only
    val own = blocks.map { it.toMutableList() }
    val startsPage = pages.indices.map { at -> at == 0 || !pages[at - 1].isFull(text) || own[at].isEmpty() }
    for (at in pages.indices) {
        if (startsPage[at] || !isWanted(at)) continue
        val last = own[at - 1].lastOrNull() as? Paragraph
        val first = own[at][0] as? Paragraph
        own[at][0].before = 6f
        if (last == null || first == null || !isWanted(at - 1) || !goesOn(last, first)) continue
        own[at - 1][own[at - 1].lastIndex] = hyphens.join(last, first)
        own[at].removeAt(0)
    }
    return pages.mapIndexed { at, page -> PageBlocks(page.number, page.width, page.height, own[at], startsPage[at]) }.filterIndexed { at, _ -> isWanted(at) }
}

/** Two parts of a text as one paragraph that still knows where both were. */
internal fun Hyphens.join(last: Paragraph, first: Paragraph): Paragraph {
    val joined = last.copy(spans = join(last.spans, first.spans))
    val start = joined.text.length - first.text.length
    joined.places = last.places + first.places.map { it.copy(at = it.at + start) }
    return joined
}

internal fun goesOn(last: Paragraph, first: Paragraph): Boolean {
    val (a, b) = last.spans.last() to first.spans.first()
    return first.heading == 0 && last.heading == 0 && first.bullet == 0 && first.firstLine <= 1 && first.tabs.isEmpty() && a.look.size == b.look.size && a.look.font == b.look.font &&
        last.align in listOf(Align.START, Align.BOTH) && first.align in listOf(Align.START, Align.BOTH) && last.rightToLeft == first.rightToLeft &&
        a.text.trimEnd().lastOrNull()?.let { it in ".!?:;" } == false && !b.text.first().isUpperCase()
}

/** One page while it is being worked on. A page in Arabic is mirrored, so everything can be written as if text starts at the left. */
internal class PageItems(val number: Int, private val content: PageContent) {
    val width = content.width
    val height = content.height
    private val page = Area(0f, 0f, width, height)
    val rightToLeft = content.lines.filter { it.straight }.joinToString("") { it.text }.isRightToLeft()
    private var turned = content.lines.filter { !it.straight && it.text.isNotBlank() }
    private val typedOver = typedOver(content.lines.filter { it.straight })
    var pieces = pieces((content.lines.filter { it.straight } - typedOver).map { it.copy(area = it.area.placed()) }, rightToLeft, content.shapes.filter { it.isLine && it.area.height > it.area.width }.map { it.area.placed() })
        private set
    private val fixed = mutableListOf<Fixed>()

    /** The text boxes that lie on other text. Line by line, both would be mixed up. */
    private fun typedOver(lines: List<TextLine>): Set<TextLine> {
        val (typed, own) = lines.filter { it.text.isNotBlank() }.partition { it.isTyped }
        fun covers(a: Area, b: Area) = a.within(b).run { width > 1 && height > 0.25f * minOf(a.height, b.height) }
        val over = typed.filter { one -> own.any { covers(one.area, it.area) } }.toMutableSet()
        while (over.addAll(typed.filter { one -> over.any { it.area.touches(one.area, within = 4f) } })) Unit // the other lines of the same text box
        return over
    }

    private fun Area.mirrored() = Area(this@PageItems.width - right, top, this@PageItems.width - left, bottom)
    private fun Area.placed() = if (rightToLeft) mirrored() else this

    fun findTablesAndPictures(document: DocumentFacts) {
        val shapes = content.shapes.map { if (rightToLeft) it.copy(area = it.area.mirrored()) else it }
            .filter { it.colour != 0xffffff && it.area.width * it.area.height < page.width * page.height * 0.6f }
        pieces = pieces.map { withoutRules(it, shapes) }
        val used = readTables(shapes, document)
        readDrawings(shapes.filter { it !in used })
        readPictures()
        joinPicturesInARow()
        pieces = pieces.map { it.readable() }
    }

    /** MuPDF takes a long line close under some words, as in tables, for underlining. */
    private fun withoutRules(piece: Piece, shapes: List<Shape>): Piece {
        if (piece.spans.none { it.look.has(UNDERLINE) }) return piece
        val isRule = shapes.any { it.isLine && it.area.width > piece.area.width + 2 * piece.size && it.area.touches(piece.area, within = 3f) && it.area.centreY > piece.baseline - 1 }
        return if (!isRule) piece else Piece(piece.area, piece.baseline, piece.spans.map { it.copy(look = it.look.copy(style = it.look.style and UNDERLINE.inv())) }.joined(), piece.stops)
    }

    private fun take(area: Area): List<Piece> {
        val (inside, outside) = pieces.partition { area.contains(it.area.centreX, it.area.centreY) }
        pieces = outside
        return inside
    }

    private fun readTables(shapes: List<Shape>, document: DocumentFacts): Set<Shape> {
        val fills = shapes.filter { it.isBox && !it.isLine }
        val curves = shapes.filter { !it.isBox }
        val used = mutableSetOf<Shape>()
        val drawings = clusters(shapes, within = 4f).filter { parts -> parts.count { !it.isBox } > 2 }.map { it.toSet() }
        for (cluster in clusters(shapes.filter { it.isLine }, within = 2f)) {
            val grid = Grid.of(cluster, fills) ?: continue
            // Boxes in a drawing, with arrows between them
            if (drawings.any { cluster[0] in it }) continue
            if (curves.any { grid.area.contains(it.area.centreX, it.area.centreY) } || pieces.none { grid.area.contains(it.area.centreX, it.area.centreY) }) continue
            val inside = take(grid.area)
            fixed += Fixed(grid.area, grid.withRowsOf(inside).table(inside, rightToLeft, document))
            used += cluster
            used += fills.filter { grid.area.contains(it.area.centreX, it.area.centreY) }
        }
        return used
    }

    private fun readDrawings(shapes: List<Shape>) {
        for (cluster in joined(clusters(shapes, within = 4f))) {
            var area = cluster.map { it.area }.around().within(page)
            val parts = cluster.count { !it.isBox } + cluster.count { it.isBox && !it.isLine }
            if (cluster.all { it.isBox } && parts < 3 || area.width < 40 || area.height < 30) continue
            // Words at the sides of a chart
            repeat(2) { pieces.filter { it.text.length <= 12 && it.area.touches(area, within = 6f) }.forEach { area = area.with(it.area) } }
            val inside = pieces.filter { area.contains(it.area.centreX, it.area.centreY) }
            val hasSentences = inside.any { it.text.length > 45 } || inside.filter { it.text.length > 20 }.sumOf { it.text.length } > 300
            if (hasSentences || inside.isNotEmpty() && parts < 3 || fixed.any { it.area.touches(area) }) continue
            val along = turned.filter { it.area.placed().touches(area, within = 10f) && it.area.height < area.height * 1.2f }
            turned = turned - along.toSet()
            area = (along.map { it.area.placed() } + area).around()
            take(area)
            fixed += Fixed(area, PictureBlock(area.placed().wider(2f).within(page), null, Align.START, 0f))
        }
    }

    /** The parts of one drawing can have some space between them, but no sentences. */
    private fun joined(clusters: List<List<Shape>>): List<List<Shape>> {
        val sentences = pieces.filter { it.text.length > 25 }
        val (parts, others) = clusters.map { it.map { shape -> shape.area }.around() to it }.partition { (_, shapes) -> shapes.any { !it.isBox } }
        val done = mutableListOf<Pair<Area, List<Shape>>>()
        for (part in parts) {
            var now = part
            while (true) {
                val near = done.firstOrNull { (area, _) -> area.touches(now.first, within = 24f) && area.with(now.first).let { both -> sentences.none { it.area.touches(both) } } } ?: break
                done -= near
                now = near.first.with(now.first) to near.second + now.second
            }
            done += now
        }
        return (done + others).map { it.second }
    }

    private fun Area.wider(by: Float) = Area(left - by, top - by, right + by, bottom + by)

    private fun readPictures() {
        val letters = pieces.sumOf { it.text.length } // a few words, as on a poster or a stamped scan, don't make a picture a background
        for (picture in content.pictures) {
            val area = picture.area.placed().within(page)
            val isBackground = area.width * area.height > page.width * page.height * 0.7f && letters > 100
            val isInDrawing = fixed.any { (it.block as? PictureBlock)?.picture == null && it.block is PictureBlock && it.area.contains(area.centreX, area.centreY) }
            if (isBackground || isInDrawing || area.width < 14 || area.height < 14) continue
            fixed += Fixed(area, PictureBlock(picture.area.within(page), picture, Align.START, 0f), take(area))
        }
    }

    /** Pictures next to each other would come one after the other. As one picture they stay as they are. */
    private fun joinPicturesInARow() {
        val row = fixed.filter { it.block is PictureBlock && it.inner.isEmpty() }.sortedBy { it.area.left }.toMutableList()
        while (row.size > 1) {
            val one = row.removeAt(0)
            val other = row.firstOrNull { it.area.within(Area(0f, one.area.top, width, one.area.bottom)).height > 0.7f * maxOf(it.area.height, one.area.height) } ?: continue
            val both = one.area.with(other.area)
            if (other.area.left - one.area.right > width * 0.25f || pieces.any { it.area.touches(both) } || fixed.any { it !== one && it !== other && it.area.touches(both) }) continue
            // With text under each of them they stand in columns
            val middle = (one.area.right + other.area.left) / 2
            val under = pieces.map { it.area }.filter { it.top > both.bottom - 2 && it.top < both.bottom + 40 }
            if (under.any { it.right < middle } && under.any { it.left > middle } && under.none { middle in it.left..it.right }) continue
            val joined = Fixed(both, PictureBlock(both.placed(), null, Align.START, 0f))
            fixed.removeAll(listOf(one, other))
            fixed += joined
            row[row.indexOf(other)] = joined
        }
    }

    fun items(): List<Item> = pieces + fixed

    /** Whether the text goes down to the end of the page. Slides never go on. */
    fun isFull(text: Area): Boolean {
        val bottom = items().maxOfOrNull { it.area.bottom } ?: return false
        return height > width && bottom > height * 0.75f && bottom > text.bottom - text.height * 0.06f && items().sumOf { it.area.height.toDouble() } > text.height * 0.4f &&
            pieces.sumOf { it.area.height.toDouble() } > text.height * 0.15f
    }

    fun remove(gone: Set<Piece>) { pieces = pieces.filter { it !in gone } }

    fun blocks(flow: Flow, left: Float, right: Float, top: Float): List<Block> {
        val items = items()
        val placed = if (items.isEmpty()) emptyList() else flow.blocks(items, left, right)
        var bottom = top
        val flowing = mutableListOf<Placed>()
        for (one in placed) {
            val before = flowing.lastOrNull()
            one.block.places = listOf(Place(0, number, one.area.placed()))
            if (before != null && goesOnInNextColumn(before, one)) {
                flowing[flowing.lastIndex] = Placed(flow.document.hyphens.join(before.block as Paragraph, one.block as Paragraph), one.area, one.room)
                bottom = one.bottom
                continue
            }
            flowing += one
            val space = one.top - bottom
            one.block.before = if (space < 0) 0f else space.coerceAtMost(height * 0.6f)
            // After the end of a column the text goes on further up
            if (space < -20) one.block.before = 8f
            bottom = one.bottom
        }
        return withTyped(flowing.map { it.bottom to it.block }, flow.document, left, right).map { it.finished(left) } + turned.map(::plain)
    }

    /** Text that ends although the next word would have fit is over. */
    private fun goesOnInNextColumn(before: Placed, next: Placed): Boolean {
        val (last, first) = (before.block as? Paragraph ?: return false) to (next.block as? Paragraph ?: return false)
        return next.top < before.bottom - 20 && next.area.left > before.area.right && before.room < next.firstWord && first.text.first().isLetter() && goesOn(last, first)
    }

    /** What was typed over other text comes after the paragraph it lies on. [blocks] are with their bottom. */
    private fun withTyped(blocks: List<Pair<Float, Block>>, document: DocumentFacts, left: Float, right: Float): List<Block> {
        if (typedOver.isEmpty()) return blocks.map { it.second }
        val pieces = pieces(typedOver.map { it.copy(area = it.area.placed()) }, rightToLeft).map { it.readable() }
        val typed = ParagraphMaker(left, right, document).make(rows(pieces).map { row -> row.filterIsInstance<Piece>().asLine() }).groupBy { one ->
            blocks.indexOfFirst { (bottom, _) -> bottom > (one.top + one.bottom) / 2 }.let { if (it < 0) blocks.lastIndex else it }
        }
        fun after(at: Int) = typed[at].orEmpty().map { one -> one.block.also { it.before = 6f; it.places = listOf(Place(0, number, one.area.placed())) } }
        return after(-1) + blocks.flatMapIndexed { at, (_, block) -> listOf(block) + after(at) }
    }

    /** From here on, START and END are seen from the paragraph's own direction, and pictures are where they really were. */
    private fun Block.finished(left: Float): Block = when (this) {
        is Paragraph -> if (rightToLeft == this@PageItems.rightToLeft) this else copy(align = align.turned(), indent = 0f, firstLine = 0f)
        is PictureBlock -> if (this@PageItems.rightToLeft) PictureBlock(area, picture, align.turned(), 0f, before, places) else this
        is TableBlock -> copy(
            indent = if (hasLines) indent - left else indent,
            rows = rows.map { row -> row.map { cell -> cell.copy(paragraphs = cell.paragraphs.map { it.finished(left) as Paragraph }) } },
        )
    }

    private fun Align.turned() = when (this) { Align.START -> Align.END; Align.END -> Align.START; else -> this }

    private fun plain(line: TextLine) = Paragraph(line.spans.map { Span(it.text, it.look.readable()) }, line.spans.maxOf { it.look.size } * 1.2f, before = 8f, places = listOf(Place(0, number, line.area)))
}
