package com.ramez.inksync

import org.json.JSONArray
import org.json.JSONObject

/** A library folder. Folders nest through parentId; null means the top level. */
class Folder(val id: String, var name: String, var parentId: String? = null)

enum class LibraryFilter { All, Starred, Trash }

enum class LibrarySort(val label: String) { Modified("Last edited"), Created("Newest first"), Title("Title A to Z") }

enum class LibraryView { Grid, List }

object FolderJson {

    fun toJson(list: List<Folder>): JSONArray {
        val a = JSONArray()
        for (f in list) {
            val o = JSONObject()
            o.put("id", f.id)
            o.put("name", f.name)
            o.put("parent", f.parentId ?: "")
            a.put(o)
        }
        return a
    }

    fun fromJson(a: JSONArray?): List<Folder> {
        if (a == null) return emptyList()
        val out = ArrayList<Folder>(a.length())
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val id = o.optString("id", "")
            if (id.isEmpty()) continue
            val parent = o.optString("parent", "").takeIf { it.isNotEmpty() }
            out.add(Folder(id, o.optString("name", "Folder"), parent))
        }
        return out
    }
}

/** Tree helpers over the flat folder list. Pure functions, so the tests can check them. */
object Folders {

    fun children(folders: List<Folder>, parentId: String?): List<Folder> =
        folders.filter { it.parentId == parentId }.sortedBy { it.name.lowercase() }

    /** Every folder under this one, not including itself. */
    fun descendants(folders: List<Folder>, id: String): Set<String> {
        val out = LinkedHashSet<String>()
        val queue = ArrayDeque<String>()
        queue.add(id)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            for (f in folders) {
                if (f.parentId == cur && out.add(f.id)) queue.add(f.id)
            }
        }
        return out
    }

    /** "University / Physics" for a nested folder, empty for the top level. */
    fun path(folders: List<Folder>, id: String?): String {
        if (id == null) return ""
        val names = ArrayList<String>()
        var cur = folders.firstOrNull { it.id == id }
        var guard = 0
        while (cur != null && guard < 32) {
            names.add(0, cur.name)
            cur = cur.parentId?.let { p -> folders.firstOrNull { it.id == p } }
            guard++
        }
        return names.joinToString(" / ")
    }

    /** How many live notebooks sit in this folder or any folder under it. */
    fun count(notebooks: List<Notebook>, folders: List<Folder>, id: String): Int {
        val ids = descendants(folders, id) + id
        return notebooks.count { n -> n.trashedAt == 0L && n.folderId?.let { it in ids } == true }
    }
}
