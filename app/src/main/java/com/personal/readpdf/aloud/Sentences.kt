package com.personal.readpdf.aloud

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.RAISED
import com.personal.readpdf.export.Paragraph
import com.personal.readpdf.text.TextItem
import kotlin.math.abs

private const val LONGEST = 400
private const val ENDS = ".!?…؟۔।॥"
private const val ENDS_WITHOUT_SPACE = "。！？｡"
private const val CLOSING = "\"'”’»›)]}」』）】"
private const val OPENING = "\"'“‘«‹([{"
private const val PAUSES = ",;:،؛、，；："

/** They have a point, but the sentence goes on. */
private val SHORT_WORDS = setOf(
    "dr", "mr", "mrs", "ms", "prof", "st", "sr", "jr", "vs", "cf", "al", "fig", "figs", "eq", "eqs", "sec", "ch", "vol", "ed", "eds", "approx", "resp", "dept", "e.g", "i.e",
    "abb", "bzw", "ca", "nr", "tab", "dhr", "mevr", "bijv", "blz", "z.b", "d.h", "sra", "mme",
)
/** They are also words of their own, so a number has to follow. */
private val SHORT_BEFORE_NUMBERS = setOf("no", "nos", "p", "pp", "art", "app", "s")

/** A part of a sentence that is in one place: [words] as they are on [page], in [area], and there after about this [share] of its text. In [Sentence.spoken] it begins at [start]. */
data class Piece(val page: Int, val area: Area, val words: String, val start: Int, val share: Float)

/** What is read in one go. */
data class Sentence(val spoken: String, val pieces: List<Piece>) {
    val page get() = pieces[0].page
}

/** Everything in [items] that can be read aloud. Tables would only be a row of numbers, so they are left out. */
fun sentences(items: List<TextItem>): List<Sentence> = items.flatMap { item ->
    val paragraph = item.block as? Paragraph ?: return@flatMap emptyList()
    val silent = paragraph.footnoteMarks()
    sentencesIn(paragraph.text).mapNotNull { paragraph.sentence(it, silent) }
}

private fun Paragraph.sentence(range: IntRange, silent: Set<Int>): Sentence? {
    val text = text
    val spoken = StringBuilder()
    val pieces = places.mapIndexedNotNull { number, place ->
        val end = places.getOrNull(number + 1)?.at ?: text.length
        val (from, to) = maxOf(range.first, place.at) to minOf(range.last + 1, end)
        val words = if (from < to) text.substring(from, to) else ""
        if (words.isBlank()) return@mapIndexedNotNull null
        val start = spoken.length
        for (at in from until to) when {
            at in silent -> Unit
            !text[at].isWhitespace() -> spoken.append(text[at])
            spoken.isNotEmpty() && spoken.last() != ' ' -> spoken.append(' ')
        }
        Piece(place.page, place.area, words.trim(), start, (from - place.at).toFloat() / (end - place.at))
    }
    val said = spoken.toString().trimEnd()
    return if (pieces.isEmpty() || said.none { it.isLetterOrDigit() }) null else Sentence(said, pieces)
}

/** Raised numbers after a word, but not those that belong to it as in m². */
private fun Paragraph.footnoteMarks(): Set<Int> = buildSet {
    var at = 0
    var before = ""
    for (span in spans) {
        val isNumber = span.look.has(RAISED) && span.text.any { it.isDigit() } && span.text.none { it.isLetter() }
        if (isNumber && (before.length >= 3 && before.takeLast(3).all { it.isLetter() } || before.lastOrNull()?.let { it in ENDS || it in PAUSES || it in CLOSING } == true)) addAll(at until at + span.text.length)
        at += span.text.length
        before = (before + span.text).takeLast(3)
    }
}

/** Where the sentences of a paragraph are, without the spaces around them. */
fun sentencesIn(text: String): List<IntRange> {
    val found = mutableListOf<IntRange>()
    var from = 0
    var at = 0
    fun end(to: Int) {
        var first = from
        var last = to - 1
        while (first <= last && text[first].isWhitespace()) first++
        while (last >= first && text[last].isWhitespace()) last--
        if (first <= last) found += text.cut(first..last)
        from = to
    }
    while (at < text.length) {
        if (text[at] !in ENDS && text[at] !in ENDS_WITHOUT_SPACE) {
            at++
            continue
        }
        val point = at
        while (at < text.length && (text[at] in ENDS || text[at] in ENDS_WITHOUT_SPACE)) at++
        val isOnePoint = at == point + 1 && text[point] == '.'
        while (at < text.length && text[at] in CLOSING) at++
        if (text[point] in ENDS_WITHOUT_SPACE) end(at)
        else if (at < text.length && text[at].isWhitespace()) {
            val next = text.substring(at).trimStart().trimStart { it in OPENING }.firstOrNull()
            val goesOn = next?.isLowerCase() == true && text[point] in ".…" || isOnePoint && text.substring(from, point).isShort(next)
            if (!goesOn) end(at)
        }
    }
    end(text.length)
    return found
}

/** Whether the point after this belongs to a short form or to the number of a list. */
private fun String.isShort(next: Char?): Boolean {
    val word = takeLastWhile { !it.isWhitespace() && it !in OPENING }
    if (word.length == 1 && word[0].isUpperCase()) return true // as in J. Smith
    val small = word.lowercase()
    return small in SHORT_WORDS || small in SHORT_BEFORE_NUMBERS && next?.isDigit() == true || !contains(Regex("\\p{L}{2}|[\\u2E80-\\u9FFF]"))
}

/** Android's voices refuse very long texts, and pausing in one would mean hearing all of it again. */
private fun String.cut(range: IntRange): List<IntRange> {
    val parts = mutableListOf<IntRange>()
    var from = range.first
    while (range.last - from >= LONGEST) {
        val room = substring(from, from + LONGEST)
        val pause = room.indices.lastOrNull { it > LONGEST / 4 && room[it] in PAUSES && this[from + it + 1].isWhitespace() }
        val space = room.indexOfLast { it.isWhitespace() }
        val length = when {
            pause != null -> pause + 1
            space > 0 -> space
            room.last().isHighSurrogate() -> LONGEST - 1
            else -> LONGEST
        }
        parts += from until from + room.take(length).trimEnd().length
        from += length
        while (this[from].isWhitespace()) from++
    }
    return parts + listOf(from..range.last)
}

/** Where [piece] is in the words of this row, or null if it isn't there. Text mode may have joined other parts than [Passages] did. */
fun TextItem.rangeOf(piece: Piece): IntRange? {
    val text = (block as? Paragraph)?.text ?: return null
    val places = block.places
    val number = places.indexOfFirst { it.page == piece.page && it.area.contains(piece.area.centreX, piece.area.centreY) }
    if (number < 0) return null
    val from = places[number].at
    val expected = from + piece.share * ((places.getOrNull(number + 1)?.at ?: text.length) - from)
    return generateSequence(text.indexOf(piece.words)) { text.indexOf(piece.words, it + 1) }.takeWhile { it >= 0 }.minByOrNull { abs(it - expected) }?.let { it until it + piece.words.length }
}
