package com.personal.readpdf

import android.content.ContentProvider
import android.content.ContentValues
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException
import kotlin.concurrent.thread

/** Acts like another app that hands us a file. Tests set the fields below. */
class TestProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, order: String?) =
        error?.let { throw it } ?: MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)).apply { addRow(arrayOf<Any?>(name, size)) }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        // For trying the app by hand: .../files/scan.pdf is that file in the app's own folder, .../slow/scan.pdf arrives slowly
        val byHand = File(context!!.filesDir, uri.lastPathSegment!!).takeIf { uri.pathSegments.size == 2 }
        val slow = uri.pathSegments.first() == "slow"
        val source = byHand ?: file ?: throw FileNotFoundException("deleted")
        if (!asPipe && !slow) return ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY)
        val (from, to) = ParcelFileDescriptor.createPipe()
        // Not openPipeHelper: test tools wait until its thread pool is idle
        thread {
            runCatching { // the reader may stop early
                ParcelFileDescriptor.AutoCloseOutputStream(to).use { output ->
                    source.inputStream().use { input ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            Thread.sleep(if (slow) 50 else delayPerPart)
                        }
                    }
                }
            }
        }
        return from
    }

    override fun getType(uri: Uri) = "application/pdf"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, selection: String?, args: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, args: Array<out String>?) = 0

    companion object {
        val uri: Uri = Uri.parse("content://com.personal.readpdf.testprovider/file")
        @Volatile var file: File? = null
        @Volatile var name: String? = "Shared.pdf"
        @Volatile var size: Long? = null
        @Volatile var asPipe = false
        @Volatile var error: RuntimeException? = null
        @Volatile var delayPerPart = 0L

        fun give(file: File?, name: String? = "Shared.pdf", size: Long? = file?.length(), asPipe: Boolean = false, delayPerPart: Long = 0) {
            this.file = file
            this.error = null
            this.name = name
            this.size = size
            this.asPipe = asPipe
            this.delayPerPart = delayPerPart
        }
    }
}
