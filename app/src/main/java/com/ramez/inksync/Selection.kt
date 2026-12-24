package com.ramez.inksync

/**
 * The box around the selected strokes, in page units: left, top, right, bottom.
 *
 * The lasso uses it for two things: a drag that starts inside the box moves what is selected, and a
 * drag that starts outside it draws a new lasso. Null when nothing is selected.
 */
fun selectionBounds(page: Page, ids: Set<Long>): FloatArray? {
    var x0 = Float.MAX_VALUE
    var y0 = Float.MAX_VALUE
    var x1 = -Float.MAX_VALUE
    var y1 = -Float.MAX_VALUE
    var any = false
    for (s in page.strokes) {
        if (s.id !in ids) continue
        for (p in s.points) {
            any = true
            if (p.x < x0) x0 = p.x
            if (p.x > x1) x1 = p.x
            if (p.y < y0) y0 = p.y
            if (p.y > y1) y1 = p.y
        }
    }
    return if (any) floatArrayOf(x0, y0, x1, y1) else null
}

/** Move every selected stroke by a page-unit offset. */
fun moveSelection(page: Page, ids: Set<Long>, dx: Float, dy: Float) {
    for (s in page.strokes) {
        if (s.id !in ids) continue
        for (p in s.points) {
            p.x += dx
            p.y += dy
        }
    }
}

/**
 * Copy the selected strokes, shifted so the copy is not hidden under the original, and return the
 * ids of the copies so the caller can select them. [nextId] supplies fresh stroke ids.
 */
fun duplicateSelection(page: Page, ids: Set<Long>, dx: Float, dy: Float, nextId: () -> Long): Set<Long> {
    val copies = page.strokes.filter { it.id in ids }.map { s ->
        val c = Stroke(nextId(), s.tool, s.pen, s.colorArgb, s.alpha, s.baseWidth, s.layer, shape = s.shape)
        for (p in s.points) c.points.add(InkPoint(p.x + dx, p.y + dy, p.t, p.w))
        c
    }
    page.strokes.addAll(copies)
    return copies.map { it.id }.toSet()
}
