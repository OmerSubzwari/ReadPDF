package com.personal.readpdf.reader

import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.MainActivity
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.Position
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.pages
import com.personal.readpdf.session
import com.personal.readpdf.showBars
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LinksTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Before fun clean() = forgetEverything()

    private fun isShown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** A place on page 1 of book.pdf, where the links are at 620, 650 and 680 points. */
    private fun ActivityScenario<MainActivity>.at(y: Float): Offset = session().viewer.toScreen(0, 100f, y - 5)

    private fun tap(place: Offset) {
        rule.pages().performTouchInput { click(place) }
        rule.waitForIdle()
    }

    @Test fun internalLinkJumpsAndBackReturns() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            tap(scenario.at(620f))
            rule.waitUntil(5000) { scenario.session().viewer.position().page == 19 }
            assertEquals("300 points down, with a little space above", 284 / 842f, scenario.session().viewer.position().offset, 0.01f)
            rule.onNodeWithText("Back to page 1").performClick()
            rule.waitForPage(1, of = 30)
        }
    }

    @Test fun messagesAndToolsLeaveTheWayBackFree() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.withSession { it.jumpTo(19) }
            rule.waitForText("Back to page 1")
            scenario.withSession { it.changes.messages.trySend(com.personal.readpdf.R.string.changes_back) }
            rule.waitForText("Your unsaved changes")
            val message = rule.onNodeWithText("Your unsaved changes", substring = true).fetchSemanticsNode().boundsInRoot
            val back = rule.onNodeWithText("Back to page 1").fetchSemanticsNode().boundsInRoot
            assertFalse("$message covers $back", message.overlaps(back))
            rule.showBars()
            rule.onNodeWithText("Markup").performClick()
            rule.waitForText("Done")
            assertFalse("not on top of the tools", isShown("Back to page"))
            rule.onNodeWithText("Done").performClick()
            rule.waitForText("Back to page 1")
        }
    }

    @Test fun webLinkAsksFirst() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val web = IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_BROWSABLE); addDataScheme("https") }
        val browser = instrumentation.addMonitor(web, Instrumentation.ActivityResult(0, null), true)
        try {
            openAsOtherApp("book.pdf").use { scenario ->
                rule.waitForPage(1, of = 30)
                tap(scenario.at(650f))
                rule.waitForText("https://example.com/a")
                rule.onNodeWithText("Cancel").performClick()
                assertFalse(isShown("https://example.com/a"))
                tap(scenario.at(650f))
                rule.waitForText("https://example.com/a")
                assertEquals("nothing opens before the answer", 0, browser.hits)
                rule.onNodeWithText("Open").performClick()
                rule.waitUntil(5000) { browser.hits == 1 }
            }
        } finally {
            instrumentation.removeMonitor(browser)
        }
    }

    @Test fun linkToAMissingPageDoesNothing() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            val before = scenario.session().viewer.position()
            tap(scenario.at(680f))
            rule.waitForText("More") // like a tap on empty paper
            assertEquals(before, scenario.session().viewer.position())
            assertFalse(isShown("Back to page"))
        }
    }

    @Test fun linksOnTurnedPagesWork() {
        openAsOtherApp("turned.pdf").use { scenario ->
            rule.waitForPage(1, of = 4)
            scenario.withSession { it.search.start("linked words") } // where the links are
            rule.waitUntil(5000) { scenario.session().search.state.value.finished }
            val words = scenario.session().search.state.value.matches
            assertEquals(4, words.size)
            for (match in words) {
                val target = if (match.page == 0) 3 else 0
                val x = (match.quads[0] + match.quads[6]) / 2
                val y = (match.quads[1] + match.quads[7]) / 2
                scenario.withSession { it.viewer.goTo(Position(match.page, y / it.viewer.sizes[match.page].height - 0.3f)) }
                rule.waitForIdle()
                val before = scenario.session().viewer.position()
                scenario.withSession { check(it.jumps.last == null) }
                tap(scenario.session().viewer.toScreen(match.page, x, y))
                rule.waitUntil("page ${match.page + 1} leads to page ${target + 1}", 5000) { scenario.session().jumps.targetPage == target }
                scenario.withSession { it.jumpBack() }
                rule.waitForIdle()
                assertEquals(before, scenario.session().viewer.position())
            }
        }
    }

    @Test fun holdShowsPeek() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            val before = scenario.session().viewer.position()
            fun hold() {
                rule.pages().performTouchInput { longClick(scenario.at(620f)) }
                rule.waitUntil(5000) { rule.onAllNodes(androidx.compose.ui.test.hasTestTag("peek picture"), useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty() }
                rule.onNodeWithText("Page 20").assertExists()
            }
            hold()
            assertEquals("only a look", before, scenario.session().viewer.position())
            rule.onNodeWithTag("peek outside").performTouchInput { click(Offset(centerX, 5f)) }
            rule.waitForIdle()
            assertFalse(isShown("Page 20"))
            assertEquals(before, scenario.session().viewer.position())
            hold()
            rule.onNodeWithTag("peek picture", useUnmergedTree = true).performClick()
            rule.waitUntil(5000) { scenario.session().viewer.position().page == 19 }
            rule.onNodeWithText("Back to page 1").assertExists()
        }
    }

    @Test fun tapBesideALinkShowsTheBars() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            tap(scenario.at(620f) + Offset(0f, -200f))
            rule.waitForText("More")
            assertEquals(0, scenario.session().viewer.position().page)
        }
    }
}
