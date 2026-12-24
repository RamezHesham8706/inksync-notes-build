package com.ramez.inksync

import android.net.Uri
import java.io.File
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke as DStroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import kotlin.math.sin
import org.json.JSONObject

/**
 * Everything the two screens share: the notebook list, the open notebook, the current tool and its
 * settings, layer state, and the undo history.
 */
/** Tools that carry options worth a popover; the rest are a single tap and nothing to adjust. */
val Tool.hasOptions: Boolean
    get() = this == Tool.Pen || this == Tool.Highlighter || this == Tool.Eraser || this == Tool.Shape

class AppState(val store: NotebookStore) {

    var notebooks by mutableStateOf<List<Notebook>>(emptyList())
        private set
    var open by mutableStateOf<Notebook?>(null)
    var pageIndex by mutableStateOf(0)

    var tool by mutableStateOf(Tool.Pen)
    private var penField by mutableStateOf(PenType.Fountain)

    /**
     * The pen in hand. Each pen type keeps its own thickness, colour and smoothing, so switching
     * from a fine fountain pen to a wide brush and back does not have to be set up again.
     */
    var pen: PenType
        get() = penField
        set(value) {
            if (value == penField) return
            rememberPenSettings(penField)
            penField = value
            val kept = penSettings[value]
            if (kept != null) {
                widthField = kept.widthMm
                colorField = Color(kept.colorArgb)
                smoothingField = kept.smoothing
            }
            flushPenSettings()
        }
    var eraser by mutableStateOf(EraserMode.Pixel)
    /** Eraser radius in millimetres, so the ring on screen and the cut in the ink are one number. */
    var eraserRadiusMm by mutableStateOf(2.5f)
    private var colorField by mutableStateOf(Palette.InkDefault)
    private var widthField by mutableStateOf(0.5f)
    private var smoothingField by mutableStateOf(0.85f)

    /** Set when a pen setting changed and has not been written to the settings file yet. */
    private var penDirty = false

    var color: Color
        get() = colorField
        set(value) { colorField = value; penDirty = true }
    var widthMm: Float
        get() = widthField
        set(value) { widthField = value; penDirty = true }
    var smoothing: Float
        get() = smoothingField
        set(value) { smoothingField = value; penDirty = true }
    var pressure by mutableStateOf(true)
    /** Default Standard: his pen is capacitive, so a real stylus-only mode would block him. */
    var palmSensitivity by mutableStateOf(PalmSensitivity.Standard)
    var shape by mutableStateOf(ShapeKind.Rectangle)

    /** Zoom as a multiple of fit-to-page; [scale] turns it into real pixels per page unit. */
    var zoom by mutableStateOf(1f)
    /** How far the sheet has been dragged from centre, in pixels, once it is bigger than the screen. */
    var panX by mutableStateOf(0f)
    var panY by mutableStateOf(0f)
    /** The canvas reports its size and its fit scale, so the zoom controls can use real percentages. */
    var viewW by mutableStateOf(0f)
    var viewH by mutableStateOf(0f)
    var fitPageScale by mutableStateOf(0f)
    /** While locked, the pinch gesture and the +/- buttons leave the zoom alone; panning still works. */
    var zoomLocked by mutableStateOf(false)
    var showZoomMenu by mutableStateOf(false)

    /** Pixels per page unit, as drawn on screen. */
    val scale: Float get() = if (fitPageScale > 0f) fitPageScale * zoom else 1f
    /** What the zoom button reads, against the page's real size. */
    val zoomPercent: Int get() = (scale * 100f).roundToInt()

    private val minScale: Float get() = if (fitPageScale in 0.01f..0.35f) fitPageScale else 0.35f
    private val maxScale: Float get() = 4f

    /** Sets an exact zoom, in page units to screen pixels, and keeps the sheet inside its desk. */
    fun setScale(target: Float) {
        if (fitPageScale <= 0f) return
        zoom = target.coerceIn(minScale, maxScale) / fitPageScale
        clampPan()
    }

    /** Used by the pinch gesture: a multiplier of fit-to-page, kept inside the allowed zoom. */
    fun setZoomMultiplier(z: Float) {
        if (fitPageScale <= 0f) {
            zoom = z
            clampPan()
            return
        }
        zoom = z.coerceIn(minScale / fitPageScale, maxScale / fitPageScale)
        clampPan()
    }

    fun zoomStep(up: Boolean) {
        if (zoomLocked) return
        setScale(if (up) scale * 1.15f else scale / 1.15f)
    }

    /** The whole sheet inside the window, centred. */
    fun fitToPage() {
        zoom = 1f
        panX = 0f
        panY = 0f
        clampPan()
    }

    /** The sheet as wide as the window, scrolled to its top. */
    fun fitToWidth() {
        if (fitPageScale <= 0f || viewW <= 0f) return
        val s = ((viewW - DESK_MARGIN * 2f) / PAGE_W).coerceIn(minScale, maxScale)
        zoom = s / fitPageScale
        panX = 0f
        panY = DESK_MARGIN - (viewH - PAGE_H * s) / 2f
        clampPan()
    }

    /** The page at its own size: one page unit to one screen pixel. */
    fun actualSize() {
        setScale(1f)
    }

    /** Keeps the sheet inside the desk margin, or gently centred when it is smaller than the window. */
    fun clampPan() {
        if (viewW <= 0f || viewH <= 0f || fitPageScale <= 0f) return
        val clamped = clampPanToViewport(panX, panY, scale, viewW, viewH)
        panX = clamped.x
        panY = clamped.y
    }

    /** Back to the whole page, centred. */
    fun resetView() {
        fitToPage()
    }

    /**
     * A tap on the tool row. A new tool is picked and its options open with it; tapping the tool
     * already in hand opens or closes its options and never changes what the pen does.
     */
    fun toolTapped(t: Tool) {
        if (tool == t) {
            openPopover = if (openPopover == t || !t.hasOptions) null else t
        } else {
            tool = t
            openPopover = if (t.hasOptions) t else null
        }
        selection = emptySet()
    }

