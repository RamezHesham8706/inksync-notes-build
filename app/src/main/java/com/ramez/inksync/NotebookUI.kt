package com.ramez.inksync

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import java.io.File
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.toArgb

@Composable
fun NotebookScreen(state: AppState, insets: SystemInsets) {
    val nb = state.open ?: return
    val context = LocalContext.current
    var textAt by remember { mutableStateOf<Pair<Offset, Boolean>?>(null) }
    var textValue by remember { mutableStateOf("") }
    var editId by remember { mutableStateOf<Long?>(null) }
    var pendingImage by remember { mutableStateOf<Offset?>(null) }
    var exportMenu by remember { mutableStateOf(false) }
    var renameOpen by remember { mutableStateOf(false) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val at = pendingImage
        if (uri != null && at != null) {
            val path = state.store.importImage(uri, nb.id)
            val page = state.page
            if (path != null && page != null) {
                state.snapshot()
                page.images.add(ImageItem(System.currentTimeMillis(), path, at.x, at.y, 320f, 320f))
                state.commit()
            }
        }
        pendingImage = null
    }

    var recording by remember { mutableStateOf(false) }
    var playingNote by remember { mutableStateOf<String?>(null) }

    fun startNote() {
        val p = state.page ?: return
        val f = state.store.audioFile(nb.id, p.id)
        if (Recorder.start(context, f)) {
            p.audioPath = f.absolutePath
            recording = true
            state.commit()
        } else {
            state.notice = "The microphone could not start. Close any other app that is recording and try again."
        }
    }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startNote()
        else state.notice = "InkSync needs the microphone permission to record a voice note."
    }

    val page = state.page
    val pdf: Bitmap? = remember(nb.pdfPath, page?.pdfPage, page?.template) {
        val idx = page?.pdfPage ?: -1
        if (idx >= 0) state.store.renderPdfPage(nb.pdfPath, idx, 1400) else null
    }

    if (state.presenting) {
        PresentView(state, pdf)
        return
    }

    if (state.fullscreen) {
        // Full screen keeps the sheet and the pen, and nothing else: no top bar, no tool row, no
        // page strip. The way out is a single chip in the corner.
        Box(Modifier.fillMaxSize().background(Palette.Surface)) {
            PageCanvas(
                state = state, pdf = pdf,
                onRequestText = { at, sticky -> textAt = at to sticky; textValue = "" },
                onRequestEditText = { id ->
                    editId = id
                    textValue = state.page?.texts?.firstOrNull { it.id == id }?.text ?: ""
                },
                onRequestImage = { at -> pendingImage = at; pickImage.launch(arrayOf("image/*")) },
            )
            state.openPopover?.let { open ->
                PenPalette(state, open, Modifier.align(Alignment.TopStart).padding(12.dp))
            }
            if (state.selection.isNotEmpty()) {
                SelectionBar(state, Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp))
            }
            Text(
                "Exit full screen", fontSize = 11.5.sp, color = Color.White,
                modifier = Modifier.align(Alignment.TopEnd).padding(14.dp)
                    .clip(RoundedCornerShape(8.dp)).background(Color(0xCC11151C))
                    .clickable { state.fullscreen = false }.padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    } else Column(Modifier.fillMaxSize().background(Palette.Surface).padding(top = insets.top, end = insets.end)) {
        NotebookTopBar(
            state = state, nb = nb, onBack = { state.close() }, onRename = { renameOpen = true },
            onExport = { exportMenu = true },
        )
        ToolRow(state)
        // Anything the notebook screen has to say - a save that failed, a PDF with no text, a
        // recording that came out empty - is shown here, on the screen it is about.
        val message = state.notice
        if (message != null) {
            Row(
                Modifier.fillMaxWidth().background(Palette.AccentSoft).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(message, fontSize = 12.sp, color = Palette.TextPrimary, modifier = Modifier.weight(1f))
                Text(
                    "Dismiss", fontSize = 12.sp, color = Palette.TextSecondary,
                    modifier = Modifier.clickable { state.notice = null },
                )
            }
        }
        VoiceRow(
            state = state,
            recording = recording,
            playingPath = playingNote,
            onMic = {
                if (recording) {
                    val ok = Recorder.stop()
                    recording = false
                    if (!ok) {
                        // Nothing usable was written: drop the empty file and forget the path.
                        state.page?.audioPath?.let { runCatching { File(it).delete() } }
                        state.page?.audioPath = null
                        state.notice = "That recording was empty, so nothing was saved."
                    }
                    state.commit()
                } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    startNote()
                } else {
                    askMic.launch(Manifest.permission.RECORD_AUDIO)
                }
            },
            onPlay = { path ->
                Player.toggle(path) { playingNote = Player.playingPath }
                playingNote = Player.playingPath
            },
            onDelete = { path ->
                Player.stop()
                playingNote = null
                state.page?.audioPath = null
                runCatching { File(path).delete() }
                state.commit()
            },
        )
        Box(Modifier.weight(1f)) {
            Row(Modifier.fillMaxSize()) {
                PageStrip(state, nb)
                Box(Modifier.weight(1f)) {
                    PageCanvas(
                        state = state, pdf = pdf,
                        onRequestText = { at, sticky -> textAt = at to sticky; textValue = "" },
                        onRequestEditText = { id ->
                            editId = id
                            textValue = state.page?.texts?.firstOrNull { it.id == id }?.text ?: ""
                        },
                        onRequestImage = { at -> pendingImage = at; pickImage.launch(arrayOf("image/*")) },
                    )
                    state.openPopover?.let { open ->
                        PenPalette(state, open, Modifier.align(Alignment.TopStart).padding(12.dp))
                    }
                    if (state.selection.isNotEmpty()) {
                        SelectionBar(state, Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp))
                    }
                    if (state.studyOpen) StudyOverlay(state)
                }
                if (state.showCards) CardsPanel(state)
                if (state.showLayers) LayersPanel(state)
            }
        }
        Spacer(Modifier.height(insets.bottom))
    }

    DropdownMenu(exportMenu, onDismissRequest = { exportMenu = false }) {
        DropdownMenuItem(text = { Text("Export this page as PNG", fontSize = 13.sp) }, onClick = {
            exportMenu = false
            val p = page
            if (p == null) {
                state.notice = "This notebook has no page to export yet."
            } else {
                val name = Export.safeName("${nb.title}-page${state.pageIndex + 1}", "png")
                val f = Export.cacheFile(context, name)
                val wrote = runCatching {
                    val bmp = Export.pageBitmap(p, pdf)
                    f.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }.isSuccess
                if (wrote) Export.share(context, f, "image/png")
                else state.notice = "The page could not be written to a file. Try again, or free some space on the tablet."
            }
        })
        DropdownMenuItem(text = { Text("Export notebook file (.inksync)", fontSize = 13.sp) }, onClick = {
            exportMenu = false
            // Only reads the notebook, so what is on the tablet is left exactly as it is.
            val f = state.exportCurrentNotebook()
            if (f != null) Export.share(context, f, "application/zip")
        })
        DropdownMenuItem(text = { Text("Export notebook as PDF", fontSize = 13.sp) }, onClick = {
            exportMenu = false
            val name = Export.safeName(nb.title, "pdf")
            val f = Export.cacheFile(context, name)
            val out = Export.notebookPdf(nb, { p ->
                if (p.pdfPage >= 0) state.store.renderPdfPage(nb.pdfPath, p.pdfPage, 1400) else null
            }, f)
            if (out != null) Export.share(context, out, "application/pdf")
            else state.notice = "The PDF export failed. Nothing was shared."
        })
    }

    if (renameOpen) {
        var title by remember { mutableStateOf(nb.title) }
        AlertDialog(
            onDismissRequest = { renameOpen = false },
            title = { Text("Notebook name", fontSize = 15.sp) },
            text = {
                BasicTextField(
                    value = title, onValueChange = { title = it },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = Palette.TextPrimary),
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Background).padding(10.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = { nb.title = title.ifBlank { "Untitled" }; state.commit(); state.reload(); renameOpen = false }) {
                    Text("Save", fontSize = 13.sp)
                }
            },
            dismissButton = { TextButton(onClick = { renameOpen = false }) { Text("Cancel", fontSize = 13.sp) } },
        )
    }

    if (state.searchOpen) {
        AlertDialog(
            onDismissRequest = { state.searchOpen = false },
            title = { Text("Search this PDF", fontSize = 15.sp) },
            text = {
                Column {
                    BasicTextField(
                        value = state.searchQuery,
                        onValueChange = { state.searchQuery = it; state.searchRan = false },
                        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = Palette.TextPrimary),
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                            .background(Palette.Background).padding(10.dp),
                    )
                    Spacer(Modifier.height(10.dp))
                    when {
                        !state.searchRan -> Text("Type a word and press Search.", fontSize = 12.sp, color = Palette.TextTertiary)
                        state.searchHits.isEmpty() -> Text("Nothing found for that word.", fontSize = 12.sp, color = Palette.TextTertiary)
                        else -> LazyColumn(Modifier.heightIn(max = 260.dp)) {
                            itemsIndexed(state.searchHits) { _, hit ->
                                Column(
                                    Modifier.fillMaxWidth().clickable {
                                        if (state.goToPdfPage(hit.page)) state.searchOpen = false
                                        else state.notice = "PDF page ${hit.page + 1} has no page in this notebook yet."
                                    }.padding(vertical = 6.dp),
                                ) {
                                    Text("PDF page ${hit.page + 1}", fontSize = 11.sp, color = Palette.Accent)
                                    Text(hit.snippet, fontSize = 12.sp, color = Palette.TextSecondary, maxLines = 3)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { state.runSearch() }) { Text("Search", fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { state.searchOpen = false }) { Text("Close", fontSize = 13.sp) }
            },
        )
    }

    if (state.showVersions) {
        val stamps = state.versions()
        AlertDialog(
            onDismissRequest = { state.showVersions = false },
            title = { Text("Saved versions", fontSize = 15.sp) },
            text = {
                Column {
                    if (stamps.isEmpty()) {
                        Text(
                            "No versions yet. One is kept every few minutes as you work, so a page you change can be brought back.",
                            fontSize = 13.sp,
                        )
                    } else {
                        for (s in stamps.take(10)) {
                            Row(
                                Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(versionLabel(s), fontSize = 13.sp, color = Palette.TextPrimary, modifier = Modifier.weight(1f))
                                Text(
                                    "Restore", fontSize = 12.sp, color = Palette.Accent,
                                    modifier = Modifier.clickable {
                                        state.restoreVersion(s)
                                        state.showVersions = false
                                    }.padding(horizontal = 6.dp),
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { state.showVersions = false }) { Text("Close", fontSize = 13.sp) }
            },
        )
    }

    if (state.confirmDeletePage) {
        val p = state.page
        val ink = p?.strokes?.size ?: 0
        val notes = p?.texts?.size ?: 0
        AlertDialog(
            onDismissRequest = { state.confirmDeletePage = false },
            title = { Text("Delete page ${state.pageIndex + 1}?", fontSize = 15.sp) },
            text = {
                Text(
                    if (ink + notes == 0) "This page is empty. Deleting it cannot be undone."
                    else "It has $ink strokes and $notes notes. Undo brings it back if you change your mind.",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { state.confirmDeletePage = false; state.deletePage() }) {
                    Text("Delete", fontSize = 13.sp, color = Palette.Danger)
                }
            },
            dismissButton = {
                TextButton(onClick = { state.confirmDeletePage = false }) { Text("Keep it", fontSize = 13.sp) }
            },
        )
    }

    textAt?.let { (at, sticky) ->
        AlertDialog(
            onDismissRequest = { textAt = null },
            title = { Text(if (sticky) "Sticky note" else "Text box", fontSize = 15.sp) },
            text = {
                BasicTextField(
                    value = textValue, onValueChange = { textValue = it },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = Palette.TextPrimary),
                    modifier = Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(8.dp))
                        .background(Palette.Background).padding(10.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val p = state.page
                    if (p != null && textValue.isNotBlank()) {
                        state.snapshot()
                        p.texts.add(
                            TextItem(
                                System.currentTimeMillis(), at.x, at.y, textValue, 12f,
                                state.color.toArgb(), LayerId.Annotation, sticky,
                            ),
                        )
                        state.commit()
                        // The page is drawn from the model, so the sheet has to be told to repaint:
                        // a change that comes from a dialog is not a touch and would wait for one.
                        state.paint++
                    }
                    textAt = null
                }) { Text("Place", fontSize = 13.sp) }
            },
            dismissButton = { TextButton(onClick = { textAt = null }) { Text("Cancel", fontSize = 13.sp) } },
        )
    }

    // Editing a note that is already on the page: the same box, the same place, the same layer.
    // Saving an empty note removes it, which is how a note is taken back without the eraser.
    editId?.let { id ->
        val item = state.page?.texts?.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { editId = null },
            title = { Text(if (item?.sticky == true) "Edit sticky note" else "Edit text", fontSize = 15.sp) },
            text = {
                BasicTextField(
                    value = textValue, onValueChange = { textValue = it },
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 14.sp, color = Palette.TextPrimary),
                    modifier = Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(8.dp))
                        .background(Palette.Background).padding(10.dp),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val p = state.page
                    val t = p?.texts?.firstOrNull { it.id == id }
                    if (p != null && t != null) {
                        state.snapshot()
                        if (textValue.isBlank()) p.texts.remove(t) else t.text = textValue
                        state.commit()
                        state.paint++
                    }
                    editId = null
                }) { Text("Save", fontSize = 13.sp) }
            },
            dismissButton = { TextButton(onClick = { editId = null }) { Text("Cancel", fontSize = 13.sp) } },
        )
    }
}

@Composable
private fun NotebookTopBar(state: AppState, nb: Notebook, onBack: () -> Unit, onRename: () -> Unit, onExport: () -> Unit) {
    var pageMenu by remember { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(Palette.Surface).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                Icon(Glyph.Back, Palette.TextPrimary, 18)
            }
            Spacer(Modifier.width(4.dp))
            Column(Modifier.weight(1f).clickable(onClick = onRename)) {
                Text(nb.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    nb.tags.joinToString(" ") { "#$it" }.ifEmpty { "Tap to rename" },
                    fontSize = 10.5.sp, color = Palette.TextTertiary, maxLines = 1,
                )
            }
            Text(
                "Present", fontSize = 11.5.sp, color = Palette.Accent,
                modifier = Modifier.clickable { state.startPresenting() }.padding(horizontal = 8.dp),
            )
            Text(
                "Full", fontSize = 11.5.sp, color = Palette.Accent,
                modifier = Modifier.clickable { state.fullscreen = true }.padding(horizontal = 8.dp),
            )
            Text(
                "History", fontSize = 11.5.sp, color = Palette.Accent,
                modifier = Modifier.clickable { state.showVersions = true }.padding(horizontal = 8.dp),
            )
            Text(
                "Search", fontSize = 11.5.sp, color = Palette.Accent,
                modifier = Modifier.clickable { state.searchOpen = true }.padding(horizontal = 8.dp),
            )
            IconButtonBox(Glyph.Undo, state.undoCount > 0) { state.undo() }
            IconButtonBox(Glyph.Redo, state.redoCount > 0) { state.redo() }
            Spacer(Modifier.width(10.dp))
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Background).padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Page ${state.pageIndex + 1} of ${nb.pages.size}",
                    fontSize = 11.5.sp, color = Palette.TextSecondary,
                    modifier = Modifier.clickable { pageMenu = true },
                )
                Text("v", fontSize = 9.sp, color = Palette.TextTertiary, modifier = Modifier.padding(start = 3.dp).clickable { pageMenu = true })
                DropdownMenu(expanded = pageMenu, onDismissRequest = { pageMenu = false }) {
                    DropdownMenuItem(text = { Text("Duplicate this page", fontSize = 13.sp) }, onClick = {
                        pageMenu = false
                        state.duplicateCurrentPage()
                    })
                    DropdownMenuItem(text = { Text("Move this page up", fontSize = 13.sp) }, onClick = {
                        pageMenu = false
                        state.moveCurrentPage(-1)
                    })
                    DropdownMenuItem(text = { Text("Move this page down", fontSize = 13.sp) }, onClick = {
                        pageMenu = false
                        state.moveCurrentPage(1)
                    })
                    DropdownMenuItem(text = { Text("Delete this page", fontSize = 13.sp) }, onClick = {
                        pageMenu = false
                        state.confirmDeletePage = true
                    })
                }
            }
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("-", fontSize = 15.sp, color = if (state.zoomLocked) Palette.TextTertiary else Palette.TextSecondary, modifier = Modifier.clickable {
                    state.zoomStep(false)
                }.padding(horizontal = 5.dp))
                Box {
                    Text(
                        "${state.zoomPercent}%", fontSize = 11.5.sp,
                        color = if (state.zoomLocked) Palette.Accent else Palette.TextSecondary,
                        modifier = Modifier.width(46.dp).clickable { state.showZoomMenu = true }.padding(vertical = 2.dp),
                    )
                    DropdownMenu(expanded = state.showZoomMenu, onDismissRequest = { state.showZoomMenu = false }) {
                        ZoomItem("Fit to width") { state.fitToWidth(); state.showZoomMenu = false }
                        ZoomItem("Fit to page") { state.fitToPage(); state.showZoomMenu = false }
                        ZoomItem("50%") { state.setScale(0.5f); state.showZoomMenu = false }
                        ZoomItem("75%") { state.setScale(0.75f); state.showZoomMenu = false }
                        ZoomItem("100%  actual size") { state.actualSize(); state.showZoomMenu = false }
                        ZoomItem("125%") { state.setScale(1.25f); state.showZoomMenu = false }
                        ZoomItem("150%") { state.setScale(1.5f); state.showZoomMenu = false }
                        ZoomItem("200%") { state.setScale(2f); state.showZoomMenu = false }
                        ZoomItem("300%") { state.setScale(3f); state.showZoomMenu = false }
                    }
                }
                Text("+", fontSize = 15.sp, color = if (state.zoomLocked) Palette.TextTertiary else Palette.TextSecondary, modifier = Modifier.clickable {
                    state.zoomStep(true)
                }.padding(horizontal = 5.dp))
                Box(
                    Modifier.padding(start = 4.dp).size(26.dp).clip(RoundedCornerShape(6.dp))
                        .clickable { state.zoomLocked = !state.zoomLocked },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Glyph.Lock, if (state.zoomLocked) Palette.Accent else Palette.TextTertiary, 14)
                }
            }
            Spacer(Modifier.width(6.dp))
            IconButtonBox(Glyph.Cards, true, active = state.showCards) { state.showCards = !state.showCards }
            IconButtonBox(Glyph.Layers, true, active = state.showLayers) { state.showLayers = !state.showLayers }
            IconButtonBox(Glyph.Export, true) { onExport() }
        }
        Box(Modifier.height(1.dp).fillMaxWidth().background(Palette.Divider))
    }
}

