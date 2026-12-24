package com.ramez.inksync

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

// ---------------------------------------------------------------------------------------------
// Tools and pens
// ---------------------------------------------------------------------------------------------

enum class Tool(val label: String) {
    Pen("Pen"),
    Highlighter("Highlighter"),
    Eraser("Eraser"),
    Lasso("Lasso"),
    Shape("Shapes"),
    Text("Text Box"),
    Sticky("Sticky Note"),
    Image("Image"),
    Tape("Tape"),
    Hand("Hand"),
}

enum class PenType(val label: String) {
    Fountain("Fountain"),
    Ballpoint("Ballpoint"),
    Calligraphy("Calligraphy"),
    Brush("Brush"),
    Pencil("Pencil"),
}

enum class EraserMode(val label: String) {
    Pixel("Area (cuts ink)"),
    Stroke("Stroke"),
    HighlighterOnly("Highlighter only"),
}

/** How hard the canvas works to tell a palm from the pen, for hardware that sends both. */
enum class PalmSensitivity(val label: String) {
    /** Contact size and the screen edges decide. Right for a capacitive pen. */
    Standard("Standard"),
    /** A smaller size counts as a palm, and fingers are ignored right after the pen was used. */
    Strict("Strict"),
    /** Only a real stylus draws; fingers still move and zoom the sheet. */
    StylusOnly("Stylus only"),
}

enum class ShapeKind(val label: String) {
    Line("Line"), Arrow("Arrow"), Rectangle("Rectangle"), Ellipse("Ellipse"), Triangle("Triangle"),
}

enum class PaperTemplate(val label: String) {
    Blank("Blank Page"), Lined("Lined"), Grid("Grid Math"), Dotted("Dotted Journal"),
    Cornell("Cornell Notes"), Planner("Weekly Planner"),
}

/** Which layer an item belongs to. The base layer is the PDF or the paper template. */
enum class LayerId(val label: String) { Base("Base PDF / Template"), Ink("Ink / Handwriting"), Annotation("Foreground / Annotation") }

// ---------------------------------------------------------------------------------------------
// Ink data
// ---------------------------------------------------------------------------------------------

class InkPoint(var x: Float, var y: Float, var t: Long, var w: Float)

class Stroke(
    val id: Long,
    val tool: Tool,
    val pen: PenType,
    val colorArgb: Int,
    val alpha: Float,
    val baseWidth: Float,
    val layer: LayerId = LayerId.Ink,
    val points: MutableList<InkPoint> = mutableListOf(),
    val shape: ShapeKind? = null,
) {
    val color: Color get() = Color(colorArgb).copy(alpha = alpha)

    fun copy(): Stroke {
        val s = Stroke(id, tool, pen, colorArgb, alpha, baseWidth, layer, shape = shape)
        for (p in points) s.points.add(InkPoint(p.x, p.y, p.t, p.w))
        return s
    }

    fun bounds(): FloatArray {
        if (points.isEmpty()) return floatArrayOf(0f, 0f, 0f, 0f)
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (p in points) {
            x0 = min(x0, p.x); y0 = min(y0, p.y); x1 = max(x1, p.x); y1 = max(y1, p.y)
        }
        return floatArrayOf(x0, y0, x1, y1)
    }

    fun translate(dx: Float, dy: Float) {
        for (p in points) { p.x += dx; p.y += dy }
    }

    /** True when the point is within [radius] of any sample of this stroke. */
    fun hit(x: Float, y: Float, radius: Float): Boolean {
        for (p in points) if (hypot(p.x - x, p.y - y) <= radius + p.w / 2f) return true
        return false
    }

    /** True when the whole stroke sits inside the polygon. */
    fun insidePolygon(poly: List<Offset>): Boolean {
        if (points.isEmpty()) return false
        for (p in points) if (!Ink.pointInPolygon(p.x, p.y, poly)) return false
        return true
    }
}

class TextItem(
    var id: Long,
    var x: Float,
    var y: Float,
    var text: String,
    var sizeSp: Float,
    var colorArgb: Int,
    var layer: LayerId = LayerId.Annotation,
    var sticky: Boolean = false,
)

