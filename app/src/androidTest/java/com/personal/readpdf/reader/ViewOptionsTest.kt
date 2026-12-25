package com.personal.readpdf.reader

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.MainActivity
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.PageColours
import com.personal.readpdf.library.Settings
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.openMore
import com.personal.readpdf.pages
import com.personal.readpdf.pagesPicture
import com.personal.readpdf.session
import com.personal.readpdf.waitForDrawing
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ViewOptionsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App

    @Before fun clean() = forgetEverything()

    private fun ActivityScenario<MainActivity>.keepsScreenOn(): Boolean {
        var on = false
        onActivity { on = it.window.attributes.flags and FLAG_KEEP_SCREEN_ON != 0 }
        return on
    }

    private fun ActivityScenario<MainActivity>.orientation(): Int {
        var orientation = 0
        onActivity { orientation = it.requestedOrientation }
        return orientation
    }

    @Test fun optionsSurviveAReopen() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            rule.openMore()
            for (option in listOf("Sepia", "Crop side margins", "Lock zoom", "Keep screen on", "Lock rotation")) rule.onNodeWithText(option).performClick()
            rule.waitUntil(5000) { scenario.session().viewer.crop != null }
        }
        assertEquals(Settings(PageColours.SEPIA, keepScreenOn = true, rotationLock = true), app.library.data.value.settings)
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            rule.waitUntil(5000) { scenario.session().viewer.crop != null }
            assertTrue(scenario.session().viewer.zoomLocked)
            assertTrue("text fills the width: ${scenario.session().viewer.zoom}", scenario.session().viewer.zoom > 1.1f)
            assertTrue(scenario.keepsScreenOn())
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_LOCKED, scenario.orientation())
            rule.waitForDrawing()
            assertEquals("sepia paper", Color.rgb(244, 236, 216), rule.pagesPicture().getPixel(5, 5))
        }
    }

    @Test fun darkPagesAreDark() {
        app.library.update { it.copy(settings = Settings(PageColours.DARK)) }
        openAsOtherApp("smallscan.pdf").use {
            rule.waitForPage(1, of = 5)
            rule.waitForDrawing()
            val corner = rule.pagesPicture().getPixel(20, 20)
            assertTrue("paper is dark: ${Integer.toHexString(corner)}", Color.red(corner) < 70)
        }
    }

    @Test fun screenStaysOnOnlyWhileReading() {
        app.library.update { it.copy(settings = Settings(keepScreenOn = true, rotationLock = true)) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            rule.waitForText("Open a PDF")
            assertFalse(scenario.keepsScreenOn())
            com.personal.readpdf.TestProvider.give(com.personal.readpdf.testFile("simple.pdf"))
            scenario.onActivity { androidx.lifecycle.ViewModelProvider(it)[ReaderViewModel::class.java].open(com.personal.readpdf.TestProvider.uri, fromOtherApp = false) }
            rule.waitForPage(1, of = 3)
            assertTrue(scenario.keepsScreenOn())
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            rule.waitForText("Open a PDF")
            assertFalse(scenario.keepsScreenOn())
            assertEquals(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED, scenario.orientation())
        }
    }

    @Test fun doubleTapFitsTheText() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            rule.pages().performTouchInput { doubleClick(center - Offset(0f, 300f)) }
            rule.waitUntil(5000) { scenario.session().viewer.zoom > 1.2f }
            rule.waitForIdle()
            val left = scenario.session().viewer.toScreen(0, 72f, 0f).x
            assertTrue("text starts near the edge: $left", left in 0f..60f)
        }
    }

    @Test fun noMarginsToCropSaysSo() {
        openAsOtherApp("heavy.pdf").use {
            rule.waitForPage(1, of = 1)
            rule.openMore()
            rule.onNodeWithText("Crop side margins").performClick()
            rule.waitForText("no side margins to crop")
        }
    }
}
