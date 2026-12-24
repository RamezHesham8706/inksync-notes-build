package com.ramez.inksync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

/**
 * The five pens have to be five instruments, not one line with five names. These tests read the
 * widths the renderer will use, so the difference is checked on the numbers that make the line.
 */
class PenStyleTest {

    private fun stroke(pen: PenType, base: Float = 1.4f * UNITS_PER_MM): Stroke {
        val s = Stroke(1L, Tool.Pen, pen, 0xFF111827.toInt(), 1f, base)
        var t = 0L
        for (i in 0..120) {
            val x = 100f + i * 6f
            val y = 300f + sin(i / 6f) * 40f
            s.points.add(InkPoint(x, y, t, base))
            t += 8L
        }
        return s
    }

    private fun line(pen: PenType, dx: Float, dy: Float, base: Float = 1.4f * UNITS_PER_MM): Stroke {
        val s = Stroke(1L, Tool.Pen, pen, 0xFF111827.toInt(), 1f, base)
        var t = 0L
        for (i in 0..80) {
            s.points.add(InkPoint(200f + i * dx, 400f + i * dy, t, base))
            t += 8L
        }
        return s
    }

    private fun average(w: FloatArray) = w.average().toFloat()

    @Test
    fun theBallpointIsOneWidthAllTheWay() {
        val w = strokeWidths(stroke(PenType.Ballpoint))
        val base = 1.4f * UNITS_PER_MM
        assertTrue("a ballpoint has no taper: ${w.minOrNull()}..${w.maxOrNull()}", w.all { abs(it - base) < 0.01f })
    }

    @Test
    fun theFountainPenTapersWhereTheNibLandsAndLifts() {
        val w = strokeWidths(stroke(PenType.Fountain))
        val middle = w[w.size / 2]
        assertTrue("the first point is thin: ${w.first()}", w.first() < middle * 0.7f)
        assertTrue("the last point is thin: ${w.last()}", w.last() < middle * 0.7f)
        assertTrue("and the body is close to the pen width: $middle", middle > 1.0f * UNITS_PER_MM)
    }

    @Test
    fun theBrushIsHeavierThanTheBallpointAndTapers() {
        val brush = strokeWidths(stroke(PenType.Brush))
        val ball = strokeWidths(stroke(PenType.Ballpoint))
        assertTrue("a brush is a heavier line", average(brush) > average(ball))
        assertTrue("and it tapers", brush.first() < brush[brush.size / 2] * 0.6f)
    }

    @Test
    fun theCalligraphyNibIsThinAlongItsAngleAndWideAcrossIt() {
        // 40 degrees is the nib: a line along it is thin, a line across it is wide.
        val along = line(PenType.Calligraphy, dx = 6f, dy = 5.03f) // ~40 degrees
        val across = line(PenType.Calligraphy, dx = -5.03f, dy = 6f) // ~130 degrees
        val thin = average(strokeWidths(along))
        val thick = average(strokeWidths(across))
        assertTrue("along the nib is thin ($thin) and across it is wide ($thick)", thick > thin * 1.8f)
    }

    @Test
    fun thePencilIsThinAndNeverEven() {
        val pencil = strokeWidths(stroke(PenType.Pencil))
        val ball = strokeWidths(stroke(PenType.Ballpoint))
        assertTrue("a pencil is thinner than a ballpoint", average(pencil) < average(ball))
        assertTrue("and its width wobbles like graphite", pencil.distinct().size > 5)
    }

    @Test
    fun everyPenGivesADifferentLineForTheSameStroke() {
        val seen = PenType.values().map { pen -> average(strokeWidths(stroke(pen))) }
        for (i in seen.indices) for (j in i + 1 until seen.size) {
            assertNotEquals("pen $i and pen $j draw the same line", seen[i], seen[j], 0.02f)
        }
    }
}
