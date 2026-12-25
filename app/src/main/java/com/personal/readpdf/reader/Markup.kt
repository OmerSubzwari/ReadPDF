package com.personal.readpdf.reader

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerType
import com.personal.readpdf.R
import com.personal.readpdf.engine.NOTE_HIGHLIGHT
import com.personal.readpdf.engine.NOTE_INK
import com.personal.readpdf.engine.NOTE_PICTURE
import com.personal.readpdf.engine.NOTE_STICKY
import com.personal.readpdf.engine.NOTE_STRIKEOUT
import com.personal.readpdf.engine.NOTE_TEXT
import com.personal.readpdf.engine.NOTE_UNDERLINE
import com.personal.readpdf.engine.Note
import com.personal.readpdf.library.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A colour the user can choose, as 0xRRGGBB. */
class NamedColour(@param:StringRes val name: Int, val rgb: Int)

val LIGHT_COLOURS = listOf(
    NamedColour(R.string.yellow, 0xFFE14D), NamedColour(R.string.green, 0x9BE36B), NamedColour(R.string.blue, 0x7CC8FF),
    NamedColour(R.string.pink, 0xFF9EC7), NamedColour(R.string.orange, 0xFFB74D),
)

/** Strong enough for thin lines. */
val LINE_COLOURS = listOf(
    NamedColour(R.string.black, 0x1F1F1F), NamedColour(R.string.blue, 0x1565C0), NamedColour(R.string.red, 0xD32F2F),
    NamedColour(R.string.green, 0x2E7D32), NamedColour(R.string.orange, 0xEF6C00),
)

/** [sizes] are widths of lines or sizes of letters, in points. */
enum class Tool(
    @param:StringRes val title: Int,
    @param:DrawableRes val icon: Int,
    val kind: Int,
    val colours: List<NamedColour> = emptyList(),
    private val usual: Int = 0,
    val sizes: List<Float> = emptyList(),
) {
    HIGHLIGHT(R.string.highlight, R.drawable.ic_highlight, NOTE_HIGHLIGHT, LIGHT_COLOURS, 0),
    UNDERLINE(R.string.underline, R.drawable.ic_underline, NOTE_UNDERLINE, LINE_COLOURS, 1),
    STRIKEOUT(R.string.strikeout, R.drawable.ic_strikeout, NOTE_STRIKEOUT, LINE_COLOURS, 2),
    NOTE(R.string.note, R.drawable.ic_note, NOTE_STICKY, LIGHT_COLOURS, 0),
    PEN(R.string.pen, R.drawable.ic_pen, NOTE_INK, LINE_COLOURS, 1, listOf(1f, 2f, 4f)),
    ERASER(R.string.eraser, R.drawable.ic_eraser, NOTE_INK),
    TEXT(R.string.text_box, R.drawable.ic_text, NOTE_TEXT, LINE_COLOURS, 0, listOf(10f, 14f, 20f)),
    SIGNATURE(R.string.signature, R.drawable.ic_signature, NOTE_PICTURE);

    val marksText get() = this == HIGHLIGHT || this == UNDERLINE || this == STRIKEOUT

    /** The one used last with this tool. */
    fun colour(settings: Settings): Int = settings.toolColours[name] ?: colours[usual].rgb

    fun size(settings: Settings): Float = sizes[sizeIndex(settings)]
    fun sizeIndex(settings: Settings): Int = (settings.toolSizes[name] ?: 1).coerceIn(sizes.indices)
}

fun coloursOf(note: Note) = if (note.kind == NOTE_HIGHLIGHT || note.kind == NOTE_STICKY) LIGHT_COLOURS else LINE_COLOURS

fun Note.copy(text: String = this.text, colour: Int = this.colour, width: Float = this.width): Note = let { old ->
    Note().apply {
        id = old.id; page = old.page; kind = old.kind; quads = old.quads
        left = old.left; top = old.top; right = old.right; bottom = old.bottom
        strokes = old.strokes; strokeSizes = old.strokeSizes
        opacity = old.opacity; marked = old.marked; changed = old.changed
        this.text = text
        this.colour = colour
        this.width = width
    }
}

