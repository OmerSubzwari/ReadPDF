package com.personal.readpdf.files

import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.App
import com.personal.readpdf.TestDocuments
import com.personal.readpdf.TestProvider
import com.personal.readpdf.forgetEverything
import com.personal.readpdf.openAsOtherApp
import com.personal.readpdf.shell
import com.personal.readpdf.showBars
import com.personal.readpdf.testFile
import com.personal.readpdf.waitForPage
import com.personal.readpdf.waitForText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class OutgoingTest {
    @get:Rule val rule = createEmptyComposeRule()
    private val app = InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as App
    private val folder = TestDocuments.folder(app)
    private val shared = File(app.cacheDir, "shared")
    private val outgoing = Outgoing(app)

    @Before fun clean() {
        forgetEverything()
        folder.deleteRecursively()
        shared.deleteRecursively()
    }

    private suspend fun opened(name: String): ReadableFile {
        TestProvider.give(testFile(name), name = name)
        return FileOpener(app).open(TestProvider.uri) { _, _ -> }
    }

    private fun newFile(name: String): Uri = File(TestDocuments.folder(app), name).createNewFile().let { TestDocuments.uri(name) }

    @Test fun copyIsIdentical() = runBlocking {
        assertEquals(SaveResult.SAVED, outgoing.saveCopy(opened("smallscan.pdf"), newFile("copy.pdf")))
        assertArrayEquals(testFile("smallscan.pdf").readBytes(), File(folder, "copy.pdf").readBytes())
    }

    @Test fun replacesALongerFileCompletely() = runBlocking {
        val target = newFile("old.pdf")
        File(folder, "old.pdf").writeBytes(ByteArray(5_000_000) { 1 })
        assertEquals(SaveResult.SAVED, outgoing.saveCopy(opened("simple.pdf"), target))
        assertArrayEquals(testFile("simple.pdf").readBytes(), File(folder, "old.pdf").readBytes())
    }

    /** Opening the target for writing empties it, which would destroy the PDF that is being read. */
    @Test fun savingOverTheOpenFileKeepsIt() = runBlocking {
        val uri = newFile("same.pdf")
        val file = File(folder, "same.pdf").apply { writeBytes(testFile("simple.pdf").readBytes()) }
        val open = ReadableFile(Uri.parse("content://another/address"), "same.pdf", file.length(), "f") { app.contentResolver.openFileDescriptor(uri, "r")!! }
        assertEquals(SaveResult.SAVED, outgoing.saveCopy(open, uri))
        assertArrayEquals(testFile("simple.pdf").readBytes(), file.readBytes())
    }

    @Test fun unreadablePdfDoesNotHarmTheFileItWouldReplace() = runBlocking {
        val gone = ReadableFile(Uri.parse("content://another/address"), "gone.pdf", 100, "f") { throw FileUnavailable() }
        val old = newFile("old.pdf")
        File(folder, "old.pdf").writeText("still needed")
        assertEquals(SaveResult.FAILED, outgoing.saveCopy(gone, old))
        assertEquals("still needed", File(folder, "old.pdf").readText())

        assertEquals(SaveResult.FAILED, outgoing.saveCopy(gone, newFile("new.pdf")))
        assertFalse("an empty new file is removed", File(folder, "new.pdf").exists())
    }

    @Test fun failedCopyLeavesNothingBehind() = runBlocking {
        assertEquals(SaveResult.FAILED, outgoing.saveCopy(opened("smallscan.pdf"), newFile("broken.pdf")))
        assertFalse(File(folder, "broken.pdf").exists())
    }

    @Test fun fullStorageSaysSo() = runBlocking {
        assertEquals(SaveResult.NO_SPACE, outgoing.saveCopy(opened("smallscan.pdf"), newFile("full.pdf")))
        assertFalse(File(folder, "full.pdf").exists())
    }

    @Test fun otherAppsCanReadTheSharedPdf() = runBlocking {
        val uri = outgoing.shareUri(opened("book.pdf"))
        val intent = shareIntent(uri, "application/pdf")
        assertEquals("application/pdf", intent.type)
        assertEquals("application/pdf", app.contentResolver.getType(uri))
        assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        assertEquals("read access only", 0, intent.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        // The shell is another app; it gets the same access as the one that is chosen in the share menu
        assertFalse("closed without permission", shell("content read --uri $uri").contains("%PDF"))
        app.grantUriPermission("com.android.shell", uri, intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertTrue(shell("content read --uri $uri").contains("%PDF"))
        assertTrue(shell("content query --uri $uri").contains("_display_name=book.pdf"))
    }

    @Test fun sharedNamesEndWithPdf() = runBlocking {
        TestProvider.give(testFile("simple.pdf"), name = "invoice 12.3")
        val uri = outgoing.shareUri(FileOpener(app).open(TestProvider.uri) { _, _ -> })
        assertEquals("invoice 12.3.pdf", uri.lastPathSegment)
    }

    @Test fun oldSharedFilesAreRemoved() = runBlocking {
        outgoing.shareUri(opened("simple.pdf"))
        outgoing.shareUri(opened("book.pdf"))
        val old = shared.walk().single { it.name == "simple.pdf" }
        assertTrue(old.setLastModified(System.currentTimeMillis() - 25 * 60 * 60 * 1000))
        outgoing.removeOldShared()
        assertEquals(listOf("book.pdf"), shared.walk().filter { it.isFile }.map { it.name }.toList())
        assertEquals("no empty folders", 1, shared.listFiles()!!.size)
    }

    @Test fun sharingAsksWhatToDo() {
        openAsOtherApp("book.pdf").use {
            rule.waitForPage(1, of = 30)
            rule.showBars()
            rule.onNodeWithText("Share").performClick()
            rule.waitForText("Save a copy to the phone")
            assertTrue(rule.onAllNodes(hasText("Share PDF")).fetchSemanticsNodes().isNotEmpty())
        }
    }
}