class TapeItem(var id: Long, var x: Float, var y: Float, var w: Float, var h: Float, var revealed: Boolean = false)

class ImageItem(var id: Long, var path: String, var x: Float, var y: Float, var w: Float, var h: Float)

class Page(
    val id: Long,
    var template: PaperTemplate = PaperTemplate.Lined,
    val strokes: MutableList<Stroke> = mutableListOf(),
    val texts: MutableList<TextItem> = mutableListOf(),
    val tapes: MutableList<TapeItem> = mutableListOf(),
    val images: MutableList<ImageItem> = mutableListOf(),
    var pdfPage: Int = -1,
    /** Absolute path of this page's voice note, if one was recorded. */
    var audioPath: String? = null,
)

class Notebook(
    val id: Long,
    var title: String,
    var tags: List<String> = emptyList(),
    val pages: MutableList<Page> = mutableListOf(),
    var pdfPath: String? = null,
    var coverColor: Int = 0xFF1F3A63.toInt(),
    var modified: Long = System.currentTimeMillis(),
    /** Paired question and answer cards that belong to the whole notebook. */
    val cards: MutableList<Card> = mutableListOf(),
    /** Library folder this notebook sits in, or null for the top level. */
    var folderId: String? = null,
    var starred: Boolean = false,
    /** When the notebook was moved to the trash; 0 means it is live. */
    var trashedAt: Long = 0L,
) {
    /**
     * The id this notebook had where it was first made. It stays the same when the notebook is
     * carried to another device as a file, so two copies of one notebook can be recognised as the
     * same notebook and compared. Notebooks saved before this field existed use their own id.
     */
    var originId: Long = id

    val pageCount: Int get() = pages.size
}

// ---------------------------------------------------------------------------------------------
// One-Euro filter: takes the jitter out of a capacitive digitiser without adding visible lag
// ---------------------------------------------------------------------------------------------

class OneEuroFilter(private val minCutoff: Double = 1.2, private val beta: Double = 0.02, private val dCutoff: Double = 1.0) {
    private var xPrev = 0.0
    private var dxPrev = 0.0
    private var tPrev = 0L
    private var started = false

    private fun alpha(cutoff: Double, dt: Double): Double {
        val tau = 1.0 / (2 * Math.PI * cutoff)
        return 1.0 / (1.0 + tau / dt)
    }

    fun filter(x: Double, t: Long): Double {
        if (!started) {
            started = true; xPrev = x; tPrev = t; return x
        }
        val dt = max(1.0, (t - tPrev).toDouble()) / 1000.0
        val dx = (x - xPrev) / dt
        val aD = alpha(dCutoff, dt)
        val dxHat = aD * dx + (1 - aD) * dxPrev
        val cutoff = minCutoff + beta * abs(dxHat)
        val a = alpha(cutoff, dt)
        val xHat = a * x + (1 - a) * xPrev
        xPrev = xHat; dxPrev = dxHat; tPrev = t
        return xHat
    }

    fun reset() { started = false }
}

// ---------------------------------------------------------------------------------------------
// Stroke geometry: width from speed, ribbon outline, perfect shapes
// ---------------------------------------------------------------------------------------------

object Ink {

    private var pieceSeq = 0L

    /** A fresh id for a piece of a split stroke, so undo, selection and z-order keep working. */
    fun nextStrokeId(): Long = System.currentTimeMillis() * 1000L + (pieceSeq++ % 1000L)

