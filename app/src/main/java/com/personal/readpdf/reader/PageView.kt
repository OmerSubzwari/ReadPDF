package com.personal.readpdf.reader

import android.graphics.Bitmap
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.drag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.personal.readpdf.library.PageColours
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The scrolling, zooming pages. [overlay] draws on top of them. [onEdgeDrag] gets how far a finger moves up along
 * the left edge, as a share of the height; without it, the edge scrolls like everything else. With [drawing] one
 * finger draws, and two still scroll and zoom.
 */
@Composable
fun PageView(
    viewer: ViewerState,
    pictures: PagePictures,
    colours: PageColours,
    modifier: Modifier = Modifier,
    overlay: DrawScope.() -> Unit = {},
    onTap: (Offset) -> Unit,
    onDoubleTap: (Offset) -> Unit,
    onLongPress: (Offset) -> Unit,
    onEdgeDrag: ((Float) -> Unit)? = null,
    drawing: Drawing? = null,
) {
    val scope = rememberCoroutineScope()
    val filter = remember(colours) { colourMatrix(colours)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } }
    val tap by rememberUpdatedState(onTap)
    val doubleTap by rememberUpdatedState(onDoubleTap)
    val longPress by rememberUpdatedState(onLongPress)
    val edgeDrag by rememberUpdatedState(onEdgeDrag)
    val draw by rememberUpdatedState(drawing)
    LaunchedEffect(pictures) { pictures.drawPages() }
    LaunchedEffect(pictures) { pictures.drawSharpParts() }
    Canvas(
        modifier
            .clipToBounds()
            .onSizeChanged { viewer.resize(it.width, it.height) }
            .pointerInput(viewer) {
                val decay = splineBasedDecay<Offset>(this)
                var fling: Job? = null
                awaitEachGesture {
                    var first = awaitFirstDown(requireUnconsumed = false)
                    val stoppedFling = fling?.isActive == true
                    fling?.cancel()
                    draw?.takeIf { it.accepts(first.type) }?.let {
                        if (drawWithFinger(it, first)) moveWithFingers(viewer, first, VelocityTracker()) else if (currentEvent.changes.none { c -> c.isConsumed }) tap(first.position)
                        return@awaitEachGesture
                    }
                    val velocity = VelocityTracker()
                    var move = firstMove(first, velocity)
                    when (move.kind) {
                        FirstMove.HELD -> {
                            longPress(first.position)
                            waitUntilReleased()
                            return@awaitEachGesture
                        }
                        FirstMove.RELEASED -> {
                            if (stoppedFling) return@awaitEachGesture // that touch only stopped the pages
                            val second = withTimeoutOrNull(viewConfiguration.doubleTapTimeoutMillis) { awaitFirstDown(requireUnconsumed = false) }
                            if (second == null) {
                                tap(first.position)
                                return@awaitEachGesture
                            }
                            move = firstMove(second, velocity)
                            if (move.kind != FirstMove.MOVED) {
                                doubleTap(second.position)
                                waitUntilReleased()
                                return@awaitEachGesture
                            }
                            first = second
                        }
                        FirstMove.MOVED -> Unit
                    }
                    val edge = edgeDrag
                    if (edge != null && first.position.x <= EDGE.toPx() && abs(move.by.y) > 2 * abs(move.by.x)) {
                        edge(-move.by.y / size.height)
                        drag(first.id) { change ->
                            edge(-change.positionChange().y / size.height)
                            change.consume()
                        }
                        return@awaitEachGesture
                    }
                    viewer.drag(move.by)
                    val speed = moveWithFingers(viewer, first, velocity) ?: return@awaitEachGesture
                    fling = scope.launch {
                        var last = Offset.Zero
                        AnimationState(OffsetConverter, Offset.Zero, speed).animateDecay(decay) {
                            val before = viewer.scroll
                            viewer.drag(value - last)
                            if (viewer.scroll == before && value != last) cancelAnimation() // reached the edge
                            last = value
                        }
                    }
                }
            },
    ) {
        drawPages(viewer, pictures, filter)
        overlay()
    }
}

private val EDGE = 24.dp

private enum class FirstMove { MOVED, RELEASED, HELD }

/** [by] is the distance beyond the touch slop. */
private class Move(val kind: FirstMove, val by: Offset = Offset.Zero)

/**
 * What a touch turns into. The first step of a swipe can already be a long one, because after a slow moment
 * Android delivers many finger positions at once, so its distance has to count.
 */
