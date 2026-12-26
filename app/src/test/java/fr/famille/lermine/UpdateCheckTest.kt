package fr.famille.lermine

import fr.famille.lermine.data.Http
import fr.famille.lermine.data.UpdateCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class UpdateCheckTest {
    private val release = """
        {"tag_name": "v1.0.12", "name": "Lermine 1.0.12", "draft": false,
         "assets": [
           {"name": "notes.txt", "browser_download_url": "https://example.org/notes.txt", "size": 10},
           {"name": "Lermine-1.0.12.apk", "browser_download_url": "https://example.org/Lermine-1.0.12.apk", "size": 2138767}
         ]}
    """.trimIndent()

    @Test
    fun comparesVersionsNumerically() {
        assertTrue(UpdateCheck.isNewer("1.0.10", "1.0.9"))
        assertTrue(UpdateCheck.isNewer("1.1", "1.0.99"))
        assertFalse(UpdateCheck.isNewer("1.0.9", "1.0.9"))
        assertFalse(UpdateCheck.isNewer("1.0.8", "1.0.9"))
    }

    @Test
    fun picksTheApkOfANewerRelease() {
        val update = UpdateCheck.parse(release, "1.0.9")!!
        assertEquals("1.0.12", update.version)
        assertEquals("https://example.org/Lermine-1.0.12.apk", update.apkUrl)
        assertEquals(2138767L, update.sizeBytes)
    }

    @Test
    fun noUpdateWhenAlreadyCurrent() {
        assertNull(UpdateCheck.parse(release, "1.0.12"))
        assertNull(UpdateCheck.parse("""{"tag_name": "v2.0.0", "assets": []}""", "1.0.12"))
    }

    @Test
    fun readsTheReleaseTagFromThePageRedirect() {
        val update = UpdateCheck.fromTagUrl("https://github.com/mazelx/Lermine/releases/tag/v1.0.14", "1.0.12")!!
        assertEquals("1.0.14", update.version)
        assertEquals("https://github.com/mazelx/Lermine/releases/download/v1.0.14/Lermine-1.0.14.apk", update.apkUrl)
        assertNull(UpdateCheck.fromTagUrl("https://github.com/mazelx/Lermine/releases/tag/v1.0.12", "1.0.12"))
    }

    /** Reads the real public release (API, or the page if the API refuses). Runs in CI (LIVE_FEEDS=1). */
    @Test
    fun liveLatestReleaseIsReadable() {
        assumeTrue(System.getenv("LIVE_FEEDS") == "1")
        val update = UpdateCheck.fetchLatest("0.0.1")
        println("DERNIÈRE RELEASE : ${update?.version} ${update?.apkUrl}")
        assertTrue(update != null && update.apkUrl.endsWith(".apk"))
        val page = UpdateCheck.fromTagUrl(Http.redirectTarget(UpdateCheck.LATEST_PAGE_URL), "0.0.1")
        assertEquals(update?.version, page?.version)
    }
}
