package fr.famille.lermine.playback

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import fr.famille.lermine.LermineApp
import fr.famille.lermine.MainActivity
import fr.famille.lermine.data.DownloadStatus

/** Plays validated local files only; keeps playing with the screen off. */
class PlaybackService : MediaSessionService() {
    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var lastTick = 0L
    private var lastSave = 0L
    private lateinit var app: LermineApp

    override fun onCreate() {
        super.onCreate()
        app = application as LermineApp
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_SPEECH)
                    .build(),
                true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(15_000)
            .setSeekForwardIncrementMs(15_000)
            .build()
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) = savePosition(player)

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.currentMediaItem?.mediaId?.let { app.positions.markDone(it) }
                    app.sleepTimer.onEpisodeEnded()
                    player.volume = 1f
                }
            }
        })

        val openApp = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        session = MediaSession.Builder(this, player)
            .setSessionActivity(openApp)
            .setCallback(object : MediaSession.Callback {
                override fun onAddMediaItems(
                    mediaSession: MediaSession,
                    controller: MediaSession.ControllerInfo,
                    mediaItems: MutableList<MediaItem>,
                ): ListenableFuture<MutableList<MediaItem>> =
                    Futures.immediateFuture(mediaItems.mapNotNull { resolve(it) }.toMutableList())
            })
            .build()

        lastTick = SystemClock.elapsedRealtime()
        handler.post(ticker)
    }

    /** Controllers only send an id; the file path is looked up here. */
    private fun resolve(item: MediaItem): MediaItem? {
        val saved = app.library.find(item.mediaId) ?: return null
        val audio = app.library.audioFileFor(saved.id)
        if (saved.status != DownloadStatus.READY || !audio.exists()) return null
        val image = app.library.imageFileFor(saved.id)
        val feedTitle = app.library.state.value.feeds.firstOrNull { it.url == saved.episode.feedUrl }?.title
        return MediaItem.Builder()
            .setMediaId(saved.id)
            .setUri(Uri.fromFile(audio))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(saved.shortTitle)
                    .setArtist(feedTitle)
                    .setArtworkUri(if (image.exists()) Uri.fromFile(image) else null)
                    .build()
            )
            .build()
    }

    private val ticker = object : Runnable {
        override fun run() {
            val player = session?.player ?: return
            val now = SystemClock.elapsedRealtime()
            val delta = now - lastTick
            lastTick = now
            val modeBefore = app.sleepTimer.state.value.mode
            val duration = player.duration.takeIf { it != C.TIME_UNSET } ?: 0L
            val action = app.sleepTimer.tick(delta, player.isPlaying, player.currentPosition, duration)
            if (action.pause) {
                player.pause()
                if (modeBefore == TimerMode.EndOfEpisode) player.seekTo(0)
                player.volume = 1f
                savePosition(player)
            } else if (player.volume != action.volume) {
                player.volume = action.volume
            }
            if (player.isPlaying && now - lastSave > 5_000) {
                savePosition(player)
                lastSave = now
            }
            handler.postDelayed(this, 500)
        }
    }

    private fun savePosition(player: Player) {
        val id = player.currentMediaItem?.mediaId ?: return
        if (player.playbackState == Player.STATE_ENDED) return
        app.positions.set(id, player.currentPosition)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = session?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        handler.removeCallbacks(ticker)
        session?.let {
            savePosition(it.player)
            it.player.release()
            it.release()
        }
        session = null
        super.onDestroy()
    }
}
