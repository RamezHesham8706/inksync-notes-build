package com.ramez.inksync

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun ago(ms: Long): String {
    val diff = (System.currentTimeMillis() - ms) / 1000
    return when {
        diff < 60 -> "just now"
        diff < 3600 -> "${diff / 60}m ago"
        diff < 86400 -> "${diff / 3600}h ago"
        else -> "${diff / 86400}d ago"
    }
}

@Composable
fun LibraryScreen(state: AppState, insets: SystemInsets) {
    val context = LocalContext.current
    val pickPdf = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) state.importPdf(uri)
    }
    val pickBundle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) state.importNotebookFile(uri)
    }
    // Receiving over Wi-Fi only runs while the user has started it, and the app is in front.
    val receiver = state.syncReceiver
    var syncOpen by remember { mutableStateOf(false) }
    var syncCode by remember { mutableStateOf("") }
    var syncStatus by remember { mutableStateOf(receiver.status) }
    LaunchedEffect(syncOpen) {
        while (syncOpen) {
            syncStatus = receiver.status
            val arrived = receiver.lastImport
            if (arrived != null) {
                receiver.lastImport = null
                if (arrived.duplicateOf != null) {
                    state.pendingImport = arrived
                } else {
                    state.reload()
                    state.notice = "\"${arrived.notebook?.title ?: "Notebook"}\" arrived over Wi-Fi"
                }
            }
            delay(400)
        }
    }
    if (syncOpen) {
        AlertDialog(
            onDismissRequest = { syncOpen = false; receiver.stop() },
            title = { Text("Sync over Wi-Fi", fontSize = 15.sp) },
            text = {
                Column {
                    if (receiver.running) {
                        Text("On the other device open InkSync, tap Sync, and type this code:", fontSize = 13.sp)
                        Spacer(Modifier.height(8.dp))
                        Text(syncCode, fontSize = 26.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
                        Spacer(Modifier.height(8.dp))
                        Text("This tablet: ${LanSync.localAddresses().joinToString(", ")}", fontSize = 12.sp, color = Palette.TextSecondary)
                    } else {
                        Text(
                            "Send a notebook from another device on the same Wi-Fi. Nothing runs in the " +
                                "background: receiving starts when you tap Start and stops when you tap Stop.",
                            fontSize = 13.sp,
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Text(syncStatus, fontSize = 12.sp, color = Palette.TextSecondary)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (receiver.running) {
                        receiver.stop()
                    } else {
                        syncCode = (1000..9999).random().toString()
                        if (!receiver.start(syncCode)) syncCode = ""
                    }
                    syncStatus = receiver.status
                }) { Text(if (receiver.running) "Stop" else "Start receiving", fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { syncOpen = false; receiver.stop() }) { Text("Close", fontSize = 13.sp) }
            },
        )
    }
    var release by remember { mutableStateOf<Updater.Release?>(null) }
    var busy by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        release = withContext(Dispatchers.IO) { Updater.check(BuildConfig.VERSION_CODE) }
    }

    val pending = state.pendingImport
    if (pending != null) {
        AlertDialog(
            onDismissRequest = { state.resolveImport(true) },
            title = { Text("This notebook is already here", fontSize = 15.sp) },
            text = {
                Text(
                    state.importComparison(pending) +
                        "\n\nReplace the copy on this tablet with the file, or keep both?",
                    fontSize = 13.sp,
                )
            },
            confirmButton = {
                TextButton(onClick = { state.resolveImport(false) }) { Text("Replace my copy", fontSize = 13.sp) }
            },
            dismissButton = {
                TextButton(onClick = { state.resolveImport(true) }) { Text("Keep both", fontSize = 13.sp) }
            },
        )
    }

    Box(Modifier.fillMaxSize().background(Palette.Background)) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = insets.top, bottom = insets.bottom, end = insets.end)) {
            val wide = maxWidth >= 720.dp
            Row(Modifier.fillMaxSize()) {
                if (wide) {
                    Sidebar(
                        state,
                        onImport = { pickPdf.launch(arrayOf("application/pdf")) },
                        onImportBundle = { pickBundle.launch(arrayOf("*/*")) },
                        onSync = { syncOpen = true },
                    )
                    Box(Modifier.width(1.dp).fillMaxHeight().background(Palette.Divider))
                }
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    LibraryTopBar(state, wide)
                    val r = release
                    val message = note ?: state.notice
                    if (r != null || message != null) {
                        Row(
                            Modifier.fillMaxWidth().background(Palette.AccentSoft).padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                message ?: "InkSync Notes ${r?.versionName.orEmpty()} is available",
                                fontSize = 12.sp, color = Palette.TextPrimary, modifier = Modifier.weight(1f),
                            )
                            if (r != null) {
                                Text(
                                    if (busy) "Downloading..." else "Install",
                                    fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.Accent,
                                    modifier = Modifier.clickable(enabled = !busy) {
                                        busy = true; note = null
                                        scope.launch {
                                            val file = withContext(Dispatchers.IO) { Updater.download(context, r) }
                                            busy = false
                                            if (file != null) Updater.install(context, file)
                                            else note = "Download failed. Check the connection and try again."
                                        }
                                    },
                                )
                            } else {
                                Text(
                                    "Dismiss", fontSize = 12.sp, color = Palette.TextSecondary,
                                    modifier = Modifier.clickable { note = null; state.notice = null },
                                )
                            }
                        }
                    }
                    Box(Modifier.weight(1f)) {
                        LibraryContent(state, wide, onImport = { pickPdf.launch(arrayOf("application/pdf")) })
                    }
                }
            }
        }
    }
}

