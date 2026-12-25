package com.personal.readpdf.reader

import androidx.compose.ui.geometry.Offset
import com.personal.readpdf.engine.PageSize
import com.personal.readpdf.library.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ViewerStateTest {
    private val a4 = PageSize(595f, 842f)

    private fun viewer(sizes: List<PageSize> = List(10) { a4 }, width: Int = 1080, height: Int = 2400) =
        ViewerState(sizes, gapPx = 20).apply { resize(width, height) }

    private fun assertSame(expected: Position, actual: Position) {
        assertEquals(expected.page, actual.page)
        assertEquals(expected.offset, actual.offset, 0.01f)
        assertEquals(expected.zoom, actual.zoom, 0.001f)
        assertEquals(expected.x, actual.x, 0.01f)
    }

    @Test fun positionSurvivesARotation() {
        val place = Position(page = 7, offset = 0.4f, zoom = 2f, x = 0.25f)
        val viewer = viewer()
        viewer.goTo(place)
        assertSame(place, viewer.position())
        viewer.resize(2400, 1080)
        assertSame(place, viewer.position())
        viewer.resize(1080, 2400)
        assertSame(place, viewer.position())
    }

    /** In text mode the pages are out of sight, but bookmarks and the page number have to know the place. */
    @Test fun someoneCanReadElsewhere() {
        val (pages, text) = Position(page = 2, offset = 0.4f) to Position(page = 5, offset = 0.1f)
        val viewer = viewer()
        viewer.goTo(pages)
        viewer.elsewhere = text
        assertEquals(5, viewer.currentPage)
        assertSame(text, viewer.position())
        assertEquals("nothing needs to be drawn", IntRange.EMPTY, viewer.visiblePages)
        viewer.resize(2400, 1080)
        viewer.elsewhere = null
        assertSame(pages, viewer.position()) // the pages stayed where they were
    }

    @Test fun positionIsKeptUntilTheScreenSizeIsKnown() {
        val place = Position(page = 3, offset = 0.5f)
        val viewer = ViewerState(List(10) { a4 }, gapPx = 20)
        viewer.goTo(place)
        assertSame(place, viewer.position())
        viewer.resize(1080, 2400)
        assertSame(place, viewer.position())
    }

    @Test fun toPageAndToScreenAreOpposites() {
        val sizes = listOf(a4, PageSize(842f, 595f), PageSize(200f, 1000f), a4)
        val viewer = viewer(sizes)
        for (zoom in listOf(1f, 3f)) for (page in sizes.indices) {
            viewer.goTo(Position(page, offset = 0.1f, zoom = zoom, x = 0.2f))
            val touch = Offset(500f, 300f)
            val point = viewer.toPage(touch)!!
            val back = viewer.toScreen(point.page, point.x, point.y)
            assertEquals(touch.x, back.x, 0.5f)
            assertEquals(touch.y, back.y, 0.5f)
        }
        viewer.goTo(Position(0, zoom = 1f))
        assertNull("in the gap", viewer.toPage(Offset(500f, 1080 * 842f / 595f + 10)))
    }

    @Test fun revealMovesOnlyIfNeeded() {
        val viewer = viewer()
        viewer.goTo(Position(2, 0f))
        val before = viewer.scroll
        viewer.reveal(2, 100f, 300f, 200f, 320f)
        assertEquals("already well in view", before, viewer.scroll)
        viewer.goTo(Position(0, 0f))
        assertEquals("the top can't come down any further", viewer.scroll, viewer.revealed(0, 100f, 20f, 200f, 40f))
        viewer.reveal(7, 100f, 300f, 200f, 320f)
        assertEquals("a third down the screen", 720f, viewer.toScreen(7, 100f, 300f).y, 1f)
        viewer.goTo(Position(7, 0.3f, zoom = 4f, x = 0f))
        viewer.reveal(7, 500f, 300f, 540f, 320f)
        assertEquals("in the middle", 540f, viewer.toScreen(7, 520f, 300f).x, 1f)
    }

    @Test fun theEndComesUpAboveWhatCoversIt() {
        val viewer = viewer()
        fun end() = viewer.toScreen(9, 0f, 842f).y
        viewer.goTo(Position(9, 1f))
        assertEquals(2400f, end(), 1f)
        assertEquals(true, viewer.isOnScreen(9, 100f, 800f, 200f, 820f))
        viewer.cover(300)
        assertEquals("not by itself", 2400f, end(), 1f)
        assertEquals("behind the bar", false, viewer.isOnScreen(9, 100f, 800f, 200f, 820f))
        viewer.reveal(9, 100f, 800f, 200f, 820f)
        assertEquals(2100f, end(), 1f)
        assertEquals(true, viewer.isOnScreen(9, 100f, 800f, 200f, 820f))
        assertEquals(false, viewer.isOnScreen(2, 100f, 800f, 200f, 820f))
        viewer.cover(0)
        assertEquals("back to the end", 2400f, end(), 1f)
    }

    @Test fun pagePointsAreInPoints() {
        val viewer = viewer(width = 595)
        assertEquals(PagePoint(0, 100f, 200f), viewer.toPage(Offset(100f, 200f)))
    }

    @Test fun positionPastTheEndIsLimited() {
        val viewer = viewer()
        viewer.goTo(Position(page = 50, offset = 0.9f, zoom = 99f, x = 5f))
        assertEquals(9, viewer.visiblePages.last)
        assertEquals(8f, viewer.zoom)
    }

    @Test fun shortDocumentIsCentred() {
        val viewer = viewer(sizes = listOf(PageSize(100f, 100f)))
        assertEquals(Offset(0f, 660f), viewer.toScreen(0, 0f, 0f)) // 1080 high in a 2400 high view
        assertNull("above the page", viewer.toPage(Offset(500f, 600f)))
    }

    @Test fun zoomKeepsThePointUnderTheFingers() = zoomKeepsThePoint(viewer().apply { goTo(Position(page = 4, offset = 0.3f)) })

    @Test fun zoomKeepsThePointInAShortDocument() = zoomKeepsThePoint(viewer(sizes = listOf(PageSize(100f, 150f))))

    private fun zoomKeepsThePoint(viewer: ViewerState) {
        val fingers = Offset(700f, 900f)
        val before = viewer.toPage(fingers)!!
        viewer.zoomBy(2.5f, fingers)
        val after = viewer.toPage(fingers)!!
        assertEquals(before.page, after.page)
        assertEquals(before.x, after.x, 0.5f)
        assertEquals(before.y, after.y, 0.5f)
    }

    private fun top(viewer: ViewerState) = viewer.position().let { it.page + it.offset }

    @Test fun turnGoesToTheNextPageTop() {
        val viewer = viewer()
        viewer.goTo(Position(2, 0.4f))
        viewer.turnPage(forward = true)
        assertSame(Position(3), viewer.position())
        viewer.turnPage(forward = true)
        assertSame(Position(4), viewer.position())
        viewer.turnPage(forward = false)
        assertSame(Position(3), viewer.position())
        viewer.goTo(Position(3, 0.4f))
        viewer.turnPage(forward = false)
        assertSame(Position(3), viewer.position())
    }

    @Test fun turnMovesOneScreenWhenZoomed() {
        val viewer = viewer() // pages are 1528 high, so 4585 at zoom 3
        viewer.goTo(Position(2, 0f, zoom = 3f, x = 0.3f))
        val start = viewer.scroll
        viewer.turnPage(forward = true)
        assertEquals("90 % of a screen", start.y + 2160, viewer.scroll.y, 1f)
        assertEquals("stays where it was sideways", start.x, viewer.scroll.x, 0.1f)
        viewer.turnPage(forward = true)
        assertEquals("the rest of the page", 2400f, viewer.toScreen(2, 0f, 842f).y, 1f)
        viewer.turnPage(forward = true)
        assertEquals(Position(3, 0f, 3f, 0.3f).page, viewer.position().page)
        assertEquals(0f, viewer.toScreen(3, 0f, 0f).y, 1f)
        viewer.turnPage(forward = false)
        assertEquals("back to the end of the page before", 2400f, viewer.toScreen(2, 0f, 842f).y, 1f)
        viewer.turnPage(forward = false)
        assertEquals(start.y, viewer.scroll.y, 100f)
    }

    @Test fun turnStopsAtBothEnds() {
        for (zoom in listOf(1f, 3f)) {
            val viewer = viewer()
            viewer.goTo(Position(0, 0f, zoom))
            viewer.turnPage(forward = false)
            assertEquals(0f, viewer.scroll.y)
            repeat(40) {
                val before = top(viewer)
                viewer.turnPage(forward = true)
                org.junit.Assert.assertTrue(top(viewer) >= before)
            }
            assertEquals(2400f, viewer.toScreen(9, 0f, 842f).y, 1f)
        }
        val short = viewer(sizes = listOf(PageSize(100f, 100f)))
        short.turnPage(forward = true)
        assertEquals(Offset.Zero, short.scroll)
    }

    private val text = 0.15f..0.85f

    private fun assertTextFillsTheWidth(viewer: ViewerState) {
        assertEquals(1 / 0.7f, viewer.zoom, 0.01f)
        assertEquals(0f, viewer.toScreen(viewer.currentPage, 0.15f * 595, 0f).x, 1f)
        assertEquals(1080f, viewer.toScreen(viewer.currentPage, 0.85f * 595, 0f).x, 1f)
    }

    @Test fun doubleTapFitsTextAndBack() {
        val viewer = viewer()
        viewer.goTo(Position(page = 3, offset = 0.2f))
        val touch = Offset(500f, 800f)
        val before = viewer.toPage(touch)!!
        viewer.show(viewer.toggledWidth(text, touch))
        assertTextFillsTheWidth(viewer)
        assertEquals("the touched line stays in place", before.y, viewer.toPage(touch)!!.y, 1f)
        viewer.show(viewer.toggledWidth(text, touch))
        assertEquals(1f, viewer.zoom)
    }

    @Test fun doubleTapWithoutMarginsZoomsIn() {
        val viewer = viewer()
        viewer.show(viewer.toggledWidth(0f..1f, Offset(900f, 800f)))
        assertEquals(2f, viewer.zoom)
        viewer.show(viewer.toggledWidth(0f..1f, Offset(900f, 800f)))
        assertEquals(1f, viewer.zoom)
    }

    @Test fun cropKeepsTextStill() {
        val viewer = viewer()
        viewer.goTo(Position(page = 3, offset = 0.2f))
        viewer.cropTo(text)
        assertTextFillsTheWidth(viewer)
        assertEquals(3, viewer.position().page)
        viewer.drag(Offset(-300f, -100f))
        assertTextFillsTheWidth(viewer)
        viewer.zoomBy(0.1f, Offset(500f, 500f))
        assertEquals("pinching out shows the full page", 1f, viewer.zoom)
        viewer.show(viewer.toggledWidth(0.3f..0.6f, Offset(500f, 500f)))
        assertTextFillsTheWidth(viewer) // back to the cropped width, not this page's own
        viewer.cropTo(null)
        assertEquals(1f, viewer.zoom)
    }

    @Test fun savedZoomWinsOverCropWhenReopening() {
        val viewer = viewer()
        viewer.goTo(Position(page = 3, zoom = 4f, x = 0.5f))
        viewer.cropTo(text, moveThere = false)
        assertEquals(4f, viewer.zoom)
    }

    @Test fun zoomLockIgnoresPinchAndSideways() {
        val viewer = viewer()
        viewer.goTo(Position(page = 3, zoom = 2f, x = 0.25f))
        viewer.zoomLocked = true
        val before = viewer.scroll
        viewer.zoomBy(2f, Offset(500f, 500f))
        viewer.drag(Offset(-200f, -100f))
        assertEquals(2f, viewer.zoom)
        assertEquals(Offset(before.x, before.y + 100), viewer.scroll)
        viewer.show(viewer.toggledWidth(text, Offset(500f, 500f)))
        assertEquals("double-tap too", 2f, viewer.zoom)
    }
}
