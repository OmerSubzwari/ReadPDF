package com.personal.readpdf.files

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.TestProvider
import com.personal.readpdf.testFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.system.measureTimeMillis

@RunWith(AndroidJUnit4::class)
class FileOpenerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val copies = File(context.cacheDir, "opened")
    private val opener = FileOpener(context)
    private val progress = mutableListOf<Pair<Long, Long?>>()

    @Before fun clean() { copies.deleteRecursively() }

    private suspend fun open(uri: Uri) = opener.open(uri) { done, total -> progress += done to total }

    private fun ReadableFile.bytes() = android.os.ParcelFileDescriptor.AutoCloseInputStream(open()).use { it.readBytes() }

    @Test fun fileOnThePhoneIsNotCopied() = runBlocking {
        val resolver = context.contentResolver
        val source = testFile("simple.pdf")
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "readpdf-test.pdf")
            put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
        })!!
        try {
            resolver.openOutputStream(uri)!!.use { it.write(source.readBytes()) }
            val file = open(uri)
            assertArrayEquals(source.readBytes(), file.bytes())
            assertEquals("readpdf-test.pdf", file.name)
            assertEquals(source.length(), file.size)
            assertTrue(copies.listFiles().isNullOrEmpty())
            assertTrue(progress.isEmpty())
        } finally {
            resolver.delete(uri, null, null)
        }
    }

    @Test fun unknownAppsFileIsCopied() = runBlocking {
        val source = testFile("smallscan.pdf")
        TestProvider.give(source, name = "../From chat")
        val file = open(TestProvider.uri)
        assertArrayEquals(source.readBytes(), file.bytes())
        assertEquals("From chat.pdf", file.name)
        assertEquals(source.length() to source.length(), progress.last())
        TestProvider.give(null)
        assertArrayEquals("still readable without the other app", source.readBytes(), file.bytes())
    }

    @Test fun sameFileIsKeptOnce() = runBlocking {
        TestProvider.give(testFile("simple.pdf"))
        assertEquals(open(TestProvider.uri).fingerprint, open(TestProvider.uri).fingerprint)
        assertEquals(1, copies.listFiles()!!.size)
    }

    @Test fun pipeWithoutSizeIsCopied() = runBlocking {
        val source = testFile("smallscan.pdf")
        TestProvider.give(source, name = null, size = null, asPipe = true)
        val file = open(TestProvider.uri)
        assertArrayEquals(source.readBytes(), file.bytes())
        assertEquals(source.length() to null, progress.last())
        assertEquals("document.pdf", file.name)
    }

    @Test fun cancelStopsTheCopy() = runBlocking {
        TestProvider.give(testFile("smallscan.pdf"), asPipe = true, delayPerPart = 300) // about 15 seconds
        val job = launch(Dispatchers.Default) { open(TestProvider.uri) }
        delay(1000)
        assertTrue("copying", progress.isNotEmpty())
        assertTrue("returns at once", measureTimeMillis { job.cancelAndJoin() } < 500)
        delay(1000)
        assertTrue("no partial copy", copies.listFiles().isNullOrEmpty())
    }

    @Test fun missingFileIsUnavailable() {
        TestProvider.give(null)
        val notAllowed = Uri.parse("file:///data/data/com.personal.readpdf/files/library.json")
        for (uri in listOf(TestProvider.uri, Uri.parse("content://nobody/x"), notAllowed)) {
            assertThrows(FileUnavailable::class.java) { runBlocking { open(uri) } }
        }
    }

    @Test fun failingAppCountsAsUnavailable() {
        for (error in listOf(IllegalStateException("not ready"), NullPointerException(), UnsupportedOperationException())) {
            TestProvider.give(testFile("simple.pdf"))
            TestProvider.error = error
            assertThrows(FileUnavailable::class.java) { runBlocking { open(TestProvider.uri) } }
        }
    }

    @Test fun tooBigForThePhone() {
        TestProvider.give(testFile("simple.pdf"), size = Long.MAX_VALUE / 2)
        assertThrows(NoSpace::class.java) { runBlocking { open(TestProvider.uri) } }
        assertTrue(copies.listFiles().isNullOrEmpty())
    }

    @Test fun oldCopiesAreRemoved() {
        copies.mkdirs()
        val day = 24 * 60 * 60 * 1000L
        val old = File(copies, "old.pdf").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 8 * day) }
        val recent = File(copies, "recent.pdf").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 6 * day) }
        val open = File(copies, "open.pdf").apply { writeText("x"); setLastModified(System.currentTimeMillis() - 80 * day) }
        opener.removeOldCopies(open = listOf("open"))
        assertFalse(old.exists())
        assertTrue(open.exists())
        assertTrue(recent.exists())
    }
}
