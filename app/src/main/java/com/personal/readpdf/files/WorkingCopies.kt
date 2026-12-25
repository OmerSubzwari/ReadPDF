package com.personal.readpdf.files

import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * PDFs with changes that the user hasn't saved yet. Each has a folder: base.pdf is the file as it was opened,
 * working.pdf the one with the changes. They are only deleted once the user has saved or discarded them.
 */
class WorkingCopies(private val folder: File) {
    /**
     * The unsaved changes to a PDF with this [fingerprint], or else to an earlier version of the file at [uri].
     * A [lent] file is only known by its fingerprint: some apps lend every PDF under the same address.
     */
    fun find(fingerprint: String?, uri: String, lent: Boolean = false): Edits? {
        val all = folder.listFiles().orEmpty().mapNotNull(::load).filter { it.hasChanges }
        val same = all.find { it.fingerprint == fingerprint } ?: return if (lent) null else all.find { it.uri == uri }
        if (same.uri != uri) same.moved(uri)
        return same
    }

    /** The fingerprints of all PDFs with unsaved changes. */
    fun unsaved(): Set<String> = folder.listFiles().orEmpty().mapNotNull(::load).filter { it.hasChanges }.map { it.fingerprint }.toSet()

    /** Copies the PDF before its first change. Throws an IOException if that fails or it isn't the same file any more. */
    fun start(original: () -> InputStream, fingerprint: String, uri: String, name: String): Edits {
        val place = File(folder, fingerprint)
        val new = File(folder, "$fingerprint.new")
        new.deleteRecursively()
        try {
            new.mkdirs()
            val base = File(new, BASE)
            original().use { from -> base.outputStream().use { from.copyTo(it, 256 * 1024) } }
            if (base.fingerprint() != fingerprint) throw IOException("The file has changed")
            place.deleteRecursively() // without changes, or it would have been found when the PDF was opened
            val sha256 = sha256(base.inputStream())
            if (!new.renameTo(place)) throw IOException("Can't keep the copy")
            return Edits(place, fingerprint, uri, name, sha256).also { it.writeInfo() }
        } finally {
            new.deleteRecursively()
        }
    }

    /** Call when the app starts. Copies without changes are of no use to anyone. */
    fun removeUnchanged() = folder.listFiles().orEmpty().filter { load(it)?.hasChanges != true && !File(it, WORKING).exists() }.forEach { it.deleteRecursively() }

    private fun load(place: File): Edits? = try {
        JSONObject(File(place, INFO).readText()).run { Edits(place, getString("fingerprint"), getString("uri"), getString("name"), getString("sha256"), optString("before").ifEmpty { null }) }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    }

    private companion object {
        const val BASE = "base.pdf"
        const val WORKING = "working.pdf"
        const val INFO = "info.json"
    }

    /** One PDF with changes. [originalSha256] is what the user's file must be for a save to be safe. */
    class Edits internal constructor(private var place: File, fingerprint: String, uri: String, val name: String, originalSha256: String, before: String? = null) {
        var fingerprint = fingerprint
            private set
        var uri = uri
            private set
        var originalSha256 = originalSha256
            private set

        /** What the library knew of the PDF before its pages were moved, for when the changes are discarded. */
        var before = before
            private set

        private val base get() = File(place, BASE)
        private val working get() = File(place, WORKING)
        val hasChanges get() = working.exists()
        val file get() = if (hasChanges) working else base
        /** The user's file without the changes. */
        val original get() = base

        /** Replaces the working copy with what [write] puts into a new file. If that fails, the last one stays. */
        suspend fun write(write: suspend (File) -> Unit) {
            val new = File(place, "$WORKING.new")
            try {
                write(new)
                RandomAccessFile(new, "rw").use { it.fd.sync() }
                move(new, working)
            } finally {
                new.delete()
            }
        }

        fun remember(before: String) {
            this.before = before
            writeInfo()
        }

        /** The user undid everything. */
        fun takeBack() {
            working.delete()
            before = null
            writeInfo()
        }

        /** The user's file is now the same as the working copy. */
        fun saved() {
            before = null
            originalSha256 = sha256(working.inputStream())
            fingerprint = working.fingerprint()
            move(working, base)
            val new = File(place.parentFile, fingerprint)
            if (new != place) {
                new.deleteRecursively()
                if (place.renameTo(new)) place = new
            }
            writeInfo()
        }

        /** True if the file with this fingerprint already has the changes. */
        fun isSavedAs(fingerprint: String) = hasChanges && working.fingerprint() == fingerprint

        fun discard() { place.deleteRecursively() }

        internal fun moved(uri: String) {
            this.uri = uri
            writeInfo()
        }

        internal fun writeInfo() {
            val new = File(place, "$INFO.new")
            new.outputStream().use {
                it.write(JSONObject().put("fingerprint", fingerprint).put("uri", uri).put("name", name).put("sha256", originalSha256).put("before", before).toString().toByteArray())
                it.fd.sync()
            }
            move(new, File(place, INFO))
        }

        private fun move(from: File, to: File) {
            Files.move(from.toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }
    }
}