private suspend fun AwaitPointerEventScope.firstMove(first: PointerInputChange, velocity: VelocityTracker): Move =
    withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
        velocity.addPointerInputChange(first)
        while (true) {
            val event = awaitPointerEvent()
            if (event.changes.none { it.pressed }) return@withTimeoutOrNull Move(FirstMove.RELEASED)
            val finger = event.changes.find { it.id == first.id }
            finger?.let { velocity.addPointerInputChange(it) }
            if (event.changes.count { it.pressed } > 1) return@withTimeoutOrNull Move(FirstMove.MOVED)
            val moved = if (finger == null) Offset.Zero else finger.position - first.position
            val distance = moved.getDistance()
            if (distance > viewConfiguration.touchSlop) {
                return@withTimeoutOrNull Move(FirstMove.MOVED, moved * (1 - viewConfiguration.touchSlop / distance))
            }
        }
        @Suppress("UNREACHABLE_CODE") Move(FirstMove.MOVED)
    } ?: Move(FirstMove.HELD)

private suspend fun AwaitPointerEventScope.waitUntilReleased() {
    do {
        val event = awaitPointerEvent()
        event.changes.forEach { it.consume() }
    } while (event.changes.any { it.pressed })
}

/** One finger or a stylus draws. True if a second one came, false if the finger was lifted; then it is a tap if nothing was drawn. */
private suspend fun AwaitPointerEventScope.drawWithFinger(drawing: Drawing, first: PointerInputChange): Boolean {
    var drawn = drawing.instant
    if (drawn) {
        drawing.start(first.position)
        first.consume()
    }
    while (true) {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) {
            if (drawn) drawing.cancel()
            return true
        }
        val finger = event.changes.find { it.id == first.id } ?: continue
        if (!drawn && (finger.position - first.position).getDistance() > viewConfiguration.touchSlop) {
            drawn = true
            drawing.start(first.position)
        }
        if (drawn) {
            finger.historical.forEach { drawing.move(it.position) }
            drawing.move(finger.position)
            finger.consume()
        }
        if (!finger.pressed) {
            if (drawn) drawing.end()
            return false
        }
    }
}

/** Scrolls and zooms until all fingers are up. Returns the speed to continue with, or null after a pinch. */
private suspend fun AwaitPointerEventScope.moveWithFingers(viewer: ViewerState, first: PointerInputChange, velocity: VelocityTracker): Offset? {
    var pinched = false
    do {
        val event = awaitPointerEvent()
        if (event.changes.count { it.pressed } > 1) pinched = true
        val zoom = event.calculateZoom()
        if (zoom != 1f) viewer.zoomBy(zoom, event.calculateCentroid(useCurrent = false))
        viewer.drag(event.calculatePan())
        event.changes.find { it.id == first.id }?.let { velocity.addPointerInputChange(it) }
        event.changes.forEach { if (it.positionChanged()) it.consume() }
    } while (event.changes.any { it.pressed })
    return if (pinched) null else velocity.calculateVelocity().let { Offset(it.x, it.y) }
}

private fun DrawScope.drawPages(viewer: ViewerState, pictures: PagePictures, filter: ColorFilter?) {
    val zoom = viewer.zoom
    for (page in viewer.visiblePages) {
        val corner = viewer.toScreen(page, 0f, 0f)
        val pageSize = Size(viewer.layout.viewWidth * zoom, viewer.layout.height(page) * zoom)
        val bitmap = pictures.get(page)
        if (bitmap == null) drawRect(Color.White, corner, pageSize, colorFilter = filter) else drawPicture(bitmap, corner, pageSize, filter)
    }
    for (part in pictures.sharp) {
        if (part.page !in viewer.visiblePages) continue
        val ratio = zoom / part.zoom
        val corner = viewer.toScreen(part.page, 0f, 0f) + Offset(part.left * ratio, part.top * ratio)
        drawPicture(part.bitmap, corner, Size(part.bitmap.width * ratio, part.bitmap.height * ratio), filter)
    }
}

private fun DrawScope.drawPicture(bitmap: Bitmap, corner: Offset, size: Size, filter: ColorFilter?) = drawImage(
    bitmap.asImageBitmap(),
    dstOffset = IntOffset(corner.x.roundToInt(), corner.y.roundToInt()),
    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
    colorFilter = filter,
)

private val OffsetConverter = TwoWayConverter<Offset, AnimationVector2D>({ AnimationVector2D(it.x, it.y) }, { Offset(it.v1, it.v2) })
