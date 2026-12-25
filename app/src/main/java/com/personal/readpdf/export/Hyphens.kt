package com.personal.readpdf.export

import com.personal.readpdf.engine.Span

internal enum class Glue { SPACE, NOTHING, DROP_HYPHEN }

/** Decides how two lines of a text are joined. The other words of the PDF tell whether a hyphen at the end belongs to the word. */
internal class Hyphens(pieces: List<Piece> = emptyList()) {
    private val words = pieces.flatMapTo(HashSet()) { piece ->
        // The last word can itself be cut off
        val all = WORD.findAll(piece.text).map { it.value.lowercase() }.toList()
        val whole = if (piece.text.trimEnd().lastOrNull()?.let { it in HYPHENS } == true) all.dropLast(1) else all
        whole + whole.filter { '-' in it }.flatMap { it.split('-') }
    }

    fun between(line: String, next: String): Glue {
        val end = line.lastOrNull() ?: return Glue.NOTHING
        val start = next.firstOrNull() ?: return Glue.NOTHING
        val before = line.getOrNull(line.length - 2)
        return when {
            end == '\u00AD' -> Glue.DROP_HYPHEN
            end in HYPHENS && before?.isLetter() == true && start.isLowerCase() -> if (belongsToTheWord(line, next)) Glue.NOTHING else Glue.DROP_HYPHEN
            end in "-‐–—/" && before != null && !before.isWhitespace() -> Glue.NOTHING // as in 1914-1918
            end.isWithoutSpaces() && start.isWithoutSpaces() -> Glue.NOTHING
            else -> Glue.SPACE
        }
    }

    private fun belongsToTheWord(line: String, next: String): Boolean {
        val first = WORD.findAll(line.dropLast(1)).lastOrNull()?.value?.lowercase() ?: return false
        val second = WORD.find(next)?.value?.lowercase() ?: return false
        return when {
            "$first-$second" in words -> true
            "$first$second" in words -> false
            '-' in first || '-' in second -> true
            else -> first.length > 3 && second.length > 3 && first in words && second in words
        }
    }

    /** Chinese and Japanese don't put spaces between words. */
    private fun Char.isWithoutSpaces() = this in '\u2E80'..'\u9FFF' || this in '\uFF00'..'\uFFEF'

    private companion object {
        const val HYPHENS = "-‐"
        val WORD = Regex("\\p{L}+(-\\p{L}+)*")
    }
}

/** Two texts as one. */
internal fun Hyphens.join(a: List<Span>, b: List<Span>): List<Span> {
    val start = a.toMutableList()
    when (between(a.joinToString("") { it.text }, b.joinToString("") { it.text })) {
        Glue.SPACE -> start += Span(" ", a.last().look)
        Glue.NOTHING -> Unit
        Glue.DROP_HYPHEN -> start[start.lastIndex] = start.last().let { it.copy(text = it.text.dropLast(1)) }
    }
    return (start.filter { it.text.isNotEmpty() } + b).joined()
}
