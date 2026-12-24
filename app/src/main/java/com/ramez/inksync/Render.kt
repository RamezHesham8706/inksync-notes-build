package com.ramez.inksync

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas as ComposeCanvas
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.max

/**
 * The Android side of the page renderer.
 *
 * The page itself (paper, ink, tape, images, selection) is drawn by the shared engine in
 * [drawInkPage]. This file only adds what still needs a platform today: text, which is drawn with the
 * Android canvas, and the pixel buffers a thumbnail or an export needs.
 */

private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
}
private val stickyPaint = Paint(Paint.ANTI_ALIAS_FLAG)

/** One page drawn into a [w] x [h] image, through the same renderer the screen uses. */
fun pageImage(page: Page, pdf: Bitmap?, w: Int, h: Int, withText: Boolean = true): ImageBitmap {
    val img = ImageBitmap(w, h)
    CanvasDrawScope().draw(
        Density(1f),
        LayoutDirection.Ltr,
        ComposeCanvas(img),
        Size(w.toFloat(), h.toFloat()),
    ) {
        scale(w / PAGE_W, h / PAGE_H, pivot = Offset.Zero) {
            drawInkPage(
                page,
                pdf = pdf?.asImageBitmap(),
                showTapes = true,
                drawTexts = if (withText) {
                    { drawPageTexts(page, { true }, { 1f }) }
                } else {
                    {}
                },
            )
        }
    }
    return img
}

object Render {

    fun pageBitmap(page: Page, pdf: Bitmap?, scale: Float = 2f, withText: Boolean = true): Bitmap =
        pageImage(page, pdf, (PAGE_W * scale).toInt(), (PAGE_H * scale).toInt(), withText).asAndroidBitmap()

    fun thumbOf(page: Page, pdf: Bitmap?, w: Int, h: Int): Bitmap =
        pageImage(page, pdf, w, h).asAndroidBitmap()
}

/**
 * Text for one page, drawn on an Android canvas at the same baselines the page has always used.
 * [visible] and [alphaOf] are the layer switches; [textAlpha] fades the whole text pass.
 */
fun drawPageTextsOn(
    native: Canvas,
    page: Page,
    visible: (LayerId) -> Boolean,
    alphaOf: (LayerId) -> Float,
    textAlpha: Float = 1f,
) {
    val inkAlpha = alphaOf(LayerId.Ink)
    val annAlpha = alphaOf(LayerId.Annotation)
    for (t in page.texts) {
        if (!visible(t.layer)) continue
        val size = t.sizeSp * 1.6f
        textPaint.color = Palette.inkOnPaper(t.colorArgb)
        textPaint.textSize = size
        textPaint.alpha =
            (((if (t.layer == LayerId.Ink) inkAlpha else annAlpha) * textAlpha) * 255).toInt().coerceIn(0, 255)
        if (t.sticky) {
            val lines = t.text.split("\n")
            val wBox = 210f
            val hBox = max(70f, lines.size * size * 1.5f + 28f)
            stickyPaint.color = Palette.Sticky.toArgb()
            native.drawRoundRect(android.graphics.RectF(t.x, t.y, t.x + wBox, t.y + hBox), 10f, 10f, stickyPaint)
            var y = t.y + size + 14f
            for (line in lines) {
                native.drawText(line, t.x + 12f, y, textPaint)
                y += size * 1.5f
            }
        } else {
            val lines = t.text.split("\n")
            var y = t.y + size
            for (line in lines) {
                native.drawText(line, t.x, y, textPaint)
                y += size * 1.35f
            }
        }
    }
}

/** The same text pass, from inside a DrawScope, so the screen keeps text at its place in the z-order. */
fun DrawScope.drawPageTexts(
    page: Page,
    visible: (LayerId) -> Boolean,
    alphaOf: (LayerId) -> Float,
    textAlpha: Float = 1f,
) {
    drawIntoCanvas { c -> drawPageTextsOn(c.nativeCanvas, page, visible, alphaOf, textAlpha) }
}