@Composable
private fun Sidebar(state: AppState, onImport: () -> Unit, onImportBundle: () -> Unit, onSync: () -> Unit) {
    var askingNew by remember { mutableStateOf(false) }
    var newParent by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<Folder?>(null) }

    Column(Modifier.width(258.dp).fillMaxHeight().background(Palette.Surface).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = androidx.compose.ui.res.painterResource(R.drawable.ic_logo),
                contentDescription = "InkSync Notes",
                modifier = Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)),
            )
            Spacer(Modifier.width(8.dp))
            Text("InkSync Notes", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
        }
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Accent)
                .clickable { state.create(PaperTemplate.Lined) }.padding(vertical = 10.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Plus, Color.White, 16)
            Spacer(Modifier.width(6.dp))
            Text("New Notebook", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                .clickable(onClick = onImport).padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Plus, Palette.TextPrimary, 14)
            Spacer(Modifier.width(6.dp))
            Text("Import PDF", color = Palette.TextPrimary, fontSize = 13.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                .clickable(onClick = onImportBundle).padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Plus, Palette.TextPrimary, 14)
            Spacer(Modifier.width(6.dp))
            Text("Import notebook file", color = Palette.TextPrimary, fontSize = 13.sp)
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                .clickable(onClick = onSync).padding(vertical = 9.dp),
            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Plus, Palette.TextPrimary, 14)
            Spacer(Modifier.width(6.dp))
            Text("Sync over Wi-Fi", color = Palette.TextPrimary, fontSize = 13.sp)
        }
        Spacer(Modifier.height(18.dp))
        NavRow(
            "All Notebooks", Glyph.List, state.libFilter == LibraryFilter.All && state.folderFilter == null,
            state.liveNotebooks.size,
        ) {
            state.libFilter = LibraryFilter.All; state.folderFilter = null; state.tagFilter = null
        }
        NavRow("Starred", Glyph.Sticky, state.libFilter == LibraryFilter.Starred, state.liveNotebooks.count { it.starred }) {
            state.libFilter = LibraryFilter.Starred; state.folderFilter = null; state.tagFilter = null
        }
        NavRow("Trash", Glyph.Trash, state.libFilter == LibraryFilter.Trash, state.trashedNotebooks.size) {
            state.libFilter = LibraryFilter.Trash; state.folderFilter = null; state.tagFilter = null
        }
        Spacer(Modifier.height(14.dp))
        Box(Modifier.height(1.dp).fillMaxWidth().background(Palette.Divider))
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("FOLDERS", fontSize = 10.sp, color = Palette.TextTertiary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).clickable { newParent = null; askingNew = true },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Glyph.Plus, Palette.TextSecondary, 12)
            }
        }
        Spacer(Modifier.height(6.dp))
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            if (state.folders.isEmpty()) {
                Text("No folders yet. Use + to add one.", fontSize = 11.sp, color = Palette.TextTertiary, modifier = Modifier.padding(6.dp))
            }
            for (f in Folders.children(state.folders, null)) {
                FolderTree(state, f, 0, onRename = { renaming = it }, onNewChild = { newParent = it; askingNew = true })
            }
            Spacer(Modifier.height(12.dp))
            val tags = state.liveNotebooks.flatMap { it.tags }.distinct().sorted()
            if (tags.isNotEmpty()) {
                Text("TAGS", fontSize = 10.sp, color = Palette.TextTertiary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(6.dp))
                for (t in tags) {
                    val active = state.tagFilter == t
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                            .background(if (active) Palette.AccentSoft else Color.Transparent)
                            .clickable { state.tagFilter = if (active) null else t; state.libFilter = LibraryFilter.All; state.folderFilter = null }
                            .padding(horizontal = 6.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "#$t", fontSize = 12.sp, color = if (active) Palette.Accent else Palette.TextSecondary,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
            Text("PAPER", fontSize = 10.sp, color = Palette.TextTertiary, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            for (t in PaperTemplate.values()) {
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
                        .clickable { state.create(t) }.padding(horizontal = 6.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(14.dp).clip(RoundedCornerShape(3.dp)).border(1.dp, Palette.GridLineStrong, RoundedCornerShape(3.dp)))
                    Spacer(Modifier.width(8.dp))
                    Text(t.label, fontSize = 12.sp, color = Palette.TextSecondary)
                }
            }
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.AccentSoft).padding(12.dp)) {
                Column {
                    Text("On this tablet", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
                    Spacer(Modifier.height(3.dp))
                    Text("Every notebook is stored on this tablet. Export one from its menu, or sync over Wi-Fi.", fontSize = 11.sp, color = Palette.TextSecondary)
                    Spacer(Modifier.height(10.dp))
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Surface)
                            .clickable { state.toggleDark() }.padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Dark mode", fontSize = 12.sp, color = Palette.TextPrimary)
                        Spacer(Modifier.weight(1f))
                        Box(
                            Modifier.size(width = 30.dp, height = 17.dp).clip(RoundedCornerShape(9.dp))
                                .background(if (state.darkMode) Palette.Accent else Palette.GridLineStrong),
                            contentAlignment = if (state.darkMode) Alignment.CenterEnd else Alignment.CenterStart,
                        ) {
                            Box(Modifier.padding(horizontal = 2.dp).size(13.dp).clip(CircleShape).background(Palette.Surface))
                        }
                    }
                }
            }
        }
    }

    if (askingNew) {
        NameDialog(
            title = if (newParent == null) "New folder" else "New folder in " + Folders.path(state.folders, newParent),
            initial = "",
            onDone = { name -> state.createFolder(name, newParent); askingNew = false },
            onCancel = { askingNew = false },
        )
    }
    val r = renaming
    if (r != null) {
        NameDialog(
            title = "Rename folder",
            initial = r.name,
            onDone = { name -> state.renameFolder(r.id, name); renaming = null },
            onCancel = { renaming = null },
        )
    }
}

