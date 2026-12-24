package com.ramez.inksync

import android.graphics.Bitmap
import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke as StrokeStyle
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import kotlin.math.hypot
import kotlin.math.min

/** Where the page sits on screen: page units to pixels. */
data class PageTransform(val scale: Float, val origin: Offset) {
    fun toPage(p: Offset): Offset = Offset((p.x - origin.x) / scale, (p.y - origin.y) / scale)
    fun toScreen(p: Offset): Offset = Offset(origin.x + p.x * scale, origin.y + p.y * scale)
}

/** Breathing room between the sheet and the window edge, in screen pixels. */
const val DESK_MARGIN = 48f

/** Space kept around the sheet when it is fitted to the window. */
const val SHEET_PAD = 14f

/**
 * Where the sheet may sit: centred with a little play while it is smaller than the window, and
 * never dragged past its own edges, with the desk margin always kept, once it is bigger.
 */
fun clampPanToViewport(panX: Float, panY: Float, scale: Float, viewW: Float, viewH: Float): Offset {
    if (viewW <= 0f || viewH <= 0f || scale <= 0f) return Offset(panX, panY)
    val w = PAGE_W * scale
    val h = PAGE_H * scale
    val cx = (viewW - w) / 2f
    val cy = (viewH - h) / 2f
    val m = DESK_MARGIN
    val x = if (w + m * 2f <= viewW) panX.coerceIn(-24f, 24f)
            else panX.coerceIn(viewW - w - m - cx, m - cx)
    val y = if (h + m * 2f <= viewH) panY.coerceIn(-24f, 24f)
            else panY.coerceIn(viewH - h - m - cy, m - cy)
    return Offset(x, y)
}

/**
 * Where the sheet has to sit so that the page point under the fingers stays under the fingers while
 * the zoom changes. A pinch should feel like the paper is being pulled between two fingers, not like
 * the view jumping back to the middle of the page.
 */
fun panForFocalPoint(
    pageX: Float, pageY: Float, fingerX: Float, fingerY: Float,
    scale: Float, viewW: Float, viewH: Float,
): Offset = Offset(
    fingerX - pageX * scale - (viewW - PAGE_W * scale) / 2f,
    fingerY - pageY * scale - (viewH - PAGE_H * scale) / 2f,
)

/** The page point under a screen point, using the same geometry the canvas draws with. */
fun pageAtScreen(
    screenX: Float, screenY: Float, panX: Float, panY: Float,
    scale: Float, viewW: Float, viewH: Float,
): Offset = Offset(
    (screenX - ((viewW - PAGE_W * scale) / 2f + panX)) / scale,
    (screenY - ((viewH - PAGE_H * scale) / 2f + panY)) / scale,
)

