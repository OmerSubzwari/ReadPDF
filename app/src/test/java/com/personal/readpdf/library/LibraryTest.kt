package com.personal.readpdf.library

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LibraryTest {
    private fun marked(fingerprint: String) = SavedPdf(fingerprint, "content://$fingerprint", "$fingerprint.pdf", 1, 10, Position(3), bookmarks = listOf(Bookmark(2, "Here")))

    @Test fun savedChangesKeepPageAndBookmarks() {
        val data = LibraryData(listOf(marked("a"), marked("b")))
        val changed = data.withContentsChanged("a", "c")
        assertEquals(listOf("c", "b"), changed.pdfs.map { it.fingerprint })
        assertEquals(Position(3), changed.find("c")!!.position)
        assertEquals("one that is known already is replaced", listOf("b"), data.withContentsChanged("a", "b").pdfs.map { it.fingerprint })
        assertEquals("content://a", data.withContentsChanged("a", "b").pdfs[0].uri)
        assertEquals(data, data.withContentsChanged("x", "b"))
    }

    @Test fun aCopyHasTheSamePageAndBookmarks() {
        val data = LibraryData(listOf(marked("a"))).withCopy("a", "c", "content://new", "new.pdf")
        assertEquals(listOf("c", "a"), data.pdfs.map { it.fingerprint })
        assertEquals(listOf(Bookmark(2, "Here")), data.pdfs[0].bookmarks)
        assertEquals("new.pdf", data.pdfs[0].name)
    }

    @Test fun remembersWhichPdfsAreOpen() {
        fun LibraryData.opened(name: String, instead: String? = null) = withOpened(name, "content://$name", "$name.pdf", 10, false, now = 5, instead)
        val data = LibraryData(listOf(marked("a"))).opened("a").opened("b").opened("c").opened("a")
        assertEquals("in the order they were opened", listOf("a", "b", "c"), data.open)
        assertEquals(listOf("a", "b", "c"), data.openPdfs.map { it.fingerprint })
        assertEquals("the file has other contents now", listOf("a", "d", "c"), data.opened("d", instead = "b").open)
        assertEquals("and those are open already", listOf("a", "c"), data.opened("c", instead = "b").open)
        assertEquals(listOf("a", "b", "c", "d"), data.opened("d", instead = "x").open)
        assertEquals("saved", listOf("a", "d", "c"), data.withContentsChanged("b", "d").open)
        assertEquals(listOf("a", "c"), data.withClosed(listOf("b", "x")).open)
        assertEquals("closing forgets nothing else", 3, data.withClosed(listOf("a", "b", "c")).pdfs.size)
        assertEquals(data, libraryFromJson(data.toJson()))
    }

    @Test fun openPdfsAreNeverDropped() {
        var data = LibraryData()
        for (n in 1..1001) data = data.withOpened("$n", "uri", "name", 1, false, now = n.toLong()).run { if (n > 1) withClosed(listOf("$n")) else this }
        assertEquals(1000, data.pdfs.size)
        assertEquals("1", data.openPdfs.single().fingerprint)
    }

    @get:Rule val temp = TemporaryFolder()
    private val scope = CoroutineScope(Dispatchers.Default)
    private val file get() = File(temp.root, "library.json")

    private fun library() = Library(temp.root, scope)

    private val pdf = SavedPdf(
        fingerprint = "abc", uri = "content://a/1", name = "Notes \"é\".pdf", lastOpened = 1_800_000_000_000, pageCount = 84,
        position = Position(page = 11, offset = 0.4f, zoom = 2.5f, x = 0.1f), crop = true, zoomLock = true,
        bookmarks = listOf(Bookmark(3, "Exam"), Bookmark(9, "Page 10")), locked = true, inRecents = false, textMode = true, language = "nl",
    )

    @Test fun everythingSurvivesARestart() = runBlocking {
        val data = LibraryData(listOf(pdf), listOf("content://tree/a"), Settings(PageColours.SEPIA, keepScreenOn = true, rotationLock = true, volumeKeys = false, edgeBrightness = false, recentsAsList = true, textSize = 24, textSerif = true, textSpace = LineSpace.WIDE, voiceSpeed = 1.3f, voices = mapOf("en" to "en-us-x-a")), open = listOf("abc"))
        library().run { update { data }; flush() }
        assertEquals(data, library().data.value)
    }

    @Test fun onePdfSurvivesOnItsOwn() {
        val marked = pdf.copy(locked = false, highlights = listOf(Highlight(3, "text", 0xFF0000)))
        assertEquals(marked, savedPdfFromJson(marked.toJson().toString()))
        assertEquals("damaged", null, savedPdfFromJson("{"))
        assertEquals("damaged", null, savedPdfFromJson("{}"))
    }

    @Test fun missingFieldsGetDefaults() {
        file.writeText("{}")
        assertEquals(LibraryData(), library().data.value)
        file.writeText("""{"pdfs":[{"fingerprint":"abc","uri":"content://a/1"}],"settings":{"colours":"PURPLE"}}""")
        val data = library().data.value
        assertEquals(Settings(), data.settings)
        assertEquals(Position(), data.pdfs.single().position)
        assertTrue("saved by version 0.1", data.pdfs.single().inRecents)
        assertFalse(File(temp.root, "library.json.damaged").exists())
    }

    @Test fun damagedFileIsKeptAside() = runBlocking {
        library().run { update { LibraryData(listOf(pdf)) }; flush() }
        val half = file.readText().let { it.take(it.length / 2) }
        file.writeText(half)
        val library = library()
        assertEquals(LibraryData(), library.data.value)
        library.update { it.copy(folders = listOf("content://tree/a")) }
        assertTrue(library.flush())
        assertEquals(half, File(temp.root, "library.json.damaged").readText())
        assertEquals(listOf("content://tree/a"), library().data.value.folders)
    }

    @Test fun failedWriteKeepsTheOldFile() = runBlocking {
        val library = library()
        library.update { LibraryData(listOf(pdf)) }
        library.flush()
        val before = file.readText()
        val blocker = File(temp.root, "library.json.new").apply { mkdir() } // the temporary file can't be written
        library.update { LibraryData() }
        assertFalse(library.flush())
        assertEquals(before, file.readText())
        blocker.delete()
        assertTrue("tries again", library.flush())
        assertEquals(LibraryData(), library().data.value)
    }

    @Test fun quickChangesAreWrittenOnce() = runBlocking {
        var seen = emptySet<String>()
        val library = library()
        repeat(50) { count ->
            library.update { it.copy(folders = listOf("folder $count")) }
            if (file.exists()) seen = seen + file.readText()
            delay(10)
        }
        assertTrue("written ${seen.size} times during the changes", seen.size <= 1)
        delay(1500)
        assertEquals(listOf("folder 49"), library().data.value.folders)
    }

    @Test fun sameFileFromAnotherPlaceIsOneEntry() {
        val data = LibraryData(listOf(pdf.copy(fingerprint = "other"), pdf))
            .withOpened("abc", "content://b/2", "Notes (1).pdf", pageCount = 84, locked = true, now = 1_900_000_000_000)
        assertEquals(pdf.copy(uri = "content://b/2", name = "Notes (1).pdf", lastOpened = 1_900_000_000_000, inRecents = true), data.pdfs.first())
        assertEquals(2, data.pdfs.size)
    }

    @Test fun oldestAreDroppedAfter1000() {
        var data = LibraryData()
        for (n in 1..1000) data = data.withOpened("$n", "uri", "name", 1, false, now = n.toLong())
        data = data.withClosed(data.open)
        data = data.change("1") { it.copy(bookmarks = listOf(Bookmark(0, "keep me"))) }
        data = data.withOpened("new", "uri", "name", 1, false, now = 2000)
        assertEquals(1000, data.pdfs.size)
        assertEquals("new", data.pdfs.first().fingerprint)
        assertTrue("has a bookmark", data.pdfs.any { it.fingerprint == "1" })
        assertFalse("oldest without one", data.pdfs.any { it.fingerprint == "2" })
    }

    @Test fun highlightsFollowTheChangedPages() {
        val old = listOf(Highlight(1, "one", 1), Highlight(3, "three", 1))
        val data = LibraryData(listOf(SavedPdf("a", "u", "n", 1, 9, highlights = old), SavedPdf("b", "u", "n", 1, 9, locked = true)))
        val now = data.withHighlights("a", mapOf(2 to listOf(Highlight(2, "two", 1)), 3 to emptyList()))
        assertEquals(listOf("one", "two"), now.find("a")!!.highlights.map { it.text })
        assertEquals(now, libraryFromJson(now.toJson()))
        assertTrue("text of a locked PDF is never kept", data.withHighlights("b", mapOf(1 to old)).find("b")!!.highlights.isEmpty())
    }
}
