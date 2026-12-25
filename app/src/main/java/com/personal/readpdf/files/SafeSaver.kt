package com.personal.readpdf.files

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.SyncFailedException
import java.security.MessageDigest

/** A file of the user, wherever it is. */
interface SaveTarget {
    val id: String
    fun openRead(): InputStream
    /** Empties the file first, if the storage app does what Android asks of it. */
    fun openWrite(): OutputStream
}

/** The moments at which a save can be cut off, for the tests. */
enum class Step { BACKED_UP, JOURNAL_WRITTEN, HALF_WRITTEN, WRITTEN, VERIFIED }

enum class Saving {
    SAVED,
    /** Another app changed the file since it was opened. Nothing was written. */
    CHANGED_ELSEWHERE,
    /** The user's file is as it was. */
    NO_SPACE, FAILED,
    /** The old file couldn't be put back either; that happens as soon as it can be reached again. */
    INTERRUPTED,
}

/**
 * Overwrites a file of the user without risking it. Android can't swap a picked file in one step, so the old
 * one is copied first and a journal says that a save is under way. If the app ends in between, [recover]
 * finishes or undoes the save. Each file has its own folder, so one that can't be reached doesn't block others.
 */
class SafeSaver(private val folder: File, private val onStep: (Step) -> Unit = {}) {
    private class Paths(val folder: File) {
        val backup = File(folder, "backup.pdf")
        /** What was being written, if the save couldn't be repaired at once: by then the original of it can be gone. */
        val new = File(folder, "new.pdf")
        val journal = File(folder, "journal.json")
        val newJournal = File(folder, "journal.json.new")

        /** The journal goes first: a backup without a journal is just a leftover. */
        fun cleanUp() {
            journal.delete()
            newJournal.delete()
            backup.delete()
            folder.listFiles()?.forEach { it.delete() }
            folder.delete()
        }
    }

    /** [new] must not change during the save. [openedSha256] is what the file was when it was opened. */
    fun save(target: SaveTarget, new: File, openedSha256: String): Saving {
        val paths = Paths(File(folder, sha256(target.id.byteInputStream()).take(32)))
        // The backup can be the only good copy of the file, so it is never replaced
        if (paths.journal.exists() && !repair(paths, target)) return Saving.INTERRUPTED
        val newSha256: String
        try {
            if (sha256(target.openRead()) != openedSha256) return Saving.CHANGED_ELSEWHERE
            newSha256 = sha256(new.inputStream())
            paths.folder.mkdirs()
            copyAndSync(target.openRead(), paths.backup.outputStream())
            if (sha256(paths.backup.inputStream()) != openedSha256) throw IOException("The backup is different")
            onStep(Step.BACKED_UP)
            val journal = JSONObject().put("id", target.id).put("old", openedSha256).put("new", newSha256).put("newFile", new.path)
            copyAndSync(journal.toString().byteInputStream(), paths.newJournal.outputStream())
            if (!paths.newJournal.renameTo(paths.journal)) throw IOException("Can't write the journal")
        } catch (e: Exception) { // storage apps throw all kinds of things
            paths.cleanUp()
            return failed(e)
        }
        onStep(Step.JOURNAL_WRITTEN)
        try {
            copyAndSync(new.inputStream(), target.openWrite(), halfway = new.length() / 2)
            onStep(Step.WRITTEN)
            if (sha256(target.openRead()) != newSha256) throw IOException("The saved file is different")
        } catch (e: Exception) {
            if (putBack(paths, target, openedSha256)) return failed(e)
            keepNew(paths)
            return Saving.INTERRUPTED
        }
        onStep(Step.VERIFIED)
        paths.cleanUp()
        return Saving.SAVED
    }

    private fun failed(e: Exception) = if (e.isNoSpace()) Saving.NO_SPACE else Saving.FAILED

    /** Call when the app starts, before a PDF is opened. */
    fun recover(target: (id: String) -> SaveTarget) {
        for (folder in folder.listFiles().orEmpty()) {
            val paths = Paths(folder)
            if (!paths.journal.exists()) paths.cleanUp() // nothing of the user's file was touched yet
            else repair(paths, target(JSONObject(paths.journal.readText()).getString("id")))
        }
    }

