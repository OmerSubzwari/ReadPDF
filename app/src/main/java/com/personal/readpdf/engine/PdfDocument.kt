package com.personal.readpdf.engine

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.util.Log
import com.artifex.mupdf.fitz.Cookie
import com.artifex.mupdf.fitz.Document
import com.artifex.mupdf.fitz.Link
import com.artifex.mupdf.fitz.Matrix
import com.artifex.mupdf.fitz.PDFPage
import com.artifex.mupdf.fitz.Page
import com.artifex.mupdf.fitz.StructuredText
import com.artifex.mupdf.fitz.android.AndroidDrawDevice
import java.io.DataOutputStream
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.math.sqrt

private const val TAG = "Engine"
private const val MAX_BITMAP_PIXELS = 16_000_000
private const val CONTENT_BOX_WIDTH = 200
private const val MAX_LINKS_PER_PAGE = 2000 // one answer can't be larger than 1 MB
private const val MAX_NOTE_IN_LIST = 300
private const val MAX_ADDRESS = 4000
private const val MAX_MATCHES_PER_PAGE = 501 // one more than the app shows, so it knows there are more

/** One open PDF. All work on it runs in order on one thread. */
internal class PdfDocument private constructor() : IDocument.Stub() {
    private val worker = Executors.newSingleThreadExecutor()
    private var document: Document? = null
    private var stream: FdStream? = null
    private var outline: List<OutlineEntry>? = null
    private val forms by lazy { Forms(open().asPDF()) }
    private val notes by lazy { Notes(open().asPDF()) }
    private var lastText: Pair<Int, PageText>? = null // reading a page's text again and again would be slow

    private class Drawing(val request: Int, val cookie: Cookie) {
        @Volatile var aborted = false
    }
    private val drawingLock = Any()
    private var drawing: Drawing? = null
    private val cancelled = ArrayDeque<Int>() // cancelled before they started

    override fun pageSizes(): FloatArray = onWorker {
        val doc = open()
        FloatArray(doc.countPages() * 2).also { sizes ->
            for (number in 0 until sizes.size / 2) {
                val (width, height) = try {
                    withPage(number) { it.width to it.height }
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Page $number has no size", e)
                    595f to 842f // a broken page still needs a place to show its message
                }
                sizes[number * 2] = width
                sizes[number * 2 + 1] = height
            }
        }
    }

    override fun renderPage(request: Int, page: Int, widthPx: Int): Bitmap = onWorker {
        withPage(page) {
            var width = widthPx.toFloat()
            var height = width * it.height / it.width
            if (width * height > MAX_BITMAP_PIXELS) {
                val shrink = sqrt(MAX_BITMAP_PIXELS / (width * height))
                width *= shrink
                height *= shrink
            }
            draw(request, it, width / it.width, 0, 0, width.toInt().coerceAtLeast(1), height.toInt().coerceAtLeast(1))
        }
    }

    override fun renderRegion(request: Int, page: Int, scale: Float, left: Int, top: Int, width: Int, height: Int): Bitmap {
        require(width > 0 && height > 0 && width.toLong() * height <= MAX_BITMAP_PIXELS) { "Bad region size" }
        return onWorker { withPage(page) { draw(request, it, scale, left, top, width, height) } }
    }

    override fun contentBox(page: Int): FloatArray = onWorker {
        withPage(page) {
            val scale = CONTENT_BOX_WIDTH / it.width
            val height = (it.height * scale).toInt().coerceIn(1, CONTENT_BOX_WIDTH * 20)
            val bitmap = draw(request = 0, it, scale, 0, 0, CONTENT_BOX_WIDTH, height)
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            bitmap.recycle()
            contentBox(pixels, CONTENT_BOX_WIDTH, height)
        }
    }

    override fun outline(from: Int): List<OutlineEntry> = onWorker {
        val all = outline ?: readOutline(open()).also { outline = it }
        all.subList(from.coerceAtMost(all.size), (from + 500).coerceAtMost(all.size))
    }

    override fun hasText(page: Int): Boolean = onWorker {
        val text = textOf(page)
        // A stamp on a scan doesn't count
        !text.isBlank() && withPage(page) { !(text.isOnlyAtTheEdge(it.height) && PageReader(it, withPictures = true).pictureAreas().any { photo -> photo.width * photo.height > it.width * it.height * 0.4f }) }
    }

