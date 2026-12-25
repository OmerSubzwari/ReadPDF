package com.personal.readpdf.aloud

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.engine.Span
import com.personal.readpdf.engine.TextLine
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val LONG = "and these are so many words that the line is nearly full"

class PassagesTest {
    private val look = Look("Arial", 10f, 0, 0)
    private fun line(x: Float, y: Float, text: String) = TextLine(Area(x, y - 9, x + text.length * 5, y + 3), y, true, listOf(Span(text, look)))
    private fun page(vararg lines: TextLine) = PageContent(400f, 600f, lines.toList(), emptyList(), emptyList())
    private fun numbered(page: Int) = page(line(50f, 100f, "First of page $page. Second of page $page."), line(50f, 300f, "Third of page $page."))

    /** Its text goes on on the next page in the middle of a sentence. */
    private val full = page(*(0..36).map { line(50f, 72f + it * 12, LONG) }.toTypedArray(), line(50f, 72f + 37 * 12, "End of it. Here a new one begins which is quite long and so"))
    private val rest = page(line(50f, 72f, "it ends over here. The last one."))

    private val read = mutableListOf<Int>()
    /** Says that the sentence is on one line at the height its share suggests. */
    private fun passages(count: Int, content: (Int) -> PageContent?) = Passages(count, { read += it; content(it) }) { piece ->
        val y = piece.area.run { top + height * piece.share }
        floatArrayOf(piece.area.left, y, piece.area.right, y, piece.area.left, y + 10, piece.area.right, y + 10)
    }

    private fun Passages.all(from: Sentence): List<String> = runBlocking { generateSequence(from) { runBlocking { after(it) } }.map { it.spoken }.toList() }

    @Test fun readsAllPagesInOrderOnce() = runBlocking {
        val passages = passages(20, ::numbered)
        val first = passages.from(0, 0f)!!
        assertEquals((0..19).flatMap { listOf("First of page $it.", "Second of page $it.", "Third of page $it.") }, passages.all(first))
        val last = passages.from(19, 290f)!!
        assertEquals("Third of page 19.", last.spoken)
        val back = generateSequence(last) { runBlocking { passages.before(it) } }.toList()
        assertEquals(60, back.size)
        assertEquals("First of page 0.", back.last().spoken)
        assertNull(passages.before(first))
    }

    @Test fun onlyReadsWhatIsNeeded() = runBlocking {
        passages(500, ::numbered).from(200, 0f)
        assertTrue("$read", read.size <= 13 && read.all { it in 197..211 })
    }

    @Test fun aSentenceOverABorderIsReadOnce() = runBlocking {
        val passages = passages(9) { if (it == 7) full else if (it == 8) rest else numbered(it) }
        val all = passages.all(passages.from(7, 0f)!!)
        assertEquals(listOf("Here a new one begins which is quite long and so it ends over here.", "The last one."), all.takeLast(2))
        val end = passages.from(8, 0f)!!
        assertEquals("starting on the page itself", "it ends over here.", end.spoken)
        assertEquals(listOf("it ends over here.", "The last one."), passages.all(end))
    }

    @Test fun beginsAtThePlace() = runBlocking {
        val passages = passages(3, ::numbered)
        assertEquals("First of page 1.", passages.from(1, 0f)!!.spoken)
        assertEquals("Third of page 1.", passages.from(1, 150f)!!.spoken)
        assertEquals("below everything", "First of page 2.", passages.from(1, 500f)!!.spoken)
        assertNull("after the end", passages.from(2, 500f))
    }

    @Test fun beginsAtTheSentenceUnderTheFinger() = runBlocking {
        val lines = (0..5).map { line(50f, 100f + it * 12, "Sentence $it is so long that it is as wide as the page is.") }
        val passages = passages(1) { page(*lines.toTypedArray()) }
        val area = passages.from(0, 0f)!!.pieces[0].area
        for (n in 0..5) assertTrue(passages.at(0, 100f, area.top + area.height * (n + 0.5f) / 6)!!.spoken.startsWith("Sentence $n"))
        assertEquals("the first one that begins on the screen", "Sentence 4", passages.from(0, area.top + area.height * 0.6f)!!.spoken.take(10))
        assertEquals("also in text mode", "Sentence 4", passages.from(0, area.top + area.height * 0.6f, byShare = true)!!.spoken.take(10))
        assertEquals("Sentence 3", passages.inText(0, area, 0.55f)!!.spoken.take(10))
        assertEquals("on its first letter", "Sentence 3", passages.inText(0, area, passages.at(0, 100f, area.top + area.height * 0.55f)!!.pieces[0].share)!!.spoken.take(10))
    }

    @Test fun pagesWithoutTextAreSkipped() = runBlocking {
        val passages = passages(40) { if (it == 0 || it == 35) numbered(it) else if (it == 5) null else page() }
        assertEquals("First of page 35.", passages.after(passages.from(0, 290f)!!)!!.spoken)
        assertEquals("Third of page 0.", passages.before(passages.from(35, 0f)!!)!!.spoken)
        assertNull(passages(3) { page() }.from(0, 0f))
    }
}
