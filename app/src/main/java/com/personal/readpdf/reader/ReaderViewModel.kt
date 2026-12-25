package com.personal.readpdf.reader

import android.app.Application
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.personal.readpdf.App
import com.personal.readpdf.aloud.AloudService
import com.personal.readpdf.R
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.OpenResult
import com.personal.readpdf.export.Exports
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace
import com.personal.readpdf.files.ReadableFile
import com.personal.readpdf.files.SaveResult
import com.personal.readpdf.files.Saving
import com.personal.readpdf.files.UserFile
import com.personal.readpdf.files.WorkingCopies
import com.personal.readpdf.files.handle
import com.personal.readpdf.files.isNoSpace
import com.personal.readpdf.files.isOnPhone
import com.personal.readpdf.library.Highlight
import com.personal.readpdf.library.LibraryData
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.library.Settings
import com.personal.readpdf.pages.CantAdd
import com.personal.readpdf.pages.PageEditor
import com.personal.readpdf.pages.PlacedPage
import com.personal.readpdf.tabs.OpenPdfs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.util.UUID

enum class Problem { DAMAGED, UNAVAILABLE, NO_SPACE, ENGINE }

sealed interface ReaderState {
    data object Closed : ReaderState
    /** [copied] and [total] are bytes; null if nothing is being copied or the size isn't known. */
    data class Opening(val copied: Long? = null, val total: Long? = null) : ReaderState
    data class NeedsPassword(val wrong: Boolean) : ReaderState
    data class Failed(val problem: Problem) : ReaderState
    class Reading(val session: ReadingSession) : ReaderState
    /** Pages of photos and other PDFs that will become a new one. */
    class NewPdf(val editor: PageEditor) : ReaderState
}

/** Opens a PDF and keeps it open. The saved state lets it open again after Android ended the app. */
class ReaderViewModel(app: Application, private val saved: SavedStateHandle) : AndroidViewModel(app) {
    private val app = app as App
    private val mutableState = MutableStateFlow<ReaderState>(ReaderState.Closed)
    val state: StateFlow<ReaderState> = mutableState

    val library: StateFlow<LibraryData> = this.app.library.data

    private val mutablePages = MutableStateFlow<PageChanges?>(null)
    /** Not null while the user moves the pages of the PDF they are reading. */
    val pages: StateFlow<PageChanges?> = mutablePages
    private var writingPages: Job? = null

    private var opening: Job? = null
    private var file: ReadableFile? = null
    private var sessionScope: CoroutineScope? = null
    private var firstPage: Int? = null
    private var password: String? = null // of the PDF being read
    private var known: String? = null // the fingerprint of the PDF being opened, if it was opened before

    /** What only the app's memory has of the open PDFs that aren't on the screen, by fingerprint. */
    private class Left(val password: String?, val search: SearchState)
    private val left = HashMap<String, Left>()

    val tabs = OpenPdfs(this.app, viewModelScope, this)

    var fromOtherApp: Boolean
        get() = saved["fromOtherApp"] ?: false
        private set(value) { saved["fromOtherApp"] = value }

    /** What the volume keys do; null while they should change the volume. */
    var turnPage: ((forward: Boolean) -> Unit)? = null

    init {
        saved.get<String>("uri")?.let { uri -> start { reopen(Uri.parse(uri)) } }
    }

    /**
     * [known] is the PDF if it was opened before; then an earlier copy will do if the file itself is out of reach.
     * With a [page] it opens there, with a way back to where the user was reading.
     */
    fun open(uri: Uri, fromOtherApp: Boolean, known: SavedPdf? = null, page: Int? = null) {
        close()
        firstPage = page
        this.known = known?.fingerprint
        this.fromOtherApp = fromOtherApp
        saved["uri"] = uri.toString()
        start {
            try {
                getFile(uri)
            } catch (e: FileUnavailable) {
                known?.let { app.files.openCopy(uri, it.name, it.fingerprint) } ?: throw e
            }
        }
    }

