package com.ramez.inksync

import org.json.JSONArray
import org.json.JSONObject

object InkJson {

    fun pageToJson(p: Page): JSONObject {
        val o = JSONObject()
        o.put("id", p.id)
        o.put("template", p.template.name)
        o.put("pdfPage", p.pdfPage)
        p.audioPath?.let { o.put("audio", it) }
        val strokes = JSONArray()
        for (s in p.strokes) {
            val so = JSONObject()
            so.put("id", s.id); so.put("tool", s.tool.name); so.put("pen", s.pen.name)
            so.put("color", s.colorArgb); so.put("alpha", s.alpha.toDouble())
            so.put("width", s.baseWidth.toDouble()); so.put("layer", s.layer.name)
            s.shape?.let { so.put("shape", it.name) }
            val pts = JSONArray()
            for (pt in s.points) {
                val a = JSONArray()
                a.put(pt.x.toDouble()); a.put(pt.y.toDouble()); a.put(pt.t); a.put(pt.w.toDouble())
                pts.put(a)
            }
            so.put("points", pts)
            strokes.put(so)
        }
        o.put("strokes", strokes)
        val texts = JSONArray()
        for (t in p.texts) {
            val to = JSONObject()
            to.put("id", t.id); to.put("x", t.x.toDouble()); to.put("y", t.y.toDouble())
            to.put("text", t.text); to.put("size", t.sizeSp.toDouble()); to.put("color", t.colorArgb)
            to.put("layer", t.layer.name); to.put("sticky", t.sticky)
            texts.put(to)
        }
        o.put("texts", texts)
        val tapes = JSONArray()
        for (t in p.tapes) {
            val to = JSONObject()
            to.put("id", t.id); to.put("x", t.x.toDouble()); to.put("y", t.y.toDouble())
            to.put("w", t.w.toDouble()); to.put("h", t.h.toDouble()); to.put("revealed", t.revealed)
            tapes.put(to)
        }
        o.put("tapes", tapes)
        val images = JSONArray()
        for (im in p.images) {
            val io = JSONObject()
            io.put("id", im.id); io.put("path", im.path); io.put("x", im.x.toDouble())
            io.put("y", im.y.toDouble()); io.put("w", im.w.toDouble()); io.put("h", im.h.toDouble())
            images.put(io)
        }
        o.put("images", images)
        return o
    }

    fun pageFromJson(o: JSONObject): Page {
        val p = Page(
            id = o.optLong("id", 1L),
            template = runCatching { PaperTemplate.valueOf(o.optString("template", PaperTemplate.Lined.name)) }
                .getOrDefault(PaperTemplate.Lined),
            pdfPage = o.optInt("pdfPage", -1),
            audioPath = o.optString("audio", "").takeIf { it.isNotEmpty() },
        )
        val strokes = o.optJSONArray("strokes") ?: JSONArray()
        for (i in 0 until strokes.length()) {
            val so = strokes.getJSONObject(i)
            val s = Stroke(
                id = so.optLong("id", i.toLong()),
                tool = runCatching { Tool.valueOf(so.optString("tool", Tool.Pen.name)) }.getOrDefault(Tool.Pen),
                pen = runCatching { PenType.valueOf(so.optString("pen", PenType.Fountain.name)) }.getOrDefault(PenType.Fountain),
                colorArgb = so.optInt("color", 0xFF111827.toInt()),
                alpha = so.optDouble("alpha", 1.0).toFloat(),
                baseWidth = so.optDouble("width", 4.0).toFloat(),
                layer = runCatching { LayerId.valueOf(so.optString("layer", LayerId.Ink.name)) }.getOrDefault(LayerId.Ink),
                shape = so.optString("shape", "").takeIf { it.isNotEmpty() }?.let { runCatching { ShapeKind.valueOf(it) }.getOrNull() },
            )
            val pts = so.optJSONArray("points") ?: JSONArray()
            for (k in 0 until pts.length()) {
                val a = pts.getJSONArray(k)
                s.points.add(InkPoint(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.optLong(2), a.getDouble(3).toFloat()))
            }
            p.strokes.add(s)
        }
        val texts = o.optJSONArray("texts") ?: JSONArray()
        for (i in 0 until texts.length()) {
            val to = texts.getJSONObject(i)
            p.texts.add(
                TextItem(
                    to.optLong("id", i.toLong()), to.optDouble("x", 0.0).toFloat(), to.optDouble("y", 0.0).toFloat(),
                    to.optString("text", ""), to.optDouble("size", 14.0).toFloat(), to.optInt("color", 0xFF111827.toInt()),
                    runCatching { LayerId.valueOf(to.optString("layer", LayerId.Annotation.name)) }.getOrDefault(LayerId.Annotation),
                    to.optBoolean("sticky", false),
                ),
            )
        }
        val tapes = o.optJSONArray("tapes") ?: JSONArray()
        for (i in 0 until tapes.length()) {
            val to = tapes.getJSONObject(i)
            p.tapes.add(
                TapeItem(
                    to.optLong("id", i.toLong()), to.optDouble("x", 0.0).toFloat(), to.optDouble("y", 0.0).toFloat(),
                    to.optDouble("w", 0.0).toFloat(), to.optDouble("h", 0.0).toFloat(), to.optBoolean("revealed", false),
                ),
            )
        }
        val images = o.optJSONArray("images") ?: JSONArray()
        for (i in 0 until images.length()) {
            val io = images.getJSONObject(i)
            p.images.add(
                ImageItem(
                    io.optLong("id", i.toLong()), io.optString("path", ""), io.optDouble("x", 0.0).toFloat(),
                    io.optDouble("y", 0.0).toFloat(), io.optDouble("w", 0.0).toFloat(), io.optDouble("h", 0.0).toFloat(),
                ),
            )
        }
        return p
    }

