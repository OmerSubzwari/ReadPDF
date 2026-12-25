package com.personal.readpdf.reader

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.personal.readpdf.MainActivity
import com.personal.readpdf.engine.SearchMatch
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.Position
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.pages
import com.personal.readpdf.session
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SelectionTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Before fun clean() = forgetEverything()

    private fun isShown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    private fun ActivityScenario<MainActivity>.find(words: String): List<SearchMatch> {
        val search = session().search
        withSession { search.start(words) }
        rule.waitUntil(10_000) { search.state.value.finished }
        return search.state.value.matches.also { withSession { search.clear() } }
    }

    private fun ActivityScenario<MainActivity>.hold(match: SearchMatch): Selection {
        val x = (match.quads[0] + match.quads[6]) / 2
        val y = (match.quads[1] + match.quads[7]) / 2
        withSession { it.viewer.goTo(Position(match.page, y / it.viewer.sizes[match.page].height - 0.3f)) }
        rule.waitForIdle()
        rule.pages().performTouchInput { longClick(session().viewer.toScreen(match.page, x, y)) }
        rule.waitUntil("selection", 5000) { selected() != null }
        return selected()!!
    }

    private fun ActivityScenario<MainActivity>.selected() = session().selection.state.value

    private fun ActivityScenario<MainActivity>.dragHandle(name: String, page: Int, x: Float, y: Float): Selection {
        val before = selected()!!
        val to = session().viewer.toScreen(page, x, y)
        val grip = if (before.a.isFirst == (name == "Start of selection")) before.a else before.b
        val from = grip.letter.let { session().viewer.toScreen(page, it.x, it.y) }
        rule.onNodeWithContentDescription(name).performTouchInput {
            down(center)
            repeat(10) { moveBy((to - from) / 10f) }
            up()
        }
        rule.waitUntil("changed selection", 5000) { selected()!!.text != before.text }
        rule.waitUntil("the last step", 5000) { selected().let { Thread.sleep(300); selected() === it } }
        rule.waitForIdle()
        return selected()!!
    }

    private fun ActivityScenario<MainActivity>.clipboard(change: ((ClipboardManager) -> Unit)? = null): String? {
        var text: String? = null
        onActivity {
            val clipboard = it.getSystemService(ClipboardManager::class.java)
            change?.invoke(clipboard)
            text = clipboard.primaryClip?.getItemAt(0)?.text?.toString()
        }
        return text
    }

    @Test fun holdSelectsAWord() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            val match = scenario.find("ipsum").first { it.page == 1 }
            assertEquals("ipsum", scenario.hold(match).text)
            rule.onNodeWithText("Copy").performClick()
            rule.waitUntil(5000) { scenario.selected() == null }
            assertEquals("ipsum", scenario.clipboard())
        }
    }

    @Test fun handlesExtendTheSelection() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.hold(scenario.find("ipsum").first { it.page == 1 })
            val longer = scenario.dragHandle("End of selection", page = 1, x = 540f, y = 122f)
            val lines = longer.text.lines()
            assertEquals(longer.text, 2, lines.size)
            assertTrue(lines[0].startsWith("ipsum"))
            assertTrue("the whole second line", lines[1].length > 60)
            assertEquals(16, longer.quads.size)
        }
    }

    @Test fun handlesCanCross() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            val start = scenario.hold(scenario.find("ipsum").first { it.page == 1 })
            val crossed = scenario.dragHandle("End of selection", page = 1, x = 75f, y = start.b.letter.y)
            assertTrue(crossed.text, crossed.text.length > 20 && crossed.text.endsWith(" i"))
            val back = scenario.dragHandle("Start of selection", page = 1, x = start.b.letter.x, y = start.b.letter.y)
            assertEquals("ipsum", back.text)
        }
    }

    @Test fun turnedPagesSelectTheRightWord() {
        openAsOtherApp("turned.pdf").use { scenario ->
            rule.waitForPage(1, of = 4)
            val matches = scenario.find("target")
            assertEquals(4, matches.size)
            for (match in matches) {
                val selection = scenario.hold(match)
                assertEquals("page ${match.page}", "TARGET", selection.text)
                assertEquals(match.page, selection.page)
                scenario.withSession { it.selection.clear() }
                rule.waitForIdle()
            }
        }
    }

    @Test fun arabicCopiesInReadingOrder() {
        openAsOtherApp("arabic.pdf").use { scenario ->
            rule.waitForPage(1, of = 1)
            val first = scenario.hold(scenario.find("\u0645\u0631\u062d\u0628\u0627").single())
            assertEquals("\u0645\u0631\u062d\u0628\u0627", first.text)
            val both = scenario.dragHandle("End of selection", page = 0, x = 200f, y = first.b.letter.y)
            assertEquals("\u0645\u0631\u062d\u0628\u0627 \u0628\u0627\u0644\u0639\u0627\u0644\u0645", both.text)
        }
    }

    @Test fun scanHasNothingToSelect() {
        openAsOtherApp("smallscan.pdf").use { scenario ->
            rule.waitForPage(1, of = 5)
            rule.pages().performTouchInput { longClick(center) }
            rule.waitForText("No text here. This page may be a scan.")
            assertNull(scenario.selected())
        }
    }

    @Test fun emptyPaperSelectsNothing() {
        openAsOtherApp("simple.pdf").use { scenario ->
            rule.waitForPage(1, of = 3)
            rule.pages().performTouchInput { longClick(scenario.session().viewer.toScreen(0, 300f, 600f)) }
            rule.waitForIdle()
            Thread.sleep(500)
            assertNull(scenario.selected())
            assertFalse(isShown("No text here"))
        }
    }

    @Test fun copyingNotAllowed() {
        openAsOtherApp("nocopy.pdf").use { scenario ->
            rule.waitForPage(1, of = 3)
            scenario.clipboard { it.setPrimaryClip(ClipData.newPlainText("", "before")) }
            scenario.hold(scenario.find("ipsum").first())
            rule.onNodeWithText("Copy").performClick()
            rule.waitForText("This PDF's author doesn't allow copying")
            assertEquals("before", scenario.clipboard())
        }
    }

    @Test fun tapClearsTheSelection() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.hold(scenario.find("ipsum").first { it.page == 1 })
            rule.pages().performTouchInput { click(Offset(centerX, height * 0.7f)) }
            rule.waitUntil(5000) { scenario.selected() == null } // a tap counts once it can't become a double-tap
            rule.waitForIdle()
            assertFalse("no bars", isShown("More"))
        }
    }
}
