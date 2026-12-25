package com.personal.readpdf.tabs

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.personal.readpdf.MainActivity
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.TestProvider
import com.personal.readpdf.engine.NOTE_UNDERLINE
import com.personal.readpdf.pagesShown
import com.personal.readpdf.reader.EditingTest
import com.personal.readpdf.reader.ReaderState
import com.personal.readpdf.reader.ReaderViewModel
import com.personal.readpdf.reader.newNote
import com.personal.readpdf.session
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OpenPdfsTest : EditingTest() {
    private fun ActivityScenario<MainActivity>.model(): ReaderViewModel {
        var model: ReaderViewModel? = null
        onActivity { model = ViewModelProvider(it)[ReaderViewModel::class.java] }
        return model!!
    }

    /** One more, as if picked on Home. */
    private fun ActivityScenario<MainActivity>.open(name: String) {
        put(name)
        val model = model()
        onActivity { model.open(TestDocuments.uri(name), fromOtherApp = false) }
        waitFor(name)
        rule.waitUntil("shown", 5000) { rule.pagesShown() }
    }

    private fun ActivityScenario<MainActivity>.waitFor(name: String) {
        val model = model()
        rule.waitUntil("reading $name", 10_000) { model.session?.file?.name == name }
    }

    private fun showList() {
        if (!shows("Recent")) showBars()
        rule.onNode(hasContentDescription("open PDF", substring = true)).performClick()
        rule.waitForText("Close all")
    }

    private fun closeInList(name: String) = rule.onNodeWithContentDescription("Close $name").performClick()

    private fun waitForHome(open: Int) = rule.waitUntil("Home with $open open", 10_000) { shows("Continue reading") && app.library.data.value.open.size == open }

    private fun names() = app.library.data.value.openPdfs.map { it.name }

    @Test fun eachStaysWhereItWas() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.withSession { it.jumpTo(11) }
            rule.waitForPage(12, of = 30)
            showBars()
            assertTrue("only one is open", rule.onAllNodesWithContentDescription("1 open PDF").fetchSemanticsNodes().isEmpty())
            scenario.open("pages.pdf")
            showList()
            rule.onNodeWithContentDescription("2 open PDFs")
            rule.onNode(hasText("pages.pdf") and hasText("Page 1 of 6")).assertIsSelected()
            rule.onNode(hasText("book.pdf") and hasText("Page 12 of 30")).performClick()
            rule.waitForPage(12, of = 30)
            assertFalse("the list is gone", shows("Close all"))
            assertEquals("the same order", listOf("book.pdf", "pages.pdf"), names())
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario -> // as after a restart
            waitForHome(open = 2)
            showList()
            rule.onNodeWithText("pages.pdf", substring = true)
            rule.onNode(hasText("pages.pdf") and hasText("Page 1 of 6")).performClick()
            scenario.waitFor("pages.pdf")
        }
    }

    @Test fun backAsksNothingAndKeepsTheChanges() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.back()
            waitForHome(open = 1)
            assertFalse(shows("Save your changes?"))
            rule.onNodeWithContentDescription("1 open PDF").performClick()
            rule.waitForText("Page 2 of 30, not saved yet")
            rule.onNode(hasText("Page 2 of 30, not saved yet")).performClick()
            rule.waitForPage(2, of = 30)
            scenario.waitForNotes(1)
            assertTrue(scenario.session().changes.unsaved)
            Thread.sleep(500)
            assertFalse("nobody was worried about them", shows("Your unsaved changes are still here"))
        }
    }

    @Test fun closingGoesToTheNextOneOrHome() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.open("pages.pdf")
            scenario.open("report.pdf")
            showList()
            closeInList("pages.pdf") // not the one on the screen
            rule.waitUntil("closed", 5000) { names() == listOf("book.pdf", "report.pdf") }
            assertEquals("report.pdf", scenario.model().session?.file?.name)
            closeInList("report.pdf")
            scenario.waitFor("book.pdf")
            assertTrue("the list stays", shows("Close all"))
            closeInList("book.pdf")
            waitForHome(open = 0)
            assertFalse(shows("Close all"))
            assertTrue(rule.onAllNodes(hasContentDescription("open PDF", substring = true)).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test fun closingAChangedOneAsksAndComesBack() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.open("pages.pdf")
            showList()
            closeInList("book.pdf")
            rule.waitForText("You changed book.pdf")
            rule.onNodeWithText("Cancel").performClick()
            scenario.waitFor("pages.pdf")
            assertEquals(listOf("book.pdf", "pages.pdf"), names())
            showList()
            closeInList("book.pdf")
            rule.waitForText("You changed book.pdf")
            rule.onAllNodes(hasText("Save"))[0].performClick()
            scenario.waitFor("pages.pdf")
            assertEquals(listOf("pages.pdf"), names())
        }
        assertEquals("saved in the file", 1, notesIn(book).size)
        runBlocking { app.closing?.join() }
        assertTrue("nothing is left of it", File(app.filesDir, "edits").list().isNullOrEmpty())
    }

    @Test fun askingFromHomeEndsAtHome() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.closeFromHome()
            rule.waitForText("Save your changes?")
            scenario.back() // also closes the question
            waitForHome(open = 1)
            showList()
            closeInList("book.pdf")
            rule.waitForText("Save your changes?")
            rule.onNodeWithText("Discard changes").performClick()
            waitForHome(open = 0)
        }
        assertEquals(0, notesIn(book).size)
    }

    @Test fun closeAllAsksForEachChangedOne() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.open("pages.pdf")
            scenario.underline()
            scenario.open("columns.pdf")
            showList()
            rule.onNodeWithText("Close all").performClick()
            rule.waitForText("You changed book.pdf")
            assertEquals("the one without changes is closed", listOf("book.pdf", "pages.pdf"), names())
            rule.onNodeWithText("Discard changes").performClick()
            rule.waitForText("You changed pages.pdf")
            rule.onAllNodes(hasText("Save"))[0].performClick()
            waitForHome(open = 0)
        }
        assertEquals(0, notesIn(book).size)
        assertEquals(1, notesIn(File(folder, "pages.pdf"), page = 0).size)
    }

    /** Adds a note without the screen, because not every page has text to hold. */
    private fun ActivityScenario<MainActivity>.underline() {
        val session = session()
        runBlocking { session.changes.add(newNote(NOTE_UNDERLINE, 0, 0xFF0000, floatArrayOf(100f, 100f, 180f, 100f, 100f, 112f, 180f, 112f))) }
        rule.waitUntil("a note", 5000) { session.changes.notesOn(0).size == 1 }
    }

    @Test fun searchAndPasswordAreStillThere() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.withSession { it.search.start("ipsum") }
            rule.waitUntil("found", 10_000) { scenario.session().search.state.value.finished }
            scenario.onActivity { ViewModelProvider(it)[ReaderViewModel::class.java].session!!.search.select(3) }
            val before = scenario.session().search.state.value
            put("locked.pdf")
            val model = scenario.model()
            scenario.onActivity { model.open(TestDocuments.uri("locked.pdf"), fromOtherApp = false) }
            rule.waitForText("needs a password")
            rule.onNode(hasSetTextAction()).performTextInput("secret")
            rule.onNodeWithText("Open").performClick()
            rule.waitForPage(1, of = 3)
            showList()
            rule.onNode(hasText("book.pdf")).performClick()
            scenario.waitFor("book.pdf")
            assertEquals(before, scenario.session().search.state.value)
            scenario.onActivity { model.session!!.search.next() }
            assertEquals(4, scenario.session().search.state.value.current)
            scenario.onActivity { model.goTo(app.library.data.value.openPdfs.single { it.name == "locked.pdf" }) }
            scenario.waitFor("locked.pdf")
            assertTrue(app.library.data.value.openPdfs.single { it.name == "locked.pdf" }.locked)
        }
    }

    @Test fun theEleventhClosesTheOldestWithoutChanges() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            val others = listOf("aloud", "arabic", "article", "columns", "fields", "form", "layout", "pages", "report", "turned").map { "$it.pdf" }
            val model = scenario.model()
            for (name in others) {
                put(name)
                scenario.onActivity { model.open(TestDocuments.uri(name), fromOtherApp = false) }
                scenario.waitFor(name)
            }
            rule.waitUntil("ten are left", 5000) { app.library.data.value.open.size == 10 }
            assertEquals(listOf("book.pdf") + others.drop(1), names())
            assertTrue("still a recent file", app.library.data.value.pdfs.any { it.name == "aloud.pdf" })
        }
    }

    @Test fun theLastOneInALongListIsNotCutOff() {
        put("book.pdf")
        openMine().use { scenario ->
            for (name in listOf("aloud", "arabic", "article", "columns", "form", "layout", "pages", "report", "turned")) scenario.open("$name.pdf")
            showList()
            val row = rule.onNode(hasText("turned.pdf") and isSelected())
            rule.waitUntil("all of the row", 3000) { row.fetchSemanticsNode().run { boundsInRoot.height >= size.height - 1 } }
        }
    }

    @Test fun aCopyTakesThePlaceOfTheOriginal() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.mark("Highlight")
            scenario.waitForNotes(1)
            scenario.open("pages.pdf")
            val model = scenario.model()
            scenario.onActivity { model.goTo(app.library.data.value.openPdfs[0]) }
            scenario.waitFor("book.pdf")
            val copy = File(folder, "copy.pdf").apply { createNewFile() }
            val session = scenario.session()
            MainScope().launch { model.saveAsCopy(session, TestDocuments.uri("copy.pdf"), reopen = true) }
            scenario.waitFor("copy.pdf")
            assertEquals(listOf("copy.pdf", "pages.pdf"), names())
            assertEquals(1, notesIn(copy).size)
        }
    }

    /** Some apps lend every PDF under the same address. */
    @Test fun borrowedPdfsAreNotMixedUp() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val model = scenario.model()
            for ((name, pages) in listOf("book.pdf" to 30, "pages.pdf" to 6)) {
                TestProvider.give(testFile(name), name = name)
                scenario.onActivity { model.open(TestProvider.uri, fromOtherApp = true) }
                scenario.waitFor(name)
                rule.waitForPage(1, pages)
            }
            TestProvider.give(null) // and not for long
            showList()
            rule.onNode(hasText("book.pdf")).performClick()
            rule.waitForPage(1, of = 30)
            assertFalse("Back goes Home now", model.fromOtherApp)
            assertTrue(model.state.value is ReaderState.Reading)
        }
    }
}
