package com.personal.readpdf.export

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.BOLD
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.engine.Picture
import com.personal.readpdf.engine.Shape
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.TextLine
import com.personal.readpdf.engine.UNDERLINE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LONG = "and these are so many words that the line is nearly full"
private const val LESS = "and these are not as many words but it is nearly full"

/** In these tests every letter is half as wide as the text is high. */
class LayoutTest {
    private val look = Look("Arial", 10f, 0, 0)
    private fun line(x: Float, y: Float, text: String, look: Look = this.look, width: Float = text.length * look.size / 2) =
        TextLine(Area(x, y - look.size * 0.9f, x + width, y + look.size * 0.3f), y, true, listOf(Span(text, look)))

    /** Lines of [text] under each other, 12 points apart. */
    private fun lines(x: Float, y: Float, vararg text: String, look: Look = this.look, width: Float? = null) =
        text.mapIndexed { row, words -> line(x, y + row * 12, words, look, width ?: (words.length * look.size / 2)) }

    private fun box(left: Int, top: Int, right: Int, bottom: Int, colour: Int = 0) = Shape(Area(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()), colour, true)
    private fun page(lines: List<TextLine>, shapes: List<Shape> = emptyList(), pictures: List<Picture> = emptyList()) = PageContent(400f, 600f, lines, shapes, pictures)
    private fun laid(vararg pages: PageContent) = layOut(pages.mapIndexed { number, page -> number to page })
    private fun blocks(lines: List<TextLine>, shapes: List<Shape> = emptyList(), pictures: List<Picture> = emptyList()) =
        laid(page(lines, shapes, pictures)).sections.single().pages.single().blocks
    private fun List<Block>.texts() = map { (it as Paragraph).text }

    // 56 letters are 280 points wide: from 50 to 330
    private val body = lines(50f, 300f, LONG, LESS, LONG, "the end.")

    @Test fun linesOfAParagraphAreJoined() {
        val paragraph = blocks(body).single() as Paragraph
        assertEquals("$LONG $LESS $LONG the end.", paragraph.text)
        assertEquals(1, paragraph.spans.size)
        assertEquals(12f, paragraph.lineHeight, 0.1f)
        assertEquals(Align.START, paragraph.align)
    }

    @Test fun aGapSeparatesParagraphs() {
        val blocks = blocks(lines(50f, 100f, LONG, LONG) + lines(50f, 134f, LONG, "end"))
        assertEquals(listOf("$LONG $LONG", "$LONG end"), blocks.texts())
        assertEquals(10f, blocks[1].before, 0.5f)
    }

    @Test fun aShortLineEndsAParagraph() = assertEquals(
        listOf("$LONG end.", "$LONG $LONG done."), blocks(lines(50f, 100f, LONG, "end.", LONG, LONG, "done.")).texts(),
    )

    /** The next word is only judged by its letters, and these are wide ones. */
    @Test fun aWideWordDoesNotFit() {
        val lines = listOf("words that go from one side to the other of it" to 250f, "words that leave some room at the end" to 195f, "wammwomma and then it is still in it, till it will" to 250f, "end." to 20f)
        assertEquals(1, blocks(lines.mapIndexed { row, (text, width) -> line(50f, 100f + row * 12, text, width = width) }).size)
    }

    @Test fun shortLinesStayLines() = assertEquals(listOf("Ann Smith", "Long Street Name 12", "1234 Town", "Norway"), blocks(body + lines(50f, 100f, "Ann Smith", "Long Street Name 12", "1234 Town", "Norway")).texts().take(4))

    @Test fun anIndentStartsAParagraph() {
        val blocks = blocks(lines(50f, 100f, LONG, LONG) + line(62f, 124f, LONG, width = 268f) + lines(50f, 136f, LONG, LESS))
        assertEquals(listOf("$LONG $LONG", "$LONG $LONG $LESS"), blocks.texts())
        assertEquals(12f, (blocks[1] as Paragraph).firstLine, 0.5f)
    }

    @Test fun narrowerTextIsJoinedToo() {
        val quote = "a quote that is written much narrower"
        val blocks = blocks(lines(90f, 100f, quote, quote, quote, "end") + body)
        assertEquals("$quote $quote $quote end", (blocks[0] as Paragraph).text)
        assertEquals(40f, (blocks[0] as Paragraph).indent, 0.5f)
    }

