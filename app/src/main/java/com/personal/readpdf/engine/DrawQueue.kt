package com.personal.readpdf.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import java.util.PriorityQueue

enum class Priority { VISIBLE, NEARBY, TEXT, THUMBNAIL }

/** Lets one piece of work at a time use a document, the most urgent first. */
class DrawQueue {
    private class Turn(val priority: Priority, val order: Long) {
        val given = CompletableDeferred<Unit>()
    }

    private val waiting = PriorityQueue(compareBy<Turn>({ it.priority }, { it.order }))
    private var busy = false
    private var count = 0L

    suspend fun <T> run(priority: Priority, block: suspend () -> T): T {
        waitForTurn(priority)
        try {
            return block()
        } finally {
            giveTurnToNext()
        }
    }

    private suspend fun waitForTurn(priority: Priority) {
        val turn = synchronized(waiting) {
            if (!busy) {
                busy = true
                return
            }
            Turn(priority, count++).also { waiting += it }
        }
        try {
            turn.given.await()
        } catch (e: CancellationException) {
            // The turn may have been given at the same moment; then it has to be passed on
            if (!synchronized(waiting) { waiting.remove(turn) }) giveTurnToNext()
            throw e
        }
    }

    private fun giveTurnToNext() {
        val next = synchronized(waiting) { waiting.poll().also { if (it == null) busy = false } }
        next?.given?.complete(Unit)
    }
}
