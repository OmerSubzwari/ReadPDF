package com.personal.readpdf.files

import android.app.Activity
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/** "Recent" in Android's file picker gives files of the media storage, which says that they can't be written. */
class PickedFromRecentTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val path = "/sdcard/Documents/picked-${System.nanoTime()}.pdf"
    private val old = ByteArray(5000)
    private lateinit var picked: Uri
    private var borrower: Activity? = null

    /** The shell makes the file and lends it to an empty activity, because an app can't give itself this permission. */
    @Before
    fun pick() {
        assumeTrue(Build.VERSION.SDK_INT >= 33) // older ones really refuse
        shell("dd if=/dev/zero of=$path bs=5000 count=1")
        val row = shell("content query --uri content://media/external/file --projection _id --where _display_name='${File(path).name}'")
        val id = Regex("_id=(\\d+)").find(row)?.groupValues?.get(1) ?: error("Not in the media storage: $row")
        picked = DocumentsContract.buildDocumentUri("com.android.providers.media.documents", "document:$id")
        val activity = "androidx.activity.ComponentActivity"
        val monitor = instrumentation.addMonitor(activity, null, false)
        shell("am start -n ${context.packageName}/$activity -d $picked --grant-read-uri-permission --grant-write-uri-permission")
        borrower = instrumentation.waitForMonitorWithTimeout(monitor, 10_000) ?: error("The activity didn't start")
    }

    @After
    fun remove() {
        borrower?.finish()
        shell("rm -f $path")
    }

    @Test
    fun canBeSaved() {
        assertTrue(mayWrite(context, picked))
        assertArrayEquals("asking changes nothing", old, read())

        val new = File(context.cacheDir, "new.pdf").apply { writeBytes(ByteArray(3000) { 2 }) } // shorter than the old one
        val saver = SafeSaver(File(context.cacheDir, "recent-saves"))
        assertEquals(Saving.SAVED, saver.save(UserFile(context.contentResolver, picked), new, sha256(old.inputStream())))
        assertArrayEquals(new.readBytes(), read())
        new.delete()
    }

    @Test
    fun staysReadableWhenItIsNoLongerLent() = runBlocking {
        val opener = FileOpener(context)
        val file = opener.open(picked) { _, _ -> }
        opener.keepLent(file)
        borrower?.finish()
        waitUntil { runCatching { read() }.isFailure }
        assertEquals("only gone from the other app", Access.OK, opener.access(picked, file.fingerprint))
        val copy = opener.openCopy(picked, file.name, file.fingerprint)
        assertArrayEquals(old, ParcelFileDescriptor.AutoCloseInputStream(copy!!.open()).use { it.readBytes() })
    }

    private fun waitUntil(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!done()) {
            check(System.nanoTime() < end) { "Android still lends it" }
            Thread.sleep(100)
        }
    }

    private fun read() = context.contentResolver.openInputStream(picked)!!.use { it.readBytes() }

    private fun shell(command: String) =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes().decodeToString() }
}
