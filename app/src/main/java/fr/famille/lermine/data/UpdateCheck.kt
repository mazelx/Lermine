package fr.famille.lermine.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class GhAsset(
    val name: String,
    @SerialName("browser_download_url") val url: String,
    val size: Long = 0,
)

@Serializable
data class GhRelease(
    @SerialName("tag_name") val tag: String,
    val assets: List<GhAsset> = emptyList(),
)

data class AvailableUpdate(val version: String, val apkUrl: String, val sizeBytes: Long)

object UpdateCheck {
    const val LATEST_RELEASE_URL = "https://api.github.com/repos/mazelx/Lermine/releases/latest"

    /** Web page that redirects to the latest release's tag; not subject to the API's hourly limit. */
    const val LATEST_PAGE_URL = "https://github.com/mazelx/Lermine/releases/latest"
    private const val DOWNLOAD_BASE = "https://github.com/mazelx/Lermine/releases/download"

    /**
     * Asks the GitHub API first (it gives the APK size). Anonymous API calls are limited per
     * network address, so on refusal falls back to the release page's redirect.
     */
    fun fetchLatest(currentVersion: String): AvailableUpdate? {
        val body = try {
            val c = Http.open(LATEST_RELEASE_URL)
            try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
        } catch (e: HttpStatusException) {
            if (e.code != 403 && e.code != 429) throw e
            return fromTagUrl(Http.redirectTarget(LATEST_PAGE_URL), currentVersion)
        }
        return parse(body, currentVersion)
    }

    /** Builds the update from a ".../releases/tag/v1.0.14" address. Size is unknown (0). */
    fun fromTagUrl(location: String, currentVersion: String): AvailableUpdate? {
        val tag = location.substringAfter("/releases/tag/", "").substringBefore('?').substringBefore('/')
        if (tag.isBlank()) throw java.io.IOException("Release introuvable")
        val version = tag.removePrefix("v")
        if (!isNewer(version, currentVersion)) return null
        return AvailableUpdate(version, "$DOWNLOAD_BASE/$tag/Lermine-$version.apk", 0)
    }

    private val json = Json { ignoreUnknownKeys = true }

    /** Returns the release's APK when its version is higher than [currentVersion], else null. */
    fun parse(body: String, currentVersion: String): AvailableUpdate? {
        val release = json.decodeFromString(GhRelease.serializer(), body)
        val version = release.tag.removePrefix("v")
        if (!isNewer(version, currentVersion)) return null
        val apk = release.assets.firstOrNull { it.name.endsWith(".apk") } ?: return null
        return AvailableUpdate(version, apk.url, apk.size)
    }

    fun isNewer(candidate: String, current: String): Boolean {
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun parts(v: String): List<Int> = v.trim().split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
}
