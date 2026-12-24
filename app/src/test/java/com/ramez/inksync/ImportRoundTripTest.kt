package com.ramez.inksync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A page survives the JSON round trip with its ink, text, tape and layers intact. */
class ImportRoundTripTest {

    @Test
    fun pageSurvivesJsonRoundTrip() {
        val page = Page(7L, PaperTemplate.Grid)
        val s = Stroke(1L, Tool.Pen, PenType.Brush, 0xFF2563EB.toInt(), 1f, 4.2f, LayerId.Ink)
        s.points.add(InkPoint(10f, 12f, 3L, 4f))
        s.points.add(InkPoint(30f, 44f, 9L, 5.5f))
        page.strokes.add(s)
        page.texts.add(TextItem(2L, 5f, 6f, "hello", 12f, 0xFF111827.toInt(), LayerId.Annotation, true))
        page.tapes.add(TapeItem(3L, 1f, 2f, 30f, 10f))
        val json = InkJson.pageToJson(page)
        val back = InkJson.pageFromJson(JSONObject(json.toString()))
        assertEquals(1, back.strokes.size)
        assertEquals(PenType.Brush, back.strokes[0].pen)
        assertEquals(2, back.strokes[0].points.size)
        assertEquals(5.5f, back.strokes[0].points[1].w, 0.001f)
        assertEquals("hello", back.texts[0].text)
        assertTrue(back.texts[0].sticky)
        assertEquals(PaperTemplate.Grid, back.template)
    }

    @Test
    fun notebookSurvivesJsonRoundTrip() {
        val nb = Notebook(9L, "Physics", listOf("Math", "Semester2"), mutableListOf(Page(1L), Page(2L, PaperTemplate.Dotted)))
        val back = InkJson.notebookFromJson(JSONObject(InkJson.notebookToJson(nb).toString()))
        assertEquals("Physics", back.title)
        assertEquals(2, back.pages.size)
        assertEquals(listOf("Math", "Semester2"), back.tags)
        assertEquals(PaperTemplate.Dotted, back.pages[1].template)
    }

    @Test
    fun pdfPagesKeepTheirIndex() {
        val page = Page(3L, PaperTemplate.Blank, pdfPage = 4)
        val back = InkJson.pageFromJson(JSONObject(InkJson.pageToJson(page).toString()))
        assertEquals(4, back.pdfPage)
    }

    @Test
    fun notebookKeepsItsPdfPath() {
        val nb = Notebook(11L, "PDF", listOf(), mutableListOf(Page(1L, PaperTemplate.Blank, pdfPage = 0)))
        nb.pdfPath = "/data/user/0/com.ramez.inksync/files/notebooks/11/source.pdf"
        val back = InkJson.notebookFromJson(JSONObject(InkJson.notebookToJson(nb).toString()))
        assertEquals("/data/user/0/com.ramez.inksync/files/notebooks/11/source.pdf", back.pdfPath)
        assertEquals(0, back.pages[0].pdfPage)
    }

    @Test
    fun pageKeepsItsVoiceNotePath() {
        val page = Page(5L, PaperTemplate.Lined)
        page.audioPath = "/data/user/0/com.ramez.inksync/files/notebooks/5/note-5.m4a"
        val back = InkJson.pageFromJson(JSONObject(InkJson.pageToJson(page).toString()))
        assertEquals("/data/user/0/com.ramez.inksync/files/notebooks/5/note-5.m4a", back.audioPath)
    }

    @Test
    fun pageWithoutVoiceNoteStaysEmpty() {
        val back = InkJson.pageFromJson(JSONObject(InkJson.pageToJson(Page(6L)).toString()))
        assertEquals(null, back.audioPath)
    }
}
