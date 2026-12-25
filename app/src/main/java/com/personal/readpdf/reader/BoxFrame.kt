package com.personal.readpdf.reader

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R
import com.personal.readpdf.engine.Note
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val FrameColour = Color(0xFF1976D2) // in dark mode too, because pages are mostly white
private val GripSize = 40.dp
private val Air = 4.dp // between the frame and what is in it

/** Around a text box or signature: drag it to move it, or its corner to make it larger. [onEdit] is null for pictures. */
@Composable
fun BoxFrame(viewer: ViewerState, note: Note, onPlaced: suspend (dx: Float, dy: Float, wider: Float) -> Unit, onEdit: (() -> Unit)?, onDelete: () -> Unit) {
    var moved by remember(note) { mutableStateOf(Offset.Zero) }
    var wider by remember(note) { mutableFloatStateOf(0f) }
    val place by rememberUpdatedState(onPlaced)
    val pixelsPerPoint = viewer.pixelsPerPoint(note.page)
    val scope = rememberCoroutineScope()
    val now = note.placed(moved.x / pixelsPerPoint, moved.y / pixelsPerPoint, wider / pixelsPerPoint, viewer.sizes[note.page])
    val scale by rememberUpdatedState(pixelsPerPoint)
    fun placed() {
        scope.launch {
            place(moved.x / scale, moved.y / scale, wider / scale)
            moved = Offset.Zero
            wider = 0f
        }
    }
    val start = viewer.toScreen(now.page, now.left, now.top)
    val end = viewer.toScreen(now.page, now.right, now.bottom)
    val colour = FrameColour
    val name = stringResource(R.string.box_selected)
    val grip = stringResource(R.string.box_resize)
    val density = LocalDensity.current
    Box(
        Modifier.offset { IntOffset((start.x - Air.toPx()).roundToInt(), (start.y - Air.toPx()).roundToInt()) }
            .size(with(density) { (end.x - start.x).toDp() } + Air * 2, with(density) { (end.y - start.y).toDp() } + Air * 2)
            .background(colour.copy(alpha = if (moved == Offset.Zero && wider == 0f) 0f else 0.15f)).border(1.5.dp, colour)
            .testTag("frame").semantics { contentDescription = name }
            .pointerInput(note) { detectDragGestures(onDragEnd = { placed() }, onDragCancel = { moved = Offset.Zero }) { change, by -> change.consume(); moved += by } },
    )
    Box(
        Modifier.offset { IntOffset((end.x + Air.toPx() - GripSize.toPx() / 2).roundToInt(), (end.y + Air.toPx() - GripSize.toPx() / 2).roundToInt()) }.size(GripSize)
            .testTag("grip").semantics { contentDescription = grip }
            .pointerInput(note) { detectDragGestures(onDragEnd = { placed() }, onDragCancel = { wider = 0f }) { change, by -> change.consume(); wider += by.x } },
        Alignment.Center,
    ) { Box(Modifier.size(16.dp).background(colour, CircleShape).border(2.dp, Color.White, CircleShape)) }
    Box(Modifier.layout { measurable, constraints ->
        val bar = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
        val space = 8.dp.roundToPx()
        val above = start.y.roundToInt() - bar.height - space
        val y = if (above >= 80.dp.roundToPx()) above else min(end.y.roundToInt() + GripSize.roundToPx() / 2, constraints.maxHeight - bar.height - 160.dp.roundToPx())
        val x = ((start.x + end.x) / 2 - bar.width / 2).roundToInt()
        layout(constraints.maxWidth, constraints.maxHeight) { bar.place(min(max(x, space), constraints.maxWidth - bar.width - space), y) }
    }) {
        Surface(shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainerHigh, shadowElevation = 4.dp) {
            Row(Modifier.padding(horizontal = 4.dp)) {
                if (onEdit != null) TextButton(onEdit) { Text(stringResource(R.string.box_edit)) }
                TextButton(onDelete) { Text(stringResource(R.string.delete_note), color = MaterialTheme.colorScheme.error) }
            }
        }
    }
}