    /** Reads one of the open PDFs. */
    fun goTo(pdf: SavedPdf) {
        close()
        known = pdf.fingerprint
        fromOtherApp = false
        saved["uri"] = pdf.uri
        saved["name"] = pdf.name
        saved["fingerprint"] = pdf.fingerprint
        start { reopen(Uri.parse(pdf.uri)) }
    }

    val session: ReadingSession? get() = (state.value as? ReaderState.Reading)?.session

    /** They were closed, so their passwords and searches aren't needed any more. */
    fun forget(fingerprints: List<String>) {
        left -= fingerprints.toSet()
    }

    fun tryPassword(password: String) = start(password) { checkNotNull(file) }

    fun tryAgain() {
        val uri = Uri.parse(saved["uri"] ?: return)
        start { getFile(uri) }
    }

    fun change(change: (Settings) -> Settings) = app.library.update { it.copy(settings = change(it.settings)) }

    fun savePosition() = session?.savePosition()

    /** Finishes even if the PDF is closed meanwhile. */
    suspend fun saveCopy(session: ReadingSession, to: Uri): SaveResult = app.scope.async {
        try {
            session.changes.withCurrent { app.outgoing.saveCopy(it, to) }
        } catch (_: FileUnavailable) {
            SaveResult.FAILED
        }
    }.await()

    suspend fun shareUri(session: ReadingSession): Uri = session.changes.withCurrent { app.outgoing.shareUri(it) }

    val signature = this.app.signature

    val exports = Exports(this.app, viewModelScope)

    /** [NotAllowed] if the PDF's author doesn't want changes. */
    suspend fun shareLockedUri(session: ReadingSession): Uri = app.outgoing.run { session.withLockedCopy(newPartial()) { shareUri(it) } }

    /** Not null if the changes can only be saved as a copy. A changed PDF would lose its signature, so that one stays as it is. */
    suspend fun whyNotSave(session: ReadingSession): SaveProblem? = when {
        session.isSigned() -> SaveProblem.SIGNED
        !withContext(Dispatchers.IO) { app.mayWrite(session.file.uri) } -> SaveProblem.READ_ONLY
        else -> null
    }

    /** Puts the changes into the user's file. Finishes even if the PDF is closed meanwhile. */
    suspend fun save(session: ReadingSession): Saving = app.scope.async {
        val old = session.file.fingerprint
        val moved = pages.value?.takeIf { it.session === session }
        val saving = moved?.toBeSaved()
        session.changes.save { edits -> app.saver.save(UserFile(app.contentResolver, session.file.uri), edits.file, edits.originalSha256) }.also {
            if (it == Saving.SAVED) {
                contentsChanged(session, old)
                if (moved != null && saving != null) withContext(Dispatchers.Main.immediate) { moved.saved(saving) }
            }
        }
    }.await()

    private suspend fun contentsChanged(session: ReadingSession, old: String) {
        val now = session.file
        app.library.update { it.withContentsChanged(old, now.fingerprint) }
        saved["fingerprint"] = now.fingerprint
        withContext(Dispatchers.IO) {
            app.covers.rename(old, now.fingerprint)
            now.open().use { handle -> app.files.keepCopy(now.uri, handle, now.fingerprint) }
        }
        rememberHighlights(session, now.fingerprint)
    }

    private suspend fun rememberHighlights(session: ReadingSession, fingerprint: String) {
        val pages = session.changes.onChangedPages(session.viewer.sizes.size).mapValues { (page, notes) ->
            notes.filter { it.quads.isNotEmpty() && it.marked.isNotBlank() }.map { Highlight(page, it.marked, it.colour) }
        }
        app.library.update { it.withHighlights(fingerprint, pages) }
    }