    @Test fun headings() {
        val title = Look("Arial", 24f, 0, BOLD)
        val chapter = Look("Arial", 16f, 0, 0)
        val blocks = blocks(listOf(line(50f, 60f, "The title", title), line(50f, 90f, "A chapter", chapter)) + lines(50f, 110f, LONG, "text.") + body)
        assertEquals(listOf(1, 2, 0, 0), blocks.map { (it as Paragraph).heading })
        assertEquals("a heading keeps its look", title, (blocks[0] as Paragraph).spans[0].look)
    }

    @Test fun boldLineAboveTextStaysApart() = assertEquals(
        listOf("Bold words that nearly fill the whole line of the page..", "$LONG end."),
        blocks(lines(50f, 88f, "Bold words that nearly fill the whole line of the page..", look = look.copy(style = BOLD)) + lines(50f, 100f, LONG, "end.")).texts(),
    )

    @Test fun alignment() {
        val justified = lines(50f, 400f, LONG, "$LONG xx", LONG, "end.", width = 280f).mapIndexed { row, it -> if (row == 3) line(50f, 436f, "end.") else it }
        val blocks = blocks(listOf(line(167.5f, 60f, "Centred12"), line(280f, 90f, "right side")) + body + justified) // 45 and 50 wide
        assertEquals(listOf(Align.CENTRE, Align.END, Align.START, Align.BOTH), blocks.map { (it as Paragraph).align })
    }

    @Test fun bullets() {
        val blocks = blocks(listOf(line(50f, 100f, "•"), line(68f, 100f, "First"), line(50f, 112f, "•"), line(68f, 112f, "$LONG "), line(68f, 124f, "goes on"), line(68f, 136f, "◦ inner")) + body)
        assertEquals(listOf("First", "$LONG goes on", "inner"), blocks.texts().take(3))
        assertEquals(listOf(1, 1, 2), blocks.take(3).map { (it as Paragraph).bullet })
        assertEquals(18f, (blocks[1] as Paragraph).indent, 0.5f)
        assertEquals(-18f, (blocks[1] as Paragraph).firstLine, 0.5f)
    }

    @Test fun numbersStayAsTyped() {
        val blocks = blocks(listOf(line(50f, 100f, "9. Ninth"), line(50f, 112f, "10. $LONG"), line(68f, 124f, "goes on"), line(50f, 136f, "11. Last")) + body)
        assertEquals(listOf("9.\tNinth", "10.\t$LONG goes on", "11.\tLast"), blocks.texts().take(3))
        assertEquals(18f, (blocks[1] as Paragraph).indent, 0.5f)
        assertEquals(-18f, (blocks[1] as Paragraph).firstLine, 0.5f)
    }

    @Test fun hyphens() {
        assertEquals("remarkable $LONG", (blocks(lines(50f, 100f, "${LONG.dropLast(10)}remark-", "able $LONG")).single() as Paragraph).text.takeLast(LONG.length + 11))
        assertTrue("1914-", (blocks(lines(50f, 100f, "${LONG.dropLast(5)}1914-", "1918 was")).single() as Paragraph).text.endsWith("1914-1918 was"))
    }

    @Test fun realHyphensStay() {
        val lines = lines(50f, 100f, "${LONG.dropLast(12)} position-", "wise and it is a position-wise thing of the well-", "known kind that is known to do well and it is self-", "to-self done.")
        val text = (blocks(lines).single() as Paragraph).text
        assertTrue(text, "position-wise and" in text && "well-known kind" in text && "self-to-self" in text)
    }

    /** Lines that end at the right side can have wide spaces. */
    @Test fun aWideSpaceDoesNotCutALine() {
        val lines = lines(50f, 100f, LONG, LESS) + line(50f, 124f, "and these are so many words") + line(205f, 124f, "that the lines are nearly") + lines(50f, 136f, LONG, "end.")
        assertEquals("$LONG $LESS and these are so many words that the lines are nearly $LONG end.", (blocks(lines).single() as Paragraph).text)
    }

