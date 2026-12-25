package com.personal.readpdf.reader

import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import com.personal.readpdf.engine.PageSize
import com.personal.readpdf.library.Position
import kotlin.math.max
import kotlin.math.min

private const val MAX_ZOOM = 8f

/** A place on a page, in points from its top-left corner. */
data class PagePoint(val page: Int, val x: Float, val y: Float)

/** What part of the PDF is on the screen. Zoom 1 fits the page's width. */
class ViewerState(val sizes: List<PageSize>, private val gapPx: Int) {
    var layout by mutableStateOf(PageLayout(sizes, 1, gapPx))
        private set
    var viewHeight by mutableIntStateOf(0)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var scroll by mutableStateOf(Offset.Zero)
        private set

    /** The part of the page's width that fills the screen while cropping, as a share from 0 to 1. */
    var crop by mutableStateOf<ClosedFloatingPointRange<Float>?>(null)
        private set
    var zoomLocked by mutableStateOf(false)

    /** Where to go once the screen's size is known. */
    private var waiting by mutableStateOf<Position?>(Position())

    /** Where someone is in text mode. The pages are out of sight then and stay where they are. */
    var elsewhere by mutableStateOf<Position?>(null)

    /** What covers the bottom of the screen, so the end of the last page has to come up higher. In pixels. */
    var covered by mutableIntStateOf(0)
        private set

    fun cover(pixels: Int) {
        covered = pixels
        if (waiting == null) moveTo(scroll)
    }

    /** Space above the pages when they don't fill the screen. */
    private val topSpace get() = topSpace(zoom)
    private fun topSpace(zoom: Float) = max(0f, (viewHeight - layout.totalHeight * zoom) / 2)

    val visiblePages: IntRange by derivedStateOf {
        if (waiting != null || elsewhere != null) IntRange.EMPTY else layout.visiblePages(scroll.y - topSpace, viewHeight, zoom)
    }

    /** The page in the middle of the screen. */
    val currentPage: Int by derivedStateOf {
        (elsewhere ?: waiting)?.page ?: layout.pageAt((scroll.y - topSpace + viewHeight / 2f) / zoom)
    }

    fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val place = positionOfPages()
        layout = PageLayout(sizes, width, gapPx)
        viewHeight = height
        waiting = null
        goTo(place)
    }

    fun moveTo(target: Offset) {
        scroll = limited(target)
    }

    private fun limited(target: Offset): Offset {
        val maxX = layout.viewWidth * (zoom - 1)
        val maxY = max(0f, layout.totalHeight * zoom - viewHeight + covered)
        return Offset(target.x.coerceIn(0f, maxX), target.y.coerceIn(0f, maxY))
    }

    /** Moves the pages with a finger. Cropped or locked pages don't drift sideways. */
    fun drag(by: Offset) {
        val crop = crop
        val atCrop = crop != null && isNear(zoom, crop.zoom())
        moveTo(scroll - if (zoomLocked || atCrop) Offset(0f, by.y) else by)
    }

    fun zoomBy(factor: Float, focus: Offset) {
        if (!zoomLocked) show(viewAt((zoom * factor).coerceIn(1f, MAX_ZOOM), focus))
    }

    class View(val zoom: Float, val scroll: Offset)

    fun show(view: View) {
        zoom = view.zoom
        moveTo(view.scroll)
    }

    /** The view at another zoom, with the point at [focus] still in the same place. */
    private fun viewAt(newZoom: Float, focus: Offset): View {
        val inContent = focus - Offset(0f, topSpace(zoom))
        val target = layout.scrollAfterZoom(scroll, inContent, zoom, newZoom)
        return View(newZoom, target + Offset(0f, topSpace(newZoom) - topSpace(zoom)))
    }

    /** For a double-tap: makes the text as wide as the screen, or shows the whole page if it already is. */
    fun toggledWidth(text: ClosedFloatingPointRange<Float>, touch: Offset): View {
        if (zoomLocked) return View(zoom, scroll)
        val range = crop ?: text
        if (range.endInclusive - range.start > 0.95f) return viewAt(if (isNear(zoom, 2f)) 1f else 2f, touch) // no margins: just zoom in
        if (isNear(zoom, range.zoom())) return viewAt(1f, touch)
        return viewAt(range.zoom(), touch).let { View(it.zoom, Offset(range.scrollX(), it.scroll.y)) }
    }

    /** Null switches cropping off. Without [moveThere], the current zoom stays until the next double-tap. */
    fun cropTo(range: ClosedFloatingPointRange<Float>?, moveThere: Boolean = true) {
        crop = range
        if (!moveThere) return
        val place = position()
        goTo(if (range == null) place.copy(zoom = 1f, x = 0f) else place.copy(zoom = range.zoom(), x = range.start))
    }

    private fun ClosedFloatingPointRange<Float>.zoom() = (1 / (endInclusive - start)).coerceIn(1f, MAX_ZOOM)
    private fun ClosedFloatingPointRange<Float>.scrollX() = start * layout.viewWidth * zoom()
    private fun isNear(a: Float, b: Float) = kotlin.math.abs(a - b) < 0.01f * b

    fun position(): Position = elsewhere ?: positionOfPages()

    private fun positionOfPages(): Position {
        waiting?.let { return it }
        val page = layout.pageAt(scroll.y / zoom)
        return Position(page, (scroll.y / zoom - layout.top(page)) / layout.height(page), zoom, scroll.x / zoom / layout.viewWidth)
    }

    fun goTo(position: Position) {
        val page = position.page.coerceIn(0, sizes.lastIndex)
        if (waiting != null) {
            waiting = position.copy(page = page)
            return
        }
        zoom = position.zoom.coerceIn(1f, MAX_ZOOM)
        moveTo(Offset(position.x * layout.viewWidth * zoom, (layout.top(page) + position.offset * layout.height(page)) * zoom))
    }

    /** For the volume keys: one page, or most of a screen while the page is taller than that. */
    fun turnPage(forward: Boolean) {
        val y = scroll.y
        val page = layout.pageAt((y + 1) / zoom)
        fun top(page: Int) = layout.top(page) * zoom
        fun bottom(page: Int) = (layout.top(page) + layout.height(page)) * zoom
        val step = viewHeight * 0.9f // the last lines stay visible, so it's clear where to read on
        val target = when {
            forward && bottom(page) > y + viewHeight + 1 -> min(y + step, bottom(page) - viewHeight)
            forward -> if (page < sizes.lastIndex) top(page + 1) else y
            y > top(page) + 1 -> max(y - step, top(page))
            else -> if (page > 0) max(bottom(page - 1) - viewHeight, top(page - 1)) else y
        }
        moveTo(Offset(scroll.x, target))
    }

    /** Scrolls to a part of a page, given in points, unless it is already well in view. */
    fun reveal(page: Int, left: Float, top: Float, right: Float, bottom: Float) {
        if (waiting != null) goTo(Position(page, top / sizes[page].height)) else moveTo(revealed(page, left, top, right, bottom))
    }

    /** Where to scroll to for that. */
    fun revealed(page: Int, left: Float, top: Float, right: Float, bottom: Float): Offset {
        val start = toScreen(page, left, top)
        val end = toScreen(page, right, bottom)
        val x = if (start.x >= 0 && end.x <= layout.viewWidth) 0f else (start.x + end.x - layout.viewWidth) / 2
        val y = if (start.y >= viewHeight * 0.1f && end.y <= viewHeight * 0.75f) 0f else start.y - viewHeight * 0.3f
        return limited(scroll + Offset(x, y))
    }

    /** Whether some of that part of a page is on the screen. */
    fun isOnScreen(page: Int, left: Float, top: Float, right: Float, bottom: Float): Boolean {
        val start = toScreen(page, left, top)
        val end = toScreen(page, right, bottom)
        return start.x < layout.viewWidth && end.x > 0 && start.y < viewHeight - covered && end.y > 0
    }

    /** Null if there is no page at that place on the screen. */
    fun toPage(screen: Offset): PagePoint? {
        val y = (scroll.y - topSpace + screen.y) / zoom
        val page = layout.pageAt(y)
        val inPage = y - layout.top(page)
        if (inPage < 0 || inPage > layout.height(page)) return null
        return toPoints(page, screen)
    }

    /** Where a place on the screen is, measured from [page]'s corner. It can be outside the page. */
    fun toPoints(page: Int, screen: Offset): PagePoint {
        val pointsPerPixel = sizes[page].width / layout.viewWidth
        val y = (scroll.y - topSpace + screen.y) / zoom - layout.top(page)
        return PagePoint(page, (scroll.x + screen.x) / zoom * pointsPerPixel, y * pointsPerPixel)
    }

    fun pixelsPerPoint(page: Int) = layout.viewWidth / sizes[page].width * zoom

    fun toScreen(page: Int, x: Float, y: Float): Offset {
        val pixelsPerPoint = layout.viewWidth / sizes[page].width
        return Offset(x * pixelsPerPoint * zoom - scroll.x, (layout.top(page) + y * pixelsPerPoint) * zoom - scroll.y + topSpace)
    }
}