    /** Saves the changes as another file and with [reopen] goes on reading that one. The original stays as it was. */
    suspend fun saveAsCopy(session: ReadingSession, to: Uri, reopen: Boolean): SaveResult {
        val original = session.file.fingerprint
        do { // again if something was changed while copying
            val version = session.changes.version
            val result = saveCopy(session, to)
            if (result != SaveResult.SAVED) return result
            session.savePosition()
            val copy = try {
                app.files.open(to) { _, _ -> }
            } catch (_: FileUnavailable) {
                return SaveResult.FAILED
            } catch (_: NoSpace) {
                return SaveResult.NO_SPACE
            }
            app.library.update { it.withCopy(original, copy.fingerprint, to.toString(), copy.name).run { if (reopen) withOpenReplaced(original, copy.fingerprint) else this } }
            rememberHighlights(session, copy.fingerprint)
        } while (!session.discard(version))
        if (reopen) open(to, fromOtherApp)
        return SaveResult.SAVED
    }

    /** Opens the Pages screen for the PDF that is being read. Gives a text for the user if that isn't possible. */
    suspend fun editPages(session: ReadingSession): Int? {
        if (pages.value != null) return null
        if (!session.mayArrange()) return R.string.pages_not_allowed
        session.savePosition()
        val editor = newEditor(isNew = false)
        try {
            session.changes.withCurrent { now -> editor.put(editor.load(now) { copy -> session.openAgain(copy)?.let { OpenResult.Opened(it) } ?: OpenResult.EngineFailed }) }
        } catch (e: CantAdd) {
            return e.text
        } catch (_: FileUnavailable) {
            return R.string.change_failed
        }
        editor.begin(saved = !session.changes.unsaved)
        val changes = PageChanges(editor, session, app.library)
        mutablePages.value = changes
        writingPages = viewModelScope.launch {
            snapshotFlow { editor.settled }.drop(1).collectLatest {
                delay(changes.pause)
                withContext(NonCancellable) { changes.write() }
            }
        }
        return null
    }

    private fun newEditor(isNew: Boolean) = PageEditor(File(app.pages, UUID.randomUUID().toString()), app.engine, isNew)

    /** Reads the PDF with its pages as they are now. False if that failed; then the Pages screen stays. */
    suspend fun readPages(): Boolean {
        val changes = pages.value ?: return true
        if (!changes.write()) return false
        if (changes.isRead) return true
        val old = changes.session
        val edits = old.changes.handOver() ?: return false
        val pdf = old.openAgain(edits.file) ?: return false.also { old.changes.messages.trySend(R.string.problem_engine) }
        val locked = library.value.find(old.file.fingerprint)?.locked ?: false
        val new = startReading(edits.asFile(), pdf, edits, locked, quiet = true)
        old.leave()
        changes.readBy(new)
        mutableState.value = ReaderState.Reading(new)
        return true
    }

    /** Closes the Pages screen. What was done there and isn't in the PDF being read is lost, so call [readPages] first. */
    fun closePages() {
        val editor = pages.value?.editor ?: return
        writingPages?.cancel()
        mutablePages.value = null
        app.scope.launch { editor.close() }
    }

    /** Shows the Pages screen for a new PDF. [add] puts the first pages there. */
    fun newPdf(add: suspend (PageEditor) -> Unit) {
        close()
        mutableState.value = ReaderState.Opening()
        opening = viewModelScope.launch {
            withTimeoutOrNull(10_000) { app.repairing.join() }
            val editor = newEditor(isNew = true)
            try {
                add(editor)
            } catch (e: CancellationException) {
                editor.close()
                throw e
            }
            editor.begin(saved = false)
            mutableState.value = ReaderState.NewPdf(editor)
        }
    }

    /** Saves the pages as a new PDF and opens it. */
    suspend fun saveNew(editor: PageEditor, to: Uri): SaveResult {
        val result = saveOnly(editor, editor.settled, to)
        if (result == SaveResult.SAVED) open(to, fromOtherApp = false)
        return result
    }