@Composable
private fun FolderTree(state: AppState, f: Folder, depth: Int, onRename: (Folder) -> Unit, onNewChild: (String) -> Unit) {
    val kids = Folders.children(state.folders, f.id)
    val open = f.id in state.openFolders
    val active = state.folderFilter == f.id && state.libFilter == LibraryFilter.All
    var menu by remember { mutableStateOf(false) }
    Column {
        Row(
            Modifier.fillMaxWidth().padding(start = (depth * 12).dp).clip(RoundedCornerShape(6.dp))
                .background(if (active) Palette.AccentSoft else Color.Transparent)
                .clickable { state.libFilter = LibraryFilter.All; state.folderFilter = f.id; state.tagFilter = null }
                .padding(horizontal = 6.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(16.dp).clickable(enabled = kids.isNotEmpty()) {
                    state.openFolders = if (open) state.openFolders - f.id else state.openFolders + f.id
                },
                contentAlignment = Alignment.Center,
            ) {
                Icon(Glyph.Chevron, Palette.TextTertiary, 10, Modifier.rotate(if (open) 90f else 0f))
            }
            Spacer(Modifier.width(4.dp))
            Box(Modifier.size(13.dp).clip(RoundedCornerShape(3.dp)).background(Palette.AccentSoft))
            Spacer(Modifier.width(7.dp))
            Text(
                f.name, fontSize = 12.sp, color = if (active) Palette.Accent else Palette.TextSecondary,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
            )
            Text(
                Folders.count(state.notebooks, state.folders, f.id).toString(),
                fontSize = 10.sp, color = Palette.TextTertiary,
            )
            Box(Modifier.size(20.dp).clickable { menu = true }, contentAlignment = Alignment.Center) {
                Text("⋮", fontSize = 12.sp, color = Palette.TextTertiary)
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("New subfolder", fontSize = 13.sp) }, onClick = { menu = false; onNewChild(f.id) })
                DropdownMenuItem(text = { Text("Rename", fontSize = 13.sp) }, onClick = { menu = false; onRename(f) })
                DropdownMenuItem(
                    text = { Text("Delete folder", fontSize = 13.sp, color = Palette.Danger) },
                    onClick = { menu = false; state.deleteFolder(f.id) },
                )
            }
        }
        if (open) {
            for (k in kids) FolderTree(state, k, depth + 1, onRename = onRename, onNewChild = onNewChild)
        }
    }
}