/** A note that isn't in the PDF yet. */
fun newNote(kind: Int, page: Int, colour: Int, quads: FloatArray = FloatArray(0), text: String = "") = Note().apply {
    this.kind = kind
    this.page = page
    this.colour = colour
    this.quads = quads
    this.text = text
    marked = ""
    opacity = 1f
    strokes = FloatArray(0)
    strokeSizes = IntArray(0)
}

private const val STICKY_SIZE = 16f // points; other apps draw it that large too

fun newSticky(at: PagePoint, colour: Int, viewer: ViewerState) = newNote(NOTE_STICKY, at.page, colour).apply {
    val size = viewer.sizes[at.page]
    left = (at.x - STICKY_SIZE / 2).coerceIn(0f, maxOf(0f, size.width - STICKY_SIZE))
    top = (at.y - STICKY_SIZE / 2).coerceIn(0f, maxOf(0f, size.height - STICKY_SIZE))
    right = left + STICKY_SIZE
    bottom = top + STICKY_SIZE
}

/** The note at that place on the screen, the smallest one if there are several. */
fun Changes.noteAt(viewer: ViewerState, touch: Offset, reach: Float, isWanted: (Note) -> Boolean): Note? {
    val page = viewer.toPage(touch)?.page ?: return null
    fun isHit(left: Float, top: Float, right: Float, bottom: Float): Boolean {
        val start = viewer.toScreen(page, left, top)
        val end = viewer.toScreen(page, right, bottom)
        return touch.x in start.x - reach..end.x + reach && touch.y in start.y - reach..end.y + reach
    }
    return notesOn(page).filter(isWanted).filter { note ->
        if (note.quads.isEmpty()) isHit(note.left, note.top, note.right, note.bottom)
        else note.quads.indices.step(8).any { at ->
            val x = (0..6 step 2).map { note.quads[at + it] }
            val y = (1..7 step 2).map { note.quads[at + it] }
            isHit(x.min(), y.min(), x.max(), y.max())
        }
    }.minByOrNull { (it.right - it.left) * (it.bottom - it.top) }
}

/** What fingers do on the pages while a tool is on. */
interface Drawing {
    /** Draws from the first touch on, so also dots. Otherwise a short touch is a tap. */
    val instant: Boolean
    fun accepts(type: PointerType): Boolean
    fun start(at: Offset)
    fun move(to: Offset)
    fun end()
    /** A second finger came: the user wants to scroll or zoom. */
    fun cancel()
}

/** What is being drawn, shown until it is part of the page's picture. */
sealed interface Preview {
    val page: Int
    /** The text that is marked when the finger is lifted. */
    class Marking(override val page: Int, val quads: FloatArray, val colour: Int) : Preview
    /** In points. The eraser's way has no [colour]. */
    class Line(override val page: Int, val colour: Int?, val width: Float) : Preview {
        val points = mutableStateListOf<Offset>()
    }
}

/** The markup bar: which tool is on, and what is being drawn. */
class Markup(private val session: ReadingSession, private val eraserPx: Float, private val scope: CoroutineScope, private val settings: () -> Settings) {
    var active by mutableStateOf(false)
        private set
    var tool by mutableStateOf<Tool?>(Tool.HIGHLIGHT)
        private set

    private class Box(val page: Int, val id: Int)
    private var box by mutableStateOf<Box?>(null)

    /** The text box or signature with a frame around it. */
    val selected: Note? get() = box?.let { box -> session.changes.notesOn(box.page).find { it.id == box.id } }
    fun select(note: Note?) { box = note?.let { Box(it.page, it.id) } }

    /** Once a stylus was used, fingers only scroll. */
    private var stylusSeen by mutableStateOf(false)

    private var current by mutableStateOf<Preview?>(null)
    private val waiting = mutableStateListOf<Preview>()
    val previews: List<Preview> get() = waiting + listOfNotNull(current)

    fun open() { active = true }
    fun close() {
        active = false
        box = null
    }

    fun choose(new: Tool?) {
        tool = new
        box = null
    }

    /** Null while fingers should scroll. */
    val drawing: Drawing? get() = when {
        !active -> null
        tool?.marksText == true -> textMarker
        tool == Tool.PEN || tool == Tool.ERASER -> pen
        else -> null
    }

    /** Keeps showing [preview] until the page's picture has the change. */
    private fun finish(preview: Preview, change: suspend () -> Unit) {
        waiting += preview
        scope.launch {
            change()
            val version = session.pictures.version(preview.page)
            snapshotFlow { session.pictures.isShown(preview.page, version) || preview.page !in session.viewer.visiblePages }.first { it }
            waiting -= preview
        }
    }

