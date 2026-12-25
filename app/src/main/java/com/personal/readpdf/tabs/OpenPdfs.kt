package com.personal.readpdf.tabs

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.personal.readpdf.App
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.reader.ReaderViewModel
import com.personal.readpdf.reader.ReadingSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MOST = 10

/**
 * The PDFs that stay open until the user closes them. The library remembers which ones, and only the one that is being
 * read is loaded. Only to be used on the main thread.
 */
class OpenPdfs(private val app: App, private val scope: CoroutineScope, private val reader: ReaderViewModel) {
    /** Whether the list is on the screen. */
    var isShown by mutableStateOf(false)
        private set

    /** The fingerprints of those with unsaved changes. */
    var unsaved by mutableStateOf(emptySet<String>())
        private set

    /** Those that the user wants to close, but that have unsaved changes. The first one is being asked about. */
    private var toAsk by mutableStateOf(emptyList<String>())
    private var here: String? = null // what was read when the closing began; null for Home
    private var place = 0 // where that was in the list
    private var closing: Job? = null

    private val open get() = app.library.data.value.open
    private val current get() = reader.session?.file?.fingerprint

    fun show() {
        reader.savePosition()
        isShown = true
        scope.launch { unsaved = findUnsaved() }
    }

    fun hide() {
        isShown = false
    }

    fun goTo(pdf: SavedPdf) {
        hide()
        if (pdf.fingerprint != current) reader.goTo(pdf)
    }

    /** Those with unsaved changes are only closed after the user was asked. */
    fun close(pdfs: List<String>) {
        if (closing?.isActive == true) return
        closing = scope.launch {
            val changed = findUnsaved()
            here = current
            place = open.indexOf(here)
            val (ask, now) = pdfs.partition { it in changed }
            forget(now)
            toAsk = ask
            if (ask.isEmpty()) goBack() else askNext()
        }
    }

    fun closeAll() = close(open)

    /** Whether the reading screen should ask what to do with the changes of this PDF, and then call [closed] or [cancel]. */
    fun isAskedAbout(session: ReadingSession) = session.file.fingerprint == toAsk.firstOrNull()

    val isAsking get() = toAsk.isNotEmpty()

    fun closed(session: ReadingSession) {
        forget(listOf(session.file.fingerprint))
        toAsk = toAsk.drop(1)
        if (toAsk.isEmpty()) goBack() else askNext()
    }

    /** The rest stays open, and the user is back where they were. */
    fun cancel() {
        toAsk = emptyList()
        goBack()
    }

    /** The rest stays open, and so does what is on the screen. */
    fun stopAsking() {
        toAsk = emptyList()
    }

    private fun askNext() {
        hide()
        val asked = toAsk
        val next = app.library.data.value.find(asked.first()) ?: return stopAsking()
        if (next.fingerprint != current) reader.goTo(next)
        toAsk = asked // going to another PDF stops the asking
    }

    /** To what was being read before, or if that is closed now, to the one that took its place in the list. */
    private fun goBack() {
        val open = open
        if (open.isEmpty()) hide()
        val target = if (here == null || here in open) here else open.getOrNull(place.coerceAtMost(open.lastIndex))
        if (target == null) reader.close()
        else if (target != current) app.library.data.value.find(target)?.let(reader::goTo)
    }

    private fun forget(fingerprints: List<String>) {
        app.library.update { it.withClosed(fingerprints) }
        reader.forget(fingerprints)
    }

    /** Closes the ones that weren't looked at for the longest time if there are too many. They are still in the recent files. */
    fun keepFew() {
        if (open.size > MOST) scope.launch {
            val changed = findUnsaved()
            val old = app.library.data.value.openPdfs.filter { it.fingerprint !in changed && it.fingerprint != current }.sortedBy { it.lastOpened }
            forget(old.take(open.size - MOST).map { it.fingerprint })
        }
    }

    private suspend fun findUnsaved(): Set<String> {
        app.closing?.join() // its changes may still be being written
        val kept = withContext(Dispatchers.IO) { app.copies.unsaved() }
        val session = reader.session ?: return kept
        return if (session.changes.unsaved) kept + session.file.fingerprint else kept - session.file.fingerprint
    }
}