@Composable
private fun NavRow(label: String, glyph: Glyph, active: Boolean, count: Int, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(if (active) Palette.AccentSoft else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(glyph, if (active) Palette.Accent else Palette.TextSecondary, 15)
        Spacer(Modifier.width(9.dp))
        Text(label, fontSize = 12.5.sp, color = if (active) Palette.Accent else Palette.TextSecondary, modifier = Modifier.weight(1f))
        Text(count.toString(), fontSize = 10.5.sp, color = Palette.TextTertiary)
    }
}

@Composable
private fun LibraryTopBar(state: AppState, wide: Boolean) {
    var sortMenu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().height(58.dp).background(Palette.Surface).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f).height(34.dp).clip(RoundedCornerShape(8.dp)).background(Palette.Background).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Glyph.Search, Palette.TextTertiary, 15)
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (state.query.isEmpty()) {
                    Text("Search notes, tags, PDFs...", fontSize = 12.5.sp, color = Palette.TextTertiary)
                }
                BasicTextField(
                    value = state.query,
                    onValueChange = { state.query = it },
                    textStyle = TextStyle(fontSize = 12.5.sp, color = Palette.TextPrimary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (state.query.isNotEmpty()) {
                Box(Modifier.size(18.dp).clickable { state.query = "" }, contentAlignment = Alignment.Center) {
                    Icon(Glyph.Close, Palette.TextTertiary, 11)
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Box {
            Row(
                Modifier.clip(RoundedCornerShape(8.dp)).border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                    .clickable { sortMenu = true }.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(state.sort.label, fontSize = 11.5.sp, color = Palette.TextSecondary)
                Spacer(Modifier.width(6.dp))
                Icon(Glyph.Chevron, Palette.TextTertiary, 10, Modifier.rotate(90f))
            }
            DropdownMenu(sortMenu, onDismissRequest = { sortMenu = false }) {
                for (s in LibrarySort.values()) {
                    DropdownMenuItem(
                        text = { Text(s.label, fontSize = 13.sp, color = if (s == state.sort) Palette.Accent else Palette.TextPrimary) },
                        onClick = { state.sort = s; sortMenu = false },
                    )
                }
            }
        }
        Spacer(Modifier.width(8.dp))
        Row(Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Background).padding(2.dp)) {
            ViewButton(Glyph.Grid, state.view == LibraryView.Grid) { state.view = LibraryView.Grid }
            ViewButton(Glyph.List, state.view == LibraryView.List) { state.view = LibraryView.List }
        }
        if (wide) {
            Spacer(Modifier.width(12.dp))
            Text("${state.visibleNotebooks().size} notebooks", fontSize = 12.sp, color = Palette.TextSecondary)
        }
    }
    Box(Modifier.height(1.dp).fillMaxWidth().background(Palette.Divider))
}

@Composable
private fun ViewButton(g: Glyph, active: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(30.dp).clip(RoundedCornerShape(6.dp))
            .background(if (active) Palette.Surface else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(g, if (active) Palette.Accent else Palette.TextSecondary, 14)
    }
}

@Composable
private fun LibraryContent(state: AppState, wide: Boolean, onImport: () -> Unit) {
    val shown = state.visibleNotebooks()
    var moving by remember { mutableStateOf<Notebook?>(null) }
    val heading = when {
        state.libFilter == LibraryFilter.Trash -> "Trash"
        state.libFilter == LibraryFilter.Starred -> "Starred"
        state.tagFilter != null -> "#${state.tagFilter}"
        state.folderFilter != null -> Folders.path(state.folders, state.folderFilter)
        else -> "All Notebooks"
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) {
        if (state.libFilter == LibraryFilter.All && state.folderFilter == null && state.tagFilter == null) {
            Text("Quick Start & Templates", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
            Spacer(Modifier.height(10.dp))
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val templates = listOf(
                    PaperTemplate.Blank, PaperTemplate.Grid, PaperTemplate.Dotted,
                    PaperTemplate.Cornell, PaperTemplate.Planner,
                )
                items(templates.size) { i -> TemplateCard(templates[i]) { state.create(templates[i]) } }
                item { ImportCard(onImport) }
            }
            Spacer(Modifier.height(22.dp))
            Text("Recent Notes", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
            Spacer(Modifier.height(10.dp))
            if (state.liveNotebooks.isEmpty()) {
                Box(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
                        .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(20.dp),
                ) {
                    Text("No notebooks yet. Pick a template above to start writing.", fontSize = 12.5.sp, color = Palette.TextSecondary)
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    val recent = state.liveNotebooks.sortedByDescending { it.modified }.take(if (wide) 3 else 1)
                    for (n in recent) RecentCard(n, Modifier.weight(1f)) { state.openNotebook(n) }
                    if (wide && recent.size < 3) Spacer(Modifier.weight((3 - recent.size).toFloat()))
                }
            }
            Spacer(Modifier.height(22.dp))
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(heading, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary)
            Spacer(Modifier.weight(1f))
            if (state.libFilter == LibraryFilter.Trash && shown.isNotEmpty()) {
                Text(
                    "Empty trash", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.Danger,
                    modifier = Modifier.clickable { state.emptyTrash() },
                )
            } else {
                Text("${shown.size} items", fontSize = 11.5.sp, color = Palette.TextSecondary)
            }
        }
        Spacer(Modifier.height(10.dp))

        if (shown.isEmpty()) {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(20.dp),
            ) {
                Text(
                    when {
                        state.libFilter == LibraryFilter.Trash -> "Trash is empty."
                        state.libFilter == LibraryFilter.Starred -> "No starred notebooks yet. Star one from its menu."
                        state.tagFilter != null -> "No notebooks with this tag."
                        state.folderFilter != null -> "This folder is empty. Move a notebook here from its menu."
                        state.query.isNotEmpty() -> "Nothing matches that search."
                        else -> "No notebooks yet."
                    },
                    fontSize = 12.5.sp, color = Palette.TextSecondary,
                )
            }
        } else if (state.view == LibraryView.List) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (n in shown) {
                    if (state.libFilter == LibraryFilter.Trash) {
                        TrashRow(state, n)
                    } else {
                        NotebookRow(state, n, onMove = { moving = n }) { state.openNotebook(n) }
                    }
                }
            }
        } else {
            val cols = if (wide) 3 else 1
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (chunk in shown.chunked(cols)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        for (n in chunk) {
                            if (state.libFilter == LibraryFilter.Trash) {
                                TrashCard(state, n, Modifier.weight(1f))
                            } else {
                                NotebookCard(n, state, Modifier.weight(1f), onMove = { moving = n }) { state.openNotebook(n) }
                            }
                        }
                        if (chunk.size < cols) Spacer(Modifier.weight((cols - chunk.size).toFloat()))
                    }
                }
            }
        }
        Spacer(Modifier.height(30.dp))
    }

    val target = moving
    if (target != null) {
        FolderPicker(
            folders = state.folders,
            current = target.folderId,
            onPick = { id -> state.moveNotebook(target, id); moving = null },
            onDismiss = { moving = null },
        )
    }
}