    /** Saves some pages as another PDF. Finishes even if the screen is closed meanwhile. */
    suspend fun saveOnly(editor: PageEditor, pages: List<PlacedPage>, to: Uri): SaveResult = app.scope.async {
        try {
            withOnly(editor, pages, "") { app.outgoing.saveCopy(it, to) }
        } catch (_: NoSpace) {
            SaveResult.NO_SPACE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // the engine and the disk can both fail
            Log.w("Reader", "The pages can't be saved", e)
            if (e.isNoSpace()) SaveResult.NO_SPACE else SaveResult.FAILED
        }
    }.await()

    /** Throws what [PageEditor.build] throws. */
    suspend fun shareOnly(editor: PageEditor, pages: List<PlacedPage>, name: String): Uri = withOnly(editor, pages, name) { app.outgoing.shareUri(it) }

    private suspend fun <T> withOnly(editor: PageEditor, pages: List<PlacedPage>, name: String, use: suspend (ReadableFile) -> T): T {
        val place = app.outgoing.newPartial()
        try {
            editor.build(pages, place, whole = editor.isNew)
            return use(ReadableFile(Uri.EMPTY, name, place.length(), UUID.randomUUID().toString()) { place.handle() })
        } finally {
            place.delete()
        }
    }

    /** The app is leaving the screen and may be ended. */
    fun keepChanges() {
        val pages = pages.value
        val session = session ?: return
        app.scope.launch { if (pages != null) pages.write() else session.changes.flush() }
    }

    /** Leaves the PDF. It is still one of the open ones, see [tabs]. */
    fun close() {
        tabs.stopAsking()
        opening?.cancel()
        exports.cancel()
        savePosition()
        closeSession()
        sessionScope?.coroutineContext?.get(Job)?.cancel()
        sessionScope = null
        file = null
        password = null
        known = null
        for (key in listOf("uri", "name", "fingerprint")) saved.remove<String>(key)
        mutableState.value = ReaderState.Closed
    }

    override fun onCleared() {
        savePosition()
        closeSession()
    }

    private fun closeSession() {
        (state.value as? ReaderState.NewPdf)?.let { new -> app.scope.launch { new.editor.close() } }
        val session = session ?: return
        val fingerprint = session.file.fingerprint
        if (fingerprint in library.value.open) left[fingerprint] = Left(password, session.search.state.value)
        session.aloud.stop()
        val pages = pages.value
        writingPages?.cancel()
        mutablePages.value = null
        val before = app.closing
        app.closing = app.scope.launch {
            before?.join()
            if (pages != null) {
                pages.write()
                pages.editor.close()
            }
            session.close()
        }
    }

    private fun start(password: String? = null, getFile: suspend () -> ReadableFile) {
        opening?.cancel()
        mutableState.value = ReaderState.Opening()
        opening = viewModelScope.launch {
            mutableState.value = try {
                withTimeoutOrNull(10_000) { app.repairing.join() } // the file may be half saved
                app.closing?.join() // its changes may still be being written
                val (file, edits) = withChanges(getFile)
                this@ReaderViewModel.file = file
                saved["name"] = file.name
                saved["fingerprint"] = file.fingerprint
                show(file, edits, password)
            } catch (e: CancellationException) {
                throw e
            } catch (_: NoSpace) {
                ReaderState.Failed(Problem.NO_SPACE)
            } catch (_: FileUnavailable) {
                ReaderState.Failed(Problem.UNAVAILABLE)
            } catch (_: IOException) {
                ReaderState.Failed(Problem.UNAVAILABLE)
            } catch (_: SecurityException) {
                ReaderState.Failed(Problem.UNAVAILABLE)
            }
        }
    }

