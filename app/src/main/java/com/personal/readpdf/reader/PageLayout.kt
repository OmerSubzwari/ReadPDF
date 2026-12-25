package com.personal.readpdf.reader

import androidx.compose.ui.geometry.Offset
import com.personal.readpdf.engine.PageSize

/**
 * Where pages sit when stacked in one column, each as wide as the view. Positions are pixels at zoom 1;
 * scroll positions are pixels at the current zoom.
 */
class PageLayout(pageSizes: List<PageSize>, val viewWidth: Int, private val gapPx: Int) {
    private val heights = FloatArray(pageSizes.size) { viewWidth * pageSizes[it].height / pageSizes[it].width }
    private val tops = FloatArray(pageSizes.size)
    val totalHeight: Float

    init {
        var y = 0f
        for (page in heights.indices) {
            tops[page] = y
            y += heights[page] + gapPx
        }
        totalHeight = (y - gapPx).coerceAtLeast(0f)
    }

    val pageCount get() = heights.size
    fun top(page: Int): Float = tops[page]
    fun height(page: Int): Float = heights[page]

    fun visiblePages(scrollY: Float, viewHeight: Int, zoom: Float): IntRange {
        if (heights.isEmpty()) return IntRange.EMPTY
        return pageAt(scrollY / zoom)..pageAt((scrollY + viewHeight) / zoom)
    }

    /** Zooming keeps the point under the fingers still. Returns the new scroll position. */
    fun scrollAfterZoom(scroll: Offset, focus: Offset, oldZoom: Float, newZoom: Float): Offset =
        (scroll + focus) * (newZoom / oldZoom) - focus

    /** The last page starting at or above [y], which may be in the gap below that page. */
    fun pageAt(y: Float): Int {
        val found = tops.binarySearch(y)
        return (if (found >= 0) found else -found - 2).coerceIn(0, heights.lastIndex)
    }
}
