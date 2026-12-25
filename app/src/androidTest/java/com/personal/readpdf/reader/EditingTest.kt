package com.personal.readpdf.reader

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.MainActivity
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.engine.EngineClient
import com.personal.readpdf.engine.Note
import com.personal.readpdf.engine.OpenPdf
import com.personal.readpdf.engine.OpenResult
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.handle
import com.personal.readpdf.pages
import com.personal.readpdf.session
import com.personal.readpdf.showBars
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Rule
import java.io.File

/** What tests need that change a PDF on the reading screen. */
abstract class EditingTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val app = instrumentation.targetContext.applicationContext as App
    protected val folder get() = TestDocuments.folder(app)
    protected val book get() = File(folder, "book.pdf")

    @Before fun clean() {
        forgetEverything()
        app.mayWrite = { it.authority == TestDocuments.uri("a").authority }
        runBlocking { app.closing?.join() }
        File(app.filesDir, "edits").deleteRecursively()
        File(app.filesDir, "saves").deleteRecursively()
        folder.deleteRecursively()
    }

    protected fun put(name: String, source: String = name) = File(folder, name).also { it.parentFile!!.mkdirs(); it.writeBytes(testFile(source).readBytes()) }

    protected fun openMine(name: String = "book.pdf", pages: Int = 30, page: Int = 1): ActivityScenario<MainActivity> {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { ViewModelProvider(it)[ReaderViewModel::class.java].open(TestDocuments.uri(name), fromOtherApp = false) }
        rule.waitForPage(page, of = pages)
        return scenario
    }

    protected fun notesIn(file: File, page: Int = 1): List<Note> = runBlocking {
        val client = EngineClient(app)
        try {
            (OpenPdf.open(client, { file.handle() }, null) as OpenResult.Opened).pdf.call { it.notes(page) }
        } finally {
            client.disconnect()
        }
    }

    protected fun shows(text: String) = rule.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** Holds the word "ipsum" on page 2 and taps a button of the bar that appears. */
    protected fun ActivityScenario<MainActivity>.mark(with: String, x: Float = 105f, y: Float = 110f) {
        withSession { it.jumpTo(1) }
        rule.waitForPage(2, of = session().viewer.sizes.size)
        rule.pages().performTouchInput { longClick(session().viewer.toScreen(1, x, y)) }
        rule.waitUntil("selection", 5000) { session().selection.state.value != null }
        rule.onNodeWithContentDescription(with).performClick()
    }

    protected fun ActivityScenario<MainActivity>.waitForNotes(count: Int, page: Int = 1): List<Note> {
        rule.waitUntil("$count notes", 10_000) { session().changes.notesOn(page).size == count }
        return session().changes.notesOn(page)
    }

    protected fun ActivityScenario<MainActivity>.back() {
        onActivity { it.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /** Goes Home and closes the PDF in the list there. */
    protected fun ActivityScenario<MainActivity>.closeFromHome(name: String = "book.pdf") {
        back()
        rule.waitForText("Continue reading")
        rule.onNode(hasContentDescription("open PDF", substring = true)).performClick()
        rule.onNodeWithContentDescription("Close $name").performClick()
    }

    protected fun ActivityScenario<MainActivity>.openMarkup() {
        showBars()
        rule.onNodeWithText("Markup").performClick()
        rule.waitForText("Done")
    }

    protected fun showBars() = rule.showBars()

    protected fun picking(to: Uri, block: () -> Unit) = picking(Intent.ACTION_CREATE_DOCUMENT, listOf(to), block)

    /** Answers instead of Android's pickers. */
    protected fun picking(action: String, places: List<Uri>, block: () -> Unit) {
        val filter = IntentFilter(action).apply { addDataType("*/*") }
        val answer = Intent()
        if (places.size == 1) answer.setData(places[0])
        else answer.clipData = ClipData.newRawUri("", places[0]).also { clip -> places.drop(1).forEach { clip.addItem(ClipData.Item(it)) } }
        val monitor = instrumentation.addMonitor(filter, Instrumentation.ActivityResult(Activity.RESULT_OK, answer), true)
        try {
            block()
        } finally {
            instrumentation.removeMonitor(monitor)
        }
    }
}
