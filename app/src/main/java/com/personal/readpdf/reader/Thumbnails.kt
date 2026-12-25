package com.personal.readpdf.reader

import android.graphics.Bitmap
import android.util.LruCache
import com.personal.readpdf.engine.DrawQueue
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.Priority
import com.personal.readpdf.engine.orNull

private const val WIDTH = 240

/** Small pictures of the pages, drawn when nothing more important is waiting. */
class Thumbnails(private val pdf: OpenPdf, private val queue: DrawQueue) {
    private val pictures = LruCache<Int, Bitmap>(60)

    fun has(page: Int) = pictures.get(page) != null
    fun get(page: Int): Bitmap? = pictures.get(page)

    /** Null if the page can't be drawn. */
    fun forget(page: Int?) { if (page == null) pictures.evictAll() else pictures.remove(page) }

    suspend fun draw(page: Int): Bitmap? = pictures.get(page) ?: orNull("Page $page has no thumbnail") {
        queue.run(Priority.THUMBNAIL) { pdf.draw(page, WIDTH) }.also { pictures.put(page, it) }
    }
}
