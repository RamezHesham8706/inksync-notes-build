package com.ramez.inksync

/**
 * A tiny JSON tree and the notebook mapping built on it.
 *
 * The tablet writes notebooks with the Android org.json library, which the laptop does not have.
 * This keeps one reader and one writer for the same manifest.json format, in code both platforms
 * compile, so a notebook saved on the laptop opens on the tablet and the other way round.
 */
sealed class J {
    class Obj(val map: MutableMap<String, J> = LinkedHashMap()) : J() {
        operator fun get(k: String): J? = map[k]
        operator fun set(k: String, v: J) { map[k] = v }
        fun obj(k: String): Obj? = map[k] as? Obj
        fun arr(k: String): Arr? = map[k] as? Arr
        fun str(k: String, d: String = ""): String = (map[k] as? Str)?.v ?: d
        fun num(k: String, d: Double = 0.0): Double = (map[k] as? Num)?.v ?: d
        fun int(k: String, d: Int = 0): Int = num(k, d.toDouble()).toInt()
        fun long(k: String, d: Long = 0L): Long = num(k, d.toDouble()).toLong()
        fun bool(k: String, d: Boolean = false): Boolean = (map[k] as? Bool)?.v ?: d
    }

    class Arr(val list: MutableList<J> = mutableListOf()) : J() {
        val size: Int get() = list.size
        operator fun get(i: Int): J? = list.getOrNull(i)
        fun obj(i: Int): Obj? = list.getOrNull(i) as? Obj
    }

    class Str(val v: String) : J()
    class Num(val v: Double) : J()
    class Bool(val v: Boolean) : J()
    object Null : J()
}

fun J.writeTo(sb: StringBuilder) {
    when (this) {
        is J.Obj -> {
            sb.append('{')
            var first = true
            for ((k, v) in map) {
                if (!first) sb.append(',')
                first = false
                appendJsonString(sb, k)
                sb.append(':')
                v.writeTo(sb)
            }
            sb.append('}')
        }
        is J.Arr -> {
            sb.append('[')
            list.forEachIndexed { i, v ->
                if (i > 0) sb.append(',')
                v.writeTo(sb)
            }
            sb.append(']')
        }
        is J.Str -> appendJsonString(sb, v)
        is J.Num -> sb.append(numberText(v))
        is J.Bool -> sb.append(if (v) "true" else "false")
        J.Null -> sb.append("null")
    }
}

fun J.toJsonText(): String = StringBuilder().also { writeTo(it) }.toString()

private fun numberText(v: Double): String {
    if (v.isNaN() || v.isInfinite()) return "0"
    val asLong = v.toLong()
    return if (asLong.toDouble() == v) asLong.toString() else v.toString()
}

private fun appendJsonString(sb: StringBuilder, s: String) {
    sb.append('"')
    for (c in s) {
        when (c) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (c < ' ') sb.append("\\u").append(c.code.toString(16).padStart(4, '0')) else sb.append(c)
        }
    }
    sb.append('"')
}

/** Parses one JSON document, or null when the text is not valid JSON. */
class JsonParse(private val s: String) {
    private var i = 0

    fun parse(): J? {
        val v = value()
        skipWs()
        return if (i == s.length) v else null
    }

    private fun skipWs() {
        while (i < s.length && s[i].isWhitespace()) i++
    }

    private fun value(): J? {
        skipWs()
        if (i >= s.length) return null
        return when (s[i]) {
            '{' -> obj()
            '[' -> arr()
            '"' -> J.Str(string())
            't' -> literal("true", J.Bool(true))
            'f' -> literal("false", J.Bool(false))
            'n' -> literal("null", J.Null)
            else -> number()
        }
    }

    private fun literal(word: String, v: J): J? {
        if (!s.startsWith(word, i)) return null
        i += word.length
        return v
    }

    private fun obj(): J? {
        i++
        val o = J.Obj()
        skipWs()
        if (i < s.length && s[i] == '}') { i++; return o }
        while (i < s.length) {
            skipWs()
            if (i >= s.length || s[i] != '"') return null
            val k = string()
            skipWs()
            if (i >= s.length || s[i] != ':') return null
            i++
            val v = value() ?: return null
            o.map[k] = v
            skipWs()
            if (i < s.length && s[i] == ',') { i++; continue }
            if (i < s.length && s[i] == '}') { i++; return o }
            return null
        }
        return null
    }

