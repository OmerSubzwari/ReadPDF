package com.personal.readpdf.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class SnippetTest {
    private fun cut(text: String, match: String, reach: Int = 12): Snippet {
        val start = text.indexOf(match)
        return snippet(text, start, start + match.length, reach)
    }

    @Test fun cutsAtWords() = assertEquals(
        Snippet("…quick brown ", "fox", " jumps over…"),
        cut("The very quick brown fox jumps over the lazy dog", "fox"),
    )

    @Test fun nothingIsCutFromShortText() = assertEquals(Snippet("The ", "fox", " jumps"), cut("The fox jumps", "fox"))

    @Test fun lineBreaksBecomeSpaces() = assertEquals(
        Snippet("one ", "two three", " four"),
        cut("one\ntwo\n three\n\nfour", "two\n three"),
    )

    @Test fun matchAtStartAndEndOfPage() {
        assertEquals(Snippet("", "fox", " jumps"), cut("\nfox jumps", "fox"))
        assertEquals(Snippet("a lazy ", "fox", ""), cut("a lazy fox\n", "fox"))
    }

    @Test fun partOfAWordKeepsTheRestOfIt() = assertEquals(Snippet("a re", "mark", "able day"), cut("a remarkable day", "mark"))

    @Test fun wordsLongerThanTheReachAreCut() = assertEquals(Snippet("…aaaaaaaaaaaa", "X", ""), cut("a".repeat(50) + "X", "X"))
}
