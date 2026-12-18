package kr.ai.cw.music.ui

import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.collectAsState
import kr.ai.cw.music.playback.StreamRecovery
import androidx.compose.material3.SnackbarHostState

import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.runtime.rememberUpdatedState

import kr.ai.cw.music.R
import kr.ai.cw.music.playback.PlaybackService
import kr.ai.cw.music.data.StartScreen
import kr.ai.cw.music.data.RoamingPolicy
import kr.ai.cw.music.data.OrientationLock
import kr.ai.cw.music.data.NetworkPolicy
import kr.ai.cw.music.data.NetworkKind
import kr.ai.cw.music.data.DownloadNetworkPolicy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.AlertDialog
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode as AnimationRepeatMode
import androidx.compose.animation.core.LinearEasing
import android.view.WindowManager
import android.content.pm.ActivityInfo
import android.content.Intent
import android.app.Activity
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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.ai.cw.music.data.AccountStore
import kr.ai.cw.music.data.AccentPreset
import kr.ai.cw.music.data.PendingScrobble
import kr.ai.cw.music.data.PlaybackStateStore
import kr.ai.cw.music.data.SavedPlaybackState
import kr.ai.cw.music.data.ThemeMode
import kr.ai.cw.music.data.DownloadManager
import kr.ai.cw.music.data.LibraryPrefs
import kr.ai.cw.music.data.SavedAccount
import kr.ai.cw.music.data.AudioSettings
import kr.ai.cw.music.data.Backup
import kr.ai.cw.music.data.DownloadLocation
import kr.ai.cw.music.data.defaultHomeSections
import kr.ai.cw.music.data.SettingsStore
import kr.ai.cw.music.data.UserEqPreset
import kr.ai.cw.music.data.AppLanguage
import kr.ai.cw.music.data.DataReset
import kr.ai.cw.music.data.DiagnosticsLog
import kr.ai.cw.music.data.EndPolicy
import kr.ai.cw.music.data.LibrarySyncStatus
import kr.ai.cw.music.data.LibrarySyncStore
import kr.ai.cw.music.data.MultiDeviceMode
import kr.ai.cw.music.data.ServerFailurePolicy
import kr.ai.cw.music.data.UpdateChecker
import kr.ai.cw.music.data.UpdateCheckResult
import kr.ai.cw.music.data.buildDiagnosticsZip
import kr.ai.cw.music.data.settingsSummary
import kr.ai.cw.music.data.syncLibrary
import kr.ai.cw.music.data.toAppError
import kr.ai.cw.music.playback.PlaybackController
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.model.UserRoles
import kr.ai.cw.music.shared.navidrome.NavidromeResult
import kr.ai.cw.music.shared.navidrome.createNavidromeClient
import kr.ai.cw.music.connect.ConnectManager
import kr.ai.cw.music.connect.ConnectSettingsConsent
import kr.ai.cw.music.connect.ConnectStatus
import kr.ai.cw.music.shared.model.ServerKind
import org.json.JSONArray
import org.json.JSONObject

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
    data class GenreDetail(val genre: String) : Detail
}

/**
 * App root: restores the last account (auto-login, spec section 2),
 * otherwise shows login. After login shows the five bottom tabs with
 * the mini player fixed above them (spec UI-02/UI-03). Tapping the
 * mini player opens the full player (UI-01); system back returns
 * from queue -> full player -> detail stack -> tabs.
 */
@Composable
fun AppRoot(openPlayerRequests: Int = 0) {
    val context = LocalContext.current
    val settingsStore = remember { SettingsStore(context) }
    var themeMode by remember { mutableStateOf(settingsStore.themeMode) }
    var accentPreset by remember { mutableStateOf(settingsStore.accentPreset) }
    var customAccentArgb by remember {
        mutableStateOf(settingsStore.customAccentArgb)
    }
    CwMusicTheme(
        themeMode = themeMode,
        accentPreset = accentPreset,
        customAccentArgb = customAccentArgb,
    ) {
        // Edge-to-edge (enforced on Android 15+ with targetSdk
        // 35): pad the whole UI by the safe-drawing insets so
        // no screen draws under the status/navigation bars,
        // and consume them so Scaffold/NavigationBar inside do
        // not pad a second time. The Surface background itself
        // still fills the window behind the bars.
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.background,
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .consumeWindowInsets(WindowInsets.safeDrawing),
            ) {
            val notices = remember { SnackbarHostState() }
            val noticeScope = rememberCoroutineScope()
            val failure by StreamRecovery.failure.collectAsState()
            val retryLabel = stringResource(R.string.common_retry)
            val failedMessage = stringResource(R.string.stream_failed)
            LaunchedEffect(failure) {
                val event = failure ?: return@LaunchedEffect
                notices.currentSnackbarData?.dismiss()
                val result = notices.showSnackbar(
                    message = failedMessage, actionLabel = retryLabel,
                    duration = androidx.compose.material3.SnackbarDuration.Long,
                )
                if (StreamRecovery.failure.value === event) {
                    StreamRecovery.failure.value = null
                    if (result == androidx.compose.material3.SnackbarResult.ActionPerformed) event.retry()
                }
            }
            val offlineState = remember { mutableStateOf(settingsStore.offlineMode) }
            androidx.compose.runtime.CompositionLocalProvider(LocalCoverOffline provides offlineState.value) {
                AppContent(
                    offlineState = offlineState,
                    notifyUser = { message ->
                        noticeScope.launch {
                            notices.currentSnackbarData?.dismiss()
                            notices.showSnackbar(message)
                        }
                    },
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
                        // Last applied wins (spec UI-17).
                        customAccentArgb = -1L
                        settingsStore.customAccentArgb = -1L
                    },
                    customAccentArgb = customAccentArgb,
                    onCustomAccentChange = { argb ->
                        customAccentArgb = argb
                        settingsStore.customAccentArgb = argb
                    },
                    openPlayerRequests = openPlayerRequests,
                )
            }
            SnackbarHost(
                hostState = notices,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 80.dp),
            )
            }
        }
    }
}

