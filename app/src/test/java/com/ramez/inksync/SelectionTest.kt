package com.ramez.inksync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Moving and duplicating a lasso selection. Both act on the page's own strokes, so these checks are
 * made on the stroke points themselves: a selection that moves in the bar but not on the page would
 * pass a button test and still leave the ink where it was.
 */
class SelectionTest {

    private fun page(): Page {
        val p = Page(1L, PaperTemplate.Blank)
        p.strokes.add(stroke(1L, 100f, 100f, 200f, 200f))
        p.strokes.add(stroke(2L, 300f, 300f, 400f, 400f))
        p.strokes.add(stroke(3L, 900f, 900f, 950f, 950f))
        return p
    }

    private fun stroke(id: Long, x0: Float, y0: Float, x1: Float, y1: Float): Stroke {
        val s = Stroke(id, Tool.Pen, PenType.Ballpoint, 0xFF1B1B1B.toInt(), 1f, 4f)
        s.points.add(InkPoint(x0, y0, 0L, 4f))
        s.points.add(InkPoint(x1, y1, 10L, 4f))
        return s
    }

    @Test
    fun theBoxCoversOnlyTheSelectedStrokes() {
        val b = selectionBounds(page(), setOf(1L, 2L))!!
        assertEquals(100f, b[0], 0.01f)
        assertEquals(100f, b[1], 0.01f)
        assertEquals(400f, b[2], 0.01f)
        assertEquals(400f, b[3], 0.01f)
    }

    @Test
    fun nothingSelectedHasNoBox() {
        assertNull(selectionBounds(page(), emptySet()))
        assertNull("an id that is not on the page", selectionBounds(page(), setOf(99L)))
    }

    @Test
    fun movingShiftsTheSelectionAndLeavesTheRestAlone() {
        val p = page()
        moveSelection(p, setOf(1L, 2L), 50f, -20f)
        val moved = p.strokes.first { it.id == 1L }
        assertEquals(150f, moved.points[0].x, 0.01f)
        assertEquals(80f, moved.points[0].y, 0.01f)
        assertEquals(250f, moved.points[1].x, 0.01f)
        assertEquals(180f, moved.points[1].y, 0.01f)
        val untouched = p.strokes.first { it.id == 3L }
        assertEquals("a stroke outside the selection must not move", 900f, untouched.points[0].x, 0.01f)
    }

    @Test
    fun duplicatingCopiesTheInkAndSelectsTheCopy() {
        val p = page()
        var next = 100L
        val ids = duplicateSelection(p, setOf(1L), 28f, 28f) { next++ }
        assertEquals("one stroke in, one copy out", 1, ids.size)
        assertEquals("the page now holds four strokes", 4, p.strokes.size)
        val copy = p.strokes.last()
        assertTrue("the copy has its own id", copy.id in ids)
        assertEquals("the copy sits beside the original", 128f, copy.points[0].x, 0.01f)
        assertEquals(228f, copy.points[1].y, 0.01f)
        val original = p.strokes.first { it.id == 1L }
        assertEquals("the original stays where it was", 100f, original.points[0].x, 0.01f)
        assertEquals("the copy is a separate list of points", 2, copy.points.size)
    }

    @Test
    fun theCopyKeepsColourWidthAndLayer() {
        val p = page()
        p.strokes[0] = Stroke(1L, Tool.Highlighter, PenType.Brush, 0xFFFFC400.toInt(), 0.38f, 9f, LayerId.Annotation).also {
            it.points.add(InkPoint(100f, 100f, 0L, 9f))
        }
        val ids = duplicateSelection(p, setOf(1L), 10f, 10f) { 500L }
        val copy = p.strokes.last { it.id in ids }
        assertEquals(0xFFFFC400.toInt(), copy.colorArgb)
        assertEquals(0.38f, copy.alpha, 0.001f)
        assertEquals(9f, copy.baseWidth, 0.01f)
        assertEquals(LayerId.Annotation, copy.layer)
        assertEquals(Tool.Highlighter, copy.tool)
    }
}
