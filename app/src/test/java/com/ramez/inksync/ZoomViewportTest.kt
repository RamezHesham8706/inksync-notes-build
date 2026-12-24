package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Zoom and pan: whatever the fingers do, the sheet stays on the desk, and the page point under the
 * fingers stays under the fingers while pinching.
 */
class ZoomViewportTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private val viewW = 1200f
    private val viewH = 1600f

    @Test
    fun theSheetNeverLeavesTheDesk() {
        for (scale in listOf(0.2f, 0.6f, 1f, 1.5f, 2.5f, 4f)) {
            for (px in listOf(-6000f, -300f, 0f, 300f, 6000f)) {
                for (py in listOf(-6000f, -300f, 0f, 300f, 6000f)) {
                    val p = clampPanToViewport(px, py, scale, viewW, viewH)
                    val left = (viewW - PAGE_W * scale) / 2f + p.x
                    val top = (viewH - PAGE_H * scale) / 2f + p.y
                    val right = left + PAGE_W * scale
                    val bottom = top + PAGE_H * scale
                    assertTrue(
                        "scale $scale pan ($px,$py) left the sheet off screen: $left..$right / $top..$bottom",
                        left <= viewW - DESK_MARGIN && right >= DESK_MARGIN &&
                            top <= viewH - DESK_MARGIN && bottom >= DESK_MARGIN,
                    )
                }
            }
        }
    }

    @Test
    fun pinchingKeepsThePageUnderTheFingers() {
        val before = 0.6f
        val panBefore = Offset(120f, -80f)
        val finger = Offset(700f, 900f)
        val held = pageAtScreen(finger.x, finger.y, panBefore.x, panBefore.y, before, viewW, viewH)
        val after = 1.4f
        val pan = panForFocalPoint(held.x, held.y, finger.x, finger.y, after, viewW, viewH)
        val back = pageAtScreen(finger.x, finger.y, pan.x, pan.y, after, viewW, viewH)
        assertEquals("the same page point is still under the finger (x)", held.x, back.x, 0.01f)
        assertEquals("the same page point is still under the finger (y)", held.y, back.y, 0.01f)
    }

    @Test
    fun pinchingElsewhereInTheWindowAlsoHoldsItsPoint() {
        val finger = Offset(300f, 400f)
        val held = pageAtScreen(finger.x, finger.y, 0f, 0f, 0.8f, viewW, viewH)
        val pan = panForFocalPoint(held.x, held.y, finger.x, finger.y, 2.2f, viewW, viewH)
        val back = pageAtScreen(finger.x, finger.y, pan.x, pan.y, 2.2f, viewW, viewH)
        assertEquals(held.x, back.x, 0.01f)
        assertEquals(held.y, back.y, 0.01f)
    }

    private fun state(): AppState = AppState(NotebookStore(paparazzi.context)).apply {
        viewW = this@ZoomViewportTest.viewW
        viewH = this@ZoomViewportTest.viewH
        fitPageScale = 0.8f
    }

    @Test
    fun fittingThePageBringsItBackWholeAndCentred() {
        val s = state()
        s.zoom = 2.6f
        s.panX = 4000f
        s.panY = -4000f
        s.fitToPage()
        assertEquals("the whole page fits", 1f, s.zoom, 0.001f)
        assertEquals("and it is centred across", 0f, s.panX, 0.001f)
        assertEquals("and centred down", 0f, s.panY, 0.001f)
    }

    @Test
    fun fittingTheWidthPutsTheTopOfThePageInView() {
        val s = state()
        s.zoom = 3f
        s.panY = 5000f
        s.fitToWidth()
        val scale = s.scale
        val top = (viewH - PAGE_H * scale) / 2f + s.panY
        assertTrue("the top of the sheet is on screen: $top", top >= -1f && top < viewH / 3f)
        val left = (viewW - PAGE_W * scale) / 2f + s.panX
        assertTrue("and the width is the window's: $left", left <= DESK_MARGIN + 1f)
    }

    @Test
    fun zoomingInLeavesTheSheetInsideTheView() {
        val s = state()
        s.setScale(3.2f)
        val clamped = clampPanToViewport(s.panX, s.panY, s.scale, viewW, viewH)
        assertEquals("the state is already inside the desk (x)", clamped.x, s.panX, 0.01f)
        assertEquals("the state is already inside the desk (y)", clamped.y, s.panY, 0.01f)
    }
}
