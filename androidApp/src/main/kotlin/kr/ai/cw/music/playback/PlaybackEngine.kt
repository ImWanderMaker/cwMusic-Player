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
import androidx.media3.common.Tracks
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.util.concurrent.Executor
import kr.ai.cw.music.data.SettingsStore
import kr.ai.cw.music.shared.model.Track

/**
 * Actual decoder input format of the current source (spec 3.1:
 * show the confirmed codec/bit depth/sample rate or bitrate,
 * never the selected setting as if it were measured).
 */
data class ActualAudioFormat(
    val mimeType: String?,
    val codecs: String?,
    val bitrateBps: Int?,
    val sampleRateHz: Int?,
    val channelCount: Int?,
    /** True when the source is a local download file. */
    val isLocal: Boolean,
)

/** Repeat cycle order (spec section 3.2): off -> all -> one -> off. */
enum class RepeatMode { OFF, ALL, ONE }

/**
 * Shuffle cycle order (spec section 3.2, phase 10):
 * off -> normal shuffle -> smart shuffle -> off.
 */
enum class ShuffleMode { OFF, NORMAL, SMART }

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
 * Normal shuffle is the player's shuffle (current track kept,
 * following order shuffled). Smart shuffle (phase 10) physically
 * reorders the upcoming items with data.smartShuffleOrder;
 * turning shuffle off restores the order captured when shuffle
 * was first enabled. Queue editing (remove / move / clear) and
 * auto-selected appends (spec 3.2) live here too.
 * Playback-state restore (spec 3.2, phase 9) is [restoreQueue];
 * persistence lives in data.PlaybackStateStore.
 * Gapless is the player's native behaviour (no crossfade).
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
    private val listenClock = kr.ai.cw.music.shared.model.ListenClock {
        android.os.SystemClock.elapsedRealtime()
    }
    var playSequence by mutableLongStateOf(0L)
        private set

    fun claimListen(sequence: Long, duration: Long): Boolean =
        sequence == playSequence && listenClock.claim(duration)

    var isBuffering: Boolean by mutableStateOf(false)
        private set
    var isPlaying: Boolean by mutableStateOf(false)
        private set

    private fun updatePlaying(active: Boolean) {
        listenClock.setPlaying(active)
        isPlaying = active
    }

    /** True when the queue played to its end (spec 3.2). */
    var isEnded: Boolean by mutableStateOf(false)
        private set
    var positionMs: Long by mutableLongStateOf(0L)
        private set
    var durationMs: Long by mutableLongStateOf(0L)
        private set
    var shuffleEnabled: Boolean by mutableStateOf(false)
        private set
    var shuffleMode: ShuffleMode by mutableStateOf(ShuffleMode.OFF)
        private set
    /** Queue entries added by auto-selection (spec 3.2: 추천곡 구분). */
    var autoSelectedIds: Set<String> by mutableStateOf(emptySet())
        private set
    /** Last play start per track id, for smart shuffle (spec 3.2). */
    private val lastPlayedAtMs = mutableMapOf<String, Long>()
    /** Queue order captured when shuffle was enabled, for restore. */
    private var preShuffleOrder: List<String>? = null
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
    /** Actual format of the playing source (spec 3.1). */
    var actualFormat: ActualAudioFormat? by mutableStateOf(null)
        private set
    /** Player volume 0-1 for the full-player slider (UI-01). */
    var volume: Float by mutableStateOf(
        try {
            SettingsStore(appContext).userVolume
        } catch (e: Exception) {
            1f
        },
    )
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
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            isBuffering = playWhenReady && controller?.playbackState == Player.STATE_BUFFERING
        }

        override fun onIsPlayingChanged(playing: Boolean) {
            updatePlaying(playing)
            if (playing) {
                isRestoredPaused = false
                currentTrack?.let {
                    lastPlayedAtMs[it.id] = System.currentTimeMillis()
                }
            }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            syncFromPlayer()
            playSequence++
            listenClock.reset(isPlaying)
            positionMs = 0L
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            isEnded = playbackState == Player.STATE_ENDED
            syncFromPlayer()
        }

        override fun onTimelineChanged(timeline: Timeline, reason: Int) {
            syncFromPlayer()
        }

        override fun onShuffleModeEnabledChanged(enabled: Boolean) {
            // Player shuffle only drives NORMAL mode; SMART keeps
            // the player shuffle off and reorders items itself.
            if (shuffleMode != ShuffleMode.SMART) {
                shuffleEnabled = enabled
                shuffleMode =
                    if (enabled) ShuffleMode.NORMAL else ShuffleMode.OFF
            }
        }

        override fun onRepeatModeChanged(mode: Int) {
            repeatMode = mode.toRepeatMode()
        }

        override fun onTracksChanged(tracks: Tracks) {
            refreshActualFormat()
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
        isBuffering = player.playWhenReady && player.playbackState == Player.STATE_BUFFERING
        // Do not clobber optimistic queue state while a play command
        // issued before connecting is still being applied.
        if (player.mediaItemCount == 0 && pendingActions.isNotEmpty()) return
        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        queue = items.map { mediaItemToTrack(it) }
        currentIndex = if (items.isEmpty()) -1 else player.currentMediaItemIndex
        updatePlaying(player.isPlaying)
        if (shuffleMode != ShuffleMode.SMART) {
            shuffleEnabled = player.shuffleModeEnabled
            shuffleMode = if (shuffleEnabled) {
                ShuffleMode.NORMAL
            } else {
                ShuffleMode.OFF
            }
        }
        repeatMode = player.repeatMode.toRepeatMode()
        playbackSpeed = player.playbackParameters.speed
        refreshActualFormat()
        refreshDuration()
    }

    /** Reads the selected audio track format from the player. */
    private fun refreshActualFormat() {
        val player = controller ?: return
        val uri = player.currentMediaItem?.localConfiguration?.uri
        val isLocal = uri?.scheme == "file" || uri?.scheme == "content"
        var found: ActualAudioFormat? = null
        for (group in player.currentTracks.groups) {
            if (!group.isSelected) continue
            for (i in 0 until group.length) {
                if (!group.isTrackSelected(i)) continue
                val format = group.getTrackFormat(i)
                if (format.sampleMimeType?.startsWith("audio/") == true ||
                    format.channelCount > 0
                ) {
                    found = ActualAudioFormat(
                        mimeType = format.sampleMimeType,
                        codecs = format.codecs,
                        bitrateBps = format.bitrate
                            .takeIf { it > 0 },
                        sampleRateHz = format.sampleRate
                            .takeIf { it > 0 },
                        channelCount = format.channelCount
                            .takeIf { it > 0 },
                        isLocal = isLocal,
                    )
                }
            }
        }
        actualFormat = found ?: if (player.currentMediaItem != null) {
            ActualAudioFormat(null, null, null, null, null, isLocal)
        } else {
            null
        }
    }

    /**
     * Replaces every queue source (quality change, spec 3.1):
     * the current track resumes at the same position with the
     * new source; play/pause intent is preserved.
     */
    fun replaceQueueSources(
        tracks: List<Track>,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
        shouldReplace: (Int, Track) -> Boolean = { _, _ -> true },
    ) {
        if (tracks.isEmpty() || tracks.size != queue.size) return
        val items = tracks.map {
            trackToMediaItem(it, streamUrl(it), coverUrl(it))
        }
        withController { player ->
            if (player.mediaItemCount != items.size) return@withController
            val index = player.currentMediaItemIndex
            val position = player.currentPosition.coerceAtLeast(0L)
            val wasPlaying = player.playWhenReady
            var replacedCurrent = false
            items.forEachIndexed { i, item ->
                if (shouldReplace(i, tracks[i])) {
                    player.replaceMediaItem(i, item)
                    if (i == index) replacedCurrent = true
                }
            }
            if (replacedCurrent) {
                player.prepare()
                player.seekTo(index, position)
                if (wasPlaying) player.play() else player.pause()
                positionMs = position
            }
        }
    }

    /** Explicit pause (roaming block, mini-player close). */
    fun pause() {
        withController { player -> player.pause() }
    }

    /** Full-player volume slider (spec UI-01), 0-1. */
    fun applyVolume(value: Float) {
        val target = value.coerceIn(0f, 1f)
        volume = target
        try {
            SettingsStore(appContext).userVolume = target
        } catch (e: Exception) {
            // Volume still applies for this session.
        }
        withController { player -> player.volume = target }
        // Re-run the gain stage so EQ/ReplayGain attenuation and
        // the user volume compose instead of overwriting.
        applyAudioSettings()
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
        autoSelectedIds = emptySet()
        preShuffleOrder = null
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
        updatePlaying(false)
        isRestoredPaused = true
        this.positionMs = startPosition
        durationMs = tracks[start].durationSeconds?.times(1000L) ?: 0L
        shuffleEnabled = shuffle
        shuffleMode = if (shuffle) ShuffleMode.NORMAL else ShuffleMode.OFF
        autoSelectedIds = emptySet()
        preShuffleOrder = null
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
            if (player.playbackState == Player.STATE_IDLE) player.prepare()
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
            if (player.isPlaying || isBuffering) player.pause() else {
                if (player.playbackState == Player.STATE_IDLE) player.prepare()
                player.play()
            }
        }
    }

    fun nextTrackForCover(): Track? {
        val player = controller ?: return null
        return queue.getOrNull(player.nextMediaItemIndex)
    }

    fun next() {
        withController { player ->
            if (player.hasNextMediaItem()) player.seekToNextMediaItem()
        }
    }

    fun previous() {
        val always = try {
            SettingsStore(appContext).previousAlways
        } catch (e: Exception) {
            false
        }
        withController { player ->
            // Spec section 6: 3 seconds or more restarts the
            // track, unless "always previous" is set.
            if (!always &&
                (player.currentPosition >= 3_000L ||
                    !player.hasPreviousMediaItem())
            ) {
                player.seekTo(0L)
            } else if (player.hasPreviousMediaItem()) {
                player.seekToPreviousMediaItem()
            } else {
                player.seekTo(0L)
            }
        }
    }

    /**
     * Shuffle cycle (spec 3.2, phase 10): off -> normal -> smart
     * -> off. The current track is always kept. Smart shuffle
     * reorders only the upcoming items (no outside tracks, no
     * duplicates in one cycle); turning off restores the order
     * captured when shuffle was first enabled, with tracks added
     * meanwhile kept at the end.
     */
    fun toggleShuffle() {
        isRestoredPaused = false
        when (shuffleMode) {
            ShuffleMode.OFF -> {
                preShuffleOrder = null
                shuffleMode = ShuffleMode.NORMAL
                shuffleEnabled = true
                withController { player -> player.shuffleModeEnabled = true }
            }
            ShuffleMode.NORMAL -> {
                shuffleMode = ShuffleMode.SMART
                shuffleEnabled = true
                val upcoming = queue.drop(currentIndex + 1)
                preShuffleOrder = upcoming.map { it.id }
                val ordered = kr.ai.cw.music.data.smartShuffleOrder(
                    upcoming = upcoming,
                    current = currentTrack,
                    lastPlayedAtMs = lastPlayedAtMs,
                    nowMs = System.currentTimeMillis(),
                )
                withController { player ->
                    player.shuffleModeEnabled = false
                }
                reorderUpcoming(ordered.map { it.id })
            }
            ShuffleMode.SMART -> {
                shuffleMode = ShuffleMode.OFF
                shuffleEnabled = false
                val original = preShuffleOrder.orEmpty()
                preShuffleOrder = null
                val upcomingIds = queue.drop(currentIndex + 1).map { it.id }
                val restored = restoreUpcomingOrder(original, upcomingIds)
                reorderUpcoming(restored)
            }
        }
    }

    /** Moves upcoming items so their ids follow [targetIds]. */
    private fun reorderUpcoming(targetIds: List<String>) {
        val start = currentIndex + 1
        if (start >= queue.size || targetIds.isEmpty()) return
        val pending = queue.drop(start)
        val order = queuePermutation(pending.map { it.id }, targetIds)
        if (order.indices.all { order[it] == it }) return
        val before = queue
        queue = before.take(start) + order.map { pending[it] }
        withController { player ->
            if (player.mediaItemCount != before.size || player.currentMediaItemIndex != start - 1) {
                syncFromPlayer()
                return@withController
            }
            val items = order.map { player.getMediaItemAt(start + it) }
            player.replaceMediaItems(start, before.size, items)
        }
    }

    // Keep the original media items in memory only for the lifetime of the undo action.
    internal fun captureQueue(): (() -> Unit)? {
        val player = controller ?: return null
        val index = player.currentMediaItemIndex
        if (index !in queue.indices || player.mediaItemCount != queue.size) return null
        val items = queue.indices.map { player.getMediaItemAt(it) }
        val position = player.currentPosition.coerceAtLeast(0L)
        val playing = player.playWhenReady
        val selected = autoSelectedIds
        val mode = shuffleMode
        val order = preShuffleOrder
        return undo@{
            if (controller !== player) return@undo
            val current = player.currentMediaItemIndex
            val sameTrack = current in 0 until player.mediaItemCount &&
                player.currentMediaItem?.mediaId == items[index].mediaId
            if (sameTrack) {
                // Leave the active media item and its decoder untouched.
                player.replaceMediaItems(current + 1, player.mediaItemCount, items.drop(index + 1))
                player.replaceMediaItems(0, current, items.take(index))
            } else {
                player.setMediaItems(items, index, position)
                player.prepare()
                player.playWhenReady = playing
            }
            player.shuffleModeEnabled = mode == ShuffleMode.NORMAL
            shuffleMode = mode
            shuffleEnabled = mode != ShuffleMode.OFF
            preShuffleOrder = order
            autoSelectedIds = selected
            syncFromPlayer()
        }
    }

    /** Removes one queue entry (spec UI-07, phase 10). */
    fun removeFromQueue(index: Int) {
        if (index !in queue.indices) return
        isRestoredPaused = false
        if (queue.size == 1) {
            stop()
            return
        }
        val removed = queue[index]
        queue = queue.toMutableList().apply { removeAt(index) }
        if (queue.none { it.id == removed.id }) autoSelectedIds = autoSelectedIds - removed.id
        currentIndex = when {
            index < currentIndex -> currentIndex - 1
            index == currentIndex && currentIndex > queue.lastIndex ->
                queue.lastIndex
            else -> currentIndex
        }
        withController { player -> player.removeMediaItem(index) }
    }

    /**
     * Moves one queue entry by [delta] positions (up/down
     * buttons; drag uses [moveInQueueTo]). No-op at the edges.
     */
    fun moveInQueue(index: Int, delta: Int) {
        moveInQueueTo(index, index + delta)
    }

    /** Clears the whole queue and stops playback (spec UI-07). */
    fun clearQueue() {
        stop()
    }

    /**
     * Appends auto-selected tracks (spec 3.2, phase 10), marked
     * in [autoSelectedIds] so the queue screen can distinguish
     * 추천곡 from user-queued tracks. Manually queued tracks are
     * always inserted before these (playNext/playLast semantics
     * are unchanged; auto tracks only ever append at the end).
     */
    fun appendAutoSelected(
        tracks: List<Track>,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
    ) {
        val fresh = tracks.filter { candidate ->
            queue.none { it.id == candidate.id }
        }
        if (fresh.isEmpty()) return
        queue = queue + fresh
        autoSelectedIds = autoSelectedIds + fresh.map { it.id }
        val items = fresh.map {
            trackToMediaItem(it, streamUrl(it), coverUrl(it))
        }
        withController { player -> player.addMediaItems(items) }
    }

    /** Sets repeat directly (settings default, spec 9.1-3). */
    fun applyRepeatMode(mode: RepeatMode) {
        repeatMode = mode
        val target = when (mode) {
            RepeatMode.OFF -> Player.REPEAT_MODE_OFF
            RepeatMode.ALL -> Player.REPEAT_MODE_ALL
            RepeatMode.ONE -> Player.REPEAT_MODE_ONE
        }
        withController { player -> player.repeatMode = target }
    }

    /** Sets shuffle directly via the normal cycle (spec 9.1-3). */
    fun applyShuffleMode(mode: ShuffleMode) {
        var guard = 0
        while (shuffleMode != mode && guard < 3) {
            toggleShuffle()
            guard++
        }
    }

    /**
     * Moves one queue entry to an absolute position (drag
     * reorder, spec UI-07), keeping the current track current.
     */
    fun moveInQueueTo(from: Int, to: Int) {
        if (from !in queue.indices || to !in queue.indices ||
            from == to
        ) {
            return
        }
        isRestoredPaused = false
        // Follow the actual queue entry, including when identical IDs cross.
        queue = queue.toMutableList().apply {
            add(to, removeAt(from))
        }
        currentIndex = when {
            currentIndex == from -> to
            from < currentIndex && currentIndex <= to -> currentIndex - 1
            to <= currentIndex && currentIndex < from -> currentIndex + 1
            else -> currentIndex
        }
        withController { player -> player.moveMediaItem(from, to) }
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

    /** 원격 명령으로 구간 반복을 직접 설정한다. */
    fun setAbRepeat(startMs: Long, endMs: Long) {
        abStartMs = startMs
        abEndMs = endMs
        sendAbRepeat(startMs, endMs)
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

    /** Reflect a rating change in the local queue copy (spec 7). */
    fun updateTrackRating(trackId: String, rating: Int?) {
        queue = queue.map {
            if (it.id == trackId) it.copy(rating = rating) else it
        }
    }

    /**
     * Inserts several tracks as user-added queue entries (spec
     * 3.2): right after the current track, or at the end, keeping
     * the given order. Direct additions play before auto-selected
     * recommendations appended later.
     */
    fun insertTracks(
        tracks: List<Track>,
        afterCurrent: Boolean,
        streamUrl: (Track) -> String,
        coverUrl: (Track) -> String? = { null },
    ) {
        if (tracks.isEmpty()) return
        if (queue.isEmpty()) {
            playQueue(tracks, 0, streamUrl, coverUrl)
            return
        }
        val insertAt = if (afterCurrent) {
            (currentIndex + 1).coerceIn(0, queue.size)
        } else {
            queue.size
        }
        queue = queue.toMutableList().apply {
            addAll(insertAt, tracks)
        }
        val items = tracks.map {
            trackToMediaItem(it, streamUrl(it), coverUrl(it))
        }
        withController { player ->
            player.addMediaItems(insertAt, items)
        }
    }

    /** Removes several queue entries by index (spec UI-07). */
    fun removeFromQueue(indexes: Set<Int>) {
        if (indexes.isEmpty()) return
        isRestoredPaused = false
        val removedCurrent = currentIndex in indexes
        val kept = queue.filterIndexed { index, _ -> index !in indexes }
        val newIndex = when {
            kept.isEmpty() -> -1
            removedCurrent -> (currentIndex - indexes.count { it < currentIndex }).coerceAtMost(kept.lastIndex)
            else -> currentIndex - indexes.count { it < currentIndex }
        }
        if (kept.isEmpty()) {
            stop()
            return
        }
        queue = kept
        autoSelectedIds = autoSelectedIds.intersect(kept.mapTo(mutableSetOf()) { it.id })
        currentIndex = newIndex
        withController { player ->
            // Remove from the back so earlier indexes stay valid.
            indexes.sortedDescending().forEach { index ->
                if (index in 0 until player.mediaItemCount) {
                    player.removeMediaItem(index)
                }
            }
        }
    }

    fun stop() {
        isRestoredPaused = false
        autoSelectedIds = emptySet()
        preShuffleOrder = null
        shuffleMode = ShuffleMode.OFF
        shuffleEnabled = false
        queue = emptyList()
        currentIndex = -1
        updatePlaying(false)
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
        durationMs = resolvedDurationMs(player.duration, currentTrack?.durationSeconds)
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
        putInt(TrackExtras.KEY_DISC_NUMBER, discNumber ?: -1)
        putString(TrackExtras.KEY_COVER_ART_ID, coverArtId)
        putBoolean(TrackExtras.KEY_STARRED, starred)
        putInt(TrackExtras.KEY_RATING, rating ?: 0)
        putString(TrackExtras.KEY_SUFFIX, suffix)
        putInt(TrackExtras.KEY_BIT_RATE, bitRateKbps ?: -1)
        putLong(TrackExtras.KEY_SIZE_BYTES, sizeBytes ?: -1L)
        putInt(TrackExtras.KEY_SAMPLING_RATE, samplingRateHz ?: -1)
        putInt(TrackExtras.KEY_BIT_DEPTH, bitDepth ?: -1)
        putString(TrackExtras.KEY_ARTIST_ID, artistId)
        putString(TrackExtras.KEY_GENRE, genre)
        putInt(TrackExtras.KEY_YEAR, year ?: -1)
        putInt(TrackExtras.KEY_PLAY_COUNT, playCount ?: -1)
        putDouble(TrackExtras.KEY_RG_TRACK, replayGainTrackDb ?: Double.NaN)
        putDouble(TrackExtras.KEY_RG_ALBUM, replayGainAlbumDb ?: Double.NaN)
        putDouble(TrackExtras.KEY_RG_TRACK_PEAK, replayGainTrackPeak ?: Double.NaN)
        putDouble(TrackExtras.KEY_RG_ALBUM_PEAK, replayGainAlbumPeak ?: Double.NaN)
    }
    val metadata = MediaMetadata.Builder()
        .setTitle(title)
        .setArtist(artist)
        .setAlbumArtist(albumArtist)
        .setAlbumTitle(album)
        .setGenre(genre)
        .apply {
            trackNumber?.let { setTrackNumber(it) }
            discNumber?.let { setDiscNumber(it) }
            year?.let { setReleaseYear(it) }
        }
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
    val disc = extras?.getInt(TrackExtras.KEY_DISC_NUMBER, -1) ?: -1
    val year = extras?.getInt(TrackExtras.KEY_YEAR, -1) ?: -1
    val plays = extras?.getInt(TrackExtras.KEY_PLAY_COUNT, -1) ?: -1
    val rating = extras?.getInt(TrackExtras.KEY_RATING, 0) ?: 0
    val bitRate = extras?.getInt(TrackExtras.KEY_BIT_RATE, -1) ?: -1
    val sizeBytes = extras?.getLong(TrackExtras.KEY_SIZE_BYTES, -1L) ?: -1L
    val samplingRate =
        extras?.getInt(TrackExtras.KEY_SAMPLING_RATE, -1) ?: -1
    val bitDepth = extras?.getInt(TrackExtras.KEY_BIT_DEPTH, -1) ?: -1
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
        discNumber = if (disc >= 0) disc else null,
        coverArtId = extras?.getString(TrackExtras.KEY_COVER_ART_ID),
        starred = extras?.getBoolean(TrackExtras.KEY_STARRED, false) ?: false,
        rating = rating.takeIf { it > 0 },
        suffix = extras?.getString(TrackExtras.KEY_SUFFIX),
        bitRateKbps = bitRate.takeIf { it >= 0 },
        sizeBytes = sizeBytes.takeIf { it >= 0L },
        samplingRateHz = samplingRate.takeIf { it >= 0 },
        bitDepth = bitDepth.takeIf { it >= 0 },
        artistId = extras?.getString(TrackExtras.KEY_ARTIST_ID),
        genre = extras?.getString(TrackExtras.KEY_GENRE),
        year = if (year >= 0) year else null,
        playCount = if (plays >= 0) plays else null,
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
    const val KEY_DISC_NUMBER = "kr.ai.cw.music.DISC_NUMBER"
    const val KEY_COVER_ART_ID = "kr.ai.cw.music.COVER_ART_ID"
    const val KEY_STARRED = "kr.ai.cw.music.STARRED"
    const val KEY_ARTIST_ID = "kr.ai.cw.music.ARTIST_ID"
    const val KEY_GENRE = "kr.ai.cw.music.GENRE"
    const val KEY_YEAR = "kr.ai.cw.music.YEAR"
    const val KEY_PLAY_COUNT = "kr.ai.cw.music.PLAY_COUNT"
    const val KEY_RG_TRACK = "kr.ai.cw.music.RG_TRACK_DB"
    const val KEY_RG_ALBUM = "kr.ai.cw.music.RG_ALBUM_DB"
    const val KEY_RG_TRACK_PEAK = "kr.ai.cw.music.RG_TRACK_PEAK"
    const val KEY_RG_ALBUM_PEAK = "kr.ai.cw.music.RG_ALBUM_PEAK"
    const val KEY_RATING = "kr.ai.cw.music.RATING"
    const val KEY_SUFFIX = "kr.ai.cw.music.SUFFIX"
    const val KEY_BIT_RATE = "kr.ai.cw.music.BIT_RATE"
    const val KEY_SIZE_BYTES = "kr.ai.cw.music.SIZE_BYTES"
    const val KEY_SAMPLING_RATE = "kr.ai.cw.music.SAMPLING_RATE"
    const val KEY_BIT_DEPTH = "kr.ai.cw.music.BIT_DEPTH"
}

internal fun resolvedDurationMs(playerMs: Long, trackSeconds: Long?): Long = when {
    playerMs > 0L -> playerMs
    trackSeconds != null && trackSeconds in 1L..(Long.MAX_VALUE / 1000L) -> trackSeconds * 1000L
    else -> 0L
}

// Match one pending occurrence at a time. Surplus copies are new queue entries.
internal fun restoreUpcomingOrder(original: List<String>, upcoming: List<String>): List<String> {
    val remaining = upcoming.groupingBy { it }.eachCount().toMutableMap()
    val result = ArrayList<String>(upcoming.size)
    for (id in original) {
        val count = remaining[id] ?: continue
        if (count > 0) {
            result.add(id)
            remaining[id] = count - 1
        }
    }
    val matched = result.groupingBy { it }.eachCount().toMutableMap()
    for (id in upcoming) {
        val count = matched[id] ?: 0
        if (count > 0) matched[id] = count - 1 else result.add(id)
    }
    return result
}

internal fun queuePermutation(ids: List<String>, targets: List<String>): List<Int> {
    val positions = HashMap<String, java.util.ArrayDeque<Int>>()
    ids.forEachIndexed { i, id -> positions.getOrPut(id) { java.util.ArrayDeque() }.addLast(i) }
    val taken = BooleanArray(ids.size)
    val result = ArrayList<Int>(ids.size)
    for (id in targets) {
        val index = positions[id]?.pollFirst() ?: continue
        taken[index] = true
        result.add(index)
    }
    for (index in ids.indices) if (!taken[index]) result.add(index)
    return result
}
