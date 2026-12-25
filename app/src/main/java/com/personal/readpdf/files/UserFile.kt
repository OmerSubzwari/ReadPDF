package com.personal.readpdf.files

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

/** A file that the user picked or that another app sent, for [SafeSaver]. */
class UserFile(private val resolver: ContentResolver, private val uri: Uri) : SaveTarget {
    override val id = uri.toString()
    override fun openRead(): InputStream = resolver.openInputStream(uri) ?: throw FileNotFoundException()
    override fun openWrite(): OutputStream =
        android.os.ParcelFileDescriptor.AutoCloseOutputStream(resolver.openFileDescriptor(uri, "wt") ?: throw FileNotFoundException())
}

/** Where "Recent" in Android's file picker gets its files. Since Android 13 they can be written, but it never says so. */
private const val MEDIA = "com.android.providers.media.documents"

/** Whether the file can be replaced. Files from chat apps, for example, are only lent for reading. */
fun mayWrite(context: Context, uri: Uri): Boolean = try {
    context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED &&
        (!DocumentsContract.isDocumentUri(context, uri) || supportsWriting(context, uri) || uri.authority == MEDIA && opensForWriting(context, uri))
} catch (_: RuntimeException) { // the other app has a problem of its own
    false
}

private fun supportsWriting(context: Context, uri: Uri) =
    context.contentResolver.query(uri, arrayOf(Document.COLUMN_FLAGS), null, null, null)?.use {
        it.moveToFirst() && it.getInt(it.getColumnIndexOrThrow(Document.COLUMN_FLAGS)) and Document.FLAG_SUPPORTS_WRITE != 0
    } ?: false

/** Changes nothing: "rw" doesn't empty the file. Before Android 13 it throws. */
private fun opensForWriting(context: Context, uri: Uri) = try {
    context.contentResolver.openFileDescriptor(uri, "rw")?.use { true } ?: false
} catch (_: FileNotFoundException) {
    false
}