@Composable
private fun IconButtonBox(g: Glyph, enabled: Boolean, active: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(34.dp).clip(RoundedCornerShape(8.dp))
            .background(if (active) Palette.AccentSoft else Color.Transparent)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(g, if (!enabled) Palette.TextTertiary.copy(alpha = 0.4f) else if (active) Palette.Accent else Palette.TextSecondary, 17)
    }
}

@Composable
private fun ToolRow(state: AppState) {
    val tools = listOf(
        Tool.Pen to Glyph.Pen, Tool.Highlighter to Glyph.Highlighter, Tool.Eraser to Glyph.Eraser,
        Tool.Lasso to Glyph.Lasso, Tool.Shape to Glyph.Shapes, Tool.Text to Glyph.Text,
        Tool.Sticky to Glyph.Sticky, Tool.Image to Glyph.Image, Tool.Tape to Glyph.Tape,
        Tool.Hand to Glyph.Hand,
    )
    Column {
        Row(
            Modifier.fillMaxWidth().height(58.dp).background(Palette.Surface)
                .horizontalScroll(rememberScrollState()).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for ((t, g) in tools) {
                val active = state.tool == t
                Column(
                    Modifier.width(66.dp).height(46.dp).clip(RoundedCornerShape(9.dp))
                        .background(if (active) Palette.AccentSoft else Color.Transparent)
                        .clickable { state.toolTapped(t) },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Icon(g, if (active) Palette.Accent else Palette.TextSecondary, 18)
                    Spacer(Modifier.height(2.dp))
                    Text(t.label, fontSize = 9.5.sp, color = if (active) Palette.Accent else Palette.TextSecondary, maxLines = 1)
                }
            }
        }
        Box(Modifier.height(1.dp).fillMaxWidth().background(Palette.Divider))
    }
}

