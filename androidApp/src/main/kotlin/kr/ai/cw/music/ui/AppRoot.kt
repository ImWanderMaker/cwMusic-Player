package kr.ai.cw.music.ui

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
private enum class Tab(val label: String) {
    HOME("홈"),
    SEARCH("검색"),
    LIBRARY("보관함"),
    PLAYLISTS("플레이리스트"),
    DOWNLOADS("다운로드"),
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
    var addToPlaylistTrack by remember { mutableStateOf<Track?>(null) }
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
        // Switching accounts stops local playback and shows only the
        // new active account's library (spec section 2).
        playback.stop()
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
        ensureNotificationPermission()
        if (offlineMode) {
            val downloaded = tracks.filter {
                downloadManager.isDownloaded(session.server, it.id)
            }
            if (downloaded.isEmpty()) {
                statusMessage = "오프라인 모드에서는 다운로드한 곡만 재생할 수 있습니다."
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
            statusMessage = "오프라인 모드에서는 다운로드할 수 없습니다."
            return
        }
        val pending = tracks.filterNot {
            downloadManager.isDownloaded(session.server, it.id)
        }
        if (pending.isEmpty()) {
            statusMessage = "이미 다운로드한 곡입니다."
            return
        }
        downloadManager.enqueue(session.server, pending) { track ->
            client.downloadUrl(session.server, session.credentials, track.id)
        }
        statusMessage = "${pending.size}곡 다운로드를 시작했습니다."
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
                    statusMessage =
                        "오프라인 모드에서는 다운로드한 곡만 재생할 수 있습니다."
                } else {
                    playback.playNow(track, ::streamUrl, ::coverUrl)
                }
            },
            onPlayNext = {
                ensureNotificationPermission()
                if (offlineMode && !downloaded) {
                    statusMessage =
                        "오프라인 모드에서는 다운로드한 곡만 재생할 수 있습니다."
                } else {
                    playback.playNext(track, ::streamUrl, ::coverUrl)
                }
            },
            onPlayLast = {
                ensureNotificationPermission()
                if (offlineMode && !downloaded) {
                    statusMessage =
                        "오프라인 모드에서는 다운로드한 곡만 재생할 수 있습니다."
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
                    statusMessage = "다운로드를 삭제했습니다."
                } else {
                    downloadTracks(listOf(track))
                }
            },
            onRemoveFromPlaylist = onRemoveFromPlaylist,
        )
    }


    // Playback reporting (spec section 7): now-playing on track
    // start, counted play at min(50%, 4 min). This device is the
    // output device (Connect remote mode does not exist yet), so
    // reporting here is correct; offline reports are queued and
    // flushed when back online (spec 4.3).
    val playingTrack = playback.currentTrack
    LaunchedEffect(playingTrack?.id, currentAccount.id, offlineMode) {
        val track = playingTrack ?: return@LaunchedEffect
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
                externalLyricsChoice = settingsStore.externalLyricsChoice
                playback.applyAudioSettings()
                buildString {
                    append("복원이 끝났습니다. ")
                    append("다운로드 ${result.downloadsRegistered}곡 등록")
                    if (result.downloadsMissing.isNotEmpty()) {
                        append(", 파일이 없어 ${result.downloadsMissing.size}곡 누락")
                    }
                    append(". ")
                    if (result.accountsAlreadyRegistered > 0) {
                        append(
                            "계정 ${result.accountsAlreadyRegistered}개는 " +
                                "이미 등록돼 있습니다. ",
                        )
                    }
                    if (result.accountsNeedingLogin.isNotEmpty()) {
                        append(
                            "다시 로그인이 필요한 계정: " +
                                result.accountsNeedingLogin.joinToString(", ") +
                                " (계정 추가에서 로그인하세요)",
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
                statusMessage = "설정을 기본값으로 초기화했습니다."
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
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable { showAccountPanel = true },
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
                        text = "오프라인",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                // Settings entry (spec 9.1); logout lives there now.
                TextButton(onClick = { showSettings = true }) {
                    Text("⚙ 설정")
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
                            Text("닫기")
                        }
                    }
                }
                MiniPlayer(
                    session = session,
                    playback = playback,
                    offlineMode = offlineMode,
                    onOpenPlayer = { showPlayer = true },
                )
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
                            icon = { Text(item.label) },
                            label = { Text(item.label) },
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
                        title = tab.label,
                        searchable = tab == Tab.SEARCH,
                        currentTrackId = playback.currentTrack?.id,
                        onPlayTracks = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                    )
                    tab == Tab.HOME -> HomeScreen(
                        session = session,
                        sections = homeSections,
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
) {
    val track = playback.currentTrack ?: return

    LaunchedEffect(track.id, playback.isPlaying) {
        while (true) {
            playback.refreshPosition()
            delay(500L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenPlayer)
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
            TextButton(onClick = { playback.previous() }) { Text("⏮") }
            TextButton(onClick = { playback.togglePlayPause() }) {
                Text(if (playback.isPlaying) "❚❚" else "▶")
            }
            TextButton(onClick = { playback.next() }) { Text("⏭") }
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
    return listOf(
        "앱: cwMusic Player " + versionName,
        "Android: " + Build.VERSION.RELEASE +
            " (API " + Build.VERSION.SDK_INT + ")",
        "기기: " + Build.MANUFACTURER + " " + Build.MODEL,
        "서버: " + serverName + " (" + serverKind + ")",
        "오프라인 모드: " + if (offlineMode) "켜짐" else "꺼짐",
        "재생 상태: " + if (playback.isPlaying) "재생 중" else "일시정지/정지",
        "현재 곡: " + (track?.title ?: "없음"),
        "대기열: " + playback.queue.size + "곡",
        "재생 속도: " + playback.playbackSpeed + "x",
        "다운로드 등록: " + downloadCount + "곡",
        "상세 기록: " + if (detailedLogEnabled) "켜짐" else "꺼짐",
    ).joinToString("\n")
}