/** Live state of a stroke being drawn. */
class Drawing {
    var stroke: Stroke? = null
    var filterX = OneEuroFilter()
    var filterY = OneEuroFilter()
    var lastT = 0L
    var lastX = 0f
    var lastY = 0f
    var lasso: MutableList<Offset> = mutableListOf()
    var shapeStart: InkPoint? = null
    var dragFrom: Offset? = null
    var downAt: Offset? = null
    var stylus = false
    var pressure = 0f
    var moved: Float = 0f
    var active = false
    var palmGuardUntil = 0L
    /** The one pointer that owns the stroke in progress; every other contact is ignored. */
    var activePointerId = -1
    /** When this stroke started: the first 120 ms are provisional and two fingers beat ink. */
    var strokeStartAt = 0L
    /** Last time a real stylus was seen, so Strict mode can call later fingers palms. */
    var stylusSeenAt = 0L
    /** True while two fingers are on the glass: the sheet moves instead of being drawn on. */
    var gesture = false
    var startDist = 1f
    var startZoom = 1f
    var startMid = Offset.Zero
    var startPanX = 0f
    var startPanY = 0f
    /** True while one finger is dragging the desk around the sheet. */
    var panning = false
    var lastPan = Offset.Zero
    /** Where the eraser is touching, in page units, for the live circle cursor. */
    var eraserAt: Offset? = null
    /** Distance covered by the stroke in progress, so the pen can taper where it lands. */
    var travel = 0f
    /** A drag that started inside the lasso box moves the selection instead of drawing a new one. */
    var moving = false
    var moveLast: Offset? = null
}

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
@Composable
fun PageCanvas(
    state: AppState,
    pdf: Bitmap?,
    onRequestText: (Offset, Boolean) -> Unit,
    onRequestImage: (Offset) -> Unit,
    onRequestEditText: (Long) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val page = state.page ?: return
    val drawing = remember { Drawing() }
    var version by remember { mutableStateOf(0) }
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    var transform by remember { mutableStateOf(PageTransform(1f, Offset.Zero)) }
    var sizePx by remember { mutableStateOf(Size.Zero) }

    // The page is drawn inside this box and never outside it: a zoomed or panned sheet cannot paint
    // over the toolbar or the page strip, which are drawn before it in the screen.
    Box(modifier.background(Color(0xFFEDEFF3)).clipToBounds()) {
        Canvas(
            Modifier.fillMaxSize()
                .clipToBounds()
                .onSizeChanged { sz ->
                    state.viewW = sz.width.toFloat()
                    state.viewH = sz.height.toFloat()
                    state.fitPageScale = min(
                        (sz.width - SHEET_PAD * 2f) / PAGE_W,
                        (sz.height - SHEET_PAD * 2f) / PAGE_H,
                    )
                    // A new window size is a new desk: the sheet is put back inside it straight away,
                    // so a rotation or a split screen cannot leave it off the edge.
                    state.clampPan()
                }
                .pointerInteropFilter { ev -> handleTouch(ev, state, page, drawing, transform, onRequestText, onRequestImage, onRequestEditText) { version++ } },
        ) {
            val fitScale = min(
                (size.width - SHEET_PAD * 2f) / PAGE_W,
                (size.height - SHEET_PAD * 2f) / PAGE_H,
            )
            val scale = fitScale * state.zoom
            val pan = clampPanToViewport(state.panX, state.panY, scale, size.width, size.height)
            val origin = Offset(
                (size.width - PAGE_W * scale) / 2f + pan.x,
                (size.height - PAGE_H * scale) / 2f + pan.y,
            )
            if (transform.scale != scale || transform.origin != origin) {
                transform = PageTransform(scale, origin)
                sizePx = size
            }
            // Paper with a soft edge, like a sheet on a desk. The shadow needs the native canvas;
            // everything on the page is drawn by the shared renderer.
            drawIntoCanvas { c ->
                val native = c.nativeCanvas
                native.save()
                native.translate(origin.x, origin.y)
                native.scale(scale, scale)
                native.drawRect(
                    0f, 0f, PAGE_W, PAGE_H,
                    android.graphics.Paint().apply { color = Palette.Page.toArgb(); setShadowLayer(8f / scale, 0f, 2f / scale, 0x33000000) },
                )
                native.restore()
            }
            withTransform({
                translate(origin.x, origin.y)
                scale(scale, scale, pivot = Offset.Zero)
                // Nothing may land outside the sheet: ink, tape and the in-progress stroke are all
                // clipped to the page rectangle instead of spilling onto the desk around it.
                clipRect(0f, 0f, PAGE_W, PAGE_H)
            }) {
                drawInkPage(
                    page,
                    pdf = pdf?.asImageBitmap(),
                    visible = { state.layerVisible[it] ?: true },
                    alphaOf = { state.layerAlpha[it] ?: 1f },
                    showTapes = true,
                    selection = state.selection,
                    measurer = textMeasurer,
                )
                // The stroke in progress, drawn on top of the committed ones.
                drawing.stroke?.let { s -> drawLiveStroke(s) }
                if (drawing.lasso.size > 1) {
                    val p = Path()
                    p.moveTo(drawing.lasso[0].x, drawing.lasso[0].y)
                    for (i in 1 until drawing.lasso.size) p.lineTo(drawing.lasso[i].x, drawing.lasso[i].y)
                    p.close()
                    drawPath(
                        p, Palette.Accent,
                        style = StrokeStyle(
                            width = 1.6f / scale,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f / scale, 4f / scale), 0f),
                        ),
                    )
                }
            }
            // The eraser's own size, drawn where the finger is: the ring is the area it cuts.
            drawIntoCanvas { c ->
                val native = c.nativeCanvas
                drawing.eraserAt?.let { at ->
                    val ring = transform.toScreen(at)
                    val rr = state.eraserRadiusMm * UNITS_PER_MM * transform.scale
                    native.drawCircle(
                        ring.x, ring.y, rr,
                        android.graphics.Paint().apply {
                            style = android.graphics.Paint.Style.STROKE
                            strokeWidth = 1.5f
                            color = Palette.Accent.toArgb()
                        },
                    )
                }
            }
            // keep the compiler from removing the version read: it drives recomposition after a stroke.
            // state.paint is the same idea for changes that do not come from a touch, like new paper.
            if (version < 0 || state.paint < 0) drawRect(Color.Transparent, size = Size(1f, 1f))
        }
    }
}

