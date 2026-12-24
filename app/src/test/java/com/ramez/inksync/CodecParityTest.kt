package com.ramez.inksync

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/**
 * The tablet's codec (org.json, in the app module) and the shared codec (InkJsonTree, used by the
 * desktop build) have to agree, or a notebook saved on one machine opens wrong on the other.
 */
class CodecParityTest {

    @Test
    fun sharedCodecReadsWhatAndroidWrites() {
        val androidText = InkJson.notebookToJson(InkJson.notebookFromJson(JSONObject(SAMPLE))).toString()
        val tree = JsonParse(androidText).parse() as J.Obj
        val nb = InkTree.notebook(tree)

        assertEquals("Engineering Physics - Lecture 04", nb.title)
        assertEquals(2, nb.pages.size)
        assertEquals(1, nb.pages[0].strokes.size)
        assertEquals(2, nb.pages[0].strokes[0].points.size)
        assertEquals(200f, nb.pages[0].strokes[0].points[1].x, 0.01f)
        assertEquals(1, nb.pages[0].texts.size)
        assertEquals("Review before Exam 2!", nb.pages[0].texts[0].text)
        assertEquals(listOf("Physics", "Semester2"), nb.tags)
    }

    @Test
    fun androidReadsWhatTheSharedCodecWrites() {
        val tree = JsonParse(SAMPLE).parse() as J.Obj
        val nb = InkTree.notebook(tree)
        InkTree.writeStrokes(tree, 0, nb.pages[0])
        InkTree.touch(tree, 1765000000000L)

        val back = InkJson.notebookFromJson(JSONObject(tree.toJsonText()))
        assertEquals(nb.pages.size, back.pages.size)
        assertEquals(nb.pages[0].strokes.size, back.pages[0].strokes.size)
        assertEquals(nb.pages[0].strokes[0].points.size, back.pages[0].strokes[0].points.size)
        assertEquals(nb.pages[0].texts[0].text, back.pages[0].texts[0].text)
        assertEquals(nb.title, back.title)
        assertEquals(1765000000000L, back.modified)
    }

    @Test
    fun savingKeepsTheFieldsTheDesktopDoesNotTouch() {
        val tree = JsonParse(SAMPLE).parse() as J.Obj
        val cardsBefore = requireNotNull(tree["cards"]).toJsonText()
        val folderBefore = tree.str("folder")
        val nb = InkTree.notebook(tree)
        InkTree.writeStrokes(tree, 0, nb.pages[0])
        InkTree.touch(tree, 1L)

        assertEquals(cardsBefore, requireNotNull(tree["cards"]).toJsonText())
        assertEquals(folderBefore, tree.str("folder"))
        assertFalse(tree.bool("star"))
    }

    private val SAMPLE = """
        {"id":7,"title":"Engineering Physics - Lecture 04","modified":1765000000000,
         "cover":-14750173,"pdfPath":"","tags":["Physics","Semester2"],
         "pages":[
           {"id":1,"template":"Grid","pdfPage":-1,
            "strokes":[
              {"id":1,"tool":"Pen","pen":"Fountain","color":-15066598,"alpha":1.0,"width":3.2,"layer":"Ink",
               "points":[[80.0,150.0,0,3.2],[200.0,146.0,1,3.2]]}
            ],
            "texts":[{"id":10,"x":520.0,"y":700.0,"text":"Review before Exam 2!","size":16.0,"color":-15066598,"layer":"Annotation","sticky":true}],
            "tapes":[],"images":[]},
           {"id":2,"template":"Lined","pdfPage":-1,"strokes":[],"texts":[],"tapes":[],"images":[]}
         ],
         "cards":[{"id":1,"q":"What is a moment?","a":"Force times distance","ease":2.5,"interval":0.0,"reps":0,"lapses":0,"due":0,"page":1}],
         "folder":"","star":false,"trashed":0}
    """.trimIndent()
}
