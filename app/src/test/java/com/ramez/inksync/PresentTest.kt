package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Presenting: the page flips and stops at both ends instead of wrapping, and the laser starts on so
 * the first touch points rather than writes.
 */
class PresentTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private fun state(): AppState {
        val s = AppState(NotebookStore(paparazzi.context))
        s.open = demoNotebook()
        return s
    }

    @Test
    fun presentingStartsOnThePageYouWereReading() {
        val s = state()
        s.pageIndex = 1
        s.startPresenting()
        assertTrue(s.presenting)
        assertEquals("presenting does not jump to another page", 1, s.pageIndex)
        assertTrue("the laser is on first, so a touch points instead of writing", s.laserOn)
    }

    @Test
    fun nextStopsAtTheLastPage() {
        val s = state()
        s.startPresenting()
        val last = s.open!!.pages.size - 1
        repeat(last) { assertTrue(s.presentNext()) }
        assertEquals(last, s.pageIndex)
        assertFalse("there is nothing after the last page", s.presentNext())
        assertEquals(last, s.pageIndex)
    }

    @Test
    fun prevStopsAtTheFirstPage() {
        val s = state()
        s.pageIndex = 1
        s.startPresenting()
        assertTrue(s.presentPrev())
        assertEquals(0, s.pageIndex)
        assertFalse("there is nothing before the first page", s.presentPrev())
        assertEquals(0, s.pageIndex)
    }

    @Test
    fun leavingPresentationKeepsThePageAndTheInk() {
        val s = state()
        val ink = s.open!!.pages[0].strokes.size
        s.startPresenting()
        s.presentNext()
        s.stopPresenting()
        assertFalse(s.presenting)
        assertEquals("the page you stopped on is the one you go back to", 1, s.pageIndex)
        assertEquals("pointing never changes the page", ink, s.open!!.pages[0].strokes.size)
    }
}
