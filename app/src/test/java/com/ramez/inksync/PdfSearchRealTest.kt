package com.ramez.inksync

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File

/**
 * The real thing: a PDF written on the fly with known words on known pages, read back through the
 * same code the app uses, and searched. This is the check that text extraction actually works,
 * rather than only the search arithmetic on made-up strings.
 */
class PdfSearchRealTest {

    @get:Rule
    val paparazzi = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5)

    private val lines = listOf(
        "The wave equation describes how a disturbance travels through a medium",
        "Boundary conditions a string fixed at both ends has nodes",
        "Energy of a wave grows with the square of its amplitude",
    )

    /** Write a three page PDF, one known line per page, with PDFBox itself. */
    private fun writePdf(file: File) {
        PDDocument().use { doc ->
            for (line in lines) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { cs ->
                    cs.beginText()
                    cs.setFont(PDType1Font.HELVETICA, 12f)
                    cs.newLineAtOffset(50f, 700f)
                    cs.showText(line)
                    cs.endText()
                }
            }
            doc.save(file)
        }
    }

    @Test
    fun aRealPdfIsReadBackWithItsWordsOnTheRightPages() {
        val file = File(paparazzi.context.cacheDir, "search-real.pdf")
        writePdf(file)
        assertTrue("the fixture PDF was written", file.length() > 500)

        PdfText.init(paparazzi.context)
        val pages = PdfText.pages(file.absolutePath)
        assertEquals("every page was read", 3, pages.size)
        assertTrue("page one carries its line", pages[0].contains("wave equation"))
        assertTrue("page two carries its line", pages[1].contains("Boundary conditions"))
        assertTrue("page three carries its line", pages[2].contains("amplitude"))
    }

    @Test
    fun searchingARealPdfPointsAtTheRightPage() {
        val file = File(paparazzi.context.cacheDir, "search-real-2.pdf")
        writePdf(file)
        PdfText.init(paparazzi.context)
        val pages = PdfText.pages(file.absolutePath)

        val boundary = searchPages(pages, "boundary")
        assertEquals("one hit for boundary", 1, boundary.size)
        assertEquals("it is on the second page", 1, boundary[0].page)
        assertTrue(boundary[0].snippet.contains("Boundary", ignoreCase = true))

        val wave = searchPages(pages, "wave")
        assertEquals("two pages talk about a wave", 2, wave.size)
        assertEquals(0, wave[0].page)
        assertEquals(2, wave[1].page)
    }

    @Test
    fun aFileThatIsNotAPdfGivesNoTextInsteadOfCrashing() {
        val file = File(paparazzi.context.cacheDir, "not-a-pdf.pdf")
        file.writeText("this is not a pdf at all")
        PdfText.init(paparazzi.context)
        assertTrue(PdfText.pages(file.absolutePath).isEmpty())
    }
}
