package com.personal.readpdf.pages

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.net.Uri
import android.util.Log
import com.personal.readpdf.R
import com.personal.readpdf.files.isNoSpace
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.coroutines.coroutineContext

private const val QUALITY = 90

/**
 * Makes a PDF with a page for each photo. Gives the number of photos that couldn't be read, and throws [CantAdd] if that
 * is all of them. The photos are written anew, so where they were taken doesn't end up in the PDF.
 */
suspend fun writePhotos(photos: List<Uri>, resolver: ContentResolver, to: OutputStream): Int {
    val pdf = PhotoPdf(to.buffered())
    var failed = 0
    for (photo in photos) {
        coroutineContext.ensureActive()
        val picture = try {
            read(photo, resolver)
        } catch (e: Exception) { // damaged, of a kind that Android doesn't know, or not there any more
            if (e.isNoSpace()) throw e
            Log.w("Photos", "A photo can't be read", e)
            failed++
            continue
        }
        val jpeg = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        pdf.add(jpeg, picture.width, picture.height)
        picture.recycle()
    }
    if (failed == photos.size) throw CantAdd(R.string.add_photos_unreadable)
    pdf.finish()
    return failed
}

/** The right way up, not larger than needed, and on white where it is see-through. */
private fun read(photo: Uri, resolver: ContentResolver): Bitmap =
    ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, photo)) { decoder, info, _ ->
        val (width, height) = photoSize(info.size.width, info.size.height)
        decoder.setTargetSize(width, height)
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setPostProcessor { canvas ->
            canvas.drawColor(Color.WHITE, PorterDuff.Mode.DST_OVER)
            PixelFormat.OPAQUE
        }
    }
