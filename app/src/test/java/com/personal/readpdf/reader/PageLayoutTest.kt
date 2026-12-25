package com.personal.readpdf.reader

import androidx.compose.ui.geometry.Offset
import com.personal.readpdf.engine.PageSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PageLayoutTest {
    private fun pages(count: Int, width: Float = 100f, height: Float = 200f) = List(count) { PageSize(width, height) }

    @Test fun pagesStackWithGaps() {
        val layout = PageLayout(pages(2), viewWidth = 1000, gapPx = 10)
        assertEquals(0f, layout.top(0))
        assertEquals(2010f, layout.top(1))
        assertEquals(4010f, layout.totalHeight)
    }

    @Test fun mixedPageSizes() {
        val layout = PageLayout(listOf(PageSize(200f, 100f), PageSize(100f, 200f)), viewWidth = 1000, gapPx = 10)
        assertEquals(500f, layout.height(0))
        assertEquals(510f, layout.top(1))
    }

    @Test fun visiblePagesAtTopAndEnd() {
        val layout = PageLayout(pages(5), viewWidth = 1000, gapPx = 10)
        assertEquals(0..0, layout.visiblePages(0f, 1500, 1f))
        assertEquals(0..1, layout.visiblePages(1000f, 1500, 1f))
        assertEquals(4..4, layout.visiblePages(layout.totalHeight - 1500, 1500, 1f))
    }

    @Test fun visiblePagesWhenZoomed() {
        val layout = PageLayout(pages(5), viewWidth = 1000, gapPx = 10)
        assertEquals(0..1, layout.visiblePages(0f, 2500, 1f))
        assertEquals(0..0, layout.visiblePages(0f, 2500, 2f))
        assertEquals(1..1, layout.visiblePages(layout.top(1) * 2, 2500, 2f))
    }

    @Test fun zoomKeepsFocusStill() {
        val layout = PageLayout(pages(500), viewWidth = 1000, gapPx = 10)
        val scroll = Offset(120f, 700_000f)
        val focus = Offset(400f, 900f)
        val after = layout.scrollAfterZoom(scroll, focus, oldZoom = 1.5f, newZoom = 4f)
        val before = (scroll + focus) / 1.5f
        val now = (after + focus) / 4f
        assertEquals(before.x, now.x, 0.5f)
        assertEquals(before.y, now.y, 0.5f)
    }

    @Test fun fiveHundredPagesAreFast() {
        val layout = PageLayout(pages(500), viewWidth = 1080, gapPx = 10)
        val start = System.nanoTime()
        repeat(10_000) { layout.visiblePages(it * 100f, 2400, 1f) }
        assertTrue((System.nanoTime() - start) / 1_000_000 < 1000)
    }
}
