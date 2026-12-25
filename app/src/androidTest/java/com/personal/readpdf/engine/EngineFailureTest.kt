package com.personal.readpdf.engine

import android.os.SystemClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.handle
import com.personal.readpdf.hasContent
import com.personal.readpdf.testFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The app must keep working when the engine crashes, hangs or never starts. */
@RunWith(AndroidJUnit4::class)
class EngineFailureTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private suspend fun open(client: EngineClient, name: String) = OpenPdf.open(client, { testFile(name).handle() }, null)

    @Test fun crashReopensTheDocument() = runBlocking {
        val client = EngineClient(context)
        val pdf = (open(client, "simple.pdf") as OpenResult.Opened).pdf
        val before = client.call { it.pid() }
        client.call { it.stop() }
        assertTrue(pdf.draw(0, 400).hasContent())
        assertNotEquals(before, client.call { it.pid() })
        client.disconnect()
    }

    @Test fun stuckEngineIsReplacedOnce() = givesUp(NeverAnswersService::class.java)

    @Test fun engineThatNeverStartsGivesUp() = givesUp(NeverStartsService::class.java)

    private fun givesUp(service: Class<out android.app.Service>) = runBlocking {
        val client = EngineClient(context, service, startLimitMs = 2000, callLimitMs = 2000)
        val start = SystemClock.elapsedRealtime()
        assertEquals(OpenResult.EngineFailed, open(client, "simple.pdf"))
        val took = SystemClock.elapsedRealtime() - start
        assertTrue("two tries, took $took ms", took in 4000..6000)
        client.disconnect()
    }

    @Test fun unexpectedErrorWhileOpeningIsAnAnswer() = runBlocking {
        val client = EngineClient(context, FailsService::class.java)
        assertEquals(OpenResult.EngineFailed, open(client, "simple.pdf"))
        client.disconnect()
    }

    @Test fun sameProcessAcrossFiles() = runBlocking {
        val client = EngineClient(context)
        val before = client.call { it.pid() }
        for (name in listOf("simple.pdf", "smallscan.pdf", "book.pdf")) (open(client, name) as OpenResult.Opened).pdf.close()
        assertEquals(before, client.call { it.pid() })
        client.disconnect()
    }
}
