package com.personal.readpdf.reader

import androidx.compose.runtime.mutableStateListOf
import com.personal.readpdf.library.Position
import kotlin.math.abs

/** The way back after following a link, a search match, a bookmark or an entry in the contents list. */
class Jumps {
    private class Jump(val from: Position, val fromPage: Int, val toPage: Int, val trip: Any?)

    private val all = mutableStateListOf<Jump>()

    val last: Position? get() = all.lastOrNull()?.from
    val targetPage: Int? get() = all.lastOrNull()?.toPage
    val lastPage: Int? get() = all.lastOrNull()?.fromPage

    /**
     * [fromPage] is the page number the reader saw, which is not always the page at the top of the screen.
     * Jumps with the same [trip] count as one, so there is one step back to where it began.
     */
    fun jumped(from: Position, to: Position, fromPage: Int = from.page, trip: Any? = null) {
        if (from == to) return
        val last = all.lastOrNull()
        if (trip != null && last?.trip === trip) {
            all[all.lastIndex] = Jump(last.from, last.fromPage, to.page, trip)
            return
        }
        all += Jump(from, fromPage, to.page, trip)
        if (all.size > 20) all.removeAt(0)
    }

    fun back(): Position? = all.removeLastOrNull()?.from

    /** Three pages away from the target, someone is reading on there and doesn't need the way back. */
    fun nowOn(page: Int) {
        if (all.isNotEmpty() && abs(page - all.last().toPage) >= 3) all.clear()
    }
}
