package com.personal.readpdf.pages

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.personal.readpdf.R
import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.EngineClient
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.OpenResult
import com.personal.readpdf.engine.Priority
import com.personal.readpdf.engine.orNull
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace
import com.personal.readpdf.files.ReadableFile
import com.personal.readpdf.files.handle
import com.personal.readpdf.files.isNoSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

private const val PICTURE_WIDTH = 240

/** Why a PDF couldn't be added. */
class CantAdd(@param:StringRes val text: Int) : Exception()

/**
 * The pages on the Pages screen. They come from private copies of PDFs in [folder], which never change; only the list of
 * pages does. [build] makes a PDF of it. Everything except building and drawing belongs on the main thread.
 */
class PageEditor(private val folder: File, private val client: EngineClient, val isNew: Boolean) {
    private class Source(val file: File, val pdf: OpenPdf)

    /** While pages are being dragged. */
    private class Moving(val ids: Set<Long>, val pages: List<PlacedPage>)

    private val sources = mutableListOf<Source>()
    private var history by mutableStateOf(History(emptyList()))
    private var moving by mutableStateOf<Moving?>(null)
    private var saved by mutableStateOf<List<PlacedPage>?>(null)
    private val queue = DrawQueue()
    private val pictures = LruCache<Long, Bitmap>(90)

    /** What the screen shows, also in the middle of a move. */
    val pages: List<PlacedPage> get() = moving?.pages ?: history.now
    /** Without a move that isn't over yet. */
    val settled: List<PlacedPage> get() = history.now
    var picked by mutableStateOf(emptySet<Long>())
        private set
    val held: Set<Long> get() = moving?.ids.orEmpty()
    val canUndo get() = history.canUndo
    val canRedo get() = history.canRedo
    /** True if the user's file is different, or there is none yet. */
    val unsaved get() = settled != saved
    /** The ones that were added last, so the screen can show them. */
    var added by mutableStateOf(emptyList<PlacedPage>())
        private set

    /** Texts for the user. */
    val messages = Channel<String>(Channel.BUFFERED)

    /** Call once the first pages are there. They are what Undo goes back to. [saved]: the user's file looks like this. */
    fun begin(saved: Boolean) {
        history = History(settled)
        picked = emptySet()
        if (saved) saved(settled)
    }

    fun saved(pages: List<PlacedPage>) { saved = pages }

    fun pick(id: Long) { picked = if (id in picked) picked - id else picked + id }
    fun pickAll() { picked = settled.map { it.id }.toSet() }
    fun pickNone() { picked = emptySet() }

    fun turnPicked() = change(settled.turned(picked))

    /** How many were deleted; 0 if that would be all. */
    fun deletePicked(): Int {
        val left = settled.without(picked)
        val count = settled.size - left.size
        if (left.isEmpty()) return 0
        change(left)
        pickNone()
        return count
    }

    fun undo() { history.undo(); forgetGone() }
    fun redo() { history.redo(); forgetGone() }

    private fun forgetGone() { picked = picked intersect settled.map { it.id }.toSet() }

    private fun change(pages: List<PlacedPage>) {
        moving = null
        history.add(pages)
    }

    /** Takes a page off the list to move it, together with the other picked ones if it is one of them. */
    fun lift(id: Long) {
        if (settled.none { it.id == id }) return
        if (id !in picked) pickNone()
        moving = Moving(if (id in picked) picked else setOf(id), settled)
    }

    /** The lifted pages are over this one now. */
    fun dragOver(id: Long) { moving?.let { moving = Moving(it.ids, it.pages.moved(it.ids, id)) } }

    fun drop() { moving?.let { change(it.pages) } }
    fun putBack() { moving = null }

    /** For those who can't drag: one place [forward] or back. */
    fun step(id: Long, forward: Boolean) {
        val at = settled.indexOfFirst { it.id == id }
        settled.getOrNull(if (forward) at + 1 else at - 1)?.let { change(settled.moved(setOf(id), it.id)) }
    }

    /** Behind the picked pages, or at the end. They are picked then. */
    fun put(new: List<PlacedPage>) {
        if (new.isEmpty()) return
        change(settled.withAdded(new, picked))
        picked = new.map { it.id }.toSet()
        added = new
    }

