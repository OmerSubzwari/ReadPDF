package com.personal.readpdf.tabs

import android.os.Debug
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.MainActivity
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.engine.NOTE_UNDERLINE
import com.personal.readpdf.files.Saving
import com.personal.readpdf.library.Position
import com.personal.readpdf.reader.EditingTest
import com.personal.readpdf.reader.ReaderViewModel
import com.personal.readpdf.reader.ReadingSession
import com.personal.readpdf.reader.newNote
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

/** Goes back and forth between ten PDFs, changes, saves and closes them, and compares each with what it should be. */
@RunWith(AndroidJUnit4::class)
class ManySwitchesTest : EditingTest() {
    private class Expected(val name: String) {
        var page = 0
        var inFile = 0 // notes on the first page
        var now = 0
        var isOpen = false
    }

    private val all = listOf("aloud", "arabic", "article", "book", "columns", "form", "layout", "pages", "report", "turned").map { Expected("$it.pdf") }
    private val steps = mutableListOf<String>()
    private lateinit var scenario: ActivityScenario<MainActivity>

    private val model: ReaderViewModel get() {
        var model: ReaderViewModel? = null
        scenario.onActivity { model = ViewModelProvider(it)[ReaderViewModel::class.java] }
        return model!!
    }

    private fun onMain(work: (ReaderViewModel) -> Unit) = model.let { model -> scenario.onActivity { work(model) } }
    private fun entry(pdf: Expected) = app.library.data.value.openPdfs.single { it.name == pdf.name }

    private fun open(pdf: Expected) {
        if (pdf.isOpen) entry(pdf).let { known -> onMain { it.tabs.goTo(known) } } else {
            onMain { it.open(TestDocuments.uri(pdf.name), fromOtherApp = false) }
            pdf.isOpen = true
        }
    }

    private fun waitFor(pdf: Expected): ReadingSession {
        val model = model
        rule.waitUntil("reading ${pdf.name}", 20_000) { model.session?.file?.name == pdf.name }
        return model.session!!
    }

    private fun check(pdf: Expected) {
        val session = waitFor(pdf)
        assertEquals("page of ${pdf.name}", pdf.page, session.viewer.position().page)
        val notes = runBlocking { session.changes.loadNotes(0); session.changes.notesOn(0) }
        assertEquals("notes of ${pdf.name}", pdf.now, notes.count { it.kind == NOTE_UNDERLINE })
        if (pdf.now != pdf.inFile) assertTrue("${pdf.name} is changed", session.changes.unsaved)
    }

    @Test fun nothingIsMixedUpOrLost() {
        val rounds = InstrumentationRegistry.getArguments().getString("rounds")?.toInt() ?: 80
        val seed = InstrumentationRegistry.getArguments().getString("seed")?.toInt() ?: 1
        val random = Random(seed)
        all.forEach { put(it.name) }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            all.forEach { open(it); check(it) }
            var here: Expected? = all.last()
            val before = memory()
            repeat(rounds) { round ->
                val pdf = here
                when (random.nextInt(12)) {
                    0, 1, 2 -> here = all.random(random).also { steps += "to ${it.name}"; open(it) }
                    3 -> { // faster than they can open
                        repeat(4) { here = all.filter { it.isOpen }.random(random).also { steps += "quickly to ${it.name}"; open(it) } }
                    }
                    4, 5, 6 -> if (pdf != null) {
                        steps += "note in ${pdf.name}"
                        val y = 80f + 14 * pdf.now
                        val note = newNote(NOTE_UNDERLINE, 0, 0xFF0000, floatArrayOf(100f, y, 180f, y, 100f, y + 12, 180f, y + 12))
                        val changes = waitFor(pdf).changes
                        runBlocking { checkNotNull(changes.add(note) ?: changes.add(note)) } // the first one after the engine ended may fail
                        pdf.now++
                    }
                    7 -> if (pdf != null) {
                        val session = waitFor(pdf)
                        val page = random.nextInt(session.viewer.sizes.size)
                        rule.waitUntil("on the screen", 20_000) { !session.viewer.visiblePages.isEmpty() } // the last page can't be at the top, but that is only known then
                        steps += "${pdf.name} page $page"
                        onMain { session.viewer.goTo(Position(page)) }
                        pdf.page = session.viewer.position().page // near the end, the one before may be at the top
                    }
                    8 -> if (pdf != null) {
                        steps += "save ${pdf.name}"
                        val session = waitFor(pdf)
                        val model = model
                        assertEquals(Saving.SAVED, runBlocking { withContext(Dispatchers.Main) { model.save(session) } })
                        pdf.inFile = pdf.now
                    }
                    9 -> {
                        val unchanged = all.filter { it.isOpen && it.now == it.inFile }.randomOrNull(random)
                        if (unchanged != null) {
                            steps += "close ${unchanged.name}"
                            here?.let(::waitFor)
                            onMain { it.tabs.close(listOf(entry(unchanged).fingerprint)) }
                            rule.waitUntil("closed", 20_000) { app.library.data.value.openPdfs.none { it.name == unchanged.name } }
                            unchanged.isOpen = false
                            if (unchanged === here) here = all.first { it.isOpen }.also(::open)
                        }
                    }
                    10 -> {
                        steps += "engine ends"
                        val session = pdf?.let(::waitFor)
                        runBlocking {
                            session?.changes?.flush() // what isn't written yet would be lost, and the user would hear that
                            app.closing?.join()
                            runCatching { app.engine.call { it.stop() } }
                        }
                    }
                    else -> { steps += "home"; onMain { it.close() }; here = null }
                }
                if (random.nextInt(8) == 0) { steps += "new screen"; here?.let(::waitFor); scenario.close(); scenario = ActivityScenario.launch(MainActivity::class.java); here = null }
                here?.let(::check) ?: assertNull(model.session)
                assertEquals(all.filter { it.isOpen }.map { it.name }.toSet(), app.library.data.value.openPdfs.map { it.name }.toSet())
                if (round % 20 == 19) android.util.Log.i("Switches", "round ${round + 1}: ${memory()}")
            }
            all.forEach { open(it); check(it) }
            val after = memory()
            android.util.Log.i("Switches", "before $before, after $after")
            assertTrue("files stay open: $before, $after", after.files < before.files + 40)
            onMain { it.close() }
            runBlocking { app.closing?.join() }
        } catch (e: Throwable) {
            throw AssertionError("seed $seed, after ${steps.takeLast(25)}", e)
        } finally {
            scenario.close()
        }
        for (pdf in all) assertEquals("in the file ${pdf.name}", pdf.inFile, notesIn(File(folder, pdf.name), page = 0).count { it.kind == NOTE_UNDERLINE })
        assertEquals("unsaved", all.count { it.now != it.inFile }, app.copies.unsaved().size)
    }

    private data class Memory(val mb: Long, val files: Int, val threads: Int)

    private fun memory(): Memory {
        Runtime.getRuntime().gc()
        return Memory(Debug.getPss() / 1024, File("/proc/self/fd").list()!!.size, Thread.activeCount())
    }
}
