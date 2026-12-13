package kr.ai.cw.music.ui

import kr.ai.cw.music.R
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kr.ai.cw.music.data.AccountStore
import kr.ai.cw.music.data.AccentPreset
import kr.ai.cw.music.data.PendingScrobble
import kr.ai.cw.music.data.PlaybackStateStore
import kr.ai.cw.music.data.SavedPlaybackState
import kr.ai.cw.music.data.ThemeMode
import kr.ai.cw.music.data.DownloadManager
import kr.ai.cw.music.data.SavedAccount
import kr.ai.cw.music.data.AudioSettings
import kr.ai.cw.music.data.Backup
import kr.ai.cw.music.data.DownloadLocation
import kr.ai.cw.music.data.defaultHomeSections
import kr.ai.cw.music.data.SettingsStore
import kr.ai.cw.music.data.UserEqPreset
import kr.ai.cw.music.playback.PlaybackController
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult
import kr.ai.cw.music.shared.navidrome.createNavidromeClient

/** Bottom tabs in fixed spec order (UI-02). */
private enum class Tab(@androidx.annotation.StringRes val labelRes: Int) {
    HOME(R.string.tab_home),
    SEARCH(R.string.tab_search),
    LIBRARY(R.string.tab_library),
    PLAYLISTS(R.string.tab_playlists),
    DOWNLOADS(R.string.tab_downloads),
}

private sealed interface Detail {
    data class AlbumDetail(val album: Album) : Detail
    data class ArtistDetail(val artist: Artist) : Detail
    data class PlaylistDetail(val playlist: Playlist) : Detail
}

/**
 * App root: restores the last account (auto-login, spec section 2),
 * otherwise shows login. After login shows the five bottom tabs with
 * the mini player fixed above them (spec UI-02/UI-03). Tapping the
 * mini player opens the full player (UI-01); system back returns
 * from queue -> full player -> detail stack -> tabs.
 */
@Composable
fun AppRoot() {
    val context = LocalContext.current
    val settingsStore = remember { SettingsStore(context) }
    var themeMode by remember { mutableStateOf(settingsStore.themeMode) }
    var accentPreset by remember { mutableStateOf(settingsStore.accentPreset) }
    CwMusicTheme(themeMode = themeMode, accentPreset = accentPreset) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            AppContent(
                settingsStore = settingsStore,
                themeMode = themeMode,
                onThemeModeChange = { mode ->
                    themeMode = mode
                    settingsStore.themeMode = mode
                },
                accentPreset = accentPreset,
                onAccentPresetChange = { preset ->
                    accentPreset = preset
                    settingsStore.accentPreset = preset
                },
            )
        }
    }
}

