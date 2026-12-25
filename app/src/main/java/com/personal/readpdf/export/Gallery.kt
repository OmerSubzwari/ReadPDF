package com.personal.readpdf.export

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import androidx.annotation.RequiresApi
import java.io.IOException
import java.io.OutputStream

/** Puts pictures into an album of the phone's gallery. Nobody else sees them until all are there. */
@RequiresApi(Build.VERSION_CODES.Q)
class Gallery(private val resolver: ContentResolver) {
    private val added = mutableListOf<Uri>()

    fun add(name: String, type: String, write: (OutputStream) -> Unit) {
        val about = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, type)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/ReadPDF")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val place = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), about) ?: throw IOException("The gallery takes no picture")
        added += place
        (resolver.openOutputStream(place) ?: throw IOException("Can't write to the gallery")).use(write)
    }

    fun show() {
        val finished = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        added.forEach { resolver.update(it, finished, null, null) }
        added.clear()
    }

    /** Takes back what isn't shown yet. */
    fun removeUnfinished() {
        for (place in added) runCatching { resolver.delete(place, null, null) }.onFailure { Log.w("Gallery", "A picture can't be removed", it) }
        added.clear()
    }

    companion object {
        /** Before Android 10 it needs a permission for all of the phone's files, which this app doesn't ask for. */
        val isAvailable = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    }
}
