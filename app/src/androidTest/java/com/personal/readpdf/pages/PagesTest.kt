package com.personal.readpdf.pages

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import android.provider.MediaStore
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.personal.readpdf.MainActivity
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.engine.EngineClient
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.OpenResult
import com.personal.readpdf.handle
import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.openMore
import com.personal.readpdf.reader.EditingTest
import com.personal.readpdf.reader.ReaderState
import com.personal.readpdf.reader.ReaderViewModel
import com.personal.readpdf.session
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The Pages screen in the whole app. pages.pdf has 6 pages with the words unicorn1 to unicorn6. */
@RunWith(AndroidJUnit4::class)
class PagesTest : EditingTest() {
    private val file get() = File(folder, "pages.pdf")

    private fun ActivityScenario<MainActivity>.model(): ReaderViewModel {
        var model: ReaderViewModel? = null
        onActivity { model = ViewModelProvider(it)[ReaderViewModel::class.java] }
        return model!!
    }

    private fun ActivityScenario<MainActivity>.editor() = model().run { pages.value?.editor ?: (state.value as ReaderState.NewPdf).editor }

    private fun ActivityScenario<MainActivity>.openPages() {
        rule.openMore()
        rule.onNodeWithText("Edit pages").performClick()
        rule.waitForText("Tap to pick")
    }

    private fun openAll(name: String = "pages.pdf", pages: Int = 6): ActivityScenario<MainActivity> {
        put(name)
        return openMine(name, pages).also { it.openPages() }
    }

    private fun page(number: Int) = rule.onNodeWithContentDescription("Page $number")
    private fun pick(vararg numbers: Int) = numbers.forEach { page(it).performClick(); rule.waitForIdle() }
    private fun tap(text: String) { rule.onNodeWithText(text).performClick(); rule.waitForIdle() }
    private fun press(description: String) { rule.onNodeWithContentDescription(description).performClick(); rule.waitForIdle() }

    /** The pages as numbers of the original, for example 2 1 3. */
    private fun ActivityScenario<MainActivity>.order() = editor().settled.joinToString(" ") { "${it.page + 1}" }

    private fun drag(from: Int, to: Int) {
        val grid = rule.onNodeWithTag("page grid")
        val corner = grid.getBoundsInRoot()
        val start = page(from).getBoundsInRoot()
        val end = page(to).getBoundsInRoot()
        grid.performTouchInput {
            fun place(x: Dp, y: Dp) = Offset((x - corner.left).toPx(), (y - corner.top).toPx())
            down(place((start.left + start.right) / 2, (start.top + start.bottom) / 2))
            advanceEventTime(700)
            val a = place((start.left + start.right) / 2, (start.top + start.bottom) / 2)
            val b = place((end.left + end.right) / 2, (end.top + end.bottom) / 2)
            for (step in 1..8) moveTo(a + (b - a) * (step / 8f), 40)
            up()
        }
        rule.waitForIdle()
    }

    /** The unicorn on every page of a file, 0 for none. */
    private fun unicorns(file: File): String = inEngine(file) { pdf ->
        pdf.sizes.indices.map { page -> (1..6).find { n -> pdf.call { it.search(page, "unicorn$n") }.isNotEmpty() } ?: 0 }.joinToString(" ")
    }

    private fun <T> inEngine(file: File, look: suspend (OpenPdf) -> T): T = runBlocking {
        val client = EngineClient(app)
        try {
            look((OpenPdf.open(client, { file.handle() }, null) as OpenResult.Opened).pdf)
        } finally {
            client.disconnect()
        }
    }

    private fun ActivityScenario<MainActivity>.waitForSaved() = rule.waitUntil("saved", 15_000) { !editor().unsaved }
    private fun bookmarks() = app.library.data.value.pdfs.single().bookmarks

    private fun edits() = File(app.filesDir, "edits").walk().filter { it.name == "working.pdf" }.toList()

