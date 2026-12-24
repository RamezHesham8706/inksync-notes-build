package com.ramez.inksync

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.content.FileProvider
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

class NotebookStore(private val context: Context) {

    /** The bundle format this build writes and reads. Bumped when the inside of the file changes. */
    companion object {
        const val BUNDLE_FORMAT = 1
        const val BUNDLE_META = "bundle.json"
    }

    /** The version of the app doing the exporting, so the file can say what made it. */
    var appVersion: String = "unknown"

    /**
     * How much a notebook file is allowed to unpack to. A zip can claim any size inside, so the
     * limit is counted while unpacking rather than trusted from the file.
     */
    var maxUnpackedBytes: Long = 300L * 1024 * 1024


    private val root: File = File(context.filesDir, "notebooks").apply { mkdirs() }

    private fun dirOf(id: Long): File = File(root, id.toString()).apply { mkdirs() }

    fun loadAll(): MutableList<Notebook> {
        val out = ArrayList<Notebook>()
        val dirs = root.listFiles()?.filter { it.isDirectory } ?: emptyList()
        for (d in dirs) {
            val f = File(d, "manifest.json")
            // Falls back to the previous copy when the live file is missing or unreadable.
            val text = readWithRecovery(f.path) { t -> runCatching { JSONObject(t) }.isSuccess } ?: continue
            runCatching { out.add(InkJson.notebookFromJson(JSONObject(text))) }
        }
        out.sortByDescending { it.modified }
        return out
    }

    /** The text of each PDF page, for search. Empty when the file cannot be read. */
    fun pdfText(path: String): List<String> {
        PdfText.init(context)
        return PdfText.pages(path)
    }

    private fun foldersFile(): File = File(root, "_folders.json")

    fun loadFolders(): MutableList<Folder> {
        val f = foldersFile()
        if (!f.exists()) return mutableListOf()
        return runCatching { FolderJson.fromJson(JSONArray(f.readText())).toMutableList() }
            .getOrDefault(mutableListOf())
    }

    fun saveFolders(list: List<Folder>) {
        foldersFile().writeText(FolderJson.toJson(list).toString())
    }

    private fun settingsFile(): File = File(root, "_settings.json")

    /** Small app-wide switches, such as the dark theme. Missing file means the defaults. */
    fun loadSettings(): JSONObject {
        val f = settingsFile()
        if (!f.exists()) return JSONObject()
        return runCatching { JSONObject(f.readText()) }.getOrDefault(JSONObject())
    }

    fun saveSettings(o: JSONObject) {
        settingsFile().writeText(o.toString())
    }

    /** How far apart two kept versions must be, so a burst of saves cannot fill the tablet. */
    var versionGapMs: Long = 5 * 60 * 1000L

    private val keepVersions = 20

    private fun versionsDir(id: Long): File = File(dirOf(id), "versions").apply { mkdirs() }

    private fun withoutStamp(json: String): String = runCatching {
        val o = JSONObject(json)
        o.remove("modified")
        o.toString()
    }.getOrDefault(json)