    /** The × on a popover, or a touch on the sheet: the options go, the tool stays. */
    fun closePopover() {
        openPopover = null
    }
    var showLayers by mutableStateOf(false)
    /** Bumped when something changes that the canvas has to redraw without a touch (the paper under a page). */
    var paint by mutableStateOf(0)
    /** Which tool's options are open. Kept apart from [tool] so closing the panel leaves the tool in hand. */
    var openPopover by mutableStateOf<Tool?>(null)
    var showCards by mutableStateOf(false)
    var studyOpen by mutableStateOf(false)
    var studyIds by mutableStateOf<List<Long>>(emptyList())
    var studyIndex by mutableStateOf(0)
    var studyRevealed by mutableStateOf(false)
    var selection by mutableStateOf<Set<Long>>(emptySet())
    var query by mutableStateOf("")
    var folders by mutableStateOf<List<Folder>>(emptyList())
        private set
    var libFilter by mutableStateOf(LibraryFilter.All)
    var folderFilter by mutableStateOf<String?>(null)
    var tagFilter by mutableStateOf<String?>(null)
    var sort by mutableStateOf(LibrarySort.Modified)
    var view by mutableStateOf(LibraryView.Grid)
    var openFolders by mutableStateOf<Set<String>>(emptySet())
    /** A one-line message for the library banner: import failures, saved-file problems. */
    var notice by mutableStateOf<String?>(null)

    /** An import that landed next to a copy of the same notebook, waiting for the user to choose. */
    var pendingImport by mutableStateOf<NotebookStore.ImportResult?>(null)

    /** The Wi-Fi receiver. It listens only while the user has pressed Start receiving. */
    val syncReceiver = SyncReceiver(store)

    /** The app went to the background: stop listening on the network instead of leaving it open. */
    fun onAppBackgrounded() {
        if (syncReceiver.running) {
            syncReceiver.stop()
            notice = "Receiving stopped because InkSync went to the background."
        }
    }

    val layerVisible: SnapshotStateMap<LayerId, Boolean> = mutableStateMapOf(
        LayerId.Base to true, LayerId.Ink to true, LayerId.Annotation to true,
    )
    val layerLocked: SnapshotStateMap<LayerId, Boolean> = mutableStateMapOf(
        LayerId.Base to false, LayerId.Ink to false, LayerId.Annotation to false,
    )
    val layerAlpha: SnapshotStateMap<LayerId, Float> = mutableStateMapOf(
        LayerId.Base to 1f, LayerId.Ink to 1f, LayerId.Annotation to 1f,
    )

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    var undoCount by mutableStateOf(0)
        private set
    var redoCount by mutableStateOf(0)
        private set

    var darkMode by mutableStateOf(false)
        private set

    /** One pen type's own thickness, colour and smoothing. */
    private class PenSettings(val widthMm: Float, val colorArgb: Int, val smoothing: Float)

    private val penSettings = mutableMapOf<PenType, PenSettings>()

    private fun rememberPenSettings(type: PenType) {
        penSettings[type] = PenSettings(widthMm, color.toArgb(), smoothing)
    }

    /**
     * Write the pen settings if anything changed. Called when the pen type changes and when the
     * notebook is left, so dragging a slider does not write a file on every pixel.
     */
    fun flushPenSettings() {
        if (!penDirty) return
        rememberPenSettings(penField)
        savePenSettings()
        penDirty = false
    }

    private fun savePenSettings() {
        val o = store.loadSettings()
        val pens = JSONObject()
        for ((type, s) in penSettings) {
            pens.put(type.name, JSONObject().put("width", s.widthMm.toDouble()).put("color", s.colorArgb).put("smoothing", s.smoothing.toDouble()))
        }
        o.put("pens", pens)
        store.saveSettings(o)
    }

    private fun loadPenSettings() {
        val o = store.loadSettings().optJSONObject("pens") ?: return
        for (type in PenType.values()) {
            val p = o.optJSONObject(type.name) ?: continue
            penSettings[type] = PenSettings(
                p.optDouble("width", widthMm.toDouble()).toFloat(),
                p.optInt("color", color.toArgb()),
                p.optDouble("smoothing", smoothing.toDouble()).toFloat(),
            )
        }
        penSettings[penField]?.let {
            widthField = it.widthMm
            colorField = Color(it.colorArgb)
            smoothingField = it.smoothing
        }
        penDirty = false
    }

    init {
        val saved = store.loadSettings()
        darkMode = saved.optBoolean("dark", false)
        Palette.dark = darkMode
        if (darkMode) color = Palette.InkDefault
        loadPenSettings()
    }

    /** Flips the whole app between the light and the dark palette and remembers the choice. */
    fun toggleDark() {
        val previousInk = Palette.InkDefault
        darkMode = !darkMode
        Palette.dark = darkMode
        store.saveSettings(store.loadSettings().put("dark", darkMode))
        if (color == previousInk) color = Palette.InkDefault
    }

    fun startStudy() {
        val nb = open ?: return
        if (nb.cards.isEmpty()) return
        val now = System.currentTimeMillis()
        val due = Srs.queue(nb.cards, now).map { it.id }
        studyIds = if (due.isEmpty()) nb.cards.map { it.id } else due
        studyIndex = 0
        studyRevealed = false
        studyOpen = true
    }

    fun currentCard(): Card? {
        val nb = open ?: return null
        val id = studyIds.getOrNull(studyIndex) ?: return null
        return nb.cards.firstOrNull { it.id == id }
    }

    /** Grades the card on screen, writes the new schedule to disk and moves to the next one. */
    fun gradeCurrent(g: Grade) {
        val nb = open ?: return
        val c = currentCard() ?: return
        Srs.grade(c, g, System.currentTimeMillis())
        store.save(nb)
        studyRevealed = false
        studyIndex += 1
        if (studyIndex >= studyIds.size) studyOpen = false
    }