/**
 * One voice note per page: record, play back, delete. The file sits next to the notebook, so it
 * travels with the notebook folder and survives a reload.
 */
@Composable
private fun VoiceRow(
    state: AppState,
    recording: Boolean,
    playingPath: String?,
    onMic: () -> Unit,
    onPlay: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val path = state.page?.audioPath
    Row(
        Modifier.fillMaxWidth().background(Palette.Surface).padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(30.dp).clip(RoundedCornerShape(8.dp))
                .background(if (recording) Palette.Danger else Palette.Background)
                .clickable(onClick = onMic),
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (recording) Glyph.Stop else Glyph.Mic, if (recording) Color.White else Palette.TextSecondary, 15)
        }
        Spacer(Modifier.width(8.dp))
        if (path == null) {
            Text(
                if (recording) "Recording this page..." else "No voice note on this page",
                fontSize = 11.5.sp, color = if (recording) Palette.Danger else Palette.TextTertiary,
            )
        } else {
            Text("Voice note", fontSize = 11.5.sp, color = Palette.TextSecondary)
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(Palette.Background)
                    .clickable { onPlay(path) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(if (playingPath == path) Glyph.Stop else Glyph.Play, Palette.Accent, 13)
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(26.dp).clip(RoundedCornerShape(7.dp)).background(Palette.Background)
                    .clickable { onDelete(path) },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Glyph.Trash, Palette.Danger, 13)
            }
            if (recording) {
                Spacer(Modifier.width(8.dp))
                Text("recording over this note...", fontSize = 11.sp, color = Palette.Danger)
            }
        }
        Spacer(Modifier.weight(1f))
        Text(
            "Saved inside the notebook file", fontSize = 10.sp, color = Palette.TextTertiary,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
    }
    Box(Modifier.height(1.dp).fillMaxWidth().background(Palette.Divider))
}

