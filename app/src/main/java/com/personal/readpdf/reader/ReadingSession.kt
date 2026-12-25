package com.personal.readpdf.reader

import android.os.ParcelFileDescriptor
import androidx.compose.runtime.snapshotFlow
import com.personal.readpdf.aloud.Aloud
import com.personal.readpdf.aloud.AloudMemory
import com.personal.readpdf.aloud.Follower
import com.personal.readpdf.aloud.NowReading
import com.personal.readpdf.aloud.Passages
import com.personal.readpdf.aloud.Piece
import com.personal.readpdf.aloud.Sentence
import com.personal.readpdf.aloud.Speaker
import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.OutlineEntry
import com.personal.readpdf.engine.Priority
import com.personal.readpdf.engine.SearchMatch
import com.personal.readpdf.engine.commonTextWidth
import com.personal.readpdf.engine.orNull
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace
import com.personal.readpdf.files.ReadableFile
import com.personal.readpdf.files.WorkingCopies
import com.personal.readpdf.files.handle
import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.library.Library
import com.personal.readpdf.library.Position
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.library.Settings
import com.personal.readpdf.library.savedPdfFromJson
import com.personal.readpdf.text.TextMode
import com.personal.readpdf.text.marked
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID

/** One open PDF and everything about reading it. Nothing here is shared, so several can be open at once later. */
class ReadingSession(
    file: ReadableFile,
    private val pdf: OpenPdf,
    gapPx: Int,
    private val library: Library,
    copies: WorkingCopies,
    found: WorkingCopies.Edits?,
    private val scope: CoroutineScope,
    quiet: Boolean = false,
    textFolder: File,
    private val speaker: Speaker,
    onReadAloud: (NowReading) -> Unit,
) {
    private val saved = library.data.value.find(file.fingerprint)
    private val queue = DrawQueue()
    val viewer = ViewerState(pdf.sizes, gapPx).apply {
        goTo(saved?.position ?: Position())
        zoomLocked = saved?.zoomLock ?: false
    }
    val pictures = PagePictures(pdf, queue, viewer)

    val thumbnails = Thumbnails(pdf, queue)
    val changes = Changes(pdf, copies, file, found, scope, quiet) { page ->
        pictures.refresh(page)
        thumbnails.forget(page)
    }
    val file get() = changes.file
    val forms = Forms(pdf)
    val markup by lazy { Markup(this, gapPx * 1.25f, scope) { library.data.value.settings } }
    val jumps = Jumps()
    val links = Links(pdf, queue, viewer)
    val selection = TextSelection(pdf, queue, viewer, scope)
    val search = Search(pdf, queue, scope, { viewer.currentPage }, ::showMatch)
    val text = TextMode(pdf, queue, viewer, { changes.version }, textFolder, scope)
    private val passages = Passages(pdf.sizes.size, { readForVoice(it, File(textFolder, "aloud")) }, ::linesOf)
    val aloud: Aloud = Aloud(passages, speaker, memory(), scope, Locale.getDefault()) { onReadAloud(NowReading(it, pdf.sizes.size) { this.file.name }) }
    val follower = Follower(aloud, viewer, text, scope)
    private var outline: List<OutlineEntry>? = null
    private val textWidths = mutableMapOf<Int, ClosedFloatingPointRange<Float>>()

    init {
        if (saved?.textMode == true) text.resume()
        if (saved?.crop == true) scope.launch { viewer.cropTo(findCommonTextWidth(), moveThere = false) }
        scope.launch { snapshotFlow { viewer.currentPage }.collect { jumps.nowOn(it) } }
        scope.launch { snapshotFlow { viewer.visiblePages }.collectLatest { pages -> pages.forEach { links.load(it) } } }
        scope.launch { snapshotFlow { viewer.visiblePages to changes.version }.collectLatest { (pages) -> pages.forEach { changes.loadNotes(it) } } }
        scope.launch { snapshotFlow { viewer.visiblePages to changes.version }.collectLatest { (pages, version) -> pages.forEach { forms.load(it, version) } } }
        scope.launch {
            snapshotFlow { viewer.position() }.collectLatest {
                delay(1000)
                savePosition()
            }
        }
    }

    /** False if the page numbers here aren't those of the PDF any more. */
    var remembersPosition = true

    fun savePosition() {
        if (!remembersPosition) return
        val now = viewer.position()
        remember { it.copy(position = now) }
    }

    suspend fun outline(): List<OutlineEntry> = outline ?: buildList {
        while (true) {
            val part = orNull("No contents list") { queue.run(Priority.TEXT) { pdf.call { it.outline(size) } } } ?: break
            addAll(part)
            if (part.size < 500) break
        }
    }.also { outline = it }

    /** Shows a place on a page, [y] points from its top, and remembers the way back. */
    fun jumpTo(page: Int, y: Float = 0f) {
        if (page !in viewer.sizes.indices) return
        val from = viewer.position()
        val fromPage = viewer.currentPage
        val offset = ((y - Links.SPACE_ABOVE) / viewer.sizes[page].height).coerceIn(0f, 1f)
        goTo(from.copy(page = page, offset = offset))
        remember(from, fromPage, page)
    }

    private fun goTo(position: Position) = if (text.isOn) text.show(position) else viewer.goTo(position)

    /** Going through the matches of one [search] is one step back. */
    private fun showMatch(match: SearchMatch, search: Any) {
        val from = viewer.position()
        val fromPage = viewer.currentPage
        val x = match.quads.filterIndexed { index, _ -> index < 8 && index % 2 == 0 }
        val y = match.quads.filterIndexed { index, _ -> index < 8 && index % 2 == 1 }
        if (text.isOn) {
            val (query, matches, current) = this.search.state.value
            text.show(from.copy(page = match.page, offset = (y.min() - Links.SPACE_ABOVE) / viewer.sizes[match.page].height), left = x.min()) { it.marked(query, matches, current).current }
        } else viewer.reveal(match.page, x.min(), y.min(), x.max(), y.max())
        remember(from, fromPage, match.page, search)
    }

    /** The way back. The target can be lower than the top of the screen, for example on the last page. */
    private fun remember(from: Position, fromPage: Int, target: Int, trip: Any? = null) {
        val now = viewer.position()
        if (now != from) jumps.jumped(from, now.copy(page = target), fromPage, trip)
    }

    /** Someone put a certificate signature on it. If that can't be found out, it is treated as if. */
    suspend fun isSigned() = orNull("Can't look for signatures") { pdf.call { it.isSigned() } || originalIsSigned() } ?: true

    /** The page with the signature may have been deleted. */
    private suspend fun originalIsSigned(): Boolean {
        val original = pdf.openAgain((changes.original ?: return false)::handle) ?: throw FileUnavailable()
        return try {
            original.call { it.isSigned() }
        } finally {
            original.close()
        }
    }

    /** The first page for Home, larger than a thumbnail because it is also shown on the big card. */
    suspend fun cover() = orNull("No cover") { queue.run(Priority.THUMBNAIL) { pdf.draw(0, 400) } }

    fun jumpBack() = jumps.back()?.let(::goTo)

    /** Shows the PDF as text or as pages. False if there is no text, as in a scan. */
    suspend fun readAsText(on: Boolean): Boolean {
        if (on) {
            if (!hasText()) return false
            selection.clear()
            text.open()
        } else text.close()
        remember { it.copy(textMode = on) }
        return true
    }

    // Reading aloud

    private fun memory() = object : AloudMemory {
        override val settings get() = library.data.value.settings
        override fun change(change: (Settings) -> Settings) = library.update { it.copy(settings = change(it.settings)) }
        override var language: String?
            get() = library.data.value.find(file.fingerprint)?.language
            set(value) = remember { it.copy(language = value) }
    }

    /** Pictures aren't needed for it, and without them a page is read much faster. */
    private suspend fun readForVoice(page: Int, to: File) = orNull("Page $page can't be read aloud") {
        to.parentFile!!.mkdirs()
        queue.run(Priority.TEXT) { pdf.read(page, pictures = false, to) }
    }

    private suspend fun linesOf(piece: Piece) = orNull("No lines on page ${piece.page}") {
        queue.run(Priority.TEXT) { pdf.call { document -> piece.area.run { document.locate(piece.page, left - 2, top - 2, right + 2, bottom + 2, piece.words, piece.share) } } }
    } ?: FloatArray(0)

    /** Begins at the top of the screen. */
    suspend fun readAloud(): Aloud.Start = startAloud {
        if (text.isOn) text.top()?.let { return@startAloud from(it.page, it.y, it.area.left, byShare = true) }
        val top = viewer.position()
        viewer.sizes[top.page].run { from(top.page, top.offset * height, top.x * width) }
    }

    /** Begins with the sentence that was selected, or pressed in text mode. */
    suspend fun readAloudFromHere(): Aloud.Start {
        val selected = selection.state.value
        val pressed = text.pressedPlace()
        selection.clear()
        return startAloud {
            if (text.isOn) pressed?.run { inText(page, area, if (area.height > 0) (y - area.top) / area.height else 0f) }
            else selected?.run { at(page, (quads[0] + quads[6]) / 2, (quads[1] + quads[7]) / 2) }
        }
    }

    /** For choosing a voice before anything is read. */
    suspend fun prepareVoice() = aloud.prepare(viewer.currentPage)

    private suspend fun startAloud(find: suspend Passages.() -> Sentence?): Aloud.Start {
        if (!hasText()) return Aloud.Start.NO_TEXT
        return aloud.start(find).also { if (it == Aloud.Start.STARTED) follower.comeBack() }
    }

    fun setBookmarks(change: (List<Bookmark>) -> List<Bookmark>) =
        remember { pdf -> pdf.copy(bookmarks = change(pdf.bookmarks).sortedBy { it.page }) }

    /** Which part of the page's width has something printed on it, for a double-tap. */
    suspend fun textWidth(page: Int): ClosedFloatingPointRange<Float> =
        textWidths.getOrPut(page) { contentBox(page)?.let { it[0]..it[2] } ?: 0f..1f }

    /** False if the pages have no side margins. */
    suspend fun setCrop(on: Boolean): Boolean {
        val range = if (on) findCommonTextWidth() ?: return false else null
        viewer.cropTo(range)
        remember { it.copy(crop = on) }
        return true
    }

    fun setZoomLock(on: Boolean) {
        viewer.zoomLocked = on
        remember { it.copy(zoomLock = on) }
    }

    /** Looks at a dozen pages, because looking at all of them would take too long in a big scan. */
    private suspend fun findCommonTextWidth(): ClosedFloatingPointRange<Float>? {
        val count = viewer.sizes.size
        val pages = (0 until 12).map { it * count / 12 } + viewer.currentPage
        return commonTextWidth(pages.distinct().mapNotNull { contentBox(it) })
    }

    private suspend fun contentBox(page: Int) = orNull("Page $page has no content box") {
        queue.run(Priority.TEXT) { pdf.call { it.contentBox(page) } }
    }

    private fun remember(change: (SavedPdf) -> SavedPdf) = library.update { it.change(file.fingerprint, change) }

    /**
     * A copy in which the notes and what was filled in are part of the pages, so nobody can change them. It is
     * deleted after [use]. Throws [NotAllowed], [FileUnavailable], [NoSpace] or EngineFailure.
     */
    suspend fun <T> withLockedCopy(place: File, use: suspend (ReadableFile) -> T): T {
        val (copy, size) = changes.withCurrent { now -> (pdf.openAgain(now.open) ?: throw FileUnavailable()) to now.size }
        try {
            if (!copy.call { it.canAnnotate() }) throw NotAllowed()
            if (place.parentFile!!.usableSpace < 2 * size) throw NoSpace()
            copy.edit(size) { it.lockNotes() }
            val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            withContext(Dispatchers.IO) { ParcelFileDescriptor.open(place, mode).use { to -> copy.edit(size) { it.save(to) } } }
            return use(ReadableFile(file.uri, file.name, place.length(), UUID.randomUUID().toString()) { place.handle() })
        } finally {
            copy.close()
            place.delete()
        }
    }

    /** Lets [use] work on another copy of the PDF as it is now. Throws [FileUnavailable] if there can't be one. */
    suspend fun <T> withCopy(use: suspend (OpenPdf) -> T): T = changes.withCurrent { now ->
        val copy = pdf.openAgain(now.open) ?: throw FileUnavailable()
        try {
            use(copy)
        } finally {
            copy.close()
        }
    }

    /** False for a scan: none of its pages has text. */
    suspend fun hasText(): Boolean = viewer.sizes.indices.any { page -> orNull("Page $page can't be read") { queue.run(Priority.TEXT) { pdf.call { it.hasText(page) } } } ?: false }

    suspend fun mayArrange() = orNull("Permissions are unknown") { pdf.call { it.canArrange() } } ?: false

    /** Another copy of this PDF, opened with the same password. */
    suspend fun openAgain(copy: File): OpenPdf? = pdf.openAgain { copy.handle() }

    /** The user doesn't want the changes, or has them in a copy. False if there are newer ones than [version]. */
    suspend fun discard(version: Int = changes.version): Boolean {
        val before = changes.before
        if (!changes.discard(version)) return false
        val old = before?.let(::savedPdfFromJson) ?: return true
        remembersPosition = false // the page the user is on may not exist in the user's file
        remember { old.copy(uri = it.uri, name = it.name, lastOpened = it.lastOpened) }
        return true
    }

    /** Another session goes on with the changes of this one. */
    fun leave() {
        aloud.stop()
        speaker.close()
        scope.cancel()
        text.end()
        pdf.close()
    }

    /** Finishes writing the changes, also when everything else about this PDF is over. */
    suspend fun close() {
        speaker.close()
        text.end()
        changes.finish()
    }
}
