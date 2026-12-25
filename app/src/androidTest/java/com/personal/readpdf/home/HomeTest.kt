package com.personal.readpdf.home

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.MainActivity
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.engine.CrashesService
import com.personal.readpdf.engine.EngineClient
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.library.PageColours
import com.personal.readpdf.library.Position
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch

@RunWith(AndroidJUnit4::class)
class HomeTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as App

    @Before fun clean() {
        forgetEverything()
        TestDocuments.folder(app).deleteRecursively()
        TestDocuments.opened.clear()
    }

    private fun put(name: String, source: String = name): File =
        File(TestDocuments.folder(app), name).apply { parentFile!!.mkdirs(); writeBytes(testFile(source).readBytes()) }

    private fun home() = ActivityScenario.launch(MainActivity::class.java)

    private fun count(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size
    private fun pictures() = rule.onAllNodes(hasTestTag("first page"), useUnmergedTree = true).fetchSemanticsNodes().size

    private fun ActivityScenario<MainActivity>.back() {
        onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /** Answers instead of Android's file picker. Null cancels it. */
    private fun <T> picking(action: String, uri: Uri?, block: () -> T): T {
        val filter = IntentFilter(action).apply { if (action == Intent.ACTION_OPEN_DOCUMENT) addDataType("*/*") }
        val result = if (uri == null) Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null) else Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(uri))
        val monitor = instrumentation.addMonitor(filter, result, true)
        try {
            return block().also { assertEquals("the picker opened", 1, monitor.hits) }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun openMenu() {
        rule.waitUntil("the menu button", 10_000) { rule.onAllNodes(hasContentDescription("Menu")).fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithContentDescription("Menu").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Settings").assertIsDisplayed()
    }

    /** As if these had been opened earlier, the first one last. */
    private fun remember(vararg pdfs: SavedPdf) = app.library.update { it.copy(pdfs = pdfs.toList()) }

    private fun pdf(name: String, pages: Int = 30, position: Position = Position(), bookmarks: List<Bookmark> = emptyList()): SavedPdf {
        put(name, if (pages == 30) "book.pdf" else "simple.pdf")
        val fingerprint = runBlocking { app.files.open(TestDocuments.uri(name)) { _, _ -> } }.fingerprint
        return SavedPdf(fingerprint, TestDocuments.uri(name).toString(), name, 1, pages, position, bookmarks = bookmarks)
    }

    private fun openByHand(name: String, pages: Int, page: Int = 1) {
        picking(Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri(name)) {
            rule.onNodeWithText("Open a PDF").performClick()
            rule.waitForPage(page, of = pages)
        }
    }

    @Test fun emptyHomeExplainsItself() {
        home().use {
            rule.waitForText("Open your first PDF")
            rule.onNodeWithText("Open a PDF").assertIsDisplayed()
            rule.onNodeWithText("Add a folder").assertIsDisplayed()
            assertEquals("no menu yet", 0, rule.onAllNodes(hasContentDescription("Menu")).fetchSemanticsNodes().size)
        }
    }

    @Test fun recentsShowPictureNameProgress() {
        put("book.pdf"); put("simple.pdf")
        home().use { scenario ->
            rule.waitForText("Open a PDF")
            openByHand("book.pdf", pages = 30)
            rule.waitUntil(5000) { app.covers.has(app.library.data.value.pdfs[0].fingerprint) }
            app.library.update { data -> data.copy(pdfs = data.pdfs.map { it.copy(position = Position(11)) }) }
            scenario.onActivity { androidx.lifecycle.ViewModelProvider(it)[com.personal.readpdf.reader.ReaderViewModel::class.java].run { (state.value as com.personal.readpdf.reader.ReaderState.Reading).session.viewer.goTo(Position(11)) } }
            scenario.back()
            rule.waitForText("Page 12 of 30")
            openByHand("simple.pdf", pages = 3)
            rule.waitUntil(5000) { app.covers.has(app.library.data.value.pdfs[0].fingerprint) }
            scenario.back()
            rule.waitUntil(5000) { pictures() == 2 }
            rule.onNode(hasText("Continue reading") and hasText("simple.pdf")).assertIsDisplayed()
            rule.onNode(hasText("book.pdf") and hasStateDescription("Page 12 of 30")).assertIsDisplayed()
            rule.onNodeWithText("book.pdf", substring = true).performClick()
            rule.waitForPage(12, of = 30)
        }
    }

    @Test fun movedFileCanBeFoundAgain() {
        val file = put("book.pdf")
        home().use { scenario ->
            rule.waitForText("Open a PDF")
            openByHand("book.pdf", pages = 30)
            scenario.back()
            rule.waitForText("Page 1 of 30")
            app.library.update { data -> data.copy(pdfs = data.pdfs.map { it.copy(position = Position(19), bookmarks = listOf(Bookmark(4, "Here"))) }) }
            put("elsewhere/renamed.pdf", source = "book.pdf")
            file.delete()
            File(app.cacheDir, "opened").deleteRecursively()
        }
        home().use {
            rule.waitForText("File moved")
            assertEquals("the card is for files that open", 0, count("Continue reading"))
            rule.onNodeWithText("book.pdf").performClick()
            rule.waitForText("Find it")
            picking(Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("elsewhere/renamed.pdf")) {
                rule.onNodeWithText("Find it").performClick()
                rule.waitForPage(20, of = 30)
            }
        }
        val pdf = app.library.data.value.pdfs.single()
        assertEquals("renamed.pdf", pdf.name)
        assertEquals(listOf(Bookmark(4, "Here")), pdf.bookmarks)
    }

    @Test fun copyIsUsedWhenTheOtherAppIsGone() {
        val file = put("book.pdf")
        home().use { scenario ->
            rule.waitForText("Open a PDF")
            openByHand("book.pdf", pages = 30)
            scenario.back()
            file.delete() // but a copy was made when it was opened
            rule.waitForText("book.pdf")
            rule.onNodeWithText("book.pdf", substring = true).performClick()
            rule.waitForPage(1, of = 30)
        }
    }

    @Test fun lockedPdfHasNoPicture() {
        put("locked.pdf")
        home().use { scenario ->
            rule.waitForText("Open a PDF")
            picking(Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("locked.pdf")) {
                rule.onNodeWithText("Open a PDF").performClick()
                rule.waitForText("needs a password")
            }
            rule.onNode(hasSetTextAction()).performTextInput("secret")
            rule.onNodeWithText("Open").performClick()
            rule.waitForPage(1, of = 3)
            Thread.sleep(1000)
            scenario.back()
            rule.waitForText("Page 1 of 3")
            rule.onNode(hasTestTag("locked"), useUnmergedTree = true).assertIsDisplayed()
            assertEquals(0, pictures())
            assertFalse(app.covers.has(app.library.data.value.pdfs.single().fingerprint))
        }
    }

    @Test fun folderListsPdfsAndSubfolders() {
        put("Books/b.pdf", "book.pdf"); put("Books/A.PDF", "simple.pdf"); put("Books/notes.txt", "simple.pdf"); put("Books/Old/c.pdf", "simple.pdf")
        val items = runBlocking { FolderList(app).list(TestDocuments.folderUri("Books")) }
        assertEquals(listOf("Old", "A.PDF", "b.pdf"), items.map { it.name })
        assertEquals(listOf(true, false, false), items.map { it.isFolder })
        assertEquals(testFile("book.pdf").length(), items[2].size)

        app.library.update { it.copy(folders = listOf(TestDocuments.folderUri("Books").toString())) }
        home().use { scenario ->
            openMenu()
            rule.waitUntil("the number of PDFs", 5000) { rule.onAllNodes(hasText("Books") and hasText("2")).fetchSemanticsNodes().size == 1 }
            rule.onNodeWithText("Books").performClick()
            rule.waitForText("b.pdf")
            assertEquals("other files are left out", 0, count("notes"))
            rule.onNodeWithText("Old").performClick()
            rule.waitForText("c.pdf")
            rule.onNodeWithText("c.pdf").performClick()
            rule.waitForPage(1, of = 3)
            scenario.back()
            rule.waitForText("Continue reading")
            openMenu()
            rule.waitForText("b.pdf") // the folders are still unfolded
            rule.onNode(hasText("c.pdf") and isSelected()).assertIsDisplayed()
            rule.onNodeWithText("Books").performClick()
            rule.waitUntil(5000) { count("b.pdf") == 0 }
        }
    }

    @Test fun gridAndListSwitch() {
        remember(pdf("simple.pdf", pages = 3), pdf("book.pdf", position = Position(4)))
        home().use {
            rule.waitForText("Continue reading")
            assertEquals("the grid only shows it as a bar", 0, count("Page 5 of 30"))
            rule.onNodeWithContentDescription("Show as a list").performClick()
            rule.waitForText("Page 5 of 30")
        }
        home().use {
            rule.waitForText("Page 5 of 30") // still a list
            rule.onNodeWithContentDescription("Show as a grid").performClick()
            rule.waitUntil(5000) { count("Page 5 of 30") == 0 }
        }
    }

    @Test fun bigFolderShowsTheRestOnItsOwnScreen() {
        for (n in 1..7) put("Study/lecture $n.pdf", "simple.pdf")
        app.library.update { it.copy(folders = listOf(TestDocuments.folderUri("Study").toString())) }
        home().use { scenario ->
            openMenu()
            rule.onNodeWithText("Study").performClick()
            rule.waitForText("Show all 7")
            assertEquals(4, count("lecture"))
            rule.onNodeWithText("Show all 7").performClick()
            rule.waitUntil(5000) { count("lecture") == 7 }
            scenario.back()
            rule.waitUntil(5000) { rule.onAllNodes(hasContentDescription("Menu")).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun folderInsideAPickedFolderCanBePickedToo() {
        put("Books/Old/c.pdf", "simple.pdf")
        app.library.update { it.copy(folders = listOf("Books", "Books/Old").map { name -> TestDocuments.folderUri(name).toString() }) }
        home().use {
            openMenu()
            rule.onNodeWithText("Books").performClick()
            rule.waitUntil(5000) { count("Old") == 2 }
            for (n in 0..1) rule.onAllNodesWithText("Old")[n].performClick()
            rule.waitUntil(5000) { count("c.pdf") == 2 }
        }
    }

    @Test fun bookmarksOfAllPdfs() {
        remember(
            pdf("simple.pdf", pages = 3),
            pdf("book.pdf", position = Position(4), bookmarks = listOf(Bookmark(9, "Page 10"), Bookmark(19, "Exam"))),
        )
        home().use { scenario ->
            openMenu()
            rule.onNodeWithText("Bookmarks").performClick()
            rule.waitForText("Exam")
            assertEquals("only PDFs with bookmarks", 0, count("simple.pdf"))
            rule.onNodeWithText("Exam").performClick()
            rule.waitForPage(20, of = 30)
            rule.waitForText("Back to page 5")
            scenario.back()
            rule.waitForText("Exam") // back where the user came from
            scenario.back()
            rule.waitForText("Continue reading")
        }
    }

    @Test fun findByNameInRecentsAndFolders() {
        remember(pdf("simple.pdf", pages = 3), pdf("Books/Database systems.pdf", position = Position(4)))
        put("Books/Old/D\u00e4ta structures.pdf", "simple.pdf"); put("Books/other.pdf", "simple.pdf")
        app.library.update { it.copy(folders = listOf(TestDocuments.folderUri("Books").toString())) }
        home().use { scenario ->
            rule.waitForText("Find a PDF by name")
            rule.onNodeWithText("Find a PDF by name").performClick()
            rule.waitForText("Looks through")
            rule.onNode(hasSetTextAction()).performTextInput("data")
            rule.waitForText("D\u00e4ta structures.pdf")
            assertEquals("a known one in a folder is shown once", 1, count("Database systems.pdf"))
            rule.onNodeWithText("Page 5 of 30").assertIsDisplayed()
            assertEquals(0, count("other.pdf"))
            rule.onNode(hasSetTextAction()).performTextReplacement("nothing like it")
            rule.waitForText("No PDF with that name")
            rule.onNode(hasSetTextAction()).performTextReplacement("structures data")
            rule.waitForText("D\u00e4ta structures.pdf")
            rule.onNodeWithText("D\u00e4ta structures.pdf").performClick()
            rule.waitForPage(1, of = 3)
            scenario.back()
            rule.waitForText("D\u00e4ta structures.pdf") // the search is still there
            scenario.back()
            rule.waitForText("Continue reading")
        }
    }

    /** More than fit on the screen. The files don't exist. */
    private fun many() = (10..39).map { SavedPdf("many$it", TestDocuments.uri("many $it.pdf").toString(), "many $it.pdf", 1, 30, Position()) }

    @Test fun searchStaysAtTheBestMatch() {
        app.library.update { it.copy(pdfs = many()) }
        home().use {
            rule.waitForText("Find a PDF by name")
            rule.onNodeWithText("Find a PDF by name").performClick()
            rule.waitForText("Looks through")
            rule.onNode(hasSetTextAction()).performTextInput("many 2")
            rule.waitForText("many 20.pdf")
            rule.onNode(hasSetTextAction()).performTextReplacement("many")
            rule.waitUntil("the first one", 5000) { runCatching { rule.onNodeWithText("many 10.pdf").assertIsDisplayed() }.isSuccess }
        }
    }

    @Test fun searchSaysWhenItIsStillLooking() {
        remember(pdf("simple.pdf", pages = 3))
        put("Slow/hidden.pdf", "simple.pdf")
        app.library.update { it.copy(folders = listOf(TestDocuments.folderUri("Slow").toString())) }
        TestDocuments.slow = CountDownLatch(1)
        try {
            home().use {
                rule.waitForText("Find a PDF by name")
                rule.onNodeWithText("Find a PDF by name").performClick()
                rule.waitForText("Looks through")
                rule.onNode(hasSetTextAction()).performTextInput("hidden")
                rule.waitForText("Looking")
                assertEquals(0, count("No PDF with that name"))
                TestDocuments.slow.countDown()
                rule.waitForText("hidden.pdf")
                assertEquals(0, count("Looking"))
                rule.onNode(hasSetTextAction()).performTextReplacement("nothing")
                rule.waitForText("No PDF with that name")
            }
        } finally {
            TestDocuments.slow.countDown()
        }
    }

    @Test fun cardIsAtTheTopAfterFindingItsFile() {
        val book = pdf("book.pdf")
        app.library.update { it.copy(pdfs = listOf(book) + many()) }
        put("elsewhere/book.pdf", source = "book.pdf")
        File(TestDocuments.folder(app), "book.pdf").delete()
        File(app.cacheDir, "opened").deleteRecursively()
        home().use { scenario ->
            rule.waitUntil(5000) { count("File moved") > 0 }
            rule.onNodeWithText("book.pdf").performClick()
            rule.waitForText("Find it")
            picking(Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("elsewhere/book.pdf")) {
                rule.onNodeWithText("Find it").performClick()
                rule.waitForPage(1, of = 30)
            }
            scenario.back()
            rule.waitUntil("the card", 5000) { runCatching { rule.onNodeWithText("Continue reading").assertIsDisplayed() }.isSuccess }
        }
    }

    @Test fun movedFileCanBeFoundFromItsBookmark() {
        val book = pdf("book.pdf", bookmarks = listOf(Bookmark(19, "Exam")))
        remember(pdf("simple.pdf", pages = 3), book)
        put("elsewhere/book.pdf", source = "book.pdf")
        File(TestDocuments.folder(app), "book.pdf").delete()
        File(app.cacheDir, "opened").deleteRecursively()
        home().use {
            openMenu()
            rule.onNodeWithText("Bookmarks").performClick()
            rule.waitForText("Exam")
            rule.onNodeWithText("Exam").performClick()
            rule.waitForText("Find it")
            picking(Intent.ACTION_OPEN_DOCUMENT, TestDocuments.uri("elsewhere/book.pdf")) {
                rule.onNodeWithText("Find it").performClick()
                rule.waitForPage(1, of = 30)
            }
        }
        assertEquals(book.bookmarks, app.library.data.value.find(book.fingerprint)!!.bookmarks)
    }

    @Test fun removedFromRecentsKeepsPageAndBookmarks() {
        val book = pdf("book.pdf", position = Position(4), bookmarks = listOf(Bookmark(19, "Exam")))
        remember(book, pdf("simple.pdf", pages = 3))
        home().use { scenario ->
            rule.waitForText("Continue reading")
            rule.onNodeWithText("book.pdf").performTouchInput { longClick() }
            rule.waitForText("The file stays on your phone")
            rule.onNodeWithText("Remove from recents").performScrollTo().performClick() // it can be off the screen with large text
            rule.waitUntil(5000) { count("book.pdf") == 0 }
            rule.onNode(hasText("Continue reading") and hasText("simple.pdf")).assertIsDisplayed()
            assertTrue(File(TestDocuments.folder(app), "book.pdf").exists())
            assertEquals(book.bookmarks, app.library.data.value.find(book.fingerprint)!!.bookmarks)
            openByHand("book.pdf", pages = 30, page = 5)
            scenario.back()
            rule.waitForText("book.pdf")
        }
    }

    @Test fun sharesFromHome() {
        remember(pdf("book.pdf"))
        val monitor = instrumentation.addMonitor(IntentFilter(Intent.ACTION_CHOOSER), Instrumentation.ActivityResult(Activity.RESULT_OK, null), true)
        try {
            home().use {
                rule.waitForText("Continue reading")
                rule.onNodeWithText("book.pdf").performTouchInput { longClick() }
                rule.waitForText("Share")
                rule.onNodeWithText("Share").performClick()
                rule.waitUntil(5000) { monitor.hits == 1 }
            }
        } finally {
            instrumentation.removeMonitor(monitor)
        }
        val shared = File(app.cacheDir, "shared").walk().filter { it.name == "book.pdf" }.toList()
        assertEquals(testFile("book.pdf").length(), shared.single().length())
    }

    @Test fun settingsCountForAllPdfs() {
        remember(pdf("book.pdf"))
        home().use { scenario ->
            openMenu()
            rule.onNodeWithText("Settings").performClick()
            rule.waitForText("Page colours")
            rule.onNodeWithText("Dark").performClick()
            rule.onNodeWithText("Keep screen on").performClick()
            rule.waitForText("ReadPDF 0.")
            rule.waitUntil(5000) { app.library.data.value.settings.run { colours == PageColours.DARK && keepScreenOn } }
            scenario.back()
            rule.waitForText("Continue reading")
        }
    }

    @Test fun backClosesTheMenuFirst() {
        remember(pdf("book.pdf"))
        home().use { scenario ->
            openMenu()
            scenario.back()
            rule.waitUntil(5000) { runCatching { rule.onNodeWithText("Settings").assertIsNotDisplayed() }.isSuccess }
            rule.onNodeWithText("Continue reading").assertIsDisplayed()
        }
    }

    @Test fun missingFolderSaysSo() {
        app.library.update { it.copy(folders = listOf(TestDocuments.folderUri("Gone").toString())) }
        home().use {
            openMenu()
            rule.onNodeWithText("Gone").performClick()
            rule.waitForText("This folder can't be read")
        }
    }

    @Test fun refusedFolderExplainsWhy() {
        put("simple.pdf")
        home().use { scenario ->
            rule.waitForText("Open a PDF")
            openByHand("simple.pdf", pages = 3)
            scenario.back()
            openMenu()
            picking(Intent.ACTION_OPEN_DOCUMENT_TREE, null) { rule.onNodeWithText("Add a folder").performClick(); rule.waitForText("Android doesn't allow choosing Downloads itself") }
            rule.onNodeWithText("OK").performClick()
            picking(Intent.ACTION_OPEN_DOCUMENT_TREE, null) { rule.onNodeWithText("Add a folder").performClick(); rule.waitForIdle(); Thread.sleep(500) }
            assertEquals("only the first time", 0, count("Android doesn't allow"))
        }
    }

    @Test fun folderIsAddedAndRemoved() {
        put("simple.pdf"); put("Books/b.pdf", "book.pdf")
        home().use { scenario ->
            rule.waitForText("Open a PDF")
            openByHand("simple.pdf", pages = 3)
            scenario.back()
            rule.waitForText("Continue reading")
            openMenu()
            picking(Intent.ACTION_OPEN_DOCUMENT_TREE, TestDocuments.folderUri("Books")) {
                rule.onNodeWithText("Add a folder").performClick()
                rule.waitForText("Books")
            }
            rule.onNodeWithText("Books").performTouchInput { longClick() }
            rule.waitForText("The files stay where they are")
            rule.onNodeWithText("Cancel").performClick()
            rule.onNodeWithText("Settings").performClick()
            rule.waitForText("Page colours")
            rule.onNodeWithContentDescription("Remove Books").performScrollTo().performClick()
            rule.waitForText("The files stay where they are")
            rule.onNodeWithText("Remove").performClick()
            rule.waitUntil(5000) { count("Books") == 0 }
            assertTrue(app.library.data.value.folders.isEmpty())
            assertTrue(app.contentResolver.persistedUriPermissions.none { it.uri == TestDocuments.folderUri("Books") })
            assertTrue(File(TestDocuments.folder(app), "Books/b.pdf").exists())
        }
    }

    @Test fun pdfThatCrashesTheEngineIsSkipped() = runBlocking {
        put("bad.pdf", "simple.pdf"); put("good.pdf", "book.pdf")
        val broken = EngineClient(app, CrashesService::class.java)
        val working = EngineClient(app)
        try {
            val bad = FolderPictures(app, broken) { true }
            assertNull(bad.draw(TestDocuments.uri("bad.pdf")))
            val tries = TestDocuments.opened.size
            assertTrue("it was tried", tries > 0)
            assertNull(bad.draw(TestDocuments.uri("bad.pdf")))
            assertEquals("and isn't tried again", tries, TestDocuments.opened.size)
            assertNotNull(FolderPictures(app, working) { true }.draw(TestDocuments.uri("good.pdf")))
        } finally {
            broken.disconnect()
            working.disconnect()
        }
    }

    @Test fun lockedPdfThatWasNeverOpenedIsKnownToBeLocked() = runBlocking {
        put("locked.pdf")
        val pictures = FolderPictures(app, app.engine) { true }
        assertEquals(Preview.Locked, pictures.draw(TestDocuments.uri("locked.pdf")))
        val tries = TestDocuments.opened.size
        assertEquals(Preview.Locked, pictures.draw(TestDocuments.uri("locked.pdf")))
        assertEquals("and isn't opened again", tries, TestDocuments.opened.size)
    }

    @Test fun cloudFilesAreNotDownloadedForAPicture() = runBlocking {
        put("simple.pdf")
        assertNull(FolderPictures(app, app.engine).draw(TestDocuments.uri("simple.pdf")))
        assertTrue(TestDocuments.opened.isEmpty())
    }
}
