package com.ramez.inksync

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as StrokeStyle
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.max
import kotlin.math.min

/**
 * The page renderer, shared by every platform.
 *
 * Everything here draws in page units into a plain Compose [DrawScope], so the same code paints the
 * sheet on an Android tablet, in a page thumbnail, and (next) in a desktop window. Nothing in this
 * file may touch android.graphics: that is what makes the engine portable.
 */

/** One page of paper is 1000 x 1414 units (A4). Ink is stored in these units. */
const val PAGE_W = 1000f
const val PAGE_H = 1414f

/** 1 mm of paper in page units: the page is 210 mm wide. */
const val UNITS_PER_MM = PAGE_W / 210f

object Palette {
    /** True while the app draws on the dark palette. Read during composition, so flipping it repaints everything. */
    var dark by mutableStateOf(false)

    private fun pick(light: Long, night: Long): Color = Color(if (dark) night else light)

    // Tokens follow the web prototype's :root block exactly, with its html.dark block for night.
    val Accent get() = pick(0xFF1D4ED8, 0xFF3B82F6)
    val AccentHover get() = pick(0xFF1E40AF, 0xFF2563EB)
    val AccentSoft get() = pick(0xFFE8F0FE, 0xFF1B2A4A)
    val Background get() = pick(0xFFF8FAFC, 0xFF050811)
    val Surface get() = pick(0xFFFFFFFF, 0xFF12192B)
    val SurfaceAlt get() = pick(0xFFF1F5F9, 0xFF1A233A)
    val Hover get() = pick(0xFFE2E8F0, 0xFF24304D)
    val Divider get() = pick(0xFFE2E8F0, 0xFF1E293B)
    val Border get() = pick(0xFFCBD5E1, 0xFF2E3C5E)
    val TextPrimary get() = pick(0xFF0D1B3E, 0xFFF8FAFC)
    val TextSecondary get() = pick(0xFF475569, 0xFFCBD5E1)
    val TextTertiary get() = pick(0xFF64748B, 0xFF94A3B8)
    val Page get() = pick(0xFFFFFFFF, 0xFF12192B)
    val Canvas get() = pick(0xFFE2E8F0, 0xFF090E1A)
    val GridLine get() = pick(0xFFE2E8F0, 0xFF22304C)
    val GridLineStrong get() = pick(0xFFCBD5E1, 0xFF2E3C5E)
    val InkDefault get() = pick(0xFF1A1A1A, 0xFFE2E8F0)
    val Highlighter get() = pick(0xFFFFD84D, 0xFFFACC15)
    val Sticky get() = pick(0xFFFFF3B0, 0xFF3A3413)
    val Tape get() = pick(0xFFFFE9A3, 0xFF3A3413)
    val Danger get() = pick(0xFFDC2626, 0xFFF87171)
    val Success get() = pick(0xFF16A34A, 0xFF34D399)

    /**
     * Ink keeps the colour it was written in, so near-black ink written on white paper would vanish on the
     * dark page. Anything that dark lifts towards the dark theme's ink tone; colours stay as they are.
     */
    fun inkOnPaper(argb: Int): Int {
        if (!dark) return argb
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        val lum = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        if (lum >= 0.22f) return argb
        return lerp(Color(argb), Color(0xFFE2E8F0), (1f - lum) * 0.9f).toArgb()
    }

    val swatches = listOf(
        Color(0xFF1A1A1A), Color(0xFF2563EB), Color(0xFFDC2626), Color(0xFF16A34A),
        Color(0xFF7C3AED), Color(0xFFEA580C), Color(0xFF0891B2), Color(0xFFDB2777),
        Color(0xFF6B7280), Color(0xFF9A3412),
    )
}

/** Turns an image file on this device into something the shared renderer can draw. */
expect fun decodeImageBitmap(path: String): ImageBitmap?

/** One decode per path, shared by the sheet and its thumbnails. */
object ImageCache {
    private val cache = HashMap<String, ImageBitmap?>()

    fun get(path: String): ImageBitmap? = cache.getOrPut(path) { decodeImageBitmap(path) }
}

/**
 * How wide each point of a stroke is drawn, by pen.
 *
 * The five pens have to be five instruments and not one line with five names. A fountain pen thins
 * as the hand speeds up and tapers where the nib lands and lifts; a calligraphy nib keeps one angle,
 * so the line is thin when it runs along the nib and wide across it; a brush is heavier and tapers
 * further; a ballpoint is the same width all the way; a pencil is thin, grainy and a little pale.
 * Speed and direction are read from the points themselves, so a stroke looks the same on the tablet
 * and on the desktop. Widths are in page units.
 */
