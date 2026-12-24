package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * Searching a whole PDF, on a document shaped like a lecture handout: several pages, a heading,
 * equations written as text, a page that is nearly empty, and a credit line at the end.
 *
 * The PDF is built by the test itself (see [LecturePdf]) instead of being committed. A real handout
 * is somebody else's document; what the app has to cope with is the shape, not the words.
 */
class RealLecturePdfTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    /** Built fresh on every run, in the temp dir, so nothing third-party lives in the repository. */
    private fun fixture(): File =
        LecturePdf.write(File(System.getProperty("java.io.tmpdir"), "inksync-lecture-fixture"))

    private fun pages(): List<String> {
        PdfText.init(paparazzi.context)
        val pages = PdfText.pages(fixture().absolutePath)
        assertTrue("the lecture PDF was read (read error: ${PdfText.lastError})", pages.isNotEmpty())
        return pages
    }

    @Test
    fun aRealLecturePdfIsReadPageByPage() {
        val pages = pages()
        assertEquals("the deck has six pages", 6, pages.size)
        assertTrue("the first page opens the lecture", pages[0].contains("Lecture 9"))
        assertTrue("the boundary conditions are in the deck", pages.any { it.contains("Boundary conditions") })
        assertTrue("the last page is the credit", pages.last().contains("MIT OpenCourseWare"))
        assertTrue("the equations come through as text", pages.any { it.contains("wave equation") })
    }

    @Test
    fun searchingARealLectureFindsThePageThatCarriesTheWord() {
        val pages = pages()

        val boundary = searchPages(pages, "boundary")
        assertTrue("boundary conditions are found", boundary.isNotEmpty())
        val onPage = pages.indexOfFirst { it.contains("Boundary conditions") }
        assertTrue("the page that states the boundary conditions is among the hits", boundary.any { it.page == onPage })
        assertTrue("every boundary hit is on a page that really says it", boundary.all { pages[it.page].contains("boundary", ignoreCase = true) })

        val credit = searchPages(pages, "MIT OpenCourseWare")
        assertTrue("the credit is found", credit.isNotEmpty())
        assertEquals("on the last page", pages.lastIndex, credit[0].page)

        assertTrue("a word the lecture never uses finds nothing", searchPages(pages, "photosynthesis").isEmpty())
    }

    @Test
    fun everyHitIsOnAPageThatReallyContainsTheWord() {
        val pages = pages()
        for (hit in searchPages(pages, "the")) {
            assertTrue("hit on page ${hit.page} came from that page", pages[hit.page].contains("the", ignoreCase = true))
        }
    }
}
