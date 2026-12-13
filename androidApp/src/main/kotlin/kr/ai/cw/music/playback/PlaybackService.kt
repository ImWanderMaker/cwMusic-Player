package kr.ai.cw.music.playback

import android.content.Intent
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession

/**
 * Background playback service (spec sections 6, 8.3), phase 3.
 *
 * Owns the ExoPlayer and a [MediaLibraryService.MediaLibrarySession] so
 * playback continues with the screen off / app backgrounded and the
 * system notification, lock screen and (later) Android Auto can control
 * it. The app UI talks to this service through a MediaController; see
 * [PlaybackController].
 *
 * The library-browsing callbacks (onGetLibraryRoot / onGetChildren for
 * Android Auto, spec section 6) are not implemented yet: the default
 * callback rejects browsing, while playback control commands work.
 * TODO(phase 4): library tree for Android Auto + voice search.
 */
class PlaybackService : MediaLibraryService() {

    private var mediaSession: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus= */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        mediaSession = MediaLibrarySession.Builder(this, player, LibraryCallback())
            .build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaSession

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Spec section 6: home/back keeps local playback, but removing
        // the app from recents (or exiting) stops it.
        mediaSession?.player?.pause()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    /**
     * Default library callback: playback commands are accepted,
     * browsing is rejected until the Android Auto phase.
     */
    private class LibraryCallback : MediaLibrarySession.Callback
}