    private val pen = object : Drawing {
        override val instant = true

        override fun accepts(type: PointerType): Boolean {
            if (type == PointerType.Stylus) stylusSeen = true
            return type != PointerType.Touch || !stylusSeen
        }

        override fun start(at: Offset) {
            val place = session.viewer.toPage(at) ?: return
            val tool = tool ?: return
            val line = if (tool == Tool.PEN) Preview.Line(place.page, tool.colour(settings()), tool.size(settings()))
            else Preview.Line(place.page, null, 2 * eraserPx / session.viewer.pixelsPerPoint(place.page))
            line.points += Offset(place.x, place.y)
            current = line
        }

        override fun move(to: Offset) {
            val line = current as? Preview.Line ?: return
            val page = session.viewer.sizes[line.page]
            val place = session.viewer.toPoints(line.page, to).let { Offset(it.x.coerceIn(0f, page.width), it.y.coerceIn(0f, page.height)) }
            if ((place - line.points.last()).getDistance() * session.viewer.pixelsPerPoint(line.page) >= 1) line.points += place
        }

        override fun end() {
            val line = current as? Preview.Line ?: return
            current = null
            if (line.points.size == 1) line.points += line.points[0] + Offset(0.1f, 0f) // a dot
            val points = line.points.flatMap { listOf(it.x, it.y) }.toFloatArray()
            finish(line) {
                if (line.colour == null) session.changes.erase(line.page, points, line.width / 2)
                else session.changes.add(newNote(NOTE_INK, line.page, line.colour).apply { width = line.width; strokes = points; strokeSizes = intArrayOf(points.size / 2) })
            }
        }

        override fun cancel() { current = null }
    }

    private class Range(val tool: Tool, val from: PagePoint, val to: PagePoint)
    private val range = MutableStateFlow<Range?>(null) // only the newest one is kept

    init {
        scope.launch {
            range.filterNotNull().collect { wanted ->
                val part = textIn(wanted)
                if (part != null && range.value?.from === wanted.from) current = marking(wanted, part)
            }
        }
    }

    private suspend fun textIn(range: Range) = session.selection.select(range.from.page, range.from, range.to, SELECT_CHARS)?.quads?.takeIf { it.isNotEmpty() }

    private fun marking(range: Range, quads: FloatArray) = Preview.Marking(range.from.page, quads, range.tool.colour(settings()))

    private val textMarker = object : Drawing {
        override val instant = false

        override fun accepts(type: PointerType) = true

        override fun start(at: Offset) {
            val from = session.viewer.toPage(at) ?: return
            range.value = Range(tool ?: return, from, from)
        }

        override fun move(to: Offset) {
            val now = range.value ?: return
            range.value = Range(now.tool, now.from, session.viewer.toPoints(now.from.page, to))
        }

        override fun end() {
            val last = range.value ?: return
            range.value = null
            scope.launch {
                val quads = textIn(last)
                if (range.value == null) current = null
                if (quads != null) finish(marking(last, quads)) { session.changes.add(newNote(last.tool.kind, last.from.page, last.tool.colour(settings()), quads)) }
            }
        }

        override fun cancel() {
            range.value = null
            current = null
        }
    }
}

fun DrawScope.drawPreviews(viewer: ViewerState, previews: List<Preview>) {
    for (preview in previews) if (preview.page in viewer.visiblePages) when (preview) {
        is Preview.Marking -> drawBoxes(viewer, preview.page, preview.quads, rgb(preview.colour).copy(alpha = 0.5f))
        is Preview.Line -> drawStroke(
            preview.points.map { viewer.toScreen(preview.page, it.x, it.y) },
            preview.colour?.let { rgb(it) } ?: Color(0x66808080),
            preview.width * viewer.pixelsPerPoint(preview.page),
        )
    }
}

fun DrawScope.drawStroke(points: List<Offset>, colour: Color, width: Float) {
    if (points.size == 1) return drawCircle(colour, width / 2, points[0])
    val path = Path().apply {
        moveTo(points[0].x, points[0].y)
        for (at in 1 until points.size) lineTo(points[at].x, points[at].y)
    }
    drawPath(path, colour, style = Stroke(width, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