    @Test fun namesInARowAboveACentredLine() {
        val blocks = blocks(listOf(line(70f, 100f, "Ann Smith"), line(160f, 100f, "Bo Jones"), line(260f, 100f, "Cy Brown"), line(142.5f, 114f, "The University 1234")) + body) // 95 wide
        assertEquals(listOf("Ann Smith\tBo Jones\tCy Brown", "The University 1234"), blocks.texts().take(2))
    }

    @Test fun centredColumns() {
        fun centred(x: Float, y: Float, text: String) = line(x - text.length * 2.5f, y, text)
        val rows = listOf("Ann" to "Bo", "University one" to "Another place", "ann@example.com" to "bo@example.com")
        val table = blocks(rows.flatMapIndexed { row, (a, b) -> listOf(centred(110f, 100f + row * 12, a), centred(260f, 100f + row * 12, b)) } + body)[0] as TableBlock
        assertEquals(listOf(Align.CENTRE), table.rows.flatten().map { it.paragraphs[0].align }.distinct())
        assertTrue("room for the longest text: ${table.widths}", table.widths[0] > 90)
    }

    @Test fun cellTextInTheMiddleStaysThere() {
        val table = blocks(listOf(line(55f, 114f, "a"), line(255f, 142f, "b")) + body, grid)[0] as TableBlock
        assertTrue(table.rows[0][0].isInTheMiddle)
        assertTrue(table.rows[1][2].isInTheMiddle)
    }

    // 12 points apart from 60 to 540, so the page is full
    private fun fullPage(last: String) = page((0..39).map { line(50f, 60f + it * 12, if (it % 2 == 0) LONG else LESS) } + line(50f, 540f, last))

    @Test fun fullPagesFlowOn() {
        val pages = laid(fullPage("$LONG"), page(lines(50f, 60f, "goes on here.") + lines(50f, 90f, LONG, "new"))).sections.single().pages
        assertEquals(false, pages[1].startsPage)
        assertTrue((pages[0].blocks.last() as Paragraph).text.endsWith("$LONG goes on here."))
        assertEquals(listOf("$LONG new"), pages[1].blocks.texts())
    }

    @Test fun aFinishedParagraphIsNotJoinedWithTheNextPage() {
        val pages = laid(fullPage("The end."), page(lines(50f, 60f, LONG, "new"))).sections.single().pages
        assertEquals(listOf("$LONG new"), pages[1].blocks.texts())
    }

    @Test fun aPageThatEndsEarlyKeepsItsBreak() = assertTrue(laid(page(body), page(body)).sections.single().pages.all { it.startsPage })

    /** Text mode asks for a few pages at a time, with the ones around them only to compare. */
    @Test fun onlySomeOfThePages() {
        val pages = (0..3).map { number -> number to page((0..39).map { line(50f, 72f + it * 12, if (it % 2 == 0) LONG else LESS) } + line(50f, 30f, "My report")) }
        val laid = layOut(pages, only = 1..2)
        val (one, two) = laid.sections.single().pages
        assertEquals(listOf(1, 2), listOf(one.page, two.page))
        assertFalse("the page before was full", one.startsPage)
        assertTrue("nothing of page 0 or 3", (one.blocks + two.blocks).flatMap { it.places }.all { it.page in 1..2 })
        assertFalse("My report" in (one.blocks + two.blocks).texts().joinToString())
        assertEquals("goes on on page 2", listOf(1, 2), one.blocks.single().places.map { it.page })
        assertTrue(layOut(pages, only = 0..0).sections.single().pages.single().startsPage)
    }

    @Test fun everyBlockKnowsItsPlace() {
        val blocks = blocks(lines(50f, 100f, LONG, "end.") + lines(50f, 200f, "A line"), pictures = listOf(picture(60f, 300f, 200f, 400f)))
        assertEquals(listOf(50f, 50f, 60f), blocks.map { it.places.single().area.left })
        assertEquals(100f, blocks[0].places.single().area.top, 12f)
        assertEquals(300f, blocks[2].places.single().area.top, 1f)
    }

