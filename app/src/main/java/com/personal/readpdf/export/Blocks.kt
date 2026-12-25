package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.Picture
import com.personal.readpdf.engine.Span

/** Where the lines of a paragraph begin and end. START is the left side, or the right one in Arabic and Hebrew. */
enum class Align { START, CENTRE, END, BOTH }

/** A piece of the text of the new file. All measures are in points. */
sealed interface Block {
    /** The empty space above it. */
    var before: Float
    /** Where it was in the PDF. Text that goes on in another column or on another page has a place for each part. */
    var places: List<Place>
}

/** The part of a text that begins with letter [at] was on [page], in [area]. Pages count from 0. */
data class Place(val at: Int, val page: Int, val area: Area)

/** [indent] is for all lines, [firstLine] is added to it for the first one and is negative if that sticks out. */
data class Paragraph(
    val spans: List<Span>,
    val lineHeight: Float,
    val align: Align = Align.START,
    val indent: Float = 0f,
    val firstLine: Float = 0f,
    val tabs: List<Float> = emptyList(),
    val heading: Int = 0, // 1 to 3, or 0
    val bullet: Int = 0, // 1 is •, 2 is ◦, 0 is none
    val rightToLeft: Boolean = false,
    override var before: Float = 0f,
    override var places: List<Place> = emptyList(),
) : Block {
    val text get() = spans.joinToString("") { it.text }
}

/** A cell covers [columns] columns. [continues] means that it is joined to the one above. */
data class Cell(val columns: Int, val continues: Boolean, val colour: Int?, val paragraphs: List<Paragraph>, val isInTheMiddle: Boolean = false)

data class TableBlock(
    val widths: List<Float>, val heights: List<Float>, val rows: List<List<Cell>>,
    val hasLines: Boolean, val indent: Float, val rightToLeft: Boolean = false, override var before: Float = 0f,
    override var places: List<Place> = emptyList(),
) : Block

/** A drawing if there is no [picture]: then it is what the page looks like in [area]. */
class PictureBlock(val area: Area, val picture: Picture?, val align: Align, val indent: Float, override var before: Float = 0f, override var places: List<Place> = emptyList()) : Block

/** [page] counts from 0. Not [startsPage] means that the page before was full, so the text just goes on. */
class PageBlocks(val page: Int, val width: Float, val height: Float, val blocks: List<Block>, val startsPage: Boolean = true)

/** Where the text begins and ends on pages of one size: the distances from the sides of the page. */
data class Margins(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Lines that are on every page. In [paragraphs] the page number is [PAGE_NUMBER]. */
class Running(val paragraphs: List<Paragraph>, val distance: Float)

const val PAGE_NUMBER = "\uE000"

/** Pages in a row with the same size and margins belong to one [Section]. */
class Section(val margins: Margins, val pages: List<PageBlocks>)

class Laid(val sections: List<Section>, val header: Running? = null, val footer: Running? = null, val firstNumber: Int = 1, val firstPageIsPlain: Boolean = false) {
    internal var hyphens = Hyphens()
}
