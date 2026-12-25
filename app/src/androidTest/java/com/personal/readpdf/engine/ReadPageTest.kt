package com.personal.readpdf.engine

import android.graphics.BitmapFactory
import android.graphics.Color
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
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.text.Normalizer

@RunWith(AndroidJUnit4::class)
class ReadPageTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = EngineClient(context)
    private val file = File(context.cacheDir, "page.content")

    @After fun clean() {
        client.disconnect()
        file.delete()
    }

    private fun read(name: String, page: Int, pictures: Boolean = true): PageContent = runBlocking {
        val pdf = (OpenPdf.open(client, { testFile(name).handle() }, null) as OpenResult.Opened).pdf
        val mode = ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        try {
            pdf.call { document -> ParcelFileDescriptor.open(file, mode).use { document.readPage(page, pictures, it) } }
        } finally {
            pdf.close()
        }
        readPageContent(file)
    }

    private fun PageContent.line(start: String) = lines.first { it.text.startsWith(start) }
    private fun PageContent.look(word: String) = lines.flatMap { it.spans }.first { it.text.trim() == word }.look

    @Test fun looksOfWords() {
        val page = read("report.pdf", 0)
        assertEquals(595f, page.width, 1f)
        assertEquals("Annual report", page.lines.first { it.spans[0].look.size > 25 }.text.trim())
        val plain = page.line("The quick brown").spans[0].look
        assertEquals(0, plain.style and (BOLD or ITALIC or UNDERLINE or STRIKEOUT or RAISED or LOWERED))
        assertEquals("Aptos", plain.font)
        assertEquals(11f, plain.size, 0.05f)
        assertTrue(page.look("bold").has(BOLD))
        assertTrue(page.look("italic").has(ITALIC))
        assertTrue(page.look("underlined").has(UNDERLINE))
        assertEquals(0xff0000, page.look("red").colour)
    }

    @Test fun raisedAndLoweredNumbers() {
        val spans = read("layout.pdf", 3).line("E = mc").spans
        assertEquals(listOf(0, RAISED, 0, LOWERED, 0), spans.map { it.look.style and (RAISED or LOWERED) })
        assertEquals("they get their size from being raised", 10f, spans[1].look.size, 0.05f)
    }

    @Test fun tablesHaveLinesAndColouredCells() {
        val boxes = read("layout.pdf", 1).shapes.onEach { assertTrue(it.isBox) }.map { it.area }
        assertTrue(boxes.any { it.width > 400 && it.height < 2 })
        assertTrue(boxes.any { it.height > 90 && it.width < 2 })
        assertEquals(0x1f4d80, read("layout.pdf", 1).shapes.first { it.area.height > 20 && it.area.width > 400 }.colour)
    }

    /** MuPDF itself would give a much larger box around it. */
    @Test fun curveFitsClosely() {
        val curve = read("layout.pdf", 2).shapes.single { !it.isBox }.area
        assertTrue("$curve", curve.left >= 78 && curve.right <= 302 && curve.top >= 98 && curve.bottom <= 242)
    }

    @Test fun picturesAreCroppedAsOnThePage() {
        val picture = read("layout.pdf", 2).pictures.single()
        assertEquals(60f, picture.area.left, 1f)
        assertEquals(200f, picture.area.width, 1f)
        val bitmap = BitmapFactory.decodeByteArray(picture.read(), 0, picture.read().size)
        assertTrue(Color.red(bitmap.getPixel(5, 5)) > 180 && Color.blue(bitmap.getPixel(5, 5)) < 60)
        assertTrue(Color.blue(bitmap.getPixel(bitmap.width - 5, 5)) > 180)
        assertTrue("without the text around it", read("layout.pdf", 2, pictures = false).pictures.isEmpty())
    }

    @Test fun aScanIsOnePicture() {
        val page = read("smallscan.pdf", 0)
        assertTrue(page.lines.isEmpty())
        assertTrue(page.pictures.single().run { isPhoto && area.width > 590 })
    }

    @Test fun filledInAndTypedTextIsThere() {
        assertFalse(read("form.pdf", 0).line("Filled in").isTyped)
        assertTrue(read("layout.pdf", 4).line("Typed onto the page").isTyped)
        assertFalse(read("layout.pdf", 4).line("The last page").isTyped)
    }

    @Test fun stickyNotesAreNotThere() {
        assertFalse(read("othernotes.pdf", 0).lines.any { "sticky" in it.text })
    }

    @Test fun turnedText() {
        assertFalse(read("layout.pdf", 3).line("Sideways").straight)
        assertTrue("a turned page is read as it is drawn", read("pages.pdf", 5).lines.any { it.text.contains("unicorn6") && it.area.right <= 842 })
    }

    @Test fun arabicIsInReadingOrder() = assertEquals("مرحبا بالعالم", read("arabic.pdf", 0).lines.joinToString(" ") { it.text.trim() })

    @Test fun shapesOfSeveralLettersAreInReadingOrder() {
        val spans = read("ligatures.pdf", 0).lines.flatMap { it.spans }
        fun text(spans: List<Span>) = Normalizer.normalize(spans.joinToString("") { it.text }, Normalizer.Form.NFKC).trim()
        assertEquals("مرحجربا بالنعالنمل", text(spans))
        assertEquals("مرحجربا", text(spans.filter { it.look.has(UNDERLINE) }))
        assertTrue("nothing is bold", spans.none { it.look.has(BOLD) })
    }

    @Test fun thousandsOfCurves() = assertTrue(read("heavy.pdf", 0).shapes.size in 1000..6000)

    /** What is marked while it is read aloud. */
    @Test fun findsASentenceOnThePage() = runBlocking {
        val line = read("report.pdf", 0).line("The quick brown")
        val pdf = (OpenPdf.open(client, { testFile("report.pdf").handle() }, null) as OpenResult.Opened).pdf
        try {
            val area = line.area
            val lines = pdf.call { it.locate(0, area.left, area.top, area.right, area.bottom, line.text.substringBefore(" fox"), 0f) }
            assertEquals(8, lines.size)
            assertEquals(area.left, lines[0], 1f)
            assertTrue("only a part of the line", lines[2] < area.right - 10)
            assertTrue(lines[1] > area.top - 5 && lines[7] < area.bottom + 5)
            assertEquals(0, pdf.call { it.locate(0, area.left, area.top, area.right, area.bottom, "not on this page", 0f) }.size)
        } finally {
            pdf.close()
        }
    }
}