    override fun search(page: Int, query: String): List<SearchMatch> = onWorker {
        val flags = StructuredText.SEARCH_IGNORE_CASE or StructuredText.SEARCH_IGNORE_DIACRITICS
        // Not StructuredText.search: in MuPDF 1.28.5 that one ends the process
        val all = if (query.codePoints().anyMatch(::isRightToLeft)) textOf(page).find(query) else withPage(page) { it.search(query, flags) }.orEmpty().map { it.toNumbers() }
        val found = all.take(MAX_MATCHES_PER_PAGE)
        if (found.isEmpty()) return@onWorker emptyList()
        val text = textOf(page)
        found.map { numbers ->
            val snippet = text.snippet(numbers, query)
            SearchMatch().apply {
                this.page = page
                quads = numbers
                before = snippet.before
                match = snippet.match
                after = snippet.after
            }
        }
    }

    override fun canCopy(): Boolean = onWorker { open().hasPermission(Document.PERMISSION_COPY) }

    override fun locate(page: Int, left: Float, top: Float, right: Float, bottom: Float, words: String, share: Float): FloatArray =
        onWorker { textOf(page).locate(words, Area(left, top, right, bottom), share) }

    override fun select(page: Int, ax: Float, ay: Float, bx: Float, by: Float, mode: Int): TextPart? = onWorker {
        textOf(page).select(ax, ay, bx, by, wholeWords = mode == 1)?.let { selected ->
            TextPart().apply {
                quads = selected.quads
                text = selected.text
                a = selected.a
                b = selected.b
                aIsFirst = selected.aIsFirst
            }
        }
    }

    override fun links(page: Int): List<PageLink> = onWorker {
        withPage(page) { it.links.orEmpty().take(MAX_LINKS_PER_PAGE).map(::read) }.filter { (it.address?.length ?: 0) <= MAX_ADDRESS }
    }

    private fun read(link: Link): PageLink {
        val bounds = link.bounds
        val uri = link.uri.orEmpty()
        val result = PageLink()
        result.left = bounds.x0
        result.top = bounds.y0
        result.right = bounds.x1
        result.bottom = bounds.y1
        result.page = -1
        if (Link.isExternal(uri)) {
            result.address = uri
        } else try {
            val target = open().resolveLinkDestination(uri)
            result.page = open().pageNumberFromLocation(target)
            if (target.hasY()) result.y = target.y
        } catch (_: RuntimeException) { // the target doesn't exist
        }
        link.destroy()
        return result
    }

    override fun canAnnotate(): Boolean = onWorker { open().hasPermission(Document.PERMISSION_ANNOTATE) }

    override fun isSigned(): Boolean = onWorker { isSigned(open().asPDF()) }

    override fun notes(page: Int): List<Note> = onWorker {
        val found = withPage(page) { notes.list(it as PDFPage, page) }
        for (note in found) {
            note.text = note.text.take(MAX_NOTE_IN_LIST)
            if (note.quads.isNotEmpty()) note.marked = textOf(page).textIn(note.quads).take(MAX_NOTE_IN_LIST)
        }
        found
    }

    override fun note(page: Int, id: Int): Note = onWorker { withPage(page) { notes.get(it as PDFPage, page, id) } }

    override fun addNote(note: Note): Note = onWorker { withPage(note.page) { notes.add(it as PDFPage, note) } }

    override fun addPicture(note: Note, picture: Bitmap): Note = onWorker { withPage(note.page) { notes.add(it as PDFPage, note, picture) } }

    override fun canFill(): Boolean = onWorker { open().hasPermission(Document.PERMISSION_FORM) || open().hasPermission(Document.PERMISSION_ANNOTATE) }

    override fun fields(page: Int): List<FormField> = onWorker { withPage(page) { forms.list(it as PDFPage, page) } }

    override fun fieldValue(page: Int, id: Int): String = onWorker { withPage(page) { forms.value(it as PDFPage, id) } }

    override fun setField(page: Int, id: Int, value: String): Int = onWorker { withPage(page) { forms.set(it as PDFPage, page, id, value) } }

    override fun undoField(change: Int) = onWorker { forms.undo(change) { page, work -> withPage(page) { work(it as PDFPage) } } }

    override fun redoField(change: Int) = onWorker { forms.redo(change) { page, work -> withPage(page) { work(it as PDFPage) } } }

    override fun canArrange(): Boolean = onWorker { canArrange(open()) }

    override fun arrange(sources: IntArray, pages: IntArray, turns: IntArray, others: Array<ParcelFileDescriptor>, whole: Boolean) =
        onWorker { Arranger(open().asPDF()).arrange(sources, pages, turns, others.toList(), whole) }

