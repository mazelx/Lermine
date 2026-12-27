package fr.famille.lermine.ui

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import fr.famille.lermine.LermineApp
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.Feed
import fr.famille.lermine.download.DownloadNetwork
import fr.famille.lermine.data.Profile
import fr.famille.lermine.data.SavedEpisode
import fr.famille.lermine.playback.PlayerConnection
import fr.famille.lermine.playback.TimerMode
import fr.famille.lermine.data.SuggestedFeed
import fr.famille.lermine.data.Suggestions
import fr.famille.lermine.update.UpdateState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Parent mode is split in three tabs so each one fits on about one screen. */
enum class ParentTab(val label: String) { TONIGHT("Prochaine lecture"), PODCASTS("Podcasts"), SETTINGS("Réglages") }

@Composable
fun ParentScreen(
    app: LermineApp,
    connection: PlayerConnection,
    tab: ParentTab,
    onTabChange: (ParentTab) -> Unit,
    onBack: () -> Unit,
    onOpenFeed: (String?) -> Unit,
    onChangePin: () -> Unit,
) {
    val updateState by app.updater.state.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { app.updater.checkIfStale() }
    val updatePending = updateState is UpdateState.Available || updateState is UpdateState.NeedsPermission

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0),
        topBar = {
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
        },
        bottomBar = {
            NavigationBar(containerColor = Color.White, windowInsets = WindowInsets(0)) {
                for (t in ParentTab.entries) {
                    NavigationBarItem(
                        selected = tab == t,
                        onClick = { onTabChange(t) },
                        icon = {
                            val icon = when (t) {
                                ParentTab.TONIGHT -> Icons.Filled.PlayArrow
                                ParentTab.PODCASTS -> Icons.AutoMirrored.Filled.List
                                ParentTab.SETTINGS -> Icons.Filled.Settings
                            }
                            if (t == ParentTab.SETTINGS && updatePending) {
                                BadgedBox(badge = { Badge() }) { Icon(icon, contentDescription = null) }
                            } else {
                                Icon(icon, contentDescription = null)
                            }
                        },
                        label = { Text(t.label, maxLines = 1) },
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                ParentTab.TONIGHT -> TonightTab(app, connection, onOpenFeed) { onTabChange(ParentTab.SETTINGS) }
                ParentTab.PODCASTS -> PodcastsTab(app, connection, onOpenFeed)
                ParentTab.SETTINGS -> SettingsTab(app, onChangePin)
            }
        }
    }
}