    /** Copies a PDF and gives its pages, for [put]. [open] opens the copy; by default without a password. Throws [CantAdd]. */
    suspend fun load(file: ReadableFile, open: suspend (File) -> OpenResult = ::openPlainly): List<PlacedPage> = addSource(
        { out -> ParcelFileDescriptor.AutoCloseInputStream(file.open()).use { it.copyTo(out, 256 * 1024) } },
        open,
        file.size,
    )

    /** The same with a PDF that [write] makes. */
    suspend fun load(write: suspend (OutputStream) -> Unit): List<PlacedPage> = addSource(write, ::openPlainly, 0)

    private suspend fun openPlainly(copy: File) = OpenPdf.open(client, { copy.handle() }, null)

    private suspend fun addSource(write: suspend (OutputStream) -> Unit, open: suspend (File) -> OpenResult, size: Long): List<PlacedPage> {
        val copy = withContext(Dispatchers.IO) {
            folder.mkdirs()
            val new = File.createTempFile("source", ".pdf", folder)
            try {
                if (folder.usableSpace < 2 * size) throw NoSpace()
                new.outputStream().use { write(it) }
                new
            } catch (e: Exception) {
                new.delete()
                throw when {
                    e.isNoSpace() -> CantAdd(R.string.save_no_space)
                    e is FileUnavailable || e is IOException || e is SecurityException -> CantAdd(R.string.add_unreadable)
                    else -> e
                }
            }
        }
        var pdf: OpenPdf? = null
        try {
            pdf = when (val result = open(copy)) {
                is OpenResult.Opened -> result.pdf
                OpenResult.NeedsPassword -> throw CantAdd(R.string.add_locked)
                OpenResult.Damaged -> throw CantAdd(R.string.add_damaged)
                OpenResult.EngineFailed -> throw CantAdd(R.string.problem_engine)
            }
            if (!(orNull("Permissions are unknown") { pdf.call { it.canArrange() } } ?: false)) throw CantAdd(R.string.add_not_allowed)
        } catch (e: Exception) {
            pdf?.close()
            withContext(NonCancellable + Dispatchers.IO) { copy.delete() }
            throw e
        }
        sources += Source(copy, pdf)
        return allPages(sources.lastIndex, pdf.sizes.size)
    }

    suspend fun picture(page: PlacedPage): Bitmap? = pictureNow(page) ?: orNull("Page ${page.page} has no picture") {
        queue.run(Priority.THUMBNAIL) { sources[page.source].pdf.draw(page.page, PICTURE_WIDTH) }.also { pictures.put(page.id, it) }
    }

    fun pictureNow(page: PlacedPage): Bitmap? = pictures.get(page.id)

    /**
     * Writes [pages] as a complete new PDF to [to]. [whole]: with everything that belongs to the PDF and to no page, such as
     * attachments. Throws [NoSpace], [FileUnavailable], an IOException, EngineFailure or IllegalStateException.
     */
    suspend fun build(pages: List<PlacedPage>, to: File, whole: Boolean) {
        val used = pages.map { it.source }.toSet() + 0
        val size = used.sumOf { sources[it].file.length() }
        if (to.absoluteFile.parentFile!!.usableSpace < 2 * size) throw NoSpace()
        val base = sources[0].let { it.pdf.openAgain { it.file.handle() } } ?: throw FileUnavailable()
        val others = mutableListOf<ParcelFileDescriptor>()
        try {
            for (index in 1..used.max()) others += sources[index].file.handle()
            val count = base.edit(size) { pdf ->
                pdf.arrange(numbers(pages) { it.source }, numbers(pages) { it.page }, numbers(pages) { it.turn }, others.toTypedArray(), whole)
            }
            val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
            withContext(Dispatchers.IO) { ParcelFileDescriptor.open(to, mode).use { file -> base.edit(size) { it.save(file) } } }
            val result = base.openAgain { to.handle() } ?: throw IOException("The new PDF can't be opened")
            result.close()
            if (result.sizes.size != count) throw IOException("The new PDF has ${result.sizes.size} pages instead of $count")
        } finally {
            others.forEach { it.close() }
            base.close()
        }
    }

    private fun numbers(pages: List<PlacedPage>, number: (PlacedPage) -> Int) = IntArray(pages.size) { number(pages[it]) }

    /** The editor can't be used after that. */
    suspend fun close() = withContext(NonCancellable + Dispatchers.IO) {
        sources.forEach { it.pdf.close() }
        folder.deleteRecursively()
        Unit
    }
}
