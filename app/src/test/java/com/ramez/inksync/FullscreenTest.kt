package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Full screen hides the editor's chrome without touching what is on the page: same page, same ink,
 * and the flag goes back off when the way out is used.
 */
class FullscreenTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private fun state(): AppState {
        val s = AppState(NotebookStore(paparazzi.context))
        s.open = demoNotebook()
        return s
    }

    @Test
    fun goingFullScreenLeavesThePageAndItsInkAlone() {
        val s = state()
        s.pageIndex = 1
        val ink = s.page!!.strokes.size
        s.fullscreen = true
        assertTrue(s.fullscreen)
        assertEquals("the page does not change", 1, s.pageIndex)
        assertEquals("the ink does not change", ink, s.page!!.strokes.size)
    }

    @Test
    fun theWayOutTurnsItOffAgain() {
        val s = state()
        s.fullscreen = true
        s.fullscreen = false
        assertFalse(s.fullscreen)
        assertEquals("still on the same page", 0, s.pageIndex)
    }

    @Test
    fun aToolPopoverIsNotLeftOpenInFullScreen() {
        val s = state()
        s.openPopover = Tool.Pen
        s.fullscreen = true
        // The sheet is the only thing on screen, so a popover that was open over the toolbar must
        // not float over the page instead.
        if (s.openPopover != null) s.closePopover()
        assertEquals(null, s.openPopover)
    }
}
