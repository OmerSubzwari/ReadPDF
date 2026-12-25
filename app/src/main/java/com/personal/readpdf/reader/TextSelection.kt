package com.personal.readpdf.reader

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.Priority
import com.personal.readpdf.engine.TextPart
import com.personal.readpdf.engine.orNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val SELECT_CHARS = 0
const val SELECT_WORDS = 1

/** One end of the selection. [corner] is where its handle goes and [letter] the middle of the last letter. */
class Grip(val corner: PagePoint, val letter: PagePoint, val isFirst: Boolean)

/** [a] and [b] stay the same ends while a handle moves, even after one was dragged past the other. */
class Selection(val page: Int, val quads: FloatArray, val text: String, val a: Grip, val b: Grip)

/** Selecting text on one page. */
class TextSelection(private val pdf: OpenPdf, private val queue: DrawQueue, private val viewer: ViewerState, scope: CoroutineScope) {
    enum class Result { SELECTED, NOTHING_HERE, NO_TEXT }
    private class Move(val page: Int, val a: PagePoint, val b: PagePoint)

    private val mutableState = MutableStateFlow<Selection?>(null)
    val state: StateFlow<Selection?> = mutableState
    private val move = MutableStateFlow<Move?>(null) // only the newest one is kept, so the handle never lags behind

    init {
        scope.launch {
            move.filterNotNull().collect { to ->
                val part = select(to.page, to.a, to.b, SELECT_CHARS)
                if (part != null && mutableState.value?.page == to.page) mutableState.value = part.toSelection(to.page)
            }
        }
    }

    /** Selects the word at that place on the screen, or at most [reach] pixels beside it. */
    suspend fun selectWord(touch: Offset, reach: Float): Result {
        clear()
        val point = viewer.toPage(touch) ?: return Result.NOTHING_HERE
        val part = select(point.page, point, point, SELECT_WORDS)
        if (part == null || part.text.isBlank()) {
            val hasText = orNull("Page ${point.page} can't be read") { queue.run(Priority.TEXT) { pdf.call { it.hasText(point.page) } } }
            return if (hasText == false) Result.NO_TEXT else Result.NOTHING_HERE
        }
        val x = part.quads.filterIndexed { index, _ -> index % 2 == 0 }
        val y = part.quads.filterIndexed { index, _ -> index % 2 == 1 }
        val start = viewer.toScreen(point.page, x.min(), y.min())
        val end = viewer.toScreen(point.page, x.max(), y.max())
        val nearest = Offset(touch.x.coerceIn(start.x, end.x), touch.y.coerceIn(start.y, end.y))
        if ((touch - nearest).getDistance() > reach) return Result.NOTHING_HERE
        mutableState.value = part.toSelection(point.page)
        return Result.SELECTED
    }

    /** Moves one end to the letter nearest to that place on the screen. The other end stays on its letter. */
    fun moveEnd(isA: Boolean, to: Offset) {
        val now = state.value ?: return
        val point = viewer.toPoints(now.page, to)
        move.value = Move(now.page, if (isA) point else now.a.letter, if (isA) now.b.letter else point)
    }

    fun clear() {
        move.value = null
        mutableState.value = null
    }

    /** False if the PDF's author doesn't allow copying. */
    suspend fun mayCopy(): Boolean = orNull("Can't ask about copying") { pdf.call { it.canCopy() } } ?: false

    suspend fun select(page: Int, a: PagePoint, b: PagePoint, mode: Int): TextPart? = orNull("Page $page can't be selected") {
        queue.run(Priority.TEXT) { pdf.call { it.select(page, a.x, a.y, b.x, b.y, mode) } }
    }

    private fun TextPart.toSelection(page: Int): Selection {
        fun grip(at: FloatArray, isFirst: Boolean) = Grip(PagePoint(page, at[0], at[1]), PagePoint(page, at[2], at[3]), isFirst)
        return Selection(page, quads, text, grip(a, aIsFirst), grip(b, !aIsFirst))
    }
}

fun copyToClipboard(context: Context, text: String) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, text))

/** The two handles and the bar with what can be done. The coloured boxes are drawn with the pages. */
@Composable
fun SelectionControls(viewer: ViewerState, texts: TextSelection, selection: Selection, bar: @Composable () -> Unit) {
    BesideSelection(viewer, selection, bar)
    Handle(viewer, selection.a) { texts.moveEnd(isA = true, it) }
    Handle(viewer, selection.b) { texts.moveEnd(isA = false, it) }
}

private val HandleSize = 40.dp // big enough for a finger; the drop itself is smaller

@Composable
private fun Handle(viewer: ViewerState, grip: Grip, onMove: (Offset) -> Unit) {
    val now by rememberUpdatedState(grip)
    val move by rememberUpdatedState(onMove)
    val colour = MaterialTheme.colorScheme.primary
    val name = stringResource(if (grip.isFirst) R.string.selection_start else R.string.selection_end)
    var place by remember { mutableStateOf<LayoutCoordinates?>(null) }
    Canvas(
        Modifier
            .offset {
                val corner = viewer.toScreen(now.corner.page, now.corner.x, now.corner.y)
                IntOffset((if (now.isFirst) corner.x - HandleSize.toPx() else corner.x).roundToInt(), corner.y.roundToInt())
            }
            .size(HandleSize)
            .onGloballyPositioned { place = it }
            .semantics { contentDescription = name }
            .pointerInput(Unit) {
                // The handle jumps from letter to letter under the finger, so distances are measured on the screen
                fun onScreen(at: Offset) = place?.takeIf { it.isAttached }?.localToRoot(at) ?: at
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val start = onScreen(down.position)
                    val letter = now.letter.let { viewer.toScreen(it.page, it.x, it.y) }
                    drag(down.id) { change ->
                        change.consume()
                        move(letter + onScreen(change.position) - start)
                    }
                }
            },
    ) {
        val radius = 10.dp.toPx()
        val x = if (now.isFirst) size.width - radius else radius
        drawCircle(colour, radius, Offset(x, radius))
        drawRect(colour, Offset(if (now.isFirst) x else 0f, 0f), Size(radius, radius)) // the corner that points at the text
    }
}

/** Above the selection, or below it if there is no room. */
@Composable
private fun BesideSelection(viewer: ViewerState, selection: Selection, content: @Composable () -> Unit) {
    val space = with(LocalDensity.current) { 8.dp.roundToPx() }
    Box(Modifier.layout { measurable, constraints ->
        val button = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val corners = selection.quads.indices.step(2).map { viewer.toScreen(selection.page, selection.quads[it], selection.quads[it + 1]) }
        val top = corners.minOf { it.y }.roundToInt() - button.height - space
        val below = corners.maxOf { it.y }.roundToInt() + HandleSize.roundToPx()
        val lowest = constraints.maxHeight - button.height - HandleSize.roundToPx()
        val y = if (top >= HandleSize.roundToPx()) top else below
        val x = (corners.minOf { it.x } + corners.maxOf { it.x }) / 2 - button.width / 2
        layout(constraints.maxWidth, constraints.maxHeight) {
            button.place(min(max(x.roundToInt(), space), constraints.maxWidth - button.width - space), min(y, lowest))
        }
    }) { content() }
}

val SelectionColour = Color(0x552196F3)
