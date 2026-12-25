package com.personal.readpdf.files

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class WorkingCopiesTest {
    @get:Rule val temp = TemporaryFolder()
    private val old = ByteArray(100_000) { (it * 7).toByte() }
    private val changed = ByteArray(120_000) { (it * 13 + 1).toByte() }
    private lateinit var original: String
    private fun copies() = WorkingCopies(File(temp.root, "edits")) // a new one each time, as after a restart
    private fun print(bytes: ByteArray) = temp.newFile().apply { writeBytes(bytes) }.fingerprint()
    private fun start() = copies().start({ old.inputStream() }, original, "content://a/1", "a.pdf")

    private fun WorkingCopies.Edits.put(write: (File) -> Unit) = runBlocking { write { write(it) } }

    @Before fun fingerprint() { original = print(old) }

    @Test fun nothingIsLeftWithoutChanges() {
        val edits = start()
        assertArrayEquals(old, edits.file.readBytes())
        assertFalse(edits.hasChanges)
        assertNull(copies().find(original, "content://a/1"))
        assertEquals(emptySet<String>(), copies().unsaved())
    }

    @Test fun changesSurviveARestart() {
        start().put { it.writeBytes(changed) }
        val found = copies().find(original, "content://a/1")!!
        assertEquals(setOf(original), copies().unsaved())
        assertArrayEquals(changed, found.file.readBytes())
        assertEquals(sha256(old.inputStream()), found.originalSha256)
        assertEquals("a.pdf", found.name)
    }

    @Test fun remembersWhatWasKnownBeforeThePagesWereMoved() {
        val edits = start()
        assertNull(edits.before)
        edits.remember("page 3 has a bookmark")
        edits.put { it.writeBytes(changed) }
        val found = copies().find(original, "content://a/1")!!
        assertEquals("page 3 has a bookmark", found.before)
        found.saved()
        assertNull("the user's file now has the moved pages", found.before)
    }

    @Test fun changesCanBeTakenBack() {
        val edits = start()
        edits.remember("x")
        edits.put { it.writeBytes(changed) }
        edits.takeBack()
        assertArrayEquals(old, edits.file.readBytes())
        assertFalse(edits.hasChanges)
        assertNull(edits.before)
        assertNull(copies().find(original, "content://a/1"))
    }

    @Test fun failedWriteKeepsTheLastOne() {
        val edits = start()
        edits.put { it.writeBytes(changed) }
        try { edits.put { it.writeBytes(ByteArray(10)); throw IOException("Full") } } catch (_: IOException) { }
        assertArrayEquals(changed, copies().find(original, "x")!!.file.readBytes())
    }

    @Test fun halfACopyIsNotUsed() {
        try { copies().start({ throw IOException("Gone") }, original, "u", "a.pdf") } catch (_: IOException) { }
        assertNull(copies().find(original, "u"))
        try { copies().start({ changed.inputStream() }, original, "u", "a.pdf"); throw AssertionError("It isn't the same file any more") } catch (_: IOException) { }
        assertArrayEquals(old, start().file.readBytes())
    }

    @Test fun foundByAddressWhenTheFileWasChanged() {
        start().put { it.writeBytes(changed) }
        val found = copies().find(print(ByteArray(5)), "content://a/1")!!
        assertEquals(original, found.fingerprint)
        assertNull(copies().find(print(ByteArray(5)), "content://a/2"))
        assertNull("a lent address can stand for another PDF", copies().find(print(ByteArray(5)), "content://a/1", lent = true))
        assertEquals(original, copies().find(original, "content://a/1", lent = true)!!.fingerprint)
    }

    @Test fun movedFileIsSavedAtItsNewPlace() {
        start().put { it.writeBytes(changed) }
        assertEquals("content://b/2", copies().find(original, "content://b/2")!!.uri)
        assertEquals("content://b/2", copies().find(original, "content://b/2")!!.uri)
    }

    @Test fun goesOnAfterSaving() {
        val edits = start()
        edits.put { it.writeBytes(changed) }
        edits.saved()
        assertEquals(print(changed), edits.fingerprint)
        assertEquals(sha256(changed.inputStream()), edits.originalSha256)
        assertFalse(edits.hasChanges)
        assertArrayEquals(changed, edits.file.readBytes())
        edits.put { it.writeBytes(old) }
        assertArrayEquals(old, copies().find(print(changed), "x")!!.file.readBytes())
    }

    /** The app was ended after the file was saved but before that was written down. */
    @Test fun knowsThatTheChangesWereSaved() {
        start().put { it.writeBytes(changed) }
        val found = copies().find(print(changed), "content://a/1")!!
        assertTrue(found.isSavedAs(print(changed)))
        assertFalse(found.isSavedAs(original))
    }

    @Test fun discard() {
        val edits = start()
        edits.put { it.writeBytes(changed) }
        edits.discard()
        assertNull(copies().find(original, "content://a/1"))
        assertTrue(File(temp.root, "edits").list().isNullOrEmpty())
    }
}