@Composable
private fun AppContent(
    offlineState: androidx.compose.runtime.MutableState<Boolean>,
    notifyUser: (String) -> Unit,
    settingsStore: SettingsStore,
    themeMode: ThemeMode,
    onThemeModeChange: (ThemeMode) -> Unit,
    accentPreset: AccentPreset,
    onAccentPresetChange: (AccentPreset) -> Unit,
    customAccentArgb: Long,
    onCustomAccentChange: (Long) -> Unit,
    openPlayerRequests: Int = 0,
) {
    val context = LocalContext.current
    val accountStore = remember { AccountStore(context) }
    val playbackStateStore = remember { PlaybackStateStore(context) }
    val downloadManager = remember { DownloadManager(context) }
    LaunchedEffect(context.applicationContext) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            kr.ai.cw.music.data.CoverCache.usage(context.applicationContext)
        }
    }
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
    var wifiQualityKbps by remember {
        mutableStateOf(settingsStore.wifiQualityKbps)
    }
    var mobileQualityKbps by remember {
        mutableStateOf(settingsStore.mobileQualityKbps)
    }
    var roamingPolicy by remember {
        mutableStateOf(settingsStore.roamingPolicy)
    }
    var downloadNetworkPolicy by remember {
        mutableStateOf(settingsStore.downloadNetworkPolicy)
    }
    var concurrentDownloads by remember {
        mutableStateOf(settingsStore.concurrentDownloads)
    }
    var downloadSafTreeUri by remember {
        mutableStateOf(settingsStore.downloadSafTreeUri)
    }
    var keepScreenOn by remember {
        mutableStateOf(settingsStore.keepScreenOn)
    }
    var orientationLock by remember {
        mutableStateOf(settingsStore.orientationLock)
    }
    var startScreen by remember {
        mutableStateOf(settingsStore.startScreen)
    }
    var doubleTapFavorite by remember {
        mutableStateOf(settingsStore.doubleTapFavorite)
    }
    var previousAlways by remember {
        mutableStateOf(settingsStore.previousAlways)
    }
    var lyricsFontScale by remember {
        mutableStateOf(settingsStore.lyricsFontScale)
    }
    var lyricsSyncOffsetMs by remember {
        mutableStateOf(settingsStore.lyricsSyncOffsetMs)
    }
    var networkKind by remember {
        mutableStateOf(NetworkPolicy.currentKind(context))
    }
    var minimumSplashElapsed by remember { mutableStateOf(false) }
    var startupReady by remember { mutableStateOf(false) }
    var showSyncBanner by remember {
        mutableStateOf(!settingsStore.initialSyncDone)
    }
    var pendingDownloadChoice by remember {
        mutableStateOf<List<Track>?>(null)
    }
    var confirmDeleteDownload by remember {
        mutableStateOf<Track?>(null)
    }
    var audioSettings by remember {
        mutableStateOf(settingsStore.audioSettings)
    }
    var userEqPresets by remember {
        mutableStateOf(settingsStore.userEqPresets())
    }
    var eqDevicePresets by remember {
        mutableStateOf(settingsStore.eqDevicePresets())
    }
    var tab by remember {
        mutableStateOf(
            when (settingsStore.startScreen) {
                StartScreen.LAST -> Tab.entries.firstOrNull {
                    it.name == settingsStore.lastTabName
                } ?: Tab.HOME
                StartScreen.HOME -> Tab.HOME
                StartScreen.SEARCH -> Tab.SEARCH
                StartScreen.LIBRARY -> Tab.LIBRARY
                StartScreen.PLAYLISTS -> Tab.PLAYLISTS
                StartScreen.DOWNLOADS -> Tab.DOWNLOADS
            },
        )
    }
    var detailStack by remember { mutableStateOf<List<Detail>>(emptyList()) }
    // Hoisted so back from a detail returns to the same
    // library category list.
    var libraryCategory by remember {
        mutableStateOf<LibraryCategory?>(null)
    }
    var showPlayer by remember { mutableStateOf(false) }
    // Notification / lock-screen / widget tap: open the full
    // player, including when the app was already running.
    LaunchedEffect(openPlayerRequests) {
        if (openPlayerRequests > 0) {
            showPlayer = true
        }
    }
    var showQueue by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }
    // Manual offline mode persists across relaunch (spec 4.3).
    var offlineMode by offlineState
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
    var gaplessEnabled by remember {
        mutableStateOf(settingsStore.gaplessEnabled)
    }
    var endPolicy by remember { mutableStateOf(settingsStore.endPolicy) }
    var repeatDefault by remember {
        mutableStateOf(settingsStore.repeatDefault)
    }
    var shuffleDefault by remember {
        mutableStateOf(settingsStore.shuffleDefault)
    }
    var serverFailurePolicy by remember {
        mutableStateOf(settingsStore.serverFailurePolicy)
    }
    var appLanguage by remember {
        mutableStateOf(settingsStore.appLanguage)
    }
    var multiMode by remember {
        mutableStateOf(settingsStore.multiDeviceMode)
    }
    var connectServerUrl by remember {
        mutableStateOf(settingsStore.connectServerUrl)
    }
    var deviceName by remember {
        mutableStateOf(settingsStore.deviceName)
    }
    var updateNotifyEnabled by remember {
        mutableStateOf(settingsStore.updateNotifyEnabled)
    }
    var tvScreensaverEnabled by remember {
        mutableStateOf(settingsStore.tvScreensaverEnabled)
    }
    var tvScreensaverMinutes by remember {
        mutableStateOf(settingsStore.tvScreensaverMinutes)
    }
    var libraryStatus by remember {
        mutableStateOf(LibrarySyncStatus())
    }
    var syncProgressCount by remember { mutableStateOf(0) }
    var defaultsApplied by remember { mutableStateOf(false) }
    var askOfflineSwitch by remember { mutableStateOf(false) }
    var autoOfflineActive by remember { mutableStateOf(false) }
    // Mini player closed (spec UI-03): the continue-listening
    // card replaces it on home; mutually exclusive.
    var miniPlayerDismissed by remember { mutableStateOf(false) }
    var addToPlaylistTracks by remember {
        mutableStateOf<List<Track>?>(null)
    }
    var shareRequest by remember { mutableStateOf<ShareRequest?>(null) }
    var detailsTrack by remember { mutableStateOf<Track?>(null) }
    // Session-local rating/star overrides so menus reflect changes
    // made from any screen before the next server re-query.
    var ratingOverrides by remember {
        mutableStateOf<Map<String, Int?>>(emptyMap())
    }
    var starredOverrides by remember(account?.id) {
        mutableStateOf<Map<String, Boolean>>(emptyMap())
    }
    val libraryPrefs = remember { LibraryPrefs(context) }
    val uiScope = rememberCoroutineScope()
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

    // Network changes drive quality/download policy (3.1/4.2).
    DisposableEffect(context) {
        val unregister = NetworkPolicy.observe(context) {
            networkKind = NetworkPolicy.currentKind(context)
        }
        onDispose { unregister() }
    }
    LaunchedEffect(Unit) {
        delay(1_500L)
        minimumSplashElapsed = true
        delay(1_500L)
        startupReady = true
    }
    LaunchedEffect(tab) {
        settingsStore.lastTabName = tab.name
    }
    // Keep-screen-on + orientation lock (spec 9.1 category 9).
    val activity = context as? Activity
    DisposableEffect(keepScreenOn, orientationLock, activity) {
        val window = activity?.window
        if (keepScreenOn) {
            window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window?.clearFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            )
        }
        activity?.requestedOrientation = when (orientationLock) {
            OrientationLock.AUTO ->
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            OrientationLock.PORTRAIT ->
                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            OrientationLock.LANDSCAPE ->
                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        onDispose {
            window?.clearFlags(
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
            )
            activity?.requestedOrientation =
                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(playback.isConnected) {
        if (playback.isConnected) startupReady = true
    }
    if (!minimumSplashElapsed || !startupReady) {
        SplashScreen()
        return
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
        libraryCategory = null
        showPlayer = false
        showQueue = false
        showSettings = false
        showAccountPanel = false
        addingAccount = false
    }

    val currentAccount = account
    var showTvQrLogin by remember { mutableStateOf(false) }
    if (showTvQrLogin) {
        TvQrLoginScreen(
            onLogin = { saved ->
                accountStore.save(saved)
                showTvQrLogin = false
                enterAccount(saved)
            },
            onCancel = { showTvQrLogin = false },
        )
        return
    }
    if (currentAccount == null || addingAccount) {
        Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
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
        }
        // TV에서는 QR 승인 로그인을 함께 제공한다.
        if (context.packageManager.hasSystemFeature(
                android.content.pm.PackageManager.FEATURE_LEANBACK,
            )
        ) {
            TextButton(
                onClick = { showTvQrLogin = true },
                modifier = Modifier.padding(16.dp),
            ) {
                Text(stringResource(R.string.connect_tv_qr_login))
            }
        }
        }
        return
    }

    val session = remember(currentAccount, client) {
        Session(
            server = currentAccount.server,
            credentials = currentAccount.credentials,
            client = client,
        )
    }
    // Search query/results survive tab switches (spec UI-10).
    val searchState = remember(session) { SearchUiState() }
    // Account roles gate share/download UI (Player 8.2); unknown
    // (null) never blocks, only a known false does.
    var userRoles by remember(session) {
        mutableStateOf<UserRoles?>(null)
    }
    DownloadMaintenance(
        session, downloadManager, settingsStore, offlineMode, networkKind,
        downloadNetworkPolicy, userRoles,
    ) { userRoles = it }

    // Library local sync (spec 9.5/9.13): stored data is shown
    // first, sync runs in the background on launch and on return
    // to the foreground, never in manual offline mode. Progress
    // is a fetched-track count, not an invented percentage.
    val librarySyncStore = remember { LibrarySyncStore(context) }

    // Re-recognise downloads already in the shared
    // Music/cwMusic folder (e.g. left behind by a previous
    // install): scan on session start, after each library
    // sync (better server matching), and when the download
    // tab is opened. Files from a previous install are only
    // visible with the audio-read permission, asked once when
    // the download tab is first opened.
    fun scanSharedDownloads() {
        uiScope.launch {
            val known = try {
                librarySyncStore.tracks(session.scope)
            } catch (e: Exception) {
                emptyList()
            }
            downloadManager.scanSharedDownloads(
                session.server, known,
            )
        }
    }
    var askedAudioPermission by remember { mutableStateOf(false) }
    val audioPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { scanSharedDownloads() }
    fun audioReadPermission(): String =
        if (Build.VERSION.SDK_INT >= 33) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    LaunchedEffect(session) {
        scanSharedDownloads()
    }
    LaunchedEffect(tab, session) {
        if (tab != Tab.DOWNLOADS) return@LaunchedEffect
        val permission = audioReadPermission()
        if (context.checkSelfPermission(permission) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            scanSharedDownloads()
        } else if (!askedAudioPermission) {
            askedAudioPermission = true
            audioPermission.launch(permission)
        } else {
            // Denied earlier: still scan, this install's own
            // files are visible without the permission.
            scanSharedDownloads()
        }
    }

    fun runLibrarySync(
        full: Boolean,
        manual: Boolean,
        onProgress: (Int) -> Unit = {},
        onDone: (LibrarySyncStatus?, String?) -> Unit = { _, _ -> },
    ) {
        if (offlineMode && !manual) {
            onDone(null, null)
            return
        }
        uiScope.launch {
            val result = syncLibrary(
                store = librarySyncStore,
                client = client,
                server = session.server,
                credentials = session.credentials,
                scope = session.scope,
                onProgress = { count ->
                    syncProgressCount = count
                    onProgress(count)
                },
            )
            when (result) {
                is NavidromeResult.Success -> {
                    libraryStatus = result.value
                    showSyncBanner = false
                    settingsStore.initialSyncDone = true
                    // Fresh library index: upgrade any scanned
                    // local-only downloads to server tracks.
                    scanSharedDownloads()
                    if (autoOfflineActive) {
                        // Server recovered: return online (9.11).
                        // Manual offline is never auto-cleared.
                        autoOfflineActive = false
                        offlineMode = false
                        settingsStore.offlineMode = false
                    }
                    onDone(result.value, null)
                }
                is NavidromeResult.Failure -> {
                    libraryStatus = librarySyncStore.status(session.scope)
                    showSyncBanner = false
                    DiagnosticsLog.record(
                        context,
                        "library sync failed: " +
                            result.toAppError().code.name,
                    )
                    val code = result.toAppError().code
                    if (!manual && !offlineMode &&
                        code == kr.ai.cw.music.data.AppErrorCode
                            .MUSIC_UNAVAILABLE
                    ) {
                        when (serverFailurePolicy) {
                            ServerFailurePolicy.AUTO_OFFLINE -> {
                                autoOfflineActive = true
                                offlineMode = true
                                settingsStore.offlineMode = true
                                statusMessage = context.getString(
                                    R.string.error_music_unavailable,
                                )
                            }
                            ServerFailurePolicy.STOP -> playback.pause()
                            ServerFailurePolicy.ASK ->
                                askOfflineSwitch = true
                        }
                    }
                    onDone(
                        null,
                        context.getString(
                            result.toAppError().code.messageRes,
                        ),
                    )
                }
            }
        }
    }
    LaunchedEffect(session) {
        libraryStatus = librarySyncStore.status(session.scope)
        if (!offlineMode) {
            if (!settingsStore.initialSyncDone) showSyncBanner = true
            runLibrarySync(full = false, manual = false)
        } else {
            showSyncBanner = false
        }
    }
    // Foreground return re-syncs (spec 9.5); first resume is the
    // launch sync above, so it is skipped.
    DisposableEffect(session, offlineMode) {
        var firstResume = true
        val activityRef = context as? Activity
        val observer = androidx.lifecycle.LifecycleEventObserver {
                _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                networkKind = NetworkPolicy.currentKind(context)
                if (firstResume) {
                    firstResume = false
                } else if (!offlineMode) {
                    runLibrarySync(full = false, manual = false)
                }
            }
        }
        val lifecycle = (activityRef as?
            androidx.activity.ComponentActivity)?.lifecycle
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    // Update notification (spec 9.7): inform only, never install.
    LaunchedEffect(Unit) {
        if (settingsStore.updateNotifyEnabled) {
            val versionName = try {
                context.packageManager
                    .getPackageInfo(context.packageName, 0)
                    .versionName ?: "0.1.0"
            } catch (e: Exception) {
                "0.1.0"
            }
            val result = UpdateChecker.check(versionName)
            if (result is UpdateCheckResult.Available) {
                statusMessage = context.getString(
                    R.string.settings_info_update_available,
                    result.release.version,
                )
            }
        }
    }
    if (askOfflineSwitch) {
        AlertDialog(
            onDismissRequest = { askOfflineSwitch = false },
            title = {
                Text(stringResource(R.string.error_music_unavailable))
            },
            text = {
                Text(
                    stringResource(
                        R.string.settings_offline_failure_ask,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        askOfflineSwitch = false
                        autoOfflineActive = true
                        offlineMode = true
                        settingsStore.offlineMode = true
                    },
                ) { Text(stringResource(R.string.common_save)) }
            },
            dismissButton = {
                TextButton(onClick = { askOfflineSwitch = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    // Effective streaming cap for the current network (spec
    // 3.1): Wi-Fi/mobile split, roaming policy, Auto (-1).
    // Null = streaming blocked; downloads still play.
    fun effectiveQualityKbps(): Int? = when (networkKind) {
        NetworkKind.WIFI, NetworkKind.OTHER ->
            wifiQualityKbps.takeIf { it >= 0 } ?: 0
        NetworkKind.MOBILE ->
            mobileQualityKbps.takeIf { it >= 0 } ?: 192
        NetworkKind.ROAMING -> when (roamingPolicy) {
            RoamingPolicy.BLOCK -> null
            RoamingPolicy.USE_MOBILE_QUALITY ->
                mobileQualityKbps.takeIf { it >= 0 } ?: 192
            RoamingPolicy.USE_WIFI_QUALITY ->
                wifiQualityKbps.takeIf { it >= 0 } ?: 0
        }
        NetworkKind.OFFLINE -> null
    }

    // Local file first when downloaded (spec section 4); offline
    // never falls back to the network (spec 4.3).
    fun streamUrl(track: Track): String =
        downloadManager.localUri(session.server, track.id)
            ?: client.streamUrl(
                session.server,
                session.credentials,
                track.id,
                maxBitRateKbps = effectiveQualityKbps()
                    ?.takeIf { it > 0 },
            )

    fun coverUrl(track: Track): String? =
        if (offlineMode) null else session.coverUrl(track.coverArtId)

    // 공유 대기열 항목 식별자이다.
    val connectEntryIds = remember(session) { ConnectEntryIds() }
    val connectState = ConnectManager.state.value
    val isRemote = connectState.status == ConnectStatus.REMOTE
    LaunchedEffect(session, offlineMode, isRemote, playback.queue, playback.currentIndex,
        playback.shuffleMode, playback.repeatMode, playback.isPlaying) {
        if (!offlineMode && !isRemote && playback.isPlaying) {
            delay(500)
            val next = playback.nextTrackForCover() ?: return@LaunchedEffect
            val url = session.coverUrl(next.coverArtId, 800) ?: return@LaunchedEffect
            kr.ai.cw.music.data.CoverCache.load(context.applicationContext, url, false)
        }
    }

    fun playTracks(tracks: List<Track>, startIndex: Int) {
        val selected = tracks.getOrNull(startIndex) ?: return
        // 리모컨이면 출력 기기를 유지하고 대기열과 재생을 원격으로 보낸다.
        if (isRemote) {
            val ids = connectEntryIds.renew(tracks.size)
            val items = JSONArray()
            tracks.forEachIndexed { index, track ->
                items.put(
                    JSONObject()
                        .put("entryId", ids[index])
                        .put("songId", track.id)
                        .put("source", "manual")
                        .put("originalIndex", index),
                )
            }
            ConnectManager.sendCommand(
                "queue.replace",
                JSONObject()
                    .put("items", items)
                    .put("entryId", ids[startIndex]),
            )
            ConnectManager.sendCommand(
                "play",
                JSONObject().put("entryId", ids[startIndex]),
            )
            miniPlayerDismissed = false
            return
        }
        networkKind = NetworkPolicy.currentKind(context)
        val localOnly = offlineMode || effectiveQualityKbps() == null
        if (localOnly && downloadManager.localUri(session.server, selected.id) == null) {
            notifyUser(context.getString(when {
                offlineMode -> R.string.status_offline_play_only
                networkKind == NetworkKind.ROAMING -> R.string.status_roaming_blocked
                else -> R.string.status_stream_blocked
            }))
            return
        }
        miniPlayerDismissed = false
        if (!defaultsApplied) {
            // Repeat/shuffle defaults for the first queue (9.1-3);
            // later user toggles are never overridden.
            defaultsApplied = true
            try {
                playback.applyRepeatMode(
                    kr.ai.cw.music.playback.RepeatMode
                        .valueOf(repeatDefault),
                )
            } catch (e: IllegalArgumentException) {
                // Unknown stored value: keep current mode.
            }
            try {
                playback.applyShuffleMode(
                    kr.ai.cw.music.playback.ShuffleMode
                        .valueOf(shuffleDefault),
                )
            } catch (e: IllegalArgumentException) {
                // Unknown stored value: keep current mode.
            }
        }
        ensureNotificationPermission()
        // 출력 기기이면 공유 대기열을 서버에 반영한다.
        if (ConnectManager.isOutput) {
            val ids = connectEntryIds.renew(tracks.size)
            val items = JSONArray()
            tracks.forEachIndexed { index, track ->
                items.put(
                    JSONObject()
                        .put("entryId", ids[index])
                        .put("songId", track.id)
                        .put("source", "manual")
                        .put("originalIndex", index),
                )
            }
            ConnectManager.sendCommand(
                "queue.replace",
                JSONObject()
                    .put("items", items)
                    .put("entryId", ids[startIndex]),
            )
        }
        if (localOnly) {
            var start = 0
            val downloaded = tracks.filterIndexed { index, track ->
                val available = track.id == selected.id || downloadManager.isDownloaded(session.server, track.id)
                if (available && index < startIndex) start++
                available
            }
            playback.playQueue(downloaded, start, ::streamUrl, ::coverUrl)
        } else {
            playback.playQueue(tracks, startIndex, ::streamUrl, ::coverUrl)
        }
    }

    // ---- Connect 연동 ----
    // 공유 설정을 서버 항목으로 만든다. 기기별 설정은 제외한다.
    fun sharedSettingsJson(): JSONArray {
        val changes = JSONArray()
        fun put(key: String, value: Any) {
            changes.put(
                JSONObject()
                    .put("key", key)
                    .put("value", value)
                    .put("changedAtMs", System.currentTimeMillis()),
            )
        }
        put("theme", themeMode.name)
        put(
            "accentColor",
            JSONObject()
                .put("preset", accentPreset.name)
                .put("customArgb", customAccentArgb),
        )
        put("autoSelect", autoSelectEnabled)
        put("gaplessEnabled", gaplessEnabled)
        put("endPolicy", endPolicy.name)
        put("previousButton", previousAlways)
        put("repeatDefault", repeatDefault)
        put("shuffleDefault", shuffleDefault)
        put(
            "lyrics",
            JSONObject()
                .put("fontScale", lyricsFontScale.toDouble())
                .put("syncOffsetMs", lyricsSyncOffsetMs),
        )
        put(
            "homeLayout",
            JSONArray().apply {
                homeSections.forEach { section ->
                    put(
                        JSONObject()
                            .put("id", section.section.name)
                            .put("visible", section.visible),
                    )
                }
            },
        )
        put(
            "eqPresets",
            JSONArray().apply {
                userEqPresets.forEach { preset ->
                    put(
                        JSONObject()
                            .put("name", preset.name)
                            .put(
                                "bands",
                                JSONArray().apply {
                                    preset.bandGainsDb.forEach {
                                        put(it.toDouble())
                                    }
                                },
                            )
                            .put("preamp", preset.preampDb.toDouble()),
                    )
                }
            },
        )
        return changes
    }

    // 서버 공유 설정을 이 기기에 적용한다.
    fun applySharedSettings(items: JSONArray) {
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            val key = item.optString("key")
            when (key) {
                "theme" -> try {
                    val mode = ThemeMode.valueOf(item.optString("value"))
                    onThemeModeChange(mode)
                } catch (e: IllegalArgumentException) {
                    // 모르는 값은 무시한다.
                }
                "accentColor" -> {
                    val value = item.optJSONObject("value")
                    if (value != null) {
                        try {
                            onAccentPresetChange(
                                AccentPreset.valueOf(
                                    value.optString("preset"),
                                ),
                            )
                        } catch (e: IllegalArgumentException) {
                            // 모르는 값은 무시한다.
                        }
                        onCustomAccentChange(
                            value.optLong("customArgb", -1L),
                        )
                    }
                }
                "autoSelect" -> {
                    autoSelectEnabled = item.optBoolean("value")
                    settingsStore.autoSelectEnabled = autoSelectEnabled
                }
                "gaplessEnabled" -> {
                    gaplessEnabled = item.optBoolean("value")
                    settingsStore.gaplessEnabled = gaplessEnabled
                }
                "endPolicy" -> try {
                    endPolicy = EndPolicy.valueOf(item.optString("value"))
                    settingsStore.endPolicy = endPolicy
                } catch (e: IllegalArgumentException) {
                    // 모르는 값은 무시한다.
                }
                "previousButton" -> {
                    previousAlways = item.optBoolean("value")
                    settingsStore.previousAlways = previousAlways
                }
                "repeatDefault" -> {
                    repeatDefault = item.optString("value")
                    settingsStore.repeatDefault = repeatDefault
                }
                "shuffleDefault" -> {
                    shuffleDefault = item.optString("value")
                    settingsStore.shuffleDefault = shuffleDefault
                }
                "lyrics" -> {
                    val value = item.optJSONObject("value")
                    if (value != null) {
                        lyricsFontScale =
                            value.optDouble("fontScale", 1.0).toFloat()
                        settingsStore.lyricsFontScale = lyricsFontScale
                        lyricsSyncOffsetMs = value.optLong("syncOffsetMs")
                        settingsStore.lyricsSyncOffsetMs =
                            lyricsSyncOffsetMs
                    }
                }
                "homeLayout" -> {
                    val array = item.optJSONArray("value")
                    if (array != null) {
                        val known = homeSections.associateBy { it.section.name }
                        val merged = mutableListOf<
                            kr.ai.cw.music.data.HomeSectionConfig
                            >()
                        for (j in 0 until array.length()) {
                            val obj = array.optJSONObject(j) ?: continue
                            val section = known[obj.optString("id")]
                                ?: continue
                            merged += section.copy(
                                visible = obj.optBoolean("visible", true),
                            )
                        }
                        if (merged.isNotEmpty()) {
                            homeSections = merged +
                                homeSections.filter { old ->
                                    merged.none { it.section == old.section }
                                }
                            settingsStore.homeSections = homeSections
                        }
                    }
                }
                "eqPresets" -> {
                    val array = item.optJSONArray("value")
                    if (array != null) {
                        val presets = mutableListOf<UserEqPreset>()
                        for (j in 0 until array.length()) {
                            val obj = array.optJSONObject(j) ?: continue
                            val bands = obj.optJSONArray("bands")
                            presets += UserEqPreset(
                                name = obj.optString("name"),
                                bandGainsDb = List(10) { index ->
                                    bands?.optDouble(index, 0.0)
                                        ?.toFloat() ?: 0f
                                },
                                preampDb = obj.optDouble("preamp", 0.0)
                                    .toFloat(),
                            )
                        }
                        userEqPresets = presets
                        settingsStore.saveUserEqPresets(presets)
                    }
                }
            }
        }
    }

    var settingsSyncEnabled by remember {
        mutableStateOf(settingsStore.settingsSyncEnabled)
    }
    var askSettingsImport by remember { mutableStateOf(false) }
    val connectHandler = remember(session) {
        createConnectHandler(
            session = session,
            playback = playback,
            entryIds = connectEntryIds,
            scope = uiScope,
            streamUrl = ::streamUrl,
            coverUrl = ::coverUrl,
            onApplySettings = { items ->
                if (settingsStore.settingsSyncEnabled) {
                    applySharedSettings(items)
                }
            },
            onQueueChanged = { _, _ -> },
        )
    }
    val resolvedConnectUrl = connectUrlFor(currentAccount, connectServerUrl)
    LaunchedEffect(
        session, multiMode, connectServerUrl, offlineMode, deviceName,
    ) {
        val url = resolvedConnectUrl
        if (url == null || multiMode == MultiDeviceMode.INDEPENDENT ||
            offlineMode
        ) {
            ConnectManager.stop(clearSession = false)
        } else {
            ConnectManager.start(
                context = context,
                account = currentAccount,
                connectUrl = url,
                deviceName = deviceName.ifBlank {
                    Build.MODEL ?: ""
                },
                handler = connectHandler,
            )
        }
    }
    DisposableEffect(session) {
        onDispose { ConnectManager.stop(clearSession = false) }
    }
    // 출력 기기이면 재생 상태를 보고한다. 곡 변경과 재생 상태 변경은 즉시,
    // 그 밖에는 10초마다 보낸다.
    LaunchedEffect(
        connectState.status, playback.currentTrack?.id, playback.isPlaying,
    ) {
        if (!ConnectManager.isOutput) return@LaunchedEffect
        ConnectManager.reportPlayback()
        while (ConnectManager.isOutput) {
            delay(10_000L)
            ConnectManager.reportPlayback()
        }
    }
    // 신규 기기 설정 가져오기 동의와 공유 설정 동기화이다.
    LaunchedEffect(connectState.status, connectState.settingsRev) {
        if (connectState.status != ConnectStatus.OUTPUT &&
            connectState.status != ConnectStatus.REMOTE &&
            connectState.status != ConnectStatus.CONNECTED
        ) {
            return@LaunchedEffect
        }
        if (!settingsSyncEnabled) return@LaunchedEffect
        when (ConnectManager.settingsConsent()) {
            ConnectSettingsConsent.UNKNOWN -> {
                if (connectState.settingsRev > 0L) {
                    askSettingsImport = true
                } else {
                    ConnectManager.setSettingsConsent(
                        ConnectSettingsConsent.AGREED,
                    )
                    ConnectManager.pushSettings(sharedSettingsJson())
                }
            }
            ConnectSettingsConsent.AGREED ->
                ConnectManager.pullSettings()
            ConnectSettingsConsent.DECLINED -> Unit
        }
    }
    if (askSettingsImport) {
        AlertDialog(
            onDismissRequest = { askSettingsImport = false },
            title = {
                Text(stringResource(R.string.connect_settings_import_title))
            },
            text = {
                Text(
                    stringResource(R.string.connect_settings_import_message),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    askSettingsImport = false
                    ConnectManager.setSettingsConsent(
                        ConnectSettingsConsent.AGREED,
                    )
                    ConnectManager.pullSettings()
                }) {
                    Text(stringResource(R.string.connect_settings_import_yes))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    askSettingsImport = false
                    ConnectManager.setSettingsConsent(
                        ConnectSettingsConsent.DECLINED,
                    )
                }) {
                    Text(stringResource(R.string.connect_settings_import_no))
                }
            },
        )
    }
    // 리모컨이면 위젯에 원격 재생 정보를 표시한다.
    LaunchedEffect(connectState.status, connectState.playback) {
        if (connectState.status == ConnectStatus.REMOTE) {
            val remote = connectState.playback
            kr.ai.cw.music.widget.PlayerWidgetState.publish(
                context = context,
                title = remote?.title,
                artist = remote?.artist,
                isPlaying = remote?.status == "playing",
                album = remote?.album,
                positionMs = remote?.positionMs ?: 0L,
                durationMs = remote?.durationMs ?: 0L,
            )
        }
    }
    // 공유 설정이 바뀌면 서버로 보낸다.
    LaunchedEffect(
        themeMode, accentPreset, customAccentArgb, autoSelectEnabled,
        gaplessEnabled, endPolicy, previousAlways, repeatDefault,
        shuffleDefault, lyricsFontScale, lyricsSyncOffsetMs,
        homeSections, userEqPresets, settingsSyncEnabled,
    ) {
        if (!settingsSyncEnabled) return@LaunchedEffect
        if (ConnectManager.settingsConsent() !=
            ConnectSettingsConsent.AGREED
        ) {
            return@LaunchedEffect
        }
        if (connectState.status == ConnectStatus.DISABLED ||
            connectState.status == ConnectStatus.ERROR
        ) {
            return@LaunchedEffect
        }
        delay(500L)
        ConnectManager.pushSettings(sharedSettingsJson())
    }

    // Quality or network change mid-playback (spec 3.1/7.6):
    // replace streaming sources and resume at the same
    // position; roaming block pauses a streaming track while
    // downloaded tracks keep playing.
    var lastEffectiveQuality by remember {
        mutableStateOf<Int?>(null)
    }
    var qualityBaselineSet by remember { mutableStateOf(false) }
    LaunchedEffect(
        effectiveQualityKbps(), networkKind, offlineMode,
        playback.queue.size,
    ) {
        val effective = effectiveQualityKbps()
        if (!qualityBaselineSet) {
            lastEffectiveQuality = effective
            qualityBaselineSet = true
            return@LaunchedEffect
        }
        if (effective == lastEffectiveQuality) {
            return@LaunchedEffect
        }
        lastEffectiveQuality = effective
        if (offlineMode || playback.queue.isEmpty()) {
            return@LaunchedEffect
        }
        if (effective == null) {
            // Only the roaming block pauses; a plain network
            // loss keeps buffering/retrying in the player and
            // resumes on recovery (spec 7.6).
            if (networkKind != NetworkKind.ROAMING) {
                return@LaunchedEffect
            }
            val current = playback.currentTrack
            if (current != null &&
                !downloadManager.isDownloaded(session.server, current.id)
            ) {
                playback.pause()
                statusMessage = context.getString(
                    R.string.status_roaming_blocked,
                )
            }
        } else {
            playback.replaceQueueSources(
                tracks = playback.queue,
                streamUrl = ::streamUrl,
                coverUrl = ::coverUrl,
                shouldReplace = { _, track ->
                    !downloadManager.isDownloaded(
                        session.server, track.id,
                    )
                },
            )
        }
    }

    fun enqueueDownloads(tracks: List<Track>, allowOnce: Boolean) {
        downloadManager.enqueue(
            session.server, tracks, allowOnce = allowOnce,
        ) { track ->
            client.downloadUrl(session.server, session.credentials, track.id)
        }
        val estimate = tracks.sumOf { it.sizeBytes ?: 0L }
        statusMessage = context.getString(
            R.string.status_download_started,
            tracks.size,
        ) + if (estimate > 0L) {
            " · " + context.getString(
                R.string.download_estimate,
                formatBytes(estimate),
            )
        } else {
            ""
        }
    }

    fun downloadTracks(tracks: List<Track>) {
        if (userRoles?.downloadRole == false) {
            statusMessage = context.getString(
                R.string.status_no_download_permission,
            )
            return
        }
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
        if (!NetworkPolicy.downloadAllowed(
                context, settingsStore, allowOnce = false,
            )
        ) {
            // Spec 4.2: wait for Wi-Fi / allow once / always /
            // cancel, with the estimated size shown.
            pendingDownloadChoice = pending
            return
        }
        enqueueDownloads(pending, allowOnce = false)
    }

    val pendingStars = remember(session) { mutableSetOf<String>() }
    fun toggleStarTrack(track: Track) {
        if (offlineMode || !pendingStars.add(track.id)) return
        val current = starredOverrides[track.id] ?: track.starred
        val target = !current
        uiScope.launch {
            val result = try {
                client.setTrackStarred(session.server, session.credentials, track.id, target)
            } finally {
                pendingStars.remove(track.id)
            }
            if (account?.id != currentAccount.id) return@launch
            when (result) {
                is NavidromeResult.Success -> {
                    starredOverrides = starredOverrides + (track.id to target)
                    playback.updateTrackStarred(track.id, target)
                    session.favoritesRevision++
                    notifyUser(context.getString(
                        if (target) {
                            R.string.status_star_added
                        } else {
                            R.string.status_star_removed
                        },
                    ))
                }
                is NavidromeResult.Failure ->
                    notifyUser(result.message)
            }
        }
    }

    fun favoriteTracks(tracks: List<Track>) {
        if (offlineMode) {
            statusMessage = context.getString(
                R.string.status_offline_play_only,
            )
            return
        }
        uiScope.launch {
            var done = 0
            var failures = 0
            val unique = tracks.distinctBy { it.id }
            unique.forEach { track ->
                val current = starredOverrides[track.id] ?: track.starred
                if (!current) {
                    val result = client.setTrackStarred(
                        session.server, session.credentials,
                        track.id, true,
                    )
                    if (account?.id != currentAccount.id) return@launch
                    if (result is NavidromeResult.Success) {
                        starredOverrides =
                            starredOverrides + (track.id to true)
                        playback.updateTrackStarred(track.id, true)
                        done++
                    } else failures++
                }
            }
            if (done > 0) session.favoritesRevision++
            notifyUser(when {
                failures > 0 -> context.getString(R.string.favorites_partial, done, failures)
                done == 0 -> context.getString(R.string.favorites_already)
                else -> context.getString(R.string.multi_starred, done)
            })
        }
    }

    fun rateTrack(track: Track, rating: Int) {
        if (offlineMode) return
        uiScope.launch {
            val result = client.setRating(
                session.server, session.credentials, track.id, rating,
            )
            when (result) {
                is NavidromeResult.Success -> {
                    val value = rating.takeIf { it > 0 }
                    ratingOverrides = ratingOverrides + (track.id to value)
                    playback.updateTrackRating(track.id, value)
                    notifyUser(if (rating > 0) {
                        context.getString(R.string.rating_saved, rating)
                    } else {
                        context.getString(R.string.rating_cleared)
                    })
                }
                is NavidromeResult.Failure ->
                    notifyUser(result.message)
            }
        }
    }

    fun shufflePlay(tracks: List<Track>) {
        if (tracks.isEmpty()) return
        playTracks(tracks, 0)
        if (playback.shuffleMode ==
            kr.ai.cw.music.playback.ShuffleMode.OFF
        ) {
            playback.toggleShuffle()
        }
    }

    fun playNextTracks(tracks: List<Track>) {
        ensureNotificationPermission()
        val playable = if (offlineMode) {
            tracks.filter {
                downloadManager.isDownloaded(session.server, it.id)
            }
        } else {
            tracks
        }
        if (playable.isEmpty()) {
            statusMessage = context.getString(
                R.string.status_offline_play_only,
            )
            return
        }
        miniPlayerDismissed = false
        playback.insertTracks(playable, true, ::streamUrl, ::coverUrl)
        notifyUser(context.getString(R.string.queue_tracks_added))
    }

    fun playLastTracks(tracks: List<Track>) {
        ensureNotificationPermission()
        val playable = if (offlineMode) {
            tracks.filter {
                downloadManager.isDownloaded(session.server, it.id)
            }
        } else {
            tracks
        }
        if (playable.isEmpty()) {
            statusMessage = context.getString(
                R.string.status_offline_play_only,
            )
            return
        }
        miniPlayerDismissed = false
        playback.insertTracks(playable, false, ::streamUrl, ::coverUrl)
        notifyUser(context.getString(R.string.queue_tracks_added))
    }

    fun playRelated(track: Track) {
        ensureNotificationPermission()
        uiScope.launch {
            val candidates = if (offlineMode) {
                downloadManager.downloadsFor(session.server)
                    .map { it.track }
                    .filter { it.id != track.id }
                    .filter {
                        it.genre == track.genre ||
                            it.artistId == track.artistId
                    }
            } else {
                val similar = client.getSimilarSongs(
                    session.server, session.credentials,
                    track.id, count = 30,
                )
                val similarTracks =
                    (similar as? NavidromeResult.Success)?.value
                        .orEmpty()
                if (similarTracks.isNotEmpty()) {
                    similarTracks
                } else {
                    val random = client.getRandomSongs(
                        session.server, session.credentials,
                        count = 30, genre = track.genre,
                    )
                    (random as? NavidromeResult.Success)?.value
                        .orEmpty()
                }
            }
            val picked = candidates
                .filter { it.id != track.id }
                .distinctBy { it.id }
                .take(20)
            if (picked.isEmpty()) {
                statusMessage = context.getString(
                    R.string.status_related_none,
                )
            } else {
                playTracks(listOf(track) + picked, 0)
            }
        }
    }

    fun playPlaylist(playlist: Playlist, shuffle: Boolean) {
        if (offlineMode) {
            statusMessage = context.getString(
                R.string.status_offline_play_only,
            )
            return
        }
        uiScope.launch {
            val result = client.getPlaylist(
                session.server, session.credentials, playlist.id,
            )
            when (result) {
                is NavidromeResult.Success -> {
                    if (shuffle) {
                        shufflePlay(result.value.tracks)
                    } else {
                        playTracks(result.value.tracks, 0)
                    }
                }
                is NavidromeResult.Failure ->
                    statusMessage = result.message
            }
        }
    }

    val trackListActions = TrackListActions(
        onDownloadTracks = ::downloadTracks,
        onAddToPlaylistTracks = { tracks ->
            if (offlineMode) {
                statusMessage = context.getString(
                    R.string.status_offline_play_only,
                )
            } else if (tracks.isNotEmpty()) {
                addToPlaylistTracks = tracks
            }
        },
        onFavoriteTracks = ::favoriteTracks,
        onPlayNextTracks = ::playNextTracks,
        onPlayLastTracks = ::playLastTracks,
        onShufflePlay = ::shufflePlay,
        onShare = { request ->
            when {
                offlineMode -> statusMessage = context.getString(
                    R.string.share_offline,
                )
                userRoles?.shareRole == false ->
                    statusMessage = context.getString(
                        R.string.status_no_share_permission,
                    )
                else -> shareRequest = request
            }
        },
        onMessage = { message -> statusMessage = message },
        onNotice = notifyUser,
    )

    fun trackMenu(
        track: Track,
        onRemoveFromPlaylist: (() -> Unit)? = null,
    ): TrackMenuActions {
        val downloaded = downloadManager.isDownloaded(session.server, track.id)
        // Scanned local-only files: playback/download-delete
        // only; server actions would use a non-server id.
        val localOnly = downloadManager.isLocalOnlyTrack(track.id)
        return TrackMenuActions(
            onPlayNow = {
                playTracks(listOf(track), 0)
            },
            onPlayNext = {
                ensureNotificationPermission()
                if (offlineMode && !downloaded) {
                    statusMessage = context.getString(
                        R.string.status_offline_play_only,
                    )
                } else {
                    playback.playNext(track, ::streamUrl, ::coverUrl)
                    notifyUser(context.getString(R.string.queue_tracks_added))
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
                    notifyUser(context.getString(R.string.queue_tracks_added))
                }
            },
            // Playlist editing is blocked offline (spec 4.3).
            onAddToPlaylist = if (offlineMode || localOnly) {
                null
            } else {
                { addToPlaylistTracks = listOf(track) }
            },
            isDownloaded = downloaded,
            onToggleDownload = {
                if (downloaded) {
                    downloadManager.delete(session.server, track.id)
                    notifyUser(context.getString(R.string.status_download_deleted))
                } else {
                    downloadTracks(listOf(track))
                }
            },
            onRemoveFromPlaylist = onRemoveFromPlaylist,
            isStarred = starredOverrides[track.id] ?: track.starred,
            onToggleStar = if (offlineMode || localOnly) {
                null
            } else {
                { toggleStarTrack(track) }
            },
            rating = if (ratingOverrides.containsKey(track.id)) {
                ratingOverrides[track.id]
            } else {
                track.rating
            },
            onRate = if (offlineMode || localOnly) {
                null
            } else {
                { rating -> rateTrack(track, rating) }
            },
            // Sharing is blocked offline (spec UI-11).
            onShare = if (offlineMode || localOnly ||
                userRoles?.shareRole == false
            ) {
                null
            } else {
                {
                    shareRequest = ShareRequest(
                        ids = listOf(track.id),
                        label = track.title,
                    )
                }
            },
            onDetails = { detailsTrack = track },
            onGoArtist = track.artistId?.takeIf { !offlineMode }?.let { artistId ->
                {
                    detailStack = detailStack + Detail.ArtistDetail(
                        Artist(
                            id = artistId,
                            name = track.artist ?: "",
                        ),
                    )
                }
            },
            onGoAlbum = track.albumId?.takeIf { !offlineMode }?.let { albumId ->
                {
                    detailStack = detailStack + Detail.AlbumDetail(
                        Album(
                            id = albumId,
                            name = track.album ?: "",
                            artist = track.artist,
                            artistId = track.artistId,
                        ),
                    )
                }
            },
            onRelated = if (localOnly) {
                null
            } else {
                { playRelated(track) }
            },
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
    val playSequence = playback.playSequence
    LaunchedEffect(playingTrack?.id, currentAccount.id, offlineMode, playSequence) {
        val track = playingTrack ?: return@LaunchedEffect
        // Scanned local-only files have no server identity;
        // never report them to the server.
        if (downloadManager.isLocalOnlyTrack(track.id)) {
            return@LaunchedEffect
        }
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
        while (playSequence == playback.playSequence) {
            playback.refreshPosition()
            val durationMs = playback.durationMs.takeIf { it > 0L }
                ?: track.durationSeconds?.times(1000L)
            if (durationMs != null && durationMs > 0L) {
                if (playback.claimListen(playSequence, durationMs)) {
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

    // Queue-end restart policy (spec 3.2): repeat modes win.
    LaunchedEffect(playback.isEnded, endPolicy) {
        if (playback.isEnded &&
            endPolicy == EndPolicy.RESTART &&
            playback.repeatMode ==
            kr.ai.cw.music.playback.RepeatMode.OFF &&
            playback.queue.isNotEmpty()
        ) {
            playback.jumpTo(0)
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
        if (isRemote) {
            RemotePlayerScreen(
                session = session,
                onBack = { },
                onOpenQueue = { },
                onManageDevices = { },
            )
            return
        }
        TvScreen(
            session = session,
            playback = playback,
            offlineMode = offlineMode,
            screensaverEnabled = tvScreensaverEnabled,
            screensaverMinutes = tvScreensaverMinutes,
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

    // Back rules (spec UI-19): panels/dialogs first, then queue,
    // full player to mini, detail stack, non-home tab to home,
    // and at home move to background keeping playback/connection.
    // (Search keyboard: the IME consumes back first; lyrics:
    // FullPlayerScreen handles its own back to the LP.)
    BackHandler {
        when {
            pendingDownloadChoice != null ->
                pendingDownloadChoice = null
            confirmDeleteDownload != null ->
                confirmDeleteDownload = null
            showAccountPanel -> showAccountPanel = false
            addToPlaylistTracks != null -> addToPlaylistTracks = null
            shareRequest != null -> shareRequest = null
            detailsTrack != null -> detailsTrack = null
            showQueue -> showQueue = false
            showPlayer -> showPlayer = false
            showSettings -> showSettings = false
            detailStack.isNotEmpty() ->
                detailStack = detailStack.dropLast(1)
            tab != Tab.HOME -> tab = Tab.HOME
            else -> activity?.moveTaskToBack(true)
        }
    }

    pendingDownloadChoice?.let { pending ->
        val estimate = pending.sumOf { it.sizeBytes ?: 0L }
        AlertDialog(
            onDismissRequest = { pendingDownloadChoice = null },
            title = {
                Text(stringResource(R.string.download_blocked_title))
            },
            text = {
                Column {
                    Text(
                        stringResource(
                            R.string.download_blocked_note,
                            pending.size,
                            formatBytes(estimate),
                        ),
                    )
                    TextButton(
                        onClick = {
                            pendingDownloadChoice = null
                            enqueueDownloads(pending, allowOnce = false)
                        },
                    ) {
                        Text(stringResource(R.string.download_wait_wifi))
                    }
                    TextButton(
                        onClick = {
                            pendingDownloadChoice = null
                            enqueueDownloads(pending, allowOnce = true)
                        },
                    ) {
                        Text(stringResource(R.string.download_allow_once))
                    }
                    TextButton(
                        onClick = {
                            pendingDownloadChoice = null
                            downloadNetworkPolicy =
                                DownloadNetworkPolicy.ANY
                            settingsStore.downloadNetworkPolicy =
                                DownloadNetworkPolicy.ANY
                            enqueueDownloads(pending, allowOnce = false)
                        },
                    ) {
                        Text(
                            stringResource(
                                R.string.download_always_allow,
                            ),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { pendingDownloadChoice = null },
                ) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    confirmDeleteDownload?.let { track ->
        AlertDialog(
            onDismissRequest = { confirmDeleteDownload = null },
            title = {
                Text(stringResource(R.string.player_download_delete))
            },
            text = { Text(track.title) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteDownload = null
                        downloadManager.delete(session.server, track.id)
                        notifyUser(context.getString(R.string.status_download_deleted))
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmDeleteDownload = null },
                ) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }

    addToPlaylistTracks?.let { tracks ->
        AddToPlaylistDialog(
            session = session,
            tracks = tracks,
            onDismiss = { addToPlaylistTracks = null },
            onDone = { message ->
                addToPlaylistTracks = null
                notifyUser(message)
                playlistRefresh++
            },
        )
    }

    shareRequest?.let { request ->
        ShareDialog(
            session = session,
            request = request,
            offlineMode = offlineMode,
            onDismiss = { shareRequest = null },
            onMessage = { message -> statusMessage = message },
        )
    }

    detailsTrack?.let { track ->
        TrackDetailsDialog(
            session = session,
            track = track,
            offlineMode = offlineMode,
            downloadedSizeBytes = downloadManager
                .downloadsFor(session.server)
                .firstOrNull { it.track.id == track.id }
                ?.sizeBytes,
            onDismiss = { detailsTrack = null },
        )
    }

    if (showSettings) {
        // A separate composition keeps the settings callbacks and their argument
        // registers out of AppContent's Android bytecode.
        val settingsContent: @Composable () -> Unit = {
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
            wifiQualityKbps = wifiQualityKbps,
            onWifiQualityChange = { kbps ->
                wifiQualityKbps = kbps
                settingsStore.wifiQualityKbps = kbps
            },
            mobileQualityKbps = mobileQualityKbps,
            onMobileQualityChange = { kbps ->
                mobileQualityKbps = kbps
                settingsStore.mobileQualityKbps = kbps
            },
            roamingPolicy = roamingPolicy,
            onRoamingPolicyChange = { policy ->
                roamingPolicy = policy
                settingsStore.roamingPolicy = policy
            },
            downloadNetworkPolicy = downloadNetworkPolicy,
            onDownloadNetworkPolicyChange = { policy ->
                downloadNetworkPolicy = policy
                settingsStore.downloadNetworkPolicy = policy
            },
            concurrentDownloads = concurrentDownloads,
            onConcurrentDownloadsChange = { count ->
                concurrentDownloads = count
                settingsStore.concurrentDownloads = count
            },
            downloadSafTreeUri = downloadSafTreeUri,
            onDownloadSafTreeChange = { uri ->
                downloadSafTreeUri = uri
                settingsStore.downloadSafTreeUri = uri
            },
            onMoveExistingDownloads = {
                uiScope.launch {
                    val (moved, failed) =
                        downloadManager.moveDownloads(
                            session.server,
                            downloadLocation,
                            downloadSafTreeUri,
                        )
                    statusMessage = when {
                        moved == 0 && failed == 0 ->
                            context.getString(
                                R.string.settings_move_none,
                            )
                        failed == 0 -> context.getString(
                            R.string.settings_move_done, moved,
                        )
                        else -> context.getString(
                            R.string.settings_move_partial,
                            moved, failed,
                        )
                    }
                }
            },
            customAccentArgb = customAccentArgb,
            onCustomAccentChange = onCustomAccentChange,
            keepScreenOn = keepScreenOn,
            onKeepScreenOnChange = { enabled ->
                keepScreenOn = enabled
                settingsStore.keepScreenOn = enabled
            },
            orientationLock = orientationLock,
            onOrientationLockChange = { lock ->
                orientationLock = lock
                settingsStore.orientationLock = lock
            },
            startScreen = startScreen,
            onStartScreenChange = { screen ->
                startScreen = screen
                settingsStore.startScreen = screen
            },
            doubleTapFavorite = doubleTapFavorite,
            onDoubleTapFavoriteChange = { enabled ->
                doubleTapFavorite = enabled
                settingsStore.doubleTapFavorite = enabled
            },
            previousAlways = previousAlways,
            onPreviousAlwaysChange = { enabled ->
                previousAlways = enabled
                settingsStore.previousAlways = enabled
                playback.applyAudioSettings()
            },
            lyricsFontScale = lyricsFontScale,
            onLyricsFontScaleChange = { scale ->
                lyricsFontScale = scale
                settingsStore.lyricsFontScale = scale
            },
            lyricsSyncOffsetMs = lyricsSyncOffsetMs,
            onLyricsSyncOffsetChange = { offset ->
                lyricsSyncOffsetMs = offset
                settingsStore.lyricsSyncOffsetMs = offset
            },
            onExitApp = {
                // Spec UI-19 app exit: save state, stop local
                // playback + notification/service, finish. No
                // stop is sent to any remote device.
                if (playback.queue.isNotEmpty()) {
                    savePlaybackState(
                        playbackStateStore,
                        currentAccount.id, playback,
                    )
                }
                playback.stop()
                try {
                    context.startService(
                        Intent(context, PlaybackService::class.java)
                            .setAction(PlaybackService.ACTION_EXIT),
                    )
                } catch (e: Exception) {
                    // Service already gone.
                }
                activity?.finishAffinity()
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
            eqDevicePresets = eqDevicePresets,
            onAssignEqDevicePreset = { deviceKey, presetName ->
                settingsStore.saveEqDevicePreset(deviceKey, presetName)
                eqDevicePresets = settingsStore.eqDevicePresets()
                playback.applyAudioSettings()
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
                // Local library/history/state of this account go
                // with it; download files stay (spec 9.12/4.1).
                DataReset.clearAccountData(context, target)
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
            downloadBytes = remember(downloadManager.downloads) {
                downloadManager.downloads.sumOf { it.sizeBytes.coerceAtLeast(0L) }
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
                wifiQualityKbps = settingsStore.wifiQualityKbps
                mobileQualityKbps = settingsStore.mobileQualityKbps
                roamingPolicy = settingsStore.roamingPolicy
                downloadNetworkPolicy =
                    settingsStore.downloadNetworkPolicy
                concurrentDownloads = settingsStore.concurrentDownloads
                onCustomAccentChange(settingsStore.customAccentArgb)
                keepScreenOn = settingsStore.keepScreenOn
                orientationLock = settingsStore.orientationLock
                startScreen = settingsStore.startScreen
                doubleTapFavorite = settingsStore.doubleTapFavorite
                previousAlways = settingsStore.previousAlways
                lyricsFontScale = settingsStore.lyricsFontScale
                lyricsSyncOffsetMs = settingsStore.lyricsSyncOffsetMs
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
                endPolicy = if (enabled) {
                    EndPolicy.AUTO_SELECT
                } else {
                    EndPolicy.STOP
                }
                settingsStore.endPolicy = endPolicy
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
            gaplessEnabled = gaplessEnabled,
            onGaplessChange = { enabled ->
                gaplessEnabled = enabled
                settingsStore.gaplessEnabled = enabled
            },
            endPolicy = endPolicy,
            onEndPolicyChange = { policy ->
                endPolicy = policy
                settingsStore.endPolicy = policy
                autoSelectEnabled = policy == EndPolicy.AUTO_SELECT
            },
            repeatDefault = repeatDefault,
            onRepeatDefaultChange = { value ->
                repeatDefault = value
                settingsStore.repeatDefault = value
            },
            shuffleDefault = shuffleDefault,
            onShuffleDefaultChange = { value ->
                shuffleDefault = value
                settingsStore.shuffleDefault = value
            },
            serverFailurePolicy = serverFailurePolicy,
            onServerFailureChange = { policy ->
                serverFailurePolicy = policy
                settingsStore.serverFailurePolicy = policy
            },
            appLanguage = appLanguage,
            onAppLanguageChange = { language ->
                appLanguage = language
                settingsStore.appLanguage = language
                // Locale wraps the base context; recreate to apply.
                activity?.recreate()
            },
            multiMode = multiMode,
            onMultiModeChange = { mode ->
                multiMode = mode
                settingsStore.multiDeviceMode = mode
            },
            connectServerUrl = connectServerUrl,
            onConnectServerUrlChange = { url ->
                connectServerUrl = url
                settingsStore.connectServerUrl = url
            },
            deviceName = deviceName,
            onDeviceNameChange = { name ->
                deviceName = name
                settingsStore.deviceName = name
            },
            updateNotifyEnabled = updateNotifyEnabled,
            onUpdateNotifyChange = { enabled ->
                updateNotifyEnabled = enabled
                settingsStore.updateNotifyEnabled = enabled
            },
            tvScreensaverEnabled = tvScreensaverEnabled,
            onTvScreensaverChange = { enabled ->
                tvScreensaverEnabled = enabled
                settingsStore.tvScreensaverEnabled = enabled
            },
            tvScreensaverMinutes = tvScreensaverMinutes,
            onTvScreensaverMinutesChange = { minutes ->
                tvScreensaverMinutes = minutes
                settingsStore.tvScreensaverMinutes = minutes
            },
            libraryStatus = libraryStatus,
            libraryScope = session.scope,
            onSyncLibrary = { full, onProgress, onDone ->
                if (offlineMode) {
                    onDone(
                        null,
                        context.getString(
                            R.string.error_music_unavailable,
                        ),
                    )
                } else {
                    runLibrarySync(
                        full = full,
                        manual = true,
                        onProgress = onProgress,
                        onDone = onDone,
                    )
                }
            },
            onDataAction = { action ->
                when (action) {
                    "settings" -> {
                        settingsStore.resetSettingsOnly()
                        // Refresh in-memory copies from defaults.
                        onThemeModeChange(settingsStore.themeMode)
                        onAccentPresetChange(settingsStore.accentPreset)
                        wifiQualityKbps = settingsStore.wifiQualityKbps
                        mobileQualityKbps =
                            settingsStore.mobileQualityKbps
                        roamingPolicy = settingsStore.roamingPolicy
                        downloadNetworkPolicy =
                            settingsStore.downloadNetworkPolicy
                        concurrentDownloads =
                            settingsStore.concurrentDownloads
                        onCustomAccentChange(
                            settingsStore.customAccentArgb,
                        )
                        keepScreenOn = settingsStore.keepScreenOn
                        orientationLock = settingsStore.orientationLock
                        startScreen = settingsStore.startScreen
                        doubleTapFavorite =
                            settingsStore.doubleTapFavorite
                        previousAlways = settingsStore.previousAlways
                        lyricsFontScale = settingsStore.lyricsFontScale
                        lyricsSyncOffsetMs =
                            settingsStore.lyricsSyncOffsetMs
                        audioSettings = settingsStore.audioSettings
                        offlineMode = settingsStore.offlineMode
                        downloadLocation = settingsStore.downloadLocation
                        cacheEnabled = settingsStore.cacheEnabled
                        cacheLimitGb = settingsStore.cacheLimitGb
                        homeSections = settingsStore.homeSections
                        autoSelectEnabled =
                            settingsStore.autoSelectEnabled
                        externalLyricsChoice =
                            settingsStore.externalLyricsChoice
                        gaplessEnabled = settingsStore.gaplessEnabled
                        endPolicy = settingsStore.endPolicy
                        playback.applyAudioSettings()
                        context.getString(R.string.settings_data_done)
                    }
                    "cache" -> {
                        DataReset.clearCaches(context)
                        context.getString(R.string.settings_data_done)
                    }
                    "library" -> {
                        DataReset.clearLibrary(context, session.scope)
                        libraryStatus = LibrarySyncStatus()
                        context.getString(R.string.settings_data_done)
                    }
                    "downloads" -> context.getString(
                        R.string.settings_data_downloads_rebuilt,
                        downloadManager.rebuildRegistry(),
                    )
                    "search_history" -> {
                        DataReset.clearSearchHistory(
                            context, session.scope,
                        )
                        context.getString(
                            R.string.settings_library_recent_cleared,
                        )
                    }
                    else -> context.getString(
                        R.string.settings_data_done,
                    )
                }
            },
            onFullReset = { deleteDownloads ->
                playback.stop()
                DataReset.fullReset(
                    context, downloadManager, deleteDownloads,
                )
                accounts = emptyList()
                account = null
                showSettings = false
                detailStack = emptyList()
                statusMessage = context.getString(
                    R.string.settings_data_done,
                )
            },
            onExportDiagnosticsZip = {
                buildDiagnosticsZip(
                    context = context,
                    diagnostics = buildDiagnostics(
                        context = context,
                        serverName = session.server.name,
                        serverKind = session.server.kind.name,
                        offlineMode = offlineMode,
                        playback = playback,
                        downloadCount = downloadManager.downloads.size,
                        detailedLogEnabled = detailedLogEnabled,
                    ),
                    settingsSummary = settingsSummary(settingsStore),
                )
            },
            onResetCategory = { categoryName ->
                // Per-category reset (spec 9.1): settings only,
                // never accounts/downloads/server data.
                when (categoryName) {
                    "MULTI" -> {
                        multiMode = MultiDeviceMode.LINKED
                        settingsStore.multiDeviceMode = multiMode
                        connectServerUrl = ""
                        settingsStore.connectServerUrl = ""
                        deviceName = ""
                        settingsStore.deviceName = ""
                    }
                    "PLAYBACK" -> {
                        gaplessEnabled = true
                        settingsStore.gaplessEnabled = true
                        endPolicy = EndPolicy.AUTO_SELECT
                        settingsStore.endPolicy = endPolicy
                        autoSelectEnabled = true
                        previousAlways = false
                        settingsStore.previousAlways = false
                        repeatDefault = "OFF"
                        settingsStore.repeatDefault = "OFF"
                        shuffleDefault = "OFF"
                        settingsStore.shuffleDefault = "OFF"
                        playback.applyAudioSettings()
                    }
                    "QUALITY" -> {
                        wifiQualityKbps = 0
                        settingsStore.wifiQualityKbps = 0
                        mobileQualityKbps = 320
                        settingsStore.mobileQualityKbps = 320
                        roamingPolicy = RoamingPolicy.BLOCK
                        settingsStore.roamingPolicy = roamingPolicy
                    }
                    "AUDIO" -> {
                        audioSettings = AudioSettings()
                        settingsStore.audioSettings = audioSettings
                        playback.applyAudioSettings()
                    }
                    "DOWNLOAD" -> {
                        downloadLocation = DownloadLocation.APP_PRIVATE
                        settingsStore.downloadLocation = downloadLocation
                        downloadNetworkPolicy =
                            DownloadNetworkPolicy.WIFI_ONLY
                        settingsStore.downloadNetworkPolicy =
                            downloadNetworkPolicy
                        concurrentDownloads = 3
                        settingsStore.concurrentDownloads = 3
                    }
                    "OFFLINE" -> {
                        offlineMode = false
                        settingsStore.offlineMode = false
                        autoOfflineActive = false
                        serverFailurePolicy =
                            ServerFailurePolicy.STOP
                        settingsStore.serverFailurePolicy =
                            serverFailurePolicy
                    }
                    "STORAGE" -> {
                        cacheEnabled = true
                        settingsStore.cacheEnabled = true
                        cacheLimitGb = 5
                        settingsStore.cacheLimitGb = 5
                        settingsStore.coverLimitMb = 1024
                        settingsStore.coverRefreshDays = 0
                        uiScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            kr.ai.cw.music.data.CoverCache.usage(context)
                        }
                    }
                    "THEME" -> {
                        onThemeModeChange(ThemeMode.BLACK)
                        onAccentPresetChange(AccentPreset.ORANGE)
                        keepScreenOn = false
                        settingsStore.keepScreenOn = false
                        orientationLock = OrientationLock.AUTO
                        settingsStore.orientationLock = orientationLock
                        startScreen = StartScreen.LAST
                        settingsStore.startScreen = startScreen
                        doubleTapFavorite = true
                        settingsStore.doubleTapFavorite = true
                        tvScreensaverEnabled = true
                        settingsStore.tvScreensaverEnabled = true
                        tvScreensaverMinutes = 10
                        settingsStore.tvScreensaverMinutes = 10
                    }
                    "HOME" -> {
                        homeSections = defaultHomeSections()
                        settingsStore.homeSections = homeSections
                    }
                    "LYRICS" -> {
                        externalLyricsChoice = false
                        settingsStore.externalLyricsChoice = false
                        lyricsFontScale = 1f
                        settingsStore.lyricsFontScale = 1f
                        lyricsSyncOffsetMs = 0L
                        settingsStore.lyricsSyncOffsetMs = 0L
                    }
                    "LIBRARY" -> {
                        libraryPrefs.recentSearchEnabled = true
                    }
                    "LANGUAGE" -> {
                        appLanguage = AppLanguage.SYSTEM
                        settingsStore.appLanguage = appLanguage
                        activity?.recreate()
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
        }
        settingsContent()
        return
    }

    if (showQueue) {
        if (isRemote) {
            RemoteQueueScreen(
                session = session,
                onBack = { showQueue = false },
            )
            return
        }
        QueueScreen(
            session = session,
            onNotice = notifyUser,
            playback = playback,
            offlineMode = offlineMode,
            autoSelectEnabled = autoSelectEnabled,
            onAutoSelectChange = { enabled ->
                autoSelectEnabled = enabled
                settingsStore.autoSelectEnabled = enabled
                endPolicy = if (enabled) {
                    EndPolicy.AUTO_SELECT
                } else {
                    EndPolicy.STOP
                }
                settingsStore.endPolicy = endPolicy
            },
            isDownloaded = { track ->
                downloadManager.isDownloaded(session.server, track.id)
            },
            onBack = { showQueue = false },
            onTrackMenu = { track ->
                val actions = trackMenu(track)
                fun navigateFromQueue(go: () -> Unit) {
                    showQueue = false
                    showPlayer = false
                    go()
                }
                actions.copy(
                    onGoArtist = actions.onGoArtist?.let { go -> { navigateFromQueue(go) } },
                    onGoAlbum = actions.onGoAlbum?.let { go -> { navigateFromQueue(go) } },
                    onToggleDownload = if (actions.isDownloaded) {
                        { confirmDeleteDownload = track }
                    } else actions.onToggleDownload,
                )
            },
        )
        return
    }
    // Full-player wiring shared by the phone screen and the
    // wide-window side panel (spec UI-14).
    val fullPlayer: @Composable (Modifier, () -> Unit) -> Unit =
        { modifier, onClose ->
            val current = playback.currentTrack
            Box(modifier = modifier) {
                FullPlayerScreen(
                    session = session,
                    playback = playback,
                    offlineMode = offlineMode,
                    externalLyricsChoice = externalLyricsChoice,
                    onExternalLyricsChoiceChange = { enabled ->
                        externalLyricsChoice = enabled
                        settingsStore.externalLyricsChoice = enabled
                    },
                    onShare = { request -> shareRequest = request },
                    menuFor = { track ->
                    val actions = trackMenu(track)
                    actions.copy(
                        onGoArtist = actions.onGoArtist?.let { go -> { onClose(); go() } },
                        onGoAlbum = actions.onGoAlbum?.let { go -> { onClose(); go() } },
                    )
                },
                    isDownloaded = current?.let {
                        downloadManager.isDownloaded(
                            session.server, it.id,
                        )
                    } == true,
                    downloadState = current?.let {
                        downloadManager.stateFor(session.server, it.id)
                    },
                    onDownloadToggle = { track ->
                        val state = downloadManager.stateFor(
                            session.server, track.id,
                        )
                        when {
                            downloadManager.isDownloaded(
                                session.server, track.id,
                            ) -> confirmDeleteDownload = track
                            state is kr.ai.cw.music.data.DownloadState
                                .Failed -> downloadTracks(listOf(track))
                            state != null -> downloadManager.cancel(
                                session.server, track.id,
                            )
                            else -> downloadTracks(listOf(track))
                        }
                    },
                    doubleTapFavorite = doubleTapFavorite,
                    lyricsFontScale = lyricsFontScale,
                    onLyricsFontScaleChange = { scale ->
                        lyricsFontScale = scale
                        settingsStore.lyricsFontScale = scale
                    },
                    lyricsSyncOffsetMs = lyricsSyncOffsetMs,
                    onLyricsSyncOffsetChange = { offset ->
                        lyricsSyncOffsetMs = offset
                        settingsStore.lyricsSyncOffsetMs = offset
                    },
                    localLyricsUri = { track ->
                        downloadManager.entryFor(
                            session.server, track.id,
                        )?.let { downloadManager.localUriOf(it) }
                    },
                    onBack = onClose,
                    onOpenQueue = { showQueue = true },
                )
            }
        }
    if (showPlayer) {
        if (isRemote) {
            RemotePlayerScreen(
                session = session,
                onBack = { showPlayer = false },
                onOpenQueue = { showQueue = true },
                onManageDevices = { showSettings = true },
            )
            return
        }
        fullPlayer(Modifier.fillMaxSize()) { showPlayer = false }
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
    // Responsive layout by available window width (spec UI-14):
    // phone/folded = bottom tabs; >=600dp (unfolded foldable,
    // tablet portrait, multi-window) = navigation rail;
    // >=840dp = rail + library + persistent player panel.
    val wideWindow = maxWidth >= 600.dp
    val xwideWindow = maxWidth >= 840.dp
    Scaffold(
        topBar = {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val accountHint = stringResource(R.string.top_account_hint)
                RecordLogo()
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable(onClickLabel = accountHint) {
                            showAccountPanel = true
                        },
                ) {
                    Text(
                        text = if (tab == Tab.HOME && detailStack.isEmpty()) stringResource(R.string.app_name) else session.server.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = if (tab == Tab.HOME && detailStack.isEmpty())
                            session.server.name + " · " + session.credentials.username else session.credentials.username,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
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
                DeckButton(Mark.Gear, stringResource(R.string.top_settings)) { showSettings = true }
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
                if ((!miniPlayerDismissed || playback.isPlaying) &&
                    !(xwideWindow && playback.currentTrack != null)
                ) {
                    MiniPlayer(
                        session = session,
                        playback = playback,
                        offlineMode = offlineMode,
                        onOpenPlayer = { showPlayer = true },
                        menuFor = { trackMenu(it) },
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
                if (!wideWindow) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface, tonalElevation = 0.dp) {
                    Tab.entries.forEach { item ->
                        NavigationBarItem(
                            selected = tab == item && detailStack.isEmpty(),
                            onClick = {
                                tab = item
                                detailStack = emptyList()
                            },
                            icon = {
                                Glyph(when (item) {
                                    Tab.HOME -> Mark.Home
                                    Tab.SEARCH -> Mark.Search
                                    Tab.LIBRARY -> Mark.Library
                                    Tab.PLAYLISTS -> Mark.Playlist
                                    Tab.DOWNLOADS -> Mark.Download
                                }, solid = item == Tab.HOME && tab == item && detailStack.isEmpty())
                            },
                            label = { Text(stringResource(item.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall) },
                            colors = androidx.compose.material3.NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            ),
                        )
                    }
                }
                }
            }
        },
    ) { padding ->
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            if (wideWindow) {
                NavigationRail {
                    Tab.entries.forEach { item ->
                        NavigationRailItem(
                            selected = tab == item &&
                                detailStack.isEmpty(),
                            onClick = {
                                tab = item
                                detailStack = emptyList()
                            },
                            icon = {
                                Glyph(when (item) {
                                    Tab.HOME -> Mark.Home
                                    Tab.SEARCH -> Mark.Search
                                    Tab.LIBRARY -> Mark.Library
                                    Tab.PLAYLISTS -> Mark.Playlist
                                    Tab.DOWNLOADS -> Mark.Download
                                }, solid = item == Tab.HOME && tab == item && detailStack.isEmpty())
                            },
                            label = { Text(stringResource(item.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis,
                                style = MaterialTheme.typography.labelSmall) },
                            colors = androidx.compose.material3.NavigationRailItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.primary,
                                selectedTextColor = MaterialTheme.colorScheme.primary,
                                indicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                            ),
                        )
                    }
                }
            }
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
        ) {
            if (showSyncBanner && !offlineMode) {
                // Initial/background sync (spec UI-18): saved
                // data is shown first, sync never blocks entry.
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = stringResource(
                            R.string.sync_initial_title,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(
                            R.string.sync_banner_progress,
                            syncProgressCount,
                        ) + " · " + stringResource(
                            R.string.sync_initial_note,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                    )
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                    )
                }
            }
            when (val detail = detailStack.lastOrNull()) {
                is Detail.AlbumDetail -> AlbumDetailScreen(
                    session = session,
                    prefs = libraryPrefs,
                    album = detail.album,
                    currentTrackId = playback.currentTrack?.id,
                    isDownloaded = { track ->
                        downloadManager.isDownloaded(session.server, track.id)
                    },
                    actions = trackListActions,
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onPlayTracks = ::playTracks,
                    onTrackMenu = { track -> trackMenu(track) },
                    onDownloadAll = ::downloadTracks,
                )
                is Detail.PlaylistDetail -> PlaylistDetailScreen(
                    session = session,
                    prefs = libraryPrefs,
                    playlist = detail.playlist,
                    currentTrackId = playback.currentTrack?.id,
                    isDownloaded = { track ->
                        downloadManager.isDownloaded(session.server, track.id)
                    },
                    actions = trackListActions,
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
                    currentTrackId = playback.currentTrack?.id,
                    isDownloaded = { track ->
                        downloadManager.isDownloaded(session.server, track.id)
                    },
                    actions = trackListActions,
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onAlbumClick = { album ->
                        detailStack = detailStack + Detail.AlbumDetail(album)
                    },
                    onArtistClick = { artist ->
                        detailStack = detailStack + Detail.ArtistDetail(artist)
                    },
                    onPlayTracks = ::playTracks,
                    onTrackMenu = { track -> trackMenu(track) },
                )
                is Detail.GenreDetail -> GenreTracksContent(
                    session = session,
                    prefs = libraryPrefs,
                    genre = detail.genre,
                    currentTrackId = playback.currentTrack?.id,
                    isDownloaded = { track ->
                        downloadManager.isDownloaded(session.server, track.id)
                    },
                    actions = trackListActions,
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onPlayTracks = ::playTracks,
                    onTrackMenu = { track -> trackMenu(track) },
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
                        syncVersion = libraryStatus.lastSyncMs,
                        libraryStore = librarySyncStore,
                        activeTrack = playback.currentTrack,
                        onSmartPlay = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                        onOpenFavorites = {
                            libraryCategory = LibraryCategory.FAVORITES
                            tab = Tab.LIBRARY
                        },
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
                                    coverUrl = session.coverUrl(track.coverArtId),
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
                        onPlaylistClick = { playlist ->
                            detailStack =
                                listOf(Detail.PlaylistDetail(playlist))
                        },
                        onGenreClick = { genre ->
                            detailStack = listOf(Detail.GenreDetail(genre))
                        },
                    )
                    tab == Tab.SEARCH -> SearchScreen(
                        session = session,
                        prefs = libraryPrefs,
                        state = searchState,
                        currentTrackId = playback.currentTrack?.id,
                        isDownloaded = { track ->
                            downloadManager.isDownloaded(session.server, track.id)
                        },
                        actions = trackListActions,
                        onArtistClick = { artist ->
                            detailStack = listOf(Detail.ArtistDetail(artist))
                        },
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                        onPlaylistClick = { playlist ->
                            detailStack =
                                listOf(Detail.PlaylistDetail(playlist))
                        },
                        onGenreClick = { genre ->
                            detailStack = listOf(Detail.GenreDetail(genre))
                        },
                        onPlayTracks = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                    )
                    tab == Tab.LIBRARY -> LibraryScreen(
                        session = session,
                        prefs = libraryPrefs,
                        category = libraryCategory,
                        onCategoryChange = { libraryCategory = it },
                        currentTrackId = playback.currentTrack?.id,
                        isDownloaded = { track ->
                            downloadManager.isDownloaded(session.server, track.id)
                        },
                        actions = trackListActions,
                        onArtistClick = { artist ->
                            detailStack = listOf(Detail.ArtistDetail(artist))
                        },
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                        onPlayTracks = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                    )
                    tab == Tab.PLAYLISTS -> PlaylistsScreen(
                        session = session,
                        prefs = libraryPrefs,
                        refreshKey = playlistRefresh,
                        actions = trackListActions,
                        onPlaylistClick = { playlist ->
                            detailStack =
                                listOf(Detail.PlaylistDetail(playlist))
                        },
                        onPlayPlaylist = ::playPlaylist,
                    )
                    else -> DownloadsScreen(
                        session = session,
                        downloads = downloadManager,
                        offlineMode = offlineMode,
                        currentTrackId = playback.currentTrack?.id,
                        onPlayTracks = ::playTracks,
                        onTrackMenu = { track -> trackMenu(track) },
                        onRetryDownload = { track ->
                            downloadTracks(listOf(track))
                        },
                        onRescanDownloads = { scanSharedDownloads() },
                    )
                }
            }
            if (xwideWindow && playback.currentTrack != null) {
                fullPlayer(
                    Modifier
                        .width(380.dp)
                        .fillMaxHeight(),
                ) { /* Persistent panel stays in wide windows. */ }
            }
        }
    }
    }
    }
}

/**
 * Start animation (spec UI-18): rotating LP with the
 * cwMusic Player logo during startup.
 */
@Composable
private fun SplashScreen() {
    val transition = rememberInfiniteTransition(label = "splash")
    val angle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(
                durationMillis = 10_000,
                easing = LinearEasing,
            ),
            repeatMode = AnimationRepeatMode.Restart,
        ),
        label = "splash-angle",
    )
    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout
            .Arrangement.Center,
    ) {
        Box(
            modifier = Modifier
                .size(180.dp)
                .graphicsLayer { rotationZ = angle },
            contentAlignment = Alignment.Center,
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawCircle(
                    color = androidx.compose.ui.graphics.Color.Black,
                    radius = size.minDimension / 2f,
                )
                drawCircle(
                    color = androidx.compose.ui.graphics.Color.White
                        .copy(alpha = 0.15f),
                    radius = size.minDimension * 0.36f,
                    style = androidx.compose.ui.graphics.drawscope
                        .Stroke(width = 2f),
                )
            }
            Box(
                modifier = Modifier
                    .size(84.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "♪",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
        }
        Text(
            text = stringResource(R.string.app_name),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 24.dp),
        )
        Text(
            text = stringResource(R.string.splash_loading),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 8.dp),
        )
    }
}

/**
 * Mini player fixed above the tab bar (spec UI-03): cover, title,
 * artist, play/pause and progress. Tapping opens the full player.
 * No heart/download buttons here (spec 7).
 */
@Composable
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
private fun MiniPlayer(
    session: Session,
    playback: PlaybackController,
    offlineMode: Boolean,
    onOpenPlayer: () -> Unit,
    onClose: () -> Unit,
    menuFor: (Track) -> TrackMenuActions,
) {
    // 리모컨이면 원격 곡을 표시하고 명령을 출력 기기로 보낸다.
    val connectState = ConnectManager.state.value
    if (connectState.status == ConnectStatus.REMOTE) {
        val remote = connectState.playback ?: return
        val outputName = connectState.devices
            .firstOrNull { it.deviceId == connectState.outputId }?.name ?: ""
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable { onOpenPlayer() }
                .padding(horizontal = 12.dp, vertical = 6.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CoverImage(
                    coverUrl = session.coverUrl(remote.coverArtId),
                    label = remote.album ?: remote.title ?: "",
                    size = 44.dp,
                )
                Column(
                    modifier = Modifier.weight(1f).padding(start = 12.dp),
                ) {
                    Text(
                        text = remote.title ?: "",
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = stringResource(
                            R.string.connect_remote_playing_on, outputName,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                DeckButton(
                    Mark.Previous,
                    stringResource(R.string.a11y_previous),
                ) {
                    ConnectManager.sendCommand("previous", JSONObject())
                }
                DeckButton(
                    if (remote.status == "playing") {
                        Mark.Pause
                    } else {
                        Mark.Play
                    },
                    stringResource(R.string.a11y_play),
                    active = true,
                ) {
                    ConnectManager.sendCommand(
                        if (remote.status == "playing") "pause" else "play",
                        JSONObject(),
                    )
                }
                DeckButton(
                    Mark.Next,
                    stringResource(R.string.a11y_next),
                ) {
                    ConnectManager.sendCommand("next", JSONObject())
                }
                DeckButton(
                    Mark.Down,
                    stringResource(R.string.a11y_close_mini_player),
                    click = onClose,
                )
            }
            val fraction = if (remote.durationMs > 0L) {
                (remote.positionMs.toFloat() / remote.durationMs.toFloat())
                    .coerceIn(0f, 1f)
            } else {
                0f
            }
            LinearProgressIndicator(
                progress = { fraction },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
        }
        return
    }
    val track = playback.currentTrack ?: return

    LaunchedEffect(track.id, playback.isPlaying) {
        while (true) {
            playback.refreshPosition()
            delay(500L)
        }
    }

    val openPlayerLabel = stringResource(R.string.a11y_open_player)
    var expanded by remember(track.id) { mutableStateOf(false) }
    var rating by remember(track.id) { mutableStateOf(false) }
    val open by rememberUpdatedState(onOpenPlayer)
    val close by rememberUpdatedState(onClose)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .pointerInput(playback, track.id) {
                val threshold = 32.dp.toPx()
                var dx = 0f
                var dy = 0f
                detectDragGestures(
                    onDragStart = { dx = 0f; dy = 0f },
                    onDragEnd = {
                        when {
                            kotlin.math.abs(dx) > kotlin.math.abs(dy) -> {
                                if (dx < -threshold) playback.next()
                                if (dx > threshold) playback.previous()
                            }
                            dy < -threshold -> open()
                            dy > threshold -> close()
                        }
                    },
                ) { change, delta ->
                    change.consume()
                    dx += delta.x
                    dy += delta.y
                }
            }
            .combinedClickable(
                onClickLabel = openPlayerLabel,
                onClick = onOpenPlayer,
                onLongClick = { expanded = true },
            )
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Remembered: coverUrl() mints a fresh auth token per
            // call and this row recomposes on every position tick,
            // which made the cover reload and flicker.
            val miniCoverUrl = remember(track.id, track.coverArtId, offlineMode) {
                session.coverUrl(track.coverArtId)
            }
            CoverImage(
                coverUrl = miniCoverUrl,
                label = track.album ?: track.title, size = 44.dp,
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
                if (playback.isPlaying || playback.isBuffering) {
                    R.string.a11y_pause
                } else {
                    R.string.a11y_play
                },
            )
            val nextLabel = stringResource(R.string.a11y_next)
            DeckButton(Mark.Previous, previousLabel) { playback.previous() }
            DeckButton(if (playback.isPlaying) Mark.Pause else Mark.Play, playPauseLabel,
                active = true, loading = playback.isBuffering) {
                playback.togglePlayPause()
            }
            DeckButton(Mark.Next, nextLabel) { playback.next() }
            DeckButton(Mark.Down, stringResource(R.string.a11y_close_mini_player), click = onClose)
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
    if (expanded || rating) {
        val actions = menuFor(track)
        TrackMenu(
            actions = actions,
            starred = actions.isStarred,
            expanded = expanded,
            onDismiss = { expanded = false },
            onRatingRequest = { rating = true },

        )
        if (rating) {
            RatingDialog(
                title = track.title,
                rating = actions.rating ?: track.rating,
                onDismiss = { rating = false },
                onRate = { actions.onRate?.invoke(it) },
            )
        }
    }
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

@Composable
internal fun RecordLogo() {
    Box(
        Modifier.padding(end = 10.dp).size(28.dp)
            .background(MaterialTheme.colorScheme.primary, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Glyph(Mark.Record, color = MaterialTheme.colorScheme.background, size = 19.dp)
    }
}

// Isolate download effects from the large playback and navigation composition.
@Composable
private fun DownloadMaintenance(
    session: Session,
    downloadManager: DownloadManager,
    settingsStore: SettingsStore,
    offlineMode: Boolean,
    networkKind: NetworkKind,
    downloadNetworkPolicy: DownloadNetworkPolicy,
    userRoles: UserRoles?,
    onRoles: (UserRoles) -> Unit,
) {
    val context = LocalContext.current
    // Restore unfinished downloads after relaunch/reboot
    // (spec 4.2); network policy still applies.
    LaunchedEffect(session) {
        if (!offlineMode) {
            downloadManager.restorePending(session.server) { track ->
                session.client.downloadUrl(
                    session.server, session.credentials, track.id,
                )
            }
        }
    }
    LaunchedEffect(session, offlineMode) {
        if (offlineMode) return@LaunchedEffect
        val result = session.client.getUserRoles(
            session.server, session.credentials,
        )
        if (result is NavidromeResult.Success) {
            onRoles(result.value)
        }
    }
    var auditTick by remember(session) { mutableStateOf(0) }
    DisposableEffect(context, session) {
        val lifecycle = (context as? androidx.activity.ComponentActivity)?.lifecycle
        var initial = true
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                if (!initial) auditTick++
                initial = false
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(session, offlineMode, networkKind, downloadNetworkPolicy, userRoles, auditTick) {
        if (!offlineMode && userRoles == null) delay(1500L)
        val allowed = !offlineMode && userRoles?.downloadRole != false &&
            NetworkPolicy.downloadAllowed(context, settingsStore, allowOnce = false)
        downloadManager.auditDownloads(session.server, allowed) { track ->
            session.client.downloadUrl(session.server, session.credentials, track.id)
        }
    }
    LaunchedEffect(session, downloadManager.downloads, offlineMode, networkKind, downloadNetworkPolicy) {
        delay(350L)
        val scopeUrl = session.coverUrl("cwMusic-offline-covers") ?: return@LaunchedEffect
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val urls = downloadManager.downloadsFor(session.server)
                .mapNotNull { it.track.coverArtId }.distinct().mapNotNull { session.coverUrl(it) }
            kr.ai.cw.music.data.CoverCache.keepDownloads(context.applicationContext, scopeUrl, urls) {
                !offlineMode && !settingsStore.offlineMode &&
                    NetworkPolicy.downloadAllowed(context, settingsStore, allowOnce = false)
            }
        }
    }
}
