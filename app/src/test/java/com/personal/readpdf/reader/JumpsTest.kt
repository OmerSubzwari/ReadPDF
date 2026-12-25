package com.personal.readpdf.reader

import com.personal.readpdf.library.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class JumpsTest {
    private val jumps = Jumps()

    @Test fun backReturnsInReverseOrder() {
        jumps.jumped(from = Position(2), to = Position(10))
        jumps.jumped(from = Position(11, 0.5f), to = Position(20))
        assertEquals(Position(11, 0.5f), jumps.last)
        assertEquals(Position(11, 0.5f), jumps.back())
        assertEquals(Position(2), jumps.back())
        assertNull(jumps.back())
        assertNull(jumps.last)
    }

    @Test fun jumpToTheSamePlaceIsNotRecorded() {
        jumps.jumped(from = Position(5, 0.2f), to = Position(5, 0.2f))
        assertNull(jumps.last)
    }

    @Test fun readingOnFromTheTargetForgetsTheWayBack() {
        jumps.jumped(from = Position(2), to = Position(10))
        jumps.nowOn(page = 12)
        assertEquals(Position(2), jumps.last)
        jumps.nowOn(page = 13)
        assertNull(jumps.last)
    }

    /** Going through the matches of one search is one trip. */
    @Test fun oneTripIsOneStepBack() {
        val search = Any()
        jumps.jumped(from = Position(2), to = Position(10), trip = search)
        jumps.jumped(from = Position(10), to = Position(20), trip = search)
        jumps.nowOn(page = 20)
        jumps.jumped(from = Position(20), to = Position(5), trip = Any())
        assertEquals(Position(20), jumps.back())
        assertEquals(Position(2), jumps.back())
        assertNull(jumps.back())
    }

    @Test fun onlyTheLatestPlacesAreKept() {
        for (page in 0 until 100) jumps.jumped(from = Position(page), to = Position(page + 500))
        var count = 0
        while (jumps.back() != null) count++
        assertEquals(20, count)
    }
}