    /**
     * The same stroke, cut wherever it crosses the eraser circle. The cut lands on the circle's
     * edge, so the gap left behind is exactly the eraser the user dragged, and what survives is
     * real vector ink: separate strokes, not a mask or a re-sampled approximation.
     */
    fun splitByEraserCircle(s: Stroke, cx: Float, cy: Float, r: Float): List<Stroke> {
        val pts = s.points
        fun inside(p: InkPoint) = hypot(p.x - cx, p.y - cy) <= r
        if (pts.isEmpty()) return emptyList()
        if (pts.size < 2) return if (inside(pts[0])) emptyList() else listOf(s)

        var crossed = pts.any { inside(it) }
        if (!crossed) {
            for (i in 0 until pts.size - 1) {
                if (segmentCircleCuts(pts[i], pts[i + 1], cx, cy, r).isNotEmpty()) { crossed = true; break }
            }
        }
        if (!crossed) return listOf(s)

        val pieces = mutableListOf<Stroke>()
        var cur: Stroke? = null
        fun begin(p: InkPoint) {
            val c = Stroke(nextStrokeId(), s.tool, s.pen, s.colorArgb, s.alpha, s.baseWidth, s.layer, shape = s.shape)
            c.points.add(InkPoint(p.x, p.y, p.t, p.w))
            cur = c
        }
        fun flush() {
            val c = cur
            if (c != null && c.points.size >= 2) pieces.add(c)
            cur = null
        }

        if (!inside(pts[0])) begin(pts[0])
        for (i in 0 until pts.size - 1) {
            val a = pts[i]
            val b = pts[i + 1]
            var outside = !inside(a)
            for (t in segmentCircleCuts(a, b, cx, cy, r)) {
                val cut = InkPoint(
                    a.x + (b.x - a.x) * t,
                    a.y + (b.y - a.y) * t,
                    a.t + ((b.t - a.t) * t).toLong(),
                    a.w + (b.w - a.w) * t,
                )
                if (outside) {
                    cur?.points?.add(cut)
                    flush()
                } else {
                    begin(cut)
                }
                outside = !outside
            }
            if (outside) cur?.points?.add(b)
        }
        flush()
        return pieces
    }

    /** Where a to b meets the circle, as parameters in (0, 1), in order along the segment. */
    private fun segmentCircleCuts(a: InkPoint, b: InkPoint, cx: Float, cy: Float, r: Float): List<Float> {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val fx = a.x - cx
        val fy = a.y - cy
        val qa = dx * dx + dy * dy
        if (qa < 1e-6f) return emptyList()
        val qb = 2f * (fx * dx + fy * dy)
        val qc = fx * fx + fy * fy - r * r
        val disc = qb * qb - 4f * qa * qc
        if (disc < 0f) return emptyList()
        val sq = kotlin.math.sqrt(disc)
        val t1 = (-qb - sq) / (2f * qa)
        val t2 = (-qb + sq) / (2f * qa)
        val out = ArrayList<Float>(2)
        if (t1 > 0.0001f && t1 < 0.9999f) out.add(t1)
        if (t2 > 0.0001f && t2 < 0.9999f) out.add(t2)
        return out
    }

    /** Width in px for a pen at this speed. Pressure is used when the device reports it. */
    /**
     * Width in page units for one sample of a stroke.
     *
     * Each pen has its own physics: a fountain pen thins as the hand speeds up and thins again at
     * the two ends of the line; a calligraphy nib is a flat edge held at 40 degrees, so a stroke
     * across the nib is wide and a stroke along it is a hairline (this is what gives Arabic its
     * thick and thin); a brush has a wide dynamic range; graphite stays even but breaks up.
     * [dirRad] is the direction of travel and [fromStart] the distance already covered, both in
     * page units, so the shape follows the hand instead of a fixed multiplier.
     */
    fun widthFor(
        pen: PenType,
        baseWidth: Float,
        speedPxPerMs: Float,
        pressure: Float,
        dirRad: Float = 0f,
        fromStart: Float = Float.MAX_VALUE,
    ): Float {
        val speed = speedPxPerMs.coerceIn(0f, 4f)
        val press = if (pressure > 0f) 0.6f + 0.8f * pressure else 1f
        val entry = if (fromStart == Float.MAX_VALUE) 1f
                    else (0.35f + 0.65f * (fromStart / (baseWidth * 2.2f)).coerceIn(0f, 1f))
        val factor = when (pen) {
            // Entry and exit are lighter than the body of the line, and speed thins it further.
            PenType.Fountain -> (1.2f - 0.55f * speed) * entry
            PenType.Ballpoint -> 1f - 0.06f * speed
            PenType.Calligraphy -> {
                val nib = 0.6981317f  // 40 degrees
                val across = kotlin.math.abs(kotlin.math.sin(dirRad - nib))
                0.16f + 0.84f * across
            }
            PenType.Brush -> (1.65f - 1.25f * speed).coerceIn(0.35f, 1.7f)
            PenType.Pencil -> 0.95f - 0.12f * speed
        }
        val floor = when (pen) {
            PenType.Calligraphy -> baseWidth * 0.12f
            PenType.Brush -> baseWidth * 0.30f
            else -> baseWidth * 0.25f
        }
        return (baseWidth * factor * press).coerceAtLeast(floor)
    }

