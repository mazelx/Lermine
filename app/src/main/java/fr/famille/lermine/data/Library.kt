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

    /** Called after any change the family copy should receive (feeds, children, their stories). */
    @Volatile var onSyncChange: (() -> Unit)? = null

    private fun load(): LibraryState {
        val loaded = runCatching {
            json.decodeFromString(LibraryState.serializer(), stateFile.readText())
        }.getOrNull() ?: LibraryState(feeds = DEFAULT_FEEDS)
        // A download interrupted by the app being killed is queued again.
        return withProfiles(loaded.copy(saved = loaded.saved.map {
            if (it.status == DownloadStatus.DOWNLOADING) it.copy(status = DownloadStatus.QUEUED) else it
        }))
    }

    /** Before profiles existed every story belonged to the one child: give them a first profile. */
    private fun withProfiles(s: LibraryState): LibraryState {
        if (s.profiles.isNotEmpty()) {
            return if (s.profiles.any { it.id == s.active }) s else s.copy(active = s.profiles.first().id)
        }
        val first = Profile(newId(), "Mon enfant", "🦊")
        return s.copy(profiles = listOf(first), active = first.id, saved = s.saved.map { it.copy(owners = listOf(first.id)) })
    }

    private fun now() = System.currentTimeMillis()
    val active: String get() = _state.value.active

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
            if (new.feedsAt != old.feedsAt || new.profilesAt != old.profilesAt || new.listsAt != old.listsAt) {
                onSyncChange?.invoke()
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
        update { s -> s.copy(feeds = s.feeds.filterNot { it.url == clean } + feed, feedsAt = now()) }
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
        val gone = _state.value.saved.filter { it.episode.feedUrl == url }
        val t = now()
        update { s ->
            s.copy(
                feeds = s.feeds.filterNot { it.url == url },
                feedsAt = t,
                saved = s.saved.map { if (it.episode.feedUrl == url) it.copy(owners = emptyList()) else it },
                listsAt = s.listsAt + gone.flatMap { it.owners }.distinct().associateWith { t },
            )
        }
        gone.forEach { positions.clear(it.id) }
        purgeOrphans()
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

    /** Validates [episode] for the active child; downloads it if the phone doesn't have it yet. */
    fun validate(episode: Episode) {
        val p = active
        val time = now()
        update { s ->
            val existing = s.saved.firstOrNull { it.id == episode.id }
            val saved = when {
                existing == null -> s.saved + SavedEpisode(episode, Text.shortTitle(episode.title), owners = listOf(p), addedAt = mapOf(p to time))
                p in existing.owners -> return@update s
                else -> s.saved.map { if (it.id == episode.id) it.copy(owners = it.owners + p, addedAt = it.addedAt + (p to time)) else it }
            }
            s.copy(saved = saved, listsAt = s.listsAt + (p to time))
        }
        if (find(episode.id)?.status != DownloadStatus.READY) scheduler.schedule(episode.id)
    }

    /** True when the active child has this story. */
    fun isValidated(id: String): Boolean = find(id)?.owners?.contains(active) == true

    fun retry(id: String) {
        updateEpisode(id) { it.copy(status = DownloadStatus.QUEUED) }
        scheduler.schedule(id)
    }

    /** Removes the story from the active child; files go once no child has it any more. */
    fun unvalidate(id: String) {
        val p = active
        update { s ->
            s.copy(
                saved = s.saved.map { if (it.id == id) it.copy(owners = it.owners - p, addedAt = it.addedAt - p) else it },
                listsAt = s.listsAt + (p to now()),
            )
        }
        positions.clear(id)
        purgeOrphans()
    }

    private fun purgeOrphans() {
        val orphans = _state.value.saved.filter { it.owners.isEmpty() }.map { it.id }
        if (orphans.isEmpty()) return
        orphans.forEach { scheduler.cancel(it) }
        update { s -> s.copy(saved = s.saved.filter { it.owners.isNotEmpty() }) }
        orphans.forEach { deleteFiles(it) }
        _progress.value = _progress.value - orphans.toSet()
    }

    fun rename(id: String, shortTitle: String) {
        val t = shortTitle.trim()
        if (t.isEmpty()) return
        val time = now()
        update { s ->
            val owners = s.saved.firstOrNull { it.id == id }?.owners.orEmpty()
            s.copy(
                saved = s.saved.map { if (it.id == id) it.copy(shortTitle = t) else it },
                listsAt = s.listsAt + owners.associateWith { time },
            )
        }
    }

    // ---- Children (profiles) ----

    fun setActive(profileId: String) = update { s ->
        if (s.profiles.any { it.id == profileId }) s.copy(active = profileId) else s
    }

    fun addProfile(name: String, emoji: String): Profile {
        val p = Profile(newId(), name.trim().ifEmpty { "Enfant" }, emoji)
        update { s -> s.copy(profiles = s.profiles + p, profilesAt = now()) }
        return p
    }

    fun editProfile(id: String, name: String, emoji: String) = update { s ->
        s.copy(
            profiles = s.profiles.map { if (it.id == id) it.copy(name = name.trim().ifEmpty { it.name }, emoji = emoji) else it },
            profilesAt = now(),
        )
    }

    /** Removes a child and the stories only they had. The last child can't be removed. */
    fun removeProfile(id: String) {
        update { s ->
            if (s.profiles.size <= 1 || s.profiles.none { it.id == id }) return@update s
            val rest = s.profiles.filterNot { it.id == id }
            s.copy(
                profiles = rest,
                active = if (s.active == id) rest.first().id else s.active,
                profilesAt = now(),
                saved = s.saved.map { it.copy(owners = it.owners - id) },
                listsAt = s.listsAt - id,
            )
        }
        purgeOrphans()
    }

    // ---- Family copy (see FamilySync) ----

    /** Joining a family: its copy replaces this phone's lists (stories already here aren't downloaded again). */
    // -1, older than 0: lists never edited on the first phone carry 0 and must win too.
    fun forgetSyncTimes() = synchronized(lock) {
        val s = _state.value
        _state.value = s.copy(feedsAt = -1, profilesAt = -1, listsAt = s.profiles.associate { it.id to -1L })
    }

    fun applyRemoteFeeds(remote: SyncedFeeds) = update { it.copy(feeds = remote.feeds, feedsAt = remote.at) }

    fun applyRemoteProfiles(remote: SyncedProfiles) {
        if (remote.profiles.isEmpty()) return
        val ids = remote.profiles.map { it.id }.toSet()
        update { s ->
            s.copy(
                profiles = remote.profiles,
                profilesAt = remote.at,
                active = if (s.active in ids) s.active else remote.profiles.first().id,
                saved = s.saved.map { it.copy(owners = it.owners.filter { o -> o in ids }) },
                // A child new to this phone: take the family's stories whatever their date.
                listsAt = s.listsAt.filterKeys { it in ids } +
                    (ids - s.profiles.map { it.id }.toSet()).associateWith { -1L },
            )
        }
        purgeOrphans()
    }

    fun applyRemoteStories(profileId: String, remote: SyncedChild) {
        val wanted = remote.stories.associateBy { it.episode.id }
        var added: List<SavedEpisode> = emptyList()
        update { s ->
            val kept = s.saved.map { e ->
                val w = wanted[e.id]
                if (w != null) e.copy(
                    owners = (e.owners + profileId).distinct(),
                    shortTitle = w.shortTitle,
                    addedAt = if (w.addedAt > 0) e.addedAt + (profileId to w.addedAt) else e.addedAt,
                )
                else e.copy(owners = e.owners - profileId, addedAt = e.addedAt - profileId)
            }
            val known = kept.map { it.id }.toSet()
            added = remote.stories.filter { it.episode.id !in known }
                .map {
                    SavedEpisode(
                        it.episode, it.shortTitle, owners = listOf(profileId),
                        addedAt = if (it.addedAt > 0) mapOf(profileId to it.addedAt) else emptyMap(),
                    )
                }
            s.copy(saved = kept + added, listsAt = s.listsAt + (profileId to remote.storiesAt))
        }
        added.forEach { scheduler.schedule(it.id) }
        purgeOrphans()
    }

    fun syncedStories(profileId: String): List<SyncedStory> =
        _state.value.savedFor(profileId).map { SyncedStory(it.episode, it.shortTitle, it.addedAt[profileId] ?: 0L) }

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

        fun newId(): String {
            val chars = "abcdefghijkmnpqrstuvwxyz23456789"
            val random = java.security.SecureRandom()
            return (1..10).map { chars[random.nextInt(chars.length)] }.joinToString("")
        }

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
