package com.personal.readpdf.reader

import android.graphics.Bitmap
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.Priority
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min

private const val TAG = "PagePictures"
private const val MEMORY_LIMIT = 160_000_000L
private const val NEARBY = 2
private const val OUTDATED = 0 // instead of the width a picture was drawn for

/** A sharp piece of a page, drawn for [zoom]. [left] and [top] are pixels from the page's corner at that zoom. */
class SharpPart(val page: Int, val version: Int, val zoom: Float, val left: Int, val top: Int, val bitmap: Bitmap)

/** Draws the pages on the screen and a few around them, and forgets the ones far away. */
class PagePictures(private val pdf: OpenPdf, private val queue: DrawQueue, private val viewer: ViewerState) {
    private class Picture(val bitmap: Bitmap, val width: Int, val version: Int)

    private val pictures = mutableStateMapOf<Int, Picture>()
    private val failed = mutableStateMapOf<Int, Unit>()
    private val changes = mutableStateMapOf<Int, Int>()
    private var changed by mutableIntStateOf(0)
    private var drawnFor: List<Any>? = null
    var sharp by mutableStateOf(emptyList<SharpPart>())
        private set

    fun get(page: Int): Bitmap? = pictures[page]?.bitmap // after a rotation the old one is shown until the new one is ready
    fun has(page: Int) = page in pictures
    fun hasFailed(page: Int) = page in failed

    /** Rises when the page gets other contents. */
    fun version(page: Int) = changes[page] ?: 0

    /** True if everything that shows of the page is at least that new. */
    fun isShown(page: Int, version: Int) = (pictures[page]?.version ?: -1) >= version && sharp.all { it.page != page || it.version >= version }

    /** The page has other contents now, or all pages if it is null. The old picture stays until the new one is ready. */
    fun refresh(page: Int?) {
        for (each in if (page == null) pictures.keys.toList() else listOf(page)) {
            changes[each] = (changes[each] ?: 0) + 1
            failed.remove(each)
            pictures[each]?.let { pictures[each] = Picture(it.bitmap, OUTDATED, it.version) }
        }
        changed++
    }

    /** Draws one page at a time, choosing again after each, so pages scrolled past are never waited for. */
    suspend fun drawPages(): Nothing = coroutineScope {
        while (true) {
            val page = snapshotFlow { nextPage() }.filterNotNull().first()
            val drawing = launch { draw(page) }
            val watching = launch {
                snapshotFlow { page in viewer.visiblePages.first - NEARBY..viewer.visiblePages.last + NEARBY }.first { !it }
                drawing.cancel()
            }
            drawing.join()
            watching.cancel()
        }
        @Suppress("UNREACHABLE_CODE") error("never ends")
    }

    /** Draws what is on the screen again at the current zoom, a moment after it stops moving. */
    suspend fun drawSharpParts() = snapshotFlow { listOf(viewer.zoom, viewer.scroll, viewer.layout, changed) }.collectLatest { now ->
        val moved = now.dropLast(1) != drawnFor
        drawnFor = now.dropLast(1)
        if (viewer.zoom <= 1.01f) {
            sharp = emptyList()
            return@collectLatest
        }
        if (moved) delay(150)
        try {
            sharp = viewer.visiblePages.filter { !hasFailed(it) }.mapNotNull { sharpPart(it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sharp part can't be drawn", e)
        }
    }

    private suspend fun draw(page: Int) {
        val width = viewer.layout.viewWidth
        val before = version(page)
        val priority = if (page in viewer.visiblePages) Priority.VISIBLE else Priority.NEARBY
        try {
            pictures[page] = Picture(queue.run(priority) { pdf.draw(page, width) }, if (version(page) == before) width else OUTDATED, before)
            forgetFarPages()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Page $page can't be drawn", e)
            failed[page] = Unit
        }
    }

    private suspend fun sharpPart(page: Int): SharpPart? {
        val zoom = viewer.zoom
        val layout = viewer.layout
        val corner = viewer.toScreen(page, 0f, 0f)
        val left = max(0f, -corner.x).toInt()
        val top = max(0f, -corner.y).toInt()
        val width = min(layout.viewWidth.toFloat(), layout.viewWidth * zoom - left).toInt()
        val height = min(layout.height(page) * zoom - top, viewer.viewHeight - max(0f, corner.y)).toInt()
        if (width <= 0 || height <= 0) return null
        val scale = layout.viewWidth * zoom / viewer.sizes[page].width
        val version = version(page)
        return SharpPart(page, version, zoom, left, top, queue.run(Priority.VISIBLE) { pdf.drawPart(page, scale, left, top, width, height) })
    }

    private fun nextPage(): Int? = wantedPages().firstOrNull { it !in failed && pictures[it]?.width != viewer.layout.viewWidth }

    /** The visible pages, then as many around them as fit in memory. */
    private fun wantedPages(): List<Int> {
        val visible = viewer.visiblePages
        if (visible.isEmpty()) return emptyList()
        var bytes = visible.sumOf { size(it) }
        val nearby = (1..NEARBY).flatMap { listOf(visible.last + it, visible.first - it) }
            .filter { it in viewer.sizes.indices }
            .takeWhile { page -> bytes += size(page); bytes <= MEMORY_LIMIT }
        return visible + nearby
    }

    private fun size(page: Int) = min(64_000_000L, viewer.layout.viewWidth.toLong() * viewer.layout.height(page).toLong() * 4)

    private fun forgetFarPages() {
        val wanted = wantedPages().toSet()
        val current = viewer.currentPage
        var bytes = pictures.values.sumOf { it.bitmap.allocationByteCount.toLong() }
        val limit = min(MEMORY_LIMIT, 10 * size(current))
        for (page in pictures.keys.filter { it !in wanted }.sortedByDescending { kotlin.math.abs(it - current) }) {
            if (bytes <= limit) break
            bytes -= pictures.remove(page)!!.bitmap.allocationByteCount
        }
    }
}
