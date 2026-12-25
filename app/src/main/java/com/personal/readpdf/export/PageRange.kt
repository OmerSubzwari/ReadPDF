package com.personal.readpdf.export

private val RANGE = Regex("(\\d+)(?:\\s*[-–]\\s*(\\d+))?")

/** The pages in a text like "2-5, 8", counted from 0, or null if it isn't a list of pages of a PDF with [count] pages. */
fun pagesOf(typed: String, count: Int): List<Int>? {
    val pages = typed.split(',').map { it.trim() }.filter { it.isNotEmpty() }.flatMap { part ->
        val (from, to) = RANGE.matchEntire(part)?.destructured ?: return null
        val first = from.toIntOrNull() ?: return null
        val last = if (to.isEmpty()) first else to.toIntOrNull() ?: return null
        if (first < 1 || last > count || last < first) return null
        first - 1 until last
    }
    return pages.distinct().sorted().ifEmpty { null }
}
