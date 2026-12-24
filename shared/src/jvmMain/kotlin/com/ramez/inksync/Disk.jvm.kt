package com.ramez.inksync

import java.io.File
import java.io.FileOutputStream

actual object Disk {
    actual fun writeAtomically(path: String, text: String): Boolean {
        val target = File(path)
        val dir = target.parentFile ?: return false
        dir.mkdirs()
        val tmp = File(dir, target.name + ".tmp")
        val bak = File(dir, target.name + ".bak")
        return try {
            FileOutputStream(tmp).use { out ->
                out.write(text.toByteArray(Charsets.UTF_8))
                out.flush()
                out.fd.sync()
            }
            if (target.isFile && target.length() > 0L) {
                bak.delete()
                target.copyTo(bak, overwrite = true)
            }
            val moved = tmp.renameTo(target)
            if (!moved) tmp.delete()
            moved
        } catch (t: Throwable) {
            tmp.delete()
            false
        }
    }

    actual fun readOrNull(path: String): String? {
        val f = File(path)
        if (!f.isFile) return null
        return runCatching { f.readText() }.getOrNull()
    }

    actual fun exists(path: String): Boolean = File(path).isFile

    actual fun delete(path: String) {
        runCatching { File(path).delete() }
    }
}
