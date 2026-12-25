package fr.famille.lermine.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.famille.lermine.LermineApp
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.Feed
import fr.famille.lermine.data.SavedEpisode
import fr.famille.lermine.playback.PlayerConnection
import fr.famille.lermine.playback.TimerMode
import fr.famille.lermine.data.Suggestions
import fr.famille.lermine.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun ParentScreen(
    app: LermineApp,
    connection: PlayerConnection,
    onBack: () -> Unit,
    onOpenFeed: (String?) -> Unit,
    onChangePin: () -> Unit,
) {
    val library = app.library
    val state by library.state.collectAsStateWithLifecycle()
    val progress by library.progress.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<SavedEpisode?>(null) }
    var removingFeed by remember { mutableStateOf<Feed?>(null) }

    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Retour au mode enfant")
                }
                Text(
                    "Mode parent", Modifier.weight(1f), fontSize = 22.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                OutlinedButton(
                    onClick = onBack,
                    modifier = Modifier.padding(end = 8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) { Text("Mode enfant", maxLines = 1) }
            }
        }
        item { UpdateCard(app) }
        item { StorageCard(app, state.saved.size) }
        item { TimerCard(app) }

        item { SectionTitle("Histoires validées (${state.saved.size})") }
        if (state.saved.isEmpty()) {
            item {
                Text(
                    "Aucune pour l'instant. Ouvre un flux ci-dessous et appuie sur « Valider ».",
                    Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        items(state.saved, key = { "saved-" + it.id }) { saved ->
            SavedRow(
                saved = saved,
                progress = progress[saved.id],
                onRename = { renaming = saved },
                onRetry = { library.retry(saved.id) },
                onRemove = {
                    connection.stopIfCurrent(saved.id)
                    library.unvalidate(saved.id)
                },
            )
        }

        item { SectionTitle("Flux de podcasts") }
        item {
            OutlinedButton(
                onClick = { onOpenFeed(null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            ) {
                Icon(Icons.Filled.Search, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Chercher dans tous les flux")
            }
        }
        items(state.feeds, key = { "feed-" + it.url }) { feed ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpenFeed(feed.url) }.padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(feed.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { removingFeed = feed }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Supprimer le flux ${feed.title}")
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
        item { AddFeed(app) }
        item { SuggestionsCard(app, state.feeds) }
        item { ShareCard() }
        item {
            TextButton(onClick = onChangePin, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Changer le code parent") }
        }
        item {
            Text(
                "Aucune publicité, aucune donnée collectée.",
                Modifier.padding(20.dp), fontSize = 13.sp, color = Color.Gray,
            )
        }
    }

    renaming?.let { saved ->
        var text by remember(saved.id) { mutableStateOf(saved.shortTitle) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("Titre court") },
            text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
            confirmButton = {
                TextButton(onClick = { library.rename(saved.id, text); renaming = null }) { Text("Enregistrer") }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("Annuler") } },
        )
    }

    removingFeed?.let { feed ->
        val scope = rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { removingFeed = null },
            title = { Text("Supprimer « ${feed.title} » ?") },
            text = { Text("Les histoires validées de ce flux seront aussi supprimées du téléphone.") },
            confirmButton = {
                TextButton(onClick = {
                    removingFeed = null
                    state.saved.filter { it.episode.feedUrl == feed.url }.forEach { connection.stopIfCurrent(it.id) }
                    scope.launch { library.removeFeed(feed.url) }
                }) { Text("Supprimer") }
            },
            dismissButton = { TextButton(onClick = { removingFeed = null }) { Text("Annuler") } },
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text, Modifier.padding(start = 20.dp, top = 8.dp),
        fontSize = 20.sp, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun ParentCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
    ) {
        Column(Modifier.padding(16.dp)) { content() }
    }
}

@Composable
private fun StorageCard(app: LermineApp, count: Int) {
    val sizes by produceState(0L to 0L, count, app.library.state.value) {
        value = withContext(Dispatchers.IO) { app.library.usedBytes() to app.filesDir.usableSpace }
    }
    ParentCard {
        Text("Espace utilisé", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        Text("${formatSize(sizes.first)} utilisés par Lermine · ${formatSize(sizes.second)} libres sur le téléphone")
        Spacer(Modifier.height(4.dp))
        Text("Les téléchargements se font uniquement en Wi-Fi.", color = Color.Gray, fontSize = 14.sp)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TimerCard(app: LermineApp) {
    val timer by app.sleepTimer.state.collectAsStateWithLifecycle()
    ParentCard {
        Text("Minuterie", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        val options = listOf(
            "Désactivée" to TimerMode.Off,
            "15 min" to TimerMode.Minutes(15),
            "30 min" to TimerMode.Minutes(30),
            "45 min" to TimerMode.Minutes(45),
            "Fin de l'épisode" to TimerMode.EndOfEpisode,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, mode) in options) {
                FilterChip(
                    selected = timer.mode == mode,
                    onClick = { app.sleepTimer.set(mode) },
                    label = { Text(label, maxLines = 1, softWrap = false) },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        val status = when (timer.mode) {
            TimerMode.Off -> "Pas de minuterie."
            is TimerMode.Minutes -> "Il reste ${(timer.remainingMs + 59_999) / 60_000} min d'écoute."
            TimerMode.EndOfEpisode -> "La lecture s'arrêtera à la fin de l'épisode."
        }
        Text(status, fontWeight = FontWeight.SemiBold)
        Text(
            "Le temps ne défile que pendant l'écoute. Le son baisse doucement pendant les 30 dernières secondes.",
            color = Color.Gray, fontSize = 14.sp,
        )
    }
}

@Composable
private fun SavedRow(
    saved: SavedEpisode,
    progress: Float?,
    onRename: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
) {
    Column(Modifier.padding(horizontal = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(saved.shortTitle, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(statusLabel(saved, progress), fontSize = 14.sp, color = statusColor(saved.status))
            }
            if (saved.status == DownloadStatus.FAILED) TextButton(onClick = onRetry) { Text("Réessayer") }
            IconButton(onClick = onRename) { Icon(Icons.Filled.Edit, contentDescription = "Renommer") }
            IconButton(onClick = onRemove) { Icon(Icons.Filled.Delete, contentDescription = "Retirer") }
        }
        HorizontalDivider(color = Color(0xFFEFE6D8))
    }
}

fun statusLabel(saved: SavedEpisode, progress: Float?): String = when (saved.status) {
    DownloadStatus.READY -> "✓ Prête (${formatSize(saved.sizeBytes)})"
    DownloadStatus.QUEUED -> "En attente du Wi-Fi…"
    DownloadStatus.DOWNLOADING -> "Téléchargement… ${((progress ?: 0f) * 100).toInt()} %"
    DownloadStatus.FAILED -> "Échec du téléchargement"
}

fun statusColor(status: DownloadStatus): Color = when (status) {
    DownloadStatus.READY -> Color(0xFF2E7D32)
    DownloadStatus.FAILED -> Color(0xFFB3261E)
    else -> Color(0xFF8A6D3B)
}

@Composable
private fun AddFeed(app: LermineApp) {
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    ParentCard {
        Text("Ajouter un flux RSS", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it; message = null },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            placeholder = { Text("https://…") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                enabled = !busy && url.isNotBlank(),
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        message = try {
                            val feed = app.library.addFeed(url)
                            url = ""
                            "« ${feed.title} » ajouté."
                        } catch (e: Exception) {
                            "Impossible d'ajouter ce flux : ${e.message ?: "erreur inconnue"}"
                        }
                        busy = false
                    }
                },
            ) { Text(if (busy) "Vérification…" else "Ajouter") }
        }
        message?.let {
            Spacer(Modifier.height(6.dp))
            Text(it, fontSize = 14.sp)
        }
    }
}

@Composable
private fun UpdateCard(app: LermineApp) {
    val updater = app.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    LaunchedEffect(Unit) { updater.checkIfStale() }
    val version = updater.currentVersion

    ParentCard {
        Text("Mises à jour", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Spacer(Modifier.height(4.dp))
        when (val s = state) {
            UpdateState.Idle, UpdateState.Checking -> Text("Version $version · vérification…")
            UpdateState.UpToDate -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Version $version · à jour ✓", Modifier.weight(1f))
                TextButton(onClick = { scope.launch { updater.check() } }) { Text("Vérifier") }
            }
            is UpdateState.Available -> {
                Text(
                    "Nouvelle version ${s.update.version} disponible (${formatSize(s.update.sizeBytes)})",
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { scope.launch { updater.downloadAndInstall(s.update) } }) { Text("Mettre à jour") }
                Text(
                    "Téléchargement en Wi-Fi. Android demandera peut-être de confirmer. Les histoires sont conservées.",
                    color = Color.Gray, fontSize = 14.sp,
                )
            }
            is UpdateState.Downloading -> {
                Text("Téléchargement de la version ${s.update.version}… ${(s.progress * 100).toInt()} %")
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
            }
            is UpdateState.Installing -> Text("Installation… Si Android le demande, touche « Mettre à jour ».")
            is UpdateState.NeedsPermission -> {
                Text("Une seule fois : autorise Lermine à installer ses mises à jour, puis reviens ici.")
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { context.startActivity(updater.permissionSettingsIntent()) }) { Text("Autoriser") }
                    OutlinedButton(onClick = { scope.launch { updater.downloadAndInstall(s.update) } }) { Text("Mettre à jour") }
                }
            }
            is UpdateState.Failed -> {
                Text(s.message, color = Color(0xFFB3261E))
                val update = s.update
                TextButton(onClick = {
                    scope.launch { if (update != null) updater.downloadAndInstall(update) else updater.check() }
                }) { Text("Réessayer") }
            }
        }
    }
}

@Composable
private fun SuggestionsCard(app: LermineApp, feeds: List<Feed>) {
    val suggestions = remember(feeds) { Suggestions.notYetAdded(feeds) }
    if (suggestions.isEmpty()) return
    var adding by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    ParentCard {
        Text("Podcasts suggérés", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text("Un toucher sur « Ajouter » suffit, il faut Internet.", color = Color.Gray, fontSize = 14.sp)
        suggestions.forEachIndexed { index, suggestion ->
            if (index > 0) HorizontalDivider(color = Color(0xFFEFE6D8))
            Column(Modifier.fillMaxWidth().padding(vertical = 10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(suggestion.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        enabled = adding == null,
                        onClick = {
                            adding = suggestion.url
                            message = null
                            scope.launch {
                                message = try {
                                    val feed = app.library.addFeed(suggestion.url)
                                    "« ${feed.title} » ajouté."
                                } catch (e: Exception) {
                                    "Impossible d'ajouter « ${suggestion.title} » : ${e.message ?: "erreur inconnue"}"
                                }
                                adding = null
                            }
                        },
                    ) { Text(if (adding == suggestion.url) "…" else "Ajouter") }
                }
                Text(suggestion.pitch, color = Color(0xFF666666), fontSize = 14.sp)
            }
        }
        message?.let { Text(it, fontSize = 14.sp) }
    }
}

private const val INSTALL_LINK = "https://github.com/mazelx/Lermine/releases/latest/download/Lermine.apk"

@Composable
private fun ShareCard() {
    val context = LocalContext.current
    ParentCard {
        Text("Partager Lermine", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(
            "Envoie l'appli à un proche, par exemple un papy ou une mamie : il reçoit le lien et les étapes d'installation. Android seulement.",
            color = Color.Gray, fontSize = 14.sp,
        )
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Lermine, des histoires pour les enfants")
                putExtra(Intent.EXTRA_TEXT, SHARE_TEXT)
            }
            context.startActivity(Intent.createChooser(send, "Envoyer Lermine"))
        }) { Text("Envoyer le lien") }
    }
}

private val SHARE_TEXT = """
    Je te partage Lermine, une appli d'histoires et de podcasts pour enfants : sans publicité, sans compte, et les histoires se lisent même sans Internet.

    Pour l'installer sur un téléphone Android :
    1. Ouvre ce lien, le fichier se télécharge : $INSTALL_LINK
    2. Ouvre le fichier téléchargé. Si Android le demande, autorise l'installation depuis cette source.
    3. Au premier lancement, choisis un code parent à 4 chiffres. Il sert à ajouter des histoires.

    Ensuite, l'appli se met à jour toute seule depuis le mode parent.
""".trimIndent()