    /** The last few samples of a line lift off the paper, so the exit end tapers like the entry. */
    fun taperEnd(s: Stroke) {
        val pts = s.points
        if (pts.size < 3) return
        if (s.pen != PenType.Fountain && s.pen != PenType.Brush) return
        val tail = min(pts.size, max(3, pts.size / 6))
        for (i in 0 until tail) {
            val k = i.toFloat() / tail.toFloat()          // 0 at the very end
            val f = 0.35f + 0.65f * (1f - k)
            val idx = pts.size - 1 - i
            pts[idx].w *= f
        }
    }

    /**
     * Builds the filled outline of a variable width stroke. Each sample gets a width, the outline
     * runs down one side of the centre line and back up the other, so the ribbon tapers with speed.
     */
    fun ribbon(stroke: Stroke): Path {
        val path = Path()
        val pts = stroke.points
        if (pts.isEmpty()) return path
        if (pts.size == 1) {
            val p = pts[0]
            path.addOval(androidx.compose.ui.geometry.Rect(p.x - p.w / 2, p.y - p.w / 2, p.x + p.w / 2, p.y + p.w / 2))
            return path
        }
        val left = ArrayList<Offset>(pts.size)
        val right = ArrayList<Offset>(pts.size)
        for (i in pts.indices) {
            val prev = pts[if (i == 0) 0 else i - 1]
            val next = pts[if (i == pts.size - 1) i else i + 1]
            var dx = next.x - prev.x
            var dy = next.y - prev.y
            val len = sqrt(dx * dx + dy * dy)
            if (len < 0.0001f) { dx = 1f; dy = 0f } else { dx /= len; dy /= len }
            val nx = -dy
            val ny = dx
            val h = pts[i].w / 2f
            left.add(Offset(pts[i].x + nx * h, pts[i].y + ny * h))
            right.add(Offset(pts[i].x - nx * h, pts[i].y - ny * h))
        }
        path.moveTo(left[0].x, left[0].y)
        for (i in 1 until left.size) path.lineTo(left[i].x, left[i].y)
        for (i in right.indices.reversed()) path.lineTo(right[i].x, right[i].y)
        path.close()
        return path
    }

    /** A rectangle, ellipse, triangle, line or arrow that best matches the freehand path. */
    fun recognise(points: List<InkPoint>): ShapeKind? {
        if (points.size < 4) return null
        val b = boundsOf(points)
        val w = b[2] - b[0]
        val h = b[3] - b[1]
        if (w < 12f && h < 12f) return null
        val first = points.first()
        val last = points.last()
        val closed = hypot(last.x - first.x, last.y - first.y) < max(24f, 0.25f * max(w, h))
        val perimeter = pathLength(points)
        if (!closed) {
            val straightness = hypot(last.x - first.x, last.y - first.y) / max(1f, perimeter)
            if (straightness > 0.86f) return ShapeKind.Line
            return null
        }
        val diagonal = hypot(w, h)
        // Circle: area of the polygon against the area of its bounding box.
        val area = abs(polygonArea(points))
        val boxArea = w * h
        if (boxArea <= 0f) return null
        val ratio = area / boxArea
        return when {
            ratio > 0.72f -> ShapeKind.Ellipse
            ratio > 0.42f -> ShapeKind.Rectangle
            ratio > 0.28f -> ShapeKind.Triangle
            diagonal < 0f -> null
            else -> null
        }
    }