    @Test fun columnsComeOneAfterTheOther() {
        val narrow = "words in a narrow column of text"
        val blocks = blocks(listOf(line(50f, 60f, "A line that is so wide that it goes over both of the columns", look.copy(size = 10.5f))) +
            lines(50f, 100f, narrow, narrow, narrow, "left end") + lines(230f, 100f, narrow, narrow, narrow, "right end") + lines(50f, 180f, LONG, "after"))
        assertEquals(listOf("A line that is so wide that it goes over both of the columns", "$narrow $narrow $narrow left end", "$narrow $narrow $narrow right end", "$LONG after"), blocks.texts())
        assertEquals("the second column isn't pushed to the right", 0f, (blocks[2] as Paragraph).indent, 0.5f)
    }

    @Test fun textGoesOnInTheNextColumn() {
        val narrow = "words in a narrow column of text"
        val left = lines(50f, 100f, narrow, narrow, narrow, narrow, narrow)
        val blocks = blocks(left + lines(230f, 100f, "and it goes on in the next column", narrow, narrow, "end.") + line(230f, 160f, "Another one"))
        assertEquals(listOf("$narrow $narrow $narrow $narrow $narrow and it goes on in the next column $narrow $narrow end.", "Another one"), blocks.texts())
        val (first, second) = blocks[0].places
        assertEquals("where the second part begins in the text", 5 * (narrow.length + 1), second.at)
        assertEquals(listOf(50f, 230f), listOf(first.area.left, second.area.left))
        assertEquals(listOf(0, 0), listOf(first.page, second.page))
    }

    private fun TableBlock.texts() = rows.map { row -> row.map { cell -> cell.paragraphs.joinToString("/") { it.text } } }

    @Test fun tableWithoutLines() {
        val cells = listOf(listOf("Name", "Subject", "Mark"), listOf("Ann", "Maths", "8"), listOf("Bo", "Physics", "7"))
        val lines = cells.flatMapIndexed { row, words -> words.mapIndexed { column, word -> line(50f + column * 100, 100f + row * 16, word) } }
        val table = blocks(lines + body)[0] as TableBlock
        assertEquals(cells, table.texts())
        assertEquals(false, table.hasLines)
        assertEquals(100f, table.widths[0], 5f)
    }

    @Test fun cellsOfMoreLinesStayTogether() {
        val lines = listOf(line(50f, 100f, "Ann"), line(150f, 100f, "likes maths and"), line(150f, 112f, "physics"), line(50f, 130f, "Bo"), line(150f, 130f, "history"))
        assertEquals(listOf(listOf("Ann", "likes maths and physics"), listOf("Bo", "history")), (blocks(lines + body)[0] as TableBlock).texts().map { row -> row.map { it.replace("/", " ") } })
    }

    // Two rows and three columns from 50 to 350, the first row in one piece, the last column of rows 2 and 3 joined
    private val grid = listOf(box(50, 100, 350, 101), box(50, 120, 350, 121), box(50, 140, 251, 141), box(50, 160, 350, 161), box(50, 100, 51, 161), box(150, 120, 151, 161), box(250, 120, 251, 161), box(350, 100, 351, 161))

    @Test fun tableWithLines() {
        val lines = listOf(line(55f, 114f, "Header", look.copy(colour = 0xffffff)), line(55f, 134f, "a"), line(155f, 134f, "b"), line(255f, 134f, "both"), line(55f, 154f, "c"), line(155f, 154f, "d"))
        val table = blocks(lines + body, grid + box(50, 100, 350, 120, 0x204060))[0] as TableBlock
        assertEquals(listOf(listOf("Header"), listOf("a", "b", "both"), listOf("c", "d", "")), table.texts())
        assertEquals(3, table.rows[0][0].columns)
        assertEquals(0x204060, table.rows[0][0].colour)
        assertEquals("white on a colour stays white", 0xffffff, table.rows[0][0].paragraphs[0].spans[0].look.colour)
        assertNull(table.rows[1][0].colour)
        assertEquals(listOf(false, false, true), table.rows[2].map { it.continues })
        table.widths.forEach { assertEquals(100f, it, 1f) }
        assertTrue(table.hasLines)
    }

    // Lines only around the table, under its first row and between its two columns
    private val fewLines = listOf(box(50, 100, 250, 101), box(50, 120, 250, 121), box(50, 170, 250, 171), box(150, 100, 151, 171))

