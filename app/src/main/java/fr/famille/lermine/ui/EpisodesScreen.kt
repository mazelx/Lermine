package fr.famille.lermine.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.famille.lermine.LermineApp
import fr.famille.lermine.data.Episode
import fr.famille.lermine.data.SavedEpisode
import fr.famille.lermine.data.Text as TextUtil
import fr.famille.lermine.playback.PlayerConnection

private class Indexed(val episode: Episode, val normalized: String)

/** Browse and search one feed, or every feed when [feedUrl] is null. */
@Composable
fun EpisodesScreen(app: LermineApp, connection: PlayerConnection, feedUrl: String?, onBack: () -> Unit) {
    val library = app.library
    val state by library.state.collectAsStateWithLifecycle()
    val progress by library.progress.collectAsStateWithLifecycle()
    var episodes by remember { mutableStateOf<List<Indexed>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var reload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(false) }

    val feeds = state.feeds
    val title = if (feedUrl == null) "Tous les épisodes" else feeds.firstOrNull { it.url == feedUrl }?.title ?: "Épisodes"
    val feedTitles = remember(feeds) { feeds.associate { it.url to it.title } }

    LaunchedEffect(feedUrl, reload) {
        loading = true
        error = null
        val targets = if (feedUrl == null) feeds.map { it.url } else listOf(feedUrl)
        val all = mutableListOf<Episode>()
        val failures = mutableListOf<String>()
        for (url in targets) {
            try {
                all += if (reload > 0) library.refreshFeed(url) else library.catalog(url)
            } catch (e: Exception) {
                failures += (feedTitles[url] ?: url) + " : " + (e.message ?: "erreur réseau")
            }
        }
        episodes = all.distinctBy { it.id }.sortedByDescending { it.pubDateMs }
            .map { Indexed(it, TextUtil.normalize(it.title + " " + it.description)) }
        if (failures.isNotEmpty()) error = "Impossible de lire : " + failures.joinToString(" ; ")
        loading = false
    }

    // Only the active child's stories count as validated here.
    val activeId = state.activeProfile?.id
    val savedById: Map<String, SavedEpisode> = remember(state.saved, activeId) {
        state.saved.filter { activeId in it.owners }.associateBy { it.id }
    }
    val filtered = remember(episodes, query) {
        val list = episodes ?: emptyList()
        if (query.isBlank()) list else list.filter { TextUtil.matches(it.normalized, query) }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour") }
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val child = state.activeProfile
                if (state.profiles.size > 1 && child != null) {
                    Text("Pour ${child.emoji} ${child.name}", fontSize = 14.sp, color = MaterialTheme.colorScheme.primary)
                }
            }
            IconButton(onClick = { reload++ }, enabled = !loading) {
                Icon(Icons.Filled.Refresh, contentDescription = "Actualiser")
            }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            singleLine = true,
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            placeholder = { Text("Chercher (ex. : Titanic)") },
        )
        val count = when {
            episodes == null -> if (loading) "Chargement du flux…" else ""
            query.isBlank() -> "${filtered.size} épisodes"
            else -> "${filtered.size} résultat(s)"
        }
        Text(count, Modifier.padding(start = 20.dp, top = 8.dp, bottom = 4.dp), color = Color.Gray)
        error?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = Color(0xFFB3261E), fontSize = 14.sp) }

        if (episodes != null && filtered.isEmpty() && !loading) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                Text("Aucun épisode trouvé.", textAlign = TextAlign.Center)
            }
        }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            items(filtered, key = { it.episode.id }) { item ->
                val ep = item.episode
                EpisodeRow(
                    episode = ep,
                    feedTitle = if (feedUrl == null) feedTitles[ep.feedUrl] else null,
                    saved = savedById[ep.id],
                    progress = progress[ep.id],
                    onValidate = { library.validate(ep) },
                    onRemove = {
                        connection.stopIfCurrent(ep.id)
                        library.unvalidate(ep.id)
                    },
                )
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: Episode,
    feedTitle: String?,
    saved: SavedEpisode?,
    progress: Float?,
    onValidate: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(episode.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(
                    feedTitle,
                    formatDate(episode.pubDateMs).ifBlank { null },
                    if (episode.durationSec > 0) "${(episode.durationSec + 59) / 60} min" else null,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, fontSize = 13.sp, color = Color.Gray)
            }
            Spacer(Modifier.width(8.dp))
            if (saved == null) {
                FilledTonalButton(onClick = onValidate) { Text("Valider") }
            } else {
                TextButton(onClick = onRemove) { Text("Retirer") }
            }
        }
        if (saved != null) Text(statusLabel(saved, progress), fontSize = 13.sp, color = statusColor(saved.status))
        if (episode.description.isNotBlank()) {
            Text(episode.description, fontSize = 13.sp, color = Color(0xFF666666), maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        HorizontalDivider(Modifier.padding(top = 10.dp), color = Color(0xFFEFE6D8))
    }
}