    fun addCard(question: String, answer: String) {
        val nb = open ?: return
        if (question.isBlank() || answer.isBlank()) return
        val id = (nb.cards.maxOfOrNull { it.id } ?: 0L) + 1L
        nb.cards.add(Card(id, question, answer, pageId = nb.pages.getOrNull(pageIndex)?.id ?: 0L))
        store.save(nb)
    }

    fun deleteCard(id: Long) {
        val nb = open ?: return
        nb.cards.removeAll { it.id == id }
        store.save(nb)
    }

    fun reload() {
        notebooks = store.loadAll()
        folders = store.loadFolders()
        open?.let { o -> notebooks.firstOrNull { it.id == o.id }?.let { open = it } }
    }

    val liveNotebooks: List<Notebook> get() = notebooks.filter { n: Notebook -> n.trashedAt == 0L }
    val trashedNotebooks: List<Notebook> get() = notebooks.filter { n: Notebook -> n.trashedAt != 0L }

    /** What the library shows right now: the filter, the folder, the tag, the search box and the sort. */
    fun visibleNotebooks(): List<Notebook> {
        val q = query.trim().lowercase()
        var list = when (libFilter) {
            LibraryFilter.Trash -> trashedNotebooks
            LibraryFilter.Starred -> liveNotebooks.filter { n: Notebook -> n.starred }
            LibraryFilter.All -> liveNotebooks
        }
        val folder = folderFilter
        if (folder != null && libFilter == LibraryFilter.All) {
            val ids = Folders.descendants(folders, folder) + folder
            list = list.filter { n: Notebook -> n.folderId?.let { f: String -> f in ids } == true }
        }
        val tag = tagFilter
        if (tag != null) list = list.filter { n: Notebook -> n.tags.any { t: String -> t.equals(tag, true) } }
        if (q.isNotEmpty()) {
            list = list.filter { n: Notebook -> n.title.lowercase().contains(q) || n.tags.any { t: String -> t.lowercase().contains(q) } }
        }
        return when (sort) {
            LibrarySort.Title -> list.sortedBy { n: Notebook -> n.title.lowercase() }
            LibrarySort.Created -> list.sortedByDescending { n: Notebook -> n.id }
            LibrarySort.Modified -> list.sortedByDescending { n: Notebook -> n.modified }
        }
    }

    fun toggleStar(n: Notebook) {
        n.starred = !n.starred
        store.save(n)
        reload()
    }

    fun moveToTrash(n: Notebook) {
        n.trashedAt = System.currentTimeMillis()
        store.save(n)
        if (open?.id == n.id) open = null
        reload()
    }

    fun restoreNotebook(n: Notebook) {
        n.trashedAt = 0L
        store.save(n)
        reload()
    }

    fun deleteForever(n: Notebook) {
        store.delete(n)
        reload()
    }

    fun emptyTrash() {
        for (n in trashedNotebooks) store.delete(n)
        reload()
    }

