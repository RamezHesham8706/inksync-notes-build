package com.ramez.inksync

/**
 * Page-level operations the tablet could not do at all: copy a page, and move a page within the
 * notebook. Both return the index the page ends up at so the caller can show it.
 *
 * A copy gets fresh ids for every stroke, note, tape and image. Sharing ids would make the undo
 * stack and the lasso selection act on both pages at once.
 */
fun copyPage(source: Page, nextId: () -> Long): Page {
    val copy = Page(nextId(), source.template, pdfPage = source.pdfPage)
    copy.audioPath = source.audioPath
    for (s in source.strokes) {
        val c = Stroke(nextId(), s.tool, s.pen, s.colorArgb, s.alpha, s.baseWidth, s.layer, shape = s.shape)
        for (p in s.points) c.points.add(InkPoint(p.x, p.y, p.t, p.w))
        copy.strokes.add(c)
    }
    for (t in source.texts) {
        copy.texts.add(TextItem(nextId(), t.x, t.y, t.text, t.sizeSp, t.colorArgb, t.layer, t.sticky))
    }
    for (t in source.tapes) {
        copy.tapes.add(TapeItem(nextId(), t.x, t.y, t.w, t.h, t.revealed))
    }
    for (i in source.images) {
        copy.images.add(ImageItem(nextId(), i.path, i.x, i.y, i.w, i.h))
    }
    return copy
}

/** Put a copy of page [index] right after it, and return the copy's index. */
fun duplicatePage(nb: Notebook, index: Int, nextId: () -> Long): Int {
    if (index !in nb.pages.indices) return index
    val copy = copyPage(nb.pages[index], nextId)
    nb.pages.add(index + 1, copy)
    return index + 1
}

/** Move the page at [from] to [to], and return where it landed. */
fun movePage(nb: Notebook, from: Int, to: Int): Int {
    if (from !in nb.pages.indices) return from
    val target = to.coerceIn(0, nb.pages.size - 1)
    if (target == from) return from
    val p = nb.pages.removeAt(from)
    nb.pages.add(target, p)
    return target
}

/** Remove the page at [index] and return the index that should be shown next. */
fun deletePageAt(nb: Notebook, index: Int): Int {
    if (nb.pages.size <= 1) return index
    if (index !in nb.pages.indices) return index
    nb.pages.removeAt(index)
    return index.coerceAtMost(nb.pages.size - 1)
}
