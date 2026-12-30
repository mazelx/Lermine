package fr.famille.lermine.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import fr.famille.lermine.data.Listened
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import fr.famille.lermine.R
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.famille.lermine.LermineApp
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.Profile
import fr.famille.lermine.download.DownloadNetwork
import fr.famille.lermine.data.SavedEpisode
import fr.famille.lermine.data.Text as TextUtil
import fr.famille.lermine.playback.PlayerConnection
import fr.famille.lermine.playback.PlayerUi
import fr.famille.lermine.playback.TimerMode

private class ChildEpisode(val saved: SavedEpisode, val feedTitle: String, val normalized: String)

@Composable
fun ChildScreen(
    app: LermineApp,
    connection: PlayerConnection,
    chosen: Boolean,
    onChosen: (Boolean) -> Unit,
    onParent: () -> Unit,
    onNightChange: (Boolean) -> Unit,
) {
    val library = app.library
    val state by library.state.collectAsStateWithLifecycle()
    if (state.profiles.size > 1 && !chosen) {
        WhoIsListening(state.profiles, onParent) { profile ->
            if (profile.id != state.active) connection.stop()
            library.setActive(profile.id)
            onChosen(true)
        }
        return
    }
    val activeId = state.activeProfile?.id
    val waiting = state.saved.count { activeId in it.owners && it.status != DownloadStatus.READY }
    val episodes = remember(state) {
        val titles = state.feeds.associate { it.url to it.title }
        state.newestFirst(activeId.orEmpty())
            .filter { it.status == DownloadStatus.READY && library.audioFileFor(it.id).exists() }
            .map {
                val feed = titles[it.episode.feedUrl] ?: ""
                ChildEpisode(it, feed, TextUtil.normalize("${it.shortTitle} ${it.episode.title} ${it.episode.description} $feed"))
            }
    }
    val player = connection.ui.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.mediaId } }
    val playing by remember { derivedStateOf { player.value.playing } }
    val current = episodes.firstOrNull { it.saved.id == currentId }

    // Listening mode hides the list; it opens on play and closes only from a paused state.
    var listening by remember { mutableStateOf(false) }
    LaunchedEffect(playing) { if (playing) listening = true }
    BackHandler(enabled = listening && current != null) {
        if (!player.value.playing) listening = false
    }

    val night = listening && current != null
    LaunchedEffect(night) { onNightChange(night) }
    DisposableEffect(Unit) { onDispose { onNightChange(false) } }

    if (night && current != null) {
        ListeningScreen(current, player, connection, app, onParent, onClose = { listening = false })
    } else {
        val switch: (() -> Unit)? = if (state.profiles.size > 1) ({ onChosen(false) }) else null
        EpisodeList(episodes, waiting, currentId, app, onParent, switch) { ep ->
            connection.play(ep.saved.id)
            listening = true
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Header(app: LermineApp, onParent: () -> Unit, night: Boolean = false, onSwitchChild: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!night) {
            LermineTitle()
            Spacer(Modifier.width(12.dp))
        }
        if (onSwitchChild != null) {
            val profile = app.library.state.collectAsStateWithLifecycle().value.activeProfile
            if (profile != null) {
                Surface(
                    onClick = onSwitchChild,
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        "${profile.emoji} ${profile.name}", Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        fontSize = 17.sp, maxLines = 1,
                    )
                }
                Spacer(Modifier.width(8.dp))
            }
        }
        TimerBadge(app, night)
        Spacer(Modifier.weight(1f))
        ParentButton(onParent, night)
    }
}

/** The ermine logo (same as the app icon) and the app name. */
@Composable
private fun LermineTitle() {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Image(
            painter = painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E9E57)),
        )
        Spacer(Modifier.width(8.dp))
        Text("Lermine", fontSize = 28.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    }
}

/** Discreet but readable entry to parent mode (the PIN screen follows). */
@Composable
private fun ParentButton(onParent: () -> Unit, night: Boolean) {
    OutlinedButton(
        onClick = onParent,
        modifier = Modifier.padding(end = 8.dp).semantics { contentDescription = "Mode parent" },
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
        border = BorderStroke(1.dp, if (night) NightMuted.copy(alpha = 0.5f) else Color.Gray.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = if (night) NightMuted else Color.Gray),
    ) { Text("Parent", fontSize = 15.sp) }
}

@Composable
private fun TimerBadge(app: LermineApp, night: Boolean) {
    val timer by app.sleepTimer.state.collectAsStateWithLifecycle()
    val label = when (timer.mode) {
        TimerMode.Off -> return
        is TimerMode.Minutes -> "🌙 ${(timer.remainingMs + 59_999) / 60_000} min"
        TimerMode.EndOfEpisode -> "🌙 fin de l'histoire"
    }
    Surface(
        shape = RoundedCornerShape(50),
        color = if (night) Color.White.copy(alpha = 0.08f) else MaterialTheme.colorScheme.secondaryContainer,
    ) {
        Text(
            label, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 16.sp,
            color = if (night) NightMuted else Color.Unspecified,
        )
    }
}

