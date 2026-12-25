package com.personal.readpdf.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.engine.NOTE_HIGHLIGHT
import com.personal.readpdf.files.Saving
import com.personal.readpdf.files.FileUnavailable
import com.personal.readpdf.engine.NOTE_STICKY
import com.personal.readpdf.engine.Note
import com.personal.readpdf.files.sha256
import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.pages
import com.personal.readpdf.session
import com.personal.readpdf.showBars
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MarkupTest : EditingTest() {
    @Test fun highlightIsSavedIntoTheFile() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.withSession { it.setBookmarks { listOf(Bookmark(7, "Mine")) } }
            scenario.mark("Highlight")
            val note = scenario.waitForNotes(1).single()
            assertTrue("the marked word", note.marked.isNotBlank() && ' ' !in note.marked)
            assertEquals("the user's file is only written by Save", testFile("book.pdf").length(), book.length())
            rule.showBars()
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("Saved")
            assertEquals(NOTE_HIGHLIGHT, notesIn(book).single().kind)
            assertFalse(scenario.session().changes.unsaved)
            val saved = app.library.data.value.pdfs.single()
            assertEquals("page and bookmarks go with it", listOf(Bookmark(7, "Mine")), saved.bookmarks)
            assertEquals(1, saved.position.page)
            scenario.mark("Underline", y = 180f)
            scenario.waitForNotes(2)
            rule.showBars()
            rule.onNodeWithText("Save").performClick()
            rule.waitUntil("saved again", 10_000) { !scenario.session().changes.unsaved }
            assertEquals(2, notesIn(book).size)
        }
    }

    @Test fun savedHighlightsAreListedOnHome() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            val word = scenario.waitForNotes(1).single().marked
            scenario.closeFromHome()
            rule.waitForText("Save your changes?")
            rule.onAllNodes(hasText("Save"))[0].performClick()
            rule.waitForText("Continue reading")
            rule.waitUntil("remembered", 5000) { app.library.data.value.pdfs.single().highlights.singleOrNull()?.text == word }
            rule.onNodeWithContentDescription("Menu").performClick()
            rule.onNodeWithText("Highlights").performClick()
            rule.onNodeWithText(word).performClick()
            rule.waitForPage(2, of = 30)
        }
    }

    @Test fun undoAndRedo() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.openMarkup()
            rule.onNodeWithContentDescription("Undo").performClick()
            scenario.waitForNotes(0)
            assertFalse("as it was", scenario.session().changes.unsaved)
            rule.onNodeWithContentDescription("Redo").performClick()
            scenario.waitForNotes(1)
            rule.onNodeWithContentDescription("Undo").performClick()
            scenario.waitForNotes(0)
            rule.onNodeWithText("Done").performClick()
            rule.waitForIdle()
            scenario.closeFromHome()
            rule.waitUntil("closed without a question", 5000) { !shows("Save your changes") && app.library.data.value.open.isEmpty() }
        }
        runBlocking { app.closing?.join() }
        assertTrue(File(app.filesDir, "edits").list().isNullOrEmpty())
    }

    @Test fun discardLeavesTheFileAlone() {
        put("book.pdf")
        val before = sha256(book.inputStream())
        openMine().use { scenario ->
            scenario.mark("Strike through")
            scenario.waitForNotes(1)
            scenario.closeFromHome()
            rule.waitForText("Save your changes?")
            rule.onNodeWithText("Discard changes").performClick()
            rule.waitForText("Continue reading")
        }
        assertEquals(before, sha256(book.inputStream()))
        openMine(page = 2).use { scenario ->
            Thread.sleep(500)
            assertTrue(scenario.session().changes.notesOn(1).isEmpty())
            assertFalse(scenario.session().changes.unsaved)
        }
    }

    @Test fun unsavedChangesComeBack() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.onActivity { it.finish() } // no time for a question
        }
        assertTrue(notesIn(book).isEmpty())
        openMine(page = 2).use { scenario ->
            rule.waitForText("Your unsaved changes are still here")
            scenario.withSession { it.jumpTo(1) }
            scenario.waitForNotes(1)
            rule.showBars()
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("Saved")
        }
        assertEquals(1, notesIn(book).size)
    }

    @Test fun lentFileIsSavedAsACopy() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            rule.showBars()
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("may only read the file")
            val copy = put("copy.pdf", "book.pdf").apply { writeBytes(ByteArray(0)) }
            picking(TestDocuments.uri("copy.pdf")) {
                rule.onNodeWithText("Save a copy").performClick()
                rule.waitUntil("reading the copy", 10_000) { runCatching { scenario.session().file.name == "copy.pdf" }.getOrDefault(false) }
            }
            assertEquals(1, notesIn(copy).size)
            rule.waitForPage(2, of = 30)
            assertFalse(scenario.session().changes.unsaved)
        }
    }

    @Test fun aWorkingCopyWithoutTheNotesIsNeverSaved() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            val changes = scenario.session().changes
            assertTrue(runBlocking { changes.flush() })
            val working = File(app.filesDir, "edits").walk().single { it.name == "working.pdf" }
            val good = working.readBytes()
            for (bad in listOf("book.pdf", "turned.pdf")) { // one without the note, one with other pages
                working.writeBytes(testFile(bad).readBytes())
                assertEquals(bad, Saving.FAILED, runBlocking { changes.save { throw AssertionError("The user's file is written") } })
                assertTrue(bad, runCatching { runBlocking { changes.withCurrent { } } }.exceptionOrNull() is FileUnavailable)
            }
            working.writeBytes(good)
            assertEquals(Saving.SAVED, runBlocking { changes.save { Saving.SAVED } })
        }
    }

    /** Some apps lend every PDF under the same address. */
    @Test fun anotherPdfAtTheSameLentAddressOpensAsItself() {
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(1, of = 30)
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.onActivity { it.finish() }
        }
        openAsOtherApp("turned.pdf").use { rule.waitForPage(1, of = 4) }
        openAsOtherApp("book.pdf").use { scenario ->
            rule.waitForPage(2, of = 30)
            scenario.waitForNotes(1) // the changes to the first one aren't lost
        }
    }

    @Test fun fileChangedByAnotherAppIsNotOverwritten() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            put("book.pdf", "simple.pdf")
            rule.showBars()
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("Another app changed this file")
        }
        assertEquals(testFile("simple.pdf").length(), book.length())
    }

    @Test fun noteOnMarkedText() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Note")
            rule.waitUntil(5000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(hasSetTextAction()).performTextInput("Ask about this")
            rule.onNodeWithText("Done").performClick()
            val note = scenario.waitForNotes(1).single()
            assertEquals("Ask about this", note.text)
            rule.waitForIdle()
            rule.pages().performTouchInput { click(scenario.session().viewer.toScreen(1, note.quads[0] + 5, note.quads[1] + 5)) }
            rule.waitForText("Ask about this")
            rule.onNodeWithContentDescription("Pink").performClick()
            rule.onNodeWithText("Done").performClick()
            rule.waitUntil("pink", 5000) { scenario.session().changes.notesOn(1).singleOrNull()?.colour == 0xFF9EC7 }
            rule.pages().performTouchInput { click(scenario.session().viewer.toScreen(1, note.quads[0] + 5, note.quads[1] + 5)) }
            rule.waitForText("Ask about this")
            rule.onNodeWithText("Delete").performClick()
            scenario.waitForNotes(0)
            rule.waitForText("Note deleted")
            rule.onNodeWithText("Undo").performClick()
            assertEquals("Ask about this", scenario.waitForNotes(1).single().text)
        }
    }

    @Test fun fingerMarksTextWhileTheToolIsOn() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.withSession { it.jumpTo(1) }
            rule.waitForPage(2, of = 30)
            scenario.openMarkup()
            val scroll = scenario.session().viewer.scroll
            val (from, to) = scenario.session().viewer.run { toScreen(1, 105f, 190f) to toScreen(1, 300f, 208f) }
            rule.pages().performTouchInput { down(from); repeat(10) { moveBy((to - from) / 10f) }; up() }
            val note = scenario.waitForNotes(1).single()
            assertTrue("two lines", note.quads.size >= 16)
            assertEquals("the page doesn't move", scroll, scenario.session().viewer.scroll)
            rule.pages().performTouchInput { // two fingers scroll
                down(0, center); down(1, center + Offset(100f, 0f))
                repeat(10) { moveBy(0, Offset(0f, -40f)); moveBy(1, Offset(0f, -40f)) }
                up(0); up(1)
            }
            rule.waitUntil("scrolled", 3000) { scenario.session().viewer.scroll != scroll }
            assertEquals(1, scenario.session().changes.notesOn(1).size)
            scenario.back()
            rule.waitUntil("the tools are gone", 3000) { !shows("Done") }
        }
    }

    @Test fun stickyNote() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.withSession { it.jumpTo(1) }
            rule.waitForPage(2, of = 30)
            scenario.openMarkup()
            rule.onNodeWithContentDescription("Note").performClick()
            rule.pages().performTouchInput { click(scenario.session().viewer.toScreen(1, 300f, 400f)) }
            rule.waitUntil(5000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
            rule.onNode(hasSetTextAction()).performTextInput("Here")
            rule.onAllNodes(hasText("Done")).fetchSemanticsNodes().let { rule.onAllNodes(hasText("Done"))[it.size - 1].performClick() }
            val note = scenario.waitForNotes(1).single()
            assertEquals(NOTE_STICKY, note.kind)
            assertEquals(292f, note.left, 2f)
        }
    }

    @Test fun changesSurviveTheEngine() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            rule.waitUntil("written", 10_000) { File(app.filesDir, "edits").walk().any { it.name == "working.pdf" } }
            Thread.sleep(500)
            runBlocking { runCatching { app.engine.call { it.stop() } } }
            scenario.mark("Underline", y = 180f)
            assertTrue("the first one is still there", scenario.waitForNotes(2).any { it.kind == NOTE_HIGHLIGHT })
            scenario.withSession { assertTrue(it.changes.canUndo) }
            assertTrue(scenario.session().changes.unsaved)
        }
    }

    @Test fun authorDoesNotAllowNotes() {
        put("nocopy.pdf")
        openMine("nocopy.pdf", pages = 3).use { scenario ->
            scenario.withSession { session -> session.jumpTo(1) }
            rule.waitForPage(2, of = 3)
            scenario.mark("Highlight")
            rule.waitForText("doesn't allow notes")
            assertFalse(scenario.session().changes.unsaved)
        }
    }

    @Test fun signedPdfIsOnlySavedAsACopy() {
        put("signed.pdf")
        openMine("signed.pdf", pages = 1).use { scenario ->
            runBlocking { scenario.session().changes.add(newNote(NOTE_HIGHLIGHT, 0, 0xFFE14D, floatArrayOf(72f, 104f, 300f, 104f, 72f, 118f, 300f, 118f))) }
            rule.showBars()
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("digital signature")
        }
        assertEquals(testFile("signed.pdf").length(), File(folder, "signed.pdf").length())
    }

    @Test fun listOfNotesLeadsToThem() {
        put("othernotes.pdf")
        openMine("othernotes.pdf", pages = 2).use { scenario ->
            scenario.withSession { it.jumpTo(1) }
            rule.waitForPage(2, of = 2)
            rule.showBars()
            rule.onNodeWithText("More").performClick()
            rule.waitForText("Notes")
            rule.onNodeWithText("Notes").performClick()
            rule.waitForText("From another app")
            rule.waitForText("A sticky note")
            rule.waitForText("Something another app added")
            rule.onNodeWithText("A sticky note").performClick()
            rule.waitForPage(1, of = 2)
        }
    }

    @Test fun sharingIncludesUnsavedChanges() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            val file = File(app.cacheDir, "current.pdf")
            fun current() = runBlocking {
                scenario.session().changes.withCurrent { now -> android.os.ParcelFileDescriptor.AutoCloseInputStream(now.open()).use { from -> file.outputStream().use { from.copyTo(it) } } }
            }
            current()
            assertEquals(1, notesIn(file).size)
            assertTrue(notesIn(book).isEmpty())
            runBlocking {
                scenario.session().changes.run {
                    save { edits -> app.saver.save(com.personal.readpdf.files.UserFile(app.contentResolver, scenario.session().file.uri), edits.file, edits.originalSha256) }
                    undo()
                    flush()
                    redo()
                }
            }
            current()
            assertEquals("right after redo", 1, notesIn(file).size)
        }
    }

    @Test fun changesMadeWhileCopyingAreInTheCopy() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            val changes = scenario.session().changes
            val version = changes.version
            scenario.mark("Underline", y = 180f)
            scenario.waitForNotes(2)
            assertFalse("not thrown away with an older copy", runBlocking { changes.discard(version) })
            assertTrue(changes.unsaved)
            assertTrue(runBlocking { changes.discard(changes.version) })
        }
    }

    @Test fun oldUndoButtonDoesNotTouchNewerChanges() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            val note = scenario.waitForNotes(1).single()
            val changes = scenario.session().changes
            val deleted = runBlocking { changes.remove(note) }!!
            scenario.mark("Underline", y = 180f)
            scenario.waitForNotes(1)
            runBlocking { changes.undo(only = deleted) }
            assertEquals(1, changes.notesOn(1).size)
            runBlocking { changes.undo(); changes.undo(only = deleted) }
            assertEquals(NOTE_HIGHLIGHT, changes.notesOn(1).single().kind)
        }
    }

    @Test fun changeRightAfterAnEngineCrashIsKept() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            val changes = scenario.session().changes
            fun mark(y: Float) = newNote(NOTE_HIGHLIGHT, 1, 0xFFE14D, floatArrayOf(72f, y, 300f, y, 72f, y + 14, 300f, y + 14))
            runBlocking {
                assertTrue(changes.flush())
                runCatching { app.engine.call { it.stop() } }
                val first = async { changes.add(mark(300f)) } // this one meets the dead engine
                val second = async { changes.add(mark(400f)) } // and this one already waits
                first.await(); second.await()
                assertTrue(changes.flush())
            }
            val shown = changes.notesOn(1).size
            assertTrue("$shown", shown >= 2)
            val kept = File(app.filesDir, "edits").walk().single { it.name == "working.pdf" }
            assertEquals("everything that shows is stored", shown, notesIn(kept).size)
        }
    }

    /** The engine is asked whether notes are allowed, and starts again for that. */
    @Test fun firstChangeAfterAnEngineCrashCounts() {
        put("book.pdf")
        openMine().use { scenario ->
            val changes = scenario.session().changes
            val note = newNote(NOTE_HIGHLIGHT, 1, 0xFFE14D, floatArrayOf(72f, 300f, 300f, 300f, 72f, 314f, 300f, 314f))
            runBlocking {
                runCatching { app.engine.call { it.stop() } }
                assertNotNull(changes.add(note))
            }
            rule.waitForIdle()
            assertTrue(changes.unsaved)
            assertTrue(runBlocking { changes.flush() })
            assertEquals(1, notesIn(File(app.filesDir, "edits").walk().single { it.name == "working.pdf" }).size)
            scenario.closeFromHome()
            rule.waitForText("Save your changes?")
        }
    }

    @Test fun savingWhenTheEngineLostChangesDoesNotSaySaved() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            val changes = scenario.session().changes
            fun mark(y: Float) = newNote(NOTE_HIGHLIGHT, 1, 0xFFE14D, floatArrayOf(72f, y, 300f, y, 72f, y + 14, 300f, y + 14))
            fun loseOneAnd(then: suspend () -> Unit) = runBlocking {
                delay(1500) // the autosave of an earlier change shouldn't come in between
                assertTrue(changes.flush())
                changes.add(mark(300f))
                runCatching { app.engine.call { it.stop() } }
                val autosave = async { changes.flush() } // meets the dead engine
                val next = async { then() } // and this already waits
                autosave.await(); next.await()
            }
            loseOneAnd { assertEquals(Saving.FAILED, changes.save { Saving.SAVED }) }
            loseOneAnd { assertTrue("no old version is copied", runCatching { changes.withCurrent { } }.exceptionOrNull() is FileUnavailable) }
            assertEquals("the next time it works", Saving.SAVED, runBlocking { changes.save { Saving.SAVED } })
        }
    }

    @Test fun lockedCopyOfAMissingFileOnlySaysSo() {
        put("book.pdf")
        openMine().use { scenario ->
            book.delete()
            File(app.cacheDir, "opened").deleteRecursively()
            rule.showBars()
            rule.onNodeWithText("Share").performClick()
            rule.waitForText("Share with notes locked in")
            rule.onNodeWithText("Share with notes locked in").performClick()
            rule.waitForText("prepared for sharing")
            scenario.withSession { assertEquals(30, it.viewer.sizes.size) }
        }
    }
}