    /** False if the file can't be reached or it can't be told what happened to it; then everything is kept for another try. */
    private fun repair(paths: Paths, target: SaveTarget): Boolean = tryToRepair(paths, target).also { if (!it) keepNew(paths) }

    private fun keepNew(paths: Paths) {
        val from = newFile(paths)?.takeIf { it != paths.new } ?: return
        val partial = File(paths.folder, "new.pdf.partial")
        try {
            copyAndSync(from.inputStream(), partial.outputStream())
            partial.renameTo(paths.new)
        } catch (_: IOException) { // then the backup stays until the file can be judged without it
            partial.delete()
        }
    }

    /** What the save was writing, or null if that is gone or was changed. */
    private fun newFile(paths: Paths): File? {
        if (paths.new.exists()) return paths.new
        val journal = JSONObject(paths.journal.readText())
        return File(journal.getString("newFile")).takeIf { it.exists() && sha256(it.inputStream()) == journal.getString("new") }
    }

    private fun tryToRepair(paths: Paths, target: SaveTarget): Boolean {
        val journal = JSONObject(paths.journal.readText())
        val old = journal.getString("old")
        val current = try {
            sha256(target.openRead())
        } catch (_: Exception) {
            return false
        }
        if (current != old && current != journal.getString("new")) {
            val new = newFile(paths)
            val isOurs = try {
                isMixOf(target, paths.backup, new) || new != null && isMixOf(target, new, paths.backup)
            } catch (_: Exception) {
                return false
            }
            if (isOurs) return putBack(paths, target, old)
            if (new == null) return false
        }
        paths.cleanUp() // the save had finished or not begun, or another app has written a new file since
        return true
    }

    private fun putBack(paths: Paths, target: SaveTarget, old: String): Boolean = try {
        if (sha256(target.openRead()) != old) {
            copyAndSync(paths.backup.inputStream(), target.openWrite())
            if (sha256(target.openRead()) != old) throw IOException("The file that was put back is different")
        }
        paths.cleanUp()
        true
    } catch (_: Exception) {
        false
    }

    /** True for a file that was being changed from [other] to [first]: the beginning of one, then nothing, zeros or the rest of the other. */
    private fun isMixOf(target: SaveTarget, first: File, other: File?): Boolean = buffered(target.openRead()).use { current ->
        var at = 0L
        var byte = current.read()
        buffered(first.inputStream()).use { while (byte >= 0 && byte == it.read()) { at++; byte = current.read() } }
        if (byte < 0) return true
        if (other == null) return false
        buffered(other.inputStream()).use { rest ->
            rest.skipNBytesCompat(at)
            var zeros = true
            var same = true
            while (byte >= 0 && (zeros || same)) {
                if (byte != 0) zeros = false
                if (byte != rest.read()) same = false
                byte = current.read()
            }
            zeros || same && rest.read() < 0
        }
    }

    private fun buffered(input: InputStream) = BufferedInputStream(input, BUFFER)

    private fun InputStream.skipNBytesCompat(count: Long) {
        var left = count
        while (left > 0) left -= skip(left).also { if (it <= 0) return }
    }

    /** Copies and waits until the data is really on the disk. */
    private fun copyAndSync(input: InputStream, output: OutputStream, halfway: Long = Long.MAX_VALUE) = input.use { from ->
        output.use { to ->
            val buffer = ByteArray(BUFFER)
            var copied = 0L
            while (true) {
                val count = from.read(buffer)
                if (count < 0) break
                to.write(buffer, 0, count)
                if (copied < halfway && copied + count >= halfway) onStep(Step.HALF_WRITTEN)
                copied += count
            }
            to.flush()
            try {
                (to as? FileOutputStream)?.fd?.sync()
            } catch (_: SyncFailedException) { // a pipe to a storage app
            }
        }
    }
}

private const val BUFFER = 64 * 1024

fun sha256(input: InputStream): String {
    val digest = MessageDigest.getInstance("SHA-256")
    input.use {
        val buffer = ByteArray(BUFFER)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
