package com.ramez.inksync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Tapping a note that is already on the page has to find it, and tapping empty paper has to find
 * nothing, otherwise the text tool either never opens an existing note or opens one from far away.
 */
class TextHitTest {

    private fun page(): Page {
        val p = Page(1L, PaperTemplate.Blank)
        p.texts.add(TextItem(10L, 100f, 200f, "Wave equation", 12f, 0xFF1B1B1B.toInt(), LayerId.Annotation, false))
        p.texts.add(TextItem(11L, 400f, 600f, "Study this\nbefore Exam 2", 12f, 0xFF1B1B1B.toInt(), LayerId.Annotation, true))
        return p
    }

    @Test
    fun aTapOnATextBoxFindsIt() {
        assertEquals(10L, hitText(page(), 130f, 215f)?.id)
    }

    @Test
    fun aTapOnAStickyFindsIt() {
        assertEquals(11L, hitText(page(), 450f, 650f)?.id)
    }

    @Test
    fun theWholeStickyCardIsTappable() {
        // The card is 210 units wide, so its far side counts even where no glyph is drawn.
        assertEquals(11L, hitText(page(), 600f, 660f)?.id)
        assertEquals(11L, hitText(page(), 410f, 620f)?.id)
    }

    @Test
    fun emptyPaperFindsNothing() {
        val p = page()
        assertNull("top of the page", hitText(p, 500f, 120f))
        assertNull("between the two notes", hitText(p, 300f, 900f))
        assertNull("far below the text box", hitText(p, 130f, 400f))
        assertNull("right of the sticky card", hitText(p, 700f, 650f))
    }

    @Test
    fun theTopmostNoteWins() {
        val p = page()
        p.texts.add(TextItem(12L, 110f, 205f, "Over it", 12f, 0xFF1B1B1B.toInt(), LayerId.Annotation, false))
        assertEquals("the note drawn last is the one a tap opens", 12L, hitText(p, 130f, 215f)?.id)
    }
}
