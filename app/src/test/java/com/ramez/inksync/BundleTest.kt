package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * A notebook carried to another device: one file out, the same notebook back in, pictures included,
 * and a file from a newer app refused rather than half-read.
 */
class BundleTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    /** A store with nothing in it: the same folder is reused by every test in this class. */
    private fun store(): NotebookStore = NotebookStore(paparazzi.context).apply {
        versionGapMs = 0
        appVersion = "0.4.4-test"
        loadAll().forEach { delete(it) }
    }

    private fun notebookDir(id: Long) = File(File(paparazzi.context.filesDir, "notebooks"), id.toString())

    private fun zipEntries(f: File): List<String> {
        val names = ArrayList<String>()
        ZipInputStream(f.inputStream().buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                names.add(e.name)
                e = z.nextEntry
            }
        }
        return names
    }

    private fun entryText(f: File, name: String): String? {
        ZipInputStream(f.inputStream().buffered()).use { z ->
            var e = z.nextEntry
            while (e != null) {
                if (e.name == name) return z.readBytes().decodeToString()
                e = z.nextEntry
            }
        }
        return null
    }

    /** Copy the bundle with one entry's text replaced, to stand in for a file from a newer app. */
    private fun rewrite(f: File, name: String, text: String): File {
        val out = File(f.parentFile, "rewritten-${System.nanoTime()}.inksync")
        ZipOutputStream(out.outputStream().buffered()).use { z ->
            ZipInputStream(f.inputStream().buffered()).use { input ->
                var e = input.nextEntry
                while (e != null) {
                    z.putNextEntry(ZipEntry(e.name))
                    if (e.name == name) z.write(text.toByteArray()) else input.copyTo(z)
                    z.closeEntry()
                    e = input.nextEntry
                }
            }
        }
        return out
    }

    /** A notebook that has been written to disk with a picture beside its manifest. */
    private fun savedNotebookWithPicture(store: NotebookStore): Notebook {
        store.delete(demoNotebook())
        val nb = demoNotebook()
        val pic = File(notebookDir(nb.id).apply { mkdirs() }, "img-1.png")
        pic.writeBytes(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4))
        nb.pages[0].images.add(ImageItem(9L, pic.absolutePath, 10f, 20f, 100f, 80f))
        store.save(nb)
        return nb
    }

    @Test
    fun theFileSaysWhatMadeItAndHoldsEverything() {
        val store = store()
        val nb = savedNotebookWithPicture(store)
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        assertNotNull("export writes a file", store.exportBundle(nb, out))
        val names = zipEntries(out)
        assertTrue("the manifest travels with the notebook", names.contains("manifest.json"))
        assertTrue("the picture travels with the notebook", names.contains("img-1.png"))
        val meta = JSONObject(entryText(out, NotebookStore.BUNDLE_META)!!)
        assertEquals("format version is written", NotebookStore.BUNDLE_FORMAT, meta.getInt("formatVersion"))
        assertEquals("the app that made it is named", "0.4.4-test", meta.getString("appVersion"))
    }

    @Test
    fun exportingChangesNothingOnDisk() {
        val store = store()
        val nb = savedNotebookWithPicture(store)
        val manifest = File(notebookDir(nb.id), "manifest.json")
        val before = manifest.readBytes()
        val beforeStamp = manifest.lastModified()
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        assertNotNull(store.exportBundle(nb, out))
        assertTrue("the manifest is byte-identical after exporting", before.contentEquals(manifest.readBytes()))
        assertEquals("the notebook was not rewritten", beforeStamp, manifest.lastModified())
    }

    @Test
    fun importingBringsTheNotebookAndItsPicturesIn() {
        val store = store()
        val nb = savedNotebookWithPicture(store)
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        store.exportBundle(nb, out)

        val r = store.importBundle(out)
        val back = r.notebook
        assertNull("nothing was refused: ${r.error}", r.error)
        assertNotNull("a notebook came back", back)
        assertEquals("the title came back", nb.title, back!!.title)
        assertEquals("the ink came back", nb.pages[0].strokes.size, back.pages[0].strokes.size)
        val img = back.pages[0].images.first()
        val importedManifest = File(notebookDir(back.id), "manifest.json")
        assertTrue(
            "the picture path points at the new notebook's own folder (got ${img.path}, new id ${back.id}, old id ${nb.id}, manifest " +
                (if (importedManifest.exists()) importedManifest.readText().take(260) else "missing") + ")",
            img.path.contains("/notebooks/${back.id}/"),
        )
        assertTrue("the picture is really there", File(img.path).exists())
        assertTrue("and it is the same bytes", File(img.path).readBytes().contentEquals(File(notebookDir(nb.id), "img-1.png").readBytes()))
        assertTrue("the imported notebook is in the library", store.loadAll().any { it.id == back.id })
    }

    @Test
    fun aFileFromANewerAppIsRefusedWithAReason() {
        val store = store()
        val nb = savedNotebookWithPicture(store)
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        store.exportBundle(nb, out)
        val future = rewrite(
            out,
            NotebookStore.BUNDLE_META,
            JSONObject().put("formatVersion", NotebookStore.BUNDLE_FORMAT + 1).put("appVersion", "9.9.9").toString(),
        )
        val countBefore = store.loadAll().size
        val r = store.importBundle(future)
        assertNull("no notebook was created", r.notebook)
        assertNotNull("the user is told why", r.error)
        assertTrue("the reason names the newer file: ${r.error}", r.error!!.contains("newer", ignoreCase = true))
        assertEquals("nothing was added to the library", countBefore, store.loadAll().size)
    }

    @Test
    fun aFileThatIsNotANotebookIsRefusedWithoutCrashing() {
        val store = store()
        val junk = File(paparazzi.context.cacheDir, "junk-${System.nanoTime()}.inksync")
        junk.writeText("this is not a notebook")
        val countBefore = store.loadAll().size
        val r = store.importBundle(junk)
        assertNull(r.notebook)
        assertNotNull("the user is told why", r.error)
        assertEquals(countBefore, store.loadAll().size)
    }

    @Test
    fun theOpenNotebookIsWhatGetsExported() {
        val s = AppState(store())
        val nb = savedNotebookWithPicture(s.store)
        s.open = nb
        val f = s.exportCurrentNotebook()
        assertNotNull("the open notebook is exported", f)
        assertTrue("the file is named after the notebook", f!!.name.startsWith(nb.title.take(6)))
        assertTrue("the notice says it is ready", s.notice!!.contains("ready"))
        assertFalse("exporting did not save a version", s.store.versions(nb).isNotEmpty())
    }

    @Test
    fun importingTheSameNotebookAgainIsRecognisedAsTheSameOne() {
        val store = store()
        val nb = savedNotebookWithPicture(store)
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        store.exportBundle(nb, out)
        val r = store.importBundle(out)
        val back = r.notebook!!
        assertNotNull("the copy this device already had is found", r.duplicateOf)
        assertEquals("and it is the right notebook", nb.id, r.duplicateOf!!.id)
        assertTrue("nothing changed between the two", r.sameContent)
        assertEquals("the imported copy keeps the notebook's origin", nb.originId, back.originId)
        assertTrue("both copies are in the library", store.loadAll().count { it.originId == nb.originId } == 2)
    }

    @Test
    fun aFileOlderThanTheCopyHereSaysSo() {
        val store = store()
        val nb = savedNotebookWithPicture(store)
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        store.exportBundle(nb, out)
        // Work on the copy on this device after the file was written.
        Thread.sleep(20)
        nb.pages[0].texts.add(TextItem(77L, 10f, 10f, "written after the export", 12f, 0xFF000000.toInt()))
        store.save(nb)
        val r = store.importBundle(out)
        assertNotNull(r.duplicateOf)
        assertTrue(
            "the file is older than the copy here (file ${r.cameModified}, here ${r.duplicateOf!!.modified})",
            r.cameModified < r.duplicateOf!!.modified,
        )
        assertFalse("and the contents differ", r.sameContent)
    }

    @Test
    fun replacingDropsTheCopyThatWasHere() {
        val s = AppState(store())
        val nb = savedNotebookWithPicture(s.store)
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        s.store.exportBundle(nb, out)
        val r = s.store.importBundle(out)
        s.pendingImport = r
        assertTrue("the question is asked, not decided", s.store.loadAll().count { it.originId == nb.originId } == 2)
        s.resolveImport(false)
        assertNull("the question is settled", s.pendingImport)
        val left = s.store.loadAll().filter { it.originId == nb.originId }
        assertTrue("one live copy left", left.count { it.trashedAt == 0L } == 1)
        assertEquals(
            "the imported copy is the one that stayed",
            r.notebook!!.id,
            left.first { it.trashedAt == 0L }.id,
        )
        assertTrue("and the copy it replaced went to the trash", left.any { it.id == nb.id && it.trashedAt != 0L })
    }

    @Test
    fun keepingBothLeavesTwoCopies() {
        val s = AppState(store())
        val nb = savedNotebookWithPicture(s.store)
        val out = File(paparazzi.context.cacheDir, "out-${System.nanoTime()}.inksync")
        s.store.exportBundle(nb, out)
        s.pendingImport = s.store.importBundle(out)
        s.resolveImport(true)
        assertTrue("both copies are kept", s.store.loadAll().count { it.originId == nb.originId } == 2)
        assertTrue("and the notice says so", s.notice!!.contains("Both"))
    }

    @Test
    fun aNotebookSavedBeforeOriginIdsStillLoads() {
        val store = store()
        store.delete(demoNotebook())
        val dir = notebookDir(1L).apply { mkdirs() }
        val old = JSONObject().put("id", 1L).put("title", "Saved the old way").put("modified", 1L)
        old.put("pages", org.json.JSONArray())
        File(dir, "manifest.json").writeText(old.toString())
        val loaded = store.loadAll().first { it.id == 1L }
        assertEquals("an old notebook is its own origin", 1L, loaded.originId)
    }

    @Test
    fun theFingerprintIgnoresWhereTheNotebookLives() {
        val a = Notebook(id = 5L, title = "Same content")
        a.pages.add(Page(1L))
        val b = Notebook(id = 900L, title = "Same content")
        b.pages.add(Page(1L))
        assertEquals("two copies in different places match", InkJson.fingerprint(a), InkJson.fingerprint(b))
        b.pages[0].texts.add(TextItem(1L, 0f, 0f, "one word more", 12f, 0xFF000000.toInt()))
        assertNotEquals("a change shows up", InkJson.fingerprint(a), InkJson.fingerprint(b))
    }
}
