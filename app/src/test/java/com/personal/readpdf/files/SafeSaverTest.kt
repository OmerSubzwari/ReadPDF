package com.personal.readpdf.files

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

class SafeSaverTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var folder: File
    private lateinit var user: File
    private lateinit var new: File
    private val old = ByteArray(200_000) { (it * 7).toByte() }
    private val changed = ByteArray(300_000) { (it * 13 + 1).toByte() }

    private class Killed : Error()

    /** [truncates] is false for storage apps that ignore "empty the file first". */
    private class Target(val file: File, val truncates: Boolean = true, override val id: String = file.name) : SaveTarget {
        var failAfter = Long.MAX_VALUE
        var reachable = true
        override fun openRead(): InputStream = if (reachable) file.inputStream() else throw IOException("Not there")
        override fun openWrite(): OutputStream {
            if (!reachable) throw IOException("Not there")
            val file = java.io.RandomAccessFile(file, "rw").apply { if (truncates) setLength(0) }
            return object : OutputStream() {
                var done = 0L
                override fun write(byte: Int) = write(byteArrayOf(byte.toByte()), 0, 1)
                override fun write(bytes: ByteArray, from: Int, count: Int) {
                    if (done + count > failAfter) throw IOException("Broken")
                    file.write(bytes, from, count)
                    done += count
                }
                override fun close() = file.close()
            }
        }
    }

    @Before fun files() {
        folder = File(temp.root, "saves").apply { mkdirs() }
        user = File(temp.root, "user.pdf").apply { writeBytes(old) }
        new = File(temp.root, "new.pdf").apply { writeBytes(changed) }
    }

    private fun save(target: Target = Target(user), onStep: (Step) -> Unit = {}) = SafeSaver(folder, onStep).save(target, new, sha256(old.inputStream()))
    private fun leftovers() = folder.walk().filter { it.isFile }.toList()

    @Test fun saves() {
        assertEquals(Saving.SAVED, save())
        assertArrayEquals(changed, user.readBytes())
        assertTrue(leftovers().isEmpty())
    }

    @Test fun diesAtAnyMoment() {
        for (truncates in listOf(true, false)) for (moment in Step.entries) {
            user.writeBytes(old)
            val target = Target(user, truncates)
            try {
                save(target) { if (it == moment) throw Killed() }
            } catch (_: Killed) {
            }
            SafeSaver(folder).recover { target }
            val expected = if (moment < Step.HALF_WRITTEN) old else if (moment >= Step.WRITTEN && truncates) changed else null
            val now = user.readBytes()
            assertTrue("$moment", now.contentEquals(old) || now.contentEquals(changed))
            if (expected != null) assertArrayEquals("$moment", expected, now)
            assertTrue("$moment", leftovers().isEmpty())
        }
    }

    @Test fun diesAgainWhilePuttingTheOldFileBack() {
        val target = Target(user)
        try { save(target) { if (it == Step.HALF_WRITTEN) throw Killed() } } catch (_: Killed) { }
        user.writeBytes(old.copyOf(50_000)) // as far as the first repair came
        SafeSaver(folder).recover { target }
        assertArrayEquals(old, user.readBytes())
    }

    @Test fun emptyBlocksAfterAPowerCutAreRepaired() {
        val target = Target(user)
        try { save(target) { if (it == Step.HALF_WRITTEN) throw Killed() } } catch (_: Killed) { }
        user.writeBytes(changed.copyOf(100_000) + ByteArray(50_000))
        SafeSaver(folder).recover { target }
        assertArrayEquals(old, user.readBytes())
    }

    @Test fun aFileSavedByAnotherAppMeanwhileIsLeftAlone() {
        val target = Target(user)
        try { save(target) { if (it == Step.HALF_WRITTEN) throw Killed() } } catch (_: Killed) { }
        val other = "something else entirely".toByteArray()
        user.writeBytes(other)
        SafeSaver(folder).recover { target }
        assertArrayEquals(other, user.readBytes())
        assertTrue(leftovers().isEmpty())
    }

    @Test fun changedBeforeSaving() {
        user.writeBytes(old + 1)
        assertEquals(Saving.CHANGED_ELSEWHERE, save())
        assertArrayEquals(old + 1, user.readBytes())
        assertTrue(leftovers().isEmpty())
    }

    @Test fun failedWriteKeepsTheOldFile() {
        val target = object : SaveTarget by Target(user) {
            var writes = 0
            override fun openWrite() = Target(user).apply { if (writes++ == 0) failAfter = 100_000 }.openWrite()
        }
        assertEquals(Saving.FAILED, SafeSaver(folder).save(target, new, sha256(old.inputStream())))
        assertArrayEquals(old, user.readBytes())
        assertTrue(leftovers().isEmpty())
    }

    @Test fun unreachableFileIsRepairedLaterAndDoesNotBlockOthers() {
        val target = Target(user)
        assertEquals(Saving.INTERRUPTED, save(target) { if (it == Step.HALF_WRITTEN) { target.reachable = false; throw IOException("Unplugged") } })
        SafeSaver(folder).recover { target }
        assertTrue("the old file is still kept", leftovers().isNotEmpty())

        val second = temp.newFile("second.pdf").apply { writeBytes(old) }
        assertEquals(Saving.SAVED, save(Target(second)))
        assertArrayEquals(changed, second.readBytes())

        target.reachable = true
        SafeSaver(folder).recover { target }
        assertArrayEquals(old, user.readBytes())
        assertTrue(leftovers().isEmpty())
    }

    @Test fun interruptedSaveCanBeRepairedAfterTheNewFileIsGone() {
        for (end in listOf<(File) -> Unit>({ it.delete() }, { it.writeText("saved again meanwhile") })) {
            files()
            val target = Target(user)
            assertEquals(Saving.INTERRUPTED, save(target) { if (it == Step.HALF_WRITTEN) { target.reachable = false; throw IOException("Unplugged") } })
            end(new)
            target.reachable = true
            SafeSaver(folder).recover { target }
            assertArrayEquals(old, user.readBytes())
            assertTrue(leftovers().isEmpty())
        }
    }

    @Test fun killedSaveCanBeRepairedAfterTheNewFileIsGone() {
        val target = Target(user)
        try { save(target) { if (it == Step.HALF_WRITTEN) throw Killed() } } catch (_: Killed) { }
        target.reachable = false
        SafeSaver(folder).recover { target } // the app starts without the storage
        new.delete()
        target.reachable = true
        SafeSaver(folder).recover { target }
        assertArrayEquals(old, user.readBytes())
    }

    @Test fun backupIsKeptIfItCannotBeToldWhatHappened() {
        val target = Target(user)
        try { save(target) { if (it == Step.HALF_WRITTEN) throw Killed() } } catch (_: Killed) { }
        new.delete()
        SafeSaver(folder).recover { target }
        assertTrue("the only good copy", leftovers().any { it.readBytes().contentEquals(old) })
    }

    @Test fun savingAgainRepairsFirst() {
        val target = Target(user)
        save(target) { if (it == Step.HALF_WRITTEN) { target.reachable = false; throw IOException("Unplugged") } }
        assertEquals(Saving.INTERRUPTED, save(target))
        target.reachable = true
        assertEquals(Saving.SAVED, save(target))
        assertArrayEquals(changed, user.readBytes())
    }
}
