package com.personal.readpdf.text

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.personal.readpdf.R
import com.personal.readpdf.aloud.Sentence
import com.personal.readpdf.aloud.VoiceColour
import com.personal.readpdf.aloud.rangeOf
import com.personal.readpdf.engine.BOLD
import com.personal.readpdf.engine.ITALIC
import com.personal.readpdf.engine.LOWERED
import com.personal.readpdf.engine.MONO
import com.personal.readpdf.engine.RAISED
import com.personal.readpdf.engine.STRIKEOUT
import com.personal.readpdf.engine.UNDERLINE
import com.personal.readpdf.export.Align
import com.personal.readpdf.export.Paragraph
import com.personal.readpdf.export.PictureBlock
import com.personal.readpdf.export.TableBlock
import com.personal.readpdf.library.LineSpace
import com.personal.readpdf.library.PageColours
import com.personal.readpdf.library.Settings
import com.personal.readpdf.reader.CurrentMarkColour
import com.personal.readpdf.reader.MarkColour
import com.personal.readpdf.reader.SearchState
import kotlin.math.abs
import kotlin.math.roundToInt

val TEXT_SIZES = 14..30

private val EDGE = 24.dp // for the brightness
private val WIDEST = 680.dp // longer lines are hard to read
private val UNDER_THE_BAR = 96.dp
private val OVER_THE_BAR = 120.dp
private val OVER_THE_PLAYER = 200.dp

@Immutable
class Paper(val paper: Color, val ink: Color, val faint: Color, val rule: Color)

val PageColours.textPaper: Paper
    get() = when (this) {
        PageColours.LIGHT -> Paper(Color(0xFFFDFCFF), Color(0xFF1A1B21), Color(0xFF5B5E69), Color(0xFFD3D4DD))
        PageColours.SEPIA -> Paper(Color(0xFFF6ECD2), Color(0xFF3A3020), Color(0xFF75664A), Color(0xFFD9CAA4))
        PageColours.DARK -> Paper(Color(0xFF0F1014), Color(0xFFD9DAE1), Color(0xFF9A9CA7), Color(0xFF3A3C45))
    }

/** How the text looks. [bodySize] is what most text of the PDF has, in points. */
@Immutable
data class TextLook(val size: Int, val isSerif: Boolean, val space: LineSpace, val colours: PageColours, val bodySize: Float) {
    val paper get() = colours.textPaper
    private val family get() = if (isSerif) FontFamily.Serif else FontFamily.SansSerif
    private val lineHeight get() = when (space) { LineSpace.CLOSE -> 1.35f; LineSpace.NORMAL -> 1.55f; LineSpace.WIDE -> 1.8f }

    /** Large text of the PDF is larger here too, but on a small screen not by as much. */
    fun share(size: Float): Float = (size / bodySize).let { if (it > 1.08f) (1 + (it - 1) * 0.7f).coerceAtMost(1.7f) else if (it < 0.93f) it.coerceAtLeast(0.84f) else 1f }

    fun style(share: Float, isHeading: Boolean = false) = TextStyle(
        color = paper.ink,
        fontSize = (size * share).sp,
        fontFamily = family,
        fontWeight = if (isHeading) FontWeight.SemiBold else null,
        lineHeight = (if (isHeading) minOf(lineHeight, 1.35f) else lineHeight).em,
    )
}

fun Settings.textLook(bodySize: Float) = TextLook(textSize, textSerif, textSpace, colours, bodySize)