@Composable
private fun PenPalette(state: AppState, tool: Tool, modifier: Modifier) {
    Column(
        modifier.width(280.dp).clip(RoundedCornerShape(12.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp)).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tool.label.uppercase(), fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(Palette.Background)
                    .clickable { state.closePopover() },
                contentAlignment = Alignment.Center,
            ) { Icon(Glyph.Close, Palette.TextSecondary, 12) }
        }
        Spacer(Modifier.height(8.dp))
        if (tool == Tool.Pen || tool == Tool.Highlighter) {
            Text("PEN TYPE", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (p in PenType.values()) {
                    Column(
                        Modifier.weight(1f).clip(RoundedCornerShape(7.dp))
                            .background(if (state.pen == p) Palette.AccentSoft else Palette.Background)
                            .clickable { state.pen = p }.padding(vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.height(14.dp).fillMaxWidth(), contentAlignment = Alignment.Center) {
                            androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(12.dp)) {
                                val y = size.height / 2f
                                val w = when (p) {
                                    PenType.Fountain -> 4f
                                    PenType.Ballpoint -> 2.5f
                                    PenType.Calligraphy -> 3.5f
                                    PenType.Brush -> 5f
                                    PenType.Pencil -> 2f
                                }
                                drawLine(state.color, androidx.compose.ui.geometry.Offset(size.width * 0.2f, y), androidx.compose.ui.geometry.Offset(size.width * 0.8f, y), w)
                            }
                        }
                        Text(p.label, fontSize = 7.5.sp, color = Palette.TextSecondary, maxLines = 1)
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
        }
        Text("THICKNESS  ${String.format("%.1f", state.widthMm)} mm", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary)
        Spacer(Modifier.height(2.dp))
        ThinSlider(state.widthMm, 0.1f..5f, onChange = { state.widthMm = it })
        Spacer(Modifier.height(8.dp))
        Text("SMOOTHING  ${(state.smoothing * 100).toInt()}%", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary)
        ThinSlider(state.smoothing, 0f..1f, onChange = { state.smoothing = it })
        ToggleRow("Pressure sensitivity", state.pressure) { state.pressure = it }
        Spacer(Modifier.height(4.dp))
        Text("PALM REJECTION", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary)
        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (m in PalmSensitivity.values()) {
                Box(
                    Modifier.clip(RoundedCornerShape(6.dp))
                        .background(if (state.palmSensitivity == m) Palette.AccentSoft else Palette.Background)
                        .clickable { state.palmSensitivity = m }.padding(horizontal = 6.dp, vertical = 5.dp),
                ) { Text(m.label, fontSize = 9.5.sp, color = Palette.TextSecondary) }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text("COLOUR", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (c in Palette.swatches.take(8)) {
                Box(
                    Modifier.size(22.dp).clip(CircleShape).background(c)
                        .border(if (state.color == c) 2.dp else 1.dp, if (state.color == c) Palette.Accent else Palette.Divider, CircleShape)
                        .clickable { state.color = c },
                )
            }
        }
        if (tool == Tool.Eraser) {
            Spacer(Modifier.height(10.dp))
            Text("ERASER", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary)
            Spacer(Modifier.height(4.dp))
            for (m in EraserMode.values()) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .background(if (state.eraser == m) Palette.AccentSoft else Color.Transparent)
                        .clickable { state.eraser = m }.padding(horizontal = 6.dp, vertical = 6.dp),
                ) { Text(m.label, fontSize = 11.sp, color = Palette.TextSecondary) }
            }
            Spacer(Modifier.height(10.dp))
            val ringPx = (2f * state.eraserRadiusMm * UNITS_PER_MM * state.scale).toInt()
            Text(
                "SIZE  ${String.format("%.1f", state.eraserRadiusMm)} mm  ($ringPx px on screen)",
                fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary,
            )
            Spacer(Modifier.height(2.dp))
            ThinSlider(state.eraserRadiusMm, 0.5f..8f, onChange = { state.eraserRadiusMm = it })
        }
        if (tool == Tool.Shape) {
            Spacer(Modifier.height(10.dp))
            Text("SHAPE", fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary)
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (s in ShapeKind.values()) {
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(if (state.shape == s) Palette.AccentSoft else Palette.Background)
                            .clickable { state.shape = s }.padding(horizontal = 6.dp, vertical = 5.dp),
                    ) { Text(s.label, fontSize = 9.5.sp, color = Palette.TextSecondary) }
                }
            }
        }
    }
}