fun strokeWidths(s: Stroke): FloatArray {
    val pts = s.points
    val n = pts.size
    val base = s.baseWidth
    if (n == 0) return FloatArray(0)
    if (n == 1) return floatArrayOf(base)

    // Speed along the stroke, in page units per millisecond, smoothed over a few samples.
    val raw = FloatArray(n)
    var timed = false
    for (i in 1 until n) {
        val dt = (pts[i].t - pts[i - 1].t).toFloat()
        val d = kotlin.math.hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
        if (dt > 0f) { raw[i] = d / dt; timed = true } else raw[i] = raw[i - 1]
    }
    raw[0] = raw[1]
    val speed = FloatArray(n)
    for (i in 0 until n) {
        var sum = 0f
        var count = 0
        for (k in max(0, i - 2)..min(n - 1, i + 2)) { sum += raw[k]; count++ }
        speed[i] = sum / count
    }
    // A comfortable writing speed. Nothing timed means no speed to read: use the middle of the range.
    val ref = 1.6f
    fun slowness(i: Int): Float = if (!timed) 0.6f else (1f - (speed[i] / ref)).coerceIn(0f, 1f)

    // Distance along the stroke, so the taper is measured in millimetres and not in samples.
    val arc = FloatArray(n)
    for (i in 1 until n) arc[i] = arc[i - 1] + kotlin.math.hypot(pts[i].x - pts[i - 1].x, pts[i].y - pts[i - 1].y)
    val total = arc[n - 1]
    fun taper(i: Int, length: Float): Float {
        if (total < 0.01f || length <= 0f) return 1f
        val a = (arc[i] / length).coerceIn(0f, 1f)
        val b = ((total - arc[i]) / length).coerceIn(0f, 1f)
        val t = min(a, b)
        return t * t * (3f - 2f * t)
    }

    val nibAngle = 0.6981317f // 40 degrees, the angle a calligraphy nib is held at
    val out = FloatArray(n)
    for (i in 0 until n) {
        val w = when (s.pen) {
            PenType.Ballpoint -> base
            PenType.Fountain -> base * (0.45f + 0.55f * slowness(i)) * taper(i, 2.2f * UNITS_PER_MM)
            PenType.Brush -> base * 1.35f * (0.35f + 0.65f * slowness(i)) * taper(i, 4.5f * UNITS_PER_MM)
            PenType.Pencil -> {
                // Graphite is thin and never even: a fixed, repeating wobble, so a render is the same
                // every time instead of flickering between draws.
                val h = ((i * 1103515245 + 12345) and 0x7fffffff) / 2147483647f
                base * 0.85f * (0.80f + 0.40f * h)
            }
            PenType.Calligraphy -> {
                val p0 = pts[max(0, i - 1)]
                val p1 = pts[min(n - 1, i + 1)]
                val angle = kotlin.math.atan2(p1.y - p0.y, p1.x - p0.x)
                val across = kotlin.math.abs(kotlin.math.sin(angle - nibAngle))
                base * (0.28f + 1.15f * across)
            }
        }
        out[i] = max(0.35f, w)
    }
    return out
}

/** The filled outline of one stroke: a ribbon of the pen width along the points, or a dot. */
fun inkPathOf(stroke: Stroke): Path {
    val p = Path()
    val pts = stroke.points
    if (pts.isEmpty()) return p
    val widths = strokeWidths(stroke)
    if (pts.size == 1) {
        val s = pts[0]
        p.addOval(Rect(Offset(s.x, s.y), max(0.4f, widths[0] / 2f)))
        return p
    }
    val left = FloatArray(pts.size * 2)
    val right = FloatArray(pts.size * 2)
    for (i in pts.indices) {
        val prev = pts[if (i == 0) 0 else i - 1]
        val next = pts[if (i == pts.size - 1) i else i + 1]
        var dx = next.x - prev.x
        var dy = next.y - prev.y
        val len = kotlin.math.sqrt(dx * dx + dy * dy)
        if (len < 0.0001f) { dx = 1f; dy = 0f } else { dx /= len; dy /= len }
        val h = max(0.35f, widths[i] / 2f)
        left[i * 2] = pts[i].x - dy * h
        left[i * 2 + 1] = pts[i].y + dx * h
        right[i * 2] = pts[i].x + dy * h
        right[i * 2 + 1] = pts[i].y - dx * h
    }
    p.moveTo(left[0], left[1])
    for (i in 1 until pts.size) p.lineTo(left[i * 2], left[i * 2 + 1])
    for (i in pts.indices.reversed()) p.lineTo(right[i * 2], right[i * 2 + 1])
    p.close()
    return p
}

