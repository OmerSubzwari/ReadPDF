package com.personal.readpdf.engine

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class DrawQueueTest {
    private val queue = DrawQueue()
    private val ran = mutableListOf<String>()

    /** Keeps the queue busy while [queueUp] adds work, then lets everything run. */
    private fun whileBusy(queueUp: suspend kotlinx.coroutines.CoroutineScope.() -> Unit) = runBlocking {
        val free = CompletableDeferred<Unit>()
        launch { queue.run(Priority.VISIBLE) { free.await() } }
        yield()
        queueUp()
        yield()
        free.complete(Unit)
    }

    @Test fun visiblePagesGoFirst() {
        whileBusy {
            launch { queue.run(Priority.THUMBNAIL) { ran += "thumbnail" } }
            launch { queue.run(Priority.NEARBY) { ran += "nearby" } }
            launch { queue.run(Priority.VISIBLE) { ran += "visible 1" } }
            launch { queue.run(Priority.VISIBLE) { ran += "visible 2" } }
        }
        assertEquals(listOf("visible 1", "visible 2", "nearby", "thumbnail"), ran)
    }

    @Test fun cancelledWorkIsSkipped() {
        whileBusy {
            val cancelled = launch { queue.run(Priority.VISIBLE) { ran += "cancelled" } }
            launch { queue.run(Priority.NEARBY) { ran += "next" } }
            yield()
            cancelled.cancelAndJoin()
        }
        assertEquals(listOf("next"), ran)
    }

    @Test fun cancellingRunningWorkFreesTheQueue() = runBlocking {
        val running = launch { queue.run(Priority.VISIBLE) { CompletableDeferred<Unit>().await() } }
        yield()
        running.cancelAndJoin()
        queue.run(Priority.THUMBNAIL) { ran += "next" }
        assertEquals(listOf("next"), ran)
    }

    @Test fun aFailureDoesNotStopTheQueue() {
        assertThrows(IllegalStateException::class.java) { runBlocking { queue.run(Priority.VISIBLE) { error("bad page") } } }
        runBlocking { queue.run(Priority.VISIBLE) { ran += "next" } }
        assertEquals(listOf("next"), ran)
    }
}
