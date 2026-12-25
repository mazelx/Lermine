package fr.famille.lermine

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpHandler
import com.sun.net.httpserver.HttpServer
import fr.famille.lermine.data.AudioDownloader
import fr.famille.lermine.data.DownloadScheduler
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.Episode
import fr.famille.lermine.data.EpisodeDownload
import fr.famille.lermine.data.Library
import fr.famille.lermine.data.PositionStore
import fr.famille.lermine.data.RssParser
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files

/** "Valider = télécharger, retirer = supprimer", against a local HTTP server. */
class ValidationTest {
    private lateinit var server: HttpServer
    private lateinit var dir: File
    private val audio = ByteArray(300_000) { (it % 251).toByte() }
    private val rangeRequests = mutableListOf<String>()
    private var base = ""

    private val scheduler = object : DownloadScheduler {
        val scheduled = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        override fun schedule(episodeId: String) { scheduled += episodeId }
        override fun cancel(episodeId: String) { cancelled += episodeId }
    }

    private val positions = object : PositionStore {
        val map = mutableMapOf<String, Long>()
        override fun get(id: String) = map[id] ?: 0L
        override fun set(id: String, ms: Long) { map[id] = ms }
        override fun clear(id: String) { map.remove(id) }
    }

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("lermine").toFile()
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/redirect", HttpHandler { ex: HttpExchange ->
            ex.responseHeaders.add("Location", "/audio.m4a")
            ex.sendResponseHeaders(302, -1)
            ex.close()
        })
        server.createContext("/audio.m4a", HttpHandler { ex: HttpExchange ->
            val range: String? = ex.requestHeaders.getFirst("Range")
            val body: ByteArray
            if (range != null) {
                rangeRequests.add(range)
                val from = range.removePrefix("bytes=").removeSuffix("-").toInt()
                body = audio.copyOfRange(from, audio.size)
                ex.responseHeaders.add("Content-Range", "bytes $from-${audio.size - 1}/${audio.size}")
                ex.sendResponseHeaders(206, body.size.toLong())
            } else {
                body = audio
                ex.sendResponseHeaders(200, body.size.toLong())
            }
            val out = ex.responseBody
            out.write(body)
            out.close()
        })
        server.start()
        base = "http://127.0.0.1:${server.address.port}"
    }

    @After
    fun tearDown() {
        server.stop(0)
        dir.deleteRecursively()
    }

    private fun episode(id: String = "ep-1", path: String = "/redirect") = Episode(
        id = id, feedUrl = "$base/feed.xml", title = "Les Odyssées : Les orphelins du Titanic",
        audioUrl = base + path, imageUrl = "$base/image.jpg",
    )

    private fun library(fetch: (String) -> RssParser.Result = { RssParser.Result("Flux test", listOf(episode())) }) =
        Library(dir, scheduler, positions, fetch)

    private fun download(lib: Library, id: String) = EpisodeDownload.run(
        lib, id, AudioDownloader(),
        saveImage = { _, target -> target.writeText("img"); true },
    )

    @Test
    fun validateDownloadsTheEpisodeAndRemoveDeletesIt() {
        val lib = library()
        val ep = episode()
        lib.validate(ep)
        assertEquals(listOf("ep-1"), scheduler.scheduled)
        assertEquals(DownloadStatus.QUEUED, lib.find("ep-1")!!.status)
        assertEquals("Les orphelins du Titanic", lib.find("ep-1")!!.shortTitle)
        assertTrue("Pas encore téléchargé : invisible pour l'enfant", lib.readyEpisodes().isEmpty())

        assertEquals(EpisodeDownload.Outcome.DONE, download(lib, "ep-1"))
        val saved = lib.find("ep-1")!!
        assertEquals(DownloadStatus.READY, saved.status)
        assertTrue(saved.hasImage)
        assertArrayEquals(audio, lib.audioFileFor("ep-1").readBytes())
        assertEquals(listOf("ep-1"), lib.readyEpisodes().map { it.id })
        assertTrue(lib.usedBytes() >= audio.size)

        positions.set("ep-1", 42_000)
        lib.unvalidate("ep-1")
        assertNull(lib.find("ep-1"))
        assertFalse(lib.audioFileFor("ep-1").exists())
        assertFalse(lib.imageFileFor("ep-1").exists())
        assertEquals(listOf("ep-1"), scheduler.cancelled)
        assertEquals(0L, positions.get("ep-1"))
        assertEquals(0L, lib.usedBytes())
    }

    @Test
    fun interruptedDownloadResumesWithRange() {
        val lib = library()
        lib.validate(episode(path = "/audio.m4a"))
        File(lib.audioFileFor("ep-1").path + ".part").apply {
            parentFile!!.mkdirs()
            writeBytes(audio.copyOfRange(0, 100_000))
        }
        download(lib, "ep-1")
        assertEquals(listOf("bytes=100000-"), rangeRequests)
        assertArrayEquals(audio, lib.audioFileFor("ep-1").readBytes())
    }

    @Test
    fun episodeRemovedDuringDownloadLeavesNoFile() {
        val lib = library()
        lib.validate(episode())
        val outcome = EpisodeDownload.run(lib, "ep-1", AudioDownloader(), saveImage = { _, _ ->
            lib.unvalidate("ep-1")
            false
        })
        assertEquals(EpisodeDownload.Outcome.GONE, outcome)
        assertFalse(lib.audioFileFor("ep-1").exists())
    }

    @Test
    fun stateSurvivesRestartAndInterruptedDownloadIsQueuedAgain() {
        val lib = library()
        lib.validate(episode("a"))
        lib.validate(episode("b"))
        download(lib, "a")
        lib.markDownloading("b")
        lib.rename("a", "Titanic")

        val reopened = library()
        assertEquals(DownloadStatus.READY, reopened.find("a")!!.status)
        assertEquals("Titanic", reopened.find("a")!!.shortTitle)
        assertEquals(DownloadStatus.QUEUED, reopened.find("b")!!.status)
        assertEquals(Library.DEFAULT_FEEDS, reopened.state.value.feeds)
    }

    @Test
    fun addAndRemoveFeed() = runBlocking {
        val lib = library()
        val feed = lib.addFeed("  $base/feed.xml ")
        assertEquals("Flux test", feed.title)
        assertEquals(3, lib.state.value.feeds.size)
        assertEquals(listOf("ep-1"), lib.catalog(feed.url).map { it.id })

        lib.validate(episode())
        download(lib, "ep-1")
        lib.removeFeed(feed.url)
        assertEquals(Library.DEFAULT_FEEDS, lib.state.value.feeds)
        assertNull(lib.find("ep-1"))
        assertFalse(lib.audioFileFor("ep-1").exists())
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonHttpAddress() {
        runBlocking { library().addFeed("ftp://exemple") }
    }
}
