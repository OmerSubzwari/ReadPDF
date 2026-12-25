package com.personal.readpdf.engine

import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.artifex.mupdf.fitz.Document
import com.personal.readpdf.handle
import com.personal.readpdf.testFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Pages are written as "source.page+turn", counted from 0. pages.pdf has the word unicornN on page N, counted from 1. */
@RunWith(AndroidJUnit4::class)
class ArrangeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val client = EngineClient(context)
    private val result = File(context.cacheDir, "arranged.pdf")

    @After fun clean() {
        client.disconnect()
        result.delete()
    }

    private suspend fun open(file: File, password: String? = null) = (OpenPdf.open(client, { file.handle() }, password) as OpenResult.Opened).pdf

    private suspend fun arrange(name: String, pages: String, vararg others: String, password: String? = null, whole: Boolean = true, check: suspend (OpenPdf) -> Unit) {
        val list = pages.split(" ").map { it.split(".", "+") }
        val pdf = open(testFile(name), password)
        val files = others.map { testFile(it).handle() }.toTypedArray()
        pdf.edit { it.arrange(list.numbers(0), list.numbers(1), list.numbers(2), files, whole) }
        val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        ParcelFileDescriptor.open(result, mode).use { to -> pdf.edit { it.save(to) } }
        pdf.close()
        open(result, password).let { check(it); it.close() }
    }

    private fun List<List<String>>.numbers(at: Int) = map { it.getOrNull(at)?.toInt() ?: 0 }.toIntArray()

    /** Which of the unicorns are on each page. */
    private suspend fun OpenPdf.unicorns() = sizes.indices.map { page -> (1..6).filter { n -> call { it.search(page, "unicorn$n") }.isNotEmpty() }.joinToString("") }

    /** Everything readable in the file: also what no page shows any more. */
    private fun everything(): String {
        val pdf = Document.openDocument(result.path).asPDF()
        try {
            return (1 until pdf.countObjects()).joinToString("\n") { number ->
                val item = pdf.newIndirect(number, 0)
                item.resolve()?.toString(true).orEmpty() + if (item.isStream) item.readStream().toString(Charsets.ISO_8859_1) else ""
            }
        } finally {
            pdf.destroy()
        }
    }

    private fun hex(text: String) = text.toByteArray().joinToString("") { "%02x".format(it) }
    private fun String.has(text: String) = contains(text) || contains(hex(text), ignoreCase = true)

    @Test fun movesPages() = runBlocking {
        arrange("pages.pdf", "0.5 0.0 0.1 0.2 0.3 0.4") { assertEquals(listOf("6", "1", "2", "3", "4", "5"), it.unicorns()) }
    }

    @Test fun turnsPages() = runBlocking {
        arrange("pages.pdf", "0.0+90 0.1 0.2 0.3 0.4 0.5+270") { pdf ->
            assertEquals(PageSize(842f, 595f), pdf.sizes[0])
            assertEquals(PageSize(595f, 842f), pdf.sizes[1])
            assertEquals("page 6 was turned by 90 already", PageSize(595f, 842f), pdf.sizes[5])
            assertEquals(listOf("1", "2", "3", "4", "5", "6"), pdf.unicorns())
        }
    }

    @Test fun contentsListAndLinksFollowTheirPages() = runBlocking {
        arrange("pages.pdf", "0.4 0.3 0.0 0.1") { pdf ->
            assertEquals(listOf("One" to 2, "Two" to 3, "Four" to 1), pdf.call { it.outline(0) }.map { it.title to it.page })
            assertEquals("the link to the deleted page 3 is gone", listOf(0), pdf.call { it.links(2) }.map { it.page })
            assertEquals("https://example.com/a", pdf.call { it.links(3) }.single().address)
        }
    }

    @Test fun notesFollowTheirPages() = runBlocking {
        arrange("pages.pdf", "0.2+90 0.1 0.0") { pdf ->
            assertEquals(listOf("note3", "sticky3"), pdf.call { it.notes(0) }.map { it.text }.sorted())
            assertEquals(listOf("note2", "sticky2"), pdf.call { it.notes(1) }.map { it.text }.sorted())
            assertEquals("still on its word", "unicorn3", pdf.call { it.notes(0) }.single { it.text == "note3" }.marked)
        }
    }

    @Test fun formStillWorks() = runBlocking {
        arrange("pages.pdf", "0.4 0.3 0.0") { pdf ->
            val fields = pdf.call { it.fields(1) }
            assertEquals(listOf("sharedvalue", "value4"), fields.map { it.value }.sorted())
            assertTrue(pdf.edit { it.setField(1, fields.single { it.value == "sharedvalue" }.id, "new") } != 0)
            assertEquals("the other half of the field", "new", pdf.call { it.fields(0) }.single().value)
        }
    }

    @Test fun oneHalfOfASharedFieldStays() = runBlocking {
        arrange("pages.pdf", "0.0 0.4") { pdf ->
            val field = pdf.call { it.fields(1) }.single()
            assertEquals("sharedvalue", field.value)
            pdf.edit { it.setField(1, field.id, "new") }
            assertEquals("new", pdf.call { it.fields(1) }.single().value)
        }
        assertFalse(everything().has("value4"))
    }

    @Test fun deletedPagesAreReallyGone() = runBlocking {
        arrange("pages.pdf", "0.0 0.4") { assertEquals(listOf("1", "5"), it.unicorns()) }
        val all = everything()
        assertTrue("the test can see what is there", all.has("unicorn1") && all.has("sharedvalue"))
        for (gone in listOf("unicorn2", "unicorn3", "unicorn4", "unicorn6", "note2", "sticky3", "value4", "value6", "field6", "example.com")) assertFalse(gone, all.has(gone))
    }

    @Test fun attachmentsStayUnlessPagesAreTakenOut() = runBlocking {
        arrange("pages.pdf", "0.1 0.0 0.2 0.3 0.4 0.5") { }
        assertTrue(everything().contains("<attached/>"))
        arrange("pages.pdf", "0.1", whole = false) { }
        assertFalse(everything().contains("<attached/>"))
    }

    @Test fun nothingIsLostIfPagesAreOnlyTurned() = runBlocking {
        arrange("pages.pdf", "0.0+180 0.1 0.2 0.3 0.4 0.5") { pdf ->
            assertEquals(4, pdf.call { it.outline(0) }.size)
            assertEquals(2, pdf.call { it.links(0) }.size)
        }
        assertTrue("other entries of the PDF too", everything().contains("/UseAttachments"))
    }

    @Test fun addsPagesOfAnotherPdf() = runBlocking {
        arrange("simple.pdf", "0.0 1.2 1.0+90 1.4 0.1 0.2 1.3", "pages.pdf") { pdf ->
            assertEquals(listOf("", "3", "1", "5", "", "", "4"), pdf.unicorns())
            assertEquals("with their notes", listOf("note3", "sticky3"), pdf.call { it.notes(1) }.map { it.text }.sorted())
            assertEquals("with links to where the pages are now", listOf(1, 3), pdf.call { it.links(2) }.map { it.page }.sorted())
            assertEquals("fields can't be filled in any more", 0, pdf.call { it.fields(6) }.size)
            assertTrue("but show what was in them", pdf.call { it.search(6, "value4") }.isNotEmpty())
        }
    }

    @Test fun addedLinksGoToTheSamePlace() = runBlocking {
        val original = open(testFile("pages.pdf")).let { pdf -> pdf.call { it.links(0) }.also { pdf.close() } }
        arrange("simple.pdf", "0.0 1.0 1.2 1.4", "pages.pdf") { pdf ->
            val links = pdf.call { it.links(1) }
            assertEquals(original.map { listOf(it.left, it.top, it.right, it.bottom, it.y) }, links.map { listOf(it.left, it.top, it.right, it.bottom, it.y) })
            assertEquals(listOf(2, 3), links.map { it.page })
        }
    }

    @Test fun linksToPagesThatWereNotAddedAreLeftOut() = runBlocking {
        arrange("simple.pdf", "0.0 1.0 1.4", "pages.pdf") { pdf -> assertEquals(listOf(2), pdf.call { it.links(1) }.map { it.page }) }
        assertFalse(everything().has("unicorn3"))
    }

    @Test fun webLinksOfAddedPagesStay() = runBlocking {
        arrange("simple.pdf", "0.0 1.1", "pages.pdf") { pdf -> assertEquals("https://example.com/a", pdf.call { it.links(1) }.single().address) }
    }

    @Test fun takesTurnedAndCroppedPagesAsTheyLook() = runBlocking {
        val before = open(testFile("turned.pdf")).let { pdf -> pdf.sizes to pdf.sizes.indices.map { n -> pdf.call { it.search(n, "TARGET") }.single().quads.toList() } }
        arrange("simple.pdf", "0.0 1.0 1.1 1.2 1.3", "turned.pdf") { pdf ->
            assertEquals(before.first, pdf.sizes.drop(1))
            assertEquals(before.second, (1..4).map { n -> pdf.call { it.search(n, "TARGET") }.single().quads.toList() })
        }
    }

    @Test fun theSamePdfCanBeAddedTwice() = runBlocking {
        arrange("pages.pdf", "0.0 1.0 2.0", "pages.pdf", "pages.pdf") { assertEquals(listOf("1", "1", "1"), it.unicorns()) }
    }

    @Test fun onlyPagesOfOtherPdfs() = runBlocking {
        arrange("simple.pdf", "1.3 1.4", "pages.pdf") { assertEquals(listOf("4", "5"), it.unicorns()) }
        assertFalse(everything().has("Big Heading"))
    }

    @Test fun protectedPdfStaysProtected() = runBlocking {
        arrange("locked.pdf", "0.2 1.0 0.0", "pages.pdf", password = "secret") { assertEquals(listOf("", "1", ""), it.unicorns()) }
        assertEquals(OpenResult.NeedsPassword, OpenPdf.open(client, { result.handle() }, null))
    }

    @Test fun respectsWhatTheAuthorAllows() = runBlocking {
        assertFalse(open(testFile("nocopy.pdf")).call { it.canArrange() })
        assertTrue(open(testFile("pages.pdf")).call { it.canArrange() })
    }

    @Test fun aBrokenPageCanBeDeletedAndDoesNotDisturbTurning() = runBlocking {
        arrange("badpage.pdf", "0.2 0.0") { assertEquals(2, it.sizes.size) }
        arrange("badpage.pdf", "0.0+90 0.1 0.2 0.3") { assertEquals(listOf(842f, 595f, 595f), it.sizes.map { size -> size.width }) }
    }

    /** Without the table that says where everything is, MuPDF has to repair the file while it reads it. */
    @Test fun repairedPdfsWork() = runBlocking {
        val whole = testFile("pages.pdf").readBytes()
        val damaged = File(context.cacheDir, "test-repair.pdf")
        damaged.writeBytes(whole.copyOf(whole.size - 40) + "startxref\n77\n%%EOF".toByteArray())
        val pdf = open(damaged)
        pdf.edit { it.arrange(intArrayOf(1, 0, 0), intArrayOf(2, 4, 0), IntArray(3), arrayOf(damaged.handle()), true) }
        val mode = ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_TRUNCATE
        ParcelFileDescriptor.open(result, mode).use { to -> pdf.edit { it.save(to) } }
        pdf.close()
        assertEquals(listOf("3", "5", "1"), open(result).unicorns())
    }

    @Test fun strangeRequestsFail() = runBlocking {
        for (pages in listOf("0.9", "1.0", "0.0 0.0")) {
            val list = pages.split(" ").map { it.split(".") }
            val pdf = open(testFile("simple.pdf"))
            assertNotNull(pages, runCatching { pdf.edit { it.arrange(list.numbers(0), list.numbers(1), IntArray(list.size), emptyArray(), true) } }.exceptionOrNull())
            pdf.close()
        }
        val pdf = open(testFile("simple.pdf"))
        assertNotNull("no pages at all", runCatching { pdf.edit { it.arrange(IntArray(0), IntArray(0), IntArray(0), emptyArray(), true) } }.exceptionOrNull())
        assertNull("one that is fine", runCatching { pdf.edit { it.arrange(intArrayOf(0), intArrayOf(1), IntArray(1), emptyArray(), true) } }.exceptionOrNull())
    }
}
