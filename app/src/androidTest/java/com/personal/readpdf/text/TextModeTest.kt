package com.personal.readpdf.text

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.test.swipeUp
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.MainActivity
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.LineSpace
import com.personal.readpdf.library.Position
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.pagesShown
import com.personal.readpdf.session
import com.personal.readpdf.showBars
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val PAGES = 40

@RunWith(AndroidJUnit4::class)
class TextModeTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App

    @Before fun clean() = forgetEverything()

    /** What is at the top of the screen, under the bar. */
    private data class Top(val row: Int, val pixels: Int, val item: TextItem)

    private fun <T> ActivityScenario<MainActivity>.read(block: (com.personal.readpdf.reader.ReadingSession) -> T): T {
        var result: T? = null
        withSession { result = block(it) }
        return result!!
    }

    private fun ActivityScenario<MainActivity>.top(): Top = read { session ->
        val list = session.text.list
        val row = list.firstVisibleItemIndex - if (session.text.hasMoreAbove) 1 else 0
        check(row >= 0) { "At the empty row: ${session.text.items.size} rows, ${session.text.items.map { it.page }.distinct()}, ${list.firstVisibleItemScrollOffset}" }
        Top(row, list.firstVisibleItemScrollOffset, session.text.items[row])
    }

    /** The numbers of the paragraphs on the screen. */
    private fun ActivityScenario<MainActivity>.paragraphs(): List<Int> = read { session ->
        val keys = session.text.list.layoutInfo.visibleItemsInfo.map { it.key }.toSet()
        session.text.items.filter { it.key in keys }.mapNotNull { Regex("^Paragraph (\\d+)").find(it.words)?.groupValues?.get(1)?.toInt() }
    }

    private fun tap(button: String) {
        if (rule.onAllNodesWithText("More").fetchSemanticsNodes().isEmpty()) if (rule.pagesShown()) rule.showBars() else showBarsOverText()
        rule.onNodeWithText(button).performClick()
    }

    private fun showBarsOverText() {
        rule.onNodeWithTag("text").performTouchInput { click(Offset(width * 0.95f, height * 0.5f)) }
        rule.waitForText("More")
    }

    private fun androidx.compose.ui.test.TouchInjectionScope.click(at: Offset) { down(at); up() }

    private fun waitForTextMode() {
        rule.waitUntil("text mode", 15_000) { rule.onAllNodesWithTag("text") }
        rule.waitForIdle()
    }

    private fun androidx.compose.ui.test.junit4.ComposeTestRule.onAllNodesWithTag(tag: String) = onAllNodes(androidx.compose.ui.test.hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty()

    private fun article(at: Position = Position(), test: (ActivityScenario<MainActivity>) -> Unit) = openAsOtherApp("article.pdf").use { scenario ->
        rule.waitForPage(1, of = PAGES)
        scenario.withSession { it.viewer.goTo(at) }
        rule.waitForIdle()
        tap("Text")
        waitForTextMode()
        test(scenario)
    }

    @Test fun thereAndBackIsTheSamePlace() = article(Position(20, 0.15f)) { scenario ->
        val before = Position(20, 0.15f)
        val place = scenario.top().item.block!!.places.first { it.page == 20 }
        assertTrue("${place.area}", place.area.left < 100 && place.area.top < 842 * 0.15f + 40 && place.area.bottom > 842 * 0.15f - 5)
        rule.waitForPage(21, of = PAGES)
        tap("Page")
        rule.waitUntil(5000) { rule.pagesShown() }
        val after = scenario.session().viewer.position()
        assertEquals(before.page, after.page)
        assertEquals(before.offset, after.offset, 0.001f)
        val top = tap("Text").let { waitForTextMode(); scenario.top() }
        assertEquals(place.page, top.item.block!!.places.first { it.page == 20 }.page)

        rule.onNodeWithTag("text").performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f) }
        rule.waitForIdle()
        val read = scenario.top()
        assertNotEquals(top.row to top.pixels, read.row to read.pixels)
        val here = scenario.session().viewer.position()
        tap("Page")
        rule.waitUntil(5000) { rule.pagesShown() }
        rule.waitForIdle()
        val page = scenario.session().viewer.position()
        assertEquals("the page goes with the text", here.page, page.page)
        assertEquals(here.offset, page.offset, 0.01f)
        assertTrue("$page in ${read.item.block!!.places}", read.item.block!!.places.any { it.page == page.page && page.offset * 842 + 16 in it.area.top - 2..it.area.bottom + 2 })
    }

    @Test fun aScanStaysAPage(): Unit = openAsOtherApp("smallscan.pdf").use { scenario ->
        rule.waitForPage(1, of = 5)
        tap("Text")
        rule.waitForText("This PDF has no text to show. It may be a scan.")
        assertTrue(rule.pagesShown())
        assertFalse(app.library.data.value.find(scenario.session().file.fingerprint)!!.textMode)
    }

    @Test fun headersAreGone() = article { scenario ->
        assertEquals(1, scenario.paragraphs().first())
        assertEquals(0, rule.onAllNodesWithText("An article to read", substring = true).fetchSemanticsNodes().size)
        assertEquals("no paragraph is cut by a column", emptyList<String>(), scenario.read { it.text.items }.dropLast(1).map { it.words.take(30) + "…" + it.words.takeLast(20) }.filter { !it.endsWith(".") || !it.startsWith("Paragraph ") })
    }

    /** From one end to the other and back, nothing is left out and nothing jumps. */
    @Test fun readsThroughAllPages() = article { scenario ->
        fun turn(forward: Boolean) {
            val (_, _, item) = scenario.top()
            val before = scenario.paragraphs()
            scenario.withSession { it.text.turnPage(forward) }
            rule.waitForIdle()
            // Faster than the pages before can be read
            rule.waitUntil("text in place of the empty row", 10_000) { scenario.read { it.text.list.firstVisibleItemIndex > 0 || !it.text.hasMoreAbove } }
            rule.waitForIdle()
            val after = scenario.paragraphs()
            assertTrue("$before then $after at ${item.key}", after.all { number -> number in before || (if (forward) number > before.max() else number < before.min()) } && (after.any { it in before } || scenario.top().item.key == item.key ||
                (if (forward) after.min() - before.max() else before.min() - after.max()) == 1))
        }
        var turns = 0
        while (scenario.read { it.text.hasMoreBelow || it.text.list.canScrollForward }) { turn(forward = true); check(turns++ < 600) }
        rule.waitForPage(40, of = PAGES)
        assertTrue("some parts are forgotten", scenario.read { it.text.hasMoreAbove })
        while (scenario.read { it.text.hasMoreAbove || it.text.list.canScrollBackward }) { turn(forward = false); check(turns++ < 1200) }
        rule.waitForPage(1, of = PAGES)
        assertEquals(Position(), scenario.session().viewer.position())
    }

    @Test fun jumpsAndBookmarks() = article { scenario ->
        showBarsAgain()
        rule.onNodeWithText("1/40").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("31")
        rule.onNodeWithText("Go").performClick()
        rule.waitForPage(31, of = PAGES)
        rule.waitUntil("page 31 at the top", 10_000) { scenario.top().item.block!!.places.any { it.page == 30 } }
        showBarsAgain()
        rule.onNodeWithContentDescription("Add bookmark").performClick()
        rule.waitForIdle()
        assertEquals(listOf(30), app.library.data.value.pdfs[0].bookmarks.map { it.page })
        rule.onNodeWithText("Back to page 1").performClick()
        rule.waitForPage(1, of = PAGES)
        rule.waitUntil("the beginning", 10_000) { scenario.paragraphs().firstOrNull() == 1 }
    }

    private fun showBarsAgain() { if (rule.onAllNodesWithText("More").fetchSemanticsNodes().isEmpty()) showBarsOverText() }

    @Test fun searching() = article { scenario ->
        tap("Search")
        rule.onNode(hasSetTextAction()).performTextReplacement("the needle in")
        rule.onNode(hasSetTextAction()).performImeAction()
        rule.waitUntil("one match", 20_000) { scenario.session().search.state.value.run { finished && matches.size == 1 } }
        rule.onNodeWithTag("matches").performTouchInput { click(Offset(width * 0.3f, 60f)) }
        rule.waitForPage(25, of = PAGES)
        rule.waitUntil("the match", 10_000) { "needle" in scenario.top().item.words }
        rule.waitForIdle()
        rule.onAllNodesWithText("the needle in", substring = true).onFirst().assertExists()
        val (_, pixels, item) = scenario.top()
        assertTrue("the line with the match is at the top, not the start of its text", item.words.indexOf("needle") < 100 || pixels > 0)
    }

    @Test fun theLookChangesAndThePlaceStays() = article(Position(10, 0.6f)) { scenario ->
        val before = scenario.top()
        tap("Look")
        rule.waitForText("Look of the text")
        repeat(4) { rule.onNodeWithContentDescription("Larger text").performClick() }
        for (choice in listOf("Book", "Wide")) rule.onNodeWithText(choice).performClick()
        rule.waitForIdle()
        app.library.data.value.settings.run { assertEquals(Triple(22, true, LineSpace.WIDE), Triple(textSize, textSerif, textSpace)) }
        val after = scenario.top()
        assertEquals(before.item.key, after.item.key)
        assertTrue("${before.pixels} to ${after.pixels}: larger text is further down", before.pixels == 0 || after.pixels > before.pixels * 1.2f)
    }

    @Test fun twoFingersChangeTheSize() = article { _ ->
        rule.onNodeWithTag("text").performTouchInput { pinch(center - Offset(50f, 0f), center - Offset(80f, 0f), center + Offset(50f, 0f), center + Offset(80f, 0f)) }
        rule.waitForIdle()
        assertTrue("${app.library.data.value.settings.textSize}", app.library.data.value.settings.textSize in 22..30)
    }

    @Test fun staysInTextMode() {
        var before: TextItem? = null
        article(Position(12, 0.3f)) { scenario ->
            rule.onNodeWithTag("text").performTouchInput { swipeUp(startY = height * 0.7f, endY = height * 0.3f) }
            rule.waitForIdle()
            val top = scenario.top()
            before = top.item
            assertTrue("in the middle of a paragraph", top.pixels > 0)
            scenario.recreate()
            waitForTextMode()
            assertEquals("after turning the phone", top.run { Triple(row, pixels, item.key) }, scenario.top().run { Triple(row, pixels, item.key) })
        }
        openAsOtherApp("article.pdf").use { scenario ->
            waitForTextMode()
            rule.waitUntil("the same text", 10_000) { scenario.read { it.text.items.isNotEmpty() } && scenario.top().item.key == before!!.key }
            tap("Page")
            rule.waitUntil(5000) { rule.pagesShown() }
        }
        openAsOtherApp("article.pdf").use { rule.waitUntil("a page again", 10_000) { rule.pagesShown() } }
    }

    @Test fun picturesAndTables(): Unit = openAsOtherApp("layout.pdf").use { scenario ->
        rule.waitForPage(1, of = 5)
        tap("Text")
        waitForTextMode()
        scenario.withSession { it.jumpTo(2) }
        rule.waitUntil("two pictures", 10_000) { rule.onAllNodesWithContentDescription("Picture. Tap to enlarge it.").fetchSemanticsNodes().size == 2 }
        rule.onAllNodesWithContentDescription("Picture. Tap to enlarge it.").onFirst().performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Close").performClick()
        rule.waitUntil(5000) { rule.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isEmpty() }
        scenario.withSession { it.jumpTo(1) }
        rule.waitForText("Physics")
        rule.onNodeWithContentDescription("Page 2 starts here").assertExists()
    }

    @Test fun aPageThatCantBeRead(): Unit = openAsOtherApp("badpage.pdf").use { scenario ->
        rule.waitUntil(10_000) { rule.pagesShown() }
        tap("Text")
        waitForTextMode()
        scenario.withSession { it.jumpTo(3) }
        rule.waitForText("can't be shown")
    }

    @Test fun copyingCanBeForbidden(): Unit = openAsOtherApp("nocopy.pdf").use {
        rule.waitForPage(1, of = 3)
        tap("Text")
        waitForTextMode()
        rule.waitForText("Lorem")
        rule.onNodeWithTag("text").performTouchInput { longClick(Offset(width * 0.3f, height * 0.4f)) }
        rule.waitForText("This PDF's author doesn't allow copying")
    }

    @Test fun tapsAndTheLeftEdge() = article { _ ->
        rule.waitUntil("the bars go away", 6000) { rule.onAllNodesWithText("Look").fetchSemanticsNodes().isEmpty() }
        rule.onAllNodesWithText("Paragraph 1 begins", substring = true).onFirst().performClick()
        rule.waitForText("Look")
        rule.onAllNodesWithText("Paragraph 1 begins", substring = true).onFirst().performClick()
        rule.waitUntil("the bars go away", 2500) { rule.onAllNodesWithText("Look").fetchSemanticsNodes().isEmpty() }
        rule.onNodeWithTag("text").performTouchInput {
            down(Offset(10f, height * 0.7f))
            repeat(10) { moveBy(Offset(0f, -height * 0.03f)) }
        }
        rule.waitForText("Brightness")
        rule.onNodeWithTag("text").performTouchInput { up() }
        assertFalse(rule.onAllNodes(hasContentDescription("Page 1 of 40")).fetchSemanticsNodes().isEmpty())
    }
}
