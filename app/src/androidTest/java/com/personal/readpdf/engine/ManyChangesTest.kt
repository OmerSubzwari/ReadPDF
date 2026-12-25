package com.personal.readpdf.engine

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.handle
import com.personal.readpdf.testFile
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.random.Random

@RunWith(AndroidJUnit4::class)
class ManyChangesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Runs in this process, not in the engine's, so that it can ask for the memory to be cleaned up. */
    @Test fun manyEditsUndosAndSaves() {
        for (seed in 1..40) {
            val steps = mutableListOf<String>()
            try {
                run(Random(seed), steps)
            } catch (e: AssertionError) {
                throw AssertionError("round $seed after $steps", e)
            }
        }
    }

    private fun run(random: Random, steps: MutableList<String>) {
        val saved = File(context.cacheDir, "many-changes.pdf")
        val pdf = PdfDocument.open(testFile("book.pdf").handle(), null, IntArray(1))!!
        val there = mutableMapOf<Int, Note>()
        val gone = mutableMapOf<Int, Note>()
        try {
            repeat(25) {
                when (random.nextInt(9)) {
                    0, 1 -> pdf.addNote(new(random)).also { there[it.id] = it; steps += "add${it.kind}:${it.id}" }
                    2, 3 -> there.keys.randomOrNull(random)?.let { id -> steps += "remove$id"; pdf.removeNote(1, id); gone[id] = there.remove(id)!! }
                    4, 5 -> gone.keys.randomOrNull(random)?.let { id -> steps += "back$id"; pdf.putNoteBack(1, id); there[id] = gone.remove(id)!! }
                    6 -> there.values.filter { it.kind == NOTE_INK }.randomOrNull(random)?.let { note ->
                        steps += "change${note.id}"
                        pdf.changeNote(pdf.note(1, note.id).apply { width = 2f + random.nextInt(6) })
                    }
                    7 -> { steps += "draw"; pdf.renderPage(0, 1, 400).recycle(); if (random.nextInt(3) == 0) { Runtime.getRuntime().gc(); steps += "gc" } }
                    else -> { steps += "save"; check(pdf, saved, there.keys) }
                }
                assertEquals("open", there.keys.sorted(), pdf.notes(1).map { it.id }.sorted())
            }
            check(pdf, saved, there.keys)
        } finally {
            pdf.close()
        }
    }

    private fun check(pdf: PdfDocument, saved: File, ids: Set<Int>) {
        val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        pdf.save(ParcelFileDescriptor.open(saved, mode))
        val again = PdfDocument.open(saved.handle(), null, IntArray(1))!!
        try {
            assertEquals("saved", ids.sorted(), again.notes(1).map { it.id }.sorted())
        } finally {
            again.close()
        }
    }

    private fun new(random: Random) = Note().apply {
        kind = listOf(NOTE_INK, NOTE_HIGHLIGHT, NOTE_TEXT).random(random); page = 1; colour = 0xFF0000; text = "x"; marked = ""; opacity = 1f; width = 4f
        val y = 100f + random.nextInt(500)
        quads = if (kind == NOTE_HIGHLIGHT) floatArrayOf(72f, y, 300f, y, 72f, y + 14, 300f, y + 14) else FloatArray(0)
        strokes = if (kind == NOTE_INK) floatArrayOf(100f, y, 300f, y) else FloatArray(0)
        strokeSizes = if (kind == NOTE_INK) intArrayOf(2) else IntArray(0)
        left = 100f; top = y; right = 300f; bottom = y + 30
    }
}
