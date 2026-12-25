package com.personal.readpdf.reader

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.library.Position
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.openMore
import com.personal.readpdf.session
import com.personal.readpdf.showBars
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NavigationTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App

    @Before fun clean() = forgetEverything()

    private fun openPanel(tab: String) {
        rule.openMore()
        rule.onNodeWithText(tab).performClick()
        rule.waitForIdle()
    }

    @Test fun contentsJumpsAndBackReturns() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.withSession { it.viewer.goTo(Position(2, 0.25f)) }
            val before = scenario.session().viewer.position()
            openPanel("Contents")
            rule.waitForText("Part C")
            rule.onNodeWithText("Part C").performClick()
            rule.waitForPage(20, of = 30)
            rule.onNodeWithText("Back to page 4").performClick() // page 3 is at the top, page 4 in the middle
            rule.waitForPage(4, of = 30)
            assertEquals(before, scenario.session().viewer.position())
            assertTrue(rule.onAllNodes(hasText("Back to page", substring = true)).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test fun missingTargetDoesNothing() {
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(1, of = 30)
            openPanel("Contents")
            rule.waitForText("Missing chapter")
            rule.onNodeWithText("Missing chapter").assertIsNotEnabled()
            rule.onNodeWithText("Chapter two").assertIsEnabled()
        }
    }

    @Test fun noContentsSaysSo() {
        openAsOtherApp("simple.pdf").use {
            rule.waitForPage(1, of = 3)
            openPanel("Contents")
            rule.waitForText("This PDF has no contents list")
        }
    }

    @Test fun longOutlineArrivesComplete() {
        openAsOtherApp("many_contents.pdf").use {
            rule.waitForPage(1, of = 12)
            openPanel("Contents")
            rule.waitForText("Entry 0")
            rule.onNodeWithTag("contents").performScrollToNode(hasText("Entry 1199"))
            rule.onNodeWithText("Entry 1199").performClick()
            rule.waitForPage(12, of = 12)
        }
    }

    @Test fun goToPage() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            rule.showBars()
            rule.onNodeWithText("1/30").performClick()
            rule.onNode(hasSetTextAction()).performTextInput("0")
            rule.onNodeWithText("Go").assertIsNotEnabled()
            for (wrong in listOf("31", "abc", "")) {
                rule.onNode(hasSetTextAction()).performTextReplacement(wrong)
                rule.onNodeWithText("Go").assertIsNotEnabled()
            }
            rule.onNode(hasSetTextAction()).performTextReplacement("20")
            rule.onNodeWithText("Go").performClick()
            rule.waitUntil(5000) { scenario.session().viewer.position().page == 19 }
            rule.onNodeWithText("Back to page 1").assertIsDisplayed()
        }
    }

    @Test fun bookmarkAddRenameRemove() {
        val original = testFile("book.pdf").readBytes()
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(1, of = 30)
            rule.showBars()
            rule.onNodeWithContentDescription("Add bookmark").performClick()
            rule.onNodeWithContentDescription("Remove bookmark").assertIsDisplayed()
            openPanel("Bookmarks")
            rule.onNodeWithContentDescription("Rename Page 1").performClick()
            rule.onNode(hasSetTextAction()).performTextReplacement("Start here")
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("Start here")
        }
        assertEquals(listOf(Bookmark(0, "Start here")), app.library.data.value.pdfs.single().bookmarks)
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(1, of = 30)
            openPanel("Bookmarks")
            rule.onNodeWithContentDescription("Delete Start here").performClick()
            rule.waitForText("No bookmarks yet")
            rule.onNodeWithText("Undo").performClick()
            rule.waitForText("Start here")
        }
        assertArrayEquals("the PDF itself doesn't change", original, com.personal.readpdf.TestProvider.file!!.readBytes())
    }

    @Test fun thumbnailsJump() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            openPanel("Thumbnails")
            rule.onNodeWithTag("thumbnails").performScrollToNode(androidx.compose.ui.test.hasContentDescription("Go to page 25"))
            rule.waitUntil(5000) { scenario.session().thumbnails.has(24) }
            rule.onNodeWithContentDescription("Go to page 25").performClick()
            rule.waitUntil(5000) { scenario.session().viewer.position().page == 24 }
        }
    }
}
