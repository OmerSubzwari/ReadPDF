package com.personal.readpdf.reader

import com.personal.readpdf.library.Library
import com.personal.readpdf.library.rearranged
import com.personal.readpdf.library.toJson
import com.personal.readpdf.pages.PageEditor
import com.personal.readpdf.pages.PlacedPage
import com.personal.readpdf.pages.placesOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.max

private const val SOON = 1000L

/** Brings what the user does on the Pages screen into the working copy of the PDF that is being read, and into the library. */
class PageChanges(val editor: PageEditor, session: ReadingSession, private val library: Library) {
    /** The PDF as it is behind the Pages screen. It only follows the pages in [readBy]. */
    var session = session
        private set
    private val atStart = library.data.value.find(session.file.fingerprint)
    private var written = editor.settled
    private var read = editor.settled
    private val turn = Mutex()

    /** How long to wait before writing again, in ms: a big PDF isn't written all the time. */
    var pause = SOON
        private set
    /** False if the session has to be replaced to show the pages as they are now. */
    val isRead get() = read == written

    /** False if it failed; the user then hears why from the session's changes. */
    suspend fun write(): Boolean = withContext(Dispatchers.Main.immediate) { turn.withLock { writeNow() } }

    private suspend fun writeNow(): Boolean {
        val now = editor.settled
        if (now == written) return true
        val started = System.nanoTime()
        val fingerprint = session.file.fingerprint
        if (!editor.unsaved) session.changes.takeBack()
        else if (!session.changes.replace(library.data.value.find(fingerprint)?.toJson()?.toString()) { editor.build(now, it, whole = true) }) return false
        written = now
        pause = max(SOON, (System.nanoTime() - started) / 1_000_000 * 5)
        session.remembersPosition = isRead // or it would remember a page of the PDF as it was
        if (atStart != null) library.update { data ->
            data.change(fingerprint) { known -> atStart.rearranged(now.placesOf(0), now.size).copy(fingerprint = fingerprint, uri = known.uri, name = known.name, lastOpened = known.lastOpened) }
        }
        library.flush() // or the bookmarks would be on the wrong pages if the app is ended now
        return true
    }

    fun readBy(new: ReadingSession) {
        session = new
        read = written
    }

    /** What a save now puts into the user's file; give it to [saved] once that is done. */
    fun toBeSaved(): List<PlacedPage> = written

    fun saved(pages: List<PlacedPage>) = editor.saved(pages)
}