private fun handleTouch(
    ev: MotionEvent,
    state: AppState,
    page: Page,
    drawing: Drawing,
    transform: PageTransform,
    onRequestText: (Offset, Boolean) -> Unit,
    onRequestImage: (Offset) -> Unit,
    onRequestEditText: (Long) -> Unit,
    bump: () -> Unit,
): Boolean {
    // While a stroke is in progress its own pointer wins: a palm landing beside it must not move
    // the ink. ACTION_MOVE reports index 0, which may well be the palm.
    val lockedIdx = if (drawing.activePointerId >= 0) ev.findPointerIndex(drawing.activePointerId) else -1
    val idx = if (ev.actionMasked == MotionEvent.ACTION_MOVE && lockedIdx >= 0) lockedIdx else ev.actionIndex
    val now = System.currentTimeMillis()
    val screen = Offset(ev.getX(idx), ev.getY(idx))
    val pagePt = transform.toPage(screen)
    val layer = if (state.tool == Tool.Highlighter) LayerId.Ink else LayerId.Ink
    val locked = state.layerLocked[layer] == true

    when (ev.actionMasked) {
        MotionEvent.ACTION_POINTER_DOWN -> {
            // Two contacts inside the first 120 ms are a pinch, not ink: the stroke is provisional
            // until then, so it is dropped without leaving a mark. A contact that lands after that
            // window is a palm and is ignored, which keeps a late palm from cutting the line.
            val provisional = drawing.active && now - drawing.strokeStartAt < PROVISIONAL_MS
            if (ev.pointerCount >= 2 && (provisional || !drawing.active)) {
                drawing.gesture = true
                drawing.stroke = null
                drawing.active = false
                drawing.lasso = mutableListOf()
                drawing.dragFrom = null
                drawing.startDist = pointerSpacing(ev)
                drawing.startZoom = state.zoom
                drawing.startMid = pointerMid(ev)
                drawing.startPanX = state.panX
                drawing.startPanY = state.panY
                drawing.activePointerId = -1
            }
            bump()
            return true
        }

        MotionEvent.ACTION_POINTER_UP -> {
            if (ev.pointerCount <= 2) drawing.gesture = false
            return true
        }

        MotionEvent.ACTION_DOWN -> {
            if (now < drawing.palmGuardUntil) return true
            // Touching the sheet puts the tool's options away; the tool itself stays selected.
            if (state.openPopover != null) state.closePopover()
            // The hand tool moves the sheet from anywhere, paper or desk, and never draws.
            if (state.tool == Tool.Hand) {
                drawing.panning = true
                drawing.lastPan = screen
                drawing.active = false
                return true
            }
            // A touch beside the sheet is not drawing: one finger there drags the desk around.
            if (pagePt.x < 0f || pagePt.y < 0f || pagePt.x > PAGE_W || pagePt.y > PAGE_H) {
                drawing.panning = true
                drawing.lastPan = screen
                drawing.active = false
                return true
            }
            // Zoomed in, a finger drags the sheet. The pen still draws: a stylus is exact, and on a
            // capacitive pen the tip is small where a finger's contact patch is not.
            val zoomedIn = state.scale * PAGE_W > state.viewW + 1f || state.scale * PAGE_H > state.viewH + 1f
            if (zoomedIn && ev.getToolType(idx) != MotionEvent.TOOL_TYPE_STYLUS && ev.getSize(idx) > FINGER_PAN_SIZE) {
                drawing.panning = true
                drawing.lastPan = screen
                drawing.active = false
                return true
            }
            // Hardware that reports a stylus gets exact rejection; a capacitive pen reports as a
            // finger, so the contact patch and the screen edges decide instead.
            val stylus = ev.getToolType(idx) == MotionEvent.TOOL_TYPE_STYLUS
            if (stylus) drawing.stylusSeenAt = now
            drawing.stylus = stylus
            drawing.pressure = ev.getPressure(idx)
            val mode = state.palmSensitivity
            if (mode == PalmSensitivity.StylusOnly && !stylus) {
                drawing.palmGuardUntil = now + 200
                return true
            }
            if (!stylus) {
                val screenW = transform.origin.x * 2 + PAGE_W * transform.scale
                val edge = if (mode == PalmSensitivity.Strict) 0.04f else 0.03f
                val nearEdge = screen.x < screenW * edge || screen.x > screenW * (1f - edge)
                val tooBig = ev.getSize(idx) > (if (mode == PalmSensitivity.Strict) PALM_SIZE_STRICT else PALM_SIZE)
                // Strict also treats any finger as a palm for a moment after the pen was used.
                val afterPen = mode == PalmSensitivity.Strict && now - drawing.stylusSeenAt < 1000
                if (tooBig || nearEdge || afterPen) {
                    drawing.palmGuardUntil = now + 220
                    return true
                }
            }
            drawing.activePointerId = ev.getPointerId(idx)
            drawing.strokeStartAt = now
            drawing.active = true
            drawing.downAt = pagePt
            drawing.moved = 0f
            when (state.tool) {
                Tool.Pen, Tool.Highlighter -> {
                    if (locked) return true
                    state.snapshot()
                    drawing.filterX = OneEuroFilter(minCutoff = 6.0 - 5.4 * state.smoothing)
                    drawing.filterY = OneEuroFilter(minCutoff = 6.0 - 5.4 * state.smoothing)
                    drawing.lastT = now; drawing.lastX = pagePt.x; drawing.lastY = pagePt.y
                    drawing.travel = 0f
                    val s = Stroke(
                        id = now, tool = state.tool, pen = state.pen,
                        colorArgb = if (state.tool == Tool.Highlighter) state.color.copy(alpha = 1f).toArgb() else state.color.toArgb(),
                        alpha = if (state.tool == Tool.Highlighter) 0.38f else 1f,
                        baseWidth = (if (state.tool == Tool.Highlighter) (state.widthMm * 5f) else state.widthMm) * UNITS_PER_MM,
                    )
                    s.points.add(InkPoint(pagePt.x, pagePt.y, now, s.baseWidth))
                    drawing.stroke = s
                }
                Tool.Eraser -> {
                    drawing.eraserAt = pagePt
                    if (!locked) { state.snapshot(); eraseAt(state, page, pagePt) }
                }
                Tool.Lasso -> {
                    // Inside the box a drag moves what is already selected; outside it the drag is
                    // a new lasso. Without this the only way to place a selection was to draw it
                    // again from scratch.
                    val box = selectionBounds(page, state.selection)
                    val inside = box != null &&
                        pagePt.x >= box[0] - LASSO_GRAB && pagePt.x <= box[2] + LASSO_GRAB &&
                        pagePt.y >= box[1] - LASSO_GRAB && pagePt.y <= box[3] + LASSO_GRAB
                    if (inside) {
                        state.snapshot()
                        drawing.moving = true
                        drawing.moveLast = pagePt
                        drawing.lasso = mutableListOf()
                    } else {
                        drawing.lasso = mutableListOf(pagePt)
                        state.selection = emptySet()
                    }
                }
                Tool.Shape -> {
                    if (locked) return true
                    state.snapshot()
                    drawing.shapeStart = InkPoint(pagePt.x, pagePt.y, now, state.widthMm * UNITS_PER_MM)
                    drawing.stroke = Stroke(
                        id = now, tool = Tool.Pen, pen = state.pen, colorArgb = state.color.toArgb(),
                        alpha = 1f, baseWidth = state.widthMm * UNITS_PER_MM,
                    )
                    drawing.stroke?.points?.add(InkPoint(pagePt.x, pagePt.y, now, state.widthMm * UNITS_PER_MM))
                }
                Tool.Text, Tool.Sticky -> Unit
                Tool.Image, Tool.Hand -> Unit
                Tool.Tape -> {
                    if (!locked) {
                        val hit = page.tapes.firstOrNull { pagePt.x in it.x..(it.x + it.w) && pagePt.y in it.y..(it.y + it.h) }
                        if (hit != null) { hit.revealed = !hit.revealed; bump() }
                        else { state.snapshot(); drawing.dragFrom = pagePt }
                    }
                }
            }
            bump()
            return true
        }

        MotionEvent.ACTION_MOVE -> {
            if (drawing.panning && ev.pointerCount == 1) {
                state.panX += screen.x - drawing.lastPan.x
                state.panY += screen.y - drawing.lastPan.y
                drawing.lastPan = screen
                state.clampPan()
                bump()
                return true
            }
            if (drawing.gesture && ev.pointerCount >= 2) {
                val d = pointerSpacing(ev)
                val m = pointerMid(ev)
                if (!state.zoomLocked && drawing.startDist > 1f && state.fitPageScale > 0f) {
                    // The page point that was between the fingers is where the fingers still are.
                    val before = state.fitPageScale * drawing.startZoom
                    val held = pageAtScreen(
                        drawing.startMid.x, drawing.startMid.y, drawing.startPanX, drawing.startPanY,
                        before, state.viewW, state.viewH,
                    )
                    state.setZoomMultiplier(drawing.startZoom * (d / drawing.startDist))
                    val pan = panForFocalPoint(held.x, held.y, m.x, m.y, state.scale, state.viewW, state.viewH)
                    state.panX = pan.x
                    state.panY = pan.y
                } else {
                    state.panX = drawing.startPanX + (m.x - drawing.startMid.x)
                    state.panY = drawing.startPanY + (m.y - drawing.startMid.y)
                }
                // Whatever the gesture asked for, the sheet stays on the desk.
                state.clampPan()
                bump()
                return true
            }
            if (!drawing.active) return true
            drawing.moved += hypot(pagePt.x - (drawing.downAt?.x ?: pagePt.x), pagePt.y - (drawing.downAt?.y ?: pagePt.y))
            drawing.downAt = pagePt
            val s = drawing.stroke
            if (s != null) {
                // Batched historical samples: a 60 Hz screen still delivers the full path.
                for (h in 0 until ev.historySize) {
                    val hp = transform.toPage(Offset(ev.getHistoricalX(idx, h), ev.getHistoricalY(idx, h)))
                    addSample(s, hp, ev.getHistoricalEventTime(h), state, drawing)
                }
                drawing.pressure = ev.getPressure(idx)
                addSample(s, pagePt, now, state, drawing)
                bump()
            } else if (state.tool == Tool.Eraser) {
                drawing.eraserAt = pagePt
                if (state.layerLocked[LayerId.Ink] != true) { eraseAt(state, page, pagePt); bump() }
            } else if (state.tool == Tool.Lasso) {
                val last = drawing.moveLast
                if (drawing.moving && last != null) {
                    moveSelection(page, state.selection, pagePt.x - last.x, pagePt.y - last.y)
                    drawing.moveLast = pagePt
                } else {
                    drawing.lasso.add(pagePt)
                }
                bump()
            } else if (state.tool == Tool.Tape && drawing.dragFrom != null) {
                bump()
            }
            return true
        }

        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
            // A palm lifting while the pen is still down is not the end of the stroke.
            if (ev.actionMasked == MotionEvent.ACTION_UP && drawing.activePointerId >= 0 &&
                ev.getPointerId(ev.actionIndex) != drawing.activePointerId
            ) return true
            if (drawing.gesture) {
                drawing.gesture = false
                drawing.active = false
                drawing.stroke = null
                bump()
                return true
            }
            if (drawing.panning) {
                drawing.panning = false
                drawing.active = false
                bump()
                return true
            }
            if (drawing.moving) {
                drawing.moving = false
                drawing.moveLast = null
                state.commit()
                bump()
                drawing.active = false
                drawing.activePointerId = -1
                return true
            }
            val s = drawing.stroke
            if (s != null) {
                if (state.tool == Tool.Shape && drawing.shapeStart != null) {
                    val start = drawing.shapeStart!!
                    val end = InkPoint(pagePt.x, pagePt.y, now, start.w)
                    val kind = state.shape
                    s.points.clear()
                    s.points.addAll(Ink.perfect(kind, start, end))
                    page.strokes.add(s)
                } else {
                    Ink.simplify(s.points)
                    Ink.taperEnd(s)
                    if (s.points.size >= 2) page.strokes.add(s)
                }
                state.commit()
                drawing.stroke = null
            } else if (state.tool == Tool.Lasso && drawing.lasso.size > 3) {
                val poly = drawing.lasso.toList()
                state.selection = page.strokes.filter { it.insidePolygon(poly) }.map { it.id }.toSet()
                drawing.lasso = mutableListOf()
            } else if (state.tool == Tool.Tape && drawing.dragFrom != null) {
                val a = drawing.dragFrom!!
                val x = min(a.x, pagePt.x); val y = min(a.y, pagePt.y)
                val w = kotlin.math.abs(pagePt.x - a.x); val h = kotlin.math.abs(pagePt.y - a.y)
                if (w > 20f && h > 12f) {
                    page.tapes.add(TapeItem(now, x, y, w, h))
                    state.commit()
                }
                drawing.dragFrom = null
            }
            val wasTap = s == null && drawing.moved < 8f && drawing.lasso.isEmpty() && drawing.dragFrom == null
            if (wasTap && state.tool == Tool.Image) onRequestImage(pagePt)
            if (wasTap && (state.tool == Tool.Text || state.tool == Tool.Sticky)) {
                // Tapping a note that is already there opens it for editing; tapping empty paper
                // makes a new one. Only a note of the same kind counts, so the text tool never
                // opens a sticky by accident.
                val wantSticky = state.tool == Tool.Sticky
                val hit = hitText(page, pagePt.x, pagePt.y)
                if (hit != null && hit.sticky == wantSticky) onRequestEditText(hit.id)
                else onRequestText(pagePt, wantSticky)
            }
            drawing.shapeStart = null
            drawing.active = false
            drawing.activePointerId = -1
            drawing.eraserAt = null
            bump()
            return true
        }
    }
    return false
}