    @Test fun rowsWithoutLinesBetweenThem() {
        val lines = listOf("Name" to "Mark", "Ann" to "8", "Bo" to "7", "Cy" to "9").flatMapIndexed { row, (a, b) -> listOf(line(55f, 114f + row * 16, a), line(190f, 114f + row * 16, b)) }
        assertEquals(listOf(listOf("Name", "Mark"), listOf("Ann", "8"), listOf("Bo", "7"), listOf("Cy", "9")), (blocks(lines + body, fewLines)[0] as TableBlock).texts())
    }

    @Test fun rowsInANarrowTable() {
        val lines = listOf("18 layers" to "27.94", "34 layers" to "28.54").flatMapIndexed { row, (a, b) -> listOf(line(55f, 134f + row * 14, a, width = 43f), line(105f, 134f + row * 14, b, width = 25f)) }
        val narrow = listOf(box(50, 120, 134, 121), box(50, 155, 134, 156), box(100, 120, 101, 138), box(100, 138, 101, 156)) // the upright line has a part for each row
        assertEquals(listOf(listOf("18 layers", "27.94"), listOf("34 layers", "28.54")), (blocks(lines + body, narrow)[0] as TableBlock).texts())
    }

    @Test fun textOverMoreLinesInACellStaysTogether() {
        val lines = listOf(line(55f, 114f, "Name"), line(155f, 114f, "About")) + lines(55f, 132f, "a long name that", "goes on", width = 90f) + lines(155f, 132f, "and some words to", "say", width = 90f)
        assertEquals(listOf(listOf("Name", "About"), listOf("a long name that goes on", "and some words to say")), (blocks(lines + body, fewLines)[0] as TableBlock).texts().map { row -> row.map { it.replace("/", " ") } })
    }

    @Test fun aLineOfATableIsNoUnderlining() {
        val underlined = look.copy(style = UNDERLINE)
        val table = blocks(listOf(line(55f, 118f, "Name", underlined), line(155f, 118f, "Mark", underlined), line(55f, 134f, "Ann"), line(155f, 134f, "8")) + body, fewLines)[0] as TableBlock
        assertEquals(0, table.rows[0][0].paragraphs[0].spans[0].look.style)
        val text = blocks(listOf(line(50f, 100f, "Under", underlined)) + body, listOf(box(50, 101, 75, 102)))[0] as Paragraph
        assertEquals(UNDERLINE, text.spans[0].look.style)
    }

    @Test fun columnsThatStartWithPictures() {
        val narrow = "words in a narrow column of text"
        val blocks = blocks(lines(50f, 180f, narrow, narrow, narrow, "left end") + lines(230f, 170f, narrow, narrow, narrow, "right end"), pictures = listOf(picture(80f, 60f, 180f, 160f), picture(260f, 60f, 360f, 150f)))
        assertEquals(listOf("picture", "$narrow $narrow $narrow left end", "picture", "$narrow $narrow $narrow right end"), blocks.map { (it as? Paragraph)?.text ?: "picture" })
    }

    @Test fun aWideCaptionUnderATableNextToText() {
        val narrow = "words in a narrow column of text"
        val cells = listOf(line(75f, 114f, "a"), line(125f, 114f, "b"))
        val table = listOf(box(70, 100, 170, 101), box(70, 120, 170, 121), box(70, 100, 71, 121), box(120, 100, 121, 121), box(170, 100, 171, 121))
        val blocks = blocks(cells + lines(50f, 134f, narrow, narrow, "left end") + lines(230f, 104f, narrow, narrow, narrow, narrow, "right end"), table)
        assertEquals(listOf("table", "$narrow $narrow left end", "$narrow $narrow $narrow $narrow right end"), blocks.map { (it as? Paragraph)?.text ?: "table" })
    }

    @Test fun numbersInACellKeepTheirLines() {
        val lines = listOf(line(55f, 140f, "(A)"), line(155f, 134f, "5.29 24.9", width = 85f), line(155f, 148f, "5.00 25.5", width = 85f))
        assertEquals(listOf(listOf("(A)", "5.29 24.9/5.00 25.5")), (blocks(lines + body, listOf(box(50, 120, 250, 121), box(50, 155, 250, 156), box(150, 120, 151, 156)))[0] as TableBlock).texts())
    }

