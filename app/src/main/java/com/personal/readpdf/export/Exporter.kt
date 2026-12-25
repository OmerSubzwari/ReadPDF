package com.personal.readpdf.export

import android.graphics.Bitmap
import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.PageContent
import com.personal.readpdf.engine.orNull
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Sharp enough to print. */
private const val DOTS_PER_POINT = 200f / 72
private const val MAX_PIXELS = 15_000_000f // the engine draws up to 16 million
private const val LITTLE_SPACE = 20_000_000L

/** There is no text on the pages. */
class NoText : Exception()

/**
 * Makes files of pages of [pdf], one page at a time, so a long PDF doesn't fill the memory and it can be cancelled.
 * [folder] is for what is only needed meanwhile. [onPage] is told the place of a page in the list, counted from 1.
 */
class Exporter(private val pdf: OpenPdf, private val folder: File, private val onPage: (Int) -> Unit) {
    /** How many pages were left out because they can't be read. */
    var unread = 0
        private set

    /** Throws [NoText], [NoSpace], [FileUnavailable] if no page can be read, or IOException. */
    suspend fun writeDocument(kind: ExportKind, pages: List<Int>, to: File) {
        val read = mutableListOf<Pair<Int, PageContent>>()
        pages.forEachIndexed { at, page ->
            onPage(at + 1)
            val content = read(page, pictures = kind == ExportKind.WORD)
            if (content == null) skipped() else read += page to content
        }
        if (read.isEmpty()) throw FileUnavailable()
        withContext(Dispatchers.Default) {
            val laid = layOut(read)
            if (kind == ExportKind.TEXT) {
                val text = plainText(laid)
                if (text.isBlank()) throw NoText()
                withContext(Dispatchers.IO) { to.writeText(text) }
            } else to.outputStream().use { out ->
                writeWord(laid, out) { page, block -> block.picture?.let { EncodedPicture(it.read(), it.isPhoto) } ?: drawing(page, block.area) }
            }
        }
    }

    private suspend fun read(page: Int, pictures: Boolean): PageContent? = orNull("Page $page can't be exported") {
        pdf.read(page, pictures, File(folder.apply { mkdirs() }, "$page.page"))
    }

    /** The engine can't tell that the phone is full, so this looks whether that is the reason. */
    private fun skipped() {
        if (folder.apply { mkdirs() }.usableSpace < LITTLE_SPACE) throw NoSpace()
        unread++
    }

    private suspend fun drawing(page: Int, area: Area): EncodedPicture? = orNull("A drawing on page $page can't be exported") {
        val scale = minOf(DOTS_PER_POINT, sqrt(MAX_PIXELS / (area.width * area.height)))
        val (width, height) = (area.width * scale).roundToInt().coerceAtLeast(1) to (area.height * scale).roundToInt().coerceAtLeast(1)
        val picture = pdf.drawPart(page, scale, (area.left * scale).roundToInt(), (area.top * scale).roundToInt(), width, height)
        val bytes = ByteArrayOutputStream()
        picture.writeTo(bytes, png = true)
        EncodedPicture(bytes.toByteArray(), isPhoto = false)
    }

    /** Draws every page as it looks. [put] gets the page and how to write its picture. */
    suspend fun drawPages(pages: List<Int>, png: Boolean, put: suspend (page: Int, write: (OutputStream) -> Unit) -> Unit) {
        pages.forEachIndexed { at, page ->
            onPage(at + 1)
            val size = pdf.sizes[page]
            val scale = minOf(DOTS_PER_POINT, sqrt(MAX_PIXELS / (size.width * size.height)))
            val picture = orNull("Page $page can't be drawn") { pdf.draw(page, (size.width * scale).roundToInt().coerceAtLeast(1)) }
            if (picture == null) unread++ else withContext(Dispatchers.IO) { put(page) { picture.writeTo(it, png) } }
        }
        if (unread == pages.size) throw FileUnavailable()
    }

    private fun Bitmap.writeTo(out: OutputStream, png: Boolean) {
        val done = compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, out)
        recycle()
        if (!done) throw IOException("The picture can't be written")
    }
}
