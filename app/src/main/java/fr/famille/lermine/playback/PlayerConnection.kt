package fr.famille.lermine.playback

import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import fr.famille.lermine.data.Listened
import fr.famille.lermine.data.PositionStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlin.math.abs

data class PlayerUi(
    val mediaId: String? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
)

/** The activity's link to [PlaybackService]; connected between onStart and onStop. */
class PlayerConnection(
    private val context: Context,
    private val positions: PositionStore,
    /** Gets the family's latest positions before a story starts (short, bounded wait). */
    private val freshen: suspend () -> Unit = {},
) {
    private val scope = MainScope()
    private var starting: Job? = null
    private var future: ListenableFuture<MediaController>? = null
    private var controller: MediaController? = null
    private val handler = Handler(Looper.getMainLooper())

    private val _ui = MutableStateFlow(PlayerUi())
    val ui: StateFlow<PlayerUi> = _ui

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = refresh()
    }

    private val poller = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 500)
        }
    }

    fun connect() {
        if (future != null) return
        val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
        val f = MediaController.Builder(context, token).buildAsync()
        future = f
        f.addListener({
            if (future !== f) return@addListener
            controller = runCatching { f.get() }.getOrNull()
            controller?.addListener(listener)
            refresh()
        }, ContextCompat.getMainExecutor(context))
        handler.post(poller)
    }

    fun disconnect() {
        starting?.cancel()
        handler.removeCallbacks(poller)
        controller?.removeListener(listener)
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
    }

    private fun refresh() {
        val c = controller ?: return
        _ui.value = PlayerUi(
            mediaId = c.currentMediaItem?.mediaId,
            playing = c.playWhenReady && c.playbackState != Player.STATE_ENDED && c.playbackState != Player.STATE_IDLE,
            positionMs = c.currentPosition.coerceAtLeast(0),
            durationMs = c.duration.takeIf { it != C.TIME_UNSET } ?: 0L,
        )
    }

    fun play(id: String) {
        starting?.cancel()
        starting = scope.launch {
            freshen()
            start(id)
        }
    }

    /** The service saves the story being left; here we only pick where to start. */
    private fun start(id: String) {
        val c = controller ?: return
        if (c.currentMediaItem?.mediaId == id && c.playbackState != Player.STATE_IDLE) {
            resume(c, id, fromList = true)
            return
        }
        c.setMediaItem(MediaItem.Builder().setMediaId(id).build(), positions.get(id))
        c.prepare()
        c.play()
        refresh()
    }

    /** Another phone may have moved the story forward since it was paused here. */
    private fun resume(c: MediaController, id: String, fromList: Boolean = false) {
        if (!c.playWhenReady || c.playbackState == Player.STATE_ENDED) {
            val saved = positions.get(id)
            // Paused in the last moments: saved as listened (0), but "play" still finishes the story.
            val finishing = !fromList && saved == 0L && Listened.nearEnd(c.currentPosition, c.duration)
            if (c.playbackState == Player.STATE_ENDED || (!finishing && abs(saved - c.currentPosition) > 3_000)) c.seekTo(saved)
        }
        if (c.playbackState == Player.STATE_IDLE) c.prepare()
        c.play()
        refresh()
    }

    fun togglePlay() {
        val c = controller ?: return
        starting?.cancel()
        if (c.playWhenReady && c.playbackState != Player.STATE_ENDED) {
            c.pause()
            refresh()
            return
        }
        starting = scope.launch {
            freshen()
            val now = controller ?: return@launch
            now.currentMediaItem?.mediaId?.let { resume(now, it) }
        }
    }

    fun seekBy(deltaMs: Long) {
        val c = controller ?: return
        var target = (c.currentPosition + deltaMs).coerceAtLeast(0)
        val d = c.duration
        if (d != C.TIME_UNSET) target = target.coerceAtMost((d - 1_000).coerceAtLeast(0))
        c.seekTo(target)
        refresh()
    }

    /** Stops (the service saves the position); used before another child takes the phone. */
    fun stop() {
        starting?.cancel()
        val c = controller ?: return
        c.stop()
        c.clearMediaItems()
        refresh()
    }

    fun stopIfCurrent(id: String) {
        val c = controller ?: return
        if (c.currentMediaItem?.mediaId == id) {
            c.stop()
            c.clearMediaItems()
            refresh()
        }
    }
}
