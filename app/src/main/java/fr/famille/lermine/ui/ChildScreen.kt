package fr.famille.lermine.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.famille.lermine.LermineApp
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.SavedEpisode
import fr.famille.lermine.playback.PlayerConnection
import fr.famille.lermine.playback.PlayerUi
import fr.famille.lermine.playback.TimerMode

@Composable
fun ChildScreen(app: LermineApp, connection: PlayerConnection, onParent: () -> Unit) {
    val library = app.library
    val state by library.state.collectAsStateWithLifecycle()
    val episodes = remember(state) {
        state.saved.filter { it.status == DownloadStatus.READY && library.audioFileFor(it.id).exists() }
    }
    val player = connection.ui.collectAsStateWithLifecycle()
    val currentId by remember { derivedStateOf { player.value.mediaId } }
    val current = episodes.firstOrNull { it.id == currentId }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth > maxHeight && maxHeight < 520.dp
        Column(Modifier.fillMaxSize()) {
            Header(app, onParent)
            if (wide && current != null) {
                Row(Modifier.weight(1f)) {
                    Grid(episodes, currentId, connection, app, Modifier.weight(1f))
                    PlayerPanel(current, player, connection, app, Modifier.width(300.dp).fillMaxHeight(), compact = true)
                }
            } else {
                Grid(episodes, currentId, connection, app, Modifier.weight(1f))
                if (current != null) PlayerPanel(current, player, connection, app, Modifier.fillMaxWidth(), compact = false)
            }
        }
    }
}

@Composable
private fun Header(app: LermineApp, onParent: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 4.dp, top = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("Lermine", fontSize = 30.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(12.dp))
        TimerBadge(app)
        Spacer(Modifier.weight(1f))
        IconButton(onClick = onParent, modifier = Modifier.alpha(0.45f)) {
            Icon(Icons.Filled.Lock, contentDescription = "Mode parent")
        }
    }
}

@Composable
private fun TimerBadge(app: LermineApp) {
    val timer by app.sleepTimer.state.collectAsStateWithLifecycle()
    val label = when (timer.mode) {
        TimerMode.Off -> return
        is TimerMode.Minutes -> "🌙 ${(timer.remainingMs + 59_999) / 60_000} min"
        TimerMode.EndOfEpisode -> "🌙 fin de l'histoire"
    }
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.secondaryContainer) {
        Text(label, Modifier.padding(horizontal = 12.dp, vertical = 4.dp), fontSize = 16.sp)
    }
}

@Composable
private fun Grid(
    episodes: List<SavedEpisode>,
    currentId: String?,
    connection: PlayerConnection,
    app: LermineApp,
    modifier: Modifier,
) {
    if (episodes.isEmpty()) {
        Box(modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
            Text(
                "Pas encore d'histoire ici.\nDemande à un parent d'en ajouter !",
                fontSize = 22.sp, textAlign = TextAlign.Center, lineHeight = 30.sp,
            )
        }
        return
    }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        items(episodes, key = { it.id }) { ep ->
            EpisodeCard(ep, selected = ep.id == currentId, app = app) { connection.play(ep.id) }
        }
    }
}

@Composable
private fun EpisodeCard(ep: SavedEpisode, selected: Boolean, app: LermineApp, onClick: () -> Unit) {
    Card(
        onClick = onClick,
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        elevation = CardDefaults.cardElevation(defaultElevation = 3.dp),
        border = if (selected) BorderStroke(4.dp, MaterialTheme.colorScheme.primary) else null,
    ) {
        Column {
            LocalImage(
                file = if (ep.hasImage) app.library.imageFileFor(ep.id) else null,
                seed = ep.id,
                modifier = Modifier.fillMaxWidth().aspectRatio(1f),
            )
            Text(
                ep.shortTitle,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                fontSize = 18.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold,
                maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlayerPanel(
    ep: SavedEpisode,
    player: State<PlayerUi>,
    connection: PlayerConnection,
    app: LermineApp,
    modifier: Modifier,
    compact: Boolean,
) {
    val ui = player.value
    Surface(
        modifier = modifier,
        color = Color.White,
        shadowElevation = 12.dp,
        shape = if (compact) RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
        else RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 14.dp), verticalArrangement = Arrangement.Center) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LocalImage(
                    file = if (ep.hasImage) app.library.imageFileFor(ep.id) else null,
                    seed = ep.id,
                    modifier = Modifier.size(60.dp).clip(RoundedCornerShape(14.dp)),
                )
                Spacer(Modifier.width(14.dp))
                Text(
                    ep.shortTitle, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.Bold,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(12.dp))
            val fraction = if (ui.durationMs > 0) (ui.positionMs.toFloat() / ui.durationMs).coerceIn(0f, 1f) else 0f
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)),
            )
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Text(formatTime(ui.positionMs), fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                Text(formatTime(ui.durationMs), fontSize = 14.sp)
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkipButton(back = true, size = 76.dp) { connection.seekBy(-15_000) }
                FilledIconButton(
                    onClick = { connection.togglePlay() },
                    modifier = Modifier.size(100.dp),
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(containerColor = MaterialTheme.colorScheme.primary),
                ) {
                    Icon(
                        if (ui.playing) PauseIcon else Icons.Filled.PlayArrow,
                        contentDescription = if (ui.playing) "Pause" else "Lecture",
                        modifier = Modifier.size(60.dp),
                    )
                }
                SkipButton(back = false, size = 76.dp) { connection.seekBy(15_000) }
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
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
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