@Composable
private fun FolderPicker(folders: List<Folder>, current: String?, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Move to folder", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                PickerRow("No folder (top level)", current == null) { onPick(null) }
                for (f in folders.sortedBy { Folders.path(folders, it.id) }) {
                    PickerRow(Folders.path(folders, f.id), current == f.id) { onPick(f.id) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel", fontSize = 13.sp) } },
    )
}

@Composable
private fun PickerRow(label: String, active: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp))
            .background(if (active) Palette.AccentSoft else Color.Transparent)
            .clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label, fontSize = 12.5.sp, color = if (active) Palette.Accent else Palette.TextPrimary,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        if (active) Icon(Glyph.Chevron, Palette.Accent, 11)
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var value by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = Palette.TextPrimary) },
        text = {
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Background).padding(10.dp),
            ) {
                if (value.isEmpty()) Text("Name", fontSize = 12.5.sp, color = Palette.TextTertiary)
                BasicTextField(
                    value = value,
                    onValueChange = { value = it },
                    textStyle = TextStyle(fontSize = 12.5.sp, color = Palette.TextPrimary),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(onClick = { onDone(value) }) { Text("Save", fontSize = 13.sp) } },
        dismissButton = { TextButton(onClick = onCancel) { Text("Cancel", fontSize = 13.sp) } },
    )
}

