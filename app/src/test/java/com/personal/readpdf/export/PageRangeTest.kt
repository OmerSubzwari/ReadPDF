package com.personal.readpdf.export

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageRangeTest {
    @Test fun pagesAndRanges() {
        assertEquals(listOf(1, 2, 3, 4, 7), pagesOf("2-5, 8", 11))
        assertEquals(listOf(0), pagesOf("1", 1))
        assertEquals("spaces, another dash and an open end", listOf(0, 1, 10), pagesOf(" 1 – 2 ,11, ", 11))
    }

    @Test fun everyPageOnceAndInOrder() = assertEquals(listOf(0, 1, 2), pagesOf("3, 1-2, 2", 3))

    @Test fun noPagesOfThisPdf() = listOf("", " , ", "0", "12", "5-12", "5-2", "a", "2-", "-3", "1.5", "2-3-4", "99999999999999").forEach { assertNull(it, pagesOf(it, 11)) }
}
