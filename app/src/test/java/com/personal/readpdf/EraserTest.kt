package com.personal.readpdf

import com.personal.readpdf.reader.Strokes
import com.personal.readpdf.reader.erase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EraserTest {
    private val line = Strokes(floatArrayOf(0f, 0f, 100f, 0f), intArrayOf(2))

    @Test fun cutsALongLineInTwo() {
        val left = erase(line, floatArrayOf(50f, -20f, 50f, 20f), 5f)!!
        assertEquals(2, left.sizes.size)
        val x = left.points.filterIndexed { at, _ -> at % 2 == 0 }
        assertTrue("nothing left under the eraser", x.none { it in 45f..55f })
        assertEquals(45f, x.take(left.sizes[0]).max(), 3f)
        assertEquals(55f, x.drop(left.sizes[0]).min(), 3f)
        assertEquals(0f to 100f, x.min() to x.max())
    }

    @Test fun leavesWhatItDoesNotTouch() {
        assertNull(erase(line, floatArrayOf(0f, 10f, 100f, 10f), 5f))
        val two = Strokes(floatArrayOf(0f, 0f, 100f, 0f, 0f, 50f, 100f, 50f), intArrayOf(2, 2))
        val left = erase(two, floatArrayOf(0f, 0f, 100f, 0f), 5f)!!
        assertEquals(listOf(0f, 50f, 100f, 50f), left.points.toList())
    }

    @Test fun nothingIsLeftOfWhatWasFullyErased() {
        assertEquals(0, erase(line, floatArrayOf(0f, 0f, 100f, 0f), 5f)!!.sizes.size)
        assertEquals(0, erase(Strokes(floatArrayOf(10f, 10f, 10.1f, 10f), intArrayOf(2)), floatArrayOf(10f, 12f), 5f)!!.sizes.size)
    }

    @Test fun cutsTheEndOff() {
        val left = erase(line, floatArrayOf(100f, 0f), 10f)!!
        assertEquals(1, left.sizes.size)
        assertEquals(90f, left.points.filterIndexed { at, _ -> at % 2 == 0 }.max(), 5f)
    }
}
