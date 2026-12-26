package io.github.mohamed0hussein.ytm

import android.content.ContentProvider
import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.File
import java.io.FileNotFoundException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Covers for the car's lists. Android Auto takes pictures from an app's content:// URIs,
 * not from the web, so each cover is fetched here when Auto opens it, and kept a while.
 *
 * Auto is another app, so this is exported; it fetches only from YouTube's picture hosts.
 */
class CarArt : ContentProvider() {
    override fun onCreate() = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val url = uri.getQueryParameter("u")?.takeIf { mode == "r" && allowed(it) } ?: throw FileNotFoundException("not a cover")
        val dir = File(context!!.cacheDir, "car_art").apply { mkdirs() }
        val name = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val f = File(dir, name)
        if (!f.exists()) {
            val tmp = File.createTempFile("get", null, dir)
            try {
                fetch(url, tmp)
                tmp.renameTo(f)
            } catch (e: Exception) {
                throw FileNotFoundException("no cover: ${e.message}")
            } finally { tmp.delete() }
            dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(KEEP)?.forEach { it.delete() }
        }
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    private fun fetch(url: String, to: File) {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000
            c.readTimeout = 8000
            c.instanceFollowRedirects = false
            if (c.responseCode != 200) throw FileNotFoundException("HTTP ${c.responseCode}")
            c.inputStream.use { i -> to.outputStream().use { i.copyTo(it) } }
        } finally { c.disconnect() }
    }

    override fun getType(uri: Uri) = "image/jpeg"
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        private const val KEEP = 400
        private val HOSTS = listOf("googleusercontent.com", "ytimg.com", "ggpht.com")

        fun allowed(url: String): Boolean {
            val u = runCatching { java.net.URI(url) }.getOrNull() ?: return false
            return u.scheme == "https" && u.userInfo == null && u.port == -1 && HOSTS.any { u.host == it || u.host?.endsWith(".$it") == true }
        }

        /** The cover at `thumb`, as a URI Android Auto can open. */
        fun uri(thumb: String?): Uri? = hiRes(thumb, 320)?.takeIf(::allowed)?.let {
            Uri.Builder().scheme("content").authority("${BuildConfig.APPLICATION_ID}.carart").appendPath("cover").appendQueryParameter("u", it).build()
        }
    }
}
