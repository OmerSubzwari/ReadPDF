package com.personal.readpdf.reader

import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.personal.readpdf.R
import com.personal.readpdf.engine.EngineCrashed
import com.personal.readpdf.engine.EngineFailure
import com.personal.readpdf.engine.FormField
import com.personal.readpdf.engine.IDocument
import com.personal.readpdf.engine.NOTE_INK
import com.personal.readpdf.engine.NOTE_PICTURE
import com.personal.readpdf.engine.Note
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.orNull
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.files.NoSpace
import com.personal.readpdf.files.ReadableFile
import com.personal.readpdf.files.Saving
import com.personal.readpdf.files.WorkingCopies
import com.personal.readpdf.files.handle
import com.personal.readpdf.files.isNoSpace
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.max

private const val TAG = "Changes"
private const val SOON = 1000L

/** What the user does to a PDF. A change knows how to undo itself. */
sealed interface Change {
    val page: Int
    class Add(val note: Note) : Change { override val page get() = note.page }
    class Remove(val note: Note) : Change { override val page get() = note.page }
    class Edit(val before: Note, val after: Note) : Change { override val page get() = after.page }
    /** The engine knows what it was, by this [number]. */
    class Fill(override val page: Int, val number: Int) : Change
    class Several(override val page: Int, val all: List<Change>) : Change
}

private fun IDocument.redo(change: Change): Unit = when (change) {
    is Change.Add -> putNoteBack(change.page, change.note.id)
    is Change.Remove -> removeNote(change.page, change.note.id)
    is Change.Edit -> changeNote(change.after)
    is Change.Fill -> redoField(change.number)
    is Change.Several -> change.all.forEach { redo(it) }
}

private fun IDocument.undo(change: Change): Unit = when (change) {
    is Change.Add -> removeNote(change.page, change.note.id)
    is Change.Remove -> putNoteBack(change.page, change.note.id)
    is Change.Edit -> changeNote(change.before)
    is Change.Fill -> undoField(change.number)
    is Change.Several -> change.all.asReversed().forEach { undo(it) }
}

/** All of it or nothing. */
private fun IDocument.several(page: Int, work: MutableList<Change>.() -> Unit): Change.Several {
    val done = mutableListOf<Change>()
    try {
        done.work()
    } catch (e: RuntimeException) {
        done.asReversed().forEach { undo(it) }
        throw e
    }
    return Change.Several(page, done)
}

/**
 * The changes to one open PDF. The engine makes them in memory; a moment later the whole PDF is written to a
 * private working copy, so nothing is lost if the app ends. The user's own file only changes in [save].
 * [found] is a working copy from an earlier time, and [file] then already reads from it.
 */