/** Paper: ruled, grid, dots, Cornell and planner lines. */
fun DrawScope.drawPaperTemplate(template: PaperTemplate, w: Float, h: Float) {
    val line = Palette.GridLine
    val strong = Palette.GridLineStrong
    when (template) {
        PaperTemplate.Blank -> Unit
        PaperTemplate.Lined -> {
            val gap = 28f * UNITS_PER_MM / 2f
            var y = gap
            while (y < h) {
                drawLine(line, Offset(0f, y), Offset(w, y), strokeWidth = 1.1f)
                y += gap
            }
        }
        PaperTemplate.Grid -> {
            val gap = 5f * UNITS_PER_MM
            var x = gap
            while (x < w) {
                drawLine(line, Offset(x, 0f), Offset(x, h), strokeWidth = 1.1f)
                x += gap
            }
            var y = gap
            while (y < h) {
                drawLine(line, Offset(0f, y), Offset(w, y), strokeWidth = 1.1f)
                y += gap
            }
        }
        PaperTemplate.Dotted -> {
            val gap = 5f * UNITS_PER_MM
            var y = gap
            while (y < h) {
                var x = gap
                while (x < w) {
                    drawCircle(strong, radius = 1.4f, center = Offset(x, y))
                    x += gap
                }
                y += gap
            }
        }
        PaperTemplate.Cornell -> {
            val top = h * 0.14f
            val leftCol = w * 0.32f
            val bottom = h * 0.82f
            drawLine(strong, Offset(0f, top), Offset(w, top), strokeWidth = 1.1f)
            drawLine(strong, Offset(leftCol, top), Offset(leftCol, bottom), strokeWidth = 1.1f)
            drawLine(strong, Offset(0f, bottom), Offset(w, bottom), strokeWidth = 1.1f)
            var y = top + 60f
            while (y < bottom) {
                drawLine(line, Offset(leftCol + 20f, y), Offset(w - 20f, y), strokeWidth = 1.1f)
                y += 60f
            }
            var y2 = top + 60f
            while (y2 < bottom) {
                drawLine(line, Offset(20f, y2), Offset(leftCol - 20f, y2), strokeWidth = 1.1f)
                y2 += 60f
            }
        }
        PaperTemplate.Planner -> {
            val header = h * 0.1f
            drawLine(strong, Offset(0f, header), Offset(w, header), strokeWidth = 1.1f)
            val cols = 7
            val cw = w / cols
            for (i in 1 until cols) drawLine(strong, Offset(cw * i, header), Offset(cw * i, h), strokeWidth = 1.1f)
            var y = header + 46f
            while (y < h) {
                drawLine(line, Offset(0f, y), Offset(w, y), strokeWidth = 1.1f)
                y += 46f
            }
        }
    }
}

/** The stroke under the pen right now, drawn on top of the committed ones. */
fun DrawScope.drawLiveStroke(stroke: Stroke, color: Color = Color(stroke.colorArgb), alpha: Float = stroke.alpha) {
    drawPath(inkPathOf(stroke), color.copy(alpha = alpha.coerceIn(0f, 1f)))
}

/**
 * Draws one page in page units: paper (or the PDF page behind it), ink, tape, images, text, selection.
 * [drawTexts] is called at the point text belongs, so a platform that draws text itself (Android, for
 * now) keeps the same z-order as everyone else.
 */
