package kr.ai.cw.music.playback

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import kr.ai.cw.music.shared.model.Track

/** Repeat cycle order (spec section 3.2): off -> all -> one -> off. */
enum class RepeatMode { OFF, ALL, ONE }

/**
 * UI-side playback controller (spec sections 3, 6, 8.3), phase 3.
 *
 * The actual player lives in [PlaybackService] (MediaLibraryService +
 * media session) so playback survives backgrounding and the system
 * notification / lock screen can control it. This class connects with
 * a [MediaController] and exposes Compose-observable state, keeping
 * the phase 2 API (queue / currentTrack / playQueue / togglePlayPause
 * / next / previous / stop / refreshPosition) intact.
 *
 * Track fields ride along in [MediaMetadata] extras so the queue can
 * be rebuilt after the activity is recreated while the service keeps
 * playing. Stream/cover URLs carry token-auth parameters: they are
 * handed to the player/session only, never logged or persisted.
 *
 * Shuffle is the player's shuffle (current track kept, following
 * order shuffled, original order restored when turned off).
 * Playback-state restore (spec 3.2, phase 9) is [restoreQueue];
 * persistence lives in data.PlaybackStateStore.
 * TODO: smart shuffle (spec 3.2), queue reorder/removal,
 * Gapless tuning.
 * EQ/ReplayGain live in the service (AudioEffects, phase 6).
 */
class PlaybackController(context: Context) {

    private val appContext: Context = context.applicationContext
    private var controller: MediaController? = null
    private var controllerFuture: ListenableFuture<MediaController>? = null

    /** Commands issued before the controller connects, run on connect. */
    private val pendingActions = mutableListOf<(MediaController) -> Unit>()

    var queue: List<Track> by mutableStateOf(emptyList())
        private set
    var currentIndex: Int by mutableIntStateOf(-1)
        private set
    var isPlaying: Boolean by mutableStateOf(false)
        private set
    var positionMs: Long by mutableLongStateOf(0L)
        private set
    var durationMs: Long by mutableLongStateOf(0L)
        private set
    var shuffleEnabled: Boolean by mutableStateOf(false)
        private set
    var repeatMode: RepeatMode by mutableStateOf(RepeatMode.OFF)
        private set
    /** Playback speed 0.5-2x (spec section 3). */
    var playbackSpeed: Float by mutableStateOf(1f)
        private set
    /** Sleep timer end (epoch ms); 0 = no timed sleep (spec 3). */
    var sleepTimerEndsAtMs: Long by mutableLongStateOf(0L)
        private set
    /** Sleep when the current track ends (spec section 3). */
    var sleepAtTrackEnd: Boolean by mutableStateOf(false)
        private set
    /** A-B repeat points in ms; null until set (spec section 3). */
    var abStartMs: Long? by mutableStateOf(null)
        private set
    var abEndMs: Long? by mutableStateOf(null)
        private set

    val currentTrack: Track?
        get() = queue.getOrNull(currentIndex)

    /**
     * True once the MediaController has connected and the live
     * session state has been synced. State restore must wait for
     * this: before connecting, an empty local [queue] does not
     * mean the service has nothing playing.
     */
    var isConnected: Boolean by mutableStateOf(false)
        private set

    /**
     * True while the queue is a restored-but-not-yet-played state.
     * The saver skips persisting in this window: the saved copy is
     * already identical, and the player's reported position may
     * not have settled to the restored position yet.
     */
    var isRestoredPaused: Boolean by mutableStateOf(false)
        private set

    private val listener = object : Player.Listener {
        override fun onIsPlayingChanged(playing: Boolean) {
            isPlaying = playing
            if (playing) isRestoredPaused = false
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncFromPlayer()
            positionMs = 0L
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            syncFromPlayer()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            syncFromPlayer()
        }

        override fun onShuffleModeEnabledChanged(enabled: Boolean) {
            shuffleEnabled = enabled
        }

        override fun onRepeatModeChanged(mode: Int) {
            repeatMode = mode.toRepeatMode()
        }

        override fun onPlaybackParametersChanged(
            playbackParameters: androidx.media3.common.PlaybackParameters,
        ) {
            playbackSpeed = playbackParameters.speed
        }
    }

