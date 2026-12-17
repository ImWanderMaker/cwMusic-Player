package kr.ai.cw.music.playback

import kr.ai.cw.music.R
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kr.ai.cw.music.MainActivity
import kr.ai.cw.music.data.AccountStore
import kr.ai.cw.music.data.DownloadManager
import kr.ai.cw.music.data.EQ_BUILT_IN_PRESETS
import kr.ai.cw.music.data.NetworkPolicy
import kr.ai.cw.music.data.SavedAccount
import kr.ai.cw.music.data.SettingsStore
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.AlbumListType
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeClient
import kr.ai.cw.music.shared.navidrome.NavidromeResult
import kr.ai.cw.music.shared.navidrome.createNavidromeClient
import kr.ai.cw.music.widget.PlayerWidgetState

/**
 * Background playback service (spec sections 6, 8.3), phases 3+6.
 *
 * Owns the ExoPlayer and a [MediaLibraryService.MediaLibrarySession]
 * so playback continues with the screen off / app backgrounded and
 * the system notification, lock screen, home widget and Android
 * Auto can control it. The app UI talks to this service through a
 * MediaController; see [PlaybackController].
 *
 * Phase 6 adds: EQ/ReplayGain application ([AudioEffects], settings
 * re-read on every track transition and on [ACTION_APPLY_AUDIO]),
 * the Android Auto library tree (home categories, playlists,
 * artists, albums, favorites, downloads, search + voice search),
 * and widget state publishing. No account saved means an empty
 * library tree; manual offline mode exposes downloads only and
 * makes no server calls (spec 4.3).
 */
class PlaybackService : MediaLibraryService() {

    private var mediaSession: MediaLibrarySession? = null
    private var effects: AudioEffects? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client: NavidromeClient by lazy { createNavidromeClient() }
    private var lastSearchQuery: String? = null

    // Sleep timer / A-B repeat (spec section 3, phase 8). Owned by
    // the service so they fire while the app is backgrounded.
    private val mainHandler = Handler(Looper.getMainLooper())
    private var sleepEndsAtMs: Long = 0L
    private var sleepAtTrackEnd: Boolean = false
    private var abStartMs: Long = -1L
    private var abEndMs: Long = -1L
    private val playbackTick = object : Runnable {
        override fun run() {
            tickPlaybackExtras()
            if (sleepEndsAtMs > 0L || sleepAtTrackEnd ||
                (abStartMs >= 0L && abEndMs > abStartMs)
            ) {
                mainHandler.postDelayed(this, 250L)
            }
        }
    }

    private fun schedulePlaybackTick() {
        mainHandler.removeCallbacks(playbackTick)
        mainHandler.postDelayed(playbackTick, 250L)
    }

