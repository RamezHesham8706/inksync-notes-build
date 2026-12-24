package com.ramez.inksync

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The folder tree, and the library fields that ride along in the notebook file. */
class FoldersTest {

    private val tree = listOf(
        Folder("u", "University", null),
        Folder("p", "Physics", "u"),
        Folder("l", "Labs", "p"),
        Folder("w", "Work", null),
    )

    @Test
    fun topLevelHoldsOnlyTheRoots() {
        assertEquals(listOf("u", "w"), Folders.children(tree, null).map { it.id })
    }

    @Test
    fun childrenAreSortedByName() {
        val more = tree + listOf(Folder("a", "Algebra", "u"))
        assertEquals(listOf("a", "p"), Folders.children(more, "u").map { it.id })
    }

    @Test
    fun descendantsGoAllTheWayDown() {
        assertEquals(setOf("p", "l"), Folders.descendants(tree, "u"))
        assertEquals(setOf("l"), Folders.descendants(tree, "p"))
        assertTrue(Folders.descendants(tree, "w").isEmpty())
    }

    @Test
    fun pathReadsFromTheTop() {
        assertEquals("University / Physics / Labs", Folders.path(tree, "l"))
        assertEquals("Work", Folders.path(tree, "w"))
        assertEquals("", Folders.path(tree, null))
        assertEquals("", Folders.path(tree, "missing"))
    }

    @Test
    fun countIncludesNotebooksInSubfoldersButNotTrashedOnes() {
        val a = Notebook(1L, "A", listOf(), mutableListOf(Page(1L)), folderId = "u")
        val b = Notebook(2L, "B", listOf(), mutableListOf(Page(1L)), folderId = "l")
        val c = Notebook(3L, "C", listOf(), mutableListOf(Page(1L)), folderId = "w")
        val gone = Notebook(4L, "Gone", listOf(), mutableListOf(Page(1L)), folderId = "p", trashedAt = 99L)
        val all = listOf(a, b, c, gone)
        assertEquals(2, Folders.count(all, tree, "u"))
        assertEquals(1, Folders.count(all, tree, "p"))
        assertEquals(1, Folders.count(all, tree, "w"))
    }

    @Test
    fun aCycleInTheTreeDoesNotHangThePath() {
        val broken = listOf(Folder("x", "X", "y"), Folder("y", "Y", "x"))
        assertTrue(Folders.path(broken, "x").isNotEmpty())
    }

    @Test
    fun foldersSurviveTheirFile() {
        val back = FolderJson.fromJson(JSONArray(FolderJson.toJson(tree).toString()))
        assertEquals(4, back.size)
        assertEquals("Physics", back[1].name)
        assertEquals("u", back[1].parentId)
        assertEquals(null, back[0].parentId)
    }

    @Test
    fun aNotebookKeepsItsStarFolderAndTrashDate() {
        val n = Notebook(7L, "Physics", listOf("Math"), mutableListOf(Page(1L)))
        n.starred = true
        n.folderId = "p"
        n.trashedAt = 4242L
        val back = InkJson.notebookFromJson(JSONObject(InkJson.notebookToJson(n).toString()))
        assertTrue(back.starred)
        assertEquals("p", back.folderId)
        assertEquals(4242L, back.trashedAt)
    }

    @Test
    fun anOlderNotebookOpensLiveAndUnstarred() {
        val back = InkJson.notebookFromJson(JSONObject().put("id", 8L).put("title", "Old"))
        assertEquals(false, back.starred)
        assertEquals(null, back.folderId)
        assertEquals(0L, back.trashedAt)
    }
}