    @Test fun columnsWithLinesAtOtherHeights() {
        val narrow = "words in a narrow column of text"
        val left = listOf(line(20f, 100f, "A. Title")) + line(32f, 119f, narrow.drop(2), width = 148f) + lines(20f, 131f, narrow, narrow, narrow, "see", "[32] and more of it here.", width = null)
        val right = lines(210f, 100f, narrow, narrow, narrow, "the end.") + line(222f, 148f, narrow.drop(2), width = 148f) + lines(210f, 160f, narrow, narrow, "is over.")
        assertEquals(listOf("A. Title".replace(". ", ".\t"), "${narrow.drop(2)} $narrow $narrow $narrow see", "[32] and more of it here.".replace("] ", "]\t"), "$narrow $narrow $narrow the end.", "${narrow.drop(2)} $narrow $narrow is over."), blocks(left + right).texts())
    }

    @Test fun aReferenceInTheMiddleOfATextIsNoListItem() {
        val lines = lines(50f, 100f, LONG, "$LESS in", "[32] $LONG", "end.", width = 280f).dropLast(1) + line(50f, 136f, "end.")
        assertEquals("$LONG $LESS in [32] $LONG end.", (blocks(lines).single() as Paragraph).text)
    }

    @Test fun referencesInTwoColumns() {
        val narrow = "words in a narrow column of text"
        fun list(x: Float, first: Int, y: Float) = (0..3).flatMap { listOf(line(x, y + it * 24, "[${first + it}]"), line(x + 25, y + it * 24, narrow), line(x + 25, y + 12 + it * 24, "$narrow.".drop(9))) }
        val blocks = blocks(list(5f, 1, 100f) + list(205f, 5, 103.5f))
        assertEquals((1..8).map { "[$it]\t$narrow ${narrow.drop(9)}." }, blocks.texts())
    }

    @Test fun aFrameAroundTextIsNoTable() {
        val frame = listOf(box(45, 280, 345, 281), box(45, 345, 345, 346), box(45, 280, 46, 346), box(345, 280, 346, 346))
        assertEquals(listOf("$LONG $LESS $LONG the end."), blocks(body, frame).texts())
    }

    @Test fun whiteTextBecomesReadable() = assertEquals(0, (blocks(listOf(line(50f, 100f, "White", look.copy(colour = 0xffffff))))[0] as Paragraph).spans[0].look.colour)

    @Test fun drawingsBecomePictures() {
        val chart = (0..4).map { Shape(Area(100f, 100f + it * 10, 200f, 150f + it * 5), 0, false) } + box(100, 100, 101, 200)
        val blocks = blocks(listOf(line(120f, 130f, "label"), line(110f, 208f, "Mon")) + body, chart)
        val drawing = blocks[0] as PictureBlock
        assertNull(drawing.picture)
        assertTrue("with the words under it: ${drawing.area}", drawing.area.bottom > 210)
        assertEquals(2, blocks.size)
    }

    private fun curves(left: Float) = (0..4).map { Shape(Area(left, 100f + it * 10, left + 100, 150f + it * 5), 0, false) }

    @Test fun drawingsNextToEachOtherAreOnePicture() {
        val area = (blocks(body, curves(60f) + curves(200f))[0] as PictureBlock).area
        assertTrue("$area", area.left < 61 && area.right > 299)
        assertEquals("further apart, with a title above each", 1, blocks(listOf(line(80f, 90f, "One thing"), line(270f, 90f, "Another")) + body, curves(60f) + curves(250f)).count { it is PictureBlock })
    }

    /** A column of boxes with a word in each and arrows between them, as in the drawing of a network. */
    private fun chain(left: Int, count: Int) = (0 until count).flatMap { at ->
        val top = 60 + at * 20
        listOf(box(left, top, left + 60, top + 1), box(left, top + 12, left + 60, top + 13), box(left, top, left + 1, top + 13), box(left + 59, top, left + 60, top + 13), box(left + 30, top + 13, left + 31, top + 20)) +
            Shape(Area(left + 28f, top + 17f, left + 33f, top + 20f), 0, false)
    }