@Composable
private fun AppContent(
    settingsStore: SettingsStore,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentPreset: AccentPreset,
    onAccentPresetChange: (AccentPreset) -> Unit,
) {
    val context = LocalContext.current
    val accountStore = remember { AccountStore(context) }
    val playbackStateStore = remember { PlaybackStateStore(context) }
    val downloadManager = remember { DownloadManager(context) }
    val client = remember { createNavidromeClient() }
    val playback = remember { PlaybackController(context) }
    DisposableEffect(client, playback) {
        onDispose {
            playback.release()
            client.close()
        }
    }

    var accounts by remember { mutableStateOf(accountStore.loadAll()) }
    var account by remember { mutableStateOf<SavedAccount?>(accountStore.load()) }
    var addingAccount by remember { mutableStateOf(false) }
    var showAccountPanel by remember { mutableStateOf(false) }
    var streamQualityKbps by remember {
        mutableStateOf(settingsStore.streamQualityKbps)
    }
    var audioSettings by remember {
        mutableStateOf(settingsStore.audioSettings)
    }
    var userEqPresets by remember {
        mutableStateOf(settingsStore.userEqPresets())
    }
    var tab by remember { mutableStateOf(Tab.HOME) }
    var detailStack by remember { mutableStateOf<List<Detail>>(emptyList()) }
    var showPlayer by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    // Manual offline mode persists across relaunch (spec 4.3).
    var offlineMode by remember { mutableStateOf(settingsStore.offlineMode) }
    var downloadLocation by remember {
        mutableStateOf(settingsStore.downloadLocation)
    }
    var cacheEnabled by remember { mutableStateOf(settingsStore.cacheEnabled) }
    var cacheLimitGb by remember { mutableStateOf(settingsStore.cacheLimitGb) }
    var homeSections by remember { mutableStateOf(settingsStore.homeSections) }
    var externalLyricsChoice by remember {
        mutableStateOf(settingsStore.externalLyricsChoice)
    }
    var developerMode by remember {
        mutableStateOf(settingsStore.developerMode)
    }
    var detailedLogEnabled by remember {
        mutableStateOf(settingsStore.detailedLogEnabled)
    }
    var autoSelectEnabled by remember {
        mutableStateOf(settingsStore.autoSelectEnabled)
    }
    // Mini player closed (spec UI-03): the continue-listening
    // card replaces it on home; mutually exclusive.
    var miniPlayerDismissed by remember { mutableStateOf(false) }
    var addToPlaylistTrack by remember { mutableStateOf<Track?>(null) }
    // Account whose saved playback state has been restored (or
    // found unnecessary because the service already has a queue).
    // Saving is disabled until then so an empty start-up queue can
    // never overwrite the saved state (spec 3.2, phase 9).
    var restoredForAccount by remember { mutableStateOf<String?>(null) }
    // True when offline restore dropped non-downloaded tracks:
    // the filtered queue must not overwrite the full saved queue
    // until the user actually plays from it.
    var restoredFilteredOffline by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var playlistRefresh by remember { mutableStateOf(0) }

    // Android 13+ media-notification permission, asked on first play.
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { /* Denied: playback still works, notification is hidden. */ }
    fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    fun enterAccount(saved: SavedAccount) {
        // Switching accounts saves the old account's playback
        // state first, then stops local playback and shows only
        // the new active account's library (spec sections 2, 3.2).
        val previous = account
        if (previous != null && previous.id != saved.id &&
            playback.queue.isNotEmpty()
        ) {
            savePlaybackState(playbackStateStore, previous.id, playback)
        }
        playback.stop()
        restoredForAccount = null
        restoredFilteredOffline = false
        account = saved
        accounts = accountStore.loadAll()
        tab = Tab.HOME
        detailStack = emptyList()
        showPlayer = false
        showQueue = false
        showSettings = false
        showAccountPanel = false
        addingAccount = false
    }

    val currentAccount = account
    if (currentAccount == null || addingAccount) {
        LoginScreen(
            client = client,
            onLoginSuccess = { server, credentials ->
                val saved = SavedAccount(server = server, credentials = credentials)
                accountStore.save(saved)
                enterAccount(saved)
            },
            onCancel = if (currentAccount != null) {
                { addingAccount = false }
            } else {
                null
            },
        )
        return
    }

    val session = remember(currentAccount, client) {
        Session(
            server = currentAccount.server,
            credentials = currentAccount.credentials,
            client = client,
        )
    }

    // Local file first when downloaded (spec section 4); offline
    // never falls back to the network (spec 4.3).
    fun streamUrl(track: Track): String =
        downloadManager.localUri(session.server, track.id)
            ?: client.streamUrl(
                session.server,
                session.credentials,
                track.id,
                // Selected streaming quality (spec 3.1); 0 = original.
                maxBitRateKbps = streamQualityKbps.takeIf { it > 0 },
            )

    fun coverUrl(track: Track): String? =
        if (offlineMode) null else session.coverUrl(track.coverArtId)

    fun playTracks(tracks: List<Track>, startIndex: Int) {
        miniPlayerDismissed = false
        ensureNotificationPermission()
        if (offlineMode) {
            val downloaded = tracks.filter {
                downloadManager.isDownloaded(session.server, it.id)
            }
            if (downloaded.isEmpty()) {
                statusMessage = context.getString(
                    R.string.status_offline_play_only,
                )
                return
            }
            val startTrack = tracks.getOrNull(startIndex)
            val start = downloaded.indexOfFirst { it.id == startTrack?.id }
                .takeIf { it >= 0 } ?: 0
            playback.playQueue(downloaded, start, ::streamUrl, ::coverUrl)
        } else {
            playback.playQueue(tracks, startIndex, ::streamUrl, ::coverUrl)
        }
    }

    fun downloadTracks(tracks: List<Track>) {
        if (offlineMode) {
            statusMessage = context.getString(R.string.status_offline_no_download)
            return
        }
        val pending = tracks.filterNot {
            downloadManager.isDownloaded(session.server, it.id)
        }
        if (pending.isEmpty()) {
            statusMessage = context.getString(R.string.status_already_downloaded)
            return
        }
        downloadManager.enqueue(session.server, pending) { track ->
            client.downloadUrl(session.server, session.credentials, track.id)
        }
        statusMessage = context.getString(
            R.string.status_download_started,
            pending.size,
        )
    }

    fun trackMenu(
        track: Track,
        onRemoveFromPlaylist: (() -> Unit)? = null,
    ): TrackMenuActions {
        val downloaded = downloadManager.isDownloaded(session.server, track.id)
        return TrackMenuActions(
            onPlayNow = {
                ensureNotificationPermission()
                if (offlineMode && !downloaded) {
                    statusMessage = context.getString(
                        R.string.status_offline_play_only,
                    )
                } else {
                    playback.playNow(track, ::streamUrl, ::coverUrl)
                }
            },
            onPlayNext = {
                ensureNotificationPermission()
                if (offlineMode && !downloaded) {
                    statusMessage = context.getString(
                        R.string.status_offline_play_only,
                    )
                } else {
                    playback.playNext(track, ::streamUrl, ::coverUrl)
                }
            },
            onPlayLast = {
                ensureNotificationPermission()
                if (offlineMode && !downloaded) {
                    statusMessage = context.getString(
                        R.string.status_offline_play_only,
                    )
                } else {
                    playback.playLast(track, ::streamUrl, ::coverUrl)
                }
            },
            // Playlist editing is blocked offline (spec 4.3).
            onAddToPlaylist = if (offlineMode) {
                null
            } else {
                { addToPlaylistTrack = track }
            },
            isDownloaded = downloaded,
            onToggleDownload = {
                if (downloaded) {
                    downloadManager.delete(session.server, track.id)
                    statusMessage = context.getString(R.string.status_download_deleted)
                } else {
                    downloadTracks(listOf(track))
                }
            },
            onRemoveFromPlaylist = onRemoveFromPlaylist,
        )
    }


    // Playback-state restore (spec 3.2, phase 9): once the
    // controller is connected, an empty live queue means the
    // service has nothing (relaunch/reboot/crash), so restore the
    // saved queue paused. A non-empty live queue is ongoing
    // background playback and is never overwritten. Offline, only
    // downloaded tracks are restored (spec 4.3); if none are
    // downloaded the saved state is kept for when back online.
    LaunchedEffect(currentAccount.id, playback.isConnected, offlineMode) {
        if (!playback.isConnected) return@LaunchedEffect
        if (restoredForAccount == currentAccount.id) return@LaunchedEffect
        if (playback.queue.isNotEmpty()) {
            restoredForAccount = currentAccount.id
            return@LaunchedEffect
        }
        val saved = playbackStateStore.load(currentAccount.id)
        if (saved == null) {
            restoredForAccount = currentAccount.id
            return@LaunchedEffect
        }
        val queue = if (offlineMode) {
            saved.queue.filter {
                downloadManager.isDownloaded(session.server, it.id)
            }
        } else {
            saved.queue
        }
        if (queue.isEmpty()) return@LaunchedEffect
        val savedCurrentId = saved.queue.getOrNull(saved.currentIndex)?.id
        val index = queue.indexOfFirst { it.id == savedCurrentId }
            .takeIf { it >= 0 } ?: 0
        restoredFilteredOffline = queue.size != saved.queue.size
        playback.restoreQueue(
            tracks = queue,
            startIndex = index,
            positionMs = if (queue[index].id == savedCurrentId) {
                saved.positionMs
            } else {
                0L
            },
            shuffle = saved.shuffleEnabled,
            repeat = saved.repeatMode,
            speed = saved.playbackSpeed,
            streamUrl = ::streamUrl,
            coverUrl = ::coverUrl,
        )
        restoredForAccount = currentAccount.id
    }

    // Persist playback state on queue/index/mode changes, on
    // pause, and every 5 seconds while a queue exists, so a crash
    // or reboot loses at most a few seconds of position.
    LaunchedEffect(
        currentAccount.id,
        restoredForAccount,
        playback.queue,
        playback.currentIndex,
        playback.shuffleEnabled,
        playback.repeatMode,
        playback.playbackSpeed,
        playback.isPlaying,
        offlineMode,
    ) {
        if (restoredForAccount != currentAccount.id) return@LaunchedEffect
        while (true) {
            if (playback.queue.isNotEmpty() &&
                !playback.isRestoredPaused &&
                !(offlineMode && restoredFilteredOffline &&
                    !playback.isPlaying)
            ) {
                savePlaybackState(
                    playbackStateStore,
                    currentAccount.id,
                    playback,
                )
            }
            delay(5_000L)
        }
    }

    // Playback reporting (spec section 7): now-playing on track
    // start, counted play at min(50%, 4 min). This device is the
    // output device (Connect remote mode does not exist yet), so
    // reporting here is correct; offline reports are queued and
    // flushed when back online (spec 4.3).
    val playingTrack = playback.currentTrack
    LaunchedEffect(playingTrack?.id, currentAccount.id, offlineMode) {
        val track = playingTrack ?: return@LaunchedEffect
        // A queue restored paused (spec 3.2) must not report
        // now-playing or a counted play until the user plays it.
        while (!playback.isPlaying) {
            delay(500L)
        }
        if (!offlineMode) {
            val pending = settingsStore.pendingScrobbles()
                .filter { it.accountId == currentAccount.id }
            if (pending.isNotEmpty()) {
                val sent = mutableListOf<PendingScrobble>()
                pending.forEach { item ->
                    val result = client.scrobble(
                        session.server, session.credentials,
                        item.trackId, submission = true, timeMs = item.timeMs,
                    )
                    if (result is NavidromeResult.Success) sent += item
                }
                settingsStore.removePendingScrobbles(sent)
            }
            client.scrobble(
                session.server, session.credentials, track.id,
                submission = false, timeMs = System.currentTimeMillis(),
            )
        }
        var reported = false
        while (true) {
            playback.refreshPosition()
            val durationMs = playback.durationMs.takeIf { it > 0L }
                ?: track.durationSeconds?.times(1000L)
            if (durationMs != null && durationMs > 0L) {
                val thresholdMs = minOf(durationMs / 2, 240_000L)
                // Repeat-one / restart: count the next play again.
                if (reported && playback.positionMs < thresholdMs / 2) {
                    reported = false
                }
                if (!reported && playback.positionMs >= thresholdMs) {
                    reported = true
                    val item = PendingScrobble(
                        accountId = currentAccount.id,
                        trackId = track.id,
                        timeMs = System.currentTimeMillis(),
                    )
                    if (offlineMode) {
                        settingsStore.addPendingScrobble(item)
                    } else {
                        val result = client.scrobble(
                            session.server, session.credentials,
                            item.trackId, submission = true,
                            timeMs = item.timeMs,
                        )
                        if (result is NavidromeResult.Failure) {
                            settingsStore.addPendingScrobble(item)
                        }
                    }
                }
            }
            delay(1000L)
        }
    }

    // Continue-listening card vs mini player (spec UI-03): a
    // restored paused queue starts as the home card; playing
    // brings the mini player back.
    LaunchedEffect(playback.isRestoredPaused, playback.isPlaying) {
        if (playback.isRestoredPaused) miniPlayerDismissed = true
        if (playback.isPlaying) miniPlayerDismissed = false
    }

    // Auto-selection (spec 3.2, phase 10): when two or fewer
    // tracks remain after the current one, prepare the next 10
    // before the queue runs out. Repeat modes take priority and
    // offline candidates are downloads only (spec 4.3). The
    // original list is never modified.
    var autoSelectAttemptKey by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(
        autoSelectEnabled,
        playback.isPlaying,
        playback.currentIndex,
        playback.queue.size,
        playback.repeatMode,
        offlineMode,
        currentAccount.id,
    ) {
        if (!autoSelectEnabled || !playback.isPlaying) {
            return@LaunchedEffect
        }
        if (playback.repeatMode !=
            kr.ai.cw.music.playback.RepeatMode.OFF
        ) {
            return@LaunchedEffect
        }
        val current = playback.currentTrack ?: return@LaunchedEffect
        val remaining = playback.queue.size - playback.currentIndex - 1
        if (remaining > 2) return@LaunchedEffect
        val attemptKey = currentAccount.id + ":" + current.id + ":" +
            playback.queue.size
        if (autoSelectAttemptKey == attemptKey) return@LaunchedEffect
        autoSelectAttemptKey = attemptKey
        val seeds = playback.queue
            .take(playback.currentIndex + 1)
            .takeLast(5)
        val excludeIds = playback.queue.map { it.id }.toSet()
        val candidates = if (offlineMode) {
            downloadManager.downloadsFor(session.server).map { it.track }
        } else {
            val similar = client.getSimilarSongs(
                session.server, session.credentials, current.id, count = 30,
            )
            val similarTracks =
                (similar as? NavidromeResult.Success)?.value.orEmpty()
            if (similarTracks.size >= 10) {
                similarTracks
            } else {
                val random = client.getRandomSongs(
                    session.server, session.credentials,
                    count = 30, genre = current.genre,
                )
                val starred = client.getStarred(
                    session.server, session.credentials,
                )
                similarTracks +
                    ((random as? NavidromeResult.Success)?.value
                        .orEmpty()) +
                    ((starred as? NavidromeResult.Success)?.value
                        ?.tracks.orEmpty())
            }
        }
        val picked = kr.ai.cw.music.data.selectAutoTracks(
            seeds = seeds,
            candidates = candidates,
            excludeIds = excludeIds,
            count = 10,
        )
        if (picked.isNotEmpty()) {
            playback.appendAutoSelected(picked, ::streamUrl, ::coverUrl)
        }
    }

    // Android TV (spec UI-15): leanback devices get the TV layout;
    // session/playback/scrobble above are shared with the phone UI.
    val isTv = remember {
        context.packageManager.hasSystemFeature(
            android.content.pm.PackageManager.FEATURE_LEANBACK,
        )
    }
    if (isTv) {
        TvScreen(
            session = session,
            playback = playback,
            offlineMode = offlineMode,
            downloadedTracks = downloadManager.downloadsFor(session.server)
                .map { it.track },
            onPlayTracks = ::playTracks,
        )
        return
    }

    if (showAccountPanel) {
        AccountPanel(
            accounts = accounts,
            activeAccount = currentAccount,
            onSwitchAccount = { target ->
                accountStore.setActive(target.id)
                enterAccount(target)
            },
            onAddAccount = {
                showAccountPanel = false
                addingAccount = true
            },
            onManageAccounts = {
                showAccountPanel = false
                showSettings = true
            },
            onDismiss = { showAccountPanel = false },
        )
    }

    BackHandler(
        enabled = showQueue || showPlayer || showSettings ||
            detailStack.isNotEmpty(),
    ) {
        when {
            showQueue -> showQueue = false
            showPlayer -> showPlayer = false
            showSettings -> showSettings = false
            detailStack.isNotEmpty() -> detailStack = detailStack.dropLast(1)
        }
    }

    addToPlaylistTrack?.let { track ->
        AddToPlaylistDialog(
            session = session,
            track = track,
            onDismiss = { addToPlaylistTrack = null },
            onDone = { message ->
                addToPlaylistTrack = null
                statusMessage = message
                playlistRefresh++
            },
        )
    }

    if (showSettings) {
        SettingsScreen(
            accounts = accounts,
            activeAccount = currentAccount,
            offlineMode = offlineMode,
            onOfflineModeChange = { enabled ->
                offlineMode = enabled
                settingsStore.offlineMode = enabled
                detailStack = emptyList()
            },
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            accentPreset = accentPreset,
            onAccentPresetChange = onAccentPresetChange,
            streamQualityKbps = streamQualityKbps,
            onStreamQualityChange = { kbps ->
                streamQualityKbps = kbps
                settingsStore.streamQualityKbps = kbps
            },
            audioSettings = audioSettings,
            onAudioSettingsChange = { updated ->
                audioSettings = updated
                settingsStore.audioSettings = updated
                // Apply EQ/ReplayGain to current playback now.
                playback.applyAudioSettings()
            },
            userEqPresets = userEqPresets,
            onSaveUserEqPreset = { preset ->
                settingsStore.saveUserEqPreset(preset)
                userEqPresets = settingsStore.userEqPresets()
            },
            onDeleteUserEqPreset = { name ->
                settingsStore.deleteUserEqPreset(name)
                userEqPresets = settingsStore.userEqPresets()
            },
            onSwitchAccount = { target ->
                accountStore.setActive(target.id)
                enterAccount(target)
            },
            onAddAccount = {
                showSettings = false
                addingAccount = true
            },
            onDeleteAccount = { target ->
                val wasActive = target.id == currentAccount.id
                playbackStateStore.clear(target.id)
                val next = accountStore.delete(target.id)
                accounts = accountStore.loadAll()
                if (wasActive) {
                    if (next != null) {
                        enterAccount(next)
                    } else {
                        playback.stop()
                        account = null
                        showSettings = false
                        detailStack = emptyList()
                    }
                }
            },
            downloadLocation = downloadLocation,
            onDownloadLocationChange = { location ->
                downloadLocation = location
                settingsStore.downloadLocation = location
            },
            cacheEnabled = cacheEnabled,
            onCacheEnabledChange = { enabled ->
                cacheEnabled = enabled
                settingsStore.cacheEnabled = enabled
            },
            cacheLimitGb = cacheLimitGb,
            onCacheLimitGbChange = { gb ->
                cacheLimitGb = gb
                settingsStore.cacheLimitGb = gb
            },
            onExportBackup = {
                Backup.export(
                    accounts = accountStore.loadAll(),
                    settings = settingsStore,
                    downloads = downloadManager.downloads,
                )
            },
            onImportBackup = { text ->
                val result = Backup.import(
                    text = text,
                    existingAccountIds = accountStore.loadAll()
                        .map { it.id }.toSet(),
                    settings = settingsStore,
                    downloadManager = downloadManager,
                )
                // Refresh in-memory settings from the restored values.
                onThemeModeChange(settingsStore.themeMode)
                onAccentPresetChange(settingsStore.accentPreset)
                streamQualityKbps = settingsStore.streamQualityKbps
                audioSettings = settingsStore.audioSettings
                userEqPresets = settingsStore.userEqPresets()
                offlineMode = settingsStore.offlineMode
                downloadLocation = settingsStore.downloadLocation
                cacheEnabled = settingsStore.cacheEnabled
                cacheLimitGb = settingsStore.cacheLimitGb
                homeSections = settingsStore.homeSections
                autoSelectEnabled = settingsStore.autoSelectEnabled
                externalLyricsChoice = settingsStore.externalLyricsChoice
                playback.applyAudioSettings()
                buildString {
                    append(
                        context.getString(
                            R.string.backup_import_done,
                            result.downloadsRegistered,
                        ),
                    )
                    if (result.downloadsMissing.isNotEmpty()) {
                        append(
                            context.getString(
                                R.string.backup_import_missing,
                                result.downloadsMissing.size,
                            ),
                        )
                    }
                    append(". ")
                    if (result.accountsAlreadyRegistered > 0) {
                        append(
                            context.getString(
                                R.string.backup_import_accounts,
                                result.accountsAlreadyRegistered,
                            ) + " ",
                        )
                    }
                    if (result.accountsNeedingLogin.isNotEmpty()) {
                        append(
                            context.getString(
                                R.string.backup_import_need_login,
                                result.accountsNeedingLogin
                                    .joinToString(", "),
                            ),
                        )
                    }
                }
            },
            homeSections = homeSections,
            onHomeSectionsChange = { updated ->
                homeSections = updated
                settingsStore.homeSections = updated
            },
            externalLyricsChoice = externalLyricsChoice,
            onExternalLyricsChoiceChange = { enabled ->
                externalLyricsChoice = enabled
                settingsStore.externalLyricsChoice = enabled
            },
            developerMode = developerMode,
            onDeveloperModeChange = { enabled ->
                developerMode = enabled
                settingsStore.developerMode = enabled
                if (!enabled) detailedLogEnabled = false
            },
            autoSelectEnabled = autoSelectEnabled,
            onAutoSelectChange = { enabled ->
                autoSelectEnabled = enabled
                settingsStore.autoSelectEnabled = enabled
            },
            detailedLogEnabled = detailedLogEnabled,
            onDetailedLogChange = { enabled ->
                detailedLogEnabled = enabled
                settingsStore.detailedLogEnabled = enabled
            },
            diagnostics = buildDiagnostics(
                context = context,
                serverName = session.server.name,
                serverKind = session.server.kind.name,
                offlineMode = offlineMode,
                playback = playback,
                downloadCount = downloadManager.downloads.size,
                detailedLogEnabled = detailedLogEnabled,
            ),
            onResetCategory = { categoryName ->
                // Per-category reset (spec 9.1): settings only,
                // never accounts/downloads/server data.
                when (categoryName) {
                    "PLAYBACK" -> {
                        streamQualityKbps = 0
                        settingsStore.streamQualityKbps = 0
                        autoSelectEnabled = true
                        settingsStore.autoSelectEnabled = true
                    }
                    "AUDIO" -> {
                        audioSettings = AudioSettings()
                        settingsStore.audioSettings = audioSettings
                        playback.applyAudioSettings()
                    }
                    "OFFLINE" -> {
                        offlineMode = false
                        settingsStore.offlineMode = false
                        downloadLocation = DownloadLocation.APP_PRIVATE
                        settingsStore.downloadLocation = downloadLocation
                    }
                    "STORAGE" -> {
                        cacheEnabled = true
                        settingsStore.cacheEnabled = true
                        cacheLimitGb = 5
                        settingsStore.cacheLimitGb = 5
                    }
                    "THEME" -> {
                        onThemeModeChange(ThemeMode.SYSTEM)
                        onAccentPresetChange(AccentPreset.ORANGE)
                    }
                    "HOME" -> {
                        homeSections = defaultHomeSections()
                        settingsStore.homeSections = homeSections
                    }
                    "LYRICS" -> {
                        externalLyricsChoice = false
                        settingsStore.externalLyricsChoice = false
                    }
                    "DEVELOPER" -> {
                        detailedLogEnabled = false
                        settingsStore.detailedLogEnabled = false
                        developerMode = false
                        settingsStore.developerMode = false
                    }
                }
                statusMessage = context.getString(R.string.status_settings_reset)
            },
            onBack = { showSettings = false },
        )
        return
    }

    if (showQueue) {
        QueueScreen(
            session = session,
            playback = playback,
            offlineMode = offlineMode,
            autoSelectEnabled = autoSelectEnabled,
            onAutoSelectChange = { enabled ->
                autoSelectEnabled = enabled
                settingsStore.autoSelectEnabled = enabled
            },
            onBack = { showQueue = false },
            onTrackMenu = { track -> trackMenu(track) },
        )
        return
    }
    if (showPlayer) {
        FullPlayerScreen(
            session = session,
            playback = playback,
            offlineMode = offlineMode,
            externalLyricsChoice = externalLyricsChoice,
            onExternalLyricsChoiceChange = { enabled ->
                externalLyricsChoice = enabled
                settingsStore.externalLyricsChoice = enabled
            },
            onBack = { showPlayer = false },
            onOpenQueue = { showQueue = true },
        )
        return
    }

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val accountHint = stringResource(R.string.top_account_hint)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClickLabel = accountHint) {
                            showAccountPanel = true
                        },
                ) {
                    Text(
                        text = session.server.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = session.credentials.username,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (offlineMode) {
                    Text(
                        text = stringResource(R.string.top_offline),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                // Settings entry (spec 9.1); logout lives there now.
                TextButton(onClick = { showSettings = true }) {
                    Text(stringResource(R.string.top_settings))
                }
            }
        },
        bottomBar = {
            Column {
                statusMessage?.let { message ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = message,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { statusMessage = null }) {
                            Text(stringResource(R.string.common_close))
                        }
                    }
                }
                if (!miniPlayerDismissed || playback.isPlaying) {
                    MiniPlayer(
                        session = session,
                        playback = playback,
                        offlineMode = offlineMode,
                        onOpenPlayer = { showPlayer = true },
                        onClose = {
                            // Close pauses local playback and shows
                            // the continue card (spec UI-03);
                            // queue/position/modes are preserved.
                            if (playback.isPlaying) {
                                playback.togglePlayPause()
                            }
                            miniPlayerDismissed = true
                        },
                    )
                }
                NavigationBar {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item && detailStack.isEmpty(),
                            onClick = {
                                tab = item
                                detailStack = emptyList()
                            },
                            // TODO(phase 5): proper icons; text labels
                            // keep us free of a new icon dependency.
                            icon = { Text(stringResource(item.labelRes)) },
                            label = { Text(stringResource(item.labelRes)) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            when (val detail = detailStack.lastOrNull()) {
                is Detail.AlbumDetail -> AlbumDetailScreen(
                    session = session,
                    album = detail.album,
                    currentTrackId = playback.currentTrack?.id,
                    isDownloaded = { track ->
                        downloadManager.isDownloaded(session.server, track.id)
                    },
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onPlayTracks = ::playTracks,
                    onTrackMenu = { track -> trackMenu(track) },
                    onDownloadAll = ::downloadTracks,
                )
                is Detail.PlaylistDetail -> PlaylistDetailScreen(
                    session = session,
                    playlist = detail.playlist,
                    currentTrackId = playback.currentTrack?.id,
                    isDownloaded = { track ->
                        downloadManager.isDownloaded(session.server, track.id)
                    },
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onPlayTracks = ::playTracks,
                    onTrackMenu = { track, _, remove ->
                        trackMenu(track, onRemoveFromPlaylist = remove)
                    },
                    onDownloadAll = ::downloadTracks,
                )
                is Detail.ArtistDetail -> ArtistDetailScreen(
                    session = session,
                    artist = detail.artist,
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onAlbumClick = { album ->
                        detailStack = detailStack + Detail.AlbumDetail(album)
                    },
                )
                null -> when {
                    // Offline: downloaded only, no network screens are
                    // composed at all (spec 4.3).
                    offlineMode && tab != Tab.DOWNLOADS -> OfflineLibraryScreen(
                        session = session,
                        downloads = downloadManager,
                        title = stringResource(tab.labelRes),
                        searchable = tab == Tab.SEARCH,
                        currentTrackId = playback.currentTrack?.id,
                        onPlayTracks = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                    )
                    tab == Tab.HOME -> HomeScreen(
                        session = session,
                        sections = homeSections,
                        continueListening = playback.currentTrack
                            ?.takeIf {
                                miniPlayerDismissed && !playback.isPlaying
                            }
                            ?.let { track ->
                                ContinueListening(
                                    track = track,
                                    positionMs = playback.positionMs,
                                    durationMs = playback.durationMs
                                        .takeIf { it > 0L }
                                        ?: (track.durationSeconds
                                            ?.times(1000L) ?: 0L),
                                    sourceName = session.server.name,
                                    coverUrl = if (offlineMode) {
                                        null
                                    } else {
                                        session.coverUrl(track.coverArtId)
                                    },
                                    onPlay = {
                                        miniPlayerDismissed = false
                                        ensureNotificationPermission()
                                        playback.togglePlayPause()
                                    },
                                )
                            },
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                    )
                    tab == Tab.SEARCH -> SearchScreen(
                        session = session,
                        currentTrackId = playback.currentTrack?.id,
                        isDownloaded = { track ->
                            downloadManager.isDownloaded(session.server, track.id)
                        },
                        onArtistClick = { artist ->
                            detailStack = listOf(Detail.ArtistDetail(artist))
                        },
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                        onPlayTracks = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                    )
                    tab == Tab.LIBRARY -> LibraryScreen(
                        session = session,
                        onArtistClick = { artist ->
                            detailStack = listOf(Detail.ArtistDetail(artist))
                        },
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                    )
                    tab == Tab.PLAYLISTS -> PlaylistsScreen(
                        session = session,
                        refreshKey = playlistRefresh,
                        onPlaylistClick = { playlist ->
                            detailStack = listOf(Detail.PlaylistDetail(playlist))
                        },
                    )
                    else -> DownloadsScreen(
                        session = session,
                        downloads = downloadManager,
                        offlineMode = offlineMode,
                        currentTrackId = playback.currentTrack?.id,
                        onPlayTracks = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                    )
                }
            }
        }
    }
}

/**
 * Mini player fixed above the tab bar (spec UI-03): cover, title,
 * artist, play/pause and progress. Tapping opens the full player.
 * No heart/download buttons here (spec 7).
 */
@Composable
private fun MiniPlayer(
    session: Session,
    playback: PlaybackController,
    offlineMode: Boolean,
    onOpenPlayer: () -> Unit,
    onClose: () -> Unit,
) {
    val track = playback.currentTrack ?: return

    LaunchedEffect(track.id, playback.isPlaying) {
        while (true) {
            playback.refreshPosition()
            delay(500L)
        }
    }

    val openPlayerLabel = stringResource(R.string.a11y_open_player)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClickLabel = openPlayerLabel, onClick = onOpenPlayer)
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CoverImage(
                coverUrl = if (offlineMode) null else session.coverUrl(track.coverArtId),
                label = track.album ?: track.title,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                track.artist?.let { artist ->
                    Text(
                        text = artist,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val previousLabel = stringResource(R.string.a11y_previous)
            val playPauseLabel = stringResource(
                if (playback.isPlaying) {
                    R.string.a11y_pause
                } else {
                    R.string.a11y_play
                },
            )
            val nextLabel = stringResource(R.string.a11y_next)
            TextButton(
                onClick = { playback.previous() },
                modifier = Modifier.semantics {
                    contentDescription = previousLabel
                },
            ) { Text("⏮") }
            TextButton(
                onClick = { playback.togglePlayPause() },
                modifier = Modifier.semantics {
                    contentDescription = playPauseLabel
                },
            ) {
                Text(if (playback.isPlaying) "❚❚" else "▶")
            }
            TextButton(
                onClick = { playback.next() },
                modifier = Modifier.semantics {
                    contentDescription = nextLabel
                },
            ) { Text("⏭") }
            val closeLabel = stringResource(R.string.a11y_close_mini_player)
            TextButton(
                onClick = onClose,
                modifier = Modifier.semantics {
                    contentDescription = closeLabel
                },
            ) { Text("⌄") }
        }
        val fraction = if (playback.durationMs > 0L) {
            (playback.positionMs.toFloat() / playback.durationMs.toFloat())
                .coerceIn(0f, 1f)
        } else {
            0f
        }
        LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

/**
 * Developer diagnostics (spec 9.6): app/OS/device, server kind,
 * playback and storage state. No password, token or stream/cover
 * URL is ever included.
 */
private fun buildDiagnostics(
    context: android.content.Context,
    serverName: String,
    serverKind: String,
    offlineMode: Boolean,
    playback: PlaybackController,
    downloadCount: Int,
    detailedLogEnabled: Boolean,
): String {
    val versionName = try {
        context.packageManager
            .getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (e: Exception) {
        "?"
    }
    val track = playback.currentTrack
    fun onOff(value: Boolean): String = context.getString(
        if (value) R.string.diag_on else R.string.diag_off,
    )
    return listOf(
        context.getString(R.string.diag_app, versionName),
        context.getString(
            R.string.diag_android,
            Build.VERSION.RELEASE, Build.VERSION.SDK_INT,
        ),
        context.getString(
            R.string.diag_device, Build.MANUFACTURER, Build.MODEL,
        ),
        context.getString(R.string.diag_server, serverName, serverKind),
        context.getString(R.string.diag_offline, onOff(offlineMode)),
        context.getString(
            R.string.diag_playback,
            context.getString(
                if (playback.isPlaying) {
                    R.string.diag_playing
                } else {
                    R.string.diag_paused
                },
            ),
        ),
        context.getString(
            R.string.diag_current_track,
            track?.title ?: context.getString(R.string.diag_none),
        ),
        context.getString(R.string.diag_queue, playback.queue.size),
        context.getString(
            R.string.diag_speed, playback.playbackSpeed.toString(),
        ),
        context.getString(R.string.diag_downloads, downloadCount),
        context.getString(
            R.string.diag_detailed_log, onOff(detailedLogEnabled),
        ),
    ).joinToString("\n")
}

/** Snapshots the controller state into [PlaybackStateStore]. */
private fun savePlaybackState(
    store: PlaybackStateStore,
    accountId: String,
    playback: PlaybackController,
) {
    if (playback.queue.isEmpty()) return
    playback.refreshPosition()
    store.save(
        SavedPlaybackState(
            accountId = accountId,
            queue = playback.queue,
            currentIndex = playback.currentIndex,
            positionMs = playback.positionMs,
            shuffleEnabled = playback.shuffleEnabled,
            repeatMode = playback.repeatMode,
            playbackSpeed = playback.playbackSpeed,
        ),
    )
}
