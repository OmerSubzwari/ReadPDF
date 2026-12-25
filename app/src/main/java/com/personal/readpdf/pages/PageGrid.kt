package com.personal.readpdf.pages

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.personal.readpdf.R
import kotlin.math.min
import kotlin.math.roundToInt

private const val HINT = "hint"
private const val FRAME = 0.77f // width to height
private val EDGE = 56.dp // dragging this close to the top or bottom scrolls

/** All pages. A tap picks one, holding and dragging moves it, or all picked ones. */
@Composable
internal fun PageGrid(editor: PageEditor, state: LazyGridState, hint: String, modifier: Modifier) {
    var finger by remember { mutableStateOf<Offset?>(null) } // while pages are dragged
    val haptics = LocalHapticFeedback.current
    val held = editor.held

    fun pageAt(place: Offset): Long? = state.layoutInfo.run {
        visibleItemsInfo.find { item ->
            val top = item.offset.y - viewportStartOffset
            place.x >= item.offset.x && place.x < item.offset.x + item.size.width && place.y >= top && place.y < top + item.size.height
        }?.key as? Long
    }

    fun follow(place: Offset) {
        val over = pageAt(place) ?: return
        if (over in editor.held) return
        state.requestScrollToItem(state.firstVisibleItemIndex, state.firstVisibleItemScrollOffset) // or the grid would go along with a page that moves away from its top
        editor.dragOver(over)
    }

    Box(modifier) {
        LazyVerticalGrid(
            GridCells.Adaptive(100.dp),
            Modifier.fillMaxSize().testTag("page grid").pointerInput(editor) {
                detectDragGesturesAfterLongPress(
                    onDragStart = { place ->
                        pageAt(place)?.let {
                            editor.lift(it)
                            finger = place
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                        }
                    },
                    onDragEnd = { finger = null; editor.drop() },
                    onDragCancel = { finger = null; editor.putBack() },
                ) { change, by ->
                    change.consume()
                    finger = finger?.plus(by)?.also(::follow)
                }
            },
            state,
            PaddingValues(top = 14.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            userScrollEnabled = finger == null, // or a quick first move would scroll the grid instead of moving the page
        ) {
            item(HINT, { GridItemSpan(maxLineSpan) }) { Text(hint, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            itemsIndexed(editor.pages, key = { _, page -> page.id }) { index, page ->
                PageCell(editor, page, index, isHeld = page.id in held, if (page.id in held) Modifier else Modifier.animateItem())
            }
        }
        finger?.let { place ->
            val pages = editor.pages.filter { it.id in held }
            if (pages.isNotEmpty()) Ghost(editor, pages, place)
        }
    }

    val edge = with(LocalDensity.current) { EDGE.toPx() }
    LaunchedEffect(finger != null) {
        while (finger != null) {
            withFrameNanos { }
            val place = finger ?: break
            val height = state.layoutInfo.viewportSize.height
            val by = when {
                place.y < edge -> place.y - edge
                place.y > height - edge -> place.y - (height - edge)
                else -> continue
            } / 4
            if (state.scrollBy(by) != 0f) follow(place)
        }
    }
}

@Composable
private fun PageCell(editor: PageEditor, page: PlacedPage, index: Int, isHeld: Boolean, modifier: Modifier) {
    val isPicked = page.id in editor.picked
    val name = stringResource(R.string.pages_page, index + 1)
    val turned = if (page.turn != 0) stringResource(R.string.pages_turned, page.turn) else ""
    val earlier = stringResource(R.string.pages_earlier)
    val later = stringResource(R.string.pages_later)
    Column(
        modifier.clip(RoundedCornerShape(4.dp)).clickable { editor.pick(page.id) }.clearAndSetSemantics {
            contentDescription = name
            selected = isPicked
            stateDescription = turned
            onClick { editor.pick(page.id); true }
            customActions = listOf(
                CustomAccessibilityAction(earlier) { editor.step(page.id, forward = false); true },
                CustomAccessibilityAction(later) { editor.step(page.id, forward = true); true },
            )
        },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(FRAME)) {
            if (isHeld) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(4.dp)))
            else {
                Paper(editor, page, isPicked)
                if (isPicked) Icon(
                    Icons.Filled.Check,
                    null,
                    Modifier.align(Alignment.TopEnd).padding(6.dp).size(24.dp).background(MaterialTheme.colorScheme.primary, CircleShape).padding(4.dp),
                    MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        Text(
            "${index + 1}",
            Modifier.padding(top = 6.dp),
            if (isPicked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (isPicked) FontWeight.Medium else null,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** The page as it will be: turned, and as large as fits. */
@Composable
private fun Paper(editor: PageEditor, page: PlacedPage, isPicked: Boolean) {
    val picture by produceState(editor.pictureNow(page), page.id) { value = editor.picture(page) }
    val line = if (isPicked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxSize()) {
        val stroke = (if (isPicked) 3.dp else 1.dp).toPx()
        val room = Size(size.width - stroke, size.height - stroke)
        val drawn = picture
        val lies = page.turn % 180 != 0
        val (width, height) = if (drawn == null) room.width to room.height else {
            val scale = if (lies) min(room.width / drawn.height, room.height / drawn.width) else min(room.width / drawn.width, room.height / drawn.height)
            drawn.width * scale to drawn.height * scale
        }
        rotate(page.turn.toFloat()) {
            val corner = Offset(center.x - width / 2, center.y - height / 2)
            if (drawn == null) drawRect(Color.White, corner, Size(width, height))
            else drawImage(drawn.asImageBitmap(), dstOffset = corner.round(), dstSize = IntSize(width.roundToInt(), height.roundToInt()))
            drawRoundRect(line, corner, Size(width, height), CornerRadius(4.dp.toPx()), Stroke(stroke))
        }
    }
}

/** What hangs at the finger. */
@Composable
private fun Ghost(editor: PageEditor, pages: List<PlacedPage>, place: Offset) {
    val width = 109.dp
    val height = width / FRAME
    Box(
        Modifier.offset {
            IntOffset((place.x - width.toPx() / 2).roundToInt(), (place.y - height.toPx() * 0.6f).roundToInt())
        }.size(width, height),
    ) {
        if (pages.size > 1) Box(
            Modifier.fillMaxSize().offset(7.dp, 7.dp).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(4.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(4.dp)),
        )
        Box(Modifier.fillMaxSize().shadow(if (pages[0].turn % 180 == 0) 8.dp else 0.dp, RoundedCornerShape(4.dp))) { Paper(editor, pages[0], isPicked = true) }
        if (pages.size > 1) Text(
            "${pages.size}",
            Modifier.align(Alignment.TopEnd).offset(10.dp, (-10).dp).background(MaterialTheme.colorScheme.primary, CircleShape).sizeIn(minWidth = 28.dp).padding(horizontal = 8.dp, vertical = 4.dp),
            MaterialTheme.colorScheme.onPrimary,
            fontWeight = FontWeight.Medium,
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}
