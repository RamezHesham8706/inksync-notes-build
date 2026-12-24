package com.ramez.inksync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** Exported file names must survive whatever the user typed as a notebook title. */
class ExportNameTest {

    @Test
    fun plainTitleIsKept() {
        assertEquals("Physics Notes.pdf", Export.safeName("Physics Notes", "pdf"))
    }

    @Test
    fun slashesBecomeDashes() {
        assertEquals("Physics-Lab.pdf", Export.safeName("Physics/Lab", "pdf"))
    }

    @Test
    fun blankTitleFallsBack() {
        assertEquals("notebook.pdf", Export.safeName("   ", "pdf"))
    }

    @Test
    fun noForbiddenCharacterSurvives() {
        val name = Export.safeName("Lab:4 \"DAC\" <draft>|*?", "png")
        for (bad in listOf('/', '\\', ':', '*', '?', '"', '<', '>', '|')) {
            assertFalse("$bad survived in $name", name.contains(bad))
        }
        assertFalse(name.startsWith("-"))
        assertFalse(name.removeSuffix(".png").endsWith("-"))
    }
}
