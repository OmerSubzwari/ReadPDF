package com.personal.readpdf.pages

import com.personal.readpdf.library.Bookmark
import com.personal.readpdf.library.Highlight
import com.personal.readpdf.library.Position
import com.personal.readpdf.library.SavedPdf
import com.personal.readpdf.library.rearranged
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrangementTest {
    private val five = allPages(source = 0, count = 5)
    private fun List<PlacedPage>.numbers() = map { it.page }
    private fun ids(vararg pages: Int) = pages.map { PlacedPage(0, it).id }.toSet()

    @Test fun pagesOfDifferentPdfsHaveDifferentIds() {
        assertEquals(10, (five + allPages(1, 5)).map { it.id }.toSet().size)
    }

    @Test fun turnsOnlyThePickedPages() {
        val turned = five.turned(ids(1, 3))
        assertEquals(listOf(0, 90, 0, 90, 0), turned.map { it.turn })
        assertEquals("four turns are none", five, turned.turned(ids(1, 3)).turned(ids(1, 3)).turned(ids(1, 3)))
    }

    @Test fun movesForwardsAndBackwards() {
        assertEquals("forwards it ends up behind the page it was dragged over", listOf(1, 2, 0, 3, 4), five.moved(ids(0), over = PlacedPage(0, 2).id).numbers())
        assertEquals("backwards in front of it", listOf(0, 4, 1, 2, 3), five.moved(ids(4), over = PlacedPage(0, 1).id).numbers())
        assertEquals("to the end", listOf(1, 2, 3, 4, 0), five.moved(ids(0), over = PlacedPage(0, 4).id).numbers())
    }

    @Test fun severalPagesMoveTogetherAndKeepTheirOrder() {
        assertEquals(listOf(0, 2, 3, 1, 4), five.moved(ids(1, 4), over = PlacedPage(0, 3).id).numbers())
        assertEquals(listOf(1, 4, 0, 2, 3), five.moved(ids(1, 4), over = PlacedPage(0, 0).id).numbers())
    }

    @Test fun movingOntoItselfOrNothingChangesNothing() {
        assertEquals(five, five.moved(ids(1, 2), over = PlacedPage(0, 2).id))
        assertEquals(five, five.moved(ids(1), over = 999))
        assertEquals(five, five.moved(emptySet(), over = PlacedPage(0, 2).id))
    }

    @Test fun addsAfterTheLastPickedPageOrAtTheEnd() {
        val new = allPages(1, 2)
        assertEquals(listOf(0, 1, 0, 1, 2, 3, 4), five.withAdded(new, after = ids(0, 1)).numbers())
        assertEquals(five + new, five.withAdded(new, after = emptySet()))
    }

    @Test fun historyGoesBackAndForth() {
        val history = History(five)
        assertFalse(history.canUndo)
        history.add(five.drop(1))
        history.add(five.drop(2))
        history.undo()
        assertEquals(five.drop(1), history.now)
        assertTrue(history.canRedo)
        history.redo()
        assertEquals(five.drop(2), history.now)
        history.undo()
        history.undo()
        assertEquals(five, history.now)
        history.add(five.drop(3))
        assertFalse("a new change replaces the ones that were taken back", history.canRedo)
        history.add(five.drop(3))
        history.undo()
        assertEquals("the same again is no step", five, history.now)
    }

    @Test fun knowsWhereEachPageWent() {
        val pages = listOf(PlacedPage(0, 2), PlacedPage(1, 0), PlacedPage(0, 0, 90))
        assertEquals(mapOf(2 to 0, 0 to 2), pages.placesOf(source = 0))
    }

    @Test fun bookmarksHighlightsAndPositionFollowTheirPages() {
        val pdf = SavedPdf(
            "a", "content://a", "a.pdf", 1, 5, Position(2, 0.5f, 2f, 0.1f),
            bookmarks = listOf(Bookmark(0, "First"), Bookmark(1, "Gone"), Bookmark(2, "Third")),
            highlights = listOf(Highlight(1, "gone", 1), Highlight(2, "kept", 1)),
        )
        val now = pdf.rearranged(mapOf(2 to 0, 0 to 1, 3 to 2), count = 3)
        assertEquals(listOf(Bookmark(0, "Third"), Bookmark(1, "First")), now.bookmarks)
        assertEquals(listOf(Highlight(0, "kept", 1)), now.highlights)
        assertEquals(Position(0, 0.5f, 2f, 0.1f), now.position)
        assertEquals(3, now.pageCount)
    }

    @Test fun ifTheCurrentPageIsGoneReadingGoesOnAtTheNextOne() {
        val pdf = SavedPdf("a", "content://a", "a.pdf", 1, 5, Position(1, 0.5f, 2f))
        assertEquals(Position(2, 0f, 2f), pdf.rearranged(mapOf(0 to 1, 3 to 2, 4 to 0), count = 3).position)
        assertEquals("or the one before", Position(1, 0f, 2f), pdf.rearranged(mapOf(0 to 1), count = 2).position)
        assertEquals("or at the start", Position(0, 0f, 2f), pdf.rearranged(emptyMap(), count = 2).position)
    }
}
