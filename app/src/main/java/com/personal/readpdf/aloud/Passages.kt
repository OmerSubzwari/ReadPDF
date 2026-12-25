package com.personal.readpdf.aloud

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.export.layOut
import com.personal.readpdf.text.Part
import com.personal.readpdf.text.items
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val PAGES = 8 // at a time
private const val AROUND = 2 // more pages before and after them, to recognise headers
private const val MOST_KEPT = 3
private const val FEW_LETTERS = 20 // for a page
private const val SLACK = 4f // points; the top line may be a little above the screen

/**
 * The sentences of a PDF. Only the ones near the voice are kept. [read] gives what is on a page and [locate] the lines
 * of a piece on it, eight numbers for each, or nothing if they can't be found.
 */
class Passages(private val count: Int, private val read: suspend (Int) -> PageContent?, private val locate: suspend (Piece) -> FloatArray) {
    private val kept = linkedMapOf<Int, List<Sentence>>() // the last one was needed last
    private val loading = Mutex()

    suspend fun lines(piece: Piece): FloatArray = locate(piece).takeIf { it.isNotEmpty() } ?: piece.area.run { floatArrayOf(left, top, right, top, left, bottom, right, bottom) }

    /** The first sentence that begins on [page] at [y] or later. What ends at the left of [left] doesn't count. [byShare] is for places in text mode. */
    suspend fun from(page: Int, y: Float, left: Float = 0f, byShare: Boolean = false): Sentence? {
        for (part in page / PAGES..(count - 1) / PAGES) {
            for (sentence in part(part)) if (sentence.pieces[0].isAfter(page, y, left, byShare)) return sentence
        }
        return null
    }

    private suspend fun Piece.isAfter(page: Int, y: Float, left: Float, byShare: Boolean): Boolean = when {
        this.page != page -> this.page > page
        area.bottom <= y || area.right <= left -> false
        area.top >= y - SLACK -> true
        byShare -> area.top + area.height * share >= y - SLACK
        else -> lines(this)[1] >= y - SLACK
    }

    /** The sentence at a place on a page, or the first one below it. */
    suspend fun at(page: Int, x: Float, y: Float): Sentence? {
        val near = part(page / PAGES).flatMap { sentence -> sentence.pieces.filter { it.page == page && it.area.contains(x, y) }.map { sentence to lines(it) } }
        return near.minByOrNull { (_, lines) -> distance(lines, x, y) }?.first ?: from(page, y)
    }

    /** The one around the letter in text mode that comes after [share] of the text in [area]. */
    suspend fun inText(page: Int, area: Area, share: Float): Sentence? {
        val near = part(page / PAGES).filter { sentence -> sentence.pieces.any { it.page == page && it.area.contains(area.centreX, area.centreY) } }
        return near.lastOrNull { sentence -> sentence.pieces.any { it.page == page && it.share <= share + 0.0001f } } ?: near.firstOrNull() ?: from(page, area.top)
    }

    suspend fun after(sentence: Sentence): Sentence? {
        val number = partOf(sentence)
        val part = part(number)
        part.getOrNull(part.indexOf(sentence) + 1)?.let { return it }
        for (next in number + 1..(count - 1) / PAGES) part(next).firstOrNull { !it.isIn(part) }?.let { return it }
        return null
    }

    suspend fun before(sentence: Sentence): Sentence? {
        val number = partOf(sentence)
        val part = part(number)
        val before = if (number > 0) part(number - 1) else emptyList()
        part.getOrNull(part.indexOf(sentence) - 1)?.takeIf { !it.isIn(before) }?.let { return it }
        for (last in number - 1 downTo 0) part(last).lastOrNull()?.let { return it }
        return null
    }

    /** The first words of the part with [page], to find out which language they are in. */
    suspend fun sample(page: Int): String = part(page / PAGES).joinToString(" ") { it.spoken }.take(1000)

    /** Whether there are only a few letters on the pages around [page], as if most of them were pictures. */
    suspend fun hasHardlyAnyText(page: Int): Boolean {
        val first = page / PAGES * PAGES
        return part(page / PAGES).sumOf { sentence -> sentence.spoken.count(Char::isLetterOrDigit) } < FEW_LETTERS * minOf(PAGES, count - first)
    }

    /** Whether the [part] before has it already, because its last text goes on there. */
    private fun Sentence.isIn(part: List<Sentence>) = part.takeLast(1).flatMap { it.pieces }.any { it.page == page && it.area.contains(pieces[0].area.centreX, pieces[0].area.centreY) }

    private suspend fun partOf(sentence: Sentence): Int {
        kept.entries.find { (_, all) -> all.any { it == sentence } }?.let { return it.key }
        val number = sentence.page / PAGES
        return if (sentence in part(number)) number else number - 1
    }

    private suspend fun part(number: Int): List<Sentence> = loading.withLock {
        val part = kept.remove(number) ?: load(number)
        kept[number] = part
        if (kept.size > MOST_KEPT) kept.remove(kept.keys.first())
        part
    }

    /** One more page is laid out, because the last text may go on there. */
    private suspend fun load(number: Int): List<Sentence> {
        val pages = number * PAGES..minOf(number * PAGES + PAGES, count) - 1
        val laid = pages.first..minOf(pages.last + 1, count - 1)
        val contents = (maxOf(0, laid.first - AROUND)..minOf(count - 1, laid.last + AROUND)).mapNotNull { page -> read(page)?.let { page to it } }
        return withContext(Dispatchers.Default) { sentences(items(listOf(Part(laid, layOut(contents, laid)))).filter { it.page in pages }) }
    }
}

private fun distance(lines: FloatArray, x: Float, y: Float) = (lines.indices step 8).minOf { at ->
    val (left, right) = listOf(lines[at], lines[at + 2], lines[at + 4], lines[at + 6]).let { it.min() to it.max() }
    val (top, bottom) = listOf(lines[at + 1], lines[at + 3], lines[at + 5], lines[at + 7]).let { it.min() to it.max() }
    maxOf(left - x, x - right, 0f) + 8 * maxOf(top - y, y - bottom, 0f) // another line counts for more than another word
}