    fun createFolder(name: String, parentId: String? = null) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val id = "f" + System.currentTimeMillis().toString(36)
        folders = folders + Folder(id, clean, parentId)
        store.saveFolders(folders)
        openFolders = openFolders + id
        libFilter = LibraryFilter.All
        folderFilter = id
    }

    fun renameFolder(id: String, name: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        folders = folders.map { if (it.id == id) Folder(it.id, clean, it.parentId) else it }
        store.saveFolders(folders)
    }

    /** Removes the folder and everything under it; its notebooks go back to the top level. */
    fun deleteFolder(id: String) {
        val kids = Folders.descendants(folders, id) + id
        for (n in notebooks) {
            val fid = n.folderId
            if (fid != null && fid in kids) {
                n.folderId = null
                store.save(n)
            }
        }
        folders = folders.filter { it.id !in kids }
        store.saveFolders(folders)
        val ff = folderFilter
        if (ff != null && ff in kids) folderFilter = null
        reload()
    }

    fun moveNotebook(n: Notebook, folderId: String?) {
        n.folderId = folderId
        store.save(n)
        reload()
    }

    fun create(template: PaperTemplate) {
        val id = System.currentTimeMillis()
        val nb = Notebook(
            id = id,
            title = when (template) {
                PaperTemplate.Blank -> "Untitled note"
                PaperTemplate.Grid -> "Grid note"
                PaperTemplate.Dotted -> "Dotted note"
                PaperTemplate.Cornell -> "Cornell note"
                PaperTemplate.Planner -> "Weekly plan"
                PaperTemplate.Lined -> "New notebook"
            },
            pages = mutableListOf(Page(1L, template)),
            coverColor = covers[(id % covers.size).toInt()],
            folderId = if (libFilter == LibraryFilter.All) folderFilter else null,
        )
        store.save(nb)
        reload()
        openNotebook(nb)
    }

    fun importPdf(uri: Uri) {
        val id = System.currentTimeMillis()
        val nb = Notebook(id = id, title = "PDF annotation", pages = mutableListOf(), coverColor = 0xFF7F1D1D.toInt())
        val path = store.importPdf(uri, id)
        if (path == null) {
            store.delete(nb)
            notice = "That file could not be opened. Try picking the PDF again."
            return
        }
        val count = store.pdfPageCount(path)
        if (count <= 0) {
            // The copy worked but the pages are unreadable: encrypted, damaged, or not really a PDF.
            store.delete(nb)
            notice = "That PDF has no readable pages. If it is password protected, unlock it first."
            return
        }
        nb.pdfPath = path
        for (i in 0 until count) nb.pages.add(Page(1L + i, PaperTemplate.Blank, pdfPage = i))
        store.save(nb)
        notice = null
        reload()
        openNotebook(nb)
    }

    /** Fills the library with sample notebooks. Used by the render tests, never by the app. */
    fun createDemo() {
        val a = demoNotebook()
        val b = Notebook(2L, "Calculus III - Vector Calculus", listOf("Math"), mutableListOf(Page(1L, PaperTemplate.Grid)), coverColor = 0xFF14532D.toInt(), modified = System.currentTimeMillis() - 3_600_000)
        val c = Notebook(3L, "Organic Chemistry Study", listOf("Chem"), mutableListOf(Page(1L, PaperTemplate.Dotted)), coverColor = 0xFF7F1D1D.toInt(), modified = System.currentTimeMillis() - 7_200_000)
        val d = Notebook(4L, "Project Architecture Plan", listOf("Work"), mutableListOf(Page(1L, PaperTemplate.Blank)), coverColor = 0xFF374151.toInt(), modified = System.currentTimeMillis() - 86_400_000)
        val e = Notebook(5L, "Weekly Planner", listOf("Personal"), mutableListOf(Page(1L, PaperTemplate.Planner)), coverColor = 0xFF78350F.toInt(), modified = System.currentTimeMillis() - 172_800_000)
        a.starred = true
        a.folderId = "f-physics"
        b.folderId = "f-physics"
        e.trashedAt = System.currentTimeMillis()
        folders = listOf(Folder("f-study", "University", null), Folder("f-physics", "Physics", "f-study"))
        notebooks = listOf(a, b, c, d, e)
    }

    fun openNotebook(nb: Notebook) {
        open = nb
        pageIndex = 0
        selection = emptySet()
        undoStack.clear(); redoStack.clear()
        undoKinds.clear(); redoKinds.clear()
        pageUndo.clear(); pageRedo.clear()
        undoCount = 0; redoCount = 0
    }

    fun close() {
        flushPenSettings()
        open?.let { store.save(it) }
        open = null
        reload()
    }

    val page: Page?
        get() = open?.pages?.getOrNull(pageIndex.coerceIn(0, (open?.pages?.size ?: 1) - 1))

    fun snapshot() {
        val p = page ?: return
        undoStack.addLast(InkJson.pageToJson(p).toString())
        while (undoStack.size > 40) undoStack.removeFirst()
        undoKinds.addLast('C')
        redoStack.clear(); pageRedo.clear(); redoKinds.clear()
        undoCount = undoKinds.size
        redoCount = 0
    }

    /**
     * The page list before a page-level change, so Undo can put the notebook back exactly as it was.
     * Copying, moving, deleting and adding a page change the list rather than the ink on a page, and
     * a content snapshot cannot express that.
     */
    private fun pageStepStart(): Pair<List<Page>, Int>? {
        val nb = open ?: return null
        return nb.pages.toList() to pageIndex
    }

    private fun pageStepEnd(before: Pair<List<Page>, Int>) {
        val nb = open ?: return
        pageUndo.addLast(PageStep(before.first, before.second, nb.pages.toList(), pageIndex))
        while (pageUndo.size > 40) pageUndo.removeFirst()
        undoKinds.addLast('S')
        redoStack.clear(); pageRedo.clear(); redoKinds.clear()
        undoCount = undoKinds.size
        redoCount = 0
        commit()
        reload()
        paint++
    }

    /** Saves the open notebook. A failed save is shown on the notebook screen, never swallowed. */
    fun commit(): Boolean {
        val nb = open ?: return true
        val ok = store.save(nb)
        if (!ok) {
            notice = "This page could not be saved. The last good copy is still on the tablet: free some " +
                "space, then tap the page again so it is written."
        }
        return ok
    }

    /**
     * Write the open notebook as one file for another device. Nothing is saved on the way out: the
     * export reads the notebook as it is, so a notebook on disk is byte-identical before and after.
     */
    fun exportCurrentNotebook(): File? {
        val nb = open ?: return null
        val f = store.exportToCache(nb)
        notice = if (f == null) "Could not write the notebook file" else "Notebook file ready to share"
        return f
    }

    /** Bring a notebook file in as a new notebook, or say why it cannot be read. */
    fun importNotebookFile(uri: Uri): Boolean {
        val r = store.importFromUri(uri)
        val nb = r.notebook
        if (nb == null) {
            notice = r.error ?: "That file could not be imported"
            return false
        }
        reload()
        // A notebook that is already here is not silently doubled or silently overwritten: the
        // library asks which copy the user wants.
        if (r.duplicateOf != null) {
            pendingImport = r
            return true
        }
        notice = "\"${nb.title}\" imported"
        return true
    }

    /** What the import found, in one line: same content, the file newer, or this tablet's copy newer. */
    fun importComparison(r: NotebookStore.ImportResult): String {
        val here = r.duplicateOf ?: return ""
        return when {
            // A fingerprint is a fact about the contents; times are not.
            r.sameContent -> "The file holds exactly the same notebook as the copy on this tablet."
            r.cameModified > here.modified ->
                "The file says it was edited later than the copy on this tablet. The two times come " +
                    "from two different devices, so they can be off - check the pages if it matters."
            else ->
                "The copy on this tablet says it was edited later than the file. The two times come " +
                    "from two different devices, so they can be off - check the pages if it matters."
        }
    }

    /** Settle an import that landed next to a copy: keep both, or drop the copy this device had. */
    fun resolveImport(keepBoth: Boolean) {
        val r = pendingImport ?: return
        pendingImport = null
        val old = r.duplicateOf
        if (!keepBoth && old != null) {
            // Replacing never destroys what it replaces: the copy goes to the trash, where it can be
            // restored from the library.
            old.trashedAt = System.currentTimeMillis()
            store.save(old)
            notice = "\"${old.title}\" moved to the trash; the imported copy is the one in your library"
        } else {
            notice = "Both copies of \"${r.notebook?.title ?: "the notebook"}\" are kept"
        }
        reload()
    }

    /** Copy the page being shown and go to the copy, so the copy is what gets written on next. */
    fun duplicateCurrentPage() {
        val nb = open ?: return
        val before = pageStepStart() ?: return
        var next = System.currentTimeMillis()
        pageIndex = duplicatePage(nb, pageIndex) { next++ }
        pageStepEnd(before)
        notice = "Page ${pageIndex + 1} is a copy of page ${pageIndex}"
    }

    /** Move the page being shown one place earlier or later in the notebook. */
    fun moveCurrentPage(delta: Int) {
        val nb = open ?: return
        if (pageIndex + delta !in nb.pages.indices) {
            notice = if (delta < 0) "This is the first page." else "This is the last page."
            return
        }
        val before = pageStepStart() ?: return
        pageIndex = movePage(nb, pageIndex, pageIndex + delta)
        pageStepEnd(before)
        notice = "Page moved to position ${pageIndex + 1}"
    }

    fun undo() {
        val nb = open ?: return
        when (undoKinds.removeLastOrNull() ?: return) {
            'S' -> {
                val step = pageUndo.removeLastOrNull() ?: return
                nb.pages.clear()
                nb.pages.addAll(step.before)
                pageIndex = step.beforeIndex.coerceIn(0, nb.pages.size - 1)
                selection = emptySet()
                pageRedo.addLast(step)
                redoKinds.addLast('S')
                commit()
                reload()
                paint++
            }
            else -> {
                val p = page ?: return
                val prev = undoStack.removeLastOrNull() ?: return
                redoStack.addLast(InkJson.pageToJson(p).toString())
                redoKinds.addLast('C')
                val restored = InkJson.pageFromJson(JSONObject(prev))
                val idx = nb.pages.indexOfFirst { it === p }
                if (idx >= 0) nb.pages[idx] = restored
                commit()
            }
        }
        undoCount = undoKinds.size
        redoCount = redoKinds.size
    }

    fun redo() {
        val nb = open ?: return
        when (redoKinds.removeLastOrNull() ?: return) {
            'S' -> {
                val step = pageRedo.removeLastOrNull() ?: return
                nb.pages.clear()
                nb.pages.addAll(step.after)
                pageIndex = step.afterIndex.coerceIn(0, nb.pages.size - 1)
                selection = emptySet()
                pageUndo.addLast(step)
                undoKinds.addLast('S')
                commit()
                reload()
                paint++
            }
            else -> {
                val p = page ?: return
                val next = redoStack.removeLastOrNull() ?: return
                undoStack.addLast(InkJson.pageToJson(p).toString())
                undoKinds.addLast('C')
                val restored = InkJson.pageFromJson(JSONObject(next))
                val idx = nb.pages.indexOfFirst { it === p }
                if (idx >= 0) nb.pages[idx] = restored
                commit()
            }
        }
        undoCount = undoKinds.size
        redoCount = redoKinds.size
    }

    fun addPage() {
        val nb = open ?: return
        val before = pageStepStart() ?: return
        // A new page takes the paper you are writing on, not the paper of page one.
        val paper = page?.template ?: nb.pages.firstOrNull()?.template ?: PaperTemplate.Lined
        nb.pages.add(pageIndex + 1, Page(System.currentTimeMillis(), paper))
        pageIndex += 1
        pageStepEnd(before)
    }

    /**
     * Change the paper under this page. The ink stays exactly where it is; only the sheet changes,
     * so a page started on blank paper can become grid or Cornell once you know what you are writing.
     */
    fun setTemplate(t: PaperTemplate) {
        val p = page ?: return
        if (p.template == t) return
        snapshot()
        p.template = t
        paint++
        commit()
    }

    /** True while the delete confirmation is on screen. */
    var confirmDeletePage by mutableStateOf(false)

    /** Remove the page being shown, once the confirmation has been answered. Undo brings it back. */
    fun deletePage() {
        val nb = open ?: return
        if (nb.pages.size <= 1) {
            notice = "A notebook keeps at least one page, so this one stays."
            return
        }
        val before = pageStepStart() ?: return
        pageIndex = deletePageAt(nb, pageIndex)
        selection = emptySet()
        pageStepEnd(before)
        notice = "Page deleted. Undo puts it back."
    }

    /** True while the notebook is shown as one long scroll instead of one page at a time. */
    var continuous by mutableStateOf(false)

    /** True while the version history list is on screen. */
    var showVersions by mutableStateOf(false)

    /** True while the editor hides its chrome and shows only the sheet. */
    var fullscreen by mutableStateOf(false)

    /** True while the page is shown full screen for presenting. */
    var presenting by mutableStateOf(false)

    /** While the laser is on, a touch points instead of writing. It is never saved to the page. */
    var laserOn by mutableStateOf(true)

    fun startPresenting() {
        if (open == null) return
        presenting = true
        laserOn = true
        selection = emptySet()
    }

    fun stopPresenting() {
        presenting = false
    }

    /** The next page while presenting. The last page stays put instead of wrapping around. */
    fun presentNext(): Boolean {
        val nb = open ?: return false
        if (pageIndex >= nb.pages.size - 1) return false
        pageIndex += 1
        paint++
        return true
    }

    fun presentPrev(): Boolean {
        if (pageIndex <= 0) return false
        pageIndex -= 1
        paint++
        return true
    }

    /** Search inside the PDF: the box, the query, and what was found. */
    var searchOpen by mutableStateOf(false)
    var searchQuery by mutableStateOf("")
    var searchHits by mutableStateOf<List<SearchHit>>(emptyList())
    var searchRan by mutableStateOf(false)

    /** Search the open notebook's PDF for the words in the box. */
    fun runSearch() {
        val nb = open ?: return
        val q = searchQuery.trim()
        searchRan = true
        if (q.isEmpty()) {
            searchHits = emptyList()
            return
        }
        val path = nb.pdfPath
        if (path == null) {
            searchHits = emptyList()
            notice = "This notebook has no PDF to search."
            return
        }
        val pages = store.pdfText(path)
        searchHits = searchPages(pages, q)
        if (pages.isEmpty()) notice = "The PDF has no readable text, so there is nothing to search."
    }

    /** Go to the notebook page that shows PDF page [pdfPage]. */
    fun goToPdfPage(pdfPage: Int): Boolean {
        val nb = open ?: return false
        val idx = nb.pages.indexOfFirst { it.pdfPage == pdfPage }
        if (idx < 0) return false
        pageIndex = idx
        paint++
        return true
    }

    /** Saved versions of the notebook being edited, newest first. */
    fun versions(): List<Long> = open?.let { store.versions(it) } ?: emptyList()

    /** Put a kept version back as the notebook you are editing. Undo does not cross a restore. */
    fun restoreVersion(stamp: Long): Boolean {
        val nb = open ?: return false
        val text = store.versionText(nb, stamp) ?: return false
        val restored = runCatching { InkJson.notebookFromJson(JSONObject(text)) }.getOrNull() ?: return false
        store.save(restored)
        open = restored
        pageIndex = 0
        selection = emptySet()
        undoStack.clear(); redoStack.clear(); pageUndo.clear(); pageRedo.clear()
        undoKinds.clear(); redoKinds.clear()
        undoCount = 0; redoCount = 0
        reload()
        paint++
        notice = "Restored the version from ${versionLabel(stamp)}."
        return true
    }

    fun deleteNotebook(nb: Notebook) {
        store.delete(nb)
        if (open?.id == nb.id) open = null
        reload()
    }

    private class PageStep(
        val before: List<Page>,
        val beforeIndex: Int,
        val after: List<Page>,
        val afterIndex: Int,
    )

    /** Page-list history, kept beside the content snapshots so Undo walks both in order. */
    private val pageUndo = ArrayDeque<PageStep>()
    private val pageRedo = ArrayDeque<PageStep>()
    private val undoKinds = ArrayDeque<Char>()
    private val redoKinds = ArrayDeque<Char>()

    companion object {
        val covers = listOf(
            0xFF1F3A63.toInt(), 0xFF14532D.toInt(), 0xFF374151.toInt(), 0xFF7F1D1D.toInt(),
            0xFF78350F.toInt(), 0xFF1E3A8A.toInt(), 0xFF4C1D95.toInt(), 0xFF065F46.toInt(),
        )
    }
}

