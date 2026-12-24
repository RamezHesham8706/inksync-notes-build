package com.ramez.inksync

import java.io.File
import java.util.Locale

/**
 * The PDF the search tests read, written by the test itself.
 *
 * An earlier version of these tests read a real lecture handout taken from a university course.
 * That is somebody else's document, so it does not belong in this repository: this builds a small
 * PDF with the same shape the app has to cope with - several pages, a heading, equations written
 * as text, a nearly empty page and a credit line on the last page - and nothing else.
 */
object LecturePdf {

    /** What each page says. The search tests check these words, so the content is fixed here. */
    private val pages: List<List<String>> = listOf(
        listOf("Lecture 9", "Wave equation and dispersion", "8.03 Physics III"),
        listOf("The wave equation", "The string obeys the wave equation in one dimension.", "the tension and the mass density set the speed"),
        listOf("Boundary conditions", "The string is fixed at both ends.", "The boundary conditions pick out the allowed modes."),
        listOf("Dispersion", "omega equals v k for the ideal string.", "the modes are equally spaced in frequency"),
        listOf("Summary"),
        listOf("MIT OpenCourseWare", "8.03 Physics III, Lecture 9"),
    )

    /** Writes the PDF into [dir] and returns the file. Regenerated on every run. */
    fun write(dir: File): File {
        dir.mkdirs()
        val file = File(dir, "lecture-9.pdf")
        val count = pages.size
        val firstPage = 4
        val pageNums = (0 until count).map { firstPage + it * 2 }
        val contentNums = pageNums.map { it + 1 }

        val objects = ArrayList<String>()
        objects.add("<< /Type /Catalog /Pages 2 0 R >>")
        objects.add("<< /Type /Pages /Kids [${pageNums.joinToString(" ") { "$it 0 R" }}] /Count $count >>")
        objects.add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica /Encoding /WinAnsiEncoding >>")
        pages.forEachIndexed { i, lines ->
            val stream = contentStream(lines)
            objects.add(
                "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] " +
                    "/Resources << /Font << /F1 3 0 R >> >> /Contents ${contentNums[i]} 0 R >>"
            )
            objects.add("<< /Length ${stream.toByteArray(Charsets.ISO_8859_1).size} >>\nstream\n$stream\nendstream")
        }

        val sb = StringBuilder()
        sb.append("%PDF-1.4\n")
        val offsets = IntArray(objects.size)
        objects.forEachIndexed { i, body ->
            offsets[i] = sb.length
            sb.append("${i + 1} 0 obj\n").append(body).append("\nendobj\n")
        }
        val xrefAt = sb.length
        sb.append("xref\n0 ${objects.size + 1}\n")
        sb.append("0000000000 65535 f \n")
        for (off in offsets) sb.append(String.format(Locale.ROOT, "%010d 00000 n \n", off))
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xrefAt\n%%EOF\n")
        file.writeText(sb.toString(), Charsets.ISO_8859_1)
        return file
    }

    private fun contentStream(lines: List<String>): String {
        val sb = StringBuilder()
        var y = 780
        lines.forEachIndexed { i, line ->
            val size = if (i == 0) 20 else 12
            sb.append("BT /F1 $size Tf 60 $y Td (${escape(line)}) Tj ET\n")
            y -= size + 14
        }
        return sb.toString()
    }

    private fun escape(s: String): String {
        val sb = StringBuilder()
        for (c in s) when (c) {
            '(', ')', '\\' -> sb.append('\\').append(c)
            else -> sb.append(c)
        }
        return sb.toString()
    }
}