@Composable
private fun NotebookCard(n: Notebook, state: AppState, modifier: Modifier, onMove: () -> Unit, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).clickable(onClick = onClick),
    ) {
        Box(Modifier.fillMaxWidth().height(96.dp).background(Color(n.coverColor)).padding(10.dp)) {
            Column(Modifier.fillMaxHeight().padding(end = 56.dp)) {
                Text(n.title, fontSize = 11.sp, color = Color.White.copy(alpha = 0.92f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.weight(1f))
                Text(pageLabel(n.pageCount), fontSize = 10.sp, color = Color.White.copy(alpha = 0.7f))
            }
            Row(Modifier.align(Alignment.TopEnd), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))
                        .clickable { state.toggleStar(n) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (n.starred) "★" else "☆", fontSize = 12.sp, color = Color.White)
                }
                Spacer(Modifier.width(4.dp))
                Box(
                    Modifier.size(24.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))
                        .clickable { menu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Text("⋮", fontSize = 13.sp, color = Color.White)
                }
            }
            DropdownMenu(menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text("Open", fontSize = 13.sp) }, onClick = { menu = false; onClick() })
                DropdownMenuItem(
                    text = { Text(if (n.starred) "Remove star" else "Star", fontSize = 13.sp) },
                    onClick = { menu = false; state.toggleStar(n) },
                )
                DropdownMenuItem(text = { Text("Move to folder", fontSize = 13.sp) }, onClick = { menu = false; onMove() })
                DropdownMenuItem(
                    text = { Text("Move to trash", fontSize = 13.sp, color = Palette.Danger) },
                    onClick = { menu = false; state.moveToTrash(n) },
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(n.title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(
                    "${n.pageCount} pages · edited ${ago(n.modified)}", fontSize = 10.5.sp, color = Palette.TextTertiary,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(Glyph.Chevron, Palette.TextTertiary, 14)
        }
    }
}

