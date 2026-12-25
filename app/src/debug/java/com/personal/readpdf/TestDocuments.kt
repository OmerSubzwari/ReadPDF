package com.personal.readpdf

import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileNotFoundException

/**
 * A storage app with real files in this app's "testdocuments" folder. Writing to a file called full.pdf fails
 * as if the phone had no space left, and to broken.pdf as if the storage broke. A folder called Slow only answers
 * when [slow] is counted down.
 */
class TestDocuments : DocumentsProvider() {
    override fun onCreate() = true

    private fun file(id: String) = File(folder(context!!), id.removePrefix("/")).also { if (!it.exists()) throw FileNotFoundException(id) }
    private fun id(file: File) = "/" + file.relativeTo(folder(context!!)).path

    override fun queryRoots(projection: Array<out String>?): Cursor =
        MatrixCursor(arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_DOCUMENT_ID, Root.COLUMN_TITLE, Root.COLUMN_FLAGS, Root.COLUMN_ICON))
            .apply { addRow(arrayOf<Any>("test", "/", "Test files", Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD, R.mipmap.ic_launcher)) }

    private fun cursor(files: List<File>) = MatrixCursor(
        arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS),
    ).apply {
        for (file in files) {
            val type = if (file.isDirectory) Document.MIME_TYPE_DIR else MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension) ?: "application/octet-stream"
            val flags = if (file.isDirectory) Document.FLAG_DIR_SUPPORTS_CREATE else Document.FLAG_SUPPORTS_WRITE or Document.FLAG_SUPPORTS_DELETE
            addRow(arrayOf<Any>(id(file), file.name.ifEmpty { "Test files" }, type, file.length(), file.lastModified(), flags))
        }
    }

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor = cursor(listOf(file(documentId)))

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        if (parentDocumentId.endsWith("/Slow")) slow.await()
        return cursor(file(parentDocumentId).listFiles().orEmpty().toList())
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String) = documentId.startsWith(parentDocumentId)

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String =
        id(File(file(parentDocumentId), displayName).also { it.createNewFile() })

    override fun deleteDocument(documentId: String) {
        file(documentId).delete()
    }

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val file = file(documentId)
        opened += file.name
        val error = when (file.nameWithoutExtension) { "full" -> OsConstants.ENOSPC; "broken" -> OsConstants.EIO; else -> null }
        if (error == null || !mode.contains("w")) return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        val thread = HandlerThread("failing storage").apply { start() }
        return context!!.getSystemService(StorageManager::class.java).openProxyFileDescriptor(
            ParcelFileDescriptor.MODE_WRITE_ONLY,
            object : ProxyFileDescriptorCallback() {
                override fun onGetSize() = 0L
                override fun onWrite(offset: Long, size: Int, data: ByteArray): Int = if (offset < 10_000) size else throw ErrnoException("write", error)
                override fun onRelease() { thread.quitSafely() }
            },
            Handler(thread.looper),
        )
    }

    companion object {
        private const val AUTHORITY = "com.personal.readpdf.testdocuments"
        /** The names of all files that were opened. */
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()

        @Volatile var slow = java.util.concurrent.CountDownLatch(0)

        fun folder(context: Context) = File(context.filesDir, "testdocuments").apply { mkdirs() }
        fun uri(name: String): Uri = DocumentsContract.buildDocumentUri(AUTHORITY, "/$name")
        fun folderUri(name: String = ""): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "/$name")
    }
}
