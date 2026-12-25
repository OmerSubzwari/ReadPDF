package com.personal.readpdf.reader

import android.media.AudioManager
import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasText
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
import com.personal.readpdf.library.Settings
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.openMore
import com.personal.readpdf.pages
import com.personal.readpdf.session
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ControlsTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as App
    private val audio = app.getSystemService(AudioManager::class.java)
    private val volumeBefore = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    @Before fun clean() {
        forgetEverything()
        setVolume(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC) / 2)
    }

    @After fun restore() = setVolume(volumeBefore)

    private fun setVolume(to: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0)
    private fun volume() = audio.getStreamVolume(AudioManager.STREAM_MUSIC)

    private fun press(key: Int) {
        instrumentation.sendKeyDownUpSync(key)
        rule.waitForIdle()
    }

    /** For the first press, Android only shows its slider. */
    private fun pressUntilTheVolumeChanges(from: Int) = rule.waitUntil("the volume changes", 10_000) {
        press(KeyEvent.KEYCODE_VOLUME_DOWN)
        Thread.sleep(700)
        volume() != from
    }

    private fun ActivityScenario<MainActivity>.brightness(): Float {
        var brightness = 0f
        onActivity { brightness = it.window.attributes.screenBrightness }
        return brightness
    }

    private fun swipeLeftEdge(by: Float) {
        rule.pages().performTouchInput {
            down(Offset(10f, height / 2f))
            repeat(10) { moveBy(Offset(0f, by / 10)) }
            moveBy(Offset.Zero, delayMillis = 200)
            up()
        }
        rule.waitForIdle()
    }

    @Test fun volumeKeysTurnPages() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            val volume = volume()
            press(KeyEvent.KEYCODE_VOLUME_DOWN)
            press(KeyEvent.KEYCODE_VOLUME_DOWN)
            assertEquals(2, scenario.session().viewer.position().page)
            press(KeyEvent.KEYCODE_VOLUME_UP)
            assertEquals(1, scenario.session().viewer.position().page)
            assertEquals("the volume stays", volume, volume())

            rule.openMore()
            rule.onNodeWithText("Volume keys turn pages").performClick()
            assertEquals(false, app.library.data.value.settings.volumeKeys)
            press(KeyEvent.KEYCODE_BACK) // closes the sheet
            rule.waitUntil(5000) { rule.onAllNodes(hasText("Volume keys turn pages")).fetchSemanticsNodes().isEmpty() }
            pressUntilTheVolumeChanges(volume)
            assertEquals(1, scenario.session().viewer.position().page)
        }
    }

    @Test fun volumeKeysWorkNormallyOnHome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            rule.waitForText("Open a PDF")
            val volume = volume()
            pressUntilTheVolumeChanges(volume)
        }
    }

    @Test fun leftEdgeChangesBrightness() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            swipeLeftEdge(by = 200f) // sets it to something first
            val darker = scenario.brightness()
            assertTrue("$darker", darker in 0.01f..1f)
            swipeLeftEdge(by = -400f)
            assertTrue("up is brighter", scenario.brightness() > darker)
            rule.waitForText("%")
            repeat(3) { swipeLeftEdge(by = 1100f) }
            assertEquals("never black", 0.01f, scenario.brightness(), 0.001f)
            assertEquals("the page stays", 0f, scenario.session().viewer.scroll.y)

            app.library.update { it.copy(settings = Settings(edgeBrightness = false)) }
            rule.waitForIdle()
            swipeLeftEdge(by = -400f)
            assertTrue("scrolls instead", scenario.session().viewer.scroll.y > 300)
        }
    }

    @Test fun brightnessResetsAfterReading() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            rule.waitForText("Open a PDF")
            com.personal.readpdf.TestProvider.give(com.personal.readpdf.testFile("simple.pdf"))
            scenario.onActivity { androidx.lifecycle.ViewModelProvider(it)[ReaderViewModel::class.java].open(com.personal.readpdf.TestProvider.uri, fromOtherApp = false) }
            rule.waitForPage(1, of = 3)
            swipeLeftEdge(by = 300f)
            assertNotEquals(-1f, scenario.brightness())
            scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
            rule.waitForText("Open a PDF")
            assertEquals("Android decides again", -1f, scenario.brightness())
        }
    }
}
