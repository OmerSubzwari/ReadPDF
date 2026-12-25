package com.personal.readpdf.text

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.SearchMatch
import com.personal.readpdf.export.Block
import com.personal.readpdf.export.Laid
import com.personal.readpdf.export.Paragraph
import com.personal.readpdf.export.TableBlock
import com.personal.readpdf.export.goesOn
import com.personal.readpdf.export.join
import com.personal.readpdf.library.PageColours
import com.personal.readpdf.reader.colourMatrix
import kotlin.math.abs
import kotlin.math.roundToInt

/** Some [pages] in a row, laid out. With [goesOn], its first text is joined to the end of the part before if it belongs there. */
class Part(val pages: IntRange, val laid: Laid, val unreadable: Set<Int> = emptySet(), val goesOn: Boolean = true)

/** The text from letter [at] on is on [page]. */
data class PageStart(val at: Int, val page: Int)

/** A row of the list: a paragraph, a table, a picture, or without a [block] the news that [page] can't be read. */
data class TextItem(val key: Long, val page: Int, val block: Block?, val starts: List<PageStart> = emptyList()) {
    /** All its words. Those of a table are in the order of its [cells]. */
    val words: String by lazy {
        when (block) {
            is Paragraph -> block.text
            is TableBlock -> block.cells.joinToString("\n") { it.text }
            else -> ""
        }
    }
}

/** What a table says, row by row. */
val TableBlock.cells get() = rows.flatten().flatMap { it.paragraphs }

private const val MOST_ON_A_PAGE = 100_000L

fun items(parts: List<Part>): List<TextItem> {
    val items = mutableListOf<TextItem>()
    parts.forEachIndexed { index, part ->
        val pages = part.laid.sections.flatMap { it.pages }
        val own = pages.flatMap { page -> page.blocks.mapIndexed { at, block -> TextItem(page.page * MOST_ON_A_PAGE + at, page.page, block) } } +
            part.unreadable.filter { it in part.pages }.map { TextItem(it * MOST_ON_A_PAGE, it, null) }
        var rest = own.sortedBy { it.key }
        val last = items.lastOrNull()?.block as? Paragraph
        val first = rest.firstOrNull()?.block as? Paragraph
        val follows = index > 0 && part.goesOn && parts[index - 1].pages.last + 1 == part.pages.first && pages.firstOrNull()?.startsPage == false
        if (follows && last != null && first != null && goesOn(last, first)) {
            items[items.lastIndex] = items.last().copy(block = part.laid.hyphens.join(last, first))
            rest = rest.drop(1)
        }
        items += rest
    }
    // Nobody needs to be told that the first page begins at the top
    var page = maxOf(0, (parts.firstOrNull()?.pages?.first ?: 0) - 1)
    return items.map { item ->
        val places = item.block?.places?.map { PageStart(it.at, it.page) } ?: listOf(PageStart(0, item.page))
        val starts = places.filter { start -> (start.page > page).also { if (it) page = start.page } }
        if (starts.isEmpty()) item else item.copy(starts = starts)
    }
}

/** Letter [at] of the row with number [item]. */
data class Spot(val item: Int, val at: Int)

/** What is on [page] at [y] or follows there. What ends at the left of [left] doesn't count. */
fun List<TextItem>.spot(page: Int, y: Float, left: Float = 0f): Spot? {
    forEachIndexed { index, item ->
        if (item.block == null && item.page == page) return Spot(index, 0)
        val places = item.block?.places.orEmpty()
        val number = places.indexOfFirst { it.page > page || it.page == page && it.area.bottom > y && it.area.right > left }
        if (number < 0) return@forEachIndexed
        val place = places[number]
        val share = if (place.page > page) 0f else ((y - place.area.top) / place.area.height.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return Spot(index, place.at + ((item.end(number) - place.at) * share).toInt())
    }
    return if (isEmpty()) null else Spot(lastIndex, 0)
}

/** Where the part of the text with [number] ends. */
private fun TextItem.end(number: Int): Int = block!!.places.getOrNull(number + 1)?.at ?: if (block is Paragraph) words.length else 0

/** [y] is where on [page] it is, [area] is the whole part of the text there. */
data class PlaceOnPage(val page: Int, val y: Float, val area: Area)

fun TextItem.placeAt(at: Int): PlaceOnPage {
    val places = block?.places.orEmpty()
    val number = places.indexOfLast { it.at <= at }
    if (number < 0) return PlaceOnPage(page, 0f, Area(0f, 0f, 0f, 0f))
    val place = places[number]
    val length = end(number) - place.at
    val share = if (length > 0) ((at - place.at).toFloat() / length).coerceIn(0f, 1f) else 0f
    return PlaceOnPage(place.page, place.area.top + place.area.height * share, place.area)
}

/** Parts of [TextItem.words] that were searched for, and the one being looked at. */
data class Marked(val all: List<IntRange> = emptyList(), val current: IntRange? = null)

/** The search only knows places on pages, so the words are looked up again in the text. */
fun TextItem.marked(query: String, matches: List<SearchMatch>, current: Int): Marked {
    val places = block?.places.orEmpty()
    if (words.isEmpty() || query.isBlank()) return Marked()
    fun placeOf(match: SearchMatch) = places.indexOfFirst { it.page == match.page && it.area.contains((match.quads[0] + match.quads[6]) / 2, (match.quads[1] + match.quads[7]) / 2) }
    val here = matches.withIndex().filter { it.value.page in places.first().page..places.last().page && placeOf(it.value) >= 0 }
    if (here.isEmpty()) return Marked()
    val pattern = query.trim().split(Regex("\\s+")).joinToString("\\s+") { Regex.escape(it) }
    val found = Regex(pattern, RegexOption.IGNORE_CASE).findAll(words).map { it.range }.toList()
    val looked = here.indexOfFirst { it.index == current }
    if (looked < 0 || found.isEmpty()) return Marked(found)
    if (found.size == here.size) return Marked(found, found[looked])
    // One of them is written differently in the text, so take the nearest
    val match = here[looked].value
    val at = listOf(this).spot(match.page, (match.quads[1] + match.quads[7]) / 2, left = match.quads[0])?.at ?: 0
    return Marked(found, found.minBy { abs(it.first - at) })
}

/** The number or letter of a list item, and where its text begins. */
fun Paragraph.mark(): Pair<String, Int> {
    val end = if (firstLine < 0 && bullet == 0) text.indexOf('\t') else -1
    return if (end in 1..8) text.substring(0, end) to end + 1 else "" to 0
}

/** Null for text that is nearly black: it gets the usual colour of text. The others change like the colours of a page. */
fun wordColour(colour: Int, colours: PageColours): Int? {
    val parts = listOf(colour shr 16 and 255, colour shr 8 and 255, colour and 255)
    if (parts.max() < 80) return null
    val matrix = colourMatrix(colours) ?: return colour
    return (0..2).fold(0) { all, row ->
        val value = (0..2).fold(matrix[row * 5 + 4]) { sum, column -> sum + matrix[row * 5 + column] * parts[column] }
        (all shl 8) or value.roundToInt().coerceIn(0, 255)
    }
}