    /** The file as it was left, with the changes that weren't saved yet, even if the file itself is out of reach. */
    private suspend fun withChanges(getFile: suspend () -> ReadableFile): Pair<ReadableFile, WorkingCopies.Edits?> {
        val uri: String = saved["uri"] ?: return getFile() to null
        val file = try {
            getFile()
        } catch (e: FileUnavailable) {
            val edits = withContext(Dispatchers.IO) { app.copies.find(null, uri) } ?: throw e
            return edits.asFile() to edits
        }
        return withContext(Dispatchers.IO) {
            val edits = app.copies.find(file.fingerprint, uri, lent = !app.mayWrite(Uri.parse(uri))) ?: return@withContext file to null
            if (edits.fingerprint != file.fingerprint && edits.isSavedAs(file.fingerprint)) { // the app was ended right after saving
                app.library.update { it.withContentsChanged(edits.fingerprint, file.fingerprint) }
                edits.discard()
                file to null
            } else edits.asFile() to edits
        }
    }

    private fun WorkingCopies.Edits.asFile() = ReadableFile(Uri.parse(uri), name, file.length(), fingerprint) { file.handle() }

    private suspend fun getFile(uri: Uri) = app.files.open(uri) { copied, total ->
        viewModelScope.launch { mutableState.compareAndSetOpening(ReaderState.Opening(copied, total)) } // this comes from another thread
    }

    /** The app that sent the file may not let us read it any more, but a copy is still there. */
    private suspend fun reopen(uri: Uri): ReadableFile {
        val name: String? = saved["name"]
        val fingerprint: String? = saved["fingerprint"]
        suspend fun copy() = if (name != null && fingerprint != null) app.files.openCopy(uri, name, fingerprint) else null
        if (!uri.isOnPhone()) return copy() ?: getFile(uri)
        return try {
            getFile(uri) // another app may have changed it
        } catch (e: FileUnavailable) {
            copy() ?: throw e
        }
    }

    private suspend fun show(file: ReadableFile, edits: WorkingCopies.Edits?, typed: String?): ReaderState {
        val before = left[file.fingerprint]
        val password = typed ?: before?.password
        return when (val result = OpenPdf.open(app.engine, file.open, password)) {
            is OpenResult.Opened -> {
                app.library.update {
                    it.withOpened(file.fingerprint, file.uri.toString(), file.name, result.pdf.sizes.size, password != null, System.currentTimeMillis(), instead = known)
                }
                this.password = password
                val session = startReading(file, result.pdf, edits, locked = password != null, quiet = before != null)
                before?.let { session.search.goOn(it.search) }
                firstPage?.let { session.jumpTo(it) }
                firstPage = null
                tabs.keepFew()
                if (edits == null) app.scope.launch(Dispatchers.IO) { app.files.keepLent(file) }
                ReaderState.Reading(session)
            }
            OpenResult.NeedsPassword -> ReaderState.NeedsPassword(wrong = typed != null)
            OpenResult.Damaged -> ReaderState.Failed(Problem.DAMAGED)
            OpenResult.EngineFailed -> ReaderState.Failed(Problem.ENGINE)
        }
    }

    private fun startReading(file: ReadableFile, pdf: OpenPdf, edits: WorkingCopies.Edits?, locked: Boolean, quiet: Boolean = false): ReadingSession {
        val gap = (8 * app.resources.displayMetrics.density).toInt()
        val scope = viewModelScope + Job(viewModelScope.coroutineContext[Job])
        sessionScope = scope
        val session = ReadingSession(file, pdf, gap, app.library, app.copies, edits, scope, quiet, File(app.pages, UUID.randomUUID().toString()), app.newSpeaker()) {
            app.nowReading = it
            AloudService.start(app)
        }
        if (locked) app.covers.delete(file.fingerprint)
        else scope.launch { session.cover()?.let { app.covers.save(file.fingerprint, it) } }
        return session
    }

    /** Copy progress arrives late and must not replace a newer state. */
    private fun MutableStateFlow<ReaderState>.compareAndSetOpening(new: ReaderState.Opening) {
        val old = value
        if (old is ReaderState.Opening) compareAndSet(old, new)
    }
}