    init {
        val token = SessionToken(
            appContext,
            ComponentName(appContext, PlaybackService::class.java),
        )
        val future = MediaController.Builder(appContext, token).buildAsync()
        controllerFuture = future
        val mainExecutor = Executor { command ->
            Handler(Looper.getMainLooper()).post(command)
        }
        future.addListener(
            {
                val connected = try {
                    future.get()
                } catch (e: Exception) {
                    null
                }
                if (connected != null) {
                    controller = connected
                    connected.addListener(listener)
                    syncFromPlayer()
                    isConnected = true
                    val actions = pendingActions.toList()
                    pendingActions.clear()
                    actions.forEach { it(connected) }
                }
            },
            mainExecutor,
        )
    }

    private fun withController(action: (MediaController) -> Unit) {
        val connected = controller
        if (connected != null) {
            action(connected)
        } else {
            pendingActions += action
        }
    }

    private fun syncFromPlayer() {
        val player = controller ?: return
        // Do not clobber optimistic queue state while a play command
        // issued before connecting is still being applied.
        if (player.mediaItemCount == 0 && pendingActions.isNotEmpty()) return
        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        queue = items.map { mediaItemToTrack(it) }
        currentIndex = if (items.isEmpty()) -1 else player.currentMediaItemIndex
        isPlaying = player.isPlaying
        shuffleEnabled = player.shuffleModeEnabled
        repeatMode = player.repeatMode.toRepeatMode()
        playbackSpeed = player.playbackParameters.speed
        refreshDuration()
    }

    private fun Int.toRepeatMode(): RepeatMode = when (this) {
        Player.REPEAT_MODE_ALL -> RepeatMode.ALL
        Player.REPEAT_MODE_ONE -> RepeatMode.ONE
        else -> RepeatMode.OFF
    }

    /**
     * Replaces the queue with [tracks] and plays from [startIndex]
     * (spec 3.2: tapping a track replaces the queue with its whole
     * list, earlier tracks are kept). [streamUrl] / [coverUrl] build
     * the credential-bearing URLs per track.
     */
    fun playQueue(
        tracks: List<Track>,
        startIndex: Int,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
    ) {
        if (tracks.isEmpty()) return
        val start = startIndex.coerceIn(0, tracks.lastIndex)
        queue = tracks
        currentIndex = start
        isRestoredPaused = false
        val items = tracks.map { trackToMediaItem(it, streamUrl(it), coverUrl(it)) }
        withController { player ->
            player.setMediaItems(items, start, 0L)
            player.prepare()
            player.play()
        }
    }

    /**
     * Restores a saved queue paused (spec 3.2: relaunch / reboot /
     * crash restore the last track, position, queue, shuffle and
     * repeat, paused). Never starts playback by itself; the user
     * presses play (mini player / 이어서 듣기). Callers must only
     * call this when [isConnected] and the live queue is empty, so
     * ongoing background playback is never overwritten.
     */
    fun restoreQueue(
        tracks: List<Track>,
        startIndex: Int,
        positionMs: Long,
        shuffle: Boolean,
        repeat: RepeatMode,
        speed: Float,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
    ) {
        if (tracks.isEmpty()) return
        val start = startIndex.coerceIn(0, tracks.lastIndex)
        val startPosition = positionMs.coerceAtLeast(0L)
        queue = tracks
        currentIndex = start
        isPlaying = false
        isRestoredPaused = true
        this.positionMs = startPosition
        durationMs = tracks[start].durationSeconds?.times(1000L) ?: 0L
        shuffleEnabled = shuffle
        repeatMode = repeat
        playbackSpeed = speed.coerceIn(0.5f, 2f)
        val items = tracks.map { trackToMediaItem(it, streamUrl(it), coverUrl(it)) }
        val repeatModeValue = when (repeat) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        val targetSpeed = playbackSpeed
        withController { player ->
            player.setMediaItems(items, start, startPosition)
            player.shuffleModeEnabled = shuffle
            player.repeatMode = repeatModeValue
            player.setPlaybackSpeed(targetSpeed)
            player.prepare()
            player.pause()
        }
    }