@Composable
private fun ToggleRow(label: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 11.sp, color = Palette.TextSecondary, modifier = Modifier.weight(1f))
        Box(
            Modifier.width(36.dp).height(20.dp).clip(CircleShape)
                .background(if (on) Palette.Accent else Palette.GridLine)
                .clickable { onChange(!on) },
            contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
        ) {
            Box(
                Modifier.padding(horizontal = 2.dp).size(16.dp).clip(CircleShape)
                    .background(Color.White)
                    .border(1.dp, if (on) Palette.Accent else Palette.Divider, CircleShape),
            )
        }
    }
}

@Composable
private fun LayersPanel(state: AppState) {
    Column(
        Modifier.width(216.dp).fillMaxHeight().background(Palette.Surface).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Layers", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(26.dp).clip(RoundedCornerShape(6.dp)).clickable { state.showLayers = false }, contentAlignment = Alignment.Center) {
                Icon(Glyph.Close, Palette.TextSecondary, 13)
            }
        }
        Spacer(Modifier.height(10.dp))
        for (l in listOf(LayerId.Annotation, LayerId.Ink, LayerId.Base)) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Background).padding(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(l.label, fontSize = 10.5.sp, color = Palette.TextPrimary, modifier = Modifier.weight(1f), maxLines = 2)
                    Box(Modifier.size(22.dp).clickable {
                        state.layerVisible[l] = !(state.layerVisible[l] ?: true)
                    }, contentAlignment = Alignment.Center) {
                        Icon(if (state.layerVisible[l] == true) Glyph.Eye else Glyph.EyeOff, Palette.TextSecondary, 13)
                    }
                    Box(Modifier.size(22.dp).clickable {
                        state.layerLocked[l] = !(state.layerLocked[l] ?: false)
                    }, contentAlignment = Alignment.Center) {
                        Icon(if (state.layerLocked[l] == true) Glyph.Lock else Glyph.Unlock, if (state.layerLocked[l] == true) Palette.Accent else Palette.TextSecondary, 13)
                    }
                }
                ThinSlider(state.layerAlpha[l] ?: 1f, 0.1f..1f, onChange = { state.layerAlpha[l] = it })
            }
            Spacer(Modifier.height(8.dp))
        }
        Spacer(Modifier.height(10.dp))
        Text(
            "PAPER UNDER THIS PAGE",
            fontSize = 9.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextTertiary,
        )
        Spacer(Modifier.height(6.dp))
        // Two per row: three do not fit this panel, and a chip that does not fit is drawn as a
        // column of single letters instead of wrapping.
        for (row in PaperTemplate.values().toList().chunked(2)) {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (t in row) {
                    Box(
                        Modifier.clip(RoundedCornerShape(6.dp))
                            .background(if (state.page?.template == t) Palette.AccentSoft else Palette.Background)
                            .clickable { state.setTemplate(t) }
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                    ) { Text(t.label, fontSize = 9.5.sp, color = Palette.TextSecondary) }
                }
            }
        }
        Spacer(Modifier.weight(1f))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { state.confirmDeletePage = true }.padding(8.dp)) {
            Icon(Glyph.Trash, Palette.Danger, 13)
            Spacer(Modifier.width(6.dp))
            Text("Delete this page", fontSize = 11.sp, color = Palette.Danger)
        }
    }
}