    private fun tickPlaybackExtras() {
        val player = mediaSession?.player ?: return
        if (sleepEndsAtMs > 0L &&
            System.currentTimeMillis() >= sleepEndsAtMs
        ) {
            sleepEndsAtMs = 0L
            player.pause()
            publishWidgetState()
        }
        if (sleepAtTrackEnd && player.isPlaying) {
            val duration = player.duration
            if (duration > 0L && duration - player.currentPosition <= 350L) {
                sleepAtTrackEnd = false
                player.pause()
                publishWidgetState()
            }
        }
        if (abStartMs >= 0L && abEndMs > abStartMs &&
            player.currentPosition >= abEndMs
        ) {
            player.seekTo(abStartMs)
        }
    }
    private var lastSearchTracks: List<Track> = emptyList()
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var engine: Player? = null
    private val widgetWrites = kotlinx.coroutines.sync.Mutex()
    @Volatile private var widgetRevision = 0L
    private val widgetTick = object : Runnable {
        override fun run() {
            publishWidgetState()
            if (mediaSession?.player?.isPlaying == true) {
                mainHandler.postDelayed(this, 15_000L)
            }
        }
    }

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
            // Previous-track rule (spec section 6): restart when
            // 3s+ in, previous track before that; 0 = always
            // previous when that setting is on.
            .setMaxSeekToPreviousPositionMs(
                if (SettingsStore(this).previousAlways) 0L else 3_000L,
            )
            // Streaming auto-cache (spec 9.4): settings are read
            // here, so cache changes apply from the next start.
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this)
                    .setDataSourceFactory(StreamCache.dataSourceFactory(this)),
            )
            .build()
        engine = player
        effects = AudioEffects(player)
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                handleStreamFailure(player, error)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                if (playbackState != Player.STATE_IDLE) cancelRecovery()
                if (playbackState == Player.STATE_READY) {
                    mainHandler.postDelayed(stablePlayback, 10_000L)
                }
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (!playWhenReady) {
                    retryInFlight = null
                    cancelRecovery()
                }
            }

            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) {
                cancelRecovery()
                if (mediaItem?.mediaId != recoveringId) {
                    attempts = 0
                    retryInFlight = null
                }
                applyAudioSettings()
                publishWidgetState()
                // Gapless off (spec 3.1): insert a short gap on
                // automatic transitions only; manual skips and
                // repeat-one stay immediate.
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO &&
                    !SettingsStore(this@PlaybackService).gaplessEnabled &&
                    player.playWhenReady
                ) {
                    player.pause()
                    mainHandler.postDelayed({
                        if (!SettingsStore(this@PlaybackService)
                                .gaplessEnabled
                        ) {
                            player.play()
                        }
                    }, GAPLESS_OFF_GAP_MS)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying && player.currentMediaItem == retryInFlight && retryInFlight != null) {
                    retryInFlight = null
                    logStream("recovered")
                }
                publishWidgetState()
                updateCustomLayout()
                mainHandler.removeCallbacks(widgetTick)
                if (isPlaying) {
                    mainHandler.postDelayed(widgetTick, 15_000L)
                }
            }

            override fun onShuffleModeEnabledChanged(enabled: Boolean) {
                updateCustomLayout()
            }

            override fun onRepeatModeChanged(repeatMode: Int) {
                updateCustomLayout()
            }
        })
        // Session activity: tapping the media notification /
        // lock-screen player must open this app's MainActivity
        // (full player). Without setSessionActivity the system
        // has no explicit target for the tap and can hand it to
        // another app. Component and package are explicit so
        // the intent can never resolve elsewhere.
        val sessionActivityIntent = Intent()
            .setComponent(
                ComponentName(
                    packageName,
                    MainActivity::class.java.name,
                ),
            )
            .setPackage(packageName)
            .addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP,
            )
            .putExtra(MainActivity.EXTRA_OPEN_PLAYER, true)
        val sessionActivity = PendingIntent.getActivity(
            this,
            SESSION_ACTIVITY_REQUEST_CODE,
            sessionActivityIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or
                PendingIntent.FLAG_IMMUTABLE,
        )
        mediaSession = MediaLibrarySession.Builder(
            this,
            ArtworkPlayer(player, this, scope, ::writeWidgetCover),
            LibraryCallback(),
        )
            .setSessionActivity(sessionActivity)
            .build()
        applyAudioSettings()
        updateCustomLayout()
        publishWidgetState()
        registerAudioDeviceCallback()
    }

    override fun onGetSession(
        controllerInfo: MediaSession.ControllerInfo,
    ): MediaLibrarySession? = mediaSession

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        when (intent?.action) {
            ACTION_APPLY_AUDIO -> applyAudioSettings()
            ACTION_SLEEP_TIMER -> {
                val minutes = intent.getIntExtra(EXTRA_SLEEP_MINUTES, 0)
                sleepEndsAtMs = if (minutes > 0) {
                    System.currentTimeMillis() + minutes * 60_000L
                } else {
                    0L
                }
                sleepAtTrackEnd =
                    intent.getBooleanExtra(EXTRA_SLEEP_AT_TRACK_END, false)
                schedulePlaybackTick()
            }
            ACTION_EXIT -> {
                // Settings "app exit" (spec UI-19): stop local
                // playback, clear the widget/notification by
                // ending the service. Remote playback (Connect)
                // is never sent a stop command from here.
                mediaSession?.player?.stop()
                PlayerWidgetState.publish(
                    context = this,
                    title = null,
                    artist = null,
                    isPlaying = false,
                )
                stopSelf()
            }
            ACTION_AB_REPEAT -> {
                abStartMs = intent.getLongExtra(EXTRA_AB_START_MS, -1L)
                abEndMs = intent.getLongExtra(EXTRA_AB_END_MS, -1L)
                schedulePlaybackTick()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Spec UI-19: home/back keeps local playback, but
        // removing the app from recents stops local playback and
        // ends the session/notification. Registration (Connect)
        // is kept; only the live connection ends.
        mediaSession?.player?.stop()
        PlayerWidgetState.publish(
            context = this,
            title = null,
            artist = null,
            isPlaying = false,
        )
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    /**
     * Output-route loss (spec section 6): if a Bluetooth/wired/USB
     * output disappears while playing, pause immediately and never
     * resume on the speaker. Connecting a device never starts
     * playback by itself; a media-button play command from the
     * car/headset resumes from the saved position through the
     * normal session. Unrelated device changes are ignored.
     * ExoPlayer's handleAudioBecomingNoisy covers the same event;
     * this is the explicit belt-and-braces for routes that do not
     * raise ACTION_AUDIO_BECOMING_NOISY.
     */
    private fun registerAudioDeviceCallback() {
        val audioManager = getSystemService(AUDIO_SERVICE)
            as? AudioManager ?: return
        val callback = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(
                removedDevices: Array<out AudioDeviceInfo>,
            ) {
                val player = mediaSession?.player ?: return
                if (!player.isPlaying) return
                val outputLost = removedDevices.any { device ->
                    device.isSink && device.type in OUTPUT_DEVICE_TYPES
                }
                if (outputLost) {
                    player.pause()
                    publishWidgetState()
                }
                // Output changed: re-resolve the device EQ
                // preset for the new route (spec 3.1).
                applyAudioSettings()
            }

            override fun onAudioDevicesAdded(
                addedDevices: Array<out AudioDeviceInfo>,
            ) {
                // No autoplay on Bluetooth connection (spec 6):
                // refresh track info and apply that output's EQ
                // preset; playback itself is never started here.
                publishWidgetState()
                applyAudioSettings()
            }
        }
        audioDeviceCallback = callback
        try {
            audioManager.registerAudioDeviceCallback(callback, mainHandler)
        } catch (e: Exception) {
            audioDeviceCallback = null
        }
    }

    /**
     * Notification / lock-screen custom buttons (spec UI-13):
     * favorite, shuffle and repeat next to the system transport
     * controls. Only local playback is ever published here.
     */
    private fun updateCustomLayout() {
        val session = mediaSession ?: return
        val player = engine ?: return
        val track = player.currentMediaItem?.let {
            mediaItemToTrack(it)
        }
        val buttons = listOf(
            CommandButton.Builder(
                if (track?.starred == true) {
                    CommandButton.ICON_HEART_FILLED
                } else {
                    CommandButton.ICON_HEART_UNFILLED
                },
            )
                .setSessionCommand(
                    SessionCommand(CMD_FAVORITE, Bundle.EMPTY),
                )
                .setDisplayName(getString(R.string.player_favorite))
                .build(),
            CommandButton.Builder(
                if (player.shuffleModeEnabled) {
                    CommandButton.ICON_SHUFFLE_ON
                } else {
                    CommandButton.ICON_SHUFFLE_OFF
                },
            )
                .setSessionCommand(
                    SessionCommand(CMD_SHUFFLE, Bundle.EMPTY),
                )
                .setDisplayName(getString(R.string.player_shuffle))
                .build(),
            CommandButton.Builder(
                when (player.repeatMode) {
                    Player.REPEAT_MODE_ONE -> CommandButton.ICON_REPEAT_ONE
                    Player.REPEAT_MODE_ALL -> CommandButton.ICON_REPEAT_ALL
                    else -> CommandButton.ICON_REPEAT_OFF
                },
            )
                .setSessionCommand(
                    SessionCommand(CMD_REPEAT, Bundle.EMPTY),
                )
                .setDisplayName(getString(R.string.player_repeat))
                .build(),
        )
        try {
            session.setCustomLayout(buttons)
        } catch (e: Exception) {
            // System surface may not accept a custom layout;
            // transport controls keep working regardless.
        }
    }

    private fun toggleFavoriteFromSession() {
        val player = mediaSession?.player ?: return
        val item = player.currentMediaItem ?: return
        if (offline()) return
        val account = account() ?: return
        val track = mediaItemToTrack(item)
        val target = !track.starred
        scope.launch {
            val result = client.setTrackStarred(
                account.server, account.credentials, track.id, target,
            )
            if (result is NavidromeResult.Success) {
                mainHandler.post {
                    val current = mediaSession?.player
                        ?: return@post
                    val index = current.currentMediaItemIndex
                    val currentItem = current.currentMediaItem
                        ?: return@post
                    if (mediaItemToTrack(currentItem).id != track.id) {
                        return@post
                    }
                    val position = current.currentPosition
                    val wasPlaying = current.isPlaying
                    val updated = trackToMediaItem(
                        track.copy(starred = target),
                        currentItem.localConfiguration?.uri.toString(),
                        currentItem.mediaMetadata.artworkUri
                            ?.toString(),
                    )
                    current.replaceMediaItem(index, updated)
                    current.prepare()
                    current.seekTo(index, position)
                    if (wasPlaying) current.play() else current.pause()
                    updateCustomLayout()
                    publishWidgetState()
                }
            }
        }
    }

    override fun onDestroy() {
        cancelRecovery()
        mainHandler.removeCallbacks(playbackTick)
        mainHandler.removeCallbacks(widgetTick)
        audioDeviceCallback?.let { callback ->
            try {
                (getSystemService(AUDIO_SERVICE) as? AudioManager)
                    ?.unregisterAudioDeviceCallback(callback)
            } catch (e: Exception) {
                // Already unregistered.
            }
        }
        audioDeviceCallback = null
        effects?.release()
        effects = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        engine = null
        scope.cancel()
        try {
            client.close()
        } catch (e: Exception) {
            // Client may never have been created (lazy).
        }
        super.onDestroy()
    }

    /**
     * Re-reads persisted EQ/ReplayGain and applies to the
     * current track, resolving the output-device EQ preset
     * (spec 3.1) and composing the user volume.
     */
    private fun applyAudioSettings() {
        val player = engine ?: return
        // maxSeekToPreviousPositionMs is builder-only in
        // Media3 1.5.1; it is applied when the player is
        // created and in the controller's previous() logic.
        val tracks = (0 until player.mediaItemCount).map {
            mediaItemToTrack(player.getMediaItemAt(it))
        }
        val current = tracks.getOrNull(player.currentMediaItemIndex)
        val settings = SettingsStore(this)
        effects?.apply(
            settings = resolveDeviceEq(settings),
            track = current,
            albumSequential = AudioEffects.isAlbumSequential(tracks),
            userVolume = settings.userVolume,
        )
    }

    /** Current output key: bluetooth > wired > usb > speaker. */
    private fun currentOutputKey(): String {
        val audioManager = getSystemService(AUDIO_SERVICE)
            as? AudioManager ?: return "speaker"
        val types = try {
            audioManager.getDevices(
                AudioManager.GET_DEVICES_OUTPUTS,
            ).map { it.type }.toSet()
        } catch (e: Exception) {
            emptySet()
        }
        return when {
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP in types ||
                AudioDeviceInfo.TYPE_BLE_HEADSET in types ||
                AudioDeviceInfo.TYPE_BLE_SPEAKER in types ->
                "bluetooth"
            AudioDeviceInfo.TYPE_WIRED_HEADSET in types ||
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES in types ->
                "wired"
            AudioDeviceInfo.TYPE_USB_HEADSET in types ||
                AudioDeviceInfo.TYPE_USB_DEVICE in types -> "usb"
            else -> "speaker"
        }
    }

    private fun resolveDeviceEq(
        settings: SettingsStore,
    ): kr.ai.cw.music.data.AudioSettings {
        val base = settings.audioSettings
        val presetName = settings.eqDevicePresets()[currentOutputKey()]
            ?: return base
        val builtIn = EQ_BUILT_IN_PRESETS
            .firstOrNull { it.first == presetName }
        if (builtIn != null) {
            return base.copy(
                eq = base.eq.copy(
                    enabled = true,
                    bandGainsDb = builtIn.second,
                    presetName = builtIn.first,
                ),
            )
        }
        val user = settings.userEqPresets()
            .firstOrNull { it.name == presetName } ?: return base
        return base.copy(
            eq = base.eq.copy(
                enabled = true,
                bandGainsDb = user.bandGainsDb,
                preampDb = user.preampDb,
                presetName = user.name,
            ),
        )
    }

    private fun publishWidgetState() {
        val player = engine
        val item = player?.currentMediaItem
        val metadata = item?.mediaMetadata
        val track = item?.let { mediaItemToTrack(it) }
        val uri = item?.localConfiguration?.uri
        val isLocal = uri?.scheme == "file" || uri?.scheme == "content"
        val quality = track?.let {
            listOfNotNull(
                it.suffix?.uppercase(),
                it.bitRateKbps?.let { kbps -> "$kbps kbps" },
            ).joinToString(" · ").ifEmpty { null }
        }
        PlayerWidgetState.publish(
            context = this,
            title = metadata?.title?.toString(),
            artist = metadata?.artist?.toString(),
            isPlaying = player?.isPlaying == true,
            album = metadata?.albumTitle?.toString(),
            starred = track?.starred == true,
            positionMs = player?.currentPosition?.coerceAtLeast(0L) ?: 0L,
            durationMs = resolvedDurationMs(player?.duration ?: 0L, track?.durationSeconds),
            qualityLabel = quality,
            isLocal = isLocal,
        )
    }

    // Use the same bounded image as the session, without a second network request.
    private fun writeWidgetCover(bytes: ByteArray?) {
        val revision = ++widgetRevision
        scope.launch {
            widgetWrites.withLock {
                if (revision != widgetRevision) return@withLock
                try {
                    val file = PlayerWidgetState.coverFile(this@PlaybackService)
                    val image = bytes?.let {
                        android.graphics.BitmapFactory.decodeByteArray(it, 0, it.size)
                    }
                    if (image == null) {
                        file.delete()
                    } else {
                        val scaled = android.graphics.Bitmap.createScaledBitmap(image, 256, 256, true)
                        try {
                            file.outputStream().use { out ->
                                scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out)
                            }
                        } finally {
                            if (scaled !== image) scaled.recycle()
                            image.recycle()
                        }
                    }
                } catch (_: Exception) {
                    // A widget file failure must not affect playback.
                }
                if (revision == widgetRevision) PlayerWidgetState.refresh(this@PlaybackService)
            }
        }
    }

    // -- Android Auto library tree (spec section 6) ----------------

    private fun account(): SavedAccount? = AccountStore(this).load()

    private fun offline(): Boolean = SettingsStore(this).offlineMode

    private var attempts = 0
    private var retryInFlight: MediaItem? = null
    private val streamLogs = kotlinx.coroutines.channels.Channel<String>(64).also { lines ->
        scope.launch {
            for (line in lines) {
                kr.ai.cw.music.data.DiagnosticsLog.record(this@PlaybackService, line)
            }
        }
    }

    // Only fixed event labels and numeric codes. Never log the URI or exception message.
    private fun logStream(event: String) {
        val network = runCatching { NetworkPolicy.currentKind(this).name }.getOrDefault("UNKNOWN")
        streamLogs.trySend("stream $event network=$network retries=$attempts")
    }
    private var recoveringId: String? = null
    private var pendingRetry: Runnable? = null
    private val stablePlayback = Runnable { attempts = 0 }

    private fun cancelRecovery() {
        pendingRetry?.let { mainHandler.removeCallbacks(it) }
        pendingRetry = null
        mainHandler.removeCallbacks(stablePlayback)
        StreamRecovery.failure.value = null
    }

    private fun handleStreamFailure(player: Player, error: PlaybackException) {
        cancelRecovery()
        val item = player.currentMediaItem ?: return
        val old = item.localConfiguration?.uri ?: return
        if (old.scheme != "http" && old.scheme != "https") return
        val index = player.currentMediaItemIndex
        val position = player.currentPosition.coerceAtLeast(0L)
        if (recoveringId != item.mediaId) attempts = 0
        recoveringId = item.mediaId
        val http = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)
            ?.responseCode
        retryInFlight = null
        logStream("error code=${error.errorCode} http=${http ?: 0}")
        val delay = streamRetryDelay(attempts, error.errorCode, http)

        fun stillFailed() = engine === player && player.playerError === error &&
            player.currentMediaItemIndex == index && player.currentMediaItem == item

        fun restart(): Boolean {
            fun blocked(reason: String): Boolean {
                logStream("blocked reason=$reason")
                return false
            }
            if (offline()) return blocked("offline")
            val quality = NetworkPolicy.effectiveQualityKbps(this, SettingsStore(this))
                ?: return blocked("network_policy")
            val active = account() ?: return blocked("no_account")
            val id = item.mediaId.removePrefix(PREFIX_TRACK)
            val url = client.streamUrl(active.server, active.credentials, id, quality.takeIf { it > 0 })
            val fresh = Uri.parse(url)
            if (old.scheme != fresh.scheme || old.authority != fresh.authority ||
                old.path != fresh.path || old.getQueryParameter("u") != fresh.getQueryParameter("u")
            ) return blocked("source_changed")
            val key = "${fresh.host}:$id:${fresh.getQueryParameter("maxBitRate") ?: "raw"}"
            val updated = item.buildUpon().setUri(fresh).setCustomCacheKey(key).build()
            retryInFlight = updated
            player.replaceMediaItem(index, updated)
            player.seekTo(index, position)
            player.prepare()
            player.play()
            return true
        }

        fun offerRetry() {
            logStream("failed")
            StreamRecovery.failure.value = StreamRecovery.Failure {
                if (stillFailed()) {
                    attempts = 0
                    logStream("manual_retry")
                    if (!restart()) offerRetry()
                }
            }
        }

        // Media3 reports the error just before entering IDLE.
        val task = Runnable {
            pendingRetry = null
            if (!stillFailed() || !player.playWhenReady) return@Runnable
            if (delay == null) {
                offerRetry()
            } else {
                attempts++
                logStream("auto_retry")
                if (!restart()) offerRetry()
            }
        }
        pendingRetry = task
        mainHandler.postDelayed(task, delay ?: 0L)
    }

    private fun <T> asyncFuture(
        fallback: T,
        block: suspend () -> T,
    ): ListenableFuture<T> {
        val future = SettableFuture.create<T>()
        scope.launch {
            val result = try {
                block()
            } catch (e: Exception) {
                fallback
            }
            future.set(result)
        }
        return future
    }

    private fun browsableItem(
        id: String,
        title: String,
        subtitle: String? = null,
        coverUrl: String? = null,
        mediaType: Int = MediaMetadata.MEDIA_TYPE_FOLDER_MIXED,
    ): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setIsBrowsable(true)
            .setIsPlayable(false)
            .setMediaType(mediaType)
            .apply { coverUrl?.let { setArtworkUri(Uri.parse(it)) } }
            .build()
        return MediaItem.Builder()
            .setMediaId(id)
            .setMediaMetadata(metadata)
            .build()
    }

    /** Playable track item; local download first (spec section 4). */
    private fun trackItem(
        account: SavedAccount,
        track: Track,
    ): MediaItem? {
        val downloads = DownloadManager(this)
        val local = downloads.localUri(account.server, track.id)
        if (offline() && local == null) return null
        // Wi-Fi/mobile quality + roaming block (spec 3.1): a
        // blocked stream is not offered; downloads always play.
        val quality = NetworkPolicy.effectiveQualityKbps(
            this, SettingsStore(this),
        )
        if (local == null && quality == null) return null
        val uri = local ?: client.streamUrl(
            account.server,
            account.credentials,
            track.id,
            maxBitRateKbps = quality?.takeIf { it > 0 },
        )
        val cover = if (offline()) {
            null
        } else {
            track.coverArtId?.let {
                client.coverArtUrl(account.server, account.credentials, it, 300)
            }
        }
        val item = trackToMediaItem(track, uri, cover)
        val metadata = item.mediaMetadata.buildUpon()
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .build()
        return item.buildUpon()
            .setMediaId("$PREFIX_TRACK${track.id}")
            .setMediaMetadata(metadata)
            .build()
    }

    private fun trackItems(
        account: SavedAccount,
        tracks: List<Track>,
    ): List<MediaItem> = tracks.mapNotNull { trackItem(account, it) }

    private fun albumItem(account: SavedAccount, album: Album): MediaItem =
        browsableItem(
            id = "$PREFIX_ALBUM${album.id}",
            title = album.name,
            subtitle = album.artist,
            coverUrl = if (offline()) {
                null
            } else {
                album.coverArtId?.let {
                    client.coverArtUrl(
                        account.server,
                        account.credentials,
                        it,
                        300,
                    )
                }
            },
            mediaType = MediaMetadata.MEDIA_TYPE_ALBUM,
        )

    private fun artistItem(account: SavedAccount, artist: Artist): MediaItem =
        browsableItem(
            id = "$PREFIX_ARTIST${artist.id}",
            title = artist.name,
            subtitle = artist.albumCount?.let {
                getString(R.string.common_album_count, it)
            },
            coverUrl = if (offline()) {
                null
            } else {
                artist.coverArtId?.let {
                    client.coverArtUrl(
                        account.server,
                        account.credentials,
                        it,
                        300,
                    )
                }
            },
            mediaType = MediaMetadata.MEDIA_TYPE_ARTIST,
        )

    private fun playlistItem(
        account: SavedAccount,
        playlist: Playlist,
    ): MediaItem = browsableItem(
        id = "$PREFIX_PLAYLIST${playlist.id}",
        title = playlist.name,
        subtitle = playlist.songCount?.let {
            getString(R.string.common_song_count, it)
        },
        coverUrl = if (offline()) {
            null
        } else {
            playlist.coverArtId?.let {
                client.coverArtUrl(account.server, account.credentials, it, 300)
            }
        },
        mediaType = MediaMetadata.MEDIA_TYPE_PLAYLIST,
    )

    private suspend fun childrenOf(parentId: String): List<MediaItem> {
        val account = account() ?: return emptyList()
        val server = account.server
        val credentials = account.credentials
        if (parentId == ROOT_ID) {
            if (offline()) {
                return listOf(
                    browsableItem(CAT_DOWNLOADS, getString(R.string.tab_downloads)),
                )
            }
            return listOf(
                browsableItem(CAT_NEWEST, getString(R.string.home_section_newest)),
                browsableItem(CAT_RECENT, getString(R.string.home_section_recent)),
                browsableItem(CAT_FREQUENT, getString(R.string.home_section_frequent)),
                browsableItem(CAT_PLAYLISTS, getString(R.string.tab_playlists)),
                browsableItem(CAT_ARTISTS, getString(R.string.library_artists)),
                browsableItem(CAT_ALBUMS, getString(R.string.library_albums)),
                browsableItem(CAT_FAVORITES, getString(R.string.auto_favorites)),
                browsableItem(CAT_DOWNLOADS, getString(R.string.tab_downloads)),
            )
        }
        if (parentId == CAT_DOWNLOADS) {
            val tracks = DownloadManager(this).downloadsFor(server)
                .map { it.track }
            return trackItems(account, tracks)
        }
        if (offline()) return emptyList()
        return when {
            parentId == CAT_NEWEST -> albumList(account, AlbumListType.NEWEST)
            parentId == CAT_RECENT -> albumList(account, AlbumListType.RECENT)
            parentId == CAT_FREQUENT ->
                albumList(account, AlbumListType.FREQUENT)
            parentId == CAT_ALBUMS ->
                albumList(account, AlbumListType.ALPHABETICAL_BY_NAME)
            parentId == CAT_ARTISTS -> when (
                val result = client.getArtists(server, credentials)
            ) {
                is NavidromeResult.Success ->
                    result.value.take(MAX_ITEMS).map { artistItem(account, it) }
                is NavidromeResult.Failure -> emptyList()
            }
            parentId == CAT_PLAYLISTS -> when (
                val result = client.getPlaylists(server, credentials)
            ) {
                is NavidromeResult.Success ->
                    result.value.take(MAX_ITEMS).map {
                        playlistItem(account, it)
                    }
                is NavidromeResult.Failure -> emptyList()
            }
            parentId == CAT_FAVORITES -> when (
                val result = client.getStarred(server, credentials)
            ) {
                is NavidromeResult.Success ->
                    trackItems(account, result.value.tracks.take(MAX_ITEMS))
                is NavidromeResult.Failure -> emptyList()
            }
            parentId.startsWith(PREFIX_ALBUM) -> when (
                val result = client.getAlbum(
                    server,
                    credentials,
                    parentId.removePrefix(PREFIX_ALBUM),
                )
            ) {
                is NavidromeResult.Success ->
                    trackItems(account, result.value.tracks)
                is NavidromeResult.Failure -> emptyList()
            }
            parentId.startsWith(PREFIX_ARTIST) -> when (
                val result = client.getArtist(
                    server,
                    credentials,
                    parentId.removePrefix(PREFIX_ARTIST),
                )
            ) {
                is NavidromeResult.Success ->
                    result.value.albums.map { albumItem(account, it) }
                is NavidromeResult.Failure -> emptyList()
            }
            parentId.startsWith(PREFIX_PLAYLIST) -> when (
                val result = client.getPlaylist(
                    server,
                    credentials,
                    parentId.removePrefix(PREFIX_PLAYLIST),
                )
            ) {
                is NavidromeResult.Success ->
                    trackItems(account, result.value.tracks)
                is NavidromeResult.Failure -> emptyList()
            }
            else -> emptyList()
        }
    }

    private suspend fun albumList(
        account: SavedAccount,
        type: AlbumListType,
    ): List<MediaItem> = when (
        val result = client.getAlbumList(
            account.server,
            account.credentials,
            type,
            size = MAX_ITEMS,
        )
    ) {
        is NavidromeResult.Success ->
            result.value.map { albumItem(account, it) }
        is NavidromeResult.Failure -> emptyList()
    }

    private suspend fun searchTracks(query: String): List<Track> {
        val account = account() ?: return emptyList()
        if (offline()) {
            val needle = query.trim().lowercase()
            if (needle.isEmpty()) return emptyList()
            return DownloadManager(this).downloadsFor(account.server)
                .map { it.track }
                .filter { track ->
                    track.title.lowercase().contains(needle) ||
                        track.artist?.lowercase()?.contains(needle) == true ||
                        track.album?.lowercase()?.contains(needle) == true
                }
        }
        return when (
            val result = client.search(
                account.server,
                account.credentials,
                query,
                artistCount = 0,
                albumCount = 0,
                songCount = MAX_ITEMS,
            )
        ) {
            is NavidromeResult.Success -> result.value.tracks
            is NavidromeResult.Failure -> emptyList()
        }
    }

    /**
     * Resolves items handed back by Auto/controllers: items that
     * already carry a URI pass through; bare `track:` ids (and
     * plain ids) are fetched with getSong / matched to downloads.
     */
    private suspend fun resolveItems(
        mediaItems: List<MediaItem>,
    ): List<MediaItem> {
        val account = account() ?: return emptyList()
        val resolved = mutableListOf<MediaItem>()
        for (item in mediaItems) {
            if (item.localConfiguration?.uri != null) {
                resolved += item
                continue
            }
            val trackId = item.mediaId.removePrefix(PREFIX_TRACK)
            val downloaded = DownloadManager(this)
                .downloadsFor(account.server)
                .firstOrNull { it.track.id == trackId }?.track
            val track = downloaded ?: if (offline()) {
                null
            } else {
                when (
                    val result = client.getSong(
                        account.server,
                        account.credentials,
                        trackId,
                    )
                ) {
                    is NavidromeResult.Success -> result.value
                    is NavidromeResult.Failure -> null
                }
            }
            if (track != null) {
                trackItem(account, track)?.let { resolved += it }
            }
        }
        return resolved
    }

    private inner class LibraryCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val result = super.onConnect(session, controller)
            val sessionCommands = result.availableSessionCommands
                .buildUpon()
                .add(SessionCommand(CMD_FAVORITE, Bundle.EMPTY))
                .add(SessionCommand(CMD_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(CMD_REPEAT, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult
                .AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands)
                .setAvailablePlayerCommands(
                    result.availablePlayerCommands,
                )
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            val player = session.player
            when (customCommand.customAction) {
                CMD_FAVORITE -> toggleFavoriteFromSession()
                CMD_SHUFFLE -> {
                    player.shuffleModeEnabled =
                        !player.shuffleModeEnabled
                    updateCustomLayout()
                }
                CMD_REPEAT -> {
                    player.repeatMode = when (player.repeatMode) {
                        Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                        Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                        else -> Player.REPEAT_MODE_OFF
                    }
                    updateCustomLayout()
                }
            }
            return Futures.immediateFuture(
                SessionResult(SessionResult.RESULT_SUCCESS),
            )
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            Futures.immediateFuture(
                LibraryResult.ofItem(
                    browsableItem(ROOT_ID, "cwMusic Player"),
                    params,
                ),
            )

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            asyncFuture<LibraryResult<ImmutableList<MediaItem>>>(
                LibraryResult.ofItemList(ImmutableList.of(), params),
            ) {
                LibraryResult.ofItemList(
                    ImmutableList.copyOf(childrenOf(parentId)),
                    params,
                )
            }

        override fun onGetItem(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            mediaId: String,
        ): ListenableFuture<LibraryResult<MediaItem>> =
            asyncFuture<LibraryResult<MediaItem>>(
                LibraryResult.ofError(LibraryResult.RESULT_ERROR_BAD_VALUE),
            ) {
                val resolved = resolveItems(
                    listOf(
                        MediaItem.Builder().setMediaId(mediaId).build(),
                    ),
                )
                val item = resolved.firstOrNull()
                if (item == null) {
                    LibraryResult.ofError(
                        LibraryResult.RESULT_ERROR_BAD_VALUE,
                    )
                } else {
                    LibraryResult.ofItem(item, null)
                }
            }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> =
            asyncFuture<LibraryResult<Void>>(LibraryResult.ofVoid()) {
                val tracks = searchTracks(query)
                lastSearchQuery = query
                lastSearchTracks = tracks
                session.notifySearchResultChanged(
                    browser,
                    query,
                    tracks.size,
                    params,
                )
                LibraryResult.ofVoid()
            }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            asyncFuture<LibraryResult<ImmutableList<MediaItem>>>(
                LibraryResult.ofItemList(ImmutableList.of(), params),
            ) {
                val account = account()
                val tracks = if (query == lastSearchQuery) {
                    lastSearchTracks
                } else {
                    searchTracks(query)
                }
                val items = if (account == null) {
                    emptyList()
                } else {
                    trackItems(account, tracks)
                }
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            }

        override fun onAddMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
        ): ListenableFuture<List<MediaItem>> =
            asyncFuture<List<MediaItem>>(emptyList()) {
                resolveItems(mediaItems)
            }

        override fun onSetMediaItems(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: List<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            asyncFuture<MediaSession.MediaItemsWithStartPosition>(
                MediaSession.MediaItemsWithStartPosition(
                    emptyList(),
                    0,
                    0L,
                ),
            ) {
                // Voice search arrives as a search query on the
                // first item's request metadata (spec section 6).
                val query = mediaItems.firstOrNull()
                    ?.requestMetadata?.searchQuery
                if (!query.isNullOrBlank()) {
                    val account = account()
                    val items = if (account == null) {
                        emptyList()
                    } else {
                        trackItems(account, searchTracks(query))
                    }
                    MediaSession.MediaItemsWithStartPosition(items, 0, 0L)
                } else {
                    val resolved = resolveItems(mediaItems)
                    val start = if (resolved.isEmpty()) {
                        0
                    } else {
                        startIndex.coerceIn(0, resolved.lastIndex)
                    }
                    MediaSession.MediaItemsWithStartPosition(
                        resolved,
                        start,
                        startPositionMs,
                    )
                }
            }
    }

    companion object {
        /** Gap inserted between tracks when gapless is off (3.1). */
        private const val GAPLESS_OFF_GAP_MS = 1_200L
        private const val SESSION_ACTIVITY_REQUEST_CODE = 1001
        const val ACTION_APPLY_AUDIO =
            "kr.ai.cw.music.playback.APPLY_AUDIO_SETTINGS"
        const val ACTION_SLEEP_TIMER =
            "kr.ai.cw.music.playback.SLEEP_TIMER"
        const val ACTION_AB_REPEAT =
            "kr.ai.cw.music.playback.AB_REPEAT"
        const val ACTION_EXIT =
            "kr.ai.cw.music.playback.EXIT"
        const val CMD_FAVORITE =
            "kr.ai.cw.music.session.FAVORITE"
        private const val CMD_SHUFFLE =
            "kr.ai.cw.music.session.SHUFFLE"
        private const val CMD_REPEAT =
            "kr.ai.cw.music.session.REPEAT"
        private val OUTPUT_DEVICE_TYPES = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_WIRED_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
            AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_HEARING_AID,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
            AudioDeviceInfo.TYPE_BLE_SPEAKER,
        )
        const val EXTRA_SLEEP_MINUTES = "sleep_minutes"
        const val EXTRA_SLEEP_AT_TRACK_END = "sleep_at_track_end"
        const val EXTRA_AB_START_MS = "ab_start_ms"
        const val EXTRA_AB_END_MS = "ab_end_ms"
        private const val ROOT_ID = "root"
        private const val CAT_NEWEST = "cat:newest"
        private const val CAT_RECENT = "cat:recent"
        private const val CAT_FREQUENT = "cat:frequent"
        private const val CAT_PLAYLISTS = "cat:playlists"
        private const val CAT_ARTISTS = "cat:artists"
        private const val CAT_ALBUMS = "cat:albums"
        private const val CAT_FAVORITES = "cat:favorites"
        private const val CAT_DOWNLOADS = "cat:downloads"
        private const val PREFIX_ALBUM = "album:"
        private const val PREFIX_ARTIST = "artist:"
        private const val PREFIX_PLAYLIST = "playlist:"
        private const val PREFIX_TRACK = "track:"
        private const val MAX_ITEMS = 100
    }
}

internal object StreamRecovery {
    class Failure(val retry: () -> Unit)
    val failure = kotlinx.coroutines.flow.MutableStateFlow<Failure?>(null)
}

internal fun streamRetryDelay(attempt: Int, code: Int, http: Int?): Long? {
    val temporary = when (code) {
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_TIMEOUT -> true
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ->
            http == 408 || http == 429 || (http != null && http in 500..599)
        else -> false
    }
    return if (temporary) listOf(1000L, 3000L, 6000L).getOrNull(attempt) else null
}