/** A page with real ink on it, so the render shows the writing surface rather than an empty sheet. */
fun demoNotebook(): Notebook {
    val nb = Notebook(id = 1L, title = "Engineering Physics - Lecture 04", tags = listOf("Physics", "Semester2"))
    val p1 = Page(1L, PaperTemplate.Grid)
    val p2 = Page(2L, PaperTemplate.Lined)
    val p3 = Page(3L, PaperTemplate.Blank)
    nb.pages.add(p1); nb.pages.add(p2); nb.pages.add(p3)

    // Title underline
    val title = Stroke(1L, Tool.Pen, PenType.Fountain, Palette.InkDefault.toArgb(), 1f, 3.2f * UNITS_PER_MM)
    for (i in 0..60) title.points.add(InkPoint(80f + i * 11f, 120f + sin(i / 6f) * 3f, i.toLong(), 6f))
    p1.strokes.add(title)

    // Three lines of "handwriting"
    for (line in 0..2) {
        val s = Stroke(10L + line, Tool.Pen, PenType.Fountain, Palette.InkDefault.toArgb(), 1f, 1.4f * UNITS_PER_MM)
        val y = 200f + line * 90f
        for (i in 0..150) {
            val x = 90f + i * 5.4f
            s.points.add(InkPoint(x, y + sin(i / 3.2f) * 12f + sin(i / 1.3f) * 3f, i.toLong(), 3.4f + 1.4f * sin(i / 2f)))
        }
        p1.strokes.add(s)
    }

    // Highlighted block behind the writing
    val hi = Stroke(30L, Tool.Highlighter, PenType.Ballpoint, Palette.Highlighter.toArgb(), 0.38f, 7f * UNITS_PER_MM)
    for (i in 0..40) hi.points.add(InkPoint(85f + i * 12f, 470f + sin(i / 9f) * 2f, i.toLong(), 30f))
    p1.strokes.add(hi)

    // A drawn box and a circle
    val box = Stroke(40L, Tool.Pen, PenType.Ballpoint, 0xFF2563EB.toInt(), 1f, 1.2f * UNITS_PER_MM)
    box.points.addAll(Ink.perfect(ShapeKind.Rectangle, InkPoint(560f, 230f, 0, 5f), InkPoint(880f, 380f, 0, 5f)))
    p1.strokes.add(box)
    val circle = Stroke(41L, Tool.Pen, PenType.Fountain, 0xFFDC2626.toInt(), 1f, 1.2f * UNITS_PER_MM)
    circle.points.addAll(Ink.perfect(ShapeKind.Ellipse, InkPoint(600f, 430f, 0, 5f), InkPoint(860f, 640f, 0, 5f)))
    p1.strokes.add(circle)

    // A sticky note and a tape strip
    p1.texts.add(TextItem(50L, 640f, 700f, "Review\nbefore\nExam 2!", 12f, Palette.InkDefault.toArgb(), LayerId.Annotation, true))
    p1.tapes.add(TapeItem(60L, 90f, 900f, 420f, 60f))

    // Second page keeps some ink so the thumbnail strip shows more than blanks
    val p2s = Stroke(70L, Tool.Pen, PenType.Brush, Palette.InkDefault.toArgb(), 1f, 2.2f * UNITS_PER_MM)
    for (i in 0..90) p2s.points.add(InkPoint(120f + i * 7f, 300f + sin(i / 5f) * 30f, i.toLong(), 8f))
    p2.strokes.add(p2s)
    nb.seedDemoCards()
    return nb
}