@Composable
private fun PageStrip(state: AppState, nb: Notebook) {
    Column(Modifier.width(118.dp).fillMaxHeight().background(Palette.Background).padding(8.dp)) {
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            itemsIndexed(nb.pages) { i, p ->
                val bmp = remember(p.id, p.strokes.size, p.texts.size) {
                    Render.thumbOf(p, null, 190, 268)
                }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .border(if (i == state.pageIndex) 2.dp else 1.dp, if (i == state.pageIndex) Palette.Accent else Palette.Divider, RoundedCornerShape(6.dp))
                        .clickable { state.pageIndex = i }.padding(4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.foundation.Image(
                        bmp.asImageBitmap(), null,
                        Modifier.fillMaxWidth().height(128.dp).clip(RoundedCornerShape(3.dp)),
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    )
                    Text("${i + 1}", fontSize = 9.5.sp, color = Palette.TextTertiary)
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(7.dp)).background(Palette.Surface)
                .clickable { state.addPage() }.padding(vertical = 8.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Plus, Palette.Accent, 12)
            Spacer(Modifier.width(4.dp))
            Text("Add Page", fontSize = 10.sp, color = Palette.Accent)
        }
    }
}

@Composable
private fun SelectionBar(state: AppState, modifier: Modifier) {
    Row(
        modifier.clip(RoundedCornerShape(12.dp)).background(Palette.TextPrimary).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("${state.selection.size} strokes - drag inside the box to move", fontSize = 11.sp, color = Color.White)
        for (c in Palette.swatches.take(6)) {
            Box(Modifier.size(18.dp).clip(CircleShape).background(c).clickable {
                val p = state.page ?: return@clickable
                state.snapshot()
                for (s in p.strokes) if (s.id in state.selection) {
                    val idx = p.strokes.indexOf(s)
                    p.strokes[idx] = Stroke(s.id, s.tool, s.pen, c.toArgb(), s.alpha, s.baseWidth, s.layer, s.points.toMutableList(), s.shape)
                }
                state.commit()
            })
        }
        Text("Duplicate", fontSize = 11.sp, color = Color.White, modifier = Modifier.clickable {
            val p = state.page ?: return@clickable
            if (state.selection.isEmpty()) return@clickable
            state.snapshot()
            var next = System.currentTimeMillis()
            val ids = duplicateSelection(p, state.selection, 28f, 28f) { next++ }
            state.selection = ids
            state.commit()
            state.paint++
        })
        Text("Delete", fontSize = 11.sp, color = Color(0xFFFCA5A5), modifier = Modifier.clickable {
            val p = state.page ?: return@clickable
            state.snapshot()
            p.strokes.removeAll { it.id in state.selection }
            state.selection = emptySet()
            state.commit()
        })
        Text("Done", fontSize = 11.sp, color = Color.White, modifier = Modifier.clickable { state.selection = emptySet() })
    }
}