    private fun arr(): J? {
        i++
        val a = J.Arr()
        skipWs()
        if (i < s.length && s[i] == ']') { i++; return a }
        while (i < s.length) {
            val v = value() ?: return null
            a.list.add(v)
            skipWs()
            if (i < s.length && s[i] == ',') { i++; continue }
            if (i < s.length && s[i] == ']') { i++; return a }
            return null
        }
        return null
    }

    private fun string(): String {
        i++
        val sb = StringBuilder()
        while (i < s.length) {
            val c = s[i++]
            when (c) {
                '"' -> return sb.toString()
                '\\' -> {
                    if (i >= s.length) return sb.toString()
                    when (val e = s[i++]) {
                        'n' -> sb.append('\n')
                        't' -> sb.append('\t')
                        'r' -> sb.append('\r')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            if (i + 4 <= s.length) {
                                sb.append(s.substring(i, i + 4).toIntOrNull(16)?.toChar() ?: '?')
                                i += 4
                            }
                        }
                        else -> sb.append(e)
                    }
                }
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    private fun number(): J? {
        val start = i
        while (i < s.length) {
            val c = s[i]
            if (c.isDigit() || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++ else break
        }
        if (i == start) return null
        return J.Num(s.substring(start, i).toDoubleOrNull() ?: return null)
    }
}

/** Reads and writes the notebook manifest the tablet already uses. */
object InkTree {

    fun notebook(root: J.Obj): Notebook {
        val n = Notebook(
            id = root.long("id", 1L),
            title = root.str("title", "Notebook"),
            coverColor = root.int("cover", 0xFF1F3A63.toInt()),
            modified = root.long("modified", 0L),
        )
        root.arr("tags")?.list?.forEach { if (it is J.Str) n.tags = n.tags + it.v }
        n.pdfPath = root.str("pdfPath", "").takeIf { it.isNotEmpty() }
        n.folderId = root.str("folder", "").takeIf { it.isNotEmpty() }
        n.starred = root.bool("star", false)
        n.trashedAt = root.long("trashed", 0L)
        val pages = root.arr("pages")
        if (pages != null) {
            for (k in 0 until pages.size) pages.obj(k)?.let { n.pages.add(page(it, k + 1L)) }
        }
        if (n.pages.isEmpty()) n.pages.add(Page(1L))
        return n
    }

    fun page(o: J.Obj, fallbackId: Long): Page {
        val p = Page(
            id = o.long("id", fallbackId),
            template = enumOf(PaperTemplate.values(), o.str("template", PaperTemplate.Lined.name), PaperTemplate.Lined),
            pdfPage = o.int("pdfPage", -1),
            audioPath = o.str("audio", "").takeIf { it.isNotEmpty() },
        )
        val strokes = o.arr("strokes")
        if (strokes != null) {
            for (k in 0 until strokes.size) {
                val so = strokes.obj(k) ?: continue
                val st = Stroke(
                    id = so.long("id", k.toLong()),
                    tool = enumOf(Tool.values(), so.str("tool", Tool.Pen.name), Tool.Pen),
                    pen = enumOf(PenType.values(), so.str("pen", PenType.Fountain.name), PenType.Fountain),
                    colorArgb = so.int("color", 0xFF111827.toInt()),
                    alpha = so.num("alpha", 1.0).toFloat(),
                    baseWidth = so.num("width", 4.0).toFloat(),
                    layer = enumOf(LayerId.values(), so.str("layer", LayerId.Ink.name), LayerId.Ink),
                    shape = so.str("shape", "").takeIf { it.isNotEmpty() }?.let { name ->
                        ShapeKind.values().firstOrNull { it.name == name }
                    },
                )
                val pts = so.arr("points")
                if (pts != null) {
                    for (q in 0 until pts.size) {
                        val a = pts[q] as? J.Arr ?: continue
                        val x = (a[0] as? J.Num)?.v?.toFloat() ?: 0f
                        val y = (a[1] as? J.Num)?.v?.toFloat() ?: 0f
                        val t = (a[2] as? J.Num)?.v?.toLong() ?: 0L
                        val w = (a[3] as? J.Num)?.v?.toFloat() ?: 0f
                        st.points.add(InkPoint(x, y, t, w))
                    }
                }
                p.strokes.add(st)
            }
        }
        val texts = o.arr("texts")
        if (texts != null) {
            for (k in 0 until texts.size) {
                val to = texts.obj(k) ?: continue
                p.texts.add(
                    TextItem(
                        id = to.long("id", k.toLong()),
                        x = to.num("x", 0.0).toFloat(),
                        y = to.num("y", 0.0).toFloat(),
                        text = to.str("text", ""),
                        sizeSp = to.num("size", 14.0).toFloat(),
                        colorArgb = to.int("color", 0xFF111827.toInt()),
                        layer = enumOf(LayerId.values(), to.str("layer", LayerId.Annotation.name), LayerId.Annotation),
                        sticky = to.bool("sticky", false),
                    ),
                )
            }
        }
        val tapes = o.arr("tapes")
        if (tapes != null) {
            for (k in 0 until tapes.size) {
                val to = tapes.obj(k) ?: continue
                p.tapes.add(
                    TapeItem(
                        to.long("id", k.toLong()), to.num("x", 0.0).toFloat(), to.num("y", 0.0).toFloat(),
                        to.num("w", 0.0).toFloat(), to.num("h", 0.0).toFloat(), to.bool("revealed", false),
                    ),
                )
            }
        }
        val images = o.arr("images")
        if (images != null) {
            for (k in 0 until images.size) {
                val io = images.obj(k) ?: continue
                p.images.add(
                    ImageItem(
                        io.long("id", k.toLong()), io.str("path", ""), io.num("x", 0.0).toFloat(),
                        io.num("y", 0.0).toFloat(), io.num("w", 0.0).toFloat(), io.num("h", 0.0).toFloat(),
                    ),
                )
            }
        }
        return p
    }

    /** Replaces one page's strokes in the file tree, leaving every other field of the manifest alone. */
    fun writeStrokes(root: J.Obj, index: Int, page: Page) {
        val pages = root.arr("pages") ?: return
        val po = pages.obj(index) ?: return
        val arr = J.Arr()
        for (s in page.strokes) {
            val so = J.Obj()
            so["id"] = J.Num(s.id.toDouble())
            so["tool"] = J.Str(s.tool.name)
            so["pen"] = J.Str(s.pen.name)
            so["color"] = J.Num(s.colorArgb.toDouble())
            so["alpha"] = J.Num(s.alpha.toDouble())
            so["width"] = J.Num(s.baseWidth.toDouble())
            so["layer"] = J.Str(s.layer.name)
            s.shape?.let { so["shape"] = J.Str(it.name) }
            val pts = J.Arr()
            for (p in s.points) {
                val a = J.Arr()
                a.list.add(J.Num(p.x.toDouble()))
                a.list.add(J.Num(p.y.toDouble()))
                a.list.add(J.Num(p.t.toDouble()))
                a.list.add(J.Num(p.w.toDouble()))
                pts.list.add(a)
            }
            so["points"] = pts
            arr.list.add(so)
        }
        po["strokes"] = arr
    }

    fun writePdfPath(root: J.Obj, path: String?) {
        root["pdfPath"] = J.Str(path ?: "")
    }

    fun writePagePdf(root: J.Obj, index: Int, pdfPage: Int) {
        val po = root.arr("pages")?.obj(index) ?: return
        po["pdfPage"] = J.Num(pdfPage.toDouble())
    }

    fun writeTexts(root: J.Obj, index: Int, page: Page) {
        val pages = root.arr("pages") ?: return
        val po = pages.obj(index) ?: return
        val arr = J.Arr()
        for (t in page.texts) {
            val to = J.Obj()
            to["id"] = J.Num(t.id.toDouble())
            to["x"] = J.Num(t.x.toDouble())
            to["y"] = J.Num(t.y.toDouble())
            to["text"] = J.Str(t.text)
            to["size"] = J.Num(t.sizeSp.toDouble())
            to["color"] = J.Num(t.colorArgb.toDouble())
            to["layer"] = J.Str(t.layer.name)
            to["sticky"] = J.Bool(t.sticky)
            arr.list.add(to)
        }
        po["texts"] = arr
    }

    fun touch(root: J.Obj, ts: Long) {
        root["modified"] = J.Num(ts.toDouble())
    }

    private fun <T> enumOf(values: Array<T>, name: String, fallback: T): T where T : Enum<T> =
        values.firstOrNull { it.name == name } ?: fallback
}
