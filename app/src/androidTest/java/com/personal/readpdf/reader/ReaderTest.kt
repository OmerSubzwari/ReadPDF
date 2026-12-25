package com.personal.readpdf.reader

import android.app.Application
import android.content.Intent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.TestProvider
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.Position
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.pages
import com.personal.readpdf.pagesPicture
import com.personal.readpdf.session
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForDrawing
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ReaderTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App

    @Before fun clean() = forgetEverything()

    private fun isShown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test fun opensFromAnotherApp() {
        for (action in listOf(Intent.ACTION_VIEW, Intent.ACTION_SEND)) {
            openAsOtherApp("book.pdf", action).use {
                rule.waitForPage(1, of = 30)
                rule.waitForDrawing()
            }
        }
    }

    @Test fun scrollingAndZoomingMoveThePages() {
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(1, of = 30)
            rule.pages().performTouchInput { swipeUp(durationMillis = 100) }
            rule.waitForIdle()
            assertFalse("scrolled away from page 1", rule.onAllNodes(androidx.compose.ui.test.hasContentDescription("Page 1 of 30")).fetchSemanticsNodes().isNotEmpty())
            val before = rule.pagesPicture()
            rule.pages().performTouchInput {
                down(0, center - Offset(50f, 0f)); down(1, center + Offset(50f, 0f))
                for (step in 1..10) { updatePointerTo(0, center - Offset(50f + step * 20, 0f)); updatePointerTo(1, center + Offset(50f + step * 20, 0f)); move() }
                up(0); up(1)
            }
            rule.waitForIdle()
            assertFalse("zoomed", before.sameAs(rule.pagesPicture()))
        }
    }

    /** After a slow moment, Android delivers many finger positions as one big step. */
    @Test fun aSwipeInOneBigStepCountsCompletely() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            rule.pages().performTouchInput {
                down(center)
                moveBy(Offset(0f, -600f), delayMillis = 100)
                moveBy(Offset.Zero, delayMillis = 200) // resting, so the pages don't glide on
                up()
            }
            rule.waitForIdle()
            assertEquals(600f, scenario.session().viewer.scroll.y, 50f) // up to 50 to recognise it as a swipe
        }
    }

    @Test fun remembersThePlaceAfterReopening() {
        val fingerprint = { app.library.data.value.pdfs.single().fingerprint }
        openAsOtherApp("book.pdf").use { rule.waitForPage(1, of = 30) }
        app.library.update { data -> data.change(fingerprint()) { it.copy(position = Position(11, 0.2f, 1f, 0f)) } }
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(12, of = 30)
            rule.pages().performTouchInput { swipeUp(durationMillis = 100) }
            rule.waitForIdle()
        }
        val saved = app.library.data.value.pdfs.single().position
        assertTrue("saved when leaving: $saved", saved.page > 11 || saved.offset > 0.3f)
    }

    /** A new view model with the old saved state is what is left after Android ended the process. */
    @Test fun comesBackAfterAndroidClosesTheApp() = runBlocking {
        val saved = SavedStateHandle()
        TestProvider.give(testFile("book.pdf"), name = "book.pdf")
        val first = reading(ReaderViewModel(app as Application, saved).also { model -> withContext(Dispatchers.Main) { model.open(TestProvider.uri, fromOtherApp = true) } })
        withContext(Dispatchers.Main) { first.viewer.resize(1080, 2000); first.viewer.goTo(Position(20, 0.3f)); first.savePosition() }
        TestProvider.give(null) // the other app no longer lets us read it
        val again = ReaderViewModel(app as Application, saved)
        assertEquals(20, reading(again).viewer.position().page)
        assertTrue(again.fromOtherApp)
    }

    private suspend fun reading(model: ReaderViewModel) = withTimeout(10_000) {
        while (model.state.value !is ReaderState.Reading) delay(50)
        (model.state.value as ReaderState.Reading).session
    }

    @Test fun passwordDialog() {
        openAsOtherApp("locked.pdf").use {
            rule.waitForText("needs a password")
            rule.onNode(hasSetTextAction()).performTextInput("nope")
            rule.onNodeWithText("Open").performClick()
            rule.waitForText("Wrong password")
            rule.onNode(hasSetTextAction()).performTextReplacement("secret")
            rule.onNodeWithText("Open").performClick()
            rule.waitForPage(1, of = 3)
        }
        assertTrue(app.library.data.value.pdfs.single().locked)
        runBlocking { app.library.flush() }
        val all = listOf(app.filesDir, app.cacheDir).flatMap { it.walk().filter { file -> file.isFile && !file.name.endsWith(".pdf") } }
        for (file in all) assertFalse(file.path, file.readBytes().toString(Charsets.ISO_8859_1).contains("secret"))
    }

    @Test fun damagedFileShowsAMessage() {
        openAsOtherApp("notpdf.pdf").use {
            rule.waitForText("This file is damaged or isn't a PDF")
            rule.onNodeWithText("Close").performClick()
            rule.waitUntil(10_000) { it.state == androidx.lifecycle.Lifecycle.State.DESTROYED } // back to the other app
        }
    }

    @Test fun missingFileShowsAMessage() {
        TestProvider.give(null)
        openAsOtherApp(TestProvider.uri).use { rule.waitForText("may have been moved or deleted") }
    }

    @Test fun badPageDoesNotStopReading() {
        openAsOtherApp("badpage.pdf").use {
            rule.waitForPage(1, of = 4)
            repeat(4) { rule.pages().performTouchInput { swipeUp(durationMillis = 100) } }
            rule.waitForText("Page 4 can't be shown")
            rule.pages().performTouchInput { doubleClick(center) }
            rule.waitForIdle()
            rule.pages().performTouchInput { doubleClick(center) }
            rule.waitForIdle()
            repeat(4) { rule.pages().performTouchInput { swipeDown(durationMillis = 100) } }
            rule.waitForPage(1, of = 4)
            rule.waitForDrawing()
        }
    }

    @Test fun barsShowOnTapAndHide() {
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(1, of = 30)
            assertFalse("hidden at first", isShown("book.pdf"))
            rule.pages().performClick()
            rule.waitForText("book.pdf")
            rule.onNodeWithText("1/30").assertIsDisplayed()
            rule.onNodeWithContentDescription("Back").assertIsDisplayed()
            rule.mainClock.advanceTimeBy(4000)
            rule.waitUntil { !isShown("book.pdf") }
            rule.pages().performClick()
            rule.waitForText("book.pdf")
            rule.pages().performTouchInput { swipeUp(startY = centerY, endY = centerY - 600) }
            rule.waitUntil(1000) { !isShown("book.pdf") }
        }
    }

    @Test fun openingShowsWhatIsHappening() {
        TestProvider.give(testFile("smallscan.pdf"), name = "smallscan.pdf", asPipe = true, delayPerPart = 300)
        openAsOtherApp(TestProvider.uri).use {
            rule.waitForText("of 3 MB")
            assertTrue(isShown("Copying"))
            rule.onNodeWithText("Cancel").performClick()
            rule.waitUntil(10_000) { it.state == androidx.lifecycle.Lifecycle.State.DESTROYED }
        }
    }
}
