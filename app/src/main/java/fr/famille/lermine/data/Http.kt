package fr.famille.lermine.data

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class HttpStatusException(val code: Int) : IOException("Erreur du serveur ($code)")

object Http {
    private const val USER_AGENT = "Lermine/1.0 (Android; podcast familial)"

    fun open(url: String, rangeFrom: Long = 0): HttpURLConnection {
        var current = URL(url)
        repeat(8) {
            val c = current.openConnection() as HttpURLConnection
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", USER_AGENT)
            if (rangeFrom > 0) c.setRequestProperty("Range", "bytes=$rangeFrom-")
            val code = c.responseCode
            if (code in 300..399) {
                val location = c.getHeaderField("Location")
                c.disconnect()
                if (location.isNullOrBlank()) throw IOException("Redirection invalide")
                current = URL(current, location)
                return@repeat
            }
            if (code !in 200..299) {
                c.disconnect()
                throw HttpStatusException(code)
            }
            return c
        }
        throw IOException("Trop de redirections")
    }

    /** Returns where [url] redirects to, without following it. */
    fun redirectTarget(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 20_000
            c.readTimeout = 30_000
            c.setRequestProperty("User-Agent", USER_AGENT)
            val code = c.responseCode
            val location = c.getHeaderField("Location")
            if (code !in 300..399 || location.isNullOrBlank()) throw HttpStatusException(code)
            return URL(URL(url), location).toString()
        } finally {
            c.disconnect()
        }
    }

    fun fetchFeed(url: String): RssParser.Result {
        val c = open(url)
        try {
            return c.inputStream.use { RssParser.parse(it, url) }
        } finally {
            c.disconnect()
        }
    }

    fun fetchBytes(url: String, maxBytes: Int = 8 * 1024 * 1024): ByteArray {
        val c = open(url)
        try {
            return c.inputStream.use { input ->
                val bytes = input.readBytes()
                if (bytes.size > maxBytes) throw IOException("Image trop grande")
                bytes
            }
        } finally {
            c.disconnect()
        }
    }
}

/** Downloads to "<target>.part" first and resumes it with a Range request when possible. */
class AudioDownloader(
    private val open: (String, Long) -> HttpURLConnection = Http::open,
) {
    fun download(
        url: String,
        target: File,
        checkCancelled: () -> Unit = {},
        onProgress: (Float) -> Unit = {},
    ): Long {
        target.parentFile?.mkdirs()
        val part = File(target.path + ".part")
        var start = if (part.exists()) part.length() else 0L
        val conn = try {
            open(url, start)
        } catch (e: HttpStatusException) {
            if (e.code != 416 || start == 0L) throw e
            part.delete()
            start = 0
            open(url, 0)
        }
        try {
            val append = start > 0 && conn.responseCode == 206
            if (!append) start = 0
            val length = conn.contentLengthLong
            val total = if (length > 0) length + start else -1L
            var done = start
            var lastPercent = -1
            conn.inputStream.use { input ->
                FileOutputStream(part, append).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        checkCancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        if (total > 0) {
                            val percent = (done * 100 / total).toInt()
                            if (percent != lastPercent) {
                                lastPercent = percent
                                onProgress(percent / 100f)
                            }
                        }
                    }
                }
            }
            if (total > 0 && done < total) throw IOException("Téléchargement incomplet")
            if (target.exists()) target.delete()
            if (!part.renameTo(target)) throw IOException("Impossible d'enregistrer le fichier")
            return target.length()
        } finally {
            conn.disconnect()
        }
    }
}
