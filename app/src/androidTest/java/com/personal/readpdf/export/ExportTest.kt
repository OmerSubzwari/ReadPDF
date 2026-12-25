package com.personal.readpdf.export

import android.app.Activity
import android.app.Instrumentation
import android.content.ContentUris
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsEnabled
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.MainActivity
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.engine.NOTE_HIGHLIGHT
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.reader.ReaderViewModel
import com.personal.readpdf.reader.newNote
import com.personal.readpdf.session
import com.personal.readpdf.showBars
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipInputStream

@RunWith(AndroidJUnit4::class)
class ExportTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val folder = TestDocuments.folder(app)
    private val shared = File(app.cacheDir, "shared")

    @Before fun clean() {
        forgetEverything()
        folder.deleteRecursively()
        shared.deleteRecursively()
        gallery().forEach { app.contentResolver.delete(it, null, null) }
    }

    @After fun cleanGallery() = gallery().forEach { app.contentResolver.delete(it, null, null) }

    /** This app's pictures in the gallery, also those that aren't finished. */
    private fun gallery(): List<Uri> {
        val all = MediaStore.setIncludePending(MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
        return app.contentResolver.query(all, arrayOf(MediaStore.Images.Media._ID), "${MediaStore.Images.Media.RELATIVE_PATH} LIKE '%ReadPDF%'", null, MediaStore.Images.Media._ID)!!.use { rows ->
            List(rows.count) { rows.moveToPosition(it); ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, rows.getLong(0)) }
        }
    }

    private fun name(uri: Uri) = app.contentResolver.query(uri, arrayOf(MediaStore.Images.Media.DISPLAY_NAME), null, null, null)!!.use { it.moveToFirst(); it.getString(0) }
    private fun newFile(name: String): Uri = File(TestDocuments.folder(app), name).createNewFile().let { TestDocuments.uri(name) }
    private fun picture(uri: Uri) = app.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) }

    /** Not the one of the screen, which would take the outcome away. */
    private val exports = Exports(app, CoroutineScope(Dispatchers.Main))

    /** Does what the screen does and waits until it is over. */
    private fun ActivityScenario<MainActivity>.export(choice: ExportChoice, to: Uri? = null, share: Boolean = false): Outcome {
        val session = session()
        onActivity { if (share) exports.share(session, choice) else exports.save(session, choice, to) }
        return runBlocking { withTimeout(20_000) { exports.outcomes.receive() } }
    }

    private fun open(name: String, pages: Int, test: (ActivityScenario<MainActivity>) -> Unit) = openAsOtherApp(name).use {
        rule.waitForPage(1, pages)
        test(it)
    }

    private fun nothingIsLeft() {
        assertEquals("pages that were read", emptyList<String>(), app.pages.walk().filter { it.isFile }.map { it.name }.toList())
        assertEquals("files to share", emptyList<String>(), shared.walk().filter { it.isFile }.map { it.name }.toList())
    }

    private fun words(docx: File) = ZipInputStream(docx.inputStream()).use { zip -> generateSequence { zip.nextEntry }.first { it.name == "word/document.xml" }.let { zip.readBytes().decodeToString() } }.replace(Regex("<[^>]+>"), " ")

    @Test fun savesAWordFile() = open("report.pdf", 3) { scenario ->
        val outcome = scenario.export(ExportChoice(ExportKind.WORD, listOf(0, 1, 2)), newFile("report.docx"))
        assertEquals(Outcome.Saved("report.docx", 0), outcome)
        val names = ZipInputStream(File(folder, "report.docx").inputStream()).use { zip -> generateSequence { zip.nextEntry }.map { it.name }.toList() }
        assertTrue("$names", names.any { it.startsWith("word/media/") })
        assertTrue("Introduction" in words(File(folder, "report.docx")))
        nothingIsLeft()
    }

    @Test fun drawingsAreInTheWordFile() = open("layout.pdf", 5) { scenario ->
        scenario.export(ExportChoice(ExportKind.WORD, listOf(2)), newFile("chart.docx"))
        val pictures = ZipInputStream(File(folder, "chart.docx").inputStream()).use { zip -> generateSequence { zip.nextEntry }.filter { it.name.startsWith("word/media/") }.map { zip.readBytes().let { bytes -> BitmapFactory.decodeByteArray(bytes, 0, bytes.size) } }.toList() }
        assertEquals("the chart and the picture", 2, pictures.size)
    }

    @Test fun aScanWithAStampIsInTheWordFile() = open("stamped.pdf", 3) { scenario ->
        scenario.export(ExportChoice(ExportKind.WORD, listOf(0)), newFile("stamped.docx"))
        val names = ZipInputStream(File(folder, "stamped.docx").inputStream()).use { zip -> generateSequence { zip.nextEntry }.map { it.name }.toList() }
        assertEquals("$names", 1, names.count { it.startsWith("word/media/") })
    }

    @Test fun savesOnlyTheChosenPagesAsText() = open("book.pdf", 30) { scenario ->
        scenario.export(ExportChoice(ExportKind.TEXT, listOf(1, 3)), newFile("book.txt"))
        val text = File(folder, "book.txt").readText()
        assertTrue("Book page 2" in text && "Book page 4" in text)
        assertFalse("Book page 3" in text)
        nothingIsLeft()
    }

    @Test fun textOfAScanSaysSoAndLeavesNoFile() = open("smallscan.pdf", 5) { scenario ->
        assertEquals(Outcome.Problem.NO_TEXT, scenario.export(ExportChoice(ExportKind.TEXT, listOf(0, 1)), newFile("scan.txt")))
        assertFalse(File(folder, "scan.txt").exists())
        nothingIsLeft()
    }

    @Test fun aFullPhoneSaysSo() = open("smallscan.pdf", 5) { scenario ->
        assertEquals(Outcome.Problem.NO_SPACE, scenario.export(ExportChoice(ExportKind.WORD, listOf(0, 1)), newFile("full.docx")))
        assertFalse(File(folder, "full.docx").exists())
        nothingIsLeft()
    }

    @Test fun pagesThatCantBeReadAreCounted() = open("badpage.pdf", 4) { scenario ->
        assertEquals(Outcome.Saved("bad.docx", 1), scenario.export(ExportChoice(ExportKind.WORD, listOf(0, 1, 2, 3)), newFile("bad.docx")))
    }

    @Test fun picturesGoToTheGallery() = open("simple.pdf", 3) { scenario ->
        assertEquals(Outcome.SavedPictures(2, 0), scenario.export(ExportChoice(ExportKind.IMAGES, listOf(0, 2))))
        val pictures = gallery()
        assertEquals(listOf("simple, page 1.jpg", "simple, page 3.jpg"), pictures.map(::name))
        val size = scenario.session().viewer.sizes[0]
        val picture = picture(pictures[0])
        assertEquals(size.width / 72 * 200, picture.width.toFloat(), 2f)
        assertEquals(size.height / size.width, picture.height.toFloat() / picture.width, 0.01f)
        val pending = app.contentResolver.query(pictures[0], arrayOf(MediaStore.Images.Media.IS_PENDING), null, null, null)!!.use { it.moveToFirst(); it.getInt(0) }
        assertEquals("other apps can see it", 0, pending)
    }

    @Test fun unsavedNotesAreInThePictures() = open("simple.pdf", 3) { scenario ->
        val session = scenario.session()
        runBlocking { session.changes.add(newNote(NOTE_HIGHLIGHT, 0, 0xFF0000, floatArrayOf(60f, 60f, 300f, 60f, 60f, 200f, 300f, 200f))) }
        rule.waitUntil(10_000) { session.changes.unsaved }
        scenario.export(ExportChoice(ExportKind.IMAGES, listOf(0), png = true))
        val picture = picture(gallery().single())
        val colour = picture.getPixel((180 / 72f * 200).toInt(), (190 / 72f * 200).toInt())
        assertTrue("red is there: ${Integer.toHexString(colour)}", android.graphics.Color.red(colour) - android.graphics.Color.green(colour) > 60)
        assertEquals("image/png", app.contentResolver.getType(gallery().single()))
        assertTrue("still not saved", session.changes.unsaved)
    }

    @Test fun severalPicturesAreSharedTogether() = open("simple.pdf", 3) { scenario ->
        val outcome = scenario.export(ExportChoice(ExportKind.IMAGES, listOf(0, 1, 2)), share = true) as Outcome.Ready
        assertEquals(listOf("simple, page 1.jpg", "simple, page 2.jpg", "simple, page 3.jpg"), outcome.uris.map { it.lastPathSegment })
        val intent = com.personal.readpdf.files.shareIntent(outcome.uris, outcome.type)
        assertEquals(android.content.Intent.ACTION_SEND_MULTIPLE, intent.action)
        assertEquals("all of them may be read", 3, intent.clipData!!.itemCount)
        assertEquals("image/jpeg", intent.type)
        outcome.uris.forEach { assertTrue(picture(it).width > 500) }
        assertEquals("nothing in the gallery", 0, gallery().size)
    }

    @Test fun sharesAWordFile() = open("report.pdf", 3) { scenario ->
        val outcome = scenario.export(ExportChoice(ExportKind.WORD, listOf(0)), share = true) as Outcome.Ready
        assertEquals("report.docx", outcome.uris.single().lastPathSegment)
        assertEquals(ExportKind.WORD.type, app.contentResolver.getType(outcome.uris.single()))
        assertEquals("only what is shared stays", listOf("report.docx"), shared.walk().filter { it.isFile }.map { it.name }.toList())
    }

    private fun cancelled(choice: ExportChoice, to: Uri?) = open("book.pdf", 30) { scenario ->
        val session = scenario.session()
        scenario.onActivity { exports.save(session, choice, to) }
        rule.waitUntil(20_000) { (exports.running?.page ?: 0) >= 3 }
        assertEquals(30, exports.running!!.pages)
        scenario.onActivity { exports.cancel() }
        rule.waitUntil(20_000) { exports.running == null }
        runBlocking { exports.finished() }
        assertTrue("no message", exports.outcomes.tryReceive().isFailure)
        nothingIsLeft()
    }

    @Test fun cancelledPicturesAreGone() {
        cancelled(ExportChoice(ExportKind.IMAGES, (0..29).toList()), null)
        assertEquals(0, gallery().size)
    }

    @Test fun cancelledWordFileIsGone() {
        cancelled(ExportChoice(ExportKind.WORD, (0..29).toList()), newFile("cancelled.docx"))
        assertFalse(File(folder, "cancelled.docx").exists())
    }

    @Test fun cancellingKeepsAFileThatWasThereBefore() {
        val old = newFile("old.docx")
        File(folder, "old.docx").writeText("still needed")
        cancelled(ExportChoice(ExportKind.WORD, (0..29).toList()), old)
        assertEquals("still needed", File(folder, "old.docx").readText())
    }

    /** Android doesn't let an app in the background open anything. */
    @Test fun theShareMenuWaitsUntilTheAppIsBack() = open("simple.pdf", 3) { scenario ->
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val menu = instrumentation.addMonitor(IntentFilter(Intent.ACTION_CHOOSER), Instrumentation.ActivityResult(Activity.RESULT_OK, null), true)
        try {
            val session = scenario.session()
            var ofTheScreen: Exports? = null
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.onActivity { ofTheScreen = ViewModelProvider(it)[ReaderViewModel::class.java].exports.also { exports -> exports.share(session, ExportChoice(ExportKind.TEXT, listOf(0))) } }
            runBlocking { withTimeout(20_000) { ofTheScreen!!.finished() } }
            instrumentation.waitForIdleSync()
            assertEquals("while the app is away", 0, menu.hits)
            scenario.moveToState(Lifecycle.State.RESUMED)
            rule.waitUntil(5_000) { menu.hits == 1 }
        } finally {
            instrumentation.removeMonitor(menu)
        }
    }

    private fun openSheet() {
        rule.showBars()
        rule.onNodeWithText("Share").performClick()
        rule.waitForText("To Word, images or text")
        rule.onNodeWithText("To Word, images or text").performClick()
        rule.waitForText("Images")
    }

    private fun isShown(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test fun picturesFromTheSheet() = open("simple.pdf", 3) {
        openSheet()
        rule.waitForText("ready to edit")
        rule.onNodeWithText("Images").performClick()
        rule.waitForText("exactly as it looks")
        rule.onNodeWithText("Page 1").performClick()
        rule.onNodeWithText("Save").performClick()
        rule.waitForText("1 picture saved to your gallery")
        assertEquals(listOf("simple, page 1.jpg"), gallery().map(::name))
        assertFalse(isShown("Kind of picture"))
    }

    /** Answers instead of Android's file picker. */
    private fun saveFromTheSheet(to: Uri) {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val filter = IntentFilter(Intent.ACTION_CREATE_DOCUMENT).apply { addDataType("*/*") }
        val picker = instrumentation.addMonitor(filter, Instrumentation.ActivityResult(Activity.RESULT_OK, Intent().setData(to)), true)
        try {
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("Saved as")
            assertEquals("the picker opened", 1, picker.hits)
        } finally {
            instrumentation.removeMonitor(picker)
        }
    }

    @Test fun savesWhatIsChosenInTheSheet() = open("book.pdf", 30) {
        openSheet()
        rule.onNodeWithText("Text").performClick()
        rule.onNodeWithText("Choose").performClick()
        rule.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("2")
        rule.waitForText("1 page")
        saveFromTheSheet(newFile("book.txt"))
        val text = File(folder, "book.txt").readText()
        assertTrue(text.take(200), text.startsWith("Book page 2"))
        assertFalse("Book page 3" in text)
    }

    @Test fun wrongPagesCantBeExported() = open("simple.pdf", 3) {
        openSheet()
        rule.onNodeWithText("Choose").performClick()
        rule.waitForText("This PDF has pages 1 to 3")
        rule.onNodeWithText("Save").assertIsNotEnabled()
        val field = rule.onNode(androidx.compose.ui.test.hasSetTextAction())
        field.performTextInput("2-9")
        rule.waitForText("This PDF has pages 1 to 3")
        rule.onNodeWithTag("export share").assertIsNotEnabled()
        field.performTextReplacement("2-3")
        rule.waitForText("2 pages")
        rule.onNodeWithText("Save").assertIsEnabled()
    }

    @Test fun aScanHasNoTextToExport() = open("smallscan.pdf", 5) {
        openSheet()
        rule.waitForText("there is no text to export")
        assertFalse(isShown("Save"))
        rule.onNodeWithText("Export as images").performClick()
        rule.waitForText("Kind of picture")
    }

    @Test fun aStampOnAScanIsNoText() = open("stamped.pdf", 3) {
        openSheet()
        rule.waitForText("there is no text to export")
        assertFalse(isShown("Save"))
    }

    @Test fun theAuthorCanForbidCopyingTheText() = open("nocopy.pdf", 3) {
        openSheet()
        rule.waitForText("doesn't allow copying")
        assertFalse(isShown("Save"))
        rule.onNodeWithText("Export as images").performClick()
        rule.waitForText("Kind of picture")
    }
}
