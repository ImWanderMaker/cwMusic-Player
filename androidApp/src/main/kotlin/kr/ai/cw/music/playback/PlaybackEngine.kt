package kr.ai.cw.music.playback

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kr.ai.cw.music.shared.model.Track

/**
 * Local playback (spec sections 3, 8.3), phase 2 scope.
 *
 * Plays a queue of tracks by streaming URL with Media3 ExoPlayer and
 * exposes Compose-observable state for the mini player. Selecting a
 * track replaces the whole queue with its list and starts at that
 * track; the player advances automatically (spec section 3.2).
 *
 * TODO(phase 3): MediaLibraryService + MediaSession for background
 * playback, lock-screen/Android Auto controls and audio focus
 * (spec sections 6, 8.3). Until then playback lives in the activity
 * process: it keeps playing while the app is backgrounded only as
 * long as Android does not kill the process, and there are no
 * system media controls. Gapless tuning, ReplayGain/EQ, shuffle/
 * repeat and queue editing are also later phases.
 */
class PlaybackController(context: Context) {

    private val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext).build()

    var queue: List<Track> by mutableStateOf(emptyList())
        private set
    var currentIndex: Int by mutableStateOf(-1)
        private set
    var isPlaying: Boolean by mutableStateOf(false)
        private set
    var positionMs: Long by mutableLongStateOf(0L)
        private set
    var durationMs: Long by mutableLongStateOf(0L)
        private set

    val currentTrack: Track?
        get() = queue.getOrNull(currentIndex)

    init {
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(playing: Boolean) {
                isPlaying = playing
            }

            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                currentIndex = player.currentMediaItemIndex
                positionMs = 0L
                refreshDuration()
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                refreshDuration()
            }
        })
    }

    /**
     * Replaces the queue with [tracks] and plays from [startIndex].
     * [streamUrl] builds the (credential-bearing) URL per track; URLs
     * are handed to the player only and never logged.
     */
    fun playQueue(tracks: List<Track>, startIndex: Int, streamUrl: (Track) -> String) {
        if (tracks.isEmpty()) return
        queue = tracks
        currentIndex = startIndex.coerceIn(0, tracks.lastIndex)
        val items = tracks.map { track -> MediaItem.fromUri(streamUrl(track)) }
        player.setMediaItems(items, currentIndex, 0L)
        player.prepare()
        player.play()
    }

    fun togglePlayPause() {
        if (player.isPlaying) player.pause() else player.play()
    }

    fun next() {
        if (player.hasNextMediaItem()) player.seekToNextMediaItem()
    }

    fun previous() {
        // Spec section 6: 3 seconds or more restarts the track.
        if (player.currentPosition >= 3_000L || !player.hasPreviousMediaItem()) {
            player.seekTo(0L)
        } else {
            player.seekToPreviousMediaItem()
        }
    }

    fun stop() {
        player.stop()
        player.clearMediaItems()
        queue = emptyList()
        currentIndex = -1
        isPlaying = false
        positionMs = 0L
        durationMs = 0L
    }

    /** Called periodically by the UI while the mini player is visible. */
    fun refreshPosition() {
        positionMs = player.currentPosition.coerceAtLeast(0L)
        refreshDuration()
    }

    private fun refreshDuration() {
        val duration = player.duration
        durationMs = if (duration > 0L) duration else 0L
    }

    fun release() {
        player.release()
    }
}
