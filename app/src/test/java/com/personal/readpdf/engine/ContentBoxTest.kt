package com.personal.readpdf.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentBoxTest {
    private val width = 200
    private val height = 280

    /** A page with lines of "text" from 20 to 80 % across and 10 to 90 % down. */
    private fun page(paper: Int, ink: Int): IntArray = IntArray(width * height) { at ->
        val (x, y) = at % width to at / width
        if (x in 40 until 160 && y in 28 until 252 && y % 4 < 2) ink else paper
    }

    private fun grey(value: Int) = (0xFF shl 24) or (value shl 16) or (value shl 8) or value

    private fun assertText(box: FloatArray) = assertArrayEquals(floatArrayOf(0.18f, 0.08f, 0.82f, 0.92f), box, 0.02f)

    @Test fun findsTextInsideMargins() = assertText(contentBox(page(grey(255), grey(0)), width, height))

    @Test fun darkBackgroundWorks() = assertText(contentBox(page(grey(20), grey(240)), width, height))

    @Test fun ignoresSpecksAndNoise() {
        val random = kotlin.random.Random(1)
        val page = page(grey(232), grey(40)).map { grey(((it and 0xFF) + random.nextInt(-9, 10)).coerceIn(0, 255)) }.toIntArray()
        for (at in listOf(5 * width + 3, 140 * width + 190, 270 * width + 100)) page[at] = grey(0)
        assertText(contentBox(page, width, height))
    }

    @Test fun blankPageGivesTheWholePage() =
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), contentBox(IntArray(width * height) { grey(255) }, width, height), 0f)

    @Test fun fullPagePictureGivesTheWholePage() {
        val picture = IntArray(width * height) { grey((it * 7919 % 251)) }
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 1f), contentBox(picture, width, height), 0.03f)
    }

    @Test fun marginsToCropComeFromThePagesThatHaveThem() {
        val text = floatArrayOf(0.15f, 0.1f, 0.8f, 0.9f)
        val otherSide = floatArrayOf(0.2f, 0.1f, 0.85f, 0.9f)
        val cover = floatArrayOf(0f, 0f, 1f, 1f)
        val all = commonTextWidth(listOf(cover, text, otherSide))!!
        assertEquals(0.15f, all.start, 0.001f)
        assertEquals(0.85f, all.endInclusive, 0.001f)
        assertTrue(commonTextWidth(listOf(cover)) == null)
    }
}
