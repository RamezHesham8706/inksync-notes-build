package com.ramez.inksync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The Android side of the atomic save, on real files: the same code the tablet runs, exercised
 * without a device.
 */
class AtomicSaveAndroidTest {

    @Test
    fun replacingANotebookKeepsThePreviousCopyAndLeavesNoTempFile() {
        val dir = freshDir()
        val f = File(dir, "manifest.json")
        assertTrue(Disk.writeAtomically(f.path, "{\"id\":1}"))
        assertTrue(Disk.writeAtomically(f.path, "{\"id\":2}"))
        assertEquals("{\"id\":2}", f.readText())
        assertEquals("{\"id\":1}", File(f.path + ".bak").readText())
        assertFalse(File(f.path + ".tmp").exists())
    }

    @Test
    fun anInterruptedWriteLeavesTheLiveFileUntouched() {
        val dir = freshDir()
        val f = File(dir, "manifest.json")
        Disk.writeAtomically(f.path, "{\"id\":1}")
        // a crash between writing the temp file and the rename
        File(f.path + ".tmp").writeText("{\"id\":2}")
        assertEquals("{\"id\":1}", readWithRecovery(f.path) { t -> runCatching { JSONObject(t) }.isSuccess })
        assertEquals("{\"id\":1}", f.readText())
    }

    @Test
    fun aCorruptNotebookIsRecoveredFromTheBackupAndWrittenBack() {
        val dir = freshDir()
        val f = File(dir, "manifest.json")
        Disk.writeAtomically(f.path, "{\"id\":1}")
        Disk.writeAtomically(f.path, "{\"id\":2}")
        f.writeText("{ half a file")
        val text = readWithRecovery(f.path) { t -> runCatching { JSONObject(t) }.isSuccess }
        assertEquals("{\"id\":1}", text)
        assertEquals("the recovered copy becomes the live file", "{\"id\":1}", f.readText())
    }

    @Test
    fun aNotebookWithNoCopiesReadsAsNothing() {
        val dir = freshDir()
        assertNull(readWithRecovery(File(dir, "manifest.json").path) { true })
    }

    private fun freshDir(): File =
        File("build/atomic-android").apply { deleteRecursively(); mkdirs() }
}
