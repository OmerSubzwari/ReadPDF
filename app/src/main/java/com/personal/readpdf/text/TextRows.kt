package com.personal.readpdf.text

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.personal.readpdf.R
import com.personal.readpdf.export.Align
import com.personal.readpdf.export.PictureBlock
import com.personal.readpdf.export.TableBlock
import com.personal.readpdf.library.PageColours
import com.personal.readpdf.reader.colourMatrix

private const val TABLE_TEXT = 0.92f

private fun Color.changed(colours: PageColours): Color = colourMatrix(colours)?.let { matrix ->
    fun row(at: Int) = (matrix[at] * red + matrix[at + 1] * green + matrix[at + 2] * blue + matrix[at + 4] / 255).coerceIn(0f, 1f)
    Color(row(0), row(5), row(10))
} ?: this

/** Can be moved sideways if it is wider than the screen. */
@Composable
internal fun Table(item: TextItem, table: TableBlock, look: TextLook, marked: Marked) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val em = with(LocalDensity.current) { (look.size * TABLE_TEXT).sp.toDp() }
    val widths = remember(table, look, maxWidth) { columnWidths(table, em.value, look.bodySize, maxWidth.value) }
    // Where the words of each cell begin in the words of the whole table
    val starts = remember(table) { table.cells.runningFold(0) { at, paragraph -> at + paragraph.text.length + 1 } }
    CompositionLocalProvider(LocalLayoutDirection provides if (table.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            var paragraph = 0
            for (row in table.rows) {
                Row(Modifier.width(widths.sum().dp).height(IntrinsicSize.Min)) {
                    var column = 0
                    for (cell in row) {
                        val width = (column until minOf(column + cell.columns, widths.size)).sumOf { widths[it].toDouble() }.dp
                        column += cell.columns
                        val colour = cell.colour?.let { Color(0xFF000000.toInt() or it).changed(look.colours) } ?: Color.Transparent
                        Column(Modifier.width(width).fillMaxHeight().background(colour).padding(end = em * 0.7f, start = if (cell.colour != null) em * 0.4f else 0.dp).padding(vertical = em * if (table.hasLines) 0.45f else 0.25f), if (cell.isInTheMiddle) Arrangement.Center else Arrangement.Top) {
                            for (words in cell.paragraphs) {
                                val from = starts[paragraph++]
                                val here = marked.all.filter { it.first in from until from + words.text.length }.map { it.first - from..it.last - from }
                                val now = marked.current?.let { it.first - from..it.last - from }
                                Text(
                                    remember(words, look, here, now) { words.words(look, Marked(here, now), isPlain = true) },
                                    Modifier.fillMaxWidth(),
                                    style = look.style(TABLE_TEXT).copy(
                                        lineHeight = (look.size * TABLE_TEXT * 1.35f).sp,
                                        textAlign = when (words.align) { Align.CENTRE -> TextAlign.Center; Align.END -> TextAlign.End; else -> TextAlign.Start },
                                        textDirection = if (words.rightToLeft) TextDirection.Rtl else TextDirection.Ltr,
                                    ),
                                )
                            }
                        }
                    }
                }
                if (table.hasLines) HorizontalDivider(Modifier.width(widths.sum().dp), color = look.paper.rule)
            }
        }
    }
}

/** As in the PDF for text of this size, but wider for long words, and narrower if the screen is and the longest words still fit. All in dp, [em] is the size of the text. */
internal fun columnWidths(table: TableBlock, em: Float, bodySize: Float, room: Float): List<Float> {
    val asDrawn = table.widths.map { it * em / bodySize * 1.1f + em * 0.7f }
    val longest = FloatArray(asDrawn.size)
    for (row in table.rows) {
        var column = 0
        for (cell in row) {
            if (cell.columns == 1 && column < longest.size) {
                val letters = cell.paragraphs.maxOfOrNull { text -> text.text.split(' ', '\t').maxOf { it.length } } ?: 0
                longest[column] = maxOf(longest[column], minOf(letters * 0.6f + 1.2f, 12f) * em)
            }
            column += cell.columns
        }
    }
    val best = asDrawn.mapIndexed { at, width -> maxOf(width, longest[at]) }
    if (best.sum() <= room) return best
    val least = asDrawn.mapIndexed { at, width -> minOf(width, longest[at]) }
    val share = ((room - least.sum()) / (best.sum() - least.sum())).coerceAtLeast(0f)
    return least.zip(best) { from, to -> from + (to - from) * share }
}

@Composable
internal fun PictureRow(item: TextItem, block: PictureBlock, text: TextMode, look: TextLook, onClick: () -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val density = LocalDensity.current
    val highest = with(density) { LocalWindowInfo.current.containerSize.height.toDp() } * 0.8f
    // What fills a column of the page fills the screen
    val share = (block.area.width / (text.pageWidth(item.page) * 0.42f)).coerceAtMost(1f)
    val shape = block.area.height / block.area.width.coerceAtLeast(1f)
    val width = minOf(maxWidth * share, highest / shape)
    val pixels = with(density) { width.roundToPx() }
    val picture by produceState<Bitmap?>(null, item.key, pixels) { value = text.picture(item.page, block, pixels) }
    val matrix = remember(look.colours) { colourMatrix(look.colours)?.let { ColorFilter.colorMatrix(ColorMatrix(it)) } }
    Box(
        Modifier.align(if (block.align == Align.CENTRE || share > 0.6f) Alignment.TopCenter else Alignment.TopStart).size(width, width * shape).clip(RoundedCornerShape(6.dp))
            .clickable(onClickLabel = stringResource(R.string.picture_enlarge), onClick = onClick),
    ) {
        picture?.let { Image(it.asImageBitmap(), stringResource(R.string.picture_enlarge), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds, colorFilter = matrix.takeIf { block.picture?.isPhoto != true }) }
    }
}

/** A picture on the whole screen. Two fingers zoom in. */
@Composable
fun LargePicture(text: TextMode, item: TextItem, onClose: () -> Unit) = Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
    val block = item.block as PictureBlock
    val pixels = LocalWindowInfo.current.containerSize.width * 2
    val picture by produceState<Bitmap?>(null, item.key) { value = text.picture(item.page, block, pixels) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var moved by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTransformGestures { centre, pan, by, _ ->
                val now = (zoom * by).coerceIn(1f, 8f)
                val focus = centre - Offset(size.width / 2f, size.height / 2f)
                val target = (moved - focus) * (now / zoom) + focus + pan
                val (maxX, maxY) = size.width * (now - 1) / 2 to size.height * (now - 1) / 2
                moved = Offset(target.x.coerceIn(-maxX, maxX), target.y.coerceIn(-maxY, maxY))
                zoom = now
            }
        },
    ) {
        picture?.let {
            Image(it.asImageBitmap(), stringResource(R.string.picture), Modifier.fillMaxSize().graphicsLayer { scaleX = zoom; scaleY = zoom; translationX = moved.x; translationY = moved.y })
        }
        IconButton(onClose, Modifier.safeDrawingPadding().padding(4.dp).background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(24.dp))) { Icon(Icons.Filled.Close, stringResource(R.string.close), tint = Color.White) }
    }
}