    /**
     * Keep the manifest that is about to be replaced, at most one every [versionGapMs], and never
     * more than [keepVersions] of them. This is what makes "history preserved" true rather than a
     * promise: the previous state of the notebook is on disk before the new one lands.
     */
    private fun keepVersion(id: Long, previous: String) {
        val dir = versionsDir(id)
        val newest = dir.listFiles()
            ?.mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }
            ?.maxOrNull() ?: 0L
        val now = System.currentTimeMillis()
        if (now - newest < versionGapMs) return
        Disk.writeAtomically(File(dir, "$now.json").path, previous)
        val all = dir.listFiles()?.sortedBy { it.name } ?: return
        for (old in all.dropLast(keepVersions)) old.delete()
    }

    /** Saved versions of this notebook, newest first. */
    fun versions(n: Notebook): List<Long> = versionsDir(n.id).listFiles()
        ?.mapNotNull { it.name.removeSuffix(".json").toLongOrNull() }
        ?.sortedDescending()
        ?: emptyList()

    /** The manifest text of one kept version, or null when it is gone. */
    fun versionText(n: Notebook, stamp: Long): String? {
        val f = File(versionsDir(n.id), "$stamp.json")
        if (!f.exists()) return null
        return runCatching { f.readText() }.getOrNull()
    }

    /** Saves the notebook. False means the file could not be written and the caller has to say so. */
    fun save(n: Notebook): Boolean {
        n.modified = System.currentTimeMillis()
        val dir = dirOf(n.id)
        val f = File(dir, "manifest.json")
        val next = InkJson.notebookToJson(n).toString()
        val previous = if (f.exists()) runCatching { f.readText() }.getOrNull() else null
        // The save stamp changes on every write, so it is ignored when asking "did anything change?".
        if (previous != null && withoutStamp(previous) != withoutStamp(next)) keepVersion(n.id, previous)
        // Atomic: a save interrupted mid-write leaves the previous notebook intact.
        return Disk.writeAtomically(f.path, next)
    }

    /** Where a page's voice note lives: next to the notebook so it travels with it. */
    fun audioFile(notebookId: Long, pageId: Long): File = File(dirOf(notebookId), "note-$pageId.m4a")

    /**
     * Write the whole notebook, pictures, voice notes and the PDF included, as one file that can be
     * carried to another device. Returns null when the notebook folder cannot be read.
     */
    fun exportBundle(n: Notebook, dest: File): File? = runCatching {
        val dir = dirOf(n.id)
        if (!dir.exists()) return null
        java.util.zip.ZipOutputStream(dest.outputStream().buffered()).use { zip ->
            // What this file is, and what made it. An older app has to be able to say "this came
            // from a newer InkSync" instead of reading it halfway and doing something wrong.
            zip.putNextEntry(java.util.zip.ZipEntry(BUNDLE_META))
            zip.write(
                JSONObject()
                    .put("formatVersion", BUNDLE_FORMAT)
                    .put("appVersion", appVersion)
                    .put("exportedAt", System.currentTimeMillis())
                    .toString().toByteArray(),
            )
            zip.closeEntry()
            val files = dir.walkTopDown().filter { it.isFile }.toList()
            for (f in files) {
                val name = f.relativeTo(dir).path.replace('\\', '/')
                zip.putNextEntry(java.util.zip.ZipEntry(name))
                f.inputStream().use { it.copyTo(zip) }
                zip.closeEntry()
            }
        }
        dest
    }.getOrNull()

    /**
     * Bring a notebook file in as a new notebook. The paths inside the manifest point at the folder
     * the notebook came from, so they are rewritten to the new folder before it is loaded: a
     * notebook imported on another device would otherwise look for its pictures in a path that does
     * not exist there.
     */
    fun importBundle(src: File): ImportResult = runCatching {
        val newId = System.currentTimeMillis()
        val dir = dirOf(newId)
        var sawManifest = false
        var meta: JSONObject? = null
        var unpacked = 0L
        try {
            java.util.zip.ZipInputStream(src.inputStream().buffered()).use { zip ->
                var e = zip.nextEntry
                while (e != null) {
                    val name = e.name
                    val safe = !e.isDirectory && !name.startsWith("/") && !name.contains("..")
                    if (safe) {
                        if (name == BUNDLE_META) {
                            meta = runCatching { JSONObject(zip.readBytes().decodeToString()) }.getOrNull()
                        } else {
                            val out = File(dir, name)
                            out.parentFile?.mkdirs()
                            out.outputStream().use { o ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val read = zip.read(buf)
                                    if (read < 0) break
                                    unpacked += read
                                    // Counted while unpacking: the size inside a zip cannot be trusted.
                                    if (unpacked > maxUnpackedBytes) {
                                        val allowed = if (maxUnpackedBytes >= 1024 * 1024) {
                                            "${maxUnpackedBytes / (1024 * 1024)} MB"
                                        } else {
                                            "$maxUnpackedBytes bytes"
                                        }
                                        throw IllegalStateException("it unpacks to more than the $allowed allowed")
                                    }
                                    o.write(buf, 0, read)
                                }
                            }
                            if (name == "manifest.json") sawManifest = true
                        }
                    }
                    zip.closeEntry()
                    e = zip.nextEntry
                }
            }
        } catch (t: Throwable) {
            // Nothing half-unpacked is left behind, and the file on the other device is untouched.
            dir.deleteRecursively()
            return ImportResult(error = "This notebook could not be imported: ${t.message ?: "the file is damaged"}.")
        }
        val version = meta?.optInt("formatVersion", -1) ?: -1
        if (!sawManifest || version < 1) {
            dir.deleteRecursively()
            return ImportResult(error = "This file is not an InkSync notebook.")
        }
        if (version > BUNDLE_FORMAT) {
            dir.deleteRecursively()
            return ImportResult(
                error = "This notebook was made by a newer InkSync (format $version, this app reads $BUNDLE_FORMAT). Update the app, then import it again.",
            )
        }
        val manifest = File(dir, "manifest.json")
        val o = JSONObject(manifest.readText())
        // Where this notebook came from and when it was last edited over there, read before the two
        // fields below are replaced with this device's own values.
        val oldId = o.optLong("id", -1L)
        val origin = o.optLong("originId", oldId)
        val cameModified = o.optLong("modified", 0L)
        // The notebook's own id has to be the new one, or two notebooks would share one folder.
        o.put("id", newId)
        o.put("modified", System.currentTimeMillis())
        val nb = InkJson.notebookFromJson(o)
        nb.originId = if (origin > 0L) origin else newId
        // The bundle holds one notebook's files at the top of the folder, so every path inside it
        // belongs in the new folder: keep each file's name and point it there. A notebook imported on
        // another device would otherwise look for its pictures in a path that does not exist here.
        for (p in nb.pages) {
            for (im in p.images) if (im.path.isNotBlank()) im.path = File(dir, File(im.path).name).absolutePath
        }
        nb.pdfPath = nb.pdfPath?.takeIf { it.isNotBlank() }?.let { File(dir, File(it).name).absolutePath }
        Disk.writeAtomically(manifest.path, InkJson.notebookToJson(nb).toString())
        // Is this a notebook that is already on this device? The id changes on every import, so the
        // origin id is what recognises it, and the timestamps say which copy was edited last.
        val here = loadAll().firstOrNull { it.id != nb.id && it.originId == nb.originId && it.trashedAt == 0L }
        ImportResult(
            notebook = nb,
            duplicateOf = here,
            cameModified = cameModified,
            sameContent = here != null && InkJson.fingerprint(here) == InkJson.fingerprint(nb),
        )
    }.getOrElse { ImportResult(error = "The file could not be read: ${it.message ?: it::class.java.simpleName}") }

    /** A scratch file for work in progress, such as a notebook arriving over Wi-Fi. */
    fun tempFile(prefix: String): File = File.createTempFile(prefix, ".inksync", context.cacheDir)

    /** Write a notebook as a bundle into the cache folder, under its own name, ready to be shared. */
    fun exportToCache(n: Notebook): File? {
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        val safe = n.title.trim().ifBlank { "Notebook" }.replace(Regex("[\\\\/:*?\"<>|]"), "-")
        return exportBundle(n, File(dir, "$safe.inksync"))
    }

    /** Import a bundle the user picked from storage. */
    fun importFromUri(uri: Uri): ImportResult = runCatching {
        val tmp = File.createTempFile("import", ".inksync", context.cacheDir)
        context.contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
        val r = importBundle(tmp)
        tmp.delete()
        r
    }.getOrElse { ImportResult(error = "The file could not be opened: ${it.message ?: it::class.java.simpleName}") }

    /**
     * What came of an import: either the new notebook, or why it was refused. [duplicateOf] is the
     * copy this device already had of the same notebook, and [cameModified] is when the file itself
     * was last edited, which is what says whether it is newer than the copy here.
     */
    class ImportResult(
        val notebook: Notebook? = null,
        val error: String? = null,
        val duplicateOf: Notebook? = null,
        val cameModified: Long = 0L,
        val sameContent: Boolean = false,
    )

    fun delete(n: Notebook) {
        File(root, n.id.toString()).deleteRecursively()
    }

    /** Copies an imported PDF next to the notebook and returns its path. */
    fun importPdf(uri: Uri, notebookId: Long): String? = runCatching {
        val dest = File(dirOf(notebookId), "source.pdf")
        context.contentResolver.openInputStream(uri)!!.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        dest.absolutePath
    }.getOrNull()

    fun importImage(uri: Uri, notebookId: Long): String? = runCatching {
        val dest = File(dirOf(notebookId), "img-${System.currentTimeMillis()}.png")
        context.contentResolver.openInputStream(uri)!!.use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        dest.absolutePath
    }.getOrNull()

    fun pdfPageCount(path: String?): Int {
        if (path.isNullOrEmpty()) return 0
        return runCatching {
            val f = File(path)
            if (!f.exists()) return 0
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { it.pageCount }
            }
        }.getOrDefault(0)
    }

    fun renderPdfPage(path: String?, index: Int, targetWidth: Int): Bitmap? {
        if (path.isNullOrEmpty() || index < 0) return null
        return runCatching {
            val f = File(path)
            if (!f.exists()) return null
            ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { renderer ->
                    if (index >= renderer.pageCount) return null
                    renderer.openPage(index).use { page ->
                        val w = targetWidth.coerceAtLeast(200)
                        val h = (w.toFloat() * page.height / page.width).toInt().coerceAtLeast(200)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        Canvas(bmp).drawColor(AColor.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        bmp
                    }
                }
            }
        }.getOrNull()
    }
}