    @Test fun aDrawingInPartsIsOnePicture() {
        val words = (0 until 20).flatMap { at -> listOf(100, 182, 264).map { line(it + 5f, 70f + at * 20, "conv, 512", width = 50f) } }
        val shapes = chain(100, 20) + chain(182, 20).filter { it.area.top.toInt() !in 200..215 } + chain(264, 20)
        val blocks = blocks(words + lines(50f, 500f, LONG, LESS, LONG, "the end."), shapes)
        assertEquals(listOf(PictureBlock::class, Paragraph::class), blocks.map { it::class })
    }

    @Test fun drawingsWithTextBetweenThemStayApart() {
        val blocks = blocks(lines(50f, 175f, LONG), curves(100f) + curves(100f).map { it.copy(area = it.area.run { Area(left, top + 85, right, bottom + 85) }) })
        assertEquals(listOf(PictureBlock::class, Paragraph::class, PictureBlock::class), blocks.map { it::class })
    }

    @Test fun aFullPageWithADrawingFlowsOn() {
        val first = page((0..13).map { line(50f, 382f + it * 12, if (it % 2 == 0) LONG else LESS) }, curves(100f).map { it.copy(area = it.area.run { Area(left, top - 40, right, bottom + 170) }) })
        assertEquals(listOf(true, false), laid(first, page(body)).sections.single().pages.map { it.startsPage })
    }

    @Test fun wordsAlongTheSideBelongToADrawing() {
        val axis = TextLine(Area(88f, 110f, 97f, 160f), 160f, false, listOf(Span("error (%)", look)))
        val blocks = blocks(body + axis, curves(100f))
        assertEquals(2, blocks.size)
        assertTrue((blocks[0] as PictureBlock).area.left < 89)
    }

    @Test fun listItemsHaveTheSameIndent() {
        val blocks = blocks(listOf(line(50f, 100f, "1. One"), line(50f, 112f, "2. $LONG"), line(72f, 124f, "goes on"), line(50f, 136f, "3. Three")) + body)
        assertEquals(listOf(22f, 22f, 22f), blocks.take(3).map { (it as Paragraph).indent })
    }

    @Test fun aRoundedFrameKeepsItsText() = assertEquals("$LONG $LESS $LONG the end.", (blocks(body, listOf(Shape(Area(40f, 280f, 340f, 350f), 0, false))).single() as Paragraph).text)

    private fun picture(left: Float, top: Float, right: Float, bottom: Float) = Picture(Area(left, top, right, bottom), true) { ByteArray(0) }

    @Test fun picturesStandWhereTheyWere() {
        val blocks = blocks(listOf(line(50f, 60f, "Above")) + body, pictures = listOf(picture(50f, 80f, 330f, 200f)))
        assertEquals(listOf(Paragraph::class, PictureBlock::class, Paragraph::class), blocks.map { it::class })
    }

    @Test fun textNextToAPictureComesAfterIt() {
        val narrow = "words in a narrow column of"
        val blocks = blocks(lines(200f, 90f, narrow, narrow, "end") + body, pictures = listOf(picture(50f, 80f, 180f, 200f)))
        assertTrue(blocks[0] is PictureBlock)
        assertEquals("$narrow $narrow end", (blocks[1] as Paragraph).text)
    }

    /** Scans with recognised text have a picture of the whole page under it. */
    @Test fun backgroundIsLeftOut() = assertEquals(1, blocks(body, pictures = listOf(picture(0f, 0f, 400f, 600f))).size)

    @Test fun aScanStaysAPicture() = assertTrue(blocks(emptyList(), pictures = listOf(picture(0f, 0f, 400f, 600f))).single() is PictureBlock)

    /** Scanning apps put a line of text on their photos. */
    @Test fun aScanWithAStampStaysAPicture() {
        val blocks = blocks(listOf(line(270f, 590f, "Scanned with CamScanner")), pictures = listOf(picture(0f, 0f, 400f, 600f)))
        assertTrue(blocks[0] is PictureBlock)
        assertEquals(listOf("Scanned with CamScanner"), blocks.drop(1).texts())
    }

    private fun typed(x: Float, y: Float, text: String) = line(x, y, text).copy(isTyped = true)

