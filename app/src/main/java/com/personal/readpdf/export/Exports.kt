package com.personal.readpdf.export

import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.personal.readpdf.App
import com.personal.readpdf.R
import com.personal.readpdf.engine.EngineFailure
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace
import com.personal.readpdf.files.ReadableFile
import com.personal.readpdf.files.SaveResult
import com.personal.readpdf.files.handle
import com.personal.readpdf.files.isNoSpace
import com.personal.readpdf.reader.ReadingSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

enum class ExportKind(val ending: String, val type: String) {
    WORD("docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    IMAGES("jpg", "image/jpeg"),
    TEXT("txt", "text/plain"),
}

/** [pages] are counted from 0. */
class ExportChoice(val kind: ExportKind, val pages: List<Int>, png: Boolean = false) {
    val ending = if (kind == ExportKind.IMAGES && png) "png" else kind.ending
    val type = if (kind == ExportKind.IMAGES && png) "image/png" else kind.type
    val isPng = png
}

/** How an export ended. [Saved.unread] pages were left out because they can't be read. */
sealed interface Outcome {
    data class Saved(val name: String, val unread: Int) : Outcome
    data class SavedPictures(val count: Int, val unread: Int) : Outcome
    /** For Android's share menu. */
    data class Ready(val uris: List<Uri>, val type: String, val unread: Int) : Outcome
    enum class Problem : Outcome { NO_TEXT, NO_SPACE, UNREADABLE, FAILED }
}

/** Runs one export at a time. After Cancel or a problem nothing of it is left. */
class Exports(private val app: App, private val scope: CoroutineScope) {
    /** [page] of [pages] is being worked on. With [isSaving] everything is made and it is too late to cancel. */
    class Running(val kind: ExportKind, val page: Int, val pages: Int, val isSaving: Boolean = false)

    var running by mutableStateOf<Running?>(null)
        private set
    val outcomes = Channel<Outcome>(Channel.UNLIMITED)
    private var job: Job? = null

    /** Saves a document to the place [to], or pictures to the gallery. */
    fun save(session: ReadingSession, choice: ExportChoice, to: Uri?) = start(choice) { work ->
        if (choice.kind != ExportKind.IMAGES) saveDocument(session, choice, checkNotNull(to), work)
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) savePictures(session, choice, work)
        else error("There is no gallery for pictures")
    }

    fun share(session: ReadingSession, choice: ExportChoice) = start(choice) { work ->
        val folder = app.outgoing.newFolder()
        try {
            val files = mutableListOf<File>()
            val unread = work.export(session) { exporter ->
                if (choice.kind == ExportKind.IMAGES) exporter.drawPages(choice.pages, choice.isPng) { page, write ->
                    files += File(folder, nameOf(session, choice, page)).also { it.outputStream().use(write) }
                } else files += File(folder, nameOf(session, choice)).also { exporter.writeDocument(choice.kind, choice.pages, it) }
            }
            Outcome.Ready(files.map(app.outgoing::uriOf), choice.type, unread)
        } catch (e: Exception) {
            withContext(NonCancellable + Dispatchers.IO) { folder.deleteRecursively() }
            throw e
        }
    }

    fun cancel() {
        if (running?.isSaving != true) job?.cancel()
    }

    /** Waits until the last one is over and has cleaned up. */
    suspend fun finished() = job?.join()

    fun nameOf(session: ReadingSession, choice: ExportChoice, page: Int? = null): String {
        val name = session.file.name.let { if (it.endsWith(".pdf", ignoreCase = true)) it.dropLast(4) else it }
        return (if (page == null) name else app.getString(R.string.export_page_name, name, page + 1)) + "." + choice.ending
    }

    private suspend fun saveDocument(session: ReadingSession, choice: ExportChoice, to: Uri, work: Work): Outcome {
        val folder = app.outgoing.newFolder()
        var asked = false
        try {
            val file = File(folder, nameOf(session, choice))
            val unread = work.export(session) { it.writeDocument(choice.kind, choice.pages, file) }
            work.saving()
            asked = true
            return withContext(NonCancellable) {
                when (app.outgoing.saveCopy(ReadableFile(Uri.EMPTY, file.name, file.length(), "") { file.handle() }, to)) {
                    SaveResult.SAVED -> Outcome.Saved(app.outgoing.nameOf(to) ?: file.name, unread)
                    SaveResult.NO_SPACE -> Outcome.Problem.NO_SPACE
                    SaveResult.FAILED -> Outcome.Problem.FAILED
                }
            }
        } finally {
            withContext(NonCancellable) {
                if (!asked) app.outgoing.deleteIfEmpty(to)
                withContext(Dispatchers.IO) { folder.deleteRecursively() }
            }
        }
    }

    @androidx.annotation.RequiresApi(Build.VERSION_CODES.Q)
    private suspend fun savePictures(session: ReadingSession, choice: ExportChoice, work: Work): Outcome {
        val gallery = Gallery(app.contentResolver)
        try {
            var count = 0
            val unread = work.export(session) { exporter ->
                exporter.drawPages(choice.pages, choice.isPng) { page, write ->
                    gallery.add(nameOf(session, choice, page), choice.type, write)
                    count++
                }
            }
            work.saving()
            withContext(NonCancellable + Dispatchers.IO) { gallery.show() }
            return Outcome.SavedPictures(count, unread)
        } finally {
            withContext(NonCancellable + Dispatchers.IO) { gallery.removeUnfinished() }
        }
    }

    private fun start(choice: ExportChoice, block: suspend (Work) -> Outcome) {
        if (running != null) return
        running = Running(choice.kind, 1, choice.pages.size)
        job = scope.launch {
            try {
                val outcome = try {
                    block(Work(choice))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: NoText) {
                    Outcome.Problem.NO_TEXT
                } catch (_: NoSpace) {
                    Outcome.Problem.NO_SPACE
                } catch (e: FileUnavailable) {
                    problem(e, Outcome.Problem.UNREADABLE)
                } catch (e: EngineFailure) {
                    problem(e, Outcome.Problem.UNREADABLE)
                } catch (e: Exception) { // the disk, the gallery and storage apps all fail in their own ways
                    problem(e, Outcome.Problem.FAILED)
                }
                outcomes.send(outcome)
            } finally {
                running = null
            }
        }
    }

    private fun problem(e: Exception, usual: Outcome.Problem): Outcome {
        Log.w("Exports", "The export failed", e)
        return if (e.isNoSpace()) Outcome.Problem.NO_SPACE else usual
    }

    private inner class Work(private val choice: ExportChoice) {
        /** Uses a copy of the PDF as it is now, with changes that aren't saved. Gives the number of pages that can't be read. */
        suspend fun export(session: ReadingSession, use: suspend (Exporter) -> Unit): Int {
            val folder = File(app.pages, UUID.randomUUID().toString())
            try {
                return session.withCopy { copy ->
                    val exporter = Exporter(copy, folder) { page -> running = Running(choice.kind, page, choice.pages.size) }
                    use(exporter)
                    exporter.unread
                }
            } finally {
                withContext(NonCancellable + Dispatchers.IO) { folder.deleteRecursively() }
            }
        }

        fun saving() {
            running = Running(choice.kind, choice.pages.size, choice.pages.size, isSaving = true)
        }
    }
}