    fun notebookToJson(n: Notebook): JSONObject {
        val o = JSONObject()
        o.put("id", n.id); o.put("title", n.title); o.put("modified", n.modified)
        o.put("originId", n.originId)
        o.put("cover", n.coverColor); o.put("pdfPath", n.pdfPath ?: "")
        val tags = JSONArray(); for (t in n.tags) tags.put(t); o.put("tags", tags)
        val pages = JSONArray(); for (p in n.pages) pages.put(pageToJson(p)); o.put("pages", pages)
        o.put("cards", CardJson.toJson(n.cards))
        o.put("folder", n.folderId ?: ""); o.put("star", n.starred); o.put("trashed", n.trashedAt)
        return o
    }

    fun notebookFromJson(o: JSONObject): Notebook {
        val n = Notebook(
            id = o.optLong("id", 1L),
            title = o.optString("title", "Notebook"),
            tags = (0 until (o.optJSONArray("tags")?.length() ?: 0)).map { o.getJSONArray("tags").optString(it) },
            coverColor = o.optInt("cover", 0xFF1F3A63.toInt()),
            modified = o.optLong("modified", System.currentTimeMillis()),
        )
        n.originId = o.optLong("originId", n.id)
        n.pdfPath = o.optString("pdfPath", "").takeIf { it.isNotEmpty() }
        n.folderId = o.optString("folder", "").takeIf { it.isNotEmpty() }
        n.starred = o.optBoolean("star", false)
        n.trashedAt = o.optLong("trashed", 0L)
        val pages = o.optJSONArray("pages") ?: JSONArray()
        for (i in 0 until pages.length()) n.pages.add(pageFromJson(pages.getJSONObject(i)))
        n.cards.addAll(CardJson.fromJson(o.optJSONArray("cards")))
        if (n.pages.isEmpty()) n.pages.add(Page(1L))
        return n
    }

    /**
     * What a notebook holds, ignoring where it lives and when it was last saved: two copies of one
     * notebook on two devices give the same fingerprint, so an import can say "this is the same
     * notebook, nothing changed" instead of guessing from timestamps.
     */
    fun fingerprint(n: Notebook): String {
        val sb = StringBuilder()
        sb.append(n.title).append('|').append(n.tags.joinToString(",")).append('|').append(n.coverColor)
        for (p in n.pages) {
            sb.append("|P").append(p.template).append(':').append(p.strokes.size).append(',').append(p.texts.size)
            for (s in p.strokes) {
                sb.append(";S").append(s.tool).append(',').append(s.pen).append(',').append(s.colorArgb)
                sb.append(',').append(s.baseWidth).append(',').append(s.points.size)
                for (pt in s.points) sb.append(',').append(pt.x.toInt()).append(':').append(pt.y.toInt())
            }
            for (t in p.texts) sb.append(";T").append(t.text).append(',').append(t.x.toInt()).append(',').append(t.y.toInt())
            for (i in p.images) sb.append(";I").append(i.x.toInt()).append(',').append(i.y.toInt()).append(',').append(i.w.toInt()).append(',').append(i.h.toInt())
            for (a in p.tapes) sb.append(";A").append(a.x.toInt()).append(',').append(a.y.toInt()).append(',').append(a.w.toInt())
        }
        val md = java.security.MessageDigest.getInstance("SHA-256")
        val bytes = md.digest(sb.toString().toByteArray())
        val hex = StringBuilder()
        for (b in bytes) hex.append("%02x".format(b))
        return hex.toString()
    }
}