/** How far outside the lasso box a touch still counts as grabbing the selection. */
private const val LASSO_GRAB = 12f

private const val PALM_SIZE = 0.22f

/** Bigger than a pen tip, smaller than a palm: a finger that drags the sheet while zoomed in. */
private const val FINGER_PAN_SIZE = 0.15f

/** The same measure with less slack, for Strict mode. */
private const val PALM_SIZE_STRICT = 0.13f

/** A stroke is provisional for this long: two contacts inside it mean a pinch, not a line. */
private const val PROVISIONAL_MS = 120L

private fun addSample(s: Stroke, p: Offset, t: Long, state: AppState, drawing: Drawing) {
    val fx = drawing.filterX.filter(p.x.toDouble(), t).toFloat()
    val fy = drawing.filterY.filter(p.y.toDouble(), t).toFloat()
    val dt = (t - drawing.lastT).coerceAtLeast(1L).toFloat()
    val dx = fx - drawing.lastX
    val dy = fy - drawing.lastY
    val dist = hypot(dx, dy)
    val speed = dist / dt
    // Which way the hand is going decides a calligraphy nib's width, so it is measured here.
    val dir = kotlin.math.atan2(dy, dx)
    // Real pressure when the hardware sends it; speed-based width when it does not.
    val press = if (state.pressure && drawing.stylus && drawing.pressure > 0f) drawing.pressure else 0f
    val w = Ink.widthFor(state.pen, s.baseWidth, speed, press, dir, drawing.travel)
    drawing.travel += dist
    s.points.add(InkPoint(fx, fy, t, w))
    drawing.lastT = t; drawing.lastX = fx; drawing.lastY = fy
}

