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

    /** Reads the real public release feed. Runs in CI (LIVE_FEEDS=1). */
    @Test
    fun liveLatestReleaseIsReadable() {
        assumeTrue(System.getenv("LIVE_FEEDS") == "1")
        val c = Http.open(UpdateCheck.LATEST_RELEASE_URL)
        val body = try { c.inputStream.bufferedReader().use { it.readText() } } finally { c.disconnect() }
        val update = UpdateCheck.parse(body, "0.0.1")
        println("DERNIÈRE RELEASE : ${update?.version} ${update?.apkUrl}")
        assertTrue(update != null && update.apkUrl.endsWith(".apk"))
    }
}
