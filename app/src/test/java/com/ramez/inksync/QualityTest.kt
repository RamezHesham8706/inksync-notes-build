package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The quality pass: a save that fails is said out loud, replacing a copy sends it to the trash
 * instead of destroying it, the newer-copy message admits the times come from two devices, and a
 * notebook that unpacks to too much is refused without leaving half a folder behind.
 */
class QualityTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private fun store(): NotebookStore = NotebookStore(paparazzi.context).apply {
        versionGapMs = 0
        appVersion = "0.4.8-test"
        loadAll().forEach { delete(it) }
    }

    private fun notebooksDir() = File(paparazzi.context.filesDir, "notebooks")

    private fun savedNotebookWithPicture(store: NotebookStore, pictureBytes: Int = 8): Notebook {
        store.delete(demoNotebook())
        val nb = demoNotebook()
        val pic = File(File(notebooksDir(), nb.id.toString()).apply { mkdirs() }, "img-1.png")
        pic.writeBytes(ByteArray(pictureBytes) { (it % 251).toByte() })
        nb.pages[0].images.add(ImageItem(9L, pic.absolutePath, 10f, 20f, 100f, 80f))
        store.save(nb)
        return nb
    }

    @Test
    fun aSaveThatCannotBeWrittenIsSaidOutLoud() {
        val store = store()
        val nb = demoNotebook()
        store.delete(nb)
        // A plain file where the notebook folder should be: nothing can be written there.
        File(notebooksDir(), nb.id.toString()).writeText("not a folder")
        val state = AppState(store)
        state.open = nb
        nb.title = "This cannot be saved"
        assertFalse("the save reports that it failed", state.commit())
        assertTrue("and the notebook screen is told: ${state.notice}", state.notice!!.contains("could not be saved"))
    }

    @Test
    fun replacingSendsTheOldCopyToTheTrashInsteadOfDestroyingIt() {
        val state = AppState(store())
        val nb = savedNotebookWithPicture(state.store)
        val out = File(paparazzi.context.cacheDir, "quality-${System.nanoTime()}.inksync")
        state.store.exportBundle(nb, out)
        state.pendingImport = state.store.importBundle(out)
        state.resolveImport(false)
        val all = state.store.loadAll().filter { it.originId == nb.originId }
        assertTrue("one live copy", all.count { it.trashedAt == 0L } == 1)
        val old = all.firstOrNull { it.id == nb.id }
        assertTrue("the old copy is in the trash, not gone", old != null && old.trashedAt != 0L)
        state.restoreNotebook(old!!)
        assertTrue(
            "and it can be restored from the library",
            state.store.loadAll().count { it.originId == nb.originId && it.trashedAt == 0L } == 2,
        )
    }

    @Test
    fun theComparisonSaysTheTimesComeFromTwoDevices() {
        val state = AppState(store())
        val here = demoNotebook()
        val newerFile = NotebookStore.ImportResult(
            notebook = demoNotebook(), duplicateOf = here, cameModified = here.modified + 60_000, sameContent = false,
        )
        val text = state.importComparison(newerFile)
        assertTrue("it says the file looks newer: $text", text.contains("later"))
        assertTrue("and that the clocks are two devices' clocks: $text", text.contains("two different devices"))
        val same = NotebookStore.ImportResult(notebook = demoNotebook(), duplicateOf = here, sameContent = true)
        assertTrue("the same contents are stated as a fact", state.importComparison(same).contains("exactly the same"))
    }

    @Test
    fun aNotebookThatUnpacksToTooMuchIsRefusedAndLeavesNothingBehind() {
        val store = store()
        val nb = savedNotebookWithPicture(store, pictureBytes = 64 * 1024)
        val out = File(paparazzi.context.cacheDir, "quality-${System.nanoTime()}.inksync")
        assertTrue(store.exportBundle(nb, out) != null)
        val before = notebooksDir().listFiles()?.size ?: 0
        store.maxUnpackedBytes = 8 * 1024
        val r = store.importBundle(out)
        assertNull("nothing was imported", r.notebook)
        assertTrue("and the reason is the size: ${r.error}", r.error!!.contains("unpacks"))
        assertTrue(
            "no half-unpacked folder is left behind",
            (notebooksDir().listFiles()?.size ?: 0) == before,
        )
    }
}