    /** 지금 재생 (spec 3.2): replace the queue with this track only. */
    fun playNow(
        track: Track,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
    ) {
        playQueue(listOf(track), 0, streamUrl, coverUrl)
    }

    /** 다음에 재생 (spec 3.2): insert right after the current track. */
    fun playNext(
        track: Track,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
    ) {
        if (queue.isEmpty()) {
            playNow(track, streamUrl, coverUrl)
            return
        }
        val insertAt = (currentIndex + 1).coerceIn(0, queue.size)
        queue = queue.toMutableList().apply { add(insertAt, track) }
        val item = trackToMediaItem(track, streamUrl(track), coverUrl(track))
        withController { player -> player.addMediaItem(insertAt, item) }
    }

    /** 마지막에 재생 (spec 3.2): append to the end of the queue. */
    fun playLast(
        track: Track,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
    ) {
        if (queue.isEmpty()) {
            playNow(track, streamUrl, coverUrl)
            return
        }
        queue = queue + track
        val item = trackToMediaItem(track, streamUrl(track), coverUrl(track))
        withController { player -> player.addMediaItem(item) }
    }

    /** Jump to a queue position (queue screen tap). */
    fun jumpTo(index: Int) {
        isRestoredPaused = false
        if (index !in queue.indices) return
        currentIndex = index
        withController { player ->
            player.seekTo(index, 0L)
            player.play()
        }
    }

    fun seekTo(positionMs: Long) {
        isRestoredPaused = false
        val target = positionMs.coerceAtLeast(0L)
        this.positionMs = target
        withController { player -> player.seekTo(target) }
    }

    fun togglePlayPause() {
        withController { player ->
            if (player.isPlaying) player.pause() else player.play()
        }
    }

    fun next() {
        withController { player ->
            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        }
    }

    fun previous() {
        withController { player ->
            // Spec section 6: 3 seconds or more restarts the track.
            if (player.currentPosition >= 3_000L || !player.hasPreviousMediaItem()) {
                player.seekTo(0L)
            } else {
                player.seekToPreviousMediaItem()
            }
        }
    }

    /** 일반 -> 일반 셔플 toggle (spec 3.2). Smart shuffle is TODO. */
    fun toggleShuffle() {
        isRestoredPaused = false
        shuffleEnabled = !shuffleEnabled
        val target = shuffleEnabled
        withController { player -> player.shuffleModeEnabled = target }
    }