// ---------------------------------------------------------------------------------------------
// Icons, drawn by hand so the app carries no icon dependency
// ---------------------------------------------------------------------------------------------

enum class Glyph { Pen, Highlighter, Eraser, Lasso, Shapes, Text, Image, Sticky, Tape, Layers, Undo, Redo, Back, Plus, Trash, Search, Export, Menu, Eye, EyeOff, Lock, Unlock, Close, Grid, List, Chevron, Mic, Play, Stop, Cards, Hand }

@Composable
fun Icon(g: Glyph, tint: Color, size: Int = 20, modifier: Modifier = Modifier) {
    Canvas(modifier.size(size.dp)) {
        val s = this.size.minDimension
        val st = DStroke(width = s * 0.09f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        fun p(build: Path.() -> Unit): Path = Path().apply(build)
        when (g) {
            Glyph.Pen -> {
                drawLine(tint, Offset(s * 0.2f, s * 0.8f), Offset(s * 0.66f, s * 0.2f), st.width, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(tint, Offset(s * 0.66f, s * 0.2f), Offset(s * 0.82f, s * 0.34f), st.width, androidx.compose.ui.graphics.StrokeCap.Round)
                drawLine(tint, Offset(s * 0.2f, s * 0.8f), Offset(s * 0.3f, s * 0.56f), st.width, androidx.compose.ui.graphics.StrokeCap.Round)
            }
            Glyph.Highlighter -> {
                drawRect(tint, Offset(s * 0.25f, s * 0.15f), Size(s * 0.3f, s * 0.45f))
                drawLine(tint, Offset(s * 0.4f, s * 0.6f), Offset(s * 0.4f, s * 0.72f), st.width * 2f)
                drawLine(tint, Offset(s * 0.18f, s * 0.85f), Offset(s * 0.82f, s * 0.85f), st.width)
            }
            Glyph.Eraser -> {
                drawRoundRect(tint, Offset(s * 0.18f, s * 0.42f), Size(s * 0.62f, s * 0.32f), androidx.compose.ui.geometry.CornerRadius(s * 0.06f), style = st)
                drawLine(tint, Offset(s * 0.16f, s * 0.84f), Offset(s * 0.84f, s * 0.84f), st.width)
            }
            Glyph.Lasso -> drawCircle(tint, s * 0.3f, Offset(s * 0.48f, s * 0.42f), style = st)
            Glyph.Hand -> {
                drawRoundRect(
                    tint, Offset(s * 0.28f, s * 0.42f), Size(s * 0.44f, s * 0.42f),
                    androidx.compose.ui.geometry.CornerRadius(s * 0.12f), style = st,
                )
                for (i in 0..2) {
                    val x = s * (0.34f + i * 0.11f)
                    drawLine(tint, Offset(x, s * 0.44f), Offset(x, s * (0.22f - i * 0.02f)), st.width)
                }
                drawLine(tint, Offset(s * 0.28f, s * 0.52f), Offset(s * 0.16f, s * 0.44f), st.width)
            }
            Glyph.Shapes -> {
                drawRect(tint, Offset(s * 0.12f, s * 0.16f), Size(s * 0.42f, s * 0.42f), style = st)
                drawCircle(tint, s * 0.24f, Offset(s * 0.66f, s * 0.68f), style = st)
            }
            Glyph.Text -> {
                drawLine(tint, Offset(s * 0.2f, s * 0.24f), Offset(s * 0.8f, s * 0.24f), st.width)
                drawLine(tint, Offset(s * 0.5f, s * 0.24f), Offset(s * 0.5f, s * 0.8f), st.width)
            }
            Glyph.Image -> {
                drawRect(tint, Offset(s * 0.14f, s * 0.2f), Size(s * 0.72f, s * 0.6f), style = st)
                drawCircle(tint, s * 0.07f, Offset(s * 0.34f, s * 0.38f))
                drawPath(p { moveTo(s * 0.2f, s * 0.74f); lineTo(s * 0.44f, s * 0.5f); lineTo(s * 0.66f, s * 0.74f) }, tint)
            }
            Glyph.Sticky -> {
                drawPath(p {
                    moveTo(s * 0.16f, s * 0.16f); lineTo(s * 0.72f, s * 0.16f); lineTo(s * 0.84f, s * 0.3f)
                    lineTo(s * 0.84f, s * 0.84f); lineTo(s * 0.16f, s * 0.84f); close()
                }, tint, style = st)
            }
            Glyph.Tape -> drawRoundRect(tint, Offset(s * 0.12f, s * 0.4f), Size(s * 0.76f, s * 0.2f), androidx.compose.ui.geometry.CornerRadius(s * 0.05f), style = st)
            Glyph.Layers -> {
                for (i in 0..2) {
                    val y = s * (0.24f + i * 0.2f)
                    drawPath(p { moveTo(s * 0.5f, y - s * 0.12f); lineTo(s * 0.86f, y); lineTo(s * 0.5f, y + s * 0.12f); lineTo(s * 0.14f, y); close() }, tint, style = st)
                }
            }
            Glyph.Undo, Glyph.Redo -> {
                val flip = if (g == Glyph.Undo) 1f else -1f
                val cx = s * 0.5f
                drawPath(p {
                    moveTo(cx - flip * s * 0.26f, s * 0.32f)
                    lineTo(cx - flip * s * 0.1f, s * 0.2f)
                    moveTo(cx - flip * s * 0.26f, s * 0.32f)
                    lineTo(cx - flip * s * 0.1f, s * 0.44f)
                    moveTo(cx - flip * s * 0.26f, s * 0.32f)
                    quadraticBezierTo(cx + flip * s * 0.34f, s * 0.3f, cx + flip * s * 0.22f, s * 0.76f)
                }, tint, style = st)
            }
            Glyph.Back -> drawPath(p {
                moveTo(s * 0.62f, s * 0.2f); lineTo(s * 0.3f, s * 0.5f); lineTo(s * 0.62f, s * 0.8f)
            }, tint, style = st)
            Glyph.Plus -> {
                drawLine(tint, Offset(s * 0.5f, s * 0.2f), Offset(s * 0.5f, s * 0.8f), st.width)
                drawLine(tint, Offset(s * 0.2f, s * 0.5f), Offset(s * 0.8f, s * 0.5f), st.width)
            }
            Glyph.Trash -> {
                drawRect(tint, Offset(s * 0.26f, s * 0.3f), Size(s * 0.48f, s * 0.54f), style = st)
                drawLine(tint, Offset(s * 0.18f, s * 0.24f), Offset(s * 0.82f, s * 0.24f), st.width)
                drawLine(tint, Offset(s * 0.42f, s * 0.14f), Offset(s * 0.58f, s * 0.14f), st.width)
            }
            Glyph.Search -> {
                drawCircle(tint, s * 0.24f, Offset(s * 0.42f, s * 0.42f), style = st)
                drawLine(tint, Offset(s * 0.62f, s * 0.62f), Offset(s * 0.84f, s * 0.84f), st.width)
            }
            Glyph.Export -> {
                drawLine(tint, Offset(s * 0.5f, s * 0.14f), Offset(s * 0.5f, s * 0.6f), st.width)
                drawPath(p { moveTo(s * 0.34f, s * 0.44f); lineTo(s * 0.5f, s * 0.62f); lineTo(s * 0.66f, s * 0.44f) }, tint, style = st)
                drawPath(p { moveTo(s * 0.2f, s * 0.72f); lineTo(s * 0.2f, s * 0.86f); lineTo(s * 0.8f, s * 0.86f); lineTo(s * 0.8f, s * 0.72f) }, tint, style = st)
            }
            Glyph.Mic -> {
                drawRoundRect(tint, Offset(s * 0.38f, s * 0.1f), Size(s * 0.24f, s * 0.42f), androidx.compose.ui.geometry.CornerRadius(s * 0.12f))
                drawPath(p { moveTo(s * 0.26f, s * 0.44f); quadraticBezierTo(s * 0.5f, s * 0.74f, s * 0.74f, s * 0.44f) }, tint, style = st)
                drawLine(tint, Offset(s * 0.5f, s * 0.66f), Offset(s * 0.5f, s * 0.86f), st.width)
            }
            Glyph.Play -> drawPath(p { moveTo(s * 0.3f, s * 0.2f); lineTo(s * 0.78f, s * 0.5f); lineTo(s * 0.3f, s * 0.8f); close() }, tint)
            Glyph.Stop -> drawRect(tint, Offset(s * 0.28f, s * 0.28f), Size(s * 0.44f, s * 0.44f))
            Glyph.Menu -> for (i in 0..2) drawLine(tint, Offset(s * 0.18f, s * (0.3f + i * 0.2f)), Offset(s * 0.82f, s * (0.3f + i * 0.2f)), st.width)
            Glyph.Eye -> {
                drawPath(p { moveTo(s * 0.12f, s * 0.5f); quadraticBezierTo(s * 0.5f, s * 0.16f, s * 0.88f, s * 0.5f); quadraticBezierTo(s * 0.5f, s * 0.84f, s * 0.12f, s * 0.5f); close() }, tint, style = st)
                drawCircle(tint, s * 0.1f, Offset(s * 0.5f, s * 0.5f))
            }
            Glyph.EyeOff -> {
                drawPath(p { moveTo(s * 0.12f, s * 0.5f); quadraticBezierTo(s * 0.5f, s * 0.16f, s * 0.88f, s * 0.5f); quadraticBezierTo(s * 0.5f, s * 0.84f, s * 0.12f, s * 0.5f); close() }, tint, style = st)
                drawLine(tint, Offset(s * 0.16f, s * 0.84f), Offset(s * 0.84f, s * 0.16f), st.width)
            }
            Glyph.Lock -> {
                drawRect(tint, Offset(s * 0.24f, s * 0.46f), Size(s * 0.52f, s * 0.38f), style = st)
                drawPath(p { moveTo(s * 0.34f, s * 0.46f); lineTo(s * 0.34f, s * 0.32f); quadraticBezierTo(s * 0.5f, s * 0.12f, s * 0.66f, s * 0.32f); lineTo(s * 0.66f, s * 0.46f) }, tint, style = st)
            }
            Glyph.Unlock -> {
                drawRect(tint, Offset(s * 0.24f, s * 0.46f), Size(s * 0.52f, s * 0.38f), style = st)
                drawPath(p { moveTo(s * 0.34f, s * 0.46f); lineTo(s * 0.34f, s * 0.3f); quadraticBezierTo(s * 0.46f, s * 0.12f, s * 0.6f, s * 0.22f) }, tint, style = st)
            }
            Glyph.Close -> {
                drawLine(tint, Offset(s * 0.26f, s * 0.26f), Offset(s * 0.74f, s * 0.74f), st.width)
                drawLine(tint, Offset(s * 0.74f, s * 0.26f), Offset(s * 0.26f, s * 0.74f), st.width)
            }
            Glyph.Grid -> {
                drawRect(tint, Offset(s * 0.16f, s * 0.16f), Size(s * 0.28f, s * 0.28f), style = st)
                drawRect(tint, Offset(s * 0.56f, s * 0.16f), Size(s * 0.28f, s * 0.28f), style = st)
                drawRect(tint, Offset(s * 0.16f, s * 0.56f), Size(s * 0.28f, s * 0.28f), style = st)
                drawRect(tint, Offset(s * 0.56f, s * 0.56f), Size(s * 0.28f, s * 0.28f), style = st)
            }
            Glyph.List -> for (i in 0..2) drawLine(tint, Offset(s * 0.2f, s * (0.3f + i * 0.2f)), Offset(s * 0.8f, s * (0.3f + i * 0.2f)), st.width)
            Glyph.Chevron -> drawPath(p { moveTo(s * 0.32f, s * 0.24f); lineTo(s * 0.6f, s * 0.5f); lineTo(s * 0.32f, s * 0.76f) }, tint, style = st)
            Glyph.Cards -> {
                drawRoundRect(tint, Offset(s * 0.12f, s * 0.24f), Size(s * 0.5f, s * 0.6f), androidx.compose.ui.geometry.CornerRadius(s * 0.08f), style = st)
                drawRoundRect(tint, Offset(s * 0.38f, s * 0.14f), Size(s * 0.5f, s * 0.6f), androidx.compose.ui.geometry.CornerRadius(s * 0.08f), style = st)
            }
        }
    }
}

fun DrawScope.dot(tint: Color, x: Float, y: Float) = drawCircle(tint, size.minDimension * 0.04f, Offset(x, y))

/** A short, readable label for a kept version, in the device's own locale. */
fun versionLabel(stamp: Long): String =
    java.text.SimpleDateFormat("d MMM, HH:mm", java.util.Locale.getDefault()).format(java.util.Date(stamp))