/** The PDF as text, in place of the pages. */
@Composable
fun TextView(
    text: TextMode,
    look: TextLook,
    search: SearchState,
    description: String,
    onTap: () -> Unit,
    onSize: (Int) -> Unit,
    onEdgeDrag: ((Float) -> Unit)?,
    onCopyingForbidden: () -> Unit,
    onPicture: (TextItem) -> Unit,
    spoken: Sentence?,
    onReadFrom: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tap by rememberUpdatedState(onTap)
    val size by rememberUpdatedState(look.size)
    val changeSize by rememberUpdatedState(onSize)
    val edgeDrag by rememberUpdatedState(onEdgeDrag)
    val forbidden by rememberUpdatedState(onCopyingForbidden)
    val mayCopy = text.mayCopy
    Box(
        modifier
            .testTag("text")
            .semantics {
                contentDescription = description
                onClick { tap(); true } // for TalkBack
            }
            .background(look.paper.paper)
            .pointerInput(text) { detectEdgeAndPinch({ edgeDrag }, { size }, { changeSize(it) }) }
            .pointerInput(text, mayCopy) { detectTapGestures(onLongPress = if (mayCopy) null else { _ -> forbidden() }) { tap() } },
    ) {
        val rows = @Composable { Rows(text, look, search, spoken, onPicture) }
        val readFrom by rememberUpdatedState(onReadFrom)
        val words = stringResource(R.string.aloud_here)
        if (mayCopy) SelectionContainer(Modifier.appendTextContextMenuComponents { item(ReadFrom, words) { readFrom(); close() } }) { rows() } else rows()
    }
}

/** The key of an entry in the menu for selected text. */
private data object ReadFrom

@Composable
private fun Rows(text: TextMode, look: TextLook, search: SearchState, spoken: Sentence?, onPicture: (TextItem) -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), text.list, PaddingValues(top = UNDER_THE_BAR, bottom = if (spoken == null) OVER_THE_BAR else OVER_THE_PLAYER)) {
        // Read in here, like the empty rows. Outside they would come a moment later, and the list would lose its place
        val items = text.items
        if (text.hasMoreAbove) item("above") { Spacer(Modifier.height(OVER_THE_BAR)) }
        itemsIndexed(items, { _, item -> item.key }, { _, item -> item.block?.let { it::class } }) { index, item ->
            val marked = remember(item, search) { item.marked(search.query, search.matches, search.current) }
            val said = remember(item, spoken) { spoken?.pieces?.mapNotNull { item.rangeOf(it) }.orEmpty() }
            Box(Modifier.fillMaxWidth(), Alignment.TopCenter) {
                Row(item, items.getOrNull(index - 1), text, look, marked, said, onPicture)
            }
        }
        if (text.hasMoreBelow) item("below") { Spacer(Modifier.height(OVER_THE_BAR)) }
    }
}

@Composable
private fun Row(item: TextItem, above: TextItem?, text: TextMode, look: TextLook, marked: Marked, said: List<IntRange>, onPicture: (TextItem) -> Unit) {
    val density = LocalDensity.current
    val em = with(density) { look.size.sp.toDp() }
    val gap = em * gapAbove(item, above)
    val gapPx = with(density) { gap.toPx() }
    var starts by remember(item.key) { mutableStateOf<List<Pair<Int, Float>>>(emptyList()) }
    val flash by animateColorAsState(if (text.flash == item.key) MaterialTheme.colorScheme.primary.copy(alpha = 0.24f) else Color.Transparent, tween(600), label = "flash")
    Box(Modifier.widthIn(max = WIDEST).fillMaxWidth().padding(start = 26.dp, end = 32.dp).padding(top = gap)) {
        Box(Modifier.fillMaxWidth().background(flash, RoundedCornerShape(3.dp))) {
            when (val block = item.block) {
                is Paragraph -> {
                    var layout by remember(item.key) { mutableStateOf<TextLayoutResult?>(null) }
                    val skipped = if (block.bullet > 0) 0 else block.mark().second
                    // Behind the words, not in them: with new words, Compose forgets what was selected
                    val voice = Modifier.drawBehind { layout?.let { now -> for (range in said) drawMark(now, range.first - skipped, range.last + 1 - skipped) } }
                    Words(block, look, marked, em, voice, onPress = { at -> layout?.let { text.pressed = item.key to it.getOffsetForPosition(at) + skipped } }) { layout = it }
                    layout?.let { now ->
                        LaunchedEffect(now, text.jump, gapPx) {
                            text.settle(item.key, TextMode.Shown(now, gapPx, skipped))
                            starts = item.starts.map { it.page to now.getLineTop(now.getLineForOffset((it.at - skipped).coerceIn(0, now.layoutInput.text.length))) }
                        }
                    }
                    DisposableEffect(item.key) { onDispose { text.forget(item.key) } }
                }
                is TableBlock -> Table(item, block, look, marked)
                is PictureBlock -> PictureRow(item, block, text, look) { onPicture(item) }
                null -> Text(stringResource(R.string.page_failed, item.page + 1), style = look.style(1f).copy(color = look.paper.faint))
            }
        }
        DisableSelection {
            for ((page, y) in if (item.block is Paragraph) starts else item.starts.map { it.page to 0f }) {
                val words = stringResource(R.string.page_starts, page + 1)
                Text(
                    "${page + 1}",
                    Modifier.align(Alignment.TopEnd).offset { IntOffset(28.dp.roundToPx(), y.roundToInt() + 2.dp.roundToPx()) }.semantics { contentDescription = words },
                    look.paper.faint, style = MaterialTheme.typography.labelMedium, softWrap = false,
                )
            }
        }
    }
}

