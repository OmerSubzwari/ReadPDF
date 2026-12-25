package com.personal.readpdf.reader

import com.personal.readpdf.engine.NOTE_HIGHLIGHT
import com.personal.readpdf.engine.NOTE_STICKY
import org.junit.Assert.assertEquals
import org.junit.Test

class NotesTextTest {
    private val notes = listOf(
        newNote(NOTE_HIGHLIGHT, 0, 0, text = "Ask about this").apply { marked = "Lorem ipsum" },
        newNote(NOTE_STICKY, 4, 0, text = "Remember\n"),
        newNote(NOTE_HIGHLIGHT, 4, 0).apply { marked = "dolor" },
    )

    @Test fun plainText() =
        assertEquals("a.pdf\n\nPage 1\n\n\"Lorem ipsum\"\nAsk about this\n\nPage 5\n\nRemember\n\n\"dolor\"\n", notesAsText("a.pdf", notes, markdown = false) { "Page $it" })

    @Test fun markdown() =
        assertEquals("# a.pdf\n\n## Page 1\n\n> Lorem ipsum\n\nAsk about this\n\n## Page 5\n\nRemember\n\n> dolor\n", notesAsText("a.pdf", notes, markdown = true) { "Page $it" })
}
