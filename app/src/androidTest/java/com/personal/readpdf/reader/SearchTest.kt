package com.personal.readpdf.reader

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.engine.EngineClient
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.OpenResult
import com.personal.readpdf.engine.SearchMatch
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.handle
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.pagesPicture
import com.personal.readpdf.session
import com.personal.readpdf.showBars
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SearchTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val client = EngineClient(InstrumentationRegistry.getInstrumentation().targetContext)

    @Before fun clean() = forgetEverything()
    @After fun disconnect() = client.disconnect()

    private suspend fun opened(name: String) = (OpenPdf.open(client, { testFile(name).handle() }, null) as OpenResult.Opened).pdf

    private suspend fun OpenPdf.find(words: String): List<SearchMatch> = sizes.indices.flatMap { page -> call { it.search(page, words) } }

    private fun isShown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun searchFor(words: String) {
        rule.showBars()
        rule.onNodeWithText("Search").performClick()
        rule.waitForIdle()
        rule.onNode(hasSetTextAction()).performTextReplacement(words)
        rule.onNode(hasSetTextAction()).performImeAction()
    }

    @Test fun findsWithAnyCaseAndAccents() = runBlocking {
        val match = opened("book.pdf").find("CAFE").single()
        assertEquals(4, match.page)
        assertEquals("caf\u00e9", match.match)
        assertTrue(match.before, match.before.endsWith("the owner of the "))
    }

    @Test fun findsAcrossLineBreaks() = runBlocking {
        val match = opened("book.pdf").find("remarkable").single()
        assertEquals("a box on each line", 16, match.quads.size)
        assertTrue(match.after, match.after.startsWith(", said the owner"))
    }

    @Test fun arabicIsFound() = runBlocking {
        val match = opened("arabic.pdf").find("\u0645\u0631\u062d\u0628\u0627").single()
        assertEquals("\u0645\u0631\u062d\u0628\u0627", match.match)
        assertTrue(match.after, match.after.contains("\u0628\u0627\u0644\u0639\u0627\u0644\u0645"))
    }

    /** Some shapes in it stand for several letters. */
    @Test fun arabicWithLigaturesIsFound() = runBlocking {
        val pdf = opened("ligatures.pdf")
        val (first, second) = listOf("مرحجربا", "بالنعالنمل").map { pdf.find(it).single() }
        for (match in listOf(first, second)) assertTrue(match.quads[2] - match.quads[0] > 20)
        assertTrue(first.after, first.after.isNotBlank())
    }

    /** The mark has the word's ink from one end to the other, and the spaces around the word are outside it. */
    @Test fun marksLandOnTheWord() = runBlocking {
        val pdf = opened("turned.pdf")
        for (page in pdf.sizes.indices) {
            val match = pdf.call { it.search(page, "target") }.single()
            val scale = 4f
            val picture = pdf.draw(page, (pdf.sizes[page].width * scale).toInt())
            val mark = Mark(match.quads, picture, scale)
            assertTrue("page $page: starts with ink", mark.hasInk(0f, 0.08f))
            assertTrue("page $page: ends with ink", mark.hasInk(0.92f, 1f))
            assertFalse("page $page: space before", mark.hasInk(-0.05f, -0.01f))
            assertFalse("page $page: space after", mark.hasInk(1.01f, 1.05f))
        }
    }

    private class Mark(private val quad: FloatArray, private val picture: Bitmap, private val scale: Float) {
        /** Looks at a part of the mark; 0 is where the word starts, 1 where it ends. */
        fun hasInk(from: Float, to: Float): Boolean = (0..20).any { a -> (0..60).any { b -> isInk(from + (to - from) * a / 20, b / 60f) } }

        private fun isInk(along: Float, down: Float): Boolean {
            fun at(axis: Int) = (quad[axis] + (quad[2 + axis] - quad[axis]) * along + (quad[4 + axis] - quad[axis]) * down) * scale
            return Color.green(picture.getPixel(at(0).toInt(), at(1).toInt())) < 128
        }
    }

    @Test fun scanSaysNoText() {
        openAsOtherApp("smallscan.pdf").use {
            rule.waitForPage(1, of = 5)
            searchFor("scanned")
            rule.waitForText("This PDF has no text to search. It may be a scan.")
        }
    }

    @Test fun noMatches() {
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(1, of = 30)
            searchFor("zebra")
            rule.waitForText("No matches for \"zebra\"")
        }
    }

    @Test fun newSearchStopsTheOldOne() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.withSession { it.search.start("a"); it.search.start("cafe") }
            val state = scenario.session().search.state
            rule.waitUntil(10_000) { state.value.finished }
            assertEquals("cafe", state.value.query)
            assertEquals("caf\u00e9", state.value.matches.single().match)
        }
    }

    @Test fun stopsAt500Matches() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            searchFor("lorem")
            rule.waitForText("Showing the first 500 matches")
            assertEquals(500, scenario.session().search.state.value.matches.size)
        }
    }

    @Test fun badPageIsSkipped() {
        openAsOtherApp("badpage.pdf").use {
            rule.waitForPage(1, of = 4)
            searchFor("page three")
            rule.waitForText("1 match")
        }
    }

    @Test fun nextAndPreviousMoveTheMark() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            searchFor("book page 2") // pages 2 and 20 to 29
            rule.waitForText("11 matches")
            rule.onAllNodesWithText("Book page 2", substring = true).onFirst().assertExists()
            rule.onNodeWithText("20").performClick() // the page number in the list
            rule.waitForText("2 of 11")
            assertEquals(19, scenario.session().search.state.value.let { it.matches[it.current].page })
            scenario.withSession { it.viewer.drag(Offset(0f, -400f)) } // now the heading of page 21 is on the screen too
            rule.waitForIdle()
            val strong = markColour(scenario.session())
            assertNotEquals("the other matches are paler", strong, markColour(scenario.session(), page = 20))
            rule.onNodeWithContentDescription("Next match").performClick()
            rule.waitForText("3 of 11")
            rule.waitForIdle()
            assertEquals(strong, markColour(scenario.session()))
            rule.onNodeWithContentDescription("Previous match").performClick()
            rule.onNodeWithContentDescription("Previous match").performClick()
            rule.waitForText("1 of 11")
            rule.onNodeWithContentDescription("Previous match").performClick()
            rule.waitForText("11 of 11")
            rule.onNodeWithText("Back to page 1").performClick() // one step back for the whole search
            rule.waitForPage(1, of = 30)
            rule.onNodeWithContentDescription("End search").performClick()
            assertFalse(isShown("of 11"))
            assertTrue(scenario.session().search.state.value.matches.isEmpty())
        }
    }

    /** The colour just inside the corner of a mark, where there is no ink. */
    private fun markColour(session: ReadingSession, page: Int? = null): Int {
        val state = session.search.state.value
        val match = if (page == null) state.matches[state.current] else state.matches.first { it.page == page }
        rule.waitUntil(5000) { session.pictures.has(match.page) }
        val corner = session.viewer.toScreen(match.page, match.quads[0], match.quads[1])
        return rule.pagesPicture().getPixel(corner.x.toInt() + 3, corner.y.toInt() + 3)
    }
}
