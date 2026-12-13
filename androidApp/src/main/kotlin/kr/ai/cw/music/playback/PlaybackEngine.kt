package kr.ai.cw.music.playback

import android.content.Context
import androidx.media3.exoplayer.ExoPlayer

/**
 * Playback engine boundary (Player spec sections 3, 7.2, 8.3).
 *
 * Phase 1 only wires the Media3 dependency and the lifecycle shape.
 * TODO(phase 2): MediaLibraryService + MediaSession, queue handling,
 * gapless pre-buffering, audio focus, ReplayGain/EQ, Android Auto.
 */
interface PlaybackEngine {
    fun initialize()
    fun release()
}

class Media3PlaybackEngine(context: Context) : PlaybackEngine {
    private val appContext: Context = context.applicationContext
    private var player: ExoPlayer? = null

    override fun initialize() {
        if (player == null) {
            player = ExoPlayer.Builder(appContext).build()
        }
    }

    override fun release() {
        player?.release()
        player = null
    }
}