// ---- Who is listening (several children) ----

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WhoIsListening(profiles: List<Profile>, onParent: () -> Unit, onPick: (Profile) -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LermineTitle()
            Spacer(Modifier.weight(1f))
            ParentButton(onParent, night = false)
        }
        Text(
            "Qui écoute ?", Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp),
            fontSize = 28.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center,
        )
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            items(profiles, key = { it.id }) { profile ->
                Surface(
                    onClick = { onPick(profile) },
                    shape = RoundedCornerShape(24.dp),
                    color = Color.White,
                    shadowElevation = 2.dp,
                ) {
                    Column(
                        Modifier.fillMaxWidth().padding(vertical = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(profile.emoji, fontSize = 64.sp)
                        Text(profile.name, fontSize = 24.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

// ---- List mode ----

@Composable
private fun EpisodeList(
    episodes: List<ChildEpisode>,
    waiting: Int,
    currentId: String?,
    app: LermineApp,
    onParent: () -> Unit,
    onSwitchChild: (() -> Unit)?,
    onPlay: (ChildEpisode) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedFeeds by remember { mutableStateOf(emptySet<String>()) }
    val feeds = remember(episodes) { episodes.map { it.feedTitle }.filter { it.isNotBlank() }.distinct().sorted() }
    val filtered = remember(episodes, query, selectedFeeds) {
        episodes.filter {
            (selectedFeeds.isEmpty() || it.feedTitle in selectedFeeds) &&
                (query.isBlank() || TextUtil.matches(it.normalized, query))
        }
    }

    Column(Modifier.fillMaxSize()) {
        Header(app, onParent, onSwitchChild = onSwitchChild)
        if (episodes.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                val mobile = DownloadNetwork.allowMobile.collectAsStateWithLifecycle().value
                val where = if (mobile) "dès que le téléphone aura du réseau" else "dès que le téléphone sera en Wi-Fi"
                Text(
                    when {
                        waiting == 1 -> "Une histoire arrive $where. 📶"
                        waiting > 1 -> "$waiting histoires arrivent $where. 📶"
                        else -> "Pas encore d'histoire ici.\nDemande à un parent d'en ajouter !"
                    },
                    fontSize = 22.sp, textAlign = TextAlign.Center, lineHeight = 30.sp,
                )
            }
        } else {
            EpisodeListContent(filtered, feeds, query, selectedFeeds, currentId, app, onPlay,
                onQuery = { query = it },
                onToggleFeed = { feed ->
                    selectedFeeds = if (feed in selectedFeeds) selectedFeeds - feed else selectedFeeds + feed
                },
            )
        }
    }
}

@Composable
private fun ColumnScope.EpisodeListContent(
    filtered: List<ChildEpisode>,
    feeds: List<String>,
    query: String,
    selectedFeeds: Set<String>,
    currentId: String?,
    app: LermineApp,
    onPlay: (ChildEpisode) -> Unit,
    onQuery: (String) -> Unit,
    onToggleFeed: (String) -> Unit,
) {
    SearchField(query, onChange = onQuery)
    if (feeds.size > 1) FeedFilter(feeds, selectedFeeds, onToggleFeed)
    if (filtered.isEmpty()) {
        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Text("Aucune histoire trouvée.", fontSize = 20.sp, textAlign = TextAlign.Center)
        }
    }
    val revision by app.positionsRevision.collectAsStateWithLifecycle()
    val (heard, unheard) = remember(filtered, revision) {
        filtered.partition { Listened.isOver(app.positions.isDone(it.saved.id), app.positions.get(it.saved.id)) }
    }
    var showHeard by rememberSaveable { mutableStateOf(false) }
    // A search looks everywhere: no need to unfold anything.
    val open = showHeard || query.isNotBlank()
    LazyColumn(
        Modifier.weight(1f).fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (unheard.isEmpty() && heard.isNotEmpty() && query.isBlank()) {
            item(key = "tout-ecoute") {
                Text(
                    "Bravo, tu as tout écouté ! 🎉", Modifier.fillMaxWidth().padding(24.dp),
                    fontSize = 20.sp, textAlign = TextAlign.Center,
                )
            }
        }
        items(unheard, key = { it.saved.id }) { ep ->
            EpisodeRow(ep, selected = ep.saved.id == currentId, app = app) { onPlay(ep) }
        }
        if (heard.isNotEmpty()) {
            if (query.isBlank()) {
                item(key = "deja-ecoutees") {
                    TextButton(onClick = { showHeard = !showHeard }, modifier = Modifier.fillMaxWidth()) {
                        Text("${if (showHeard) "▾" else "▸"} Déjà écoutées (${heard.size})", fontSize = 18.sp)
                    }
                }
            }
            if (open) items(heard, key = { it.saved.id }) { ep ->
                EpisodeRow(ep, selected = ep.saved.id == currentId, app = app) { onPlay(ep) }
            }
        }
    }
}

@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val keyboard = LocalSoftwareKeyboardController.current
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp),
        singleLine = true,
        shape = RoundedCornerShape(28.dp),
        textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 18.sp),
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange(""); keyboard?.hide() }) {
                    Icon(Icons.Filled.Close, contentDescription = "Effacer la recherche")
                }
            }
        },
        placeholder = { Text("Chercher une histoire", fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = Color.White,
            focusedContainerColor = Color.White,
        ),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedFilter(feeds: List<String>, selected: Set<String>, onToggle: (String) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(feeds, key = { it }) { feed ->
            FilterChip(
                selected = feed in selected,
                onClick = { onToggle(feed) },
                label = { Text(feed, fontSize = 16.sp, maxLines = 1) },
                colors = FilterChipDefaults.filterChipColors(
                    containerColor = Color.White,
                    selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                ),
            )
        }
    }
}

