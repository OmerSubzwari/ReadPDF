package com.personal.readpdf.engine

/** A search match with some of the text around it, on one line. */
data class Snippet(val before: String, val match: String, val after: String)

private const val CUT = "…"

/** [start] and [end] say where the match is in the page's [text]. Cuts between words, about [reach] letters away. */
fun snippet(text: String, start: Int, end: Int, reach: Int = 40): Snippet {
    val near = reach * 10 // enough even if much of it is empty space
    val before = text.substring((start - near).coerceAtLeast(0), start).onOneLine()
    val after = text.substring(end, (end + near).coerceAtMost(text.length)).onOneLine()
    return Snippet(
        if (before.length <= reach) before.trimStart() else CUT + before.takeLast(reach + 1).let { it.drop(it.dropLast(1).indexOf(' ').coerceAtLeast(0) + 1) },
        text.substring(start, end).onOneLine(),
        if (after.length <= reach) after.trimEnd() else after.take(reach + 1).let { it.take(it.lastIndexOf(' ').takeIf { cut -> cut > 0 } ?: reach) } + CUT,
    )
}

private val space = Regex("\\s+")
private fun String.onOneLine() = replace(space, " ")