    /** 반복 끔 -> 전체 -> 한곡 -> 끔 (spec 3.2). */
    fun cycleRepeat() {
        isRestoredPaused = false
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        val target = when (repeatMode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        withController { player -> player.repeatMode = target }
    }


    /** Sets playback speed, clamped to the spec range 0.5-2x. */
    fun applyPlaybackSpeed(speed: Float) {
        val target = speed.coerceIn(0.5f, 2f)
        playbackSpeed = target
        withController { player -> player.setPlaybackSpeed(target) }
    }

    /**
     * Sleep timer (spec section 3): pause after [minutes], at the
     * current track's end, or cancel with both off. The service
     * owns the actual timer so it fires while backgrounded.
     */
    fun setSleepTimer(minutes: Int?, atTrackEnd: Boolean) {
        sleepAtTrackEnd = atTrackEnd
        sleepTimerEndsAtMs = if (minutes != null && minutes > 0) {
            System.currentTimeMillis() + minutes * 60_000L
        } else {
            0L
        }
        sendServiceCommand(PlaybackService.ACTION_SLEEP_TIMER) { intent ->
            intent.putExtra(
                PlaybackService.EXTRA_SLEEP_MINUTES,
                minutes ?: 0,
            )
            intent.putExtra(
                PlaybackService.EXTRA_SLEEP_AT_TRACK_END,
                atTrackEnd,
            )
        }
    }

    fun cancelSleepTimer() = setSleepTimer(minutes = null, atTrackEnd = false)

    /**
     * A-B repeat (spec section 3): first call sets A at the
     * current position, second sets B (must be after A, else B is
     * ignored), third clears. The service loops playback.
     */
    fun cycleAbRepeat() {
        refreshPosition()
        val start = abStartMs
        val end = abEndMs
        when {
            start == null -> {
                abStartMs = positionMs
                abEndMs = null
            }
            end == null -> {
                if (positionMs > start) {
                    abEndMs = positionMs
                    sendAbRepeat(start, positionMs)
                }
            }
            else -> clearAbRepeat()
        }
    }

    fun clearAbRepeat() {
        abStartMs = null
        abEndMs = null
        sendAbRepeat(-1L, -1L)
    }

    private fun sendAbRepeat(startMs: Long, endMs: Long) {
        sendServiceCommand(PlaybackService.ACTION_AB_REPEAT) { intent ->
            intent.putExtra(PlaybackService.EXTRA_AB_START_MS, startMs)
            intent.putExtra(PlaybackService.EXTRA_AB_END_MS, endMs)
        }
    }

    private fun sendServiceCommand(
        action: String,
        fill: (Intent) -> Unit,
    ) {
        try {
            appContext.startService(
                Intent(appContext, PlaybackService::class.java)
                    .setAction(action)
                    .also(fill),
            )
        } catch (e: Exception) {
            // Service not startable; UI state still reflects the
            // request and it can be re-issued while playing.
        }
    }

    /** Reflect a favorite toggle in the local queue copy. */
    fun updateTrackStarred(trackId: String, starred: Boolean) {
        queue = queue.map { if (it.id == trackId) it.copy(starred = starred) else it }
    }

    fun stop() {
        isRestoredPaused = false
        queue = emptyList()
        currentIndex = -1
        isPlaying = false
        positionMs = 0L
        durationMs = 0L
        withController { player ->
            player.stop()
            player.clearMediaItems()
        }
    }

    /** Called periodically by the UI while a player is visible. */
    fun refreshPosition() {
        val player = controller ?: return
        positionMs = player.currentPosition.coerceAtLeast(0L)
        refreshDuration()
    }

    private fun refreshDuration() {
        val player = controller ?: return
        val duration = player.duration
        durationMs = if (duration > 0L) duration else 0L
    }

    /**
     * Tells the service to re-read persisted EQ/ReplayGain settings
     * and apply them to current playback immediately (spec 3.1).
     * Settings are persisted by the caller before this call; the
     * service also re-reads them on every track transition.
     */
    fun applyAudioSettings() {
        try {
            appContext.startService(
                Intent(appContext, PlaybackService::class.java)
                    .setAction(PlaybackService.ACTION_APPLY_AUDIO),
            )
        } catch (e: Exception) {
            // Service not startable right now; settings still apply
            // from the next track transition / service start.
        }
    }

    fun release() {
        isConnected = false
        controller?.removeListener(listener)
        controllerFuture?.let { MediaController.releaseFuture(it) }
        controller = null
        controllerFuture = null
        pendingActions.clear()
    }
}

/** Builds a playable item; extras carry the full track (incl. ReplayGain). */
internal fun trackToMediaItem(
track: Track,
streamUrl: String,
coverUrl: String?,
): MediaItem {
with(track) {
    val extras = Bundle().apply {
        putString(TrackExtras.KEY_ID, id)
        putString(TrackExtras.KEY_TITLE, title)
        putString(TrackExtras.KEY_ARTIST, artist)
        putString(TrackExtras.KEY_ALBUM_ARTIST, albumArtist)
        putString(TrackExtras.KEY_ALBUM, album)
        putString(TrackExtras.KEY_ALBUM_ID, albumId)
        putLong(TrackExtras.KEY_DURATION_SECONDS, durationSeconds ?: -1L)
        putInt(TrackExtras.KEY_TRACK_NUMBER, trackNumber ?: -1)
        putString(TrackExtras.KEY_COVER_ART_ID, coverArtId)
        putBoolean(TrackExtras.KEY_STARRED, starred)
        putDouble(TrackExtras.KEY_RG_TRACK, replayGainTrackDb ?: Double.NaN)
        putDouble(TrackExtras.KEY_RG_ALBUM, replayGainAlbumDb ?: Double.NaN)
        putDouble(TrackExtras.KEY_RG_TRACK_PEAK, replayGainTrackPeak ?: Double.NaN)
        putDouble(TrackExtras.KEY_RG_ALBUM_PEAK, replayGainAlbumPeak ?: Double.NaN)
    }
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumTitle(album)
        .apply { coverUrl?.let { setArtworkUri(Uri.parse(it)) } }
        .setExtras(extras)
        .build()
    val builder = MediaItem.Builder()
        .setMediaId(id)
        .setUri(streamUrl)
        .setMediaMetadata(metadata)
    // Stable cache key (spec 9.4): stream URLs carry a fresh auth
    // salt per play, so keying by URL would never hit the cache.
    // Host + track + quality keeps servers/qualities apart; local
    // downloads (file/content) get no key and bypass the cache.
    val uri = Uri.parse(streamUrl)
    if (uri.scheme == "http" || uri.scheme == "https") {
        val quality = uri.getQueryParameter("maxBitRate") ?: "raw"
        builder.setCustomCacheKey("${uri.host}:$id:$quality")
    }
    return builder.build()
    }
}

/** Rebuilds a track from item extras (queue restore / effects). */
internal fun mediaItemToTrack(item: MediaItem): Track {
    val metadata = item.mediaMetadata
    val extras = metadata.extras
    val duration = extras?.getLong(TrackExtras.KEY_DURATION_SECONDS, -1L) ?: -1L
    val number = extras?.getInt(TrackExtras.KEY_TRACK_NUMBER, -1) ?: -1
    return Track(
        id = extras?.getString(TrackExtras.KEY_ID) ?: item.mediaId,
        title = extras?.getString(TrackExtras.KEY_TITLE)
            ?: metadata.title?.toString()
            ?: "",
        artist = extras?.getString(TrackExtras.KEY_ARTIST)
            ?: metadata.artist?.toString(),
        albumArtist = extras?.getString(TrackExtras.KEY_ALBUM_ARTIST),
        album = extras?.getString(TrackExtras.KEY_ALBUM)
            ?: metadata.albumTitle?.toString(),
        albumId = extras?.getString(TrackExtras.KEY_ALBUM_ID),
        durationSeconds = if (duration >= 0L) duration else null,
        trackNumber = if (number >= 0) number else null,
        coverArtId = extras?.getString(TrackExtras.KEY_COVER_ART_ID),
        starred = extras?.getBoolean(TrackExtras.KEY_STARRED, false) ?: false,
        replayGainTrackDb = extras?.getDouble(TrackExtras.KEY_RG_TRACK)
            ?.takeUnless { it.isNaN() },
        replayGainAlbumDb = extras?.getDouble(TrackExtras.KEY_RG_ALBUM)
            ?.takeUnless { it.isNaN() },
        replayGainTrackPeak = extras?.getDouble(TrackExtras.KEY_RG_TRACK_PEAK)
            ?.takeUnless { it.isNaN() },
        replayGainAlbumPeak = extras?.getDouble(TrackExtras.KEY_RG_ALBUM_PEAK)
            ?.takeUnless { it.isNaN() },
    )
}

/** MediaMetadata extras keys carrying track fields through the session. */
internal object TrackExtras {
    const val KEY_ID = "kr.ai.cw.music.ID"
    const val KEY_TITLE = "kr.ai.cw.music.TITLE"
    const val KEY_ARTIST = "kr.ai.cw.music.ARTIST"
    const val KEY_ALBUM_ARTIST = "kr.ai.cw.music.ALBUM_ARTIST"
    const val KEY_ALBUM = "kr.ai.cw.music.ALBUM"
    const val KEY_ALBUM_ID = "kr.ai.cw.music.ALBUM_ID"
    const val KEY_DURATION_SECONDS = "kr.ai.cw.music.DURATION_SECONDS"
    const val KEY_TRACK_NUMBER = "kr.ai.cw.music.TRACK_NUMBER"
    const val KEY_COVER_ART_ID = "kr.ai.cw.music.COVER_ART_ID"
    const val KEY_STARRED = "kr.ai.cw.music.STARRED"
    const val KEY_RG_TRACK = "kr.ai.cw.music.RG_TRACK_DB"
    const val KEY_RG_ALBUM = "kr.ai.cw.music.RG_ALBUM_DB"
    const val KEY_RG_TRACK_PEAK = "kr.ai.cw.music.RG_TRACK_PEAK"
    const val KEY_RG_ALBUM_PEAK = "kr.ai.cw.music.RG_ALBUM_PEAK"
}