object Export {

    fun pageBitmap(page: Page, pdf: Bitmap?, scale: Float = 2f): Bitmap =
        Render.pageBitmap(page, pdf, scale)

    /** A4 PDF with one page per notebook page. Text is drawn as text, so it stays selectable. */
    fun notebookPdf(nb: Notebook, pdfOf: (Page) -> Bitmap?, file: File): File? = runCatching {
        val doc = PdfDocument()
        val wpt = 595
        val hpt = 842
        for ((i, page) in nb.pages.withIndex()) {
            val info = PdfDocument.PageInfo.Builder(wpt, hpt, i + 1).create()
            val p = doc.startPage(info)
            // The page itself is rasterised at 2x; text is drawn on top as real text so it stays
            // selectable in the PDF.
            val pagePixels = Render.pageBitmap(page, pdfOf(page), 2f, withText = false)
            p.canvas.drawBitmap(
                pagePixels, null, RectF(0f, 0f, wpt.toFloat(), hpt.toFloat()),
                Paint(Paint.FILTER_BITMAP_FLAG),
            )
            p.canvas.save()
            p.canvas.scale(wpt / PAGE_W, hpt / PAGE_H)
            drawPageTextsOn(p.canvas, page, { true }, { 1f })
            p.canvas.restore()
            doc.finishPage(p)
        }
        file.outputStream().use { doc.writeTo(it) }
        doc.close()
        file
    }.getOrNull()