/** In letters' widths. PDFs show a new paragraph in many ways, here it is always the same one. */
internal fun gapAbove(item: TextItem, above: TextItem?): Float {
    val (block, before) = item.block to above?.block
    if (above == null) return 0f
    if (block !is Paragraph) return 1.1f
    val isListItem = block.bullet > 0 || block.mark().second > 0
    return when {
        block.heading > 0 -> if (before is Paragraph && before.heading > 0) 0.6f else 1.3f
        before !is Paragraph -> 1f
        before.heading > 0 -> 0.45f
        isListItem && (before.bullet > 0 || before.mark().second > 0) -> 0.35f
        // Lines as in an address or in a program
        block.before < 3 && block.firstLine <= 1 && !isListItem && item.starts.none { it.at == 0 } -> 0.1f
        else -> 0.8f
    }
}

@Composable
private fun Words(paragraph: Paragraph, look: TextLook, marked: Marked, em: Dp, modifier: Modifier, onPress: (Offset) -> Unit, onLayout: (TextLayoutResult) -> Unit) {
    val share = remember(paragraph, look.bodySize) { look.share(paragraph.mainSize()) }
    val isHeading = paragraph.heading > 0
    val (mark, skipped) = remember(paragraph) { if (paragraph.bullet > 0) (if (paragraph.bullet == 2) "◦" else "•") to 0 else paragraph.mark() }
    val words = remember(paragraph, look, marked) { paragraph.words(look, marked.from(skipped)) }
    val style = look.style(share, isHeading).copy(
        textAlign = when (paragraph.align) { Align.CENTRE -> TextAlign.Center; Align.END -> TextAlign.End; else -> TextAlign.Start },
        textDirection = if (paragraph.rightToLeft) TextDirection.Rtl else TextDirection.Ltr,
    )
    // Points to the width of the screen, but a narrow column has no room for wide indents
    val indent = (paragraph.indent + if (mark.isEmpty()) 0f else paragraph.firstLine).coerceAtLeast(0f)
    val start = if (indent < 6 || paragraph.align == Align.CENTRE || paragraph.align == Align.END) 0.dp else minOf(em * indent / look.bodySize, em * if (mark.isEmpty()) 1.2f else 2.5f)
    CompositionLocalProvider(LocalLayoutDirection provides if (paragraph.rightToLeft) LayoutDirection.Rtl else LayoutDirection.Ltr) {
        Row(Modifier.fillMaxWidth().padding(start = start)) {
            if (mark.isNotEmpty()) DisableSelection { Text(mark, Modifier.widthIn(min = em * if (paragraph.bullet > 0) 1.1f else 1.7f).padding(end = em * 0.35f), style = style, softWrap = false) }
            val press by rememberUpdatedState(onPress)
            Text(words, Modifier.weight(1f).then(modifier).pointerInput(Unit) { awaitEachGesture { press(awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial).position) } }, style = style, onTextLayout = onLayout)
        }
    }
}

/** Line by line, or the mark would go on to the edge of the screen. */
private fun DrawScope.drawMark(layout: TextLayoutResult, from: Int, to: Int) {
    val length = layout.layoutInput.text.length
    val (first, end) = from.coerceIn(0, length) to to.coerceIn(0, length)
    if (first >= end) return
    for (line in layout.getLineForOffset(first)..layout.getLineForOffset(end - 1)) {
        val (left, right) = maxOf(first, layout.getLineStart(line)) to minOf(end, layout.getLineEnd(line, visibleEnd = true))
        if (left < right) drawPath(layout.getPathForRange(left, right), VoiceColour)
    }
}

