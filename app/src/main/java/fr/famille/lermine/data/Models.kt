package fr.famille.lermine.data

import kotlinx.serialization.Serializable
import java.text.Normalizer

@Serializable
data class Feed(val url: String, val title: String = url)

@Serializable
data class Episode(
    val id: String,
    val feedUrl: String,
    val title: String,
    val description: String = "",
    val audioUrl: String,
    val imageUrl: String? = null,
    val pubDateMs: Long = 0,
    val durationSec: Long = 0,
)

@Serializable
enum class DownloadStatus { QUEUED, DOWNLOADING, READY, FAILED }

@Serializable
data class SavedEpisode(
    val episode: Episode,
    val shortTitle: String,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val sizeBytes: Long = 0,
    val hasImage: Boolean = false,
    /** Ids of the children (profiles) this story was validated for. */
    val owners: List<String> = emptyList(),
    /** When it was added, per child; missing for stories added before this was recorded. */
    val addedAt: Map<String, Long> = emptyMap(),
) {
    val id: String get() = episode.id
}

/** One child. Stories and listening positions are kept per profile. */
@Serializable
data class Profile(val id: String, val name: String, val emoji: String)

@Serializable
data class LibraryState(
    val feeds: List<Feed> = emptyList(),
    /** Every story on this phone; [SavedEpisode.owners] says for which children. */
    val saved: List<SavedEpisode> = emptyList(),
    val profiles: List<Profile> = emptyList(),
    /** The child using the app on this phone (never synced). */
    val active: String = "",
    // Last change time of each synced part, compared with the family copy (last change wins).
    val feedsAt: Long = 0,
    val profilesAt: Long = 0,
    val listsAt: Map<String, Long> = emptyMap(),
) {
    val activeProfile: Profile? get() = profiles.firstOrNull { it.id == active } ?: profiles.firstOrNull()
    fun savedFor(profileId: String): List<SavedEpisode> = saved.filter { profileId in it.owners }

    /** Child mode's order: last added on top. Undated (older) stories follow, last in the list first. */
    fun newestFirst(profileId: String): List<SavedEpisode> =
        savedFor(profileId).reversed().sortedByDescending { it.addedAt[profileId] ?: 0L }
}

/** Listening position of one story for one child, with the time it was saved. */
@Serializable
data class Position(val ms: Long, val at: Long, val done: Boolean = false)

/** When a story counts as listened. */
object Listened {
    /**
     * The last 10 % (credits, goodbye) needn't be heard, up to 3 minutes for long stories:
     * 1 min 30 left on 15 minutes, 30 s on 5 minutes, 3 min on an hour.
     */
    fun nearEnd(positionMs: Long, durationMs: Long): Boolean =
        durationMs > 0 && positionMs > 0 && durationMs - positionMs <= minOf(durationMs / 10, 3 * 60_000L)

    /** Hidden from the main list, unless it is being listened to again. */
    fun isOver(done: Boolean, positionMs: Long): Boolean = done && positionMs < 30_000
}

// ---- Family copy, stored as JSON strings in one Firestore document per family ----

@Serializable
data class SyncedFeeds(val feeds: List<Feed>, val at: Long)

@Serializable
data class SyncedProfiles(val profiles: List<Profile>, val at: Long)

@Serializable
data class SyncedStory(val episode: Episode, val shortTitle: String, val addedAt: Long = 0)

@Serializable
data class SyncedChild(
    val stories: List<SyncedStory> = emptyList(),
    val storiesAt: Long = 0,
    val positions: Map<String, Position> = emptyMap(),
)

object Text {
    /** "Série : Vrai titre" -> "Vrai titre", for the child's grid. */
    fun shortTitle(title: String): String {
        val t = title.trim()
        val idx = t.indexOf(" : ")
        val s = if (idx > 0 && idx + 3 < t.length) t.substring(idx + 3).trim() else t
        return s.replaceFirstChar { it.uppercase() }
    }

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

    fun matches(normalizedText: String, query: String): Boolean {
        val words = normalize(query).split(' ').filter { it.isNotBlank() }
        return words.all { normalizedText.contains(it) }
    }
}

interface PositionStore {
    fun get(id: String): Long
    fun set(id: String, ms: Long)
    fun clear(id: String)
    /** Listened to the end at least once (kept when the story is played again). */
    fun isDone(id: String): Boolean = false
    fun markDone(id: String) = set(id, 0)

    // Same, for the child who started the story (the active child may have changed since).
    fun getFor(profileId: String, id: String): Long = get(id)
    fun isDoneFor(profileId: String, id: String): Boolean = isDone(id)
    fun setFor(profileId: String, id: String, ms: Long) = set(id, ms)
    fun markDoneFor(profileId: String, id: String) = markDone(id)
}

/** Positions of every child, for the family sync. */
interface ProfilePositions {
    fun all(profileId: String): Map<String, Position>
    fun put(profileId: String, id: String, position: Position)
    fun clear(profileId: String, id: String)
}

interface DownloadScheduler {
    fun schedule(episodeId: String)
    fun cancel(episodeId: String)
}
