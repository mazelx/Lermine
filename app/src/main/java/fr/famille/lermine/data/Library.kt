package fr.famille.lermine.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

/**
 * Feeds, catalog cache and validated episodes. Thread-safe; network calls are suspend functions.
 * A validated episode is downloaded by [DownloadScheduler]; un-validating deletes its files.
 */
class Library(
    private val dir: File,
    private val scheduler: DownloadScheduler,
    private val positions: PositionStore,
    private val fetchFeed: (String) -> RssParser.Result = Http::fetchFeed,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val stateFile = File(dir, "library.json")
    private val catalogDir = File(dir, "catalog")
    val episodesDir = File(dir, "episodes")
    private val lock = Any()

    private val _state = MutableStateFlow(load())
    val state: StateFlow<LibraryState> = _state

    private val _progress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val progress: StateFlow<Map<String, Float>> = _progress

    private fun load(): LibraryState {
        val loaded = runCatching {
            json.decodeFromString(LibraryState.serializer(), stateFile.readText())
        }.getOrNull() ?: return LibraryState(feeds = DEFAULT_FEEDS)
        // A download interrupted by the app being killed is queued again.
        return loaded.copy(saved = loaded.saved.map {
            if (it.status == DownloadStatus.DOWNLOADING) it.copy(status = DownloadStatus.QUEUED) else it
        })
    }

    private fun update(transform: (LibraryState) -> LibraryState) {
        synchronized(lock) {
            val old = _state.value
            val new = transform(old)
            if (new == old) return
            _state.value = new
            dir.mkdirs()
            val tmp = File(dir, "library.json.tmp")
            tmp.writeText(json.encodeToString(LibraryState.serializer(), new))
            if (!tmp.renameTo(stateFile)) {
                stateFile.delete()
                tmp.renameTo(stateFile)
            }
        }
    }

    private fun updateEpisode(id: String, transform: (SavedEpisode) -> SavedEpisode) =
        update { s -> s.copy(saved = s.saved.map { if (it.id == id) transform(it) else it }) }

    // ---- Feeds ----

    suspend fun addFeed(url: String): Feed = withContext(Dispatchers.IO) {
        val clean = url.trim()
        require(clean.startsWith("https://") || clean.startsWith("http://")) {
            "L'adresse doit commencer par https://"
        }
        val result = fetchFeed(clean)
        saveCatalog(clean, result.episodes)
        val feed = Feed(clean, result.title)
        update { s -> s.copy(feeds = s.feeds.filterNot { it.url == clean } + feed) }
        feed
    }

    suspend fun refreshFeed(url: String): List<Episode> = withContext(Dispatchers.IO) {
        val result = fetchFeed(url)
        saveCatalog(url, result.episodes)
        update { s -> s.copy(feeds = s.feeds.map { if (it.url == url) it.copy(title = result.title) else it }) }
        result.episodes
    }

    suspend fun catalog(url: String): List<Episode> = withContext(Dispatchers.IO) {
        val file = catalogFile(url)
        val cached = if (file.exists()) {
            runCatching { json.decodeFromString(ListSerializer(Episode.serializer()), file.readText()) }.getOrNull()
        } else null
        cached ?: refreshFeed(url)
    }

    suspend fun removeFeed(url: String) = withContext(Dispatchers.IO) {
        _state.value.saved.filter { it.episode.feedUrl == url }.forEach { unvalidate(it.id) }
        update { s -> s.copy(feeds = s.feeds.filterNot { it.url == url }) }
        catalogFile(url).delete()
    }

    private fun saveCatalog(url: String, episodes: List<Episode>) {
        catalogDir.mkdirs()
        val tmp = File(catalogDir, key(url) + ".tmp")
        tmp.writeText(json.encodeToString(ListSerializer(Episode.serializer()), episodes))
        tmp.renameTo(catalogFile(url))
    }

    private fun catalogFile(url: String) = File(catalogDir, key(url) + ".json")

    // ---- Validated episodes ----

    fun find(id: String): SavedEpisode? = _state.value.saved.firstOrNull { it.id == id }

    fun validate(episode: Episode) {
        update { s ->
            if (s.saved.any { it.id == episode.id }) s
            else s.copy(saved = s.saved + SavedEpisode(episode, Text.shortTitle(episode.title)))
        }
        scheduler.schedule(episode.id)
    }

    fun retry(id: String) {
        updateEpisode(id) { it.copy(status = DownloadStatus.QUEUED) }
        scheduler.schedule(id)
    }

    fun unvalidate(id: String) {
        scheduler.cancel(id)
        update { s -> s.copy(saved = s.saved.filterNot { it.id == id }) }
        deleteFiles(id)
        positions.clear(id)
        _progress.value = _progress.value - id
    }

    fun rename(id: String, shortTitle: String) {
        val t = shortTitle.trim()
        if (t.isNotEmpty()) updateEpisode(id) { it.copy(shortTitle = t) }
    }

    fun readyEpisodes(): List<SavedEpisode> =
        _state.value.saved.filter { it.status == DownloadStatus.READY && audioFileFor(it.id).exists() }

    fun audioFileFor(id: String) = File(episodesDir, key(id) + ".audio")
    fun imageFileFor(id: String) = File(episodesDir, key(id) + ".jpg")

    fun deleteFiles(id: String) {
        audioFileFor(id).delete()
        File(audioFileFor(id).path + ".part").delete()
        imageFileFor(id).delete()
    }

    fun usedBytes(): Long = episodesDir.listFiles()?.sumOf { it.length() } ?: 0L

    // ---- Called by the download worker ----

    fun markDownloading(id: String) = updateEpisode(id) { it.copy(status = DownloadStatus.DOWNLOADING) }
    fun markQueued(id: String) = updateEpisode(id) { it.copy(status = DownloadStatus.QUEUED) }
    fun markFailed(id: String) {
        updateEpisode(id) { it.copy(status = DownloadStatus.FAILED) }
        _progress.value = _progress.value - id
    }
    fun markReady(id: String, sizeBytes: Long, hasImage: Boolean) {
        updateEpisode(id) { it.copy(status = DownloadStatus.READY, sizeBytes = sizeBytes, hasImage = hasImage) }
        _progress.value = _progress.value - id
    }
    fun setProgress(id: String, fraction: Float) {
        _progress.value = _progress.value + (id to fraction)
    }

    companion object {
        val DEFAULT_FEEDS = listOf(
            Feed("https://radiofrance-podcast.net/podcast09/podcast_c361798b-d6e3-4282-ba0a-ebb051b9e424.xml", "Les Odyssées"),
            Feed("https://radiofrance-podcast.net/podcast09/podcast_a80ecbd5-df3d-4c9d-bee7-4e3d9efc1974.xml", "Bestioles"),
        )

        fun key(s: String): String =
            MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
    }
}

/** The work done for one validated episode; shared by the WorkManager worker and the tests. */
object EpisodeDownload {
    enum class Outcome { DONE, GONE }

    fun run(
        library: Library,
        id: String,
        downloader: AudioDownloader,
        saveImage: (url: String, target: File) -> Boolean,
        checkCancelled: () -> Unit = {},
    ): Outcome {
        val saved = library.find(id) ?: return Outcome.GONE
        library.markDownloading(id)
        val size = downloader.download(saved.episode.audioUrl, library.audioFileFor(id), checkCancelled) {
            library.setProgress(id, it)
        }
        val image = saved.episode.imageUrl
        val hasImage = image != null && runCatching { saveImage(image, library.imageFileFor(id)) }.getOrDefault(false)
        if (library.find(id) == null) {
            library.deleteFiles(id)
            return Outcome.GONE
        }
        library.markReady(id, size, hasImage)
        return Outcome.DONE
    }
}