    @Test fun textTypedOverOtherTextComesAfterIt() {
        val more = lines(50f, 400f, LONG, "the last.")
        val blocks = blocks(body + more + typed(120f, 306f, "typed by me") + typed(120f, 318f, "on two lines"))
        assertEquals(listOf("$LONG $LESS $LONG the end.", "typed by me", "on two lines", "$LONG the last."), blocks.texts())
    }

    @Test fun textTypedInAnEmptyPlaceStaysThere() = assertEquals("Name: Ann Smith", (blocks(listOf(line(50f, 100f, "Name:"), typed(80f, 100f, "Ann Smith")))[0] as Paragraph).text)

    private fun numbered(count: Int) = Array(count) { page -> page(listOf(line(50f, 30f, "My report"), line(200f, 580f, "${page + 5}")) + body) }

    @Test fun headerAndPageNumber() {
        val laid = laid(*numbered(4))
        assertEquals("My report", laid.header!!.paragraphs.single().text)
        assertEquals(PAGE_NUMBER, laid.footer!!.paragraphs.single().text)
        assertEquals(5, laid.firstNumber)
        assertEquals(List(4) { 1 }, laid.sections.single().pages.map { it.blocks.size })
    }

    /** The line gets longer at page 10 and 100, and only one of its ends stays where it is. */
    @Test fun pageNumbersAtTheEdgeAreFoundOnAllPages() {
        val big = look.copy(size = 20f)
        for (atRight in listOf(false, true)) {
            val pages = Array(120) { page ->
                val text = "Page ${page + 1} of 120"
                page(body + line(if (atRight) 350f - text.length * 10f else 50f, 580f, text, big))
            }
            val laid = laid(*pages)
            assertEquals("Page $PAGE_NUMBER of 120", laid.footer!!.paragraphs.single().text)
            assertFalse(laid.sections.flatMap { it.pages }.flatMap { it.blocks }.any { it is Paragraph && "of 120" in it.text })
        }
    }

    @Test fun titlePageWithoutHeader() {
        val laid = laid(page(body), *numbered(5))
        assertTrue(laid.firstPageIsPlain)
        assertEquals("the title page counts too", 4, laid.firstNumber)
    }

    @Test fun twoPagesHaveNoHeader() = assertNull(laid(*numbered(2)).header)

    @Test fun numbersThatDoNotCountPagesStay() {
        val pages = Array(4) { page -> page(body + line(200f, 580f, "${page * 7 + 5}")) }
        assertNull(laid(*pages).footer)
    }

    @Test fun pagesOfAnotherSizeAreASection() {
        val wide = PageContent(600f, 400f, lines(50f, 100f, LONG), emptyList(), emptyList())
        assertEquals(listOf(2, 1), laid(page(body), page(body), wide).sections.map { it.pages.size })
    }

    @Test fun arabic() {
        val words = "مرحبا بالعالم مرحبا بالعالم مرحبا بالعالم مرحبا بالعالم"
        fun fromRight(y: Float, text: String) = line(350f - text.length * 5, y, text)
        val blocks = blocks(listOf(fromRight(100f, words), fromRight(112f, "$words ب"), fromRight(124f, "مرحبا"), fromRight(150f, "1. $words")))
        val paragraph = blocks[0] as Paragraph
        assertEquals("$words $words ب مرحبا", paragraph.text)
        assertTrue(paragraph.rightToLeft)
        assertEquals(Align.START, paragraph.align)
        assertEquals(0f, paragraph.indent, 0.5f)
    }

    @Test fun marginsOfAnArabicPage() {
        val word = "\u0645\u0631\u062d\u0628\u0627"
        val margins = laid(page((0..5).map { line(200f, 100f + it * 12, "$word $word $word", width = 170f) })).sections.single().margins
        assertEquals(30f, margins.right, 1f)
        assertTrue("$margins", margins.left > 100)
    }

    @Test fun turnedTextIsNotLost() {
        val side = TextLine(Area(5f, 200f, 15f, 400f), 200f, false, listOf(Span("Sideways", look)))
        assertEquals("Sideways", blocks(listOf(side) + body).texts().last())
    }

    @Test fun emptyPageStaysAPage() = assertEquals(listOf(1, 0), laid(page(body), page(emptyList())).sections.single().pages.map { it.blocks.size })
}
