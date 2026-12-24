package com.ramez.inksync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Searching the text of a PDF: what it finds, what it skips, and where it points. */
class SearchTest {

    private val pages = listOf(
        "Lecture 4\nThe wave equation describes how a disturbance travels.",
        "Boundary conditions\nA string fixed at both ends has nodes.",
        "Energy\nWAVE energy is proportional to amplitude squared.",
    )

    @Test
    fun findsAWordAndSaysWhichPageItIsOn() {
        val hits = searchPages(pages, "boundary")
        assertEquals(1, hits.size)
        assertEquals("the second page", 1, hits[0].page)
        assertTrue("the snippet shows the word", hits[0].snippet.contains("Boundary", ignoreCase = true))
    }

    @Test
    fun ignoresCase() {
        val hits = searchPages(pages, "wave")
        assertEquals("two pages mention the wave equation", 2, hits.size)
        assertEquals(0, hits[0].page)
        assertEquals(2, hits[1].page)
    }

    @Test
    fun findsEveryHitOnAPage() {
        val hits = searchPages(listOf("ink and ink and ink"), "ink")
        assertEquals(3, hits.size)
    }

    @Test
    fun aTermThatIsNotThereFindsNothing() {
        assertTrue(searchPages(pages, "thermodynamics").isEmpty())
    }

    @Test
    fun anEmptyQueryFindsNothing() {
        assertTrue(searchPages(pages, "   ").isEmpty())
    }

    @Test
    fun theResultLimitIsRespected() {
        val hits = searchPages(listOf("x ".repeat(100)), "x", limit = 5)
        assertEquals(5, hits.size)
    }
}
