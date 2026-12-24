package com.ramez.inksync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Copying and reordering pages. The copy has to be a real second page: its own ink ids, the same
 * content, and the notebook's own order has to survive a move.
 */
class PageOpsTest {

    private fun notebook(): Notebook {
        val nb = Notebook(id = 1L, title = "Physics")
        val a = Page(1L, PaperTemplate.Grid)
        val s = Stroke(10L, Tool.Pen, PenType.Ballpoint, 0xFF1B1B1B.toInt(), 1f, 4f)
        s.points.add(InkPoint(100f, 100f, 0L, 4f))
        a.strokes.add(s)
        a.texts.add(TextItem(20L, 300f, 400f, "hello", 12f, 0xFF1B1B1B.toInt(), LayerId.Annotation, false))
        a.tapes.add(TapeItem(30L, 10f, 20f, 100f, 40f, revealed = true))
        nb.pages.add(a)
        nb.pages.add(Page(2L, PaperTemplate.Lined))
        nb.pages.add(Page(3L, PaperTemplate.Blank))
        return nb
    }

    @Test
    fun aCopyKeepsTheContentAndTakesNewIds() {
        val nb = notebook()
        var next = 500L
        val at = duplicatePage(nb, 0) { next++ }
        assertEquals("the copy sits right after the page it copies", 1, at)
        assertEquals(4, nb.pages.size)
        val src = nb.pages[0]
        val copy = nb.pages[1]
        assertEquals("paper follows the page", src.template, copy.template)
        assertEquals(1, copy.strokes.size)
        assertEquals(1, copy.texts.size)
        assertEquals(1, copy.tapes.size)
        assertEquals("hello", copy.texts[0].text)
        assertTrue("the copy's tape keeps its state", copy.tapes[0].revealed)
        assertNotEquals("the copy's ink must not share an id with the original", src.strokes[0].id, copy.strokes[0].id)
        assertNotEquals(src.texts[0].id, copy.texts[0].id)
        assertNotEquals(src.tapes[0].id, copy.tapes[0].id)
        assertEquals(100f, copy.strokes[0].points[0].x, 0.01f)
        assertEquals("the original keeps its ink", 1, src.strokes.size)
    }

    @Test
    fun copyingTheLastPageIsAllowed() {
        val nb = notebook()
        var next = 900L
        val at = duplicatePage(nb, 2) { next++ }
        assertEquals(3, at)
        assertEquals(4, nb.pages.size)
    }

    @Test
    fun anIndexOffTheEndChangesNothing() {
        val nb = notebook()
        val at = duplicatePage(nb, 7) { 1L }
        assertEquals(7, at)
        assertEquals("nothing was added", 3, nb.pages.size)
    }

    @Test
    fun movingAPageChangesTheOrder() {
        val nb = notebook()
        val ids = nb.pages.map { it.id }
        val at = movePage(nb, 0, 2)
        assertEquals(2, at)
        assertEquals(listOf(ids[1], ids[2], ids[0]), nb.pages.map { it.id })
    }

    @Test
    fun movingPastTheEndsStopsAtTheEdges() {
        val nb = notebook()
        val ids = nb.pages.map { it.id }
        assertEquals(2, movePage(nb, 0, 99))
        assertEquals(listOf(ids[1], ids[2], ids[0]), nb.pages.map { it.id })
        assertEquals(0, movePage(nb, 2, -5))
        assertEquals(listOf(ids[0], ids[1], ids[2]), nb.pages.map { it.id })
    }

    @Test
    fun deletingAPageLeavesTheNextOneShowing() {
        val nb = notebook()
        val ids = nb.pages.map { it.id }
        val at = deletePageAt(nb, 0)
        assertEquals("the page after the deleted one takes its place", 0, at)
        assertEquals(listOf(ids[1], ids[2]), nb.pages.map { it.id })
    }

    @Test
    fun deletingTheLastPageFallsBackToTheOneBeforeIt() {
        val nb = notebook()
        val at = deletePageAt(nb, 2)
        assertEquals(1, at)
        assertEquals(2, nb.pages.size)
    }

    @Test
    fun theOnlyPageCannotBeDeleted() {
        val nb = Notebook(id = 9L, title = "One")
        nb.pages.add(Page(1L, PaperTemplate.Blank))
        val at = deletePageAt(nb, 0)
        assertEquals(0, at)
        assertEquals("a notebook keeps at least one page", 1, nb.pages.size)
    }
}
