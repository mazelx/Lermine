package fr.famille.lermine

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import fr.famille.lermine.playback.PlayerConnection
import fr.famille.lermine.ui.ChildScreen
import fr.famille.lermine.ui.EpisodesScreen
import fr.famille.lermine.ui.LermineTheme
import fr.famille.lermine.ui.Night
import fr.famille.lermine.ui.ParentScreen
import fr.famille.lermine.ui.ParentTab
import fr.famille.lermine.ui.PinEntryScreen
import fr.famille.lermine.ui.PinSetupScreen

class MainActivity : ComponentActivity() {
    private lateinit var connection: PlayerConnection

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as LermineApp
        connection = PlayerConnection(this, app.positions) { app.family.freshen() }
        setContent {
            LermineTheme {
                var night by remember { mutableStateOf(false) }
                val view = LocalView.current
                LaunchedEffect(night) {
                    WindowCompat.getInsetsController(window, view).apply {
                        isAppearanceLightStatusBars = !night
                        isAppearanceLightNavigationBars = !night
                    }
                }
                Surface(Modifier.fillMaxSize(), color = if (night) Night else MaterialTheme.colorScheme.background) {
                    Root(app, connection, Modifier.safeDrawingPadding(), onNightChange = { night = it })
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        connection.connect()
    }

    override fun onStop() {
        connection.disconnect()
        super.onStop()
    }
}

private const val CHILD = "child"
private const val PIN_SETUP = "pin-setup"
private const val PIN_CHANGE = "pin-change"
private const val PIN_ENTRY = "pin-entry"
private const val PARENT = "parent"
private const val FEED_PREFIX = "feed:"
private const val ALL_FEEDS = "feed:*"

/** Parent screens lock again if the app stayed in the background this long. */
private const val PARENT_TIMEOUT_MS = 2 * 60_000L

@Composable
private fun Root(
    app: LermineApp,
    connection: PlayerConnection,
    modifier: Modifier,
    onNightChange: (Boolean) -> Unit,
) {
    var screen by rememberSaveable { mutableStateOf(if (app.pins.hasPin()) CHILD else PIN_SETUP) }
    var backgroundSince by remember { mutableLongStateOf(0L) }
    var parentTab by rememberSaveable { mutableStateOf(ParentTab.TONIGHT) }
    // With several children, the child screen first asks who is listening.
    var childChosen by rememberSaveable { mutableStateOf(false) }

    val lifecycleOwner = LocalLifecycleOwner.current
    // Update check when the app comes to the screen (at most once an hour, see AppUpdater).
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { app.updater.checkIfStale() }
    }
    // Family sync while the app is on screen: at once, then every 30 s.
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                app.family.syncNow()
                delay(30_000)
            }
        }
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> {
                    backgroundSince = SystemClock.elapsedRealtime()
                    app.family.requestSync(delayMs = 0)
                }
                Lifecycle.Event.ON_START -> {
                    val away = backgroundSince > 0 && SystemClock.elapsedRealtime() - backgroundSince > PARENT_TIMEOUT_MS
                    if (away && screen != CHILD && screen != PIN_SETUP) screen = CHILD
                    if (away) childChosen = false
                    backgroundSince = 0
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val current = screen
    BackHandler(enabled = current != CHILD && current != PIN_SETUP) {
        screen = when {
            current.startsWith(FEED_PREFIX) -> PARENT
            current == PIN_CHANGE -> PARENT
            else -> CHILD
        }
    }

    Box(modifier) {
        when {
            current == PIN_SETUP -> PinSetupScreen(app.pins, firstLaunch = true, onDone = { screen = CHILD }, onCancel = null)
            current == PIN_CHANGE -> PinSetupScreen(app.pins, firstLaunch = false, onDone = { screen = PARENT }, onCancel = { screen = PARENT })
            current == PIN_ENTRY -> PinEntryScreen(app.pins, onSuccess = { parentTab = ParentTab.TONIGHT; screen = PARENT }, onCancel = { screen = CHILD })
            current == PARENT -> ParentScreen(
                app, connection,
                tab = parentTab,
                onTabChange = { parentTab = it },
                onBack = { screen = CHILD },
                onOpenFeed = { url -> screen = if (url == null) ALL_FEEDS else FEED_PREFIX + url },
                onChangePin = { screen = PIN_CHANGE },
            )
            current.startsWith(FEED_PREFIX) -> EpisodesScreen(
                app, connection,
                feedUrl = if (current == ALL_FEEDS) null else current.removePrefix(FEED_PREFIX),
                onBack = { screen = PARENT },
            )
            else -> ChildScreen(
                app, connection,
                chosen = childChosen,
                onChosen = { childChosen = it },
                onParent = { screen = PIN_ENTRY },
                onNightChange = onNightChange,
            )
        }
    }
}
