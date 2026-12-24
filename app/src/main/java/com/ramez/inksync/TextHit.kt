package com.ramez.inksync

import kotlin.math.max

/**
 * Where a text box or a sticky note sits on the page, in page units.
 *
 * The renderer lays text out with a real text measurer, which a touch handler does not have, so this
 * works from an average character width instead. It is deliberately a little generous: a tap just
 * beside a note should still open it, while a tap well away from every note must stay empty paper.
 */
data class TextHitBox(val left: Float, val top: Float, val right: Float, val bottom: Float)

fun textHitBox(t: TextItem): TextHitBox {
    val size = t.sizeSp * 1.6f
    val charW = size * 0.52f
    val pad = 8f
    return if (t.sticky) {
        // A sticky note is a fixed 210-unit card and its text wraps inside it, so the card's own
        // height follows how many wrapped rows the text needs, never less than the empty card.
        val inner = 210f - 24f
        val perLine = (inner / charW).toInt().coerceAtLeast(1)
        val rows = t.text.split("\n").sumOf { max(1, (it.length + perLine - 1) / perLine) }
        val hBox = max(70f, rows * size * 1.35f + 28f)
        TextHitBox(t.x - pad, t.y - pad, t.x + 210f + pad, t.y + hBox + pad)
    } else {
        val widest = t.text.split("\n").maxOfOrNull { it.length } ?: 0
        val w = max(60f, widest * charW)
        val lines = t.text.split("\n").size
        TextHitBox(t.x - pad, t.y - pad, t.x + w + pad, t.y + lines * size * 1.35f + pad)
    }
}

/** The note under a tap, topmost first, or null when the tap landed on empty paper. */
fun hitText(page: Page, x: Float, y: Float): TextItem? =
    page.texts.lastOrNull { t ->
        val b = textHitBox(t)
        x >= b.left && x <= b.right && y >= b.top && y <= b.bottom
    }
