package com.personal.readpdf.files

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.OsConstants
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import kotlin.coroutines.coroutineContext

/** The file was moved or deleted, or its app doesn't let us read it (any more). */
class FileUnavailable(cause: Throwable? = null) : Exception("The file can't be read", cause)
class NoSpace : Exception("Not enough space on the phone")

/** A PDF that can be read piece by piece. [open] throws an IOException or [FileUnavailable]. */
class ReadableFile(
    val uri: Uri,
    val name: String,
    val size: Long,
    val fingerprint: String,
    val open: () -> ParcelFileDescriptor,
)

/** Whether a PDF from the past can still be opened. */
enum class Access { OK, MOVED, /** The app it came from only lent it for a while. */ ENDED }

/** Android's own file apps, whose files are really on the phone. */
private val ON_PHONE = setOf(
    "com.android.externalstorage.documents",
    "com.android.providers.downloads.documents",
    "com.android.providers.media.documents",
    "media",
)

fun Uri.isOnPhone() = authority in ON_PHONE

fun Throwable.isNoSpace(): Boolean = generateSequence(this) { it.cause }.any { it is NoSpace || it is ErrnoException && it.errno == OsConstants.ENOSPC }

fun File.handle(): ParcelFileDescriptor = ParcelFileDescriptor.open(this, ParcelFileDescriptor.MODE_READ_ONLY)

/** Opens PDFs from any app. Files that may not be on the phone are copied first: reading them in pieces can hang. */
class FileOpener(context: Context) {
    private val resolver = context.contentResolver
    private val copies = File(context.cacheDir, "opened")

    /** Another app may never answer. Its calls run here, so that cancelling always works at once. */
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Throws [FileUnavailable] or [NoSpace]. [onCopy] reports bytes done and, if known, the total. */
    suspend fun open(uri: Uri, onCopy: (done: Long, total: Long?) -> Unit): ReadableFile {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw FileUnavailable()
        val work = background.async {
            try {
                val (name, size) = describe(uri)
                keepAccess(uri)
                val direct = if (uri.isOnPhone()) readDirectly(uri, name) else null
                direct ?: copy(uri, name, size, onCopy)
            } catch (e: IOException) {
                throw if (e.isNoSpace()) NoSpace() else FileUnavailable(e)
            } catch (e: CancellationException) {
                throw e
            } catch (e: RuntimeException) { // no access, or the other app has a problem of its own
                throw FileUnavailable(e)
            }
        }
        try {
            return work.await()
        } finally {
            work.cancel()
        }
    }

    /** The copy made when this file was last opened, if it is still there. */
    suspend fun openCopy(uri: Uri, name: String, fingerprint: String): ReadableFile? = withContext(Dispatchers.IO) {
        val copy = File(copies, "$fingerprint.pdf")
        if (!copy.setLastModified(System.currentTimeMillis())) return@withContext null
        ReadableFile(uri, name, copy.length(), fingerprint) { copy.handle() }
    }

    /** Makes a copy of a file on the phone that another app only lent us, for the time after that. */
    fun keepLent(file: ReadableFile) {
        if (keepsAccess(file.uri) || File(copies, "${file.fingerprint}.pdf").exists()) return
        copies.mkdirs()
        if (file.size > copies.usableSpace / 2) return // it can still be read for now
        try {
            file.open().use { keepCopy(file.uri, it, file.fingerprint) }
        } catch (_: FileUnavailable) {
        }
    }

    /** Whether it is on the phone and Android lets us read it from now on, not only until the app is closed. */
    private fun keepsAccess(uri: Uri) = uri.isOnPhone() && resolver.persistedUriPermissions.any {
        it.isReadPermission && (it.uri == uri || it.uri.isSameFolderAs(uri))
    }

    private fun Uri.isSameFolderAs(file: Uri) = authority == file.authority && DocumentsContract.isTreeUri(this) && DocumentsContract.isTreeUri(file) &&
        DocumentsContract.getTreeDocumentId(this) == DocumentsContract.getTreeDocumentId(file)

