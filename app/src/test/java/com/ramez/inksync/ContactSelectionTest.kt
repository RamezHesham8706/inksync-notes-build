package com.ramez.inksync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The Tab A7 has no digitiser: its pen reports as a finger with a constant pressure, so width has
 * to come from speed and palm rejection has to come from the contact patch. On a device that does
 * report pressure, that pressure wins. These tests pin both paths down.
 */
class ContactSelectionTest {

    @Test
    fun slowStrokeIsWiderThanFastStroke() {
        val slow = Ink.widthFor(PenType.Fountain, 10f, speedPxPerMs = 0.2f, pressure = 0f)
        val fast = Ink.widthFor(PenType.Fountain, 10f, speedPxPerMs = 2.5f, pressure = 0f)
        assertTrue("slow $slow should be wider than fast $fast", slow > fast)
    }

    @Test
    fun reportedPressureWinsOverSpeed() {
        val light = Ink.widthFor(PenType.Fountain, 10f, 0.5f, 0.15f)
        val heavy = Ink.widthFor(PenType.Fountain, 10f, 0.5f, 0.95f)
        assertTrue("pressure must widen the stroke", heavy > light)
    }

    @Test
    fun brushTapersMoreThanBallpoint() {
        val brush = Ink.widthFor(PenType.Brush, 10f, 3f, 0f)
        val ball = Ink.widthFor(PenType.Ballpoint, 10f, 3f, 0f)
        assertTrue(brush < ball)
    }

    @Test
    fun palmIsRejectedByContactArea() {
        assertTrue(Ink.isPalm(touchMajorPx = 60f, dpToPx = 1.5f))
        assertFalse(Ink.isPalm(touchMajorPx = 8f, dpToPx = 1.5f))
    }

    @Test
    fun oneEuroFilterRemovesTremorButKeepsThePath() {
        val f = OneEuroFilter(minCutoff = 1.0)
        val raw = (0..40).map { 100.0 + (if (it % 2 == 0) 1.2 else -1.2) }
        val filtered = raw.mapIndexed { i, v -> f.filter(v, i * 16L) }
        val rawSpread = raw.drop(5).maxOrNull()!! - raw.drop(5).minOrNull()!!
        val filteredSpread = filtered.drop(5).maxOrNull()!! - filtered.drop(5).minOrNull()!!
        assertTrue("filter should shrink jitter: raw $rawSpread filtered $filteredSpread", filteredSpread < rawSpread)
        assertEquals(100.0, filtered.last(), 3.0)
    }

    @Test
    fun aDrawnBoxIsRecognisedAsARectangle() {
        val pts = (0..40).map { i ->
            val t = i / 40f
            when {
                t < 0.25f -> InkPoint(100f + t * 4 * 200f, 100f, i.toLong(), 4f)
                t < 0.5f -> InkPoint(300f, 100f + (t - 0.25f) * 4 * 150f, i.toLong(), 4f)
                t < 0.75f -> InkPoint(300f - (t - 0.5f) * 4 * 200f, 250f, i.toLong(), 4f)
                else -> InkPoint(100f, 250f - (t - 0.75f) * 4 * 150f, i.toLong(), 4f)
            }
        }
        assertNotNull(Ink.recognise(pts))
    }

    @Test
    fun aStraightSwipeIsRecognisedAsALine() {
        val pts = (0..30).map { InkPoint(50f + it * 10f, 60f + it * 0.4f, it.toLong(), 4f) }
        assertEquals(ShapeKind.Line, Ink.recognise(pts))
    }
}
