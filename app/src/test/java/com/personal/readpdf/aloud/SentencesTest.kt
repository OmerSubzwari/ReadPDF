package com.personal.readpdf.aloud

import com.personal.readpdf.engine.Area
import com.personal.readpdf.engine.Look
import com.personal.readpdf.engine.RAISED
import com.personal.readpdf.engine.Span
import com.personal.readpdf.export.Cell
import com.personal.readpdf.export.Paragraph
import com.personal.readpdf.export.Place
import com.personal.readpdf.export.TableBlock
import com.personal.readpdf.text.TextItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SentencesTest {
    private val look = Look("Arial", 10f, 0, 0)
    private val area = Area(50f, 100f, 350f, 200f)

    private fun split(text: String) = sentencesIn(text).map { text.substring(it) }

    private fun item(vararg spans: Span, places: List<Place> = listOf(Place(0, 0, area)), key: Long = 0) =
        TextItem(key, places[0].page, Paragraph(spans.toList(), 12f, places = places))
    private fun item(text: String, places: List<Place> = listOf(Place(0, 0, area))) = item(Span(text, look), places = places)

    @Test fun aSentenceEndsAtItsPoint() {
        assertEquals(listOf("One is here.", "Is two here?", "Yes!", "The end"), split("One is here. Is two here? Yes! The end"))
        assertEquals(listOf("He said \"stop.\"", "Then he left (alone).", "\u201cReally?\u201d"), split("He said \"stop.\" Then he left (alone). \u201cReally?\u201d"))
        assertEquals(listOf("Wait\u2026", "What?!", "Oh..."), split("Wait\u2026 What?! Oh..."))
        assertEquals(emptyList<String>(), split("  "))
    }

    @Test fun aPointInsideASentenceDoesntEndIt() {
        for (whole in listOf(
            "It costs 3.50 euros at example.com today.",
            "See Fig. 3 and Eq. 4 for this.",
            "Dr. Smith and J. K. Rowling met Prof. Jones, e.g. at work.",
            "Many ways, i.e. more than one, etc. are known.",
            "It is 5 p.m. in most places.",
            "Smith et al. (2020) found it on pp. 4 to 6.",
            "1. The first thing",
            "a) The second thing",
            "2.1. A heading",
        )) assertEquals(listOf(whole), split(whole))
    }

    @Test fun otherWritingHasOtherPoints() {
        assertEquals(listOf("\u4eca\u5929\u5f88\u597d\u3002", "\u660e\u5929\u5462\uff1f"), split("\u4eca\u5929\u5f88\u597d\u3002\u660e\u5929\u5462\uff1f"))
        assertEquals(listOf("\u0643\u064a\u0641 \u062d\u0627\u0644\u0643\u061f", "\u0628\u062e\u064a\u0631."), split("\u0643\u064a\u0641 \u062d\u0627\u0644\u0643\u061f \u0628\u062e\u064a\u0631."))
        assertEquals(listOf("\u092f\u0939 \u0918\u0930 \u0939\u0948\u0964", "\u0935\u0939 \u092d\u0940\u0964"), split("\u092f\u0939 \u0918\u0930 \u0939\u0948\u0964 \u0935\u0939 \u092d\u0940\u0964"))
    }

    @Test fun veryLongSentencesAreCutAtACommaOrSpace() {
        val commas = List(30) { "about twenty letters" }.joinToString(", ")
        val parts = split(commas)
        assertTrue(parts.all { it.length <= 400 })
        assertTrue(parts.dropLast(1).all { it.endsWith(",") })
        assertEquals(commas, parts.joinToString(" "))
        assertTrue(split("word ".repeat(300)).all { it.length <= 400 && it.endsWith("word") })
        assertEquals("nothing gets lost without a space", 1000, split("x".repeat(1000)).sumOf { it.length })
    }

    @Test fun everySentenceKnowsItsPlace() {
        val (first, second) = sentences(listOf(item("One is here.\tTwo is\nthere.")))
        assertEquals("One is here.", first.spoken)
        assertEquals("spaces of any kind are read as one", "Two is there.", second.spoken)
        val piece = second.pieces.single()
        assertEquals(area, piece.area)
        assertEquals("Two is\nthere.", piece.words)
        assertEquals(13 / 26f, piece.share, 0.01f)
    }

    @Test fun aSentenceCanGoOnOnTheNextPage() {
        val text = "It begins here and goes on there. Then comes another."
        val next = Area(50f, 60f, 350f, 90f)
        val (first, second) = sentences(listOf(item(text, listOf(Place(0, 4, area), Place(19, 5, next)))))
        assertEquals("It begins here and goes on there.", first.spoken)
        assertEquals(listOf(4 to "It begins here and", 5 to "goes on there."), first.pieces.map { it.page to it.words })
        assertEquals("where the voice is when it gets to the next page", listOf(0, 19), first.pieces.map { it.start })
        assertEquals(4, first.page)
        assertEquals(listOf(5), second.pieces.map { it.page })
    }

    @Test fun footnoteNumbersArentRead() {
        val raised = look.copy(style = RAISED)
        fun read(before: String, small: String, after: String) = sentences(listOf(item(Span(before, look), Span(small, raised), Span(after, look)))).joinToString("|") { it.spoken }
        assertEquals("It was known. But not here.", read("It was known.", "12", " But not here.").replace("|", " "))
        assertEquals("Some people say so.", read("Some people", "3,4", " say so."))
        assertEquals("A room of 20 m2 is small.", read("A room of 20 m", "2", " is small."))
        assertEquals("On the 1st day.", read("On the 1", "st", " day."))
    }

    @Test fun tablesPicturesAndLinesOfDotsAreSkipped() {
        val cell = Cell(1, false, null, listOf(Paragraph(listOf(Span("In a table", look)), 12f)))
        val table = TextItem(1, 0, TableBlock(listOf(10f), listOf(10f), listOf(listOf(cell)), true, 0f, places = listOf(Place(0, 0, area))))
        val all = sentences(listOf(item("Table 1: Many numbers"), table, TextItem(2, 1, null), item("* * *"), item("The end.")))
        assertEquals(listOf("Table 1: Many numbers", "The end."), all.map { it.spoken })
    }

    @Test fun aPieceIsFoundInTextMode() {
        val next = Area(50f, 60f, 350f, 90f)
        val row = item("Yes. It begins here and goes on there. Yes.", listOf(Place(0, 4, area), Place(24, 5, next)))
        val all = sentences(listOf(row))
        fun words(sentence: Sentence) = sentence.pieces.mapNotNull { row.rangeOf(it) }.map { row.words.substring(it) to it.first }
        assertEquals(listOf("Yes." to 0), words(all[0]))
        assertEquals(listOf("It begins here and" to 5, "goes on there." to 24), words(all[1]))
        assertEquals("the second one", listOf("Yes." to 39), words(all[2]))
        assertEquals("not joined there", 0, item("goes on there. Yes.", listOf(Place(0, 5, next))).rangeOf(all[1].pieces[1])!!.first)
        assertEquals("on another page", null, item("It begins here and", listOf(Place(0, 6, area))).rangeOf(all[1].pieces[0]))
        assertEquals("somewhere else on the page", null, item("It begins here and", listOf(Place(0, 4, Area(50f, 300f, 350f, 400f)))).rangeOf(all[1].pieces[0]))
    }
}