private fun eraseAt(state: AppState, page: Page, p: Offset) {
    val radius = state.eraserRadiusMm * UNITS_PER_MM
    when (state.eraser) {
        EraserMode.Stroke -> page.strokes.removeAll { s ->
            (state.tool != Tool.Eraser || true) && s.hit(p.x, p.y, radius)
        }
        EraserMode.HighlighterOnly -> page.strokes.removeAll { s -> s.tool == Tool.Highlighter && s.hit(p.x, p.y, radius) }
        EraserMode.Pixel -> {
            var touched = false
            val rebuilt = ArrayList<Stroke>(page.strokes.size + 4)
            for (s in page.strokes) {
                if (!s.hit(p.x, p.y, radius)) { rebuilt.add(s); continue }
                touched = true
                rebuilt.addAll(Ink.splitByEraserCircle(s, p.x, p.y, radius))
            }
            if (touched) {
                page.strokes.clear()
                page.strokes.addAll(rebuilt)
            }
        }
    }
    state.commit()
}

/** Distance between the first two fingers, for the pinch scale. */
private fun pointerSpacing(ev: MotionEvent): Float {
    if (ev.pointerCount < 2) return 1f
    return hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1)).coerceAtLeast(1f)
}

/** Midpoint between the first two fingers, for dragging the sheet. */
private fun pointerMid(ev: MotionEvent): Offset =
    if (ev.pointerCount < 2) Offset(ev.getX(0), ev.getY(0))
    else Offset((ev.getX(0) + ev.getX(1)) / 2f, (ev.getY(0) + ev.getY(1)) / 2f)
