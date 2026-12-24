package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.min

/**
 * The paper under a page can be changed after the page exists.
 *
 * Before this the template was decided when the page was made and never again, so a page started on
 * blank paper stayed blank. These checks are made on the drawn thumbnail, not only on the field, so
 * a template that changes in the model but not on the screen fails here.
 */
class PaperTemplateTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private fun state(): AppState {
        val s = AppState(NotebookStore(paparazzi.context))
        s.open = demoNotebook()
        return s
    }

    @Test
    fun changingThePaperChangesWhatIsDrawn() {
        val s = state()
        val page = s.page!!
        assertEquals("the demo page starts on grid paper", PaperTemplate.Grid, page.template)
        val inkBefore = page.strokes.size
        val before = Render.thumbOf(page, null, 190, 268)

        s.setTemplate(PaperTemplate.Cornell)
        assertEquals("the page should now be Cornell paper", PaperTemplate.Cornell, s.page!!.template)
        assertEquals("the ink must not be touched", inkBefore, s.page!!.strokes.size)

        val after = Render.thumbOf(s.page!!, null, 190, 268)
        var different = 0
        for (x in 0 until min(before.width, after.width) step 2) {
            for (y in 0 until min(before.height, after.height) step 2) {
                if (before.getPixel(x, y) != after.getPixel(x, y)) different++
            }
        }
        println("paper change: $different differing pixels in the thumbnail")
        assertTrue("the sheet on screen should change with the paper (only $different pixels differ)", different > 500)
    }

    @Test
    fun undoPutsTheOldPaperBack() {
        val s = state()
        s.setTemplate(PaperTemplate.Planner)
        assertEquals(PaperTemplate.Planner, s.page!!.template)
        s.undo()
        assertEquals("undo should bring back the paper that was there", PaperTemplate.Grid, s.page!!.template)
    }

    @Test
    fun aNewPageTakesThePaperYouAreWritingOn() {
        val s = state()
        s.setTemplate(PaperTemplate.Cornell)
        val before = s.open!!.pages.size
        s.addPage()
        assertEquals("the new page should be Cornell too", PaperTemplate.Cornell, s.page!!.template)
        assertEquals("adding a page adds exactly one", before + 1, s.open!!.pages.size)
    }
}
