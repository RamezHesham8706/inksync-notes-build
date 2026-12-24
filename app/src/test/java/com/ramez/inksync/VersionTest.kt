package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * History preserved means the notebook that was on disk before a save can be brought back.
 */
class VersionTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private fun store(): NotebookStore = NotebookStore(paparazzi.context).apply { versionGapMs = 0 }

    /** Start from a clean notebook directory: the same id is reused by every test on this device. */
    private fun clean(store: NotebookStore) {
        store.delete(demoNotebook())
    }

    @Test
    fun savingKeepsTheNotebookThatWasThereBefore() {
        val store = store()
        clean(store)
        val nb = demoNotebook()
        store.save(nb)
        nb.title = "Renamed after the first save"
        store.save(nb)
        val stamps = store.versions(nb)
        assertEquals("one version was kept", 1, stamps.size)
        val kept = store.versionText(nb, stamps[0])!!
        assertTrue("the kept copy is the one from before the rename", kept.contains("Engineering Physics"))
        assertFalse(kept.contains("Renamed after the first save"))
    }

    @Test
    fun aSaveThatChangesNothingKeepsNoVersion() {
        val store = store()
        clean(store)
        val nb = demoNotebook()
        store.save(nb)
        store.save(nb)
        assertEquals("nothing changed, so nothing was kept", 0, store.versions(nb).size)
    }

    @Test
    fun restoringBringsTheOldContentBack() {
        val s = AppState(store())
        clean(s.store)
        val nb = demoNotebook()
        s.open = nb
        s.commit()
        val original = nb.title
        nb.title = "Changed"
        s.commit()
        val stamps = s.versions()
        assertTrue("a version exists to restore", stamps.isNotEmpty())
        assertTrue(s.restoreVersion(stamps[0]))
        assertEquals("the old title is back", original, s.open!!.title)
    }

    @Test
    fun restoringAVersionThatIsGoneChangesNothing() {
        val s = AppState(store())
        clean(s.store)
        s.open = demoNotebook()
        assertFalse(s.restoreVersion(1234L))
    }
}
