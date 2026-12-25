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
) {
    val id: String get() = episode.id
}

@Serializable
data class LibraryState(
    val feeds: List<Feed> = emptyList(),
    val saved: List<SavedEpisode> = emptyList(),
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
}

interface DownloadScheduler {
    fun schedule(episodeId: String)
    fun cancel(episodeId: String)
}