private fun Paragraph.mainSize() = spans.groupBy { it.look.size }.maxBy { (_, same) -> same.sumOf { it.text.length } }.key

private fun Marked.from(skipped: Int): Marked {
    fun IntRange.moved() = first - skipped..last - skipped
    return if (skipped == 0) this else Marked(all.map { it.moved() }, current?.moved())
}

/** The words of a paragraph without the mark of a list item, in the colours of the screen. */
internal fun Paragraph.words(look: TextLook, marked: Marked, isPlain: Boolean = false): AnnotatedString = buildAnnotatedString {
    val main = mainSize()
    var skip = if (isPlain || bullet > 0) 0 else mark().second
    for (span in spans) {
        val words = span.text.drop(skip).replace('\t', '\u2003')
        skip = maxOf(0, skip - span.text.length)
        val colour = wordColour(span.look.colour, look.colours)
        val shift = when { span.look.has(RAISED) -> BaselineShift.Superscript; span.look.has(LOWERED) -> BaselineShift.Subscript; else -> null }
        val style = SpanStyle(
            color = if (colour == null) Color.Unspecified else Color(0xFF000000.toInt() or colour),
            fontSize = when { shift != null -> 0.7f.em; abs(span.look.size - main) > main * 0.08f -> (span.look.size / main).coerceIn(0.6f, 1.6f).em; else -> TextUnit.Unspecified },
            fontWeight = if (span.look.has(BOLD)) FontWeight.Bold else null,
            fontStyle = if (span.look.has(ITALIC)) FontStyle.Italic else null,
            fontFamily = if (span.look.has(MONO)) FontFamily.Monospace else null,
            baselineShift = shift,
            textDecoration = listOfNotNull(TextDecoration.Underline.takeIf { span.look.has(UNDERLINE) }, TextDecoration.LineThrough.takeIf { span.look.has(STRIKEOUT) }).takeIf { it.isNotEmpty() }?.let { TextDecoration.combine(it) },
        )
        withStyle(style) { append(words) }
    }
    fun mark(range: IntRange, colour: Color) {
        val (from, to) = range.first.coerceIn(0, length) to (range.last + 1).coerceIn(0, length)
        if (from < to) addStyle(SpanStyle(background = colour), from, to)
    }
    for (range in marked.all) mark(range, if (range == marked.current) CurrentMarkColour else MarkColour)
}

/** A swipe up or down along the left edge is for the brightness, two fingers are for the size of the text. Everything else is left to the list. */
private suspend fun PointerInputScope.detectEdgeAndPinch(edgeDrag: () -> ((Float) -> Unit)?, size: () -> Int, onSize: (Int) -> Unit) = awaitEachGesture {
    val first = awaitFirstDown(requireUnconsumed = false, PointerEventPass.Initial)
    val edge = edgeDrag().takeIf { first.position.x <= EDGE.toPx() }
    var isEdge = false
    var isOther = false
    var from = 0f
    var sizeBefore = 0
    while (true) {
        val event = awaitPointerEvent(PointerEventPass.Initial)
        val pressed = event.changes.filter { it.pressed }
        if (pressed.isEmpty()) {
            if (isEdge || from > 0) event.changes.forEach { it.consume() }
            break
        }
        if (pressed.size > 1 && !isEdge) {
            val distance = (pressed[0].position - pressed[1].position).getDistance()
            if (from == 0f) {
                from = distance.coerceAtLeast(1f)
                sizeBefore = size()
            }
            val wanted = (sizeBefore * distance / from).roundToInt().coerceIn(TEXT_SIZES)
            if (wanted != size()) onSize(wanted)
        } else if (edge != null && !isOther && from == 0f) {
            val finger = pressed[0]
            val moved = finger.position - first.position
            if (!isEdge && moved.getDistance() > viewConfiguration.touchSlop) if (abs(moved.y) > 2 * abs(moved.x)) isEdge = true else isOther = true
            if (isEdge) edge(-finger.positionChange().y / this.size.height)
        }
        if (isEdge || from > 0) event.changes.forEach { it.consume() }
    }
}
