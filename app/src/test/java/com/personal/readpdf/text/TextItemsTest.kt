package com.personal.readpdf.text

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.engine.SearchMatch
import com.personal.readpdf.engine.Shape
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.TextLine
import com.personal.readpdf.export.Cell
import com.personal.readpdf.export.Paragraph
import com.personal.readpdf.export.TableBlock
import com.personal.readpdf.export.layOut
import com.personal.readpdf.library.PageColours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LONG = "and these are so many words that the line is nearly full"

class TextItemsTest {
    private val look = Look("Arial", 10f, 0, 0)
    private fun line(x: Float, y: Float, text: String) = TextLine(Area(x, y - 9, x + text.length * 5, y + 3), y, true, listOf(Span(text, look)))
    private fun page(lines: List<TextLine>, shapes: List<Shape> = emptyList()) = PageContent(400f, 600f, lines, shapes, emptyList())

    /** A page full of text that goes on on the next one. Its last line is too high up to be a footer. */
    private val full = page((0..37).map { line(50f, 72f + it * 12, LONG) })
    private val short = page(listOf(line(50f, 72f, "A first line."), line(50f, 110f, "A second one."), line(50f, 300f, "A third one.")))

    private fun part(pages: List<PageContent>, only: IntRange, goesOn: Boolean = true, unreadable: Set<Int> = emptySet()) =
        Part(only, layOut(pages.mapIndexed { number, page -> number to page }.filter { it.first !in unreadable }, only), unreadable, goesOn)

    private val TextItem.text get() = (block as Paragraph).text

    @Test fun pagesInOneList() {
        val items = items(listOf(part(listOf(short, short), 0..1)))
        assertEquals(listOf("A first line.", "A second one.", "A third one.", "A first line.", "A second one.", "A third one."), items.map { it.text })
        assertEquals("every key is there once", 6, items.map { it.key }.distinct().size)
        assertEquals("the first page needs no number", listOf(emptyList(), emptyList(), emptyList(), listOf(PageStart(0, 1)), emptyList(), emptyList()), items.map { it.starts })
    }

    @Test fun partsAreJoinedWhereTheTextGoesOn() {
        val pages = listOf(full, full, full, full)
        val (one, two) = part(pages, 0..1) to part(pages, 2..3)
        val joined = items(listOf(one, two)).single()
        assertEquals(List(152) { LONG }.joinToString(" "), joined.text)
        assertEquals(listOf(1, 2, 3).map { PageStart(it * 38 * (LONG.length + 1), it) }, joined.starts)
        assertEquals("the same row as before", items(listOf(one)).single().key, joined.key)
        val apart = items(listOf(one, part(pages, 2..3, goesOn = false)))
        assertEquals(listOf(listOf(1), listOf(2, 3)), apart.map { item -> item.starts.map { it.page } })
        assertEquals("not over a gap", 2, items(listOf(part(pages, 0..0), part(pages, 2..3))).size)
    }

    @Test fun aPageThatCantBeReadHasAPlace() {
        val items = items(listOf(part(listOf(short, short, short), 0..2, unreadable = setOf(1))))
        assertEquals(listOf(0, 0, 0, 1, 2, 2, 2), items.map { it.page })
        assertNull(items[3].block)
        assertEquals(listOf(PageStart(0, 1)), items[3].starts)
    }

    @Test fun findsWhatIsAtAPlace() {
        val items = items(listOf(part(listOf(short, full, page(emptyList()), short), 0..3)))
        assertEquals("the top", Spot(0, 0), items.spot(0, 0f))
        assertEquals("between two lines comes the next one", Spot(2, 0), items.spot(0, 200f))
        assertEquals("below all text of a page the next page follows", Spot(3, 0), items.spot(0, 500f))
        val middle = items.spot(1, 312f)!!
        assertEquals(3, middle.item)
        assertEquals("about line 20 of 38", 20f, middle.at / (LONG.length + 1f), 1.5f)
        assertEquals("an empty page", Spot(4, 0), items.spot(2, 0f))
        assertEquals("after the end", Spot(6, 0), items.spot(3, 590f))
        assertNull(emptyList<TextItem>().spot(0, 0f))
    }

    @Test fun columnsThatAreOutOfSightAreSkipped() {
        val narrow = "words in a narrow column of text"
        val columns = page((0..9).map { line(20f, 100f + it * 12, narrow) } + line(20f, 226f, "The left end.") + (0..9).map { line(210f, 100f + it * 12, "Words in a narrow column of text") })
        val items = items(listOf(part(listOf(columns), 0..0)))
        assertEquals(0, items.spot(0, 100f)!!.item)
        assertTrue("zoomed in on the right one", (items[items.spot(0, 100f, left = 200f)!!.item].block as Paragraph).places[0].area.left > 200)
    }