class Changes(
    private val pdf: OpenPdf,
    private val copies: WorkingCopies,
    file: ReadableFile,
    found: WorkingCopies.Edits?,
    private val scope: CoroutineScope,
    quiet: Boolean = false, // the user knows that the changes in [found] are still there
    private val onChanged: (page: Int?) -> Unit,
) {
    /** The user's own file, or the working copy if there were unsaved changes when it was opened. */
    var file by mutableStateOf(file)
        private set
    private var edits = found
    private val turn = Mutex() // one change at a time
    private val done = mutableListOf<Change>()
    private var at by mutableIntStateOf(0)
    private var count by mutableIntStateOf(0)
    private var savedAt by mutableIntStateOf(if (found == null) 0 else -1)
    private val changedPages = mutableSetOf<Int>()
    private val sinceEarlier = found != null // then it isn't known which pages were changed
    private var unwritten = false
    @Volatile private var restarted = false
    /** How often changes were lost. If it rises while a save waits, nobody should hear "Saved" about the older version. */
    @Volatile private var losses = 0
    private var writing: Job? = null
    private var pause = SOON
    private var mayAnnotate: Boolean? = null
    private var mayFill: Boolean? = null
    private val notes = mutableStateMapOf<Int, List<Note>>()

    val canUndo get() = at > 0
    val canRedo get() = at < count
    /** True if the user's file doesn't have all changes yet. */
    val unsaved get() = at != savedAt
    /** Rises with every change, for lists that show them. */
    var version by mutableIntStateOf(0)
        private set

    /** Texts for the user. */
    val messages = Channel<Int>(Channel.BUFFERED)

    init {
        if (found?.hasChanges == true && !quiet) say(R.string.changes_back)
        pdf.onRestart = {
            restarted = true
            scope.launch { turn.withLock { afterRestart() } }
        }
    }

    /** Looks through all pages for notes with something to read. [onFound] gets what is known so far, at least after every 50 pages. */
    suspend fun all(pages: Int, onFound: (AllNotes) -> Unit) {
        val found = mutableListOf<Note>()
        for (page in 0 until pages) {
            val here = notes[page] ?: orNull("Page $page has no notes") { pdf.call { it.notes(page) } }.orEmpty()
            found += here.filter { it.kind != NOTE_PICTURE && (it.kind != NOTE_INK || it.text.isNotBlank()) }
            if (page % 50 == 49 || page == pages - 1) onFound(AllNotes(found.toList(), page + 1))
        }
    }

    /** The notes on the pages that were changed since the PDF was opened. Pages that can't be read are left out. */
    suspend fun onChangedPages(pages: Int): Map<Int, List<Note>> =
        (if (sinceEarlier) 0 until pages else changedPages.toList()).mapNotNull { page ->
            (notes[page] ?: orNull("Page $page has no notes") { pdf.call { it.notes(page) } })?.let { page to it }
        }.toMap()

    /** With their whole texts where they can be read. */
    suspend fun complete(notes: List<Note>): List<Note> = notes.map { read(it) ?: it }

    fun notesOn(page: Int): List<Note> = notes[page].orEmpty()

    suspend fun loadNotes(page: Int) {
        if (page in notes) return
        orNull("Page $page has no notes") { pdf.call { it.notes(page) } }?.let { notes[page] = it }
    }

    /** The note with its whole text, so it can be changed. If it can't be read, the user hears that and it is null. */
    suspend fun complete(note: Note): Note? = read(note) ?: null.also { say(R.string.change_failed) }

    suspend fun complete(field: FormField): FormField? =
        orNull("Field ${field.id} can't be read") { pdf.call { it.fieldValue(field.page, field.id) } }?.let { field.apply { value = it } } ?: null.also { say(R.string.change_failed) }

    private suspend fun read(note: Note): Note? = orNull("Note ${note.id} can't be read") { pdf.call { it.note(note.page, note.id) } }?.also { it.marked = note.marked }

    /** Gives the note back with its number, or null if it couldn't be added. */
    suspend fun add(note: Note): Note? = (change { Change.Add(it.addNote(note)) } as? Change.Add)?.note

    /** Null if it is still there. */
    suspend fun remove(note: Note): Change? = change { it.removeNote(note.page, note.id); Change.Remove(note) }

    suspend fun addPicture(note: Note, picture: Bitmap): Note? = (change { Change.Add(it.addPicture(note, picture)) } as? Change.Add)?.note

    /** Takes away the parts of drawings that an eraser of this [radius] went over, in points. */
    suspend fun erase(page: Int, path: FloatArray, radius: Float) {
        val x = path.filterIndexed { at, _ -> at % 2 == 0 }
        val y = path.filterIndexed { at, _ -> at % 2 == 1 }
        val near = notesOn(page).filter { note ->
            val reach = radius + note.width
            note.kind == NOTE_INK && note.id > 0 && note.right > x.min() - reach && note.left < x.max() + reach && note.bottom > y.min() - reach && note.top < y.max() + reach
        }
        if (near.isEmpty()) return
        change { pdf ->
            pdf.several(page) {
                for (each in near) {
                    val note = pdf.note(page, each.id)
                    val left = erase(Strokes(note.strokes, note.strokeSizes), path, radius + note.width / 2) ?: continue
                    if (left.sizes.isEmpty()) {
                        pdf.removeNote(page, note.id)
                        add(Change.Remove(note))
                    } else {
                        val after = note.copy().apply { strokes = left.points; strokeSizes = left.sizes }
                        pdf.changeNote(after)
                        add(Change.Edit(note, after))
                    }
                }
            }.takeIf { it.all.isNotEmpty() }
        }
    }

    suspend fun fill(field: FormField, value: String) {
        change(filling = true) { pdf ->
            pdf.setField(field.page, field.id, value).let { if (it == 0) null else Change.Fill(field.page, it) }
        }
    }

    suspend fun edit(before: Note, after: Note) { change { it.changeNote(after); Change.Edit(before, after) } }

    private suspend fun change(filling: Boolean = false, make: (IDocument) -> Change?): Change? = run(filling) {
        val change = pdf.edit(block = make) ?: return@run null
        while (done.size > at) done.removeAt(done.lastIndex)
        if (savedAt > at) savedAt = -1
        done += change
        count = done.size
        at = count
        change
    }

    /** Takes back the newest change, or nothing if that isn't [only]. */
    suspend fun undo(only: Change? = null) {
        run { done.getOrNull(at - 1)?.takeIf { only == null || it === only }?.also { change -> pdf.edit { it.undo(change) }; at-- } }
    }

    suspend fun redo() {
        run { done.getOrNull(at)?.also { change -> pdf.edit { it.redo(change) }; at++ } }
    }

    /** Never cut off halfway, or the undo list would be wrong. Null if nothing was changed. */
    private suspend fun run(filling: Boolean = false, work: suspend () -> Change?): Change? = withContext(NonCancellable) {
        turn.withLock {
            try {
                afterRestart()
                if (!isAllowed(filling)) {
                    say(if (filling) R.string.fill_not_allowed else R.string.notes_not_allowed)
                    return@withLock null
                }
                prepare()
                afterRestart() // the questions may have started the engine again
                val hadUnwritten = unwritten
                val change = work() ?: return@withLock null
                unwritten = true
                if (restarted) restartedMeanwhile(hadUnwritten)
                changedPages += change.page
                reloadNotes(change.page)
                version++
                onChanged(change.page.takeIf { change !is Change.Fill }) // a field can be on several pages
                writeSoon()
                change
            } catch (e: Exception) { // the file, the engine and the disk can all fail in their own ways
                Log.w(TAG, "The change failed", e)
                say(if (e is EngineFailure) R.string.problem_engine else if (e.isNoSpace()) R.string.changes_no_space else R.string.change_failed)
                null
            }
        }
    }

    private suspend fun isAllowed(filling: Boolean) =
        if (filling) mayFill ?: pdf.call { it.canFill() }.also { mayFill = it }
        else mayAnnotate ?: pdf.call { it.canAnnotate() }.also { mayAnnotate = it }

    /** The old ones stay until the new ones are there, so nothing on the screen flickers. */
    private suspend fun reloadNotes(page: Int) {
        val new = orNull("Page $page has no notes") { pdf.call { it.notes(page) } }
        if (new == null) notes.remove(page) else notes[page] = new
    }

    /** From the first change on, the engine reads from a private copy, because saving replaces the user's file. */
    private suspend fun prepare() {
        if (edits != null) return
        val new = withContext(Dispatchers.IO) {
            copies.start({ ParcelFileDescriptor.AutoCloseInputStream(file.open()) }, file.fingerprint, file.uri.toString(), file.name)
        }
        pdf.switchTo { new.file.handle() }
        edits = new
    }

    private fun writeSoon() {
        if (writing?.isActive == true) return
        writing = scope.launch {
            delay(pause)
            withContext(NonCancellable) { turn.withLock { tryToWrite() } }
        }
    }

    private suspend fun tryToWrite(): Boolean = try {
        write()
        true
    } catch (e: Exception) {
        Log.w(TAG, "The working copy can't be written", e)
        say(if (e.isNoSpace()) R.string.changes_no_space else R.string.changes_not_kept)
        false
    }

    private suspend fun write() {
        afterRestart()
        val edits = edits ?: return
        if (!unwritten) return
        val started = System.nanoTime()
        withContext(Dispatchers.IO) {
            edits.write { new ->
                val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
                if (new.parentFile!!.usableSpace < 2 * edits.file.length()) throw NoSpace()
                ParcelFileDescriptor.open(new, mode).use { to -> pdf.edit(edits.file.length()) { it.save(to) } }
            }
        }
        if (restarted) { // meanwhile, so what was written may not have the last changes
            afterRestart()
            throw EngineCrashed()
        }
        unwritten = false
        pause = max(SOON, (System.nanoTime() - started) / 1_000_000 * 5) // a big PDF isn't written all the time
    }

    /** The engine has read the working copy again, so what wasn't written yet is gone, and so is what it knew for undoing. */
    private fun afterRestart() {
        if (!restarted) return
        restarted = false
        if (edits == null) return
        if (unwritten) {
            losses++
            say(R.string.changes_lost)
        }
        forgetSteps(savedAt = if (edits!!.hasChanges) -1 else 0)
        notes.clear()
        version++
        onChanged(null)
    }

    /**
     * Something else started the engine again during a change. Whether the PDF has the change isn't known, so it is written
     * as it is now, and what it has is shown.
     */
    private fun restartedMeanwhile(hadUnwritten: Boolean) {
        restarted = false
        if (hadUnwritten) {
            losses++
            say(R.string.changes_lost)
        }
        forgetSteps(savedAt = -1)
        unwritten = true
        notes.clear()
        onChanged(null)
    }

    private fun say(@StringRes text: Int) { messages.trySend(text) }

    /** Writes what isn't written yet. */
    suspend fun flush(): Boolean = withContext(NonCancellable) { turn.withLock { tryToWrite() } }

    /**
     * The PDF as it is now, for sharing and copying. It stays like that until [use] is over; changes made
     * meanwhile wait for it. Throws [FileUnavailable] if it can't be written or changes were lost just before.
     */
    suspend fun <T> withCurrent(use: suspend (ReadableFile) -> T): T {
        val before = losses
        return turn.withLock {
            afterRestart()
            if (losses != before) throw FileUnavailable()
            use(current())
        }
    }

    private suspend fun current(): ReadableFile {
        val edits = edits
        if (edits == null || !unsaved && !unwritten) return file
        if (!withContext(NonCancellable) { tryToWrite() } || !isComplete(edits)) throw FileUnavailable()
        val now = edits.file
        return ReadableFile(file.uri, file.name, now.length(), UUID.randomUUID().toString()) { now.handle() }
    }

    /** Opens the working copy again and looks whether it has all pages, and the notes that the user sees on the changed ones. */
    private suspend fun isComplete(edits: WorkingCopies.Edits): Boolean {
        val copy = pdf.openAgain { edits.file.handle() } ?: return false
        return try {
            copy.sizes.size == pdf.sizes.size && changedPages.all { page ->
                val seen = notes[page] ?: pdf.call { it.notes(page) }
                copy.call { it.notes(page) }.map { it.kind }.sorted() == seen.map { it.kind }.sorted()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { // the engine and the disk can both fail
            Log.w(TAG, "The working copy can't be checked", e)
            false
        } finally {
            copy.close()
        }.also { if (!it) Log.w(TAG, "The working copy isn't complete") }
    }

    /** Replaces the user's file by [write], which gets the new file and the SHA-256 of what must be there now. */
    suspend fun save(write: suspend (WorkingCopies.Edits) -> Saving): Saving = withContext(NonCancellable) {
        val before = losses
        turn.withLock {
            val edits = edits ?: return@withLock Saving.SAVED
            afterRestart()
            if (losses != before) return@withLock Saving.FAILED
            if (!unwritten && !edits.hasChanges) unwritten = true
            if (!tryToWrite() || !isComplete(edits)) return@withLock Saving.FAILED
            val result = withContext(Dispatchers.IO) { write(edits).also { if (it == Saving.SAVED) edits.saved() } }
            if (result == Saving.SAVED) {
                savedAt = at
                val now = edits.file
                file = ReadableFile(file.uri, file.name, now.length(), edits.fingerprint) { edits.file.handle() }
            }
            result
        }
    }

    /** The user's file as it was before the unsaved changes; null if there are none. */
    val original: File? get() = edits?.takeIf { it.hasChanges }?.original

    /** What the library knew of the PDF before its pages were moved; null if they weren't. */
    val before get() = edits?.before

    /**
     * Another version of this PDF, with its pages moved, takes the place of the working copy. Call [handOver] to read it.
     * [before] is only kept the first time. False if it failed; then nothing has changed and the user is told.
     */
    suspend fun replace(before: String?, write: suspend (File) -> Unit): Boolean = withContext(NonCancellable) {
        turn.withLock {
            try {
                prepare()
                val edits = edits!!
                withContext(Dispatchers.IO) {
                    if (before != null && edits.before == null) edits.remember(before)
                    edits.write(write)
                }
                forgetSteps(savedAt = -1)
                true
            } catch (e: Exception) { // as in run
                Log.w(TAG, "The pages can't be moved", e)
                say(if (e is EngineFailure) R.string.problem_engine else if (e.isNoSpace()) R.string.changes_no_space else R.string.change_failed)
                false
            }
        }
    }

    /** The pages are where they are in the user's file again, and nothing else was changed. */
    suspend fun takeBack() = withContext(NonCancellable) {
        turn.withLock {
            withContext(Dispatchers.IO) { edits?.takeBack() }
            forgetSteps(savedAt = 0)
        }
    }

    private fun forgetSteps(savedAt: Int) {
        done.clear()
        count = 0
        at = 0
        this.savedAt = savedAt
        unwritten = false
    }

    /** The working copy, for a new session that goes on with it. This one must not change it any more. */
    suspend fun handOver(): WorkingCopies.Edits? = withContext(NonCancellable) {
        writing?.cancel()
        turn.withLock { edits }
    }

    /** The user doesn't want the changes, or has them in a copy. False if there are newer ones than [version]. */
    suspend fun discard(version: Int = this.version): Boolean = withContext(NonCancellable) {
        turn.withLock {
            if (version != this@Changes.version) return@withLock false
            unwritten = false
            savedAt = at
            true
        }
    }

    /** Call when the PDF is closed. Unsaved changes stay until it is opened again. */
    suspend fun finish() = withContext(NonCancellable) {
        writing?.cancel()
        turn.withLock {
            if (unsaved) tryToWrite() else withContext(Dispatchers.IO) { edits?.discard() }
            pdf.close()
        }
    }
}