/**
 * A thin, precise slider. The Material slider draws an oversized track and a bar thumb that read
 * as a blob at pen widths, so this draws a 4dp track and a small round knob instead.
 */
@Composable
private fun ThinSlider(
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val span = (range.endInclusive - range.start).takeIf { it != 0f } ?: 1f
    var widthPx by remember { mutableStateOf(1f) }
    fun valueAt(x: Float): Float = range.start + (x / widthPx).coerceIn(0f, 1f) * span
    val frac = ((value - range.start) / span).coerceIn(0f, 1f)
    Box(
        modifier
            .fillMaxWidth()
            .height(26.dp)
            .onSizeChanged { widthPx = it.width.toFloat().coerceAtLeast(1f) }
            .pointerInput(range) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    onChange(valueAt(down.position.x))
                    down.consume()
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) break
                        onChange(valueAt(change.position.x))
                        change.consume()
                    }
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val cy = size.height / 2f
            val knob = 7.dp.toPx()
            val trackH = 4.dp.toPx()
            val left = knob
            val usable = (size.width - knob * 2).coerceAtLeast(1f)
            drawRoundRect(
                color = Palette.GridLine,
                topLeft = Offset(left, cy - trackH / 2f),
                size = Size(usable, trackH),
                cornerRadius = CornerRadius(trackH / 2f),
            )
            drawRoundRect(
                color = Palette.Accent,
                topLeft = Offset(left, cy - trackH / 2f),
                size = Size(usable * frac, trackH),
                cornerRadius = CornerRadius(trackH / 2f),
            )
            drawCircle(Palette.Accent, knob, Offset(left + usable * frac, cy))
            drawCircle(Color.White, knob - 2.dp.toPx() / 2f, Offset(left + usable * frac, cy))
        }
    }
}

