package kr.ai.cw.music.playback

import kr.ai.cw.music.R
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kr.ai.cw.music.data.AccountStore
import kr.ai.cw.music.data.DownloadManager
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
            // Streaming auto-cache (spec 9.4): settings are read
            // here, so cache changes apply from the next start.
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(this)
                    .setDataSourceFactory(StreamCache.dataSourceFactory(this)),
            )
            .build()
        effects = AudioEffects(player)
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(
                mediaItem: MediaItem?,
                reason: Int,
            ) {
                applyAudioSettings()
                publishWidgetState()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                publishWidgetState()
            }
        })
        mediaSession = MediaLibrarySession.Builder(
            this,
            player,
            LibraryCallback(),
        ).build()
        applyAudioSettings()
        publishWidgetState()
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
            ACTION_AB_REPEAT -> {
                abStartMs = intent.getLongExtra(EXTRA_AB_START_MS, -1L)
                abEndMs = intent.getLongExtra(EXTRA_AB_END_MS, -1L)
                schedulePlaybackTick()
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Spec section 6: home/back keeps local playback, but
        // removing the app from recents (or exiting) stops it.
        mediaSession?.player?.pause()
        publishWidgetState()
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(playbackTick)
        effects?.release()
        effects = null
        mediaSession?.run {
            player.release()
            release()
        }
        mediaSession = null
        scope.cancel()
        try {
            client.close()
        } catch (e: Exception) {
            // Client may never have been created (lazy).
        }
        super.onDestroy()
    }

    /** Re-reads persisted EQ/ReplayGain and applies to current track. */
    private fun applyAudioSettings() {
        val player = mediaSession?.player ?: return
        val tracks = (0 until player.mediaItemCount).map {
            mediaItemToTrack(player.getMediaItemAt(it))
        }
        val current = tracks.getOrNull(player.currentMediaItemIndex)
        effects?.apply(
            settings = SettingsStore(this).audioSettings,
            track = current,
            albumSequential = AudioEffects.isAlbumSequential(tracks),
        )
    }

    private fun publishWidgetState() {
        val player = mediaSession?.player
        val metadata = player?.currentMediaItem?.mediaMetadata
        PlayerWidgetState.publish(
            context = this,
            title = metadata?.title?.toString(),
            artist = metadata?.artist?.toString(),
            isPlaying = player?.isPlaying == true,
        )
    }

    // -- Android Auto library tree (spec section 6) ----------------

    private fun account(): SavedAccount? = AccountStore(this).load()

    private fun offline(): Boolean = SettingsStore(this).offlineMode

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
        val quality = SettingsStore(this).streamQualityKbps
        val uri = local ?: client.streamUrl(
            account.server,
            account.credentials,
            track.id,
            maxBitRateKbps = quality.takeIf { it > 0 },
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
        const val ACTION_APPLY_AUDIO =
            "kr.ai.cw.music.playback.APPLY_AUDIO_SETTINGS"
        const val ACTION_SLEEP_TIMER =
            "kr.ai.cw.music.playback.SLEEP_TIMER"
        const val ACTION_AB_REPEAT =
            "kr.ai.cw.music.playback.AB_REPEAT"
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
