package com.personal.readpdf.files

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.security.MessageDigest
import kotlin.math.min

private const val PART = 64 * 1024

/**
 * Recognises a file by its size and its first and last 64 KB, so a reading position survives moving the file
 * or downloading it again. [readAt] fills the whole buffer from that place in the file.
 */
fun fingerprint(size: Long, readAt: (Long, ByteArray) -> Unit): String {
    val digest = MessageDigest.getInstance("SHA-256")
    digest.update(ByteBuffer.allocate(8).putLong(size).array())
    val part = ByteArray(min(size, PART.toLong()).toInt())
    for (start in listOf(0, size - part.size)) {
        readAt(start, part)
        digest.update(part)
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

/** The name another app gave a file, without folders or odd characters, always ending in .pdf. */
fun safeName(name: String?): String {
    val clean = name.orEmpty().substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.trim()
    if (clean.all { it == '.' }) return "document.pdf"
    val base = if (clean.endsWith(".pdf", ignoreCase = true)) clean.dropLast(4) else clean
    val ending = if (base.length < clean.length) clean.takeLast(4) else ".pdf"
    return base.take(116) + ending
}

fun File.fingerprint(): String = RandomAccessFile(this, "r").use { file ->
    fingerprint(file.length()) { at, bytes ->
        file.seek(at)
        file.readFully(bytes)
    }
}
