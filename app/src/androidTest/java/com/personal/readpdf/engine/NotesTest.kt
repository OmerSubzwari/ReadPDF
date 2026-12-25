package com.personal.readpdf.engine

import android.graphics.Bitmap
import android.graphics.Color
import android.os.DeadObjectException
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.handle
import com.personal.readpdf.testFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class NotesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = EngineClient(context)
    private val saved = File(context.cacheDir, "notes-saved.pdf")

    @After fun clean() {
        client.disconnect()
        saved.delete()
    }

    private suspend fun open(file: File, password: String? = null) = (OpenPdf.open(client, { file.handle() }, password) as OpenResult.Opened).pdf
    private suspend fun open(name: String, password: String? = null) = open(testFile(name), password)

    private suspend fun OpenPdf.saveTo(file: File) {
        val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        ParcelFileDescriptor.open(file, mode).use { to -> call { it.save(to) } }
    }

    private fun box(left: Float, top: Float, right: Float, bottom: Float) = floatArrayOf(left, top, right, top, left, bottom, right, bottom)

    private fun note(kind: Int, page: Int = 0, colour: Int = 0xFFEB3B, text: String = "", quads: FloatArray = box(72f, 104f, 300f, 118f)) =
        Note().also { it.kind = kind; it.page = page; it.colour = colour; it.text = text; it.marked = ""; it.quads = quads; it.opacity = 1f; it.strokes = FloatArray(0); it.strokeSizes = IntArray(0) }

    private fun box(kind: Int, left: Float, top: Float, right: Float, bottom: Float, text: String = "", page: Int = 0) =
        note(kind, page, 0xFF0000, text, FloatArray(0)).also { it.left = left; it.top = top; it.right = right; it.bottom = bottom; it.width = 16f }

    private fun isRed(pixel: Int) = Color.red(pixel) > 180 && Color.green(pixel) < 90 && Color.blue(pixel) < 90

    private fun Bitmap.count(test: (Int) -> Boolean): Int {
        val all = IntArray(width * height)
        getPixels(all, 0, width, 0, 0, width, height)
        return all.count(test)
    }

    private fun isYellow(pixel: Int) = Color.red(pixel) > 200 && Color.green(pixel) > 180 && Color.blue(pixel) < 120
    private fun isDark(pixel: Int) = Color.red(pixel) < 90 && Color.green(pixel) < 90 && Color.blue(pixel) < 90

    @Test fun eachKindIsDrawnAndSaved() = runBlocking {
        val pdf = open("book.pdf")
        for ((kind, colour) in listOf(NOTE_HIGHLIGHT to 0xFF0000, NOTE_UNDERLINE to 0x0000FF, NOTE_STRIKEOUT to 0x00FF00)) {
            val before = pdf.draw(1, 600)
            val added = pdf.edit { it.addNote(note(kind, page = 1, colour = colour, text = "Why? \u0645\u0631\u062d\u0628\u0627 \uD83D\uDE00")) }
            assertTrue("it has a number", added.id > 0)
            assertFalse("kind $kind shows", pdf.draw(1, 600).sameAs(before))
        }
        val sticky = note(NOTE_STICKY, page = 1, text = "Look here", quads = FloatArray(0)).apply { left = 400f; top = 300f; right = 416f; bottom = 316f }
        pdf.edit { it.addNote(sticky) }
        pdf.saveTo(saved)
        val notes = open(saved).call { it.notes(1) }
        assertEquals(listOf(NOTE_HIGHLIGHT, NOTE_UNDERLINE, NOTE_STRIKEOUT, NOTE_STICKY), notes.map { it.kind })
        assertEquals("Why? \u0645\u0631\u062d\u0628\u0627 \uD83D\uDE00", notes[0].text)
        assertEquals(0xFF0000, notes[0].colour)
        assertEquals(72f, notes[0].quads[0], 0.5f)
        assertTrue("the marked text: ${notes[0].marked}", notes[0].marked.split(" ").size > 3)
        assertEquals(400f, notes[3].left, 1f)
        assertTrue("dated", notes[3].changed > System.currentTimeMillis() - 60_000)
    }

    @Test fun textStaysReadableUnderAHighlight() = runBlocking {
        val pdf = open("book.pdf")
        val before = pdf.drawPart(1, 3f, 200, 290, 700, 80)
        pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, page = 1)) }
        val after = pdf.drawPart(1, 3f, 200, 290, 700, 80)
        assertTrue(after.count(::isYellow) > 5000)
        assertTrue("letters are still dark", after.count(::isDark) > before.count(::isDark) * 0.9)
    }

    /** MuPDF's own undo gets this wrong: the note comes back in the next file. */
    @Test fun undoStillWorksAfterSaving() = runBlocking {
        val pdf = open("book.pdf")
        val first = pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, text = "one")) }.id
        pdf.saveTo(saved)
        val second = pdf.edit { it.addNote(note(NOTE_UNDERLINE, text = "two")) }.id
        pdf.saveTo(saved)
        pdf.edit { it.removeNote(0, first) }
        pdf.saveTo(saved)
        assertEquals(listOf("two"), open(saved).call { it.notes(0) }.map { it.text })
        pdf.edit { it.putNoteBack(0, first) }
        pdf.edit { it.removeNote(0, second) }
        pdf.saveTo(saved)
        val left = open(saved).call { it.notes(0) }.single()
        assertEquals("one" to first, left.text to left.id)
        assertTrue("it is drawn too", open(saved).draw(0, 600).count(::isYellow) > 1000)
    }

    @Test fun numbersStayTheSameOverManySaves() = runBlocking {
        val pdf = open("book.pdf")
        val ids = mutableListOf<Int>()
        repeat(20) { n ->
            ids += pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, page = n % 3, text = "$n")) }.id
            if (n % 4 == 3) { val gone = ids.removeAt(0); pdf.edit { it.removeNote((n - 3) / 4 % 3, gone) } }
            pdf.saveTo(saved)
        }
        val found = open(saved).run { (0..2).flatMap { page -> call { it.notes(page) } } }
        assertEquals(ids.toSet(), found.map { it.id }.toSet())
        assertEquals(30, open(saved).sizes.size)
    }

    @Test fun changesTextAndColour() = runBlocking {
        val pdf = open("book.pdf")
        val note = pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, text = "a")) }
        note.text = "long ".repeat(2000)
        note.colour = 0x00FF00
        pdf.edit { it.changeNote(note) }
        pdf.saveTo(saved)
        val again = open(saved)
        assertTrue("the list has only the beginning", again.call { it.notes(0) }.single().text.length <= 300)
        assertEquals(note.text, again.call { it.note(0, note.id) }.text)
        assertEquals(0x00FF00, again.call { it.note(0, note.id) }.colour)
    }

    @Test fun turnedPagesGetNotesInTheRightPlace() = runBlocking {
        val pdf = open("turned.pdf")
        for (page in pdf.sizes.indices) {
            val size = pdf.sizes[page]
            pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, page, quads = box(20f, 20f, size.width / 2, 40f))) }
            val picture = pdf.draw(page, 600)
            val scale = 600 / size.width
            assertTrue("page $page", isYellow(picture.getPixel((size.width / 4 * scale).toInt(), (30 * scale).toInt())))
            assertEquals(20f, pdf.call { it.notes(page) }.single().quads[1], 0.5f)
        }
    }

    @Test fun lockedPdfStaysLocked() = runBlocking {
        val pdf = open("locked.pdf", "secret")
        pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, text = "hidden words")) }
        pdf.saveTo(saved)
        assertEquals(OpenResult.NeedsPassword, OpenPdf.open(client, { saved.handle() }, null))
        assertEquals("hidden words", open(saved, "secret").call { it.notes(0) }.single().text)
        assertFalse(saved.readBytes().toString(Charsets.ISO_8859_1).contains("hidden words"))
    }

    @Test fun readsFromAnotherFileAfterTheSwitch() = runBlocking<Unit> {
        val original = File(context.cacheDir, "notes-original.pdf").apply { writeBytes(testFile("book.pdf").readBytes()) }
        val copy = File(context.cacheDir, "notes-copy.pdf").apply { writeBytes(original.readBytes()) }
        val pdf = open(original)
        pdf.switchTo { copy.handle() }
        original.writeBytes(ByteArray(0))
        val id = pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, page = 29)) }.id
        assertEquals(id, pdf.call { it.notes(29) }.single().id)
        copy.delete()
        original.delete()
    }

    @Test fun anEditIsNeverTriedTwice() = runBlocking {
        val pdf = open("book.pdf")
        var restarts = 0
        pdf.onRestart = { restarts++ }
        var tries = 0
        try {
            pdf.edit<Unit> { tries++; throw DeadObjectException() }
            fail("The engine was gone")
        } catch (_: EngineFailure) {
        }
        assertEquals(1, tries)
        assertEquals(1, restarts)
        assertEquals("it can go on", 0, pdf.edit { it.notes(0) }.size)
    }

    @Test fun knowsWhatIsAllowed() = runBlocking {
        assertTrue(open("book.pdf").call { it.canAnnotate() })
        assertFalse(open("nocopy.pdf").call { it.canAnnotate() })
        assertFalse(open("form.pdf").call { it.isSigned() })
        assertTrue(open("signed.pdf").call { it.isSigned() })
    }

    @Test fun drawingCanBeErasedAndUndone() = runBlocking {
        val pdf = open("book.pdf")
        val drawing = note(NOTE_INK, colour = 0xFF0000, quads = FloatArray(0)).apply { width = 4f; strokes = floatArrayOf(100f, 500f, 300f, 500f, 100f, 550f, 300f, 600f); strokeSizes = intArrayOf(2, 2) }
        val added = pdf.edit { it.addNote(drawing) }
        val both = pdf.draw(0, 600).count(::isRed)
        assertTrue("$both", both > 1000)
        val full = pdf.call { it.note(0, added.id) }
        assertEquals(listOf(2, 2), full.strokeSizes.toList())
        assertEquals(100f, full.strokes[0], 0.1f)
        assertEquals(4f, full.width, 0.01f)
        full.strokes = full.strokes.copyOf(4); full.strokeSizes = intArrayOf(2)
        pdf.edit { it.changeNote(full) }
        assertTrue(pdf.draw(0, 600).count(::isRed) in both / 4..both * 3 / 4)
        pdf.edit { it.removeNote(0, added.id) }
        assertEquals(0, pdf.draw(0, 600).count(::isRed))
        pdf.edit { it.putNoteBack(0, added.id) }
        pdf.saveTo(saved)
        assertEquals(listOf(2), open(saved).call { it.note(0, added.id) }.strokeSizes.toList())
    }

    @Test fun removedNotesCanComeBackAfterASave() = runBlocking {
        val pdf = open("book.pdf")
        val kinds = listOf(
            note(NOTE_INK, page = 1, quads = FloatArray(0)).apply { width = 4f; strokes = floatArrayOf(100f, 500f, 300f, 500f); strokeSizes = intArrayOf(2) },
            note(NOTE_HIGHLIGHT, page = 1),
            box(NOTE_TEXT, 100f, 600f, 300f, 630f, "Text", page = 1),
        )
        val added = kinds.map { kind -> pdf.edit { it.addNote(kind) } }
        pdf.saveTo(saved)
        val before = pdf.draw(1, 600)
        for (round in 1..3) {
            added.forEach { note -> pdf.edit { it.removeNote(1, note.id) } }
            pdf.saveTo(saved) // the autosave can come at any moment
            assertTrue(open(saved).call { it.notes(1) }.isEmpty())
            added.asReversed().forEach { note -> pdf.edit { it.putNoteBack(1, note.id) } }
            assertTrue(pdf.draw(1, 600).sameAs(before))
            pdf.saveTo(saved)
            val again = open(saved)
            assertEquals("round $round", 3, again.call { it.notes(1) }.size)
            assertTrue("round $round", again.draw(1, 600).sameAs(before))
        }
    }

    @Test fun textBoxInManyScripts() = runBlocking {
        val pdf = open("book.pdf")
        for ((row, text) in listOf("Hello", "\u0645\u0631\u062d\u0628\u0627", "\u0928\u092e\u0938\u094d\u0924\u0947", "\u4f60\u597d").withIndex()) {
            val top = 480f + 40 * row
            val added = pdf.edit { it.addNote(box(NOTE_TEXT, 100f, top, 300f, top + 30, text)) }
            val picture = pdf.drawPart(0, 2f, 200, (top * 2).toInt(), 400, 60)
            assertTrue("$text: ${picture.count(::isRed)}", picture.count(::isRed) > 60)
            assertEquals(16f, added.width, 0.1f)
            assertEquals(0xFF0000, added.colour)
        }
        val first = pdf.call { it.notes(0) }.first()
        first.left += 100; first.right += 100; first.text = "Moved"
        pdf.edit { it.changeNote(first) }
        pdf.saveTo(saved)
        val again = open(saved).call { it.notes(0) }.first()
        assertEquals("Moved" to 200f, again.text to again.left)
    }

    /** The picture is red at the top and empty below. */
    @Test fun pictureStandsUprightOnTurnedPages() = runBlocking {
        val picture = Bitmap.createBitmap(200, 100, Bitmap.Config.ARGB_8888)
        for (y in 0 until 50) for (x in 0 until 200) picture.setPixel(x, y, Color.RED)
        val pdf = open("turned.pdf")
        for (page in pdf.sizes.indices) {
            val added = pdf.edit { it.addPicture(box(NOTE_PICTURE, 40f, 40f, 140f, 90f, page = page), picture) }
            val drawn = pdf.drawPart(page, 2f, 80, 80, 200, 100)
            assertTrue("page $page, top", isRed(drawn.getPixel(100, 20)))
            assertFalse("page $page, see-through below", isRed(drawn.getPixel(100, 80)))
            assertEquals(NOTE_PICTURE, added.kind)
            added.left += 20; added.right += 20
            pdf.edit { it.changeNote(added) }
            assertTrue("page $page, moved", isRed(pdf.drawPart(page, 2f, 280, 80, 38, 40).getPixel(20, 20)))
        }
    }

    @Test fun formIsFilledIn() = runBlocking {
        val pdf = open("fields.pdf")
        val fields = pdf.call { it.fields(0) }.associateBy { it.label }
        assertEquals("read-only fields are left out", setOf("name", "short", "agree", "country", "twice", "one of"), fields.keys)
        assertEquals("Filled in", fields["name"]!!.value)
        assertEquals(listOf("Norway", "Spain"), fields["country"]!!.options.toList())
        assertEquals(5, fields["short"]!!.maxLength)
        val before = pdf.draw(0, 600)
        pdf.edit { it.setField(0, fields["name"]!!.id, "Zo\u00eb \u0645\u0631\u062d\u0628\u0627") }
        assertFalse(pdf.draw(0, 600).sameAs(before))
        pdf.edit { it.setField(0, fields["short"]!!.id, "123456789") }
        pdf.edit { it.setField(0, fields["agree"]!!.id, TICKED) }
        pdf.edit { it.setField(0, fields["country"]!!.id, "Spain") }
        assertEquals("the same again is no change", 0, pdf.edit { it.setField(0, fields["country"]!!.id, "Spain") })
        try { pdf.edit { it.setField(0, fields["country"]!!.id, "Atlantis") }; fail("Not a choice") } catch (_: IllegalStateException) { }
        pdf.saveTo(saved)
        val again = open(saved).call { it.fields(0) }.filter { it.label !in setOf("twice", "one of") }.associate { it.label to it.value }
        assertEquals(mapOf("name" to "Zo\u00eb \u0645\u0631\u062d\u0628\u0627", "short" to "12345", "agree" to TICKED, "country" to "Spain"), again)
        assertTrue("fields aren't notes", pdf.call { it.notes(0) }.isEmpty())
    }

    @Test fun groupsAndFieldsOnTwoPages() = runBlocking {
        val pdf = open("fields.pdf")
        val (first, second) = pdf.call { it.fields(0) }.filter { it.label == "one of" }
        assertEquals(FIELD_ONE_OF, first.type)
        suspend fun chosen() = pdf.call { it.fields(0) }.filter { it.label == "one of" }.map { it.value }
        val far = pdf.call { it.fields(1) }.single { it.label == "one of" }
        suspend fun farIsOn() = pdf.call { it.fields(1) }.single { it.label == "one of" }.value == TICKED
        val changes = listOf(0 to first, 0 to second, 1 to far, 0 to first).map { (page, field) -> pdf.edit { it.setField(page, field.id, TICKED) } }
        val states = listOf(listOf("", "") to false, listOf(TICKED, "") to false, listOf("", TICKED) to false, listOf("", "") to true, listOf(TICKED, "") to false)
        for (at in 4 downTo 1) {
            assertEquals(states[at], chosen() to farIsOn())
            pdf.edit { it.undoField(changes[at - 1]) }
        }
        assertEquals("nothing chosen, as at first", states[0], chosen() to farIsOn())
        for (at in 1..4) {
            pdf.edit { it.redoField(changes[at - 1]) }
            assertEquals(states[at], chosen() to farIsOn())
        }
        val empty = pdf.draw(1, 600)
        val twice = pdf.call { it.fields(0) }.single { it.label == "twice" }
        pdf.edit { it.setField(0, twice.id, "Both") }
        assertFalse("shows on the other page too", pdf.draw(1, 600).sameAs(empty))
        assertEquals("Both", pdf.call { it.fields(1) }.single { it.label == "twice" }.value)
    }

    @Test fun longTextsAndChoicesWithCodes() = runBlocking {
        val pdf = open("fields.pdf")
        fun id(label: String) = runBlocking { pdf.call { it.fields(0) }.single { it.label == label }.id }
        val long = "word ".repeat(1000)
        val first = pdf.edit { it.setField(0, id("name"), long) }
        assertEquals(long, pdf.call { it.fieldValue(0, id("name")) })
        val second = pdf.edit { it.setField(0, id("name"), long + "end") }
        assertTrue("a change at the end counts", second > first)
        pdf.edit { it.undoField(second) }
        assertEquals(long, pdf.call { it.fieldValue(0, id("name")) })
        pdf.edit { it.undoField(first) }
        assertEquals("Filled in", pdf.call { it.fieldValue(0, id("name")) })

        assertEquals("shown by its name", "Norway", pdf.call { it.fieldValue(0, id("country")) })
        val spain = pdf.edit { it.setField(0, id("country"), "Spain") }
        val drawn = pdf.draw(0, 600)
        pdf.edit { it.undoField(spain) }
        assertEquals("Norway", pdf.call { it.fieldValue(0, id("country")) })
        assertFalse(pdf.draw(0, 600).sameAs(drawn))
        pdf.edit { it.redoField(spain) }
        pdf.saveTo(saved)
        val again = open(saved)
        assertEquals("Spain", again.call { it.fields(0) }.single { it.label == "country" }.value)
        assertTrue("the name is drawn, not the code", again.draw(0, 600).sameAs(drawn))
        assertTrue("the code is stored", String(saved.readBytes(), Charsets.ISO_8859_1).contains("(ES)"))
    }

    @Test fun lockedInNotesAreStillVisible() = runBlocking {
        val pdf = open("fields.pdf")
        pdf.edit { it.addNote(note(NOTE_HIGHLIGHT, quads = box(72f, 300f, 300f, 340f))) }
        val before = pdf.draw(0, 600).count(::isYellow)
        pdf.edit { it.lockNotes() }
        pdf.saveTo(saved)
        val locked = open(saved)
        assertTrue(locked.call { it.notes(0) }.isEmpty() && locked.call { it.fields(0) }.isEmpty())
        assertEquals(before.toFloat(), locked.draw(0, 600).count(::isYellow).toFloat(), before * 0.05f)
    }

    @Test fun notesFromOtherAppsAreFound() = runBlocking {
        val notes = open("othernotes.pdf").call { it.notes(0) }
        assertEquals(listOf(NOTE_HIGHLIGHT, NOTE_STICKY, NOTE_OTHER), notes.map { it.kind })
        assertEquals("From another app", notes[0].text)
        assertTrue(open("othernotes.pdf").call { it.notes(1) }.isEmpty())
    }
}