    /** Keeps a saved file at hand like one that was just opened, if we may not be able to read it later. */
    fun keepCopy(uri: Uri, saved: ParcelFileDescriptor, fingerprint: String) {
        if (keepsAccess(uri)) return
        copies.mkdirs()
        val partial = File(copies, "${UUID.randomUUID()}.partial")
        try {
            partial.outputStream().use { FileInputStream(saved.fileDescriptor).copyTo(it) }
            if (partial.handle().use { it.fingerprint() } == fingerprint) partial.renameTo(File(copies, "$fingerprint.pdf"))
        } catch (_: IOException) { // then it is fetched again next time
        } finally {
            partial.delete()
        }
    }

    /** [Access.OK] if there is a copy, and also if the other app doesn't answer in time. */
    suspend fun access(uri: Uri, fingerprint: String): Access {
        val answer = background.async {
            if (File(copies, "$fingerprint.pdf").exists()) return@async Access.OK
            try {
                val found = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { it.moveToFirst() } ?: false
                if (found) Access.OK else Access.MOVED
            } catch (_: SecurityException) {
                Access.ENDED
            } catch (_: RuntimeException) { // some apps throw this for files they no longer know
                Access.MOVED
            }
        }
        return withTimeoutOrNull(3000) { answer.await() } ?: Access.OK
    }

    /** Call when the app starts. The ones that are still [open], by fingerprint, stay. */
    fun removeOldCopies(open: Collection<String>) {
        val limit = System.currentTimeMillis() - 7 * 24 * 60 * 60 * 1000L
        copies.listFiles()?.filter { it.lastModified() < limit && it.nameWithoutExtension !in open }?.forEach { it.delete() }
    }

    private fun describe(uri: Uri): Pair<String, Long?> {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
            if (row.moveToFirst()) {
                val name = row.getColumnIndex(OpenableColumns.DISPLAY_NAME).takeIf { it >= 0 }?.let(row::getString)
                val size = row.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 && !row.isNull(it) }?.let(row::getLong)
                return safeName(name) to size
            }
        }
        return safeName(null) to null
    }

    private fun keepAccess(uri: Uri) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        for (access in listOf(read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION, read)) try {
            return resolver.takePersistableUriPermission(uri, access)
        } catch (_: SecurityException) { // most apps only lend a file for now, or only for reading
        }
    }

    private fun handle(uri: Uri) = try {
        resolver.openFileDescriptor(uri, "r")
    } catch (e: RuntimeException) {
        throw FileUnavailable(e)
    } ?: throw FileUnavailable()

    /** Null if this one can't be read in pieces after all. */
    private fun readDirectly(uri: Uri, name: String): ReadableFile? =
        handle(uri).use { handle ->
            if (handle.statSize < 0) return null
            ReadableFile(uri, name, handle.statSize, handle.fingerprint()) { handle(uri) }
        }

    private suspend fun copy(uri: Uri, name: String, size: Long?, onCopy: (Long, Long?) -> Unit): ReadableFile {
        copies.mkdirs()
        if (size != null && size > copies.usableSpace) throw NoSpace()
        val partial = File(copies, "${UUID.randomUUID()}.partial")
        try {
            ParcelFileDescriptor.AutoCloseInputStream(handle(uri)).use { from ->
                partial.outputStream().use { to ->
                    val buffer = ByteArray(256 * 1024)
                    var done = 0L
                    while (true) {
                        val count = from.read(buffer)
                        coroutineContext.ensureActive()
                        if (count < 0) break
                        to.write(buffer, 0, count)
                        done += count
                        onCopy(done, size)
                    }
                }
            }
            val fingerprint = partial.handle().use { it.fingerprint() }
            val copy = File(copies, "$fingerprint.pdf")
            if (!partial.renameTo(copy)) throw IOException("Can't keep the copy")
            return ReadableFile(uri, name, copy.length(), fingerprint) { copy.handle() }
        } finally {
            partial.delete() // only still there if something went wrong
        }
    }

    private fun ParcelFileDescriptor.fingerprint() = FileInputStream(fileDescriptor).channel.let { channel ->
        fingerprint(statSize) { at, bytes ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) if (channel.read(buffer, at + buffer.position()) < 0) throw IOException("The file ended early")
        }
    }
}