@Composable
private fun EpisodeRow(ep: ChildEpisode, selected: Boolean, app: LermineApp, onClick: () -> Unit) {
    val saved = ep.saved
    val duration = saved.episode.durationSec * 1000
    val revision by app.positionsRevision.collectAsStateWithLifecycle()
    val position = remember(saved.id, selected, revision) { app.positions.get(saved.id) }
    val done = remember(saved.id, revision) { app.positions.isDone(saved.id) }
    Card(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selected) MaterialTheme.colorScheme.primaryContainer else Color.White,
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            LocalImage(
                file = if (saved.hasImage) app.library.imageFileFor(saved.id) else null,
                seed = saved.id,
                modifier = Modifier.size(76.dp).clip(RoundedCornerShape(14.dp)),
                downsample = 2,
            )
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    saved.shortTitle, fontSize = 19.sp, lineHeight = 23.sp, fontWeight = FontWeight.SemiBold,
                    maxLines = 3, overflow = TextOverflow.Ellipsis,
                )
                val meta = listOfNotNull(
                    ep.feedTitle.ifBlank { null },
                    if (duration > 0) "${(duration / 1000 + 59) / 60} min" else null,
                ).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, fontSize = 14.sp, color = Color.Gray)
                if (done) Text("✓ Écoutée", fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFF2E7D32))
                if (position > 5_000 && duration > 0) {
                    LinearProgressIndicator(
                        progress = { (position.toFloat() / duration).coerceIn(0f, 1f) },
                        modifier = Modifier.padding(top = 6.dp).fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                    )
                }
            }
        }
    }
}

// ---- Listening mode: nothing but the controls ----

@Composable
private fun ListeningScreen(
    ep: ChildEpisode,
    player: State<PlayerUi>,
    connection: PlayerConnection,
    app: LermineApp,
    onParent: () -> Unit,
    onClose: () -> Unit,
) {
    val ui = player.value
    Column(
        Modifier.fillMaxSize().background(Night).padding(bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Header(app, onParent, night = true)
        Spacer(Modifier.weight(1f))
        Text(
            ep.saved.shortTitle,
            modifier = Modifier.padding(horizontal = 32.dp).widthIn(max = 520.dp),
            color = NightText, fontSize = 22.sp, lineHeight = 28.sp, textAlign = TextAlign.Center,
            maxLines = 3, overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(24.dp))
        val fraction = if (ui.durationMs > 0) (ui.positionMs.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f
        Column(Modifier.padding(horizontal = 32.dp).widthIn(max = 520.dp)) {
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = NightText.copy(alpha = 0.7f),
                trackColor = Color.White.copy(alpha = 0.12f),
            )
            Row(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Text(formatTime(ui.positionMs), fontSize = 14.sp, color = NightMuted)
                Spacer(Modifier.weight(1f))
                Text(formatTime(ui.durationMs), fontSize = 14.sp, color = NightMuted)
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkipButton(back = true, size = 76.dp) { connection.seekBy(-15_000) }
            FilledIconButton(
                onClick = { connection.togglePlay() },
                modifier = Modifier.size(104.dp),
                shape = CircleShape,
                colors = IconButtonDefaults.filledIconButtonColors(containerColor = NightText, contentColor = Night),
            ) {
                Icon(
                    if (ui.playing) PauseIcon else Icons.Filled.PlayArrow,
                    contentDescription = if (ui.playing) "Pause" else "Lecture",
                    modifier = Modifier.size(60.dp),
                )
            }
            SkipButton(back = false, size = 76.dp) { connection.seekBy(15_000) }
        }
        Spacer(Modifier.weight(1f))
        // Space kept so the controls do not move when the button appears.
        Box(Modifier.height(52.dp), contentAlignment = Alignment.Center) {
            if (!ui.playing) {
                TextButton(onClick = onClose) {
                    Text("Retour aux histoires", color = NightMuted, fontSize = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun SkipButton(back: Boolean, size: Dp, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        modifier = Modifier.size(size),
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = Color.White.copy(alpha = 0.08f),
            contentColor = NightText,
        ),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                Icons.Filled.Refresh,
                contentDescription = if (back) "Reculer de 15 secondes" else "Avancer de 15 secondes",
                modifier = Modifier.size(54.dp).graphicsLayer { scaleX = if (back) -1f else 1f },
            )
            Text("15", fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}
