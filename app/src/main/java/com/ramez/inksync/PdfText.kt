package com.ramez.inksync

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

/**
 * The text of each PDF page, for searching.
 *
 * The page pictures on screen come from the platform renderer; this is only for reading the words
 * out of the file, which the platform renderer cannot do. Every call is guarded: a PDF that cannot
 * be read gives an empty list rather than a crash, and search then simply finds nothing.
 */
object PdfText {

    private var ready = false

    /** Why the last read failed, for the person using the app and for the tests. */
    var lastError: String? = null

    fun init(context: Context) {
        if (ready) return
        runCatching { PDFBoxResourceLoader.init(context.applicationContext) }
        ready = true
    }

    /** One entry per page, in page order. Empty when the file is missing or unreadable. */
    fun pages(path: String): List<String> {
        lastError = null
        val f = File(path)
        if (!f.exists()) {
            lastError = "no file at $path"
            return emptyList()
        }
        return try {
            PDDocument.load(f).use { doc ->
                val stripper = PDFTextStripper()
                (1..doc.numberOfPages).map { n ->
                    stripper.startPage = n
                    stripper.endPage = n
                    stripper.getText(doc)
                }
            }
        } catch (e: Throwable) {
            // A PDF that cannot be read must not take the app down with it; the search simply finds
            // nothing, and the reason is kept so the screen can say why.
            lastError = "${e::class.java.simpleName}: ${e.message}"
            emptyList()
        }
    }
}