fun DrawScope.drawInkPage(
    page: Page,
    pdf: ImageBitmap? = null,
    measurer: TextMeasurer? = null,
    visible: (LayerId) -> Boolean = { true },
    alphaOf: (LayerId) -> Float = { 1f },
    showTapes: Boolean = true,
    selection: Set<Long> = emptySet(),
    selectionColor: Color? = null,
    drawTexts: DrawScope.() -> Unit = {},
) {
    // The sheet itself. Paper is paper in the light theme; at night it takes the page colour, so ink
    // lifted for the dark theme still has something to sit on.
    // The sheet is the page, not whatever the canvas happens to be: a zoomed or scaled canvas is
    // bigger or smaller than the paper, and drawing to `size` there shrinks the paper to fit it.
    drawRect(Palette.Page, topLeft = Offset.Zero, size = Size(PAGE_W, PAGE_H))

    if (visible(LayerId.Base)) {
        if (pdf != null) {
            drawImage(pdf, dstOffset = IntOffset.Zero, dstSize = IntSize(PAGE_W.toInt(), PAGE_H.toInt()))
        } else {
            drawPaperTemplate(page.template, PAGE_W, PAGE_H)
        }
    }

    val inkAlpha = alphaOf(LayerId.Ink)
    val annAlpha = alphaOf(LayerId.Annotation)

    // Highlighter sits behind everything else it could cover.
    for (pass in 0..1) {
        for (s in page.strokes) {
            if (!visible(s.layer)) continue
            val isHigh = s.tool == Tool.Highlighter
            if ((pass == 0) != isHigh) continue
            val picked = selectionColor != null && s.id in selection
            val base = if (picked) selectionColor!! else Color(Palette.inkOnPaper(s.colorArgb))
            val a = ((if (picked) 0.75f else s.alpha) * (if (s.layer == LayerId.Ink) inkAlpha else annAlpha))
                .coerceIn(0f, 1f)
            val path = inkPathOf(s)
            drawPath(path, base.copy(alpha = a))
            if (s.pen == PenType.Pencil) {
                // Graphite breaks up: a second, slightly offset and much lighter pass reads as
                // grain without turning the line into a dashed one.
                translate(0.28f, -0.22f) {
                    drawPath(path, base.copy(alpha = (a * 0.38f).coerceIn(0f, 1f)))
                }
            }
        }
    }

    if (showTapes) {
        for (t in page.tapes) {
            if (t.revealed) continue
            drawRoundRect(
                color = Palette.Tape.copy(alpha = 0.92f),
                topLeft = Offset(t.x, t.y),
                size = Size(t.w, t.h),
                cornerRadius = CornerRadius(8f, 8f),
            )
        }
    }

    for (im in page.images) {
        val bmp = ImageCache.get(im.path) ?: continue
        drawImage(
            bmp,
            dstOffset = IntOffset(im.x.toInt(), im.y.toInt()),
            dstSize = IntSize(im.w.toInt(), im.h.toInt()),
        )
    }

    if (measurer != null) {
        drawPageTextItems(page, measurer, visible, inkAlpha, annAlpha)
    } else {
        drawTexts()
    }

    if (selection.isNotEmpty()) {
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        for (s in page.strokes) if (s.id in selection) {
            val b = s.bounds()
            x0 = min(x0, b[0]); y0 = min(y0, b[1]); x1 = max(x1, b[2]); y1 = max(y1, b[3])
        }
        if (x0 < x1) {
            drawRect(
                color = Palette.Accent,
                topLeft = Offset(x0 - 8f, y0 - 8f),
                size = Size(x1 - x0 + 16f, y1 - y0 + 16f),
                style = StrokeStyle(width = 1.6f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 5f), 0f)),
            )
        }
    }
}

/**
 * Text, drawn by the shared renderer so every platform lays it out the same way. The baseline maths
 * match what the Android canvas has always used: [TextItem.y] is the first line's baseline.
 */
@OptIn(ExperimentalTextApi::class)
fun DrawScope.drawPageTextItems(
    page: Page,
    measurer: TextMeasurer,
    visible: (LayerId) -> Boolean,
    inkAlpha: Float,
    annAlpha: Float,
    textAlpha: Float = 1f,
) {
    for (t in page.texts) {
        if (!visible(t.layer)) continue
        val size = t.sizeSp * 1.6f
        val color = Color(Palette.inkOnPaper(t.colorArgb))
        val alpha = ((if (t.layer == LayerId.Ink) inkAlpha else annAlpha) * textAlpha).coerceIn(0f, 1f)
        val style = TextStyle(fontSize = size.toSp(), fontFamily = FontFamily.SansSerif)
        if (t.sticky) {
            // A sticky note is a fixed 210-unit card, so its text has to wrap inside it instead of
            // running out past the edge where it gets cut off.
            val wBox = 210f
            val inner = (wBox - 24f).toInt()
            val rows = mutableListOf<String>()
            for (line in t.text.split("\n")) {
                var cur = ""
                for (word in line.split(" ")) {
                    val cand = if (cur.isEmpty()) word else "$cur $word"
                    if (cur.isEmpty() || measurer.measure(AnnotatedString(cand), style).size.width <= inner) {
                        cur = cand
                    } else {
                        rows.add(cur)
                        cur = word
                    }
                }
                rows.add(cur)
            }
            val laid = rows.map { measurer.measure(AnnotatedString(it), style) }
            val textH = laid.sumOf { it.size.height }.toFloat()
            val hBox = max(70f, textH + 28f)
            drawRoundRect(
                color = Palette.Sticky,
                topLeft = Offset(t.x, t.y),
                size = Size(wBox, hBox),
                cornerRadius = CornerRadius(10f, 10f),
            )
            var y = t.y + 14f
            for (l in laid) {
                drawText(l, color = color, topLeft = Offset(t.x + 12f, y), alpha = alpha)
                y += l.size.height
            }
        } else {
            val lines = t.text.split("\n")
            var y = t.y + size
            for (line in lines) {
                val laid = measurer.measure(AnnotatedString(line), style)
                drawText(laid, color = color, topLeft = Offset(t.x, y - laid.firstBaseline), alpha = alpha)
                y += size * 1.35f
            }
        }
    }
}
