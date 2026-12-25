package com.personal.readpdf.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.personal.readpdf.R

/** Shown until there is a PDF or a folder. */
@Composable
internal fun FirstLaunch(model: HomeViewModel, onPick: () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
    val hasRoom = maxHeight >= 600.dp
    Column(Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(bottom = 24.dp), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (hasRoom) Box(Modifier.padding(top = 28.dp).height(300.dp).width(340.dp)) {
                Paper(150, 20, 44, -7f) { article() }
                Paper(150, 176, 40, 6f) { slides() }
                Paper(176, 82, 14, 0f) { book() }
            }
            Column(Modifier.padding(horizontal = 32.dp, vertical = 28.dp).fillMaxWidth()) {
                Text(stringResource(R.string.first_title), style = MaterialTheme.typography.headlineMedium)
                Text(
                    stringResource(R.string.first_text),
                    Modifier.padding(top = 10.dp),
                    MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        Column(Modifier.padding(horizontal = 32.dp), Arrangement.spacedBy(12.dp)) {
            val size = Modifier.fillMaxWidth().heightIn(min = 52.dp)
            Button(onPick, size) { Text(stringResource(R.string.open_pdf)) }
            FolderPicker(model) { pick -> FilledTonalButton(pick, size) { Text(stringResource(R.string.folder_add)) } }
        }
    }
}

private val INK = Color(0xFF22242B)
private val LINE = Color(0xFF8B8D96)
private val BLUE = Color(0xFF475D92)

/** A drawn page, [width] wide. What is on it is drawn as if the page were 140 by 182. */
@Composable
private fun Paper(width: Int, x: Int, y: Int, turned: Float, content: DrawScope.() -> Unit) =
    Canvas(Modifier.offset(x.dp, y.dp).width(width.dp).aspectRatio(140f / 182).rotate(turned).shadow(6.dp)) {
        drawRect(Color.White)
        scale(size.width / 140, size.width / 140, Offset.Zero) { content() }
    }

private fun DrawScope.lines(x: Float, y: Float, width: Float, count: Int, step: Float = 6f) = repeat(count) { line ->
    val share = if (line % 6 == 5) 0.55f else 0.93f + (line * 7 % 5) * 0.017f // paragraphs with uneven ends
    drawRect(LINE, Offset(x, y + line * step), Size(share * width, 2f))
}

private fun DrawScope.book() {
    drawRect(INK, Offset(16f, 18f), Size(52f, 6f))
    lines(16f, 36f, 108f, 6)
    val path = Path().apply {
        for ((from, to) in listOf(70f to 91f to (38f to 107f), 70f to 91f to (102f to 107f), 38f to 118f to (24f to 133f), 38f to 118f to (51f to 133f), 102f to 118f to (89f to 133f), 102f to 118f to (116f to 133f))) {
            moveTo(from.first, from.second)
            lineTo(to.first, to.second)
        }
    }
    drawPath(path, BLUE, style = Stroke(1.2f))
    for ((x, y, width) in listOf(Triple(58f, 80f, 24f), Triple(26f, 107f, 24f), Triple(90f, 107f, 24f), Triple(14f, 133f, 20f), Triple(41f, 133f, 20f), Triple(79f, 133f, 20f), Triple(106f, 133f, 20f))) {
        drawRect(Color.White, Offset(x, y), Size(width, 11f))
        drawRect(BLUE, Offset(x, y), Size(width, 11f), style = Stroke(1.2f))
    }
    lines(16f, 154f, 108f, 4)
}

private fun DrawScope.slides() {
    drawRect(Color(0xFF1F5C57), size = Size(140f, 80f))
    drawRect(Color.White, Offset(12f, 30f), Size(66f, 8f))
    drawRect(Color(0xFFC9E6E2), Offset(12f, 46f), Size(38f, 4f))
    drawRect(INK, Offset(12f, 102f), Size(58f, 6f))
    for (row in 0 until 3) {
        drawCircle(INK, 1.5f, Offset(15f, 124f + row * 12))
        drawRect(LINE, Offset(21f, 123f + row * 12), Size(78f - row * 9, 2f))
    }
}

private fun DrawScope.article() {
    drawRect(INK, Offset(28f, 16f), Size(84f, 5f))
    drawRect(LINE, Offset(48f, 29f), Size(44f, 2f))
    lines(28f, 40f, 84f, 5, 5f)
    lines(12f, 76f, 54f, 19, 5f)
    lines(74f, 76f, 54f, 7, 5f)
    val axes = Path().apply { moveTo(76f, 116f); lineTo(76f, 142f); lineTo(126f, 142f) }
    drawPath(axes, INK, style = Stroke(1f))
    val curve = Path().apply { moveTo(78f, 138f); lineTo(90f, 132f); lineTo(102f, 128f); lineTo(114f, 120f); lineTo(124f, 118f) }
    drawPath(curve, Color(0xFFB3403A), style = Stroke(1.5f))
    lines(74f, 150f, 54f, 5, 5f)
}