    fun perfect(kind: ShapeKind, a: InkPoint, b: InkPoint, samples: Int = 48): List<InkPoint> {
        val out = ArrayList<InkPoint>(samples)
        val w = b.w
        val x0 = a.x; val y0 = a.y; val x1 = b.x; val y1 = b.y
        when (kind) {
            ShapeKind.Line, ShapeKind.Arrow -> {
                out.add(InkPoint(x0, y0, a.t, w)); out.add(InkPoint(x1, y1, b.t, w))
            }
            ShapeKind.Rectangle -> {
                out.add(InkPoint(x0, y0, a.t, w)); out.add(InkPoint(x1, y0, a.t, w))
                out.add(InkPoint(x1, y1, b.t, w)); out.add(InkPoint(x0, y1, b.t, w)); out.add(InkPoint(x0, y0, b.t, w))
            }
            ShapeKind.Ellipse -> {
                val cx = (x0 + x1) / 2f; val cy = (y0 + y1) / 2f
                val rx = abs(x1 - x0) / 2f; val ry = abs(y1 - y0) / 2f
                for (i in 0..samples) {
                    val t = (i.toFloat() / samples) * 2f * Math.PI.toFloat()
                    out.add(InkPoint(cx + rx * cos(t), cy + ry * sin(t), a.t + i, w))
                }
            }
            ShapeKind.Triangle -> {
                out.add(InkPoint((x0 + x1) / 2f, y0, a.t, w))
                out.add(InkPoint(x1, y1, a.t, w)); out.add(InkPoint(x0, y1, a.t, w))
                out.add(InkPoint((x0 + x1) / 2f, y0, a.t, w))
            }
        }
        return out
    }

    fun pointInPolygon(x: Float, y: Float, poly: List<Offset>): Boolean {
        var inside = false
        var j = poly.size - 1
        for (i in poly.indices) {
            val xi = poly[i].x; val yi = poly[i].y
            val xj = poly[j].x; val yj = poly[j].y
            if ((yi > y) != (yj > y) && x < (xj - xi) * (y - yi) / (yj - yi) + xi) inside = !inside
            j = i
        }
        return inside
    }

    fun polygonArea(points: List<InkPoint>): Float {
        var sum = 0f
        var j = points.size - 1
        for (i in points.indices) {
            sum += (points[j].x + points[i].x) * (points[j].y - points[i].y)
            j = i
        }
        return sum / 2f
    }

    fun pathLength(points: List<InkPoint>): Float {
        var sum = 0f
        for (i in 1 until points.size) sum += hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y)
        return sum
    }

    fun boundsOf(points: List<InkPoint>): FloatArray {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (p in points) { x0 = min(x0, p.x); y0 = min(y0, p.y); x1 = max(x1, p.x); y1 = max(y1, p.y) }
        return floatArrayOf(x0, y0, x1, y1)
    }

    /** Simplifies a finished stroke: drops samples closer together than [minDistance]. */
    fun simplify(points: MutableList<InkPoint>, minDistance: Float = 0.9f) {
        if (points.size < 3) return
        val out = ArrayList<InkPoint>(points.size)
        out.add(points.first())
        for (i in 1 until points.size - 1) {
            val last = out.last()
            if (hypot(points[i].x - last.x, points[i].y - last.y) >= minDistance) out.add(points[i])
        }
        out.add(points.last())
        points.clear(); points.addAll(out)
    }

    /**
     * Palm rejection for a capacitive screen: a resting hand is a large contact patch, a stylus tip
     * is small. While a pen is on the glass, everything larger than [palmArea] is dropped.
     */
    fun isPalm(touchMajorPx: Float, dpToPx: Float, sensitivityDp: Float = 22f): Boolean =
        touchMajorPx > sensitivityDp * dpToPx
}

// ---------------------------------------------------------------------------------------------
// JSON round trip for the notebook format (.inknote is this, zipped with the PDF later)
// ---------------------------------------------------------------------------------------------

/**
 * A paired question and answer that lives in the notebook. It sits in the shared core because a
 * notebook owns its cards; the scheduling maths stays with it so the desktop build has them too.
 */
/** A paired question and answer that lives in the notebook and is scheduled by [Srs]. */
class Card(
    var id: Long,
    var question: String,
    var answer: String,
    var ease: Float = 2.5f,
    var intervalDays: Float = 0f,
    var reps: Int = 0,
    var lapses: Int = 0,
    var dueAt: Long = 0L,
    var pageId: Long = 0L,
)

fun argbOf(c: Color): Int = c.toArgb()

fun angleOf(dx: Float, dy: Float): Float = atan2(dy, dx)
