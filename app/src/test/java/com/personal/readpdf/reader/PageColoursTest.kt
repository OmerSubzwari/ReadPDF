package com.personal.readpdf.reader

import com.personal.readpdf.library.PageColours
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class PageColoursTest {
    /** Applies a colour matrix the way Android does. */
    private fun PageColours.show(red: Int, green: Int, blue: Int): List<Int> {
        val matrix = colourMatrix(this)!!
        return List(3) { row ->
            (matrix[row * 5] * red + matrix[row * 5 + 1] * green + matrix[row * 5 + 2] * blue + matrix[row * 5 + 4]).coerceIn(0f, 255f).roundToInt()
        }
    }

    @Test fun lightChangesNothing() = assertNull(colourMatrix(PageColours.LIGHT))

    @Test fun darkSwapsBlackAndWhite() {
        assertEquals(listOf(18, 18, 18), PageColours.DARK.show(255, 255, 255))
        assertEquals(listOf(255, 255, 255), PageColours.DARK.show(0, 0, 0))
    }

    @Test fun darkKeepsHues() {
        val (redR, redG, redB) = PageColours.DARK.show(204, 0, 0)
        assertTrue("$redR $redG $redB", redR - redG > 80 && redR - redB > 80)
        val (blueR, blueG, blueB) = PageColours.DARK.show(0, 0, 204)
        assertTrue("$blueR $blueG $blueB", blueB - blueR > 80 && blueB - blueG > 80)
    }

    @Test fun sepiaTintsWhite() {
        assertEquals(listOf(244, 236, 216), PageColours.SEPIA.show(255, 255, 255))
        assertEquals(listOf(0, 0, 0), PageColours.SEPIA.show(0, 0, 0))
    }
}