/** One row of the zoom menu. */
@Composable
private fun ZoomItem(label: String, onClick: () -> Unit) {
    DropdownMenuItem(text = { Text(label, fontSize = 12.5.sp, color = Palette.TextPrimary) }, onClick = onClick)
}

/**
 * The page full screen, for showing someone what is on it.
 *
 * The pen still writes on the page, and the laser is a dot that follows the finger and is never
 * saved, so pointing at something cannot leave a mark. One or the other is on at a time: the laser
 * sits above the sheet, so while it is on it takes the touch.
 */
@Composable
private fun PresentView(state: AppState, pdf: Bitmap?) {
    val page = state.page
    val total = state.open?.pages?.size ?: 0
    Box(Modifier.fillMaxSize().background(Color(0xFF0B0D11))) {
        if (page != null) {
            PageCanvas(state = state, pdf = pdf, onRequestText = { _, _ -> }, onRequestImage = { })
        }
        if (state.laserOn) LaserLayer(state)
        Row(
            Modifier.align(Alignment.TopEnd).padding(14.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PresentChip("Pen", !state.laserOn) { state.laserOn = false }
            PresentChip("Laser", state.laserOn) { state.laserOn = true }
            PresentChip("Exit", false) { state.stopPresenting() }
        }
        Row(
            Modifier.align(Alignment.BottomCenter).padding(bottom = 18.dp)
                .clip(RoundedCornerShape(12.dp)).background(Color(0xCC11151C)).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text("Prev", fontSize = 12.sp, color = if (state.pageIndex > 0) Color.White else Color(0xFF5A6472),
                modifier = Modifier.clickable { state.presentPrev() })
            Text("Page ${state.pageIndex + 1} of $total", fontSize = 12.sp, color = Color.White)
            Text("Next", fontSize = 12.sp, color = if (state.pageIndex < total - 1) Color.White else Color(0xFF5A6472),
                modifier = Modifier.clickable { state.presentNext() })
        }
    }
}

@Composable
private fun PresentChip(label: String, active: Boolean, onClick: () -> Unit) {
    Text(
        label, fontSize = 11.5.sp,
        color = if (active) Color.White else Color(0xFFB6BFCC),
        modifier = Modifier.clip(RoundedCornerShape(8.dp))
            .background(if (active) Palette.Accent else Color(0xCC11151C))
            .clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
    )
}

/** The laser dot. It is drawn above the sheet and never added to the page. */
@Composable
private fun LaserLayer(state: AppState) {
    var dot by remember { mutableStateOf<Offset?>(null) }
    Canvas(
        Modifier.fillMaxSize().pointerInput(state.laserOn) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                dot = down.position
                down.consume()
                while (true) {
                    val event = awaitPointerEvent()
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    dot = change.position
                    change.consume()
                    if (!change.pressed) break
                }
            }
        },
    ) {
        val d = dot ?: return@Canvas
        drawCircle(Color(0xFFFF3B30), radius = 18f, center = d, alpha = 0.25f)
        drawCircle(Color(0xFFFF3B30), radius = 7f, center = d, alpha = 0.95f)
    }
}
