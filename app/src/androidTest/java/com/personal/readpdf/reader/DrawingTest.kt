package com.personal.readpdf.reader

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.personal.readpdf.MainActivity
import com.personal.readpdf.engine.NOTE_HIGHLIGHT
import com.personal.readpdf.engine.NOTE_INK
import com.personal.readpdf.engine.NOTE_PICTURE
import com.personal.readpdf.engine.TICKED
import com.personal.readpdf.pages
import com.personal.readpdf.session
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import com.personal.readpdf.withSession
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DrawingTest : EditingTest() {
    @Before fun noSignature() = app.signature.delete()

    private fun ActivityScenario<MainActivity>.openWith(tool: String, page: Int = 1) {
        withSession { it.jumpTo(page) }
        rule.waitForPage(page + 1, of = session().viewer.sizes.size)
        openMarkup()
        rule.onNodeWithContentDescription(tool).performClick()
    }

    private fun ActivityScenario<MainActivity>.drag(vararg points: Pair<Float, Float>, page: Int = 1) {
        val way = points.map { (x, y) -> session().viewer.toScreen(page, x, y) }
        rule.pages().performTouchInput {
            down(way[0])
            for ((from, to) in way.zipWithNext()) repeat(10) { moveTo(from + (to - from) * ((it + 1) / 10f)) }
            up()
        }
    }

    private fun type(text: String) {
        rule.waitUntil(5000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isNotEmpty() }
        rule.onNode(hasSetTextAction()).performTextInput(text)
        fun place() = rule.onAllNodes(hasText("Done")).fetchSemanticsNodes().last().boundsInRoot
        rule.waitUntil("the sheet stands still above the keyboard", 5000) { place().let { before -> Thread.sleep(400); before == place() } }
        rule.onAllNodes(hasText("Done")).fetchSemanticsNodes().let { rule.onAllNodes(hasText("Done"))[it.size - 1].performClick() }
        rule.waitUntil("sheet closed", 5000) { rule.onAllNodes(hasSetTextAction()).fetchSemanticsNodes().isEmpty() }
    }

    @Test fun drawEraseAndUndo() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.openWith("Pen")
            rule.onNodeWithContentDescription("Red").performClick()
            rule.onNodeWithContentDescription("Large").performClick()
            val scroll = scenario.session().viewer.scroll
            scenario.drag(100f to 300f, 400f to 300f)
            val line = scenario.waitForNotes(1).single()
            assertEquals(NOTE_INK to 0xD32F2F, line.kind to line.colour)
            assertEquals(4f, line.width, 0.1f)
            assertEquals("the page doesn't move", scroll, scenario.session().viewer.scroll)
            rule.waitUntil("the picture has it", 10_000) { scenario.session().markup.previews.isEmpty() }
            rule.pages().performTouchInput { click(scenario.session().viewer.toScreen(1, 200f, 350f)) }
            assertTrue("a dot", scenario.waitForNotes(2).any { it.right - it.left < 30 })
            rule.onNodeWithContentDescription("Eraser").performClick()
            scenario.drag(250f to 270f, 250f to 330f)
            rule.waitUntil("cut in two", 10_000) { runBlocking { scenario.session().changes.complete(line) }!!.strokeSizes.size == 2 }
            rule.onNodeWithContentDescription("Undo").performClick()
            rule.waitUntil("one line again", 10_000) { runBlocking { scenario.session().changes.complete(line) }!!.strokeSizes.size == 1 }
            scenario.drag(90f to 300f, 250f to 300f, 410f to 300f, 200f to 350f)
            scenario.waitForNotes(0)
            rule.onNodeWithContentDescription("Undo").performClick()
            scenario.waitForNotes(2) // one swipe of the eraser is one step
            rule.pages().performTouchInput { // two fingers scroll
                down(0, center); down(1, center + Offset(100f, 0f))
                repeat(10) { moveBy(0, Offset(0f, -40f)); moveBy(1, Offset(0f, -40f)) }
                up(0); up(1)
            }
            rule.waitUntil("scrolled", 3000) { scenario.session().viewer.scroll != scroll }
            assertEquals(2, scenario.session().changes.notesOn(1).size)
            rule.onNodeWithText("Save").performClick()
            rule.waitForText("Saved")
        }
        assertEquals(2, notesIn(book).count { it.kind == NOTE_INK })
    }

    @Test fun textBoxIsMovedEditedAndDeleted() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.openWith("Text")
            rule.pages().performTouchInput { click(scenario.session().viewer.toScreen(1, 150f, 300f)) }
            type("Hello there")
            val box = scenario.waitForNotes(1).single()
            assertEquals(150f, box.left, 2f)
            assertEquals("as wide as its text", 80f, box.right - box.left, 25f)
            rule.onNodeWithTag("frame").performTouchInput { swipe(center, center + Offset(150f, 200f), 300) }
            rule.waitUntil("moved", 10_000) { scenario.session().changes.notesOn(1).single().top > box.top + 40 }
            val moved = scenario.session().changes.notesOn(1).single()
            assertEquals(box.right - box.left, moved.right - moved.left, 0.5f)
            rule.onNodeWithTag("grip").performTouchInput { swipe(center, center - Offset(100f, 0f), 300) }
            rule.waitUntil("narrower, so higher", 10_000) { scenario.session().changes.notesOn(1).single().run { right - left < moved.right - moved.left - 20 && bottom - top > moved.bottom - moved.top + 10 } }
            rule.onNodeWithText("Edit").performClick()
            type("Oh, ")
            rule.waitUntil("edited", 10_000) { scenario.session().changes.notesOn(1).single().text.length == 15 }
            rule.onNodeWithText("Delete").performClick()
            scenario.waitForNotes(0)
            rule.onNodeWithContentDescription("Undo").performClick()
            scenario.waitForNotes(1)
        }
    }

    @Test fun signatureIsDrawnOnceAndPlaced() {
        put("book.pdf")
        openMine().use { scenario ->
            scenario.openWith("Signature")
            rule.onNodeWithText("Draw your signature").performClick()
            rule.waitUntil(5000) { rule.onAllNodes(hasTestTag("signature")).fetchSemanticsNodes().isNotEmpty() }
            rule.onNodeWithTag("signature").performTouchInput { swipe(centerLeft + Offset(80f, 0f), centerRight - Offset(80f, 60f), 300) }
            rule.onAllNodes(hasText("Save")).fetchSemanticsNodes().let { rule.onAllNodes(hasText("Save"))[it.size - 1].performClick() }
            rule.waitUntil("kept", 5000) { app.signature.picture != null }
            rule.pages().performTouchInput { click(scenario.session().viewer.toScreen(1, 300f, 400f)) }
            val signature = scenario.waitForNotes(1).single()
            assertEquals(NOTE_PICTURE, signature.kind)
            assertEquals(300f, (signature.left + signature.right) / 2, 2f)
            val shape = (signature.right - signature.left) / (signature.bottom - signature.top)
            rule.onNodeWithTag("grip").performTouchInput { swipe(center, center + Offset(150f, 0f), 300) }
            rule.waitUntil("larger", 10_000) { scenario.session().changes.notesOn(1).single().run { right - left > signature.right - signature.left + 20 } }
            assertEquals("same shape", shape, scenario.session().changes.notesOn(1).single().run { (right - left) / (bottom - top) }, shape * 0.02f)
            app.signature.load()
            assertTrue("still there after a restart", app.signature.picture != null)
        }
    }

    @Test fun formIsFilledInAndUndone() {
        put("fields.pdf")
        openMine("fields.pdf", pages = 2).use { scenario ->
            fun value(label: String, at: Int = 0) = scenario.session().forms.on(0).filter { it.label == label }.getOrNull(at)?.value
            fun tap(x: Float, y: Float) = rule.pages().performTouchInput { click(scenario.session().viewer.toScreen(0, x, y)) }
            rule.waitUntil("fields", 10_000) { value("name") == "Filled in" }
            tap(140f, 215f)
            rule.waitUntil("ticked", 10_000) { value("agree") == TICKED }
            tap(200f, 135f)
            type("1234")
            rule.waitUntil("typed", 10_000) { value("short") == "1234" }
            tap(200f, 255f)
            rule.waitForText("Spain")
            rule.onNodeWithText("Spain").performClick()
            rule.waitUntil("chosen", 10_000) { value("country") == "Spain" }
            tap(140f, 335f)
            rule.waitUntil("first", 10_000) { value("one of") == TICKED }
            tap(190f, 335f)
            rule.waitUntil("second", 10_000) { value("one of", 1) == TICKED && value("one of") == "" }
            scenario.openMarkup()
            rule.onNodeWithContentDescription("Undo").performClick()
            rule.waitUntil("first again", 10_000) { value("one of", 1) == "" && value("one of") == TICKED }
            repeat(4) { rule.onNodeWithContentDescription("Undo").performClick(); rule.waitForIdle() }
            rule.waitUntil("empty again", 10_000) { value("one of") == "" && value("country") == "Norway" && value("short") == "" && value("agree") == "" }
            assertFalse(scenario.session().changes.unsaved)
            repeat(5) { rule.onNodeWithContentDescription("Redo").performClick(); rule.waitForIdle() }
            rule.waitUntil("all again", 10_000) { value("one of", 1) == TICKED && value("country") == "Spain" && value("agree") == TICKED }
        }
    }

    @Test fun lockedCopyHasNoNotesToChange() {
        put("fields.pdf")
        openMine("fields.pdf", pages = 2).use { scenario ->
            runBlocking {
                scenario.session().changes.add(newNote(NOTE_HIGHLIGHT, 1, 0xFFE14D, floatArrayOf(72f, 44f, 300f, 44f, 72f, 60f, 300f, 60f)))
                val place = app.outgoing.newPartial()
                val copy = File(app.cacheDir, "locked.pdf")
                scenario.session().withLockedCopy(place) { locked ->
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(locked.open()).use { from -> copy.outputStream().use { from.copyTo(it) } }
                }
                assertTrue(notesIn(copy).isEmpty())
                assertFalse("nothing is left lying around", place.exists())
                assertEquals("the open one keeps its notes", 1, scenario.session().changes.notesOn(1).size)
            }
        }
    }
}