    fun share(context: Context, file: File, mime: String) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Share ${file.name}"))
    }

    /** A file name the filesystem will actually accept: titles can contain slashes, colons, quotes. */
    fun safeName(raw: String, ext: String): String {
        val cleaned = raw.trim().replace(Regex("[\\\\/:*?\"<>|]"), "-").trim('-').ifBlank { "notebook" }
        return "$cleaned.$ext"
    }

    fun cacheFile(context: Context, name: String): File {
        val dir = File(context.cacheDir, "export").apply { mkdirs() }
        return File(dir, name)
    }
}

/** Records a page voice note. One recording at a time, always released. */
object Recorder {
    private var current: MediaRecorder? = null

    fun isRecording(): Boolean = current != null

    fun start(context: Context, file: File): Boolean = runCatching {
        stop()
        file.parentFile?.mkdirs()
        if (file.exists()) file.delete()
        val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(context)
        else @Suppress("DEPRECATION") MediaRecorder()
        r.setAudioSource(MediaRecorder.AudioSource.MIC)
        r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        r.setAudioEncodingBitRate(96_000)
        r.setAudioSamplingRate(44_100)
        r.setOutputFile(file.absolutePath)
        r.prepare()
        r.start()
        current = r
        true
    }.getOrDefault(false)

    /** Stops and releases. Returns true when the file was written and is worth keeping. */
    fun stop(): Boolean {
        val r = current ?: return false
        current = null
        return runCatching { r.stop(); r.release(); true }.getOrElse {
            runCatching { r.release() }
            false
        }
    }
}

/** Plays one voice note at a time. */
object Player {
    private var current: MediaPlayer? = null
    var playingPath: String? = null
        private set

    fun toggle(path: String, onDone: () -> Unit) {
        if (playingPath == path) {
            stop()
            onDone()
            return
        }
        stop()
        runCatching {
            val mp = MediaPlayer()
            mp.setDataSource(path)
            mp.setOnCompletionListener {
                stop()
                onDone()
            }
            mp.prepare()
            mp.start()
            current = mp
            playingPath = path
        }
        onDone()
    }

    fun stop() {
        current?.let { runCatching { it.stop() }; runCatching { it.release() } }
        current = null
        playingPath = null
    }
}
