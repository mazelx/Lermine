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
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaLibraryService.LibraryParams
import androidx.media3.session.MediaLibraryService.MediaLibrarySession
import androidx.media3.session.MediaSession
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import fr.famille.lermine.LermineApp
import fr.famille.lermine.MainActivity
import fr.famille.lermine.data.DownloadStatus
import fr.famille.lermine.data.Listened

/**
 * Plays validated local files only; keeps playing with the screen off.
 * Also a media library for Android Auto: the car sees, per child, only the stories
 * that are validated and downloaded (the same list as child mode).
 */
class PlaybackService : MediaLibraryService() {
    private var session: MediaLibrarySession? = null
    private val thumbs = HashMap<String, ByteArray?>()
    private val handler = Handler(Looper.getMainLooper())
    private var lastTick = 0L
    private var lastSave = 0L
    /** The child who started the loaded story. */
    private var owner = ""
    /** Really listened (or moved) since the last save. A story merely left on pause must never
     *  be saved again: its fresh date would erase the progress made on another phone. */
    private var dirty = false
    private var seenRevision = -1L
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
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    dirty = true
                } else if (savePosition(player)) {
                    // Paused: tell the other phones now, Android may freeze the app soon after.
                    app.family.requestSync(delayMs = 300)
                }
            }

            override fun onPositionDiscontinuity(
                oldPosition: Player.PositionInfo,
                newPosition: Player.PositionInfo,
                reason: Int,
            ) {
                if (reason != Player.DISCONTINUITY_REASON_SEEK) return
                val id = player.currentMediaItem?.mediaId ?: return
                // Moving to the stored position (see alignWithFamily) is not listening.
                if (newPosition.positionMs == app.positions.getFor(owner, id)) return
                dirty = true
                savePosition(player)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState == Player.STATE_ENDED) {
                    player.currentMediaItem?.mediaId?.let { app.positions.markDoneFor(owner, it) }
                    dirty = false
                    app.family.requestSync(delayMs = 300)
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
        session = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .setSessionActivity(openApp)
            .build()

        lastTick = SystemClock.elapsedRealtime()
        handler.post(ticker)
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapNotNull { resolve(it) }.toMutableList())

        /** From the car no start position comes: resume where this child stopped. */
        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            // The story being left is saved for its own child, before the new one takes over.
            savePosition(mediaSession.player)
            val resolved = mediaItems.mapNotNull { resolve(it) }
            owner = app.library.active
            val index = if (startIndex == C.INDEX_UNSET) 0 else startIndex.coerceIn(0, (resolved.size - 1).coerceAtLeast(0))
            val position = if (startPositionMs == C.TIME_UNSET) {
                resolved.getOrNull(index)?.let { app.positions.get(it.mediaId) } ?: 0L
            } else startPositionMs
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(resolved, index, position))
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(LibraryResult.ofItem(folder(ROOT, "Lermine"), params))

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
            val state = app.library.state.value
            val items: List<MediaItem> = when {
                parentId == ROOT && state.profiles.size > 1 ->
                    state.profiles.map { folder(CHILD + it.id, "${it.emoji} ${it.name}") }
                parentId == ROOT -> state.profiles.firstOrNull()?.let { listOf(it.id) }.orEmpty().flatMap { unheardThenFolder(it) }
                parentId.startsWith(CHILD) -> unheardThenFolder(parentId.removePrefix(CHILD))
                parentId.startsWith(HEARD) -> storiesOf(parentId.removePrefix(HEARD), heard = true)
                else -> emptyList()
            }
            return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(items), params))
        }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val item = resolve(MediaItem.Builder().setMediaId(mediaId).build())
            return Futures.immediateFuture(
                if (item != null) LibraryResult.ofItem(item, null) else LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE)
            )
        }
    }

    private fun folder(id: String, title: String) = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder().setTitle(title).setIsBrowsable(true).setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED).build()
        )
        .build()

    private fun unheardThenFolder(profileId: String): List<MediaItem> =
        storiesOf(profileId, heard = false) +
            (if (storiesOf(profileId, heard = true).isEmpty()) emptyList() else listOf(folder(HEARD + profileId, "Déjà écoutées")))

    /** What child mode shows for this child: validated for them and downloaded. */
    private fun storiesOf(profileId: String, heard: Boolean): List<MediaItem> {
        val state = app.library.state.value
        return state.newestFirst(profileId)
            .filter { it.status == DownloadStatus.READY && app.library.audioFileFor(it.id).exists() }
            .filter { Listened.isOver(app.positions.isDoneFor(profileId, it.id), app.positions.getFor(profileId, it.id)) == heard }
            .map { saved ->
                val feedTitle = state.feeds.firstOrNull { it.url == saved.episode.feedUrl }?.title
                MediaItem.Builder()
                    .setMediaId("$profileId$SEP${saved.id}")
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(saved.shortTitle)
                            .setArtist(feedTitle)
                            .setArtworkData(thumb(saved.id), MediaMetadata.PICTURE_TYPE_FRONT_COVER)
                            .setIsBrowsable(false).setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_PODCAST_EPISODE)
                            .build()
                    )
                    .build()
            }
    }

    /** The car can't read our files: small covers travel as bytes. */
    private fun thumb(id: String): ByteArray? = thumbs.getOrPut(id) {
        runCatching {
            val file = app.library.imageFileFor(id)
            if (!file.exists()) return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 200) sample *= 2
            val bmp = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return@runCatching null
            java.io.ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, 80, it) }.toByteArray()
        }.getOrNull()
    }

    /** Controllers only send an id; the file path is looked up here. From the car the id also names the child. */
    private fun resolve(item: MediaItem): MediaItem? {
        val episodeId = item.mediaId.substringAfter(SEP)
        val profileId = item.mediaId.substringBefore(SEP, "")
        if (profileId.isNotEmpty() && app.library.state.value.active != profileId) app.library.setActive(profileId)
        val saved = app.library.find(episodeId) ?: return null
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
            alignWithFamily(player)
            if (player.isPlaying && now - lastSave > 5_000) {
                savePosition(player)
                lastSave = now
            }
            handler.postDelayed(this, 500)
        }
    }

    private fun savePosition(player: Player): Boolean {
        val id = player.currentMediaItem?.mediaId ?: return false
        if (!dirty || player.playbackState == Player.STATE_ENDED) return false
        if (Listened.nearEnd(player.currentPosition, player.duration)) app.positions.markDoneFor(owner, id)
        else app.positions.setFor(owner, id, player.currentPosition)
        dirty = player.isPlaying
        return true
    }

    /** A paused story follows the position received from another phone. */
    private fun alignWithFamily(player: Player) {
        val revision = app.positionsRevision.value
        if (revision == seenRevision) return
        seenRevision = revision
        if (player.playWhenReady || dirty || player.playbackState != Player.STATE_READY) return
        val id = player.currentMediaItem?.mediaId ?: return
        val stored = app.positions.getFor(owner, id)
        if (stored == 0L && Listened.nearEnd(player.currentPosition, player.duration)) return
        if (kotlin.math.abs(stored - player.currentPosition) > 3_000) player.seekTo(stored)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? = session

    private companion object {
        const val ROOT = "root"
        const val CHILD = "child:"
        const val HEARD = "heard:"
        const val SEP = "/"
    }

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
