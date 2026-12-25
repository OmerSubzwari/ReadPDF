package com.personal.readpdf.engine

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageTextTest {
    /** Lines of letters that are 10 wide and 20 high, 30 apart, from the left edge at 100. */
    private fun page(vararg lines: String, rightToLeft: Boolean = false) = PageText(lines.flatMapIndexed { row, line ->
        line.mapIndexed { column, char ->
            val x = if (rightToLeft) 490f - column * 10 else 100f + column * 10
            Letter(char.code, box(x, row * 30f, x + 10, row * 30f + 20), row)
        }
    })

    private fun box(left: Float, top: Float, right: Float, bottom: Float) = floatArrayOf(left, top, right, top, left, bottom, right, bottom)

    private fun PageText.words(x: Float, y: Float) = select(x, y, x, y, wholeWords = true)!!

    @Test fun aWordEndsAtSpacesAndPunctuation() {
        val page = page("One, two-three don't")
        assertEquals("One", page.words(115f, 10f).text)
        assertEquals("two", page.words(155f, 10f).text)
        assertEquals("don't", page.words(275f, 10f).text)
        assertEquals("a comma is itself", ",", page.words(135f, 10f).text)
    }

    @Test fun onASpaceTheNearestWordCounts() {
        assertEquals("One", page("One  two").words(132f, 10f).text)
        assertEquals("two", page("One  two").words(148f, 10f).text)
        assertNull("only spaces", page("   ").select(105f, 10f, 105f, 10f, wholeWords = true))
    }

    @Test fun selectsAcrossLinesInAnyDirection() {
        val page = page("first line", "second line")
        val down = page.select(165f, 10f, 155f, 40f, wholeWords = false)!!
        assertEquals("line\nsecond", down.text)
        assertArrayEquals(box(160f, 0f, 200f, 20f) + box(100f, 30f, 160f, 50f), down.quads, 0.01f)
        val up = page.select(155f, 40f, 165f, 10f, wholeWords = false)!!
        assertEquals(down.text, up.text)
        assertArrayEquals("each end keeps its place", down.a, up.b, 0.01f)
        assertArrayEquals(down.b, up.a, 0.01f)
    }

    @Test fun gripsAreAtTheOuterCorners() {
        val part = page("some words").words(105f, 10f)
        assertArrayEquals("left end, then the first letter's middle", floatArrayOf(100f, 20f, 105f, 10f), part.a, 0.01f)
        assertArrayEquals("right end, then the last letter's middle", floatArrayOf(140f, 20f, 135f, 10f), part.b, 0.01f)
    }

    @Test fun rightToLeftStartsAtTheRight() {
        val part = page("\u0645\u0631\u062d\u0628\u0627 \u0628\u0627\u0644", rightToLeft = true).words(470f, 10f)
        assertEquals("\u0645\u0631\u062d\u0628\u0627", part.text)
        assertArrayEquals(box(450f, 0f, 500f, 20f), part.quads, 0.01f)
        assertEquals(500f, part.a[0], 0.01f)
        assertEquals(450f, part.b[0], 0.01f)
    }

    private fun letters(vararg all: Triple<String, Float, Float>) = all.map { (letter, left, right) -> Letter(letter.codePointAt(0), box(left, 0f, right, 20f), 0) }

    /** As MuPDF gives "lam alef" and "f h r s t": turned around as a whole, also in shapes that stand for several letters. */
    @Test fun shapesOfSeveralLettersAreInReadingOrder() {
        val page = PageText(inReadingOrder(letters(
            Triple("ر", 200f, 200f), Triple("ہ", 200f, 200f), Triple("ف", 170f, 200f), Triple("ت", 170f, 170f), Triple("س", 140f, 170f), Triple(" ", 135f, 140f),
            Triple("ا", 135f, 135f), Triple("ل", 125f, 135f), Triple("ز", 115f, 125f),
        )))
        assertEquals("فہرست", page.words(185f, 10f).text)
        assertEquals("لاز", page.words(130f, 10f).text)
        assertArrayEquals("each letter has its share of the shape", box(180f, 0f, 190f, 20f), page.select(185f, 10f, 185f, 10f, wholeWords = false)!!.quads, 0.01f)
        assertEquals("ہ", page.select(185f, 10f, 185f, 10f, wholeWords = false)!!.text)
    }

    @Test fun otherLettersStayWhereTheyAre() {
        fun order(letters: List<Letter>) = inReadingOrder(letters).joinToString("") { String(Character.toChars(it.code)) }
        assertEquals("a mark belongs to the letter before it", "بَت", order(letters(Triple("ب", 20f, 30f), Triple("َ", 20f, 20f), Triple("ت", 10f, 20f))))
        assertEquals("already in reading order", "لاز", order(letters(Triple("ل", 20f, 30f), Triple("ا", 30f, 30f), Triple("ز", 10f, 20f))))
        assertEquals("from left to right", "fix", order(letters(Triple("f", 10f, 20f), Triple("i", 20f, 20f), Triple("x", 20f, 30f))))
        assertEquals("alef with its madda", "آپ", java.text.Normalizer.normalize(order(letters(Triple(" ", 30f, 35f), Triple("ٓ", 30f, 30f), Triple("ا", 20f, 30f), Triple("پ", 10f, 20f))), java.text.Normalizer.Form.NFC).trim())
    }

    @Test fun findsRightToLeftText() {
        val page = page("سوالات اور سوالات", "الكتاب", rightToLeft = true)
        val found = page.find("سوالات")
        assertEquals(2, found.size)
        assertArrayEquals(box(440f, 0f, 500f, 20f), found[0], 0.01f)
        assertArrayEquals(box(330f, 0f, 390f, 20f), found[1], 0.01f)
        assertEquals("marks don't count", 2, page.find("سوالاتَ").size)
        assertEquals("over the end of a line", 16, page.find("سوالات الكتاب").single().size)
        assertEquals(0, page.find("کتابیں").size)
        assertEquals(0, page.find(" ").size)
    }

    /** The end of a short line is meant, not the longer line below that happens to be nearer. */
    @Test fun besideAShortLineItsLastLetterCounts() {
        val part = page("a longer line", "short", "a longer line").select(105f, 40f, 220f, 42f, wholeWords = false)!!
        assertEquals("short", part.text)
    }

    @Test fun turnedTextIsMarkedAsItStands() {
        val down = PageText("text".mapIndexed { at, char -> Letter(char.code, floatArrayOf(50f, at * 10f, 50f, at * 10f + 10, 30f, at * 10f, 30f, at * 10f + 10), 0) })
        val part = down.words(40f, 15f)
        assertEquals("text", part.text)
        assertArrayEquals(floatArrayOf(50f, 0f, 50f, 40f, 30f, 0f, 30f, 40f), part.quads, 0.01f)
    }

    @Test fun emptyPageHasNothing() = assertNull(PageText(emptyList()).select(1f, 1f, 1f, 1f, wholeWords = true))

    private val all = Area(0f, 0f, 1000f, 1000f)

    @Test fun findsTheLinesOfASentence() {
        val page = page("One two. The next", "sentence is he-", "re. The end.")
        assertArrayEquals(box(100f, 0f, 180f, 20f), page.locate("One two.", all, 0f), 0.01f)
        assertArrayEquals("over three lines, without the hyphen", box(190f, 0f, 270f, 20f) + box(100f, 30f, 250f, 50f) + box(100f, 60f, 130f, 80f), page.locate("The next sentence is here.", all, 0.2f), 0.01f)
        assertEquals("not there", 0, page.locate("Something else entirely", all, 0f).size)
        assertEquals("without letters", 0, page.locate("...", all, 0f).size)
    }

    @Test fun findsTheRightOneOfTwoThatAreTheSame() {
        val page = page("Yes. No. Yes. No. Yes.")
        assertEquals(100f, page.locate("Yes.", all, 0f)[0], 0.01f)
        assertEquals(190f, page.locate("Yes.", all, 0.41f)[0], 0.01f)
        assertEquals(280f, page.locate("Yes.", all, 0.82f)[0], 0.01f)
    }

    @Test fun onlyLooksInTheArea() {
        val page = page("The same words", "", "The same words")
        assertArrayEquals(box(100f, 60f, 240f, 80f), page.locate("The same words", Area(90f, 55f, 300f, 85f), 0f), 0.01f)
    }

    @Test fun findsASentenceWithSomethingElseInIt() {
        val page = page("It was known 12 for a long time already by many")
        assertArrayEquals("the footnote isn't in the text", box(100f, 0f, 570f, 20f), page.locate("It was known for a long time already by many", all, 0f), 0.01f)
        assertEquals("as one letter on the page", 100f, page("\uFB01nd it").locate("find it", all, 0f)[0], 0.01f)
    }
}
