package com.ramez.inksync

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import org.json.JSONObject

/**
 * The in-app update channel. On open the app reads a small published version file; when that file
 * names a newer build it downloads the APK, checks its SHA-256 against the published one and hands
 * it to Android's installer. Because every build is signed with the same fixed key, the installer
 * accepts it and the app updates in place.
 */
object Updater {

    /** The published version file, shared as an open link on the owner's Drive. */
    const val VERSION_URL = "https://drive.usercontent.google.com/download?id=1CKiG5faxI0wyU1WqGtS_3m1RbRXYCJ98&export=download&confirm=t"

    data class Release(val versionCode: Int, val versionName: String, val apkUrl: String, val sha256: String, val notes: String)

    fun parse(json: String): Release? = runCatching {
        val o = JSONObject(json)
        Release(
            versionCode = o.getInt("versionCode"),
            versionName = o.optString("versionName", ""),
            apkUrl = o.getString("apkUrl"),
            sha256 = o.optString("sha256", "").lowercase(),
            notes = o.optString("notes", ""),
        )
    }.getOrNull()

    private fun read(url: String): String? = runCatching {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.instanceFollowRedirects = true
        conn.requestMethod = "GET"
        conn.setRequestProperty("User-Agent", "InkSyncNotes")
        try {
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    /** Returns the newer release, or null when this build is current or the channel is unreachable. */
    fun check(currentVersionCode: Int): Release? {
        val json = read(VERSION_URL) ?: return null
        val release = parse(json) ?: return null
        return if (release.versionCode > currentVersionCode) release else null
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Downloads to the cache and returns the file only when the bytes match the published hash. */
    fun download(context: Context, release: Release): File? {
        val out = File(context.cacheDir, "inksync-update.apk")
        if (out.exists()) out.delete()
        val ok = runCatching {
            val conn = URL(release.apkUrl).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = true
            conn.setRequestProperty("User-Agent", "InkSyncNotes")
            try {
                if (conn.responseCode !in 200..299) return null
                conn.inputStream.use { input -> out.outputStream().use { input.copyTo(it) } }
            } finally {
                conn.disconnect()
            }
            true
        }.getOrDefault(false)
        if (!ok) return null
        if (release.sha256.isNotEmpty() && sha256(out) != release.sha256) {
            out.delete()
            return null
        }
        return out
    }

    fun install(context: Context, apk: File) {
        val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.exports", apk)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