    @Test fun knowsThePlaceOnThePage() {
        val item = items(listOf(part(listOf(full, full), 0..1))).single()
        val all = item.text.length
        assertEquals(0, item.placeAt(0).page)
        assertEquals(63f, item.placeAt(0).y, 3f)
        assertEquals(50f, item.placeAt(0).area.left, 1f)
        val quarter = item.placeAt(all / 4)
        assertEquals("half of the first page", 0, quarter.page)
        assertEquals(302f, quarter.y, 15f)
        assertEquals(1, item.placeAt(all * 3 / 4).page)
        assertEquals("there and back", all * 3 / 4f, listOf(item).spot(1, item.placeAt(all * 3 / 4).y)!!.at.toFloat(), 5f)
    }

    private fun match(page: Int, y: Float, x: Float = 50f, words: String = "words") = SearchMatch().also {
        it.page = page
        it.quads = floatArrayOf(x, y - 9, x + 25, y - 9, x, y + 3, x + 25, y + 3)
        it.match = words
    }

    @Test fun marksMatches() {
        val twice = page(listOf(line(50f, 72f, "Many Words and words"), line(50f, 110f, "More  words. Nothing else")))
        val items = items(listOf(part(listOf(twice), 0..0)))
        val matches = listOf(match(0, 72f, 75f), match(0, 72f, 125f), match(0, 110f, 75f))
        val first = items[0].marked("words", matches, current = 1)
        assertEquals(listOf(5..9, 15..19), first.all)
        assertEquals("the second one in this text", 15..19, first.current)
        val second = items[1].marked("words", matches, current = 1)
        assertEquals(null to 1, second.current to second.all.size)
        assertEquals("spaces can differ", 1, items[1].marked("more words", listOf(match(0, 110f)), 0).all.size)
        assertEquals("no match on this page", emptyList<IntRange>(), items[0].marked("words", listOf(match(3, 72f)), 0).all)
    }

    @Test fun marksMatchesInTables() {
        val cells = listOf(listOf("Name", "Subject", "Mark"), listOf("Ann", "Maths", "8"), listOf("Bo", "Maths", "7"))
        val item = items(listOf(part(listOf(page(cells.flatMapIndexed { row, words -> words.mapIndexed { column, word -> line(50f + column * 100, 100f + row * 16, word) } })), 0..0))).single()
        assertTrue(item.block is TableBlock)
        val marked = item.marked("maths", listOf(match(0, 116f, 150f), match(0, 132f, 150f)), current = 1)
        assertEquals(listOf("Maths", "Maths"), marked.all.map { item.words.substring(it) })
        assertEquals(marked.all[1], marked.current)
    }

    @Test fun colours() {
        assertNull("black text gets the colour of the theme", wordColour(0x101010, PageColours.DARK))
        assertNull(wordColour(0x231f20, PageColours.LIGHT))
        assertEquals(0xcc0000, wordColour(0xcc0000, PageColours.LIGHT))
        val red = wordColour(0xcc0000, PageColours.DARK)!!
        assertTrue("still red, but light enough: ${red.toString(16)}", (red shr 16) > 200 && (red shr 16) > (red and 255) + 60)
    }

    @Test fun listMarks() {
        val lines = listOf(line(50f, 100f, "9. Ninth"), line(50f, 112f, "10. $LONG"), line(68f, 124f, "goes on"), line(50f, 160f, "Plain text"))
        val items = items(listOf(part(listOf(page(lines)), 0..0)))
        assertEquals(listOf("9." to 3, "10." to 4, "" to 0), items.map { (it.block as Paragraph).mark() })
    }

    private fun cell(text: String) = Cell(1, false, null, listOf(Paragraph(listOf(Span(text, look)), 12f)))
    private fun table(widths: List<Float>, vararg rows: List<String>) = TableBlock(widths, rows.map { 12f }, rows.map { row -> row.map(::cell) }, false, 0f)

    @Test fun aTableFillsTheScreenButIsNotWider() {
        val table = table(listOf(180f, 200f, 25f), listOf("Name", "Subject", "Mark"), listOf("Ann", "Maths", "8"))
        val widths = columnWidths(table, em = 16f, bodySize = 10f, room = 340f)
        assertEquals("nothing is cut off at the side", 340f, widths.sum(), 0.1f)
        assertTrue("$widths: Mark fits", widths[2] >= 4 * 0.6f * 16)
    }

    @Test fun aTableWithoutRoomKeepsItsWords() {
        val words = List(8) { "considerable" }
        val widths = columnWidths(table(List(8) { 70f }, words), em = 16f, bodySize = 10f, room = 340f)
        assertTrue("$widths", widths.all { it >= 12 * 0.6f * 16 } && widths.sum() > 340f)
    }

    @Test fun aLongWordGetsTheRoomThatIsLeft() {
        val widths = columnWidths(table(listOf(40f, 40f), listOf("someone@example", "8")), em = 16f, bodySize = 10f, room = 340f)
        assertTrue("$widths", widths[0] >= 15 * 0.6f * 16 && widths.sum() <= 340f)
    }

    @Test fun spaceBetweenParagraphs() {
        val line = Paragraph(listOf(Span("Street 1", look)), 12f)
        assertEquals("lines of an address", 0.1f, gapAbove(TextItem(2, 0, line), TextItem(1, 0, line)))
        assertEquals("on a new page nobody knows", 0.8f, gapAbove(TextItem(2, 1, line, listOf(PageStart(0, 1))), TextItem(1, 0, line)))
    }
}
