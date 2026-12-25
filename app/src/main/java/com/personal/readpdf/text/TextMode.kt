package com.personal.readpdf.text

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.text.TextLayoutResult
import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.engine.Priority
import com.personal.readpdf.engine.orNull
import com.personal.readpdf.export.Paragraph
import com.personal.readpdf.export.PictureBlock
import com.personal.readpdf.export.layOut
import com.personal.readpdf.library.Position
import com.personal.readpdf.reader.Links
import com.personal.readpdf.reader.ViewerState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.math.ceil
import kotlin.math.roundToInt

private const val PAGES = 8 // in a part
private const val AROUND = 2 // more pages before and after a part, to recognise headers and to see whether text goes on
private const val MOST_PARTS = 4
private const val NEAR = 12 // rows before the end, when the next part is loaded
private const val ROWS_AT_ONCE = 80
private const val FLASH_MS = 700L

/** The PDF as one text that fits the screen. Only the parts around the place that is being read are loaded. */
class TextMode(
    private val pdf: OpenPdf,
    private val queue: DrawQueue,
    private val viewer: ViewerState,
    private val version: () -> Int,
    private val folder: File,
    private val scope: CoroutineScope,
) {
    private val count = pdf.sizes.size

    var isOn by mutableStateOf(false)
        private set
    val list = LazyListState()
    private var parts by mutableStateOf(emptyList<Part>())
    private var hidden by mutableIntStateOf(0)
    private val all: List<TextItem> by derivedStateOf { items(parts) }
    val items: List<TextItem> by derivedStateOf { all.drop(hidden) }

    /** There is a row of empty space where the next part will be. */
    val hasMoreAbove by derivedStateOf { parts.isNotEmpty() && parts.first().pages.first > 0 }
    val hasMoreBelow by derivedStateOf { parts.isNotEmpty() && parts.last().pages.last < count - 1 }
    private val rowsAbove get() = if (hasMoreAbove) 1 else 0

    /** The size of most of its text, in points. It stays the same once enough was seen, or everything would change its size while scrolling. */
    var bodySize by mutableFloatStateOf(10f)
        private set
    private var lettersSeen = 0

    /** Whether the PDF allows it. */
    var mayCopy by mutableStateOf(false)
        private set

    fun pageWidth(page: Int) = viewer.sizes[page].width

    private class Wanted(val page: Int, val y: Float, val left: Float, val find: (TextItem) -> IntRange?)

    /**
     * Letter [at] of a row is at the top of the screen, also after the text got larger or the phone was turned. Null until the row was measured.
     * [into] is how much of its line is above the top, from 0 to 1.
     */
    private class Anchor(val key: Long, val at: Int?, val into: Float = 0f)

    private var wanted by mutableStateOf<Wanted?>(null)
    private var anchor: Anchor? = null
    private var moved = false
    private var closedAt: Position? = null
    /** Rises with every jump, so that the row that is jumped to can go to the right line. */
    var jump by mutableIntStateOf(0)
        private set

    /** The key of the row that is marked for a moment after switching, and what is marked on the page. */
    var flash by mutableStateOf<Long?>(null)
        private set
    var pageFlash by mutableStateOf<PlaceOnPage?>(null)
        private set
    private var flashing: Job? = null

    private val contents = mutableMapOf<Int, PageContent?>()
    private var loadedVersion = -1

    init {
        scope.launch { mayCopy = orNull("Can't ask about copying") { pdf.call { it.canCopy() } } ?: false }
        scope.launch { snapshotFlow { version() to next() }.collectLatest { (_, part) -> if (part != null) load(part) } }
        scope.launch {
            var moving = false
            snapshotFlow { Triple(list.isScrollInProgress, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }.collect { (now, _, _) ->
                if (now || moving) follow()
                moving = now
            }
        }
    }

    // Switching

    /** Comes back when the text is there. */
    suspend fun open() {
        if (isOn) return
        val position = viewer.position()
        var place = position
        if (parts.isEmpty() || position != closedAt || version() != loadedVersion) {
            val page = viewer.currentPage
            if (page != position.page) place = position.copy(page = page, offset = 0f)
            want(place, left = position.x * viewer.sizes[page].width)
            load(page / PAGES)
        }
        viewer.elsewhere = place
        moved = false
        isOn = true
        anchor?.takeIf { (it.at ?: 0) > 0 || rowOf(it.key) > 0 }?.let { flash(row = it.key) }
    }

    /** For a PDF that was being read as text. */
    fun resume() {
        isOn = true
        show(viewer.position())
        moved = false
    }

    fun close() {
        if (!isOn) return
        val to = viewer.elsewhere
        val here = anchor?.let { anchor -> all.find { it.key == anchor.key }?.placeAt(anchor.at ?: 0) }?.takeIf { it.page == to?.page }
        viewer.elsewhere = null
        isOn = false
        if (moved && to != null) viewer.goTo(if (here == null) to else to.copy(x = to.xFor(here)))
        closedAt = viewer.position()
        if (here != null && (here.page > 0 || (anchor?.at ?: 0) > 0)) flash(place = here)
    }

    /** Zoomed in, the text has to be on the screen from side to side too. */
    private fun Position.xFor(place: PlaceOnPage): Float {
        val left = place.area.left / viewer.sizes[place.page].width
        return if (zoom <= 1.01f || left in x..x + 1 / zoom * 0.7f) x else (left - 0.02f).coerceAtLeast(0f)
    }

    private fun flash(row: Long? = null, place: PlaceOnPage? = null) {
        flashing?.cancel()
        flash = row
        pageFlash = place
        flashing = scope.launch {
            delay(FLASH_MS)
            flash = null
            pageFlash = null
        }
    }

    // Moving

    /** Goes to a place on a page. [left] is where the screen begins if only a part of the page's width is meant. [find] can point out some words there. */
    fun show(position: Position, left: Float = 0f, find: (TextItem) -> IntRange? = { null }) {
        viewer.elsewhere = position
        moved = true
        want(position, left, find)
        if (version() == loadedVersion && parts.any { position.page in it.pages }) goToWanted()
    }

    private fun want(position: Position, left: Float = 0f, find: (TextItem) -> IntRange? = { null }) {
        val y = if (position.offset <= 0) 0f else position.offset * viewer.sizes[position.page].height + Links.SPACE_ABOVE
        wanted = Wanted(position.page, y, left, find)
    }

    private fun goToWanted() {
        val to = wanted ?: return
        wanted = null
        hidden = 0
        val spot = items.spot(to.page, to.y, to.left) ?: return
        val item = items[spot.item]
        anchor = Anchor(item.key, to.find(item)?.first ?: spot.at)
        list.requestScrollToItem(rowsAbove + spot.item)
        jump++
    }

    /** For the volume keys: most of a screen. */
    fun turnPage(forward: Boolean) {
        scope.launch {
            val step = list.layoutInfo.viewportSize.height * 0.9f
            list.scrollBy(if (forward) step else -step)
            follow()
        }
    }

    /** The letter at the top of the screen, as a place on a page. */
    fun top(): PlaceOnPage? = anchor?.let { anchor -> all.find { it.key == anchor.key }?.placeAt(anchor.at ?: 0) }

    /** Where the last finger came down: a row and a letter. */
    var pressed: Pair<Long, Int>? = null
    fun pressedPlace(): PlaceOnPage? = pressed?.let { (key, at) -> items.find { it.key == key }?.placeAt(at) }

    private val height get() = list.layoutInfo.run { viewportEndOffset - viewportStartOffset }.toFloat()

    /** From where to where some words of a row are on the screen, or null if the row isn't there. */
    private fun onScreen(item: TextItem, words: IntRange): ClosedFloatingPointRange<Float>? {
        val row = list.layoutInfo.visibleItemsInfo.find { it.key == item.key } ?: return null
        val shown = shown[item.key] ?: return null
        fun line(at: Int) = shown.layout.getLineForOffset((at - shown.skipped).coerceIn(0, shown.layout.layoutInput.text.length))
        val top = (row.offset - list.layoutInfo.viewportStartOffset).toFloat()
        return top + shown.top + shown.layout.getLineTop(line(words.first))..top + shown.top + shown.layout.getLineBottom(line(words.last))
    }

    /** While the app isn't on the screen, the list only knows which row will be first. */
    fun isOnScreen(item: TextItem, words: IntRange): Boolean = onScreen(item, words)?.let { it.start < height && it.endInclusive > 0 } ?: (rowOf(item.key) == list.firstVisibleItemIndex)

    /** How far to scroll until some words are well in view. Null if their row isn't on the screen. */
    fun distanceTo(item: TextItem, words: IntRange): Float? {
        val place = onScreen(item, words) ?: return null
        return if (place.start >= height * 0.1f && place.endInclusive <= height * 0.7f) 0f else place.start - height * 0.25f
    }

    suspend fun scrollBy(by: Float, ms: Int) {
        list.animateScrollBy(by, tween(ms))
        follow()
    }

    /** What is in a row while it is on the screen. The text begins with letter [skipped], [top] pixels below the top of the row. */
    class Shown(val layout: TextLayoutResult, val top: Float, val skipped: Int) {
        /** The space above the text belongs to the first line. */
        fun from(line: Int) = if (line == 0) 0f else top + layout.getLineTop(line)
        fun height(line: Int) = top + layout.getLineBottom(line) - from(line)
    }

    private val shown = mutableMapOf<Long, Shown>()

    fun forget(key: Long) { shown.remove(key) }

    /** The row with [key] has its text now, or another size. */
    fun settle(key: Long, now: Shown) {
        shown[key] = now
        val anchor = anchor?.takeIf { it.key == key } ?: return
        val row = rowOf(key)
        if (row < 0 || list.isScrollInProgress) return
        val at = (anchor.at ?: return follow()) - now.skipped
        val line = if (at <= 0) 0 else now.layout.getLineForOffset(at.coerceAtMost(now.layout.layoutInput.text.length))
        val y = if (anchor.into > 0) (now.from(line) + anchor.into * now.height(line)).roundToInt() else ceil(now.from(line)).toInt()
        if (list.firstVisibleItemIndex != row || list.firstVisibleItemScrollOffset != y) list.requestScrollToItem(row, y)
    }

    private fun rowOf(key: Long) = items.indexOfFirst { it.key == key }.let { if (it < 0) it else it + rowsAbove }

    /** Page number, bookmarks and the saved place go with the text. */
    private fun follow() {
        if (!isOn || wanted != null) return
        val item = items.getOrNull(list.firstVisibleItemIndex - rowsAbove) ?: return
        var into = 0f
        val at = shown[item.key]?.run {
            val line = layout.getLineForVerticalPosition(list.firstVisibleItemScrollOffset + 1 - top)
            into = ((list.firstVisibleItemScrollOffset - from(line)) / height(line)).coerceIn(0f, 1f)
            layout.getLineStart(line).let { if (it == 0) 0 else it + skipped }
        } ?: 0
        anchor = Anchor(item.key, at.takeIf { item.key in shown || item.block !is Paragraph }, into)
        moved = true
        // At the end, the last page is on the screen but its text can't get up to the top
        val last = if (list.canScrollForward || hasMoreBelow) null else items.lastOrNull()
        val place = last?.run { block?.places?.lastOrNull()?.let { placeAt(it.at) } ?: placeAt(0) } ?: item.placeAt(at)
        val offset = (place.y - Links.SPACE_ABOVE) / viewer.sizes[place.page].height
        val isTop = item.key == all.firstOrNull()?.key && at == 0 && !hasMoreAbove && last == null
        viewer.elsewhere = viewer.position().copy(page = place.page, offset = if (isTop) 0f else offset.coerceIn(0f, 1f))
    }

    // Loading

    /** The part that is needed now. */
    private fun next(): Int? {
        if (!isOn) return null
        wanted?.let { return it.page / PAGES }
        if (version() != loadedVersion) return viewer.currentPage / PAGES
        val visible = list.layoutInfo.visibleItemsInfo
        if (parts.isEmpty() || visible.isEmpty()) return null
        return when {
            hasMoreBelow && visible.last().index >= rowsAbove + items.size - NEAR -> parts.last().pages.first / PAGES + 1
            hasMoreAbove && visible.first().index < rowsAbove + NEAR -> parts.first().pages.first / PAGES - 1
            else -> null
        }
    }

    private suspend fun load(number: Int) {
        val now = version()
        val isNew = now != loadedVersion
        if (isNew) {
            contents.clear()
            loadedVersion = now
            if (wanted == null) want(viewer.position())
        }
        val pages = number * PAGES..minOf(number * PAGES + PAGES, count) - 1
        val read = (maxOf(0, pages.first - AROUND)..minOf(count - 1, pages.last + AROUND)).associateWith { content(it) }
        val laid = withContext(Dispatchers.Default) { layOut(read.mapNotNull { (page, content) -> content?.let { page to it } }, pages) }
        if (version() != now) return
        // The list has to come to rest between two steps
        withContext(NonCancellable) { put(Part(pages, laid, read.filterValues { it == null }.keys), alone = isNew) }
        forgetPages()
    }

    private suspend fun content(page: Int): PageContent? {
        if (page in contents) return contents[page]
        val file = file(page, loadedVersion)
        folder.mkdirs()
        return orNull("Page $page can't be read as text") { queue.run(Priority.TEXT) { pdf.read(page, pictures = true, file) } }.also { contents[page] = it }
    }

    private fun file(page: Int, version: Int) = File(folder, "$page.$version")

    private fun forgetPages() {
        val from = (parts.firstOrNull() ?: return).pages.first - AROUND
        val gone = contents.keys.filter { it !in from..parts.last().pages.last + AROUND }
        contents.keys.removeAll(gone.toSet())
        val version = loadedVersion
        scope.launch(Dispatchers.IO) { for (page in gone) file(page, version).delete() }
    }

    private suspend fun put(part: Part, alone: Boolean) {
        val (first, last) = parts.firstOrNull()?.pages?.first to parts.lastOrNull()?.pages?.last
        when {
            alone || first == null || last == null || part.pages.first != last + 1 && part.pages.last != first - 1 -> parts = listOf(part)
            part.pages.first == last + 1 -> {
                parts = parts + part
                val rows = all.count { it.page in parts.first().pages }
                if (parts.size > MOST_PARTS && list.firstVisibleItemIndex - rows > 2 * NEAR) {
                    hide(rows)
                    Snapshot.withMutableSnapshot { parts = parts.drop(1); hidden = 0 }
                }
            }
            else -> {
                val before = all.firstOrNull()
                val space = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == before?.key }?.offset
                val isAtTheEdge = list.firstVisibleItemIndex == 0 && wanted == null
                Snapshot.withMutableSnapshot {
                    // Joining it to the new part now would move the text that is being read
                    parts = listOf(part, parts.first().run { Part(pages, laid, unreadable, goesOn = false) }) + parts.drop(1)
                    hidden = all.indexOfFirst { it.key == before?.key }.coerceAtLeast(0)
                    if (isAtTheEdge && space != null) {
                        hidden = maxOf(0, hidden - ROWS_AT_ONCE)
                        list.requestScrollToItem(rowOf(before!!.key), -space)
                    }
                }
                rest()
                hide(0)
                val visible = list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                if (parts.size > MOST_PARTS && all.count { it.page !in parts.last().pages } - visible > 2 * NEAR) parts = parts.dropLast(1)
            }
        }
        measure()
        goToWanted()
    }

    private fun measure() {
        if (lettersSeen > 3000) return
        val letters = all.mapNotNull { it.block as? Paragraph }.flatMap { it.spans }.groupingBy { it.look.size }.fold(0) { sum, span -> sum + span.text.length }
        bodySize = letters.maxByOrNull { it.value }?.key?.coerceAtLeast(1f) ?: return
        lettersSeen = letters.values.sum()
    }

    /** The list keeps its place when rows above it come or go, but only if there are fewer than a hundred. */
    private suspend fun hide(rows: Int) {
        while (hidden != rows) {
            hidden += (rows - hidden).coerceIn(-ROWS_AT_ONCE, ROWS_AT_ONCE)
            rest()
        }
    }

    private suspend fun rest() {
        val rows = items.size + rowsAbove + if (hasMoreBelow) 1 else 0
        withTimeoutOrNull(300) { snapshotFlow { list.layoutInfo.totalItemsCount }.first { it == rows } }
    }

    // Pictures

    /** A picture or drawing for a place [width] pixels wide, or null if it can't be shown. */
    suspend fun picture(page: Int, block: PictureBlock, width: Int): Bitmap? = orNull("A picture on page $page can't be shown") {
        val picture = block.picture
        if (picture != null) withContext(Dispatchers.IO) {
            val bytes = picture.read()
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
            options.inSampleSize = Integer.highestOneBit((options.outWidth / width.coerceAtLeast(1)).coerceAtLeast(1))
            options.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        } else {
            val area = block.area
            val scale = minOf(width / area.width, MOST_PIXELS / area.height)
            queue.run(Priority.VISIBLE) {
                pdf.drawPart(page, scale, (area.left * scale).roundToInt(), (area.top * scale).roundToInt(), (area.width * scale).roundToInt().coerceAtLeast(1), (area.height * scale).roundToInt().coerceAtLeast(1))
            }
        }
    }

    /** Deletes what was kept for the pages. */
    fun end() {
        background.launch { if (!folder.deleteRecursively()) Log.w("TextMode", "The kept pages can't be deleted") }
    }

    private companion object {
        const val MOST_PIXELS = 4000f
        val background = CoroutineScope(Dispatchers.IO)
    }
}
