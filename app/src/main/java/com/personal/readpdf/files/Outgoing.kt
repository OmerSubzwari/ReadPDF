package com.personal.readpdf.files

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.system.ErrnoException
import android.system.Os
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.UUID

private const val TAG = "Outgoing"

enum class SaveResult { SAVED, NO_SPACE, FAILED }

/** PDFs that leave the app: copies saved to a place the user picked, and copies lent to other apps. */
class Outgoing(private val context: Context) {
    private val resolver = context.contentResolver
    private val shared = File(context.cacheDir, "shared")

    /** Writes [from] to [to]. If that fails, the unfinished file is deleted, but not an older one that wasn't touched yet. */
    suspend fun saveCopy(from: ReadableFile, to: Uri): SaveResult = withContext(Dispatchers.IO) {
        var started = false
        try {
            if (isSameFile(from, to)) return@withContext SaveResult.SAVED // it would be emptied before it is read
            from.stream().use { input ->
                output(to).use {
                    started = true
                    input.copyTo(it)
                }
            }
            if (isIdentical(from, to)) return@withContext SaveResult.SAVED
            Log.w(TAG, "The copy is different")
        } catch (e: Exception) { // storage apps throw all kinds of things
            Log.w(TAG, "The copy failed", e)
            if (started || isEmpty(to)) delete(to)
            return@withContext if (e.isNoSpace()) SaveResult.NO_SPACE else SaveResult.FAILED
        }
        delete(to)
        SaveResult.FAILED
    }

    /** A place for a file that is only needed for a moment. */
    fun newPartial() = File(shared.apply { mkdirs() }, "${UUID.randomUUID()}.partial")

    /** An empty folder for files that will be shared. */
    fun newFolder() = File(shared, UUID.randomUUID().toString()).apply { mkdirs() }

    /** The address of a file in such a folder. */
    fun uriOf(file: File): Uri = FileProvider.getUriForFile(context, "${context.packageName}.shared", file)

    fun nameOf(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            val column = it.getColumnIndex(OpenableColumns.DISPLAY_NAME) // some apps give more columns than asked for
            if (it.moveToFirst() && column >= 0) it.getString(column) else null
        }
    }.getOrNull()

    /** Removes a new file that nothing was written to. */
    suspend fun deleteIfEmpty(uri: Uri) = withContext(Dispatchers.IO) { if (isEmpty(uri)) delete(uri) }

    /** An address that another app can read once it is given access. Throws [NoSpace] or [FileUnavailable]. */
    suspend fun shareUri(from: ReadableFile): Uri = withContext(Dispatchers.IO) {
        val folder = File(shared, from.fingerprint).apply { mkdirs() }
        val copy = File(folder, from.name)
        if (copy.length() != from.size || !copy.setLastModified(System.currentTimeMillis())) {
            if (from.size > shared.usableSpace) throw NoSpace()
            val partial = newPartial()
            try {
                from.stream().use { input -> partial.outputStream().use { input.copyTo(it) } }
                if (!partial.renameTo(copy)) throw IOException("Can't keep the copy")
            } catch (e: IOException) {
                throw if (e.isNoSpace()) NoSpace() else FileUnavailable(e)
            } catch (e: SecurityException) {
                throw FileUnavailable(e)
            } finally {
                partial.delete()
            }
        }
        uriOf(copy)
    }

    /** A small text file for another app. Throws [NoSpace] or [FileUnavailable]. */
    suspend fun shareText(name: String, text: String): Uri = withContext(Dispatchers.IO) {
        val file = File(newFolder(), name)
        try {
            file.writeText(text)
        } catch (e: IOException) {
            throw if (e.isNoSpace()) NoSpace() else FileUnavailable(e)
        }
        uriOf(file)
    }

    /** Call when the app starts. By then the other apps have made their own copies. */
    fun removeOldShared() {
        val limit = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        shared.walkBottomUp().forEach { file ->
            if (file.isFile && file.lastModified() < limit) file.delete()
            if (file.isDirectory && file.list().isNullOrEmpty()) file.delete()
        }
    }

    private fun ReadableFile.stream(): InputStream = ParcelFileDescriptor.AutoCloseInputStream(open())

    private fun output(to: Uri) = resolver.openOutputStream(to, "wt") ?: throw IOException("Can't write there")

    private fun isEmpty(uri: Uri) = runCatching { resolver.openFileDescriptor(uri, "r")?.use { it.statSize == 0L } }.getOrNull() ?: false

    private fun isSameFile(from: ReadableFile, to: Uri): Boolean = try {
        from.open().use { a ->
            resolver.openFileDescriptor(to, "r")?.use { b ->
                val (one, other) = Os.fstat(a.fileDescriptor) to Os.fstat(b.fileDescriptor)
                one.st_ino == other.st_ino && one.st_dev == other.st_dev
            } ?: false
        }
    } catch (_: IOException) {
        false // a new file that can't be read yet
    } catch (_: FileUnavailable) {
        false
    } catch (_: ErrnoException) {
        false
    }

    private fun isIdentical(from: ReadableFile, to: Uri): Boolean = from.stream().buffered().use { a ->
        val copy = resolver.openInputStream(to) ?: throw IOException("Can't read the copy")
        copy.buffered().use { b ->
            val (partA, partB) = ByteArray(256 * 1024) to ByteArray(256 * 1024)
            while (true) {
                val count = a.readFully(partA)
                if (b.readFully(partB) != count || !partA.contentEquals(partB)) return false
                if (count < partA.size) return true
            }
            @Suppress("UNREACHABLE_CODE") false
        }
    }

    /** Fills the whole buffer unless the file ends. */
    private fun InputStream.readFully(into: ByteArray): Int {
        var filled = 0
        while (filled < into.size) {
            val count = read(into, filled, into.size - filled)
            if (count < 0) break
            filled += count
        }
        return filled
    }

    private fun delete(uri: Uri) = try {
        DocumentsContract.deleteDocument(resolver, uri)
    } catch (e: Exception) {
        Log.w(TAG, "The unfinished copy can't be deleted", e)
    }
}

/** Lets the app that the user picks read the file, but not change it. */
fun shareIntent(uri: Uri, type: String): Intent = shareIntent(listOf(uri), type)

fun shareIntent(uris: List<Uri>, type: String): Intent = Intent(if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE)
    .setType(type)
    .apply { if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris[0]) else putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris)) }
    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    .apply { clipData = ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } } }
