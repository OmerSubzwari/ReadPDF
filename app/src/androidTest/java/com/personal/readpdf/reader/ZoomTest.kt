package com.personal.readpdf.reader

import android.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.Position
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.pagesPicture
import com.personal.readpdf.pixels
import com.personal.readpdf.session
import com.personal.readpdf.waitForPage
import com.personal.readpdf.withSession
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

@RunWith(AndroidJUnit4::class)
class ZoomTest {
    @get:Rule val rule = createEmptyComposeRule()

    @Before fun clean() = forgetEverything()

    /** The biggest step between two neighbouring pixels: sharp text goes from black to white at once. */
    private fun sharpness(): Int {
        val picture = rule.pagesPicture()
        val all = picture.pixels()
        return all.indices.maxOf { if (it % picture.width == 0) 0 else abs(Color.green(all[it]) - Color.green(all[it - 1])) }
    }

    @Test fun textIsSharpAgainAfterZoomingIn() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.withSession { it.viewer.goTo(Position(20, 0.1f)) }
            val session = scenario.session()
            for (factor in listOf(2f, 2f, 2f)) {
                scenario.withSession { it.viewer.zoomBy(factor, Offset(300f, 600f)) }
                rule.waitUntil("sharp at ${session.viewer.zoom}", 5000) { session.pictures.sharp.any { it.zoom == session.viewer.zoom } }
                rule.waitForIdle()
                assertTrue("steps of ${sharpness()} at zoom ${session.viewer.zoom}", sharpness() > 200)
            }
        }
    }
}
