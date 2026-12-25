package com.personal.readpdf.home

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Small pictures of the first pages of PDFs that were opened. Never of ones that need a password. */
class Covers(private val folder: File) {
    private fun file(fingerprint: String) = File(folder, "$fingerprint.jpg")

    fun has(fingerprint: String) = file(fingerprint).exists()

    suspend fun save(fingerprint: String, picture: Bitmap) = withContext(Dispatchers.IO) {
        folder.mkdirs()
        val partial = File(folder, "$fingerprint.partial")
        val done = runCatching { partial.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) } && partial.renameTo(file(fingerprint)) }
        if (done.getOrDefault(false) == false) partial.delete() // Home then shows a plain page
    }

    suspend fun load(fingerprint: String): Bitmap? = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file(fingerprint).path) }

    fun delete(fingerprint: String) {
        file(fingerprint).delete()
    }

    fun rename(old: String, new: String) {
        file(old).renameTo(file(new))
    }

    /** Call when the app starts. */
    fun keepOnly(fingerprints: Set<String>) {
        folder.listFiles()?.filter { it.nameWithoutExtension !in fingerprints }?.forEach { it.delete() }
    }
}