@Composable
private fun NotebookRow(state: AppState, n: Notebook, onMove: () -> Unit, onClick: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(n, 40.dp)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(n.title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(2.dp))
            val folder = Folders.path(state.folders, n.folderId)
            Text(
                listOfNotNull(pageLabel(n.pageCount), folder.ifEmpty { null }, "edited ${ago(n.modified)}").joinToString(" · "),
                fontSize = 10.5.sp, color = Palette.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box(Modifier.size(26.dp).clickable { state.toggleStar(n) }, contentAlignment = Alignment.Center) {
            Text(if (n.starred) "★" else "☆", fontSize = 13.sp, color = if (n.starred) Palette.Accent else Palette.TextTertiary)
        }
        Box(Modifier.size(26.dp).clickable { menu = true }, contentAlignment = Alignment.Center) {
            Text("⋮", fontSize = 13.sp, color = Palette.TextTertiary)
        }
        DropdownMenu(menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text("Open", fontSize = 13.sp) }, onClick = { menu = false; onClick() })
            DropdownMenuItem(text = { Text("Move to folder", fontSize = 13.sp) }, onClick = { menu = false; onMove() })
            DropdownMenuItem(
                text = { Text("Move to trash", fontSize = 13.sp, color = Palette.Danger) },
                onClick = { menu = false; state.moveToTrash(n) },
            )
        }
    }
}

@Composable
private fun TrashCard(state: AppState, n: Notebook, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(10.dp),
    ) {
        Text(n.title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(3.dp))
        Text("Deleted ${ago(n.trashedAt)}", fontSize = 10.5.sp, color = Palette.TextTertiary)
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Restore", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.Accent,
                modifier = Modifier.clickable { state.restoreNotebook(n) },
            )
            Spacer(Modifier.weight(1f))
            Text(
                "Delete forever", fontSize = 11.5.sp, color = Palette.Danger,
                modifier = Modifier.clickable { state.deleteForever(n) },
            )
        }
    }
}

@Composable
private fun TrashRow(state: AppState, n: Notebook) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(n.title, fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Deleted ${ago(n.trashedAt)}", fontSize = 10.5.sp, color = Palette.TextTertiary)
        }
        Text(
            "Restore", fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = Palette.Accent,
            modifier = Modifier.clickable { state.restoreNotebook(n) },
        )
        Spacer(Modifier.width(14.dp))
        Text(
            "Delete forever", fontSize = 11.5.sp, color = Palette.Danger,
            modifier = Modifier.clickable { state.deleteForever(n) },
        )
    }
}

@Composable
private fun TemplateCard(t: PaperTemplate, onClick: () -> Unit) {
    Column(
        Modifier.width(120.dp).height(104.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().weight(1f)) { PaperPreview(t) }
        Spacer(Modifier.height(6.dp))
        Text(t.label, fontSize = 11.sp, color = Palette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ImportCard(onImport: () -> Unit) {
    Column(
        Modifier.width(120.dp).height(104.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).clickable(onClick = onImport).padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            Icon(Glyph.Export, Palette.Accent, 24)
        }
        Spacer(Modifier.height(6.dp))
        Text("Import PDF", fontSize = 11.sp, color = Palette.TextPrimary)
    }
}

@Composable
private fun PaperPreview(t: PaperTemplate) {
    androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
        val w = size.width
        val h = size.height
        drawRect(Color.White)
        drawRect(Palette.GridLine, style = androidx.compose.ui.graphics.drawscope.Stroke(1f))
        val line = Palette.GridLine
        when (t) {
            PaperTemplate.Blank -> Unit
            PaperTemplate.Lined -> {
                var y = h * 0.16f
                while (y < h) { drawLine(line, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(w, y), 1f); y += h * 0.12f }
            }
            PaperTemplate.Grid -> {
                var x = w * 0.15f
                while (x < w) { drawLine(line, androidx.compose.ui.geometry.Offset(x, 0f), androidx.compose.ui.geometry.Offset(x, h), 1f); x += w * 0.15f }
                var y = h * 0.15f
                while (y < h) { drawLine(line, androidx.compose.ui.geometry.Offset(0f, y), androidx.compose.ui.geometry.Offset(w, y), 1f); y += h * 0.15f }
            }
            PaperTemplate.Dotted -> {
                var x = w * 0.15f
                while (x < w) {
                    var y = h * 0.15f
                    while (y < h) { drawCircle(Palette.GridLineStrong, 1f, androidx.compose.ui.geometry.Offset(x, y)); y += h * 0.15f }
                    x += w * 0.15f
                }
            }
            PaperTemplate.Cornell -> {
                drawLine(Palette.GridLineStrong, androidx.compose.ui.geometry.Offset(0f, h * 0.2f), androidx.compose.ui.geometry.Offset(w, h * 0.2f), 1f)
                drawLine(Palette.GridLineStrong, androidx.compose.ui.geometry.Offset(w * 0.35f, h * 0.2f), androidx.compose.ui.geometry.Offset(w * 0.35f, h * 0.82f), 1f)
                drawLine(Palette.GridLineStrong, androidx.compose.ui.geometry.Offset(0f, h * 0.82f), androidx.compose.ui.geometry.Offset(w, h * 0.82f), 1f)
            }
            PaperTemplate.Planner -> {
                drawLine(Palette.GridLineStrong, androidx.compose.ui.geometry.Offset(0f, h * 0.2f), androidx.compose.ui.geometry.Offset(w, h * 0.2f), 1f)
                for (i in 1..4) drawLine(Palette.GridLineStrong, androidx.compose.ui.geometry.Offset(w * i / 5f, h * 0.2f), androidx.compose.ui.geometry.Offset(w * i / 5f, h), 1f)
            }
        }
    }
}

@Composable
private fun RecentCard(n: Notebook, modifier: Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(74.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Surface)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Thumb(n, 46.dp)
        Spacer(Modifier.width(9.dp))
        Column {
            Text(n.title, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = Palette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text(pageLabel(n.pageCount), fontSize = 10.5.sp, color = Palette.TextSecondary)
            Text("Edited ${ago(n.modified)}", fontSize = 10.5.sp, color = Palette.TextTertiary)
        }
    }
}

@Composable
private fun Thumb(n: Notebook, size: androidx.compose.ui.unit.Dp) {
    val bmp = rememberThumb(n, size)
    Box(Modifier.width(size).height(size * 1.35f).clip(RoundedCornerShape(4.dp)).background(Color.White)) {
        if (bmp != null) {
            Image(bmp.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        }
    }
}

@Composable
private fun rememberThumb(n: Notebook, size: androidx.compose.ui.unit.Dp): android.graphics.Bitmap? {
    val density = androidx.compose.ui.platform.LocalDensity.current
    val px = with(density) { size.roundToPx() }
    return remember(n.id, n.modified, px) {
        val p = n.pages.firstOrNull() ?: return@remember null
        Render.thumbOf(p, null, px.coerceAtLeast(40), (px * 1.35f).toInt().coerceAtLeast(40))
    }
}

private fun pageLabel(n: Int): String = if (n == 1) "1 page" else "$n pages"
