package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Undo has to cover the page list, not only the ink on a page.
 *
 * A duplicate or a delete by mistake is exactly the kind of thing a notes app has to take back, so
 * these checks go through the same AppState calls the buttons use and then read the notebook back.
 */
class PageUndoTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private fun state(): AppState {
        val s = AppState(NotebookStore(paparazzi.context))
        s.open = demoNotebook()
        return s
    }

    @Test
    fun undoingADuplicateTakesTheCopyAwayAgain() {
        val s = state()
        val pages = s.open!!.pages.size
        s.duplicateCurrentPage()
        assertEquals("the copy was added", pages + 1, s.open!!.pages.size)
        assertEquals("and the copy is the page being shown", 1, s.pageIndex)
        s.undo()
        assertEquals("undo removes the copy", pages, s.open!!.pages.size)
        assertEquals("and returns to the page that was showing", 0, s.pageIndex)
    }

    @Test
    fun undoingAMovePutsTheOrderBack() {
        val s = state()
        val ids = s.open!!.pages.map { it.id }
        s.pageIndex = 0
        s.moveCurrentPage(1)
        assertEquals(listOf(ids[1], ids[0], ids[2]), s.open!!.pages.map { it.id })
        s.undo()
        assertEquals("undo restores the original order", ids, s.open!!.pages.map { it.id })
        assertEquals("and the page it moved", 0, s.pageIndex)
    }

    @Test
    fun undoingADeleteBringsThePageBackWithItsInk() {
        val s = state()
        val pages = s.open!!.pages.size
        val ink = s.open!!.pages[0].strokes.size
        assertTrue("the demo page has ink to lose", ink > 0)
        s.pageIndex = 0
        s.deletePage()
        assertEquals(pages - 1, s.open!!.pages.size)
        s.undo()
        assertEquals("the page is back", pages, s.open!!.pages.size)
        assertEquals("with its ink", ink, s.open!!.pages[0].strokes.size)
        assertEquals("and it is the page being shown again", 0, s.pageIndex)
    }

    @Test
    fun redoPutsTheDeletedPageAwayAgain() {
        val s = state()
        val pages = s.open!!.pages.size
        s.pageIndex = 0
        s.deletePage()
        s.undo()
        assertEquals(pages, s.open!!.pages.size)
        s.redo()
        assertEquals("redo deletes it again", pages - 1, s.open!!.pages.size)
    }

    @Test
    fun theLastPageCannotBeDeletedAndSaysSo() {
        val s = state()
        while (s.open!!.pages.size > 1) {
            s.pageIndex = 0
            s.deletePage()
        }
        s.deletePage()
        assertEquals("one page always stays", 1, s.open!!.pages.size)
        assertNotNull(s.notice)
        assertTrue("the notice explains why", s.notice!!.contains("at least one page"))
    }

    @Test
    fun inkUndoStillWorksAfterAPageChange() {
        val s = state()
        val page = s.open!!.pages[0]
        val ink = page.strokes.size
        s.duplicateCurrentPage()
        // On the copy, add a stroke the way the pen does, then undo it.
        val copy = s.page!!
        s.snapshot()
        val st = Stroke(System.currentTimeMillis(), Tool.Pen, PenType.Ballpoint, 0xFF1B1B1B.toInt(), 1f, 4f)
        st.points.add(InkPoint(10f, 10f, 0L, 4f))
        st.points.add(InkPoint(40f, 40f, 5L, 4f))
        copy.strokes.add(st)
        s.commit()
        assertEquals(ink + 1, s.page!!.strokes.size)
        s.undo()
        assertEquals("the stroke is taken back", ink, s.page!!.strokes.size)
    }
}
