package com.personal.readpdf.reader

import android.util.Log
import android.view.Choreographer
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.TestProvider
import com.personal.readpdf.openAsOtherApp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Scrolls through the 129 MB scan at 1.5 pages a second. run-tests.sh puts the file on the emulator. */
@RunWith(AndroidJUnit4::class)
class ScrollTest {
    @Test fun noPageIsBlankForHalfASecond() {
        val scan = File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "scan.pdf")
        assertTrue("scan.pdf is missing", scan.exists())
        TestProvider.give(scan, name = "scan.pdf")
        val done = CountDownLatch(1)
        var longestBlank = 0L
        var frames = 0
        openAsOtherApp(TestProvider.uri).use { scenario ->
            var session: ReadingSession? = null
            val limit = System.currentTimeMillis() + 15_000
            while (System.currentTimeMillis() < limit && session?.pictures?.has(0) != true) {
                Thread.sleep(50)
                scenario.onActivity { activity ->
                    session = (ViewModelProvider(activity)[ReaderViewModel::class.java].state.value as? ReaderState.Reading)?.session
                }
            }
            val (viewer, pictures) = checkNotNull(session) { "The scan didn't open" }.run { viewer to pictures }
            scenario.onActivity {
                val speed = 1.5f * viewer.layout.totalHeight / viewer.layout.pageCount
                val start = System.nanoTime()
                val blankSince = mutableMapOf<Int, Long>()
                Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                    override fun doFrame(now: Long) {
                        frames++
                        blankSince.keys.retainAll { it in viewer.visiblePages }
                        for (page in viewer.visiblePages) {
                            if (pictures.has(page)) blankSince -= page
                            else longestBlank = maxOf(longestBlank, now - blankSince.getOrPut(page) { now })
                        }
                        val seconds = (System.nanoTime() - start) / 1e9f
                        viewer.moveTo(Offset(0f, speed * seconds))
                        if (seconds < 20) Choreographer.getInstance().postFrameCallback(this) else done.countDown()
                    }
                })
            }
            assertTrue(done.await(30, TimeUnit.SECONDS))
        }
        Log.i("SCROLL", "longest blank ${longestBlank / 1_000_000} ms, $frames frames in 20 s")
        assertTrue("blank for ${longestBlank / 1_000_000} ms", longestBlank < 500_000_000)
        assertTrue("only $frames frames in 20 s", frames > 900)
    }
}
