package com.personal.readpdf.pages

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Page [page] of the PDF with the number [source], turned clockwise by [turn] degrees. A list of these is what a PDF will become. */
data class PlacedPage(val source: Int, val page: Int, val turn: Int = 0) {
    /** Stays the same wherever the page goes. */
    val id get() = source * 10_000_000L + page
}

fun allPages(source: Int, count: Int) = List(count) { PlacedPage(source, it) }

fun List<PlacedPage>.turned(ids: Set<Long>) = map { if (it.id in ids) it.copy(turn = (it.turn + 90) % 360) else it }

fun List<PlacedPage>.without(ids: Set<Long>) = filter { it.id !in ids }

/** Puts the pages where the page [over] is now, which makes room for them. They stay in order. */
fun List<PlacedPage>.moved(ids: Set<Long>, over: Long): List<PlacedPage> {
    val target = indexOfFirst { it.id == over }
    val first = indexOfFirst { it.id in ids }
    if (target < 0 || first < 0 || over in ids) return this
    val rest = without(ids)
    val at = rest.indexOfFirst { it.id == over } + if (target > first) 1 else 0
    return rest.take(at) + filter { it.id in ids } + rest.drop(at)
}

/** Puts [new] behind the last of the pages [after], or at the end if there are none. */
fun List<PlacedPage>.withAdded(new: List<PlacedPage>, after: Set<Long>): List<PlacedPage> {
    val at = (indexOfLast { it.id in after } + 1).takeIf { it > 0 } ?: size
    return take(at) + new + drop(at)
}

/** Where the pages of one PDF are now, by where they were. Deleted ones are missing. */
fun List<PlacedPage>.placesOf(source: Int): Map<Int, Int> =
    withIndex().filter { it.value.source == source }.associate { it.value.page to it.index }

/** The steps that can be undone. */
class History(start: List<PlacedPage>) {
    private var steps by mutableStateOf(listOf(start))
    private var at by mutableStateOf(0)
    val now get() = steps[at]
    val canUndo get() = at > 0
    val canRedo get() = at < steps.lastIndex

    fun add(pages: List<PlacedPage>) {
        if (pages == now) return
        steps = steps.take(at + 1) + listOf(pages)
        at = steps.lastIndex
    }

    fun undo() { if (canUndo) at-- }
    fun redo() { if (canRedo) at++ }
}
