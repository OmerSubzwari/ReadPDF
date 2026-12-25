package com.personal.readpdf.aloud

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.platform.AndroidUiDispatcher
import com.personal.readpdf.reader.Links
import com.personal.readpdf.reader.ViewerState
import com.personal.readpdf.text.TextItem
import com.personal.readpdf.text.TextMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Moves the page or the text along with the voice, until the user goes somewhere else. */
class Follower(private val aloud: Aloud, private val viewer: ViewerState, private val text: TextMode, private val scope: CoroutineScope) {
    /** The user has gone to another place, so the voice goes on alone. */
    var isAway by mutableStateOf(false)
        private set
    private var moving: Job? = null
    private var checking: Job? = null

    init {
        scope.launch {
            snapshotFlow {
                voice() to listOf(viewer.scroll, viewer.zoom, viewer.layout, text.list.firstVisibleItemIndex, text.list.firstVisibleItemScrollOffset)
            }.collect { (voice) ->
                val hasMoved = voice != before
                before = voice
                if (aloud.piece == null) isAway = false else if (hasMoved && !isAway) follow() else check()
            }
        }
    }

    /** What decides where the voice is. */
    private fun voice() = listOf(aloud.piece, aloud.place, text.isOn)
    private var before: List<Any?> = emptyList()

    /** Scrolling away and scrolling back are both noticed here. */
    private fun check() {
        checking?.cancel()
        checking = scope.launch {
            if (text.isOn) delay(200) // it may still be settling
            while (moving?.isActive == true) moving?.join() // the next sentence may have begun meanwhile
            if (voice() == before) isShown()?.let { isAway = !it } // else it has to be followed first
        }
    }

    fun comeBack() {
        isAway = false
        follow()
    }

    private fun row(piece: Piece): Pair<TextItem, IntRange>? = text.items.firstNotNullOfOrNull { item -> item.rangeOf(piece)?.let { item to it } }

    /** Null as long as nobody knows. */
    private fun isShown(): Boolean? {
        val piece = aloud.piece ?: return null
        if (text.isOn) return row(piece)?.let { (item, words) -> text.isOnScreen(item, words) } ?: false
        val (page, lines) = aloud.place ?: return null
        return lines.box().let { viewer.isOnScreen(page, it[0], it[1], it[2], it[3]) }
    }

    private fun follow() {
        val last = moving
        last?.cancel()
        moving = scope.launch {
            last?.join() // it may still move something
            try {
                if (text.isOn) followText() else followPage()
            } finally {
                check() // the user may have scrolled meanwhile
            }
        }
    }

    private suspend fun followPage() {
        val (page, lines) = aloud.place ?: return // comes in a moment
        val (left, top, right, bottom) = lines.box()
        val from = viewer.scroll
        var to = viewer.revealed(page, left, top, right, bottom)
        // A line that is wider than the screen is moved by the user
        if ((right - left) * viewer.pixelsPerPoint(page) > viewer.layout.viewWidth) to = to.copy(x = from.x)
        if (to == from) return
        var here = from
        withFrames {
            animate(0f, 1f, animationSpec = tween(MOVE_MS)) { part, _ ->
                if (viewer.scroll != here) throw CancellationException() // the user is quicker
                viewer.moveTo(lerp(from, to, part))
                here = viewer.scroll
            }
        }
        if (viewer.scroll == here) viewer.moveTo(to)
    }

    private suspend fun followText() {
        val piece = aloud.piece ?: return
        val found = row(piece)
        if (found != null) {
            val by = text.distanceTo(found.first, found.second)
            if (by == 0f || by != null && withFrames { text.scrollBy(by, MOVE_MS) }) return
        }
        val y = piece.area.top + piece.area.height * piece.share
        text.show(viewer.position().copy(page = piece.page, offset = (y - Links.SPACE_ABOVE) / viewer.sizes[piece.page].height), left = piece.area.left) { it.rangeOf(piece) }
    }

    /** False if the screen is off or shows another app; then there are no frames. */
    private suspend fun withFrames(move: suspend () -> Unit): Boolean = withTimeoutOrNull(MOVE_MS + 1000L) { withContext(AndroidUiDispatcher.Main) { move() } } != null

    private companion object {
        const val MOVE_MS = 300
    }
}

private fun FloatArray.box() = floatArrayOf(
    indices.filter { it % 2 == 0 }.minOf { this[it] }, indices.filter { it % 2 == 1 }.minOf { this[it] },
    indices.filter { it % 2 == 0 }.maxOf { this[it] }, indices.filter { it % 2 == 1 }.maxOf { this[it] },
)