private val TabContentPadding = PaddingValues(top = 4.dp, bottom = 16.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TonightTab(
    app: LermineApp,
    connection: PlayerConnection,
    onOpenFeed: (String?) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val update by app.updater.state.collectAsStateWithLifecycle()
    val library = app.library
    val state by library.state.collectAsStateWithLifecycle()
    val progress by library.progress.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<SavedEpisode?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = TabContentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val available = (update as? UpdateState.Available)?.update ?: (update as? UpdateState.NeedsPermission)?.update
        if (available != null) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                    onClick = onOpenSettings,
                ) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Nouvelle version ${available.version} disponible",
                            Modifier.weight(1f), fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(onClick = onOpenSettings) { Text("Mettre à jour") }
                    }
                }
            }
        }
        item { TimerCard(app) }
        if (state.profiles.size > 1) {
            item {
                ChildPicker(state.profiles, state.activeProfile?.id) { id ->
                    if (id != state.active) connection.stop()
                    library.setActive(id)
                }
            }
        }
        item {
            Button(
                onClick = { onOpenFeed(null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(52.dp),
            ) {
                Icon(Icons.Filled.Add, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text("Ajouter des histoires", fontSize = 17.sp)
            }
        }
        val child = state.activeProfile
        val mine = state.saved.filter { child?.id in it.owners }
        item {
            SectionTitle(
                if (state.profiles.size > 1 && child != null) "Histoires de ${child.name} (${mine.size})"
                else "Histoires validées (${mine.size})",
            )
        }
        if (mine.isEmpty()) {
            item {
                Text(
                    "Aucune pour l'instant. Touche « Ajouter des histoires », puis « Valider » sur celles qui te plaisent.",
                    Modifier.padding(horizontal = 20.dp),
                )
            }
        }
        items(mine, key = { "saved-" + it.id }) { saved ->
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
}

@Composable
private fun PodcastsTab(app: LermineApp, connection: PlayerConnection, onOpenFeed: (String?) -> Unit) {
    val library = app.library
    val state by library.state.collectAsStateWithLifecycle()
    var removingFeed by remember { mutableStateOf<Feed?>(null) }
    var addingFeed by remember { mutableStateOf(false) }
    val suggestions = remember(state.feeds) { Suggestions.notYetAdded(state.feeds) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = TabContentPadding) {
        item {
            Row(
                Modifier.fillMaxWidth().padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f)) { SectionTitle("Mes podcasts (${state.feeds.size})") }
                IconButton(onClick = { addingFeed = true }) {
                    Icon(Icons.Filled.Add, contentDescription = "Ajouter un flux RSS", tint = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (state.feeds.isEmpty()) {
            item { Text("Aucun podcast. Ajoute une suggestion ci-dessous.", Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
        }
        items(state.feeds, key = { "feed-" + it.url }) { feed ->
            Row(
                Modifier.fillMaxWidth().clickable { onOpenFeed(feed.url) }
                    .padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(feed.title, Modifier.weight(1f), fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                IconButton(onClick = { removingFeed = feed }) {
                    Icon(Icons.Filled.Delete, contentDescription = "Supprimer le flux ${feed.title}")
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
            }
        }
        if (suggestions.isNotEmpty()) {
            item {
                Column(Modifier.padding(top = 16.dp, bottom = 4.dp)) {
                    SectionTitle("Podcasts suggérés")
                    Text(
                        "Touche un titre pour le décrire. « Ajouter » demande Internet.",
                        Modifier.padding(horizontal = 20.dp), color = Color.Gray, fontSize = 14.sp,
                    )
                }
            }
            item { SuggestionsList(app, suggestions) }
        }
    }

    if (addingFeed) AddFeedDialog(app, onDismiss = { addingFeed = false })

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
private fun SettingsTab(app: LermineApp, onChangePin: () -> Unit) {
    val state by app.library.state.collectAsStateWithLifecycle()
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = TabContentPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { UpdateCard(app) }
        item { ChildrenCard(app) }
        item { FamilyCard(app) }
        item { StorageCard(app, state.saved.size) }
        item { ShareCard(app) }
        item {
            TextButton(onClick = onChangePin, modifier = Modifier.padding(horizontal = 8.dp)) { Text("Changer le code parent") }
        }
        item {
            Text(
                "Aucune publicité. Rien n'est collecté : seule la base de ta famille reçoit les listes, si tu relies les téléphones.",
                Modifier.padding(horizontal = 20.dp), fontSize = 13.sp, color = Color.Gray,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ChildPicker(profiles: List<Profile>, activeId: String?, onPick: (String) -> Unit) {
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text("Pour quel enfant ?", fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (p in profiles) {
                FilterChip(
                    selected = p.id == activeId,
                    onClick = { onPick(p.id) },
                    label = { Text("${p.emoji} ${p.name}", fontSize = 16.sp, maxLines = 1) },
                )
            }
        }
    }
}

private val CHILD_EMOJIS = listOf("🦊", "🐻", "🐰", "🦁", "🐼", "🐯", "🐸", "🦉", "🐢", "🦄", "🐬", "🐿️")

@Composable
private fun ChildrenCard(app: LermineApp) {
    val state by app.library.state.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<Profile?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Profile?>(null) }
    ParentCard {
        Text("Enfants", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(
            "Chaque enfant a ses histoires et reprend là où il s'était arrêté.",
            color = Color.Gray, fontSize = 14.sp,
        )
        for (p in state.profiles) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("${p.emoji}  ${p.name}", Modifier.weight(1f), fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconButton(onClick = { editing = p }) { Icon(Icons.Filled.Edit, contentDescription = "Modifier ${p.name}") }
                if (state.profiles.size > 1) {
                    IconButton(onClick = { removing = p }) { Icon(Icons.Filled.Delete, contentDescription = "Supprimer ${p.name}") }
                }
            }
        }
        OutlinedButton(onClick = { adding = true }) {
            Icon(Icons.Filled.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Ajouter un enfant")
        }
    }
    if (adding) {
        ProfileDialog(null, onDismiss = { adding = false }) { name, emoji ->
            app.library.addProfile(name, emoji)
            adding = false
        }
    }
    editing?.let { p ->
        ProfileDialog(p, onDismiss = { editing = null }) { name, emoji ->
            app.library.editProfile(p.id, name, emoji)
            editing = null
        }
    }
    removing?.let { p ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Supprimer ${p.name} ?") },
            text = { Text("Ses histoires seront retirées (sur tous les téléphones reliés à la famille).") },
            confirmButton = { TextButton(onClick = { app.library.removeProfile(p.id); removing = null }) { Text("Supprimer") } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Annuler") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun ProfileDialog(profile: Profile?, onDismiss: () -> Unit, onSave: (String, String) -> Unit) {
    var name by remember { mutableStateOf(profile?.name ?: "") }
    var emoji by remember { mutableStateOf(profile?.emoji ?: CHILD_EMOJIS.first()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (profile == null) "Nouvel enfant" else "Modifier") },
        text = {
            Column {
                OutlinedTextField(
                    value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text("Prénom") }, modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (e in CHILD_EMOJIS) {
                        FilterChip(selected = e == emoji, onClick = { emoji = e }, label = { Text(e, fontSize = 22.sp) })
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onSave(name, emoji) }) { Text("Enregistrer") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
private fun FamilyCard(app: LermineApp) {
    val family = app.family
    val status by family.status.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var confirmUnlink by remember { mutableStateOf(false) }
    ParentCard {
        Text("Famille (tous les téléphones)", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        if (!status.linked) {
            Text(
                "Avec le code famille de Points, chaque enfant retrouve ses histoires sur n'importe quel téléphone de la famille.",
                color = Color.Gray, fontSize = 14.sp,
            )
            Spacer(Modifier.height(6.dp))
            OutlinedTextField(
                value = code,
                onValueChange = { code = it; message = null },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Code famille (12 caractères)") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
            )
            message?.let {
                Text(it, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Color(0xFFB3261E))
            }
            Text(
                "Les histoires de ce téléphone seront remplacées par celles de la famille, si elle en a déjà.",
                color = Color.Gray, fontSize = 13.sp,
            )
            Spacer(Modifier.height(6.dp))
            Button(
                enabled = !busy && code.isNotBlank(),
                onClick = {
                    busy = true
                    message = null
                    scope.launch {
                        message = family.join(code).fold(
                            onSuccess = { code = ""; "Téléphone relié à la famille ✓" },
                            onFailure = { it.message ?: "Impossible de relier ce téléphone" },
                        )
                        busy = false
                    }
                },
            ) { Text(if (busy) "Vérification…" else "Relier ce téléphone") }
        } else {
            message?.let { Text(it, fontSize = 14.sp) }
            val line = when {
                status.running -> "Synchronisation…"
                status.error != null -> status.error!!
                status.lastOkAt > 0 -> "Relié · synchronisé à ${clockTime(status.lastOkAt)} ✓"
                else -> "Relié à la famille"
            }
            Text(line, color = if (status.error != null && !status.running) Color(0xFFB3261E) else Color.Unspecified)
            val clipboard = LocalClipboardManager.current
            var copied by remember { mutableStateOf(false) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Code : ${family.code}", Modifier.weight(1f), color = Color.Gray, fontSize = 14.sp)
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(family.code ?: ""))
                    copied = true
                }) { Text(if (copied) "Copié ✓" else "Copier le code") }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = !status.running, onClick = { scope.launch { family.syncNow() } }) { Text("Synchroniser") }
                TextButton(onClick = { confirmUnlink = true }) { Text("Délier") }
            }
        }
    }
    if (confirmUnlink) {
        AlertDialog(
            onDismissRequest = { confirmUnlink = false },
            title = { Text("Délier ce téléphone ?") },
            text = { Text("Il garde ses histoires mais ne suit plus les changements de la famille.") },
            confirmButton = { TextButton(onClick = { family.unlink(); confirmUnlink = false }) { Text("Délier") } },
            dismissButton = { TextButton(onClick = { confirmUnlink = false }) { Text("Annuler") } },
        )
    }
}

private fun clockTime(ms: Long): String =
    java.text.SimpleDateFormat("HH:mm", java.util.Locale.FRANCE).format(java.util.Date(ms))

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
        Spacer(Modifier.height(8.dp))
        val mobile by DownloadNetwork.allowMobile.collectAsStateWithLifecycle()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Télécharger aussi en 4G", fontWeight = FontWeight.SemiBold)
                Text(
                    if (mobile) "Utilise le forfait mobile (10 à 30 Mo par histoire)."
                    else "Désactivé : les histoires se téléchargent seulement en Wi-Fi.",
                    color = Color.Gray, fontSize = 14.sp,
                )
            }
            Switch(
                checked = mobile,
                onCheckedChange = { allow ->
                    val waiting = app.library.state.value.saved
                        .filter { it.status != DownloadStatus.READY }
                        .map { it.id }
                    app.downloads.setAllowMobile(allow, waiting)
                },
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun TimerCard(app: LermineApp) {
    val timer by app.sleepTimer.state.collectAsStateWithLifecycle()
    ParentCard {
        Text("🌙 Minuterie", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        val options = listOf(
            "Aucune" to TimerMode.Off,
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
        val status = when (timer.mode) {
            TimerMode.Off -> "Pas de minuterie."
            is TimerMode.Minutes -> "Il reste ${(timer.remainingMs + 59_999) / 60_000} min d'écoute, puis le son baisse doucement."
            TimerMode.EndOfEpisode -> "La lecture s'arrêtera à la fin de l'épisode."
        }
        Text(status, fontSize = 14.sp, color = Color(0xFF555555))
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
    DownloadStatus.QUEUED -> if (DownloadNetwork.allowMobile.value) "En attente de connexion…" else "En attente du Wi-Fi…"
    DownloadStatus.DOWNLOADING -> "Téléchargement… ${((progress ?: 0f) * 100).toInt()} %"
    DownloadStatus.FAILED -> "Échec du téléchargement"
}

fun statusColor(status: DownloadStatus): Color = when (status) {
    DownloadStatus.READY -> Color(0xFF2E7D32)
    DownloadStatus.FAILED -> Color(0xFFB3261E)
    else -> Color(0xFF8A6D3B)
}

@Composable
private fun AddFeedDialog(app: LermineApp, onDismiss: () -> Unit) {
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { Text("Ajouter un flux RSS") },
        text = {
            Column {
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it; error = null },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Adresse du flux") },
                    placeholder = { Text("https://…") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                error?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, fontSize = 14.sp, color = Color(0xFFB3261E))
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !busy && url.isNotBlank(),
                onClick = {
                    busy = true
                    error = null
                    scope.launch {
                        try {
                            app.library.addFeed(url)
                            onDismiss()
                        } catch (e: Exception) {
                            error = "Impossible d'ajouter ce flux : ${e.message ?: "erreur inconnue"}"
                        }
                        busy = false
                    }
                },
            ) { Text(if (busy) "Vérification…" else "Ajouter") }
        },
        dismissButton = { TextButton(enabled = !busy, onClick = onDismiss) { Text("Annuler") } },
    )
}

@Composable
private fun UpdateCard(app: LermineApp) {
    val updater = app.updater
    val state by updater.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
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
                    "Nouvelle version ${s.update.version} disponible" +
                        if (s.update.sizeBytes > 0) " (${formatSize(s.update.sizeBytes)})" else "",
                    fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = { scope.launch { updater.downloadAndInstall(s.update) } }) { Text("Mettre à jour") }
                Text(
                    "Fonctionne en Wi-Fi comme en 4G. Android demandera peut-être de confirmer. Les histoires sont conservées.",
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
                Text(
                    if (android.os.Build.VERSION.SDK_INT >= 26) "Une seule fois : autorise Lermine à installer ses mises à jour, puis reviens ici."
                    else "Une seule fois : dans Sécurité, active « Sources inconnues », puis reviens ici."
                )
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
private fun SuggestionsList(app: LermineApp, suggestions: List<SuggestedFeed>) {
    var adding by remember { mutableStateOf<String?>(null) }
    var open by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    ParentCard {
        suggestions.forEachIndexed { index, suggestion ->
            if (index > 0) HorizontalDivider(color = Color(0xFFEFE6D8))
            val expanded = open == suggestion.url
            Column(
                Modifier.fillMaxWidth()
                    .clickable { open = if (expanded) null else suggestion.url }
                    .padding(vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null, tint = Color.Gray,
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(suggestion.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    OutlinedButton(
                        enabled = adding == null,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        onClick = {
                            adding = suggestion.url
                            message = null
                            scope.launch {
                                message = try {
                                    val feed = app.library.addFeed(suggestion.url)
                                    "« ${feed.title} » ajouté à Mes podcasts."
                                } catch (e: Exception) {
                                    "Impossible d'ajouter « ${suggestion.title} » : ${e.message ?: "erreur inconnue"}"
                                }
                                adding = null
                            }
                        },
                    ) { Text(if (adding == suggestion.url) "…" else "Ajouter") }
                }
                if (expanded) {
                    Text(
                        suggestion.pitch, Modifier.padding(start = 28.dp, top = 2.dp),
                        color = Color(0xFF666666), fontSize = 14.sp,
                    )
                }
            }
        }
        message?.let { Text(it, fontSize = 14.sp) }
    }
}

private const val INSTALL_LINK = "https://github.com/mazelx/Lermine/releases/latest/download/Lermine.apk"

@Composable
private fun ShareCard(app: LermineApp) {
    val context = LocalContext.current
    val status by app.family.status.collectAsStateWithLifecycle()
    val code = if (status.linked) app.family.code else null
    var withCode by remember { mutableStateOf(false) }
    ParentCard {
        Text("Partager Lermine", fontWeight = FontWeight.Bold, fontSize = 18.sp)
        Text(
            "Envoie l'appli à un proche, par exemple un papy ou une mamie : il reçoit le lien et les étapes d'installation. Android seulement.",
            color = Color.Gray, fontSize = 14.sp,
        )
        if (code != null) {
            Row(
                Modifier.fillMaxWidth().clickable { withCode = !withCode },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = withCode, onCheckedChange = { withCode = it })
                Column(Modifier.weight(1f)) {
                    Text("Ajouter le code famille")
                    Text(
                        "Pour un proche de la famille : il retrouve les histoires des enfants. Ce code ouvre aussi Points.",
                        color = Color.Gray, fontSize = 13.sp,
                    )
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Button(onClick = {
            val text = if (withCode && code != null) SHARE_TEXT + "\n\n" + familyStep(code) else SHARE_TEXT
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, "Lermine, des histoires pour les enfants")
                putExtra(Intent.EXTRA_TEXT, text)
            }
            context.startActivity(Intent.createChooser(send, "Envoyer Lermine"))
        }) { Text("Envoyer le lien") }
    }
}

private fun familyStep(code: String) =
    "Pour retrouver les histoires des enfants : mode parent, Réglages, carte « Famille », puis tape ce code famille : $code"

private val SHARE_TEXT = """
    Je te partage Lermine, une appli d'histoires et de podcasts pour enfants : sans publicité, sans compte, et les histoires se lisent même sans Internet.

    Pour l'installer sur un téléphone Android :
    1. Ouvre ce lien, le fichier se télécharge : $INSTALL_LINK
    2. Ouvre le fichier téléchargé. Si Android le demande, autorise l'installation depuis cette source.
    3. Au premier lancement, choisis un code parent à 4 chiffres. Il sert à ajouter des histoires.

    Ensuite, l'appli se met à jour toute seule depuis le mode parent.
""".trimIndent()
