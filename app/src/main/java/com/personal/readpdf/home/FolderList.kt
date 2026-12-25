package com.personal.readpdf.home

import android.content.Context
import android.database.Cursor
import android.graphics.Bitmap
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.util.LruCache
import com.personal.readpdf.engine.EngineClient
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.OpenResult
import com.personal.readpdf.engine.orNull
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.isOnPhone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** [size] is null if the storage app doesn't know it. */
class FolderItem(val uri: Uri, val name: String, val isFolder: Boolean, val size: Long?)

/** Names a file or folder the same way, however it was picked. */
fun Uri.documentKey(): String = try {
    "$authority/${DocumentsContract.getDocumentId(this)}"
} catch (_: IllegalArgumentException) {
    toString()
}

/** Looks into the folders that the user picked. */
class FolderList(private val context: Context) {
    private val resolver = context.contentResolver

    /** A storage app may never answer, and then leaving the screen must still work. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** The subfolders and PDFs in a picked folder or one of its subfolders. Throws [FileUnavailable]. */
    suspend fun list(folder: Uri): List<FolderItem> = background.async {
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, id(folder))
        val items = mutableListOf<FolderItem>()
        try {
            resolver.query(children, columns, null, null, null)?.use { row ->
                while (row.moveToNext()) {
                    val id = row.text(Document.COLUMN_DOCUMENT_ID) ?: continue
                    val name = row.text(Document.COLUMN_DISPLAY_NAME).orEmpty()
                    val type = row.text(Document.COLUMN_MIME_TYPE)
                    val isFolder = type == Document.MIME_TYPE_DIR
                    if (!isFolder && type != "application/pdf" && !name.endsWith(".pdf", ignoreCase = true)) continue
                    items += FolderItem(DocumentsContract.buildDocumentUriUsingTree(folder, id), name, isFolder, row.text(Document.COLUMN_SIZE)?.toLongOrNull())
                }
            } ?: throw FileUnavailable()
        } catch (e: RuntimeException) { // no access any more, or the folder is gone
            throw FileUnavailable(e)
        }
        items.sortedWith(compareBy<FolderItem> { !it.isFolder }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
    }.await()

    suspend fun name(folder: Uri): String = background.async {
        val document = DocumentsContract.buildDocumentUriUsingTree(folder, id(folder))
        val name = runCatching {
            resolver.query(document, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.text(Document.COLUMN_DISPLAY_NAME) else null }
        }.getOrNull()
        name ?: nameFromAddress(folder)
    }.await()

    /** Good enough while the real name isn't known, or if the folder is gone. */
    fun nameFromAddress(folder: Uri) = id(folder).trimEnd('/').substringAfterLast('/').substringAfterLast(':').ifEmpty { "/" }

    /** Storage apps can leave columns out, or give more than was asked for. */
    private fun Cursor.text(column: String): String? = getColumnIndex(column).takeIf { it >= 0 }?.let(::getString)

    private fun id(folder: Uri): String =
        if (DocumentsContract.isDocumentUri(context, folder)) DocumentsContract.getDocumentId(folder) else DocumentsContract.getTreeDocumentId(folder)
}

/** What a PDF looks like in a list. */
sealed interface Preview {
    class Picture(val firstPage: Bitmap) : Preview
    data object Locked : Preview
}

/** First pages of PDFs that were never opened. They are only kept in memory. */
class FolderPictures(context: Context, private val engine: EngineClient, private val isOnPhone: (Uri) -> Boolean = Uri::isOnPhone) {
    private val resolver = context.contentResolver
    private val pictures = LruCache<Uri, Preview>(60)
    private val failed = mutableSetOf<Uri>()
    private val oneAtATime = Mutex()

    /** Null if there is no picture. Cloud files aren't downloaded just for that, and a file that failed isn't tried again. */
    suspend fun draw(uri: Uri): Preview? {
        pictures.get(uri)?.let { return it }
        if (!isOnPhone(uri)) return null
        return oneAtATime.withLock {
            if (uri in failed) return null
            val picture = orNull("No picture") {
                val open = { resolver.openFileDescriptor(uri, "r") ?: throw FileUnavailable() }
                when (val result = OpenPdf.open(engine, open, password = null)) {
                    is OpenResult.Opened -> try {
                        Preview.Picture(result.pdf.draw(0, WIDTH))
                    } finally {
                        result.pdf.close()
                    }
                    OpenResult.NeedsPassword -> Preview.Locked
                    OpenResult.Damaged, OpenResult.EngineFailed -> null
                }
            }
            if (picture != null) pictures.put(uri, picture) else failed += uri
            picture
        }
    }

    private companion object {
        const val WIDTH = 240
    }
}