    private fun photo(name: String, width: Int, height: Int, colour: Int, turned: Boolean = false) = File(folder, name).also { file ->
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(picture).apply { drawColor(colour); drawRect(0f, 0f, width / 4f, height / 4f, Paint().apply { color = Color.BLACK }) }
        file.outputStream().use { picture.compress(if (name.endsWith("png")) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, it) }
        if (turned) ExifInterface(file).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, "secret place"); saveAttributes() }
    }

    // Changing

    @Test fun picksTurnsAndDeletes() {
        openAll().use { scenario ->
            rule.onNodeWithText("Rotate").assertIsNotEnabled()
            rule.onNodeWithText("Extract").assertIsNotEnabled()
            rule.onNodeWithText("Delete").assertIsNotEnabled()
            assertFalse("nothing to save yet", shows("Save"))
            pick(2, 3)
            page(2).assertIsSelected()
            rule.waitForText("2 picked")
            tap("Rotate")
            assertEquals("0 90 90 0 0 0", scenario.editor().settled.joinToString(" ") { "${it.turn}" })
            tap("Delete")
            rule.waitForText("2 pages deleted")
            assertEquals("1 4 5 6", scenario.order())
            assertTrue(shows("4 pages. Tap to pick"))
            rule.onNodeWithText("Undo").performClick()
            rule.waitUntil("the pages are back", 3000) { scenario.order() == "1 2 3 4 5 6" }
            press("Undo")
            assertEquals(0, scenario.editor().settled.sumOf { it.turn })
            rule.onNodeWithContentDescription("Undo").assertIsNotEnabled()
            press("Redo")
            assertEquals(180, scenario.editor().settled.sumOf { it.turn })
        }
    }

    @Test fun onePageHasToStay() {
        openAll().use { scenario ->
            pick(1)
            tap("Pick all")
            rule.waitForText("6 picked")
            tap("Delete")
            rule.waitForText("at least one page")
            assertEquals("1 2 3 4 5 6", scenario.order())
        }
    }

    @Test fun dragsAPage() {
        openAll().use { scenario ->
            drag(1, 3)
            assertEquals("2 3 1 4 5 6", scenario.order())
            assertEquals("a moved page isn't picked", emptySet<Long>(), scenario.editor().picked)
            drag(6, 1)
            assertEquals("6 2 3 1 4 5", scenario.order())
        }
    }

    @Test fun dragsAllPickedPagesTogether() {
        openAll().use { scenario ->
            pick(1, 5)
            drag(5, 3)
            val order = scenario.order().split(" ")
            assertEquals("they stay together", 1, order.indexOf("5") - order.indexOf("1"))
            assertEquals(2, scenario.editor().picked.size)
        }
    }

    @Test fun holdingWithoutMovingChangesNothing() {
        openAll().use { scenario ->
            drag(2, 2)
            assertEquals("1 2 3 4 5 6", scenario.order())
            assertFalse("nothing to save", scenario.editor().unsaved)
            assertFalse("nothing to undo", scenario.editor().canUndo)
        }
    }

    @Test fun movesWithoutDragging() { // what TalkBack offers
        openAll().use { scenario ->
            fun action(page: Int, name: String) = rule.runOnUiThread { page(page).fetchSemanticsNode().config[SemanticsActions.CustomActions].single { it.label == name }.action() }
            action(1, "Move later")
            rule.waitForIdle()
            assertEquals("2 1 3 4 5 6", scenario.order())
            action(6, "Move later") // there is no later place
            action(6, "Move earlier")
            rule.waitForIdle()
            assertEquals("2 1 3 4 6 5", scenario.order())
        }
    }

    @Test fun turningThePhoneKeepsEverything() {
        openAll().use { scenario ->
            drag(1, 3)
            pick(2)
            scenario.recreate()
            rule.waitForText("1 picked")
            assertEquals("2 3 1 4 5 6", scenario.order())
            press("Undo")
            assertEquals("1 2 3 4 5 6", scenario.order())
        }
    }

    // Saving

    @Test fun savesAndStaysOnTheScreen() {
        openAll().use { scenario ->
            drag(1, 3)
            tap("Save")
            scenario.waitForSaved()
            rule.waitForText("Saved")
            assertEquals("2 3 1 4 5 6", unicorns(file))
            assertTrue("still there", shows("Tap to pick"))
            tap("Done")
            rule.waitForPage(3, of = 6) // the page that was being read
            assertFalse(scenario.session().changes.unsaved)
        }
    }

    @Test fun doneShowsThePagesAsTheyAreNow() {
        openAll().use { scenario ->
            pick(1, 2)
            tap("Delete")
            tap("Done")
            rule.waitForPage(1, of = 4)
            assertTrue("not in the file yet", scenario.session().changes.unsaved)
            assertEquals("1 2 3 4 5 6", unicorns(file))
            assertFalse("the user did it just now", shows("still here"))
            showBars()
            rule.onNodeWithText("Save").performClick()
            rule.waitUntil("saved", 15_000) { !scenario.session().changes.unsaved }
            assertEquals("3 4 5 6", unicorns(file))
        }
    }

    @Test fun undoingEverythingLeavesNothingToSave() {
        openAll().use { scenario ->
            pick(1)
            tap("Rotate")
            rule.waitUntil("written", 10_000) { edits().isNotEmpty() }
            press("Undo")
            assertFalse(shows("Save"))
            press("Pick none")
            tap("Done")
            rule.waitForPage(1, of = 6)
            rule.waitUntil("nothing unsaved", 5000) { !scenario.session().changes.unsaved && edits().isEmpty() }
        }
    }

    @Test fun discardingBringsTheFileAndTheBookmarksBack() {
        put("pages.pdf")
        openMine("pages.pdf", 6).use { scenario ->
            scenario.withSession { it.setBookmarks { listOf(Bookmark(0, "first"), Bookmark(4, "fifth")) } }
            scenario.openPages()
            pick(1)
            tap("Delete")
            tap("Done")
            rule.waitForPage(1, of = 5)
            assertEquals(listOf(Bookmark(3, "fifth")), bookmarks())
            scenario.closeFromHome("pages.pdf")
            rule.waitForText("Save your changes?")
            tap("Discard changes")
            rule.waitUntil("closed", 10_000) { scenario.model().state.value == ReaderState.Closed }
        }
        assertEquals(listOf(Bookmark(0, "first"), Bookmark(4, "fifth")), bookmarks())
        assertEquals(6, app.library.data.value.pdfs.single().pageCount)
        assertEquals("1 2 3 4 5 6", unicorns(file))
        openMine("pages.pdf", 6).close()
    }

    @Test fun pagesSurviveTheEndOfTheApp() {
        openAll().use {
            pick(6)
            tap("Delete")
        } // closed without saving
        runBlocking { app.closing?.join() }
        assertEquals("1 2 3 4 5 6", unicorns(file))
        openMine("pages.pdf", 5).use { scenario ->
            assertTrue(scenario.session().changes.unsaved)
            rule.waitForText("still here")
        }
    }

    @Test fun unsavedNotesMoveWithTheirPage() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.openPages()
            assertTrue("the highlight isn't saved yet", shows("Save"))
            rule.onNodeWithTag("page grid").performScrollToNode(hasContentDescription("Page 1"))
            pick(1)
            tap("Delete")
            tap("Done")
            rule.waitForPage(1, of = 29)
            scenario.waitForNotes(1, page = 0)
            showBars()
            tap("Save")
            rule.waitUntil("the highlight in the library", 15_000) { app.library.data.value.pdfs.single().highlights.singleOrNull()?.page == 0 }
        }
    }

    @Test fun readingGoesOnAtTheSamePage() {
        put("pages.pdf")
        openMine("pages.pdf", 6).use { scenario ->
            scenario.withSession { it.jumpTo(4) }
            rule.waitForPage(5, of = 6)
            scenario.openPages()
            rule.onNodeWithTag("page grid").performScrollToNode(hasContentDescription("Page 1"))
            pick(1)
            tap("Delete")
            tap("Done")
            rule.waitForPage(4, of = 5)
        }
    }

    // Adding

    @Test fun addsAnotherPdfBehindThePickedPage() {
        put("simple.pdf")
        openAll().use { scenario ->
            pick(2)
            tap("Add")
            rule.waitForText("after page 2")
            picking(Intent.ACTION_OPEN_DOCUMENT, listOf(TestDocuments.uri("simple.pdf"))) {
                tap("From another PDF")
                rule.waitForText("3 pages added")
            }
            assertEquals(listOf(0, 0, 1, 1, 1, 0, 0, 0, 0), scenario.editor().settled.map { it.source })
            assertEquals(3, scenario.editor().picked.size)
            press("Pick none")
            tap("Save")
            scenario.waitForSaved()
            assertEquals("1 2 0 0 0 3 4 5 6", unicorns(file))
        }
    }

    @Test fun saysWhyAPdfWasNotAdded() {
        put("locked.pdf"); put("notpdf.pdf"); put("simple.pdf")
        openAll().use { scenario ->
            tap("Add")
            rule.waitForText("They go at the end")
            picking(Intent.ACTION_OPEN_DOCUMENT, listOf("locked.pdf", "simple.pdf", "notpdf.pdf").map(TestDocuments::uri)) {
                tap("From another PDF")
                rule.waitForText("locked.pdf wasn't added. It has a password.")
                rule.waitForText("notpdf.pdf wasn't added. It's damaged", 15_000)
            }
            assertEquals("the good one is there", 9, scenario.editor().settled.size)
        }
    }

    @Test fun photosBecomePages() {
        photo("wide.jpg", 3000, 1500, Color.RED)
        photo("tall.png", 600, 1200, Color.GREEN)
        photo("turned.jpg", 1600, 1200, Color.BLUE, turned = true)
        File(folder, "nophoto.jpg").writeText("no photo")
        openAll().use { scenario ->
            tap("Add")
            picking(MediaStore.ACTION_PICK_IMAGES, listOf("wide.jpg", "tall.png", "turned.jpg", "nophoto.jpg").map(TestDocuments::uri)) {
                tap("Photos")
                rule.waitUntil("3 pages", 15_000) { scenario.editor().settled.size == 9 }
                rule.waitForText("1 photo couldn't be read")
            }
            press("Pick none")
            tap("Save")
            scenario.waitForSaved()
        }
        inEngine(file) { pdf ->
            val (wide, tall, turned) = pdf.sizes.drop(6)
            assertTrue("$wide", wide.width > wide.height)
            assertTrue("$tall", tall.height > tall.width)
            assertTrue("$turned", turned.height > turned.width)
            val drawn = pdf.draw(8, 300)
            assertEquals("the black corner went to the right", true, drawn.getPixel(drawn.width - 45, 45).let { Color.red(it) + Color.green(it) + Color.blue(it) } < 60)
            assertTrue("blue", Color.blue(drawn.getPixel(drawn.width / 2, drawn.height / 2)) > 200)
        }
        assertFalse("no place of the photo", file.readBytes().toString(Charsets.ISO_8859_1).contains("secret place"))
    }

    // Extracting

    @Test fun extractsPickedPagesIntoAnotherFile() {
        File(folder, "some.pdf").createNewFile()
        openAll().use { scenario ->
            pick(3, 5)
            tap("Extract")
            rule.waitForText("Extract 2 pages")
            picking(TestDocuments.uri("some.pdf")) {
                tap("Save to the phone")
                rule.waitUntil("the new PDF", 10_000) { File(folder, "some.pdf").length() > 0 && !shows("Saving") }
            }
            assertEquals("3 5", unicorns(File(folder, "some.pdf")))
            assertFalse("this one stays as it is", scenario.editor().unsaved)
            assertEquals(6, scenario.editor().settled.size)
        }
        assertEquals("1 2 3 4 5 6", unicorns(file))
    }

    // PDFs that can't be changed

    @Test fun protectedPdfKeepsItsPassword() {
        put("locked.pdf")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { ViewModelProvider(it)[ReaderViewModel::class.java].open(TestDocuments.uri("locked.pdf"), fromOtherApp = false) }
            rule.waitForText("needs a password")
            rule.onNode(hasSetTextAction()).performTextInput("secret")
            tap("Open")
            rule.waitForPage(1, of = 3)
            scenario.openPages()
            pick(1)
            tap("Delete")
            tap("Save")
            scenario.waitForSaved()
            tap("Done")
            rule.waitForPage(1, of = 2)
        }
        runBlocking {
            val client = EngineClient(app)
            try {
                assertEquals(OpenResult.NeedsPassword, OpenPdf.open(client, { file("locked.pdf").handle() }, null))
                assertEquals(2, (OpenPdf.open(client, { file("locked.pdf").handle() }, "secret") as OpenResult.Opened).pdf.sizes.size)
            } finally {
                client.disconnect()
            }
        }
    }

    @Test fun anotherPdfCanBeOpenedMeanwhile() {
        put("simple.pdf")
        openAll().use { scenario ->
            pick(1)
            tap("Delete")
            scenario.onActivity { ViewModelProvider(it)[ReaderViewModel::class.java].open(TestDocuments.uri("simple.pdf"), fromOtherApp = true) }
            rule.waitForPage(1, of = 3)
            assertFalse(shows("Tap to pick"))
            scenario.onActivity { ViewModelProvider(it)[ReaderViewModel::class.java].open(TestDocuments.uri("pages.pdf"), fromOtherApp = false) }
            rule.waitForPage(1, of = 5) // the deletion is still there
            assertTrue(scenario.session().changes.unsaved)
        }
    }

    @Test fun respectsTheAuthor() {
        put("nocopy.pdf")
        openMine("nocopy.pdf", inEngine(testFile("nocopy.pdf")) { it.sizes.size }).use {
            rule.openMore()
            rule.onNodeWithText("Edit pages").performClick()
            rule.waitForText("doesn't allow changing its pages")
            assertFalse(shows("Tap to pick"))
        }
    }

    @Test fun signedPdfIsSavedAsACopy() {
        File(folder, "copy.pdf").createNewFile()
        put("signed.pdf")
        val count = inEngine(testFile("signed.pdf")) { it.sizes.size }
        val before = file("signed.pdf").readBytes()
        openMine("signed.pdf", count).use { scenario ->
            scenario.openPages()
            pick(1)
            tap("Rotate")
            press("Pick none")
            tap("Save")
            rule.waitForText("digital signature")
            picking(TestDocuments.uri("copy.pdf")) {
                tap("Save a copy")
                rule.waitUntil("the copy is being read", 15_000) { scenario.model().pages.value == null && runCatching { scenario.session().file.name }.getOrNull() == "copy.pdf" }
            }
        }
        assertArrayEquals("the original stays", before, file("signed.pdf").readBytes())
    }

    @Test fun signedPdfIsRecognisedWithoutTheSignedPage() {
        put("signed.pdf"); put("simple.pdf")
        val before = file("signed.pdf").readBytes()
        openMine("signed.pdf", 1).use { scenario ->
            scenario.openPages()
            tap("Add")
            picking(Intent.ACTION_OPEN_DOCUMENT, listOf(TestDocuments.uri("simple.pdf"))) {
                tap("From another PDF")
                rule.waitForText("3 pages added")
            }
            press("Pick none")
            pick(1)
            tap("Delete")
            tap("Save")
            rule.waitUntil("an answer", 15_000) { shows("digital signature") || !scenario.editor().unsaved }
            assertArrayEquals("the original stays", before, file("signed.pdf").readBytes())
            assertTrue(shows("digital signature"))
        }
    }

    private fun file(name: String) = File(folder, name)

    // New PDFs

    private fun ActivityScenario<MainActivity>.make(choice: String, action: String, names: List<String>) {
        rule.waitUntil("the menu button", 10_000) { rule.onAllNodes(hasContentDescription("Menu")).fetchSemanticsNodes().isNotEmpty() }
        press("Menu")
        tap("Make a PDF")
        picking(action, names.map(TestDocuments::uri)) {
            tap(choice)
            rule.waitUntil("the new PDF", 15_000) { model().state.value is ReaderState.NewPdf }
        }
        rule.waitForText("New PDF, ")
    }

    private fun home(): ActivityScenario<MainActivity> { // the first-launch screen has no sidebar
        put("book.pdf")
        openMine().close()
        return ActivityScenario.launch(MainActivity::class.java)
    }

    @Test fun combinesPdfs() {
        put("pages.pdf"); put("simple.pdf")
        File(folder, "new.pdf").createNewFile()
        home().use { scenario ->
            scenario.make("Combine PDFs", Intent.ACTION_OPEN_DOCUMENT, listOf("simple.pdf", "pages.pdf"))
            assertEquals(9, scenario.editor().settled.size)
            rule.onNodeWithContentDescription("Undo").assertIsNotEnabled()
            picking(TestDocuments.uri("new.pdf")) {
                tap("Save")
                rule.waitForPage(1, of = 9)
            }
            assertEquals("new.pdf", scenario.session().file.name)
        }
        assertEquals("0 0 0 1 2 3 4 5 6", unicorns(File(folder, "new.pdf")))
    }

    @Test fun makesAPdfFromPhotos() {
        photo("a.jpg", 800, 600, Color.RED); photo("b.jpg", 600, 800, Color.GREEN)
        home().use { scenario ->
            scenario.make("From photos", MediaStore.ACTION_PICK_IMAGES, listOf("a.jpg", "b.jpg"))
            assertEquals(2, scenario.editor().settled.size)
            scenario.back()
            rule.waitForText("Save your new PDF?")
            tap("Don't save")
            rule.waitUntil("Home", 10_000) { rule.onAllNodes(hasContentDescription("Menu")).fetchSemanticsNodes().isNotEmpty() }
        }
        rule.waitUntil("nothing is left behind", 5000) { app.pages.listFiles().isNullOrEmpty() }
    }
}