    override fun readPage(page: Int, pictures: Boolean, to: ParcelFileDescriptor) = onWorker {
        val content = withPage(page) { PageReader(it, pictures).read() }
        DataOutputStream(ParcelFileDescriptor.AutoCloseOutputStream(to).buffered()).use { content.writeTo(it) }
    }

    override fun lockNotes() = onWorker { open().asPDF().bake(true, true) }

    override fun changeNote(note: Note) = onWorker { withPage(note.page) { notes.change(it as PDFPage, note) } }

    override fun removeNote(page: Int, id: Int) = onWorker { withPage(page) { notes.remove(it as PDFPage, id) } }

    override fun putNoteBack(page: Int, id: Int) = onWorker { withPage(page) { notes.putBack(it as PDFPage, id) } }

    /** Never "garbage=compact" or "deduplicate": those give the objects of the open document new numbers. */
    override fun save(to: ParcelFileDescriptor) = onWorker {
        FdStream(to).use { open().asPDF().save(it, "garbage=yes,compress=yes,encrypt=keep") }
    }

    override fun cancel(request: Int) = synchronized(drawingLock) {
        val current = drawing
        if (current?.request == request) {
            current.aborted = true
            current.cookie.abort()
        } else {
            cancelled += request
            if (cancelled.size > 32) cancelled.removeFirst()
        }
    }

    override fun close() {
        if (worker.isShutdown) return
        worker.execute { closeDocument() }
        worker.shutdown()
    }

    private fun draw(request: Int, page: Page, scale: Float, left: Int, top: Int, width: Int, height: Int): Bitmap {
        val current = Drawing(request, Cookie())
        synchronized(drawingLock) {
            drawing = current
            current.aborted = cancelled.remove(request)
        }
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            if (!current.aborted) {
                val bounds = page.bounds
                val device = AndroidDrawDevice(bitmap)
                try {
                    page.run(device, Matrix(scale, 0f, 0f, scale, -bounds.x0 * scale - left, -bounds.y0 * scale - top), current.cookie)
                    device.close()
                } finally {
                    device.destroy()
                }
            }
        } finally {
            synchronized(drawingLock) { drawing = null }
            current.cookie.destroy()
        }
        check(!current.aborted) { "Drawing $request was cancelled" }
        return bitmap
    }

    private val Page.width get() = bounds.run { x1 - x0 }
    private val Page.height get() = bounds.run { y1 - y0 }

    private fun open() = checkNotNull(document) { "The document is closed" }

    private fun <T> withPage(number: Int, block: (Page) -> T): T {
        val page = open().loadPage(number)
        try {
            return block(page)
        } finally {
            page.destroy()
        }
    }

    private fun textOf(page: Int): PageText {
        lastText?.let { (number, text) -> if (number == page) return text }
        return withPage(page) {
            val text = it.toStructuredText()
            try {
                PageText(readLetters(text))
            } finally {
                text.destroy()
            }
        }.also { lastText = page to it }
    }

    private fun closeDocument() {
        lastText = null
        document?.destroy()
        document = null
        stream?.close()
        stream = null
    }

    private fun openNow(file: ParcelFileDescriptor, password: String?): Int {
        val input = FdStream(file).also { stream = it }
        val doc = Document.openDocument(input, "application/pdf").also { document = it }
        if (doc.needsPassword() && (password == null || !doc.authenticatePassword(password))) return STATUS_PASSWORD
        if (doc.isPDF) doc.asPDF().disableJs()
        return if (doc.countPages() > 0) STATUS_OK else STATUS_DAMAGED
    }

    /** Only a few exception types can cross to the app process, so every failure becomes one of them. */
    private fun <T> onWorker(block: () -> T): T = try {
        worker.submit(block).get()
    } catch (e: ExecutionException) {
        throw IllegalStateException(e.cause?.message ?: e.cause.toString())
    }

    companion object {
        /** Null if it can't be opened; the reason is then in [status]. */
        fun open(file: ParcelFileDescriptor, password: String?, status: IntArray): PdfDocument? {
            val pdf = PdfDocument()
            status[0] = pdf.onWorker {
                try {
                    pdf.openNow(file, password)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Can't open file", e)
                    STATUS_DAMAGED
                }
            }
            if (status[0] == STATUS_OK) return pdf
            pdf.close()
            return null
        }
    }
}
