package com.personal.readpdf.engine

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.personal.readpdf.handle
import com.personal.readpdf.hasContent
import com.personal.readpdf.pixels
import com.personal.readpdf.shell
import com.personal.readpdf.testFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EngineTest {
    private val client = EngineClient(InstrumentationRegistry.getInstrumentation().targetContext)

    @After fun disconnect() = client.disconnect()

    private suspend fun open(name: String, password: String? = null) = OpenPdf.open(client, { testFile(name).handle() }, password)

    private suspend fun opened(name: String, password: String? = null) = (open(name, password) as OpenResult.Opened).pdf

    @Test fun opensAndDraws() = runBlocking {
        val pdf = opened("book.pdf")
        assertEquals(30, pdf.sizes.size)
        assertEquals(PageSize(595f, 842f), pdf.sizes[0])
        val page = pdf.draw(0, 400)
        assertEquals(400 to 566, page.width to page.height)
        assertTrue(page.hasContent())
    }

    @Test fun drawsPartOfAPage() = runBlocking {
        val part = opened("simple.pdf").drawPart(0, 4f, 250, 200, 600, 800)
        assertEquals(600 to 800, part.width to part.height)
        assertTrue(part.hasContent())
    }

    @Test fun lockedNeedsPassword() = runBlocking {
        assertEquals(OpenResult.NeedsPassword, open("locked.pdf"))
        assertEquals(OpenResult.NeedsPassword, open("locked.pdf", "wrong"))
        assertEquals(3, opened("locked.pdf", "secret").sizes.size)
    }

    @Test fun damagedAndNotPdf() = runBlocking {
        val process = client.call { it.pid() }
        assertEquals(OpenResult.Damaged, open("damaged.pdf"))
        assertEquals(OpenResult.Damaged, open("notpdf.pdf"))
        assertEquals(3, opened("simple.pdf").sizes.size)
        assertEquals(process, client.call { it.pid() })
    }

    @Test fun hugePageIsLimited() = runBlocking {
        val page = opened("huge.pdf").draw(0, 20_000)
        assertTrue(page.width * page.height <= 16_000_000)
        assertTrue(page.hasContent())
    }

    @Test fun everyTestFileDraws() = runBlocking {
        for (name in listOf("columns.pdf", "arabic.pdf", "form.pdf", "turned.pdf", "smallscan.pdf", "nocopy.pdf")) {
            val pdf = opened(name)
            for (page in pdf.sizes.indices) assertTrue("$name page $page", pdf.draw(page, 600).hasContent())
            pdf.close()
        }
    }

    @Test fun twoDocumentsDrawAtTheSameTime() = runBlocking {
        val first = opened("book.pdf")
        val second = opened("smallscan.pdf")
        val alone = listOf(first.draw(3, 500).pixels(), second.draw(3, 500).pixels())
        val together = List(20) { listOf(async(Dispatchers.IO) { first.draw(3, 500).pixels() }, async(Dispatchers.IO) { second.draw(3, 500).pixels() }) }
        for ((a, b) in together) {
            assertArrayEquals(alone[0], a.await())
            assertArrayEquals(alone[1], b.await())
        }
    }

    @Test fun cancelStopsADraw() = runBlocking {
        val pdf = opened("heavy.pdf")
        val slow = async(Dispatchers.IO) { runCatching { pdf.call { it.renderPage(7, 0, 2000) } } }
        delay(100)
        pdf.call { it.cancel(7) }
        assertTrue("was cancelled", slow.await().exceptionOrNull()?.message.orEmpty().contains("cancelled"))
        assertEquals(300, pdf.call { it.renderPage(8, 0, 300) }.width)
    }

    @Test fun cancellingTheCallerCancelsTheDraw() = runBlocking {
        val pdf = opened("heavy.pdf")
        val normal = kotlin.system.measureTimeMillis { pdf.draw(0, 2000) }
        val draw = async(Dispatchers.IO) { pdf.draw(0, 2000) }
        delay(100)
        draw.cancel()
        val next = kotlin.system.measureTimeMillis { pdf.call { it.pageSizes() } }
        assertTrue("next call waited $next ms, a full draw takes $normal ms", next < normal / 2)
    }

    @Test fun engineHasNoPermissions() = runBlocking {
        val process = client.call { it.pid() }
        assertNotEquals(android.os.Process.myPid(), process)
        val user = shell("ps -o UID= -p $process").trim().toInt() % 100_000
        assertTrue("user id $user is isolated", user in 90_000..99_999)
    }
}
