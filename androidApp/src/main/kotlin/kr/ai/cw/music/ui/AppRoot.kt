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
import kr.ai.cw.music.data.SavedAccount
import kr.ai.cw.music.playback.PlaybackController
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Track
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
    val accountStore = remember { AccountStore(context) }
    val client = remember { createNavidromeClient() }
    val playback = remember { PlaybackController(context) }
    DisposableEffect(client, playback) {
        onDispose {
            playback.release()
            client.close()
        }
    }

    var account by remember { mutableStateOf<SavedAccount?>(accountStore.load()) }
    var tab by remember { mutableStateOf(Tab.HOME) }
    var detailStack by remember { mutableStateOf<List<Detail>>(emptyList()) }
    var showPlayer by remember { mutableStateOf(false) }
    var showQueue by remember { mutableStateOf(false) }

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

    val currentAccount = account
    if (currentAccount == null) {
        LoginScreen(
            client = client,
            onLoginSuccess = { server, credentials ->
                val saved = SavedAccount(server = server, credentials = credentials)
                accountStore.save(saved)
                account = saved
                tab = Tab.HOME
                detailStack = emptyList()
                showPlayer = false
                showQueue = false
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

    fun streamUrl(track: Track): String =
        client.streamUrl(session.server, session.credentials, track.id)

    fun coverUrl(track: Track): String? = session.coverUrl(track.coverArtId)

    fun playTracks(tracks: List<Track>, startIndex: Int) {
        ensureNotificationPermission()
        playback.playQueue(tracks, startIndex, ::streamUrl, ::coverUrl)
    }

    fun trackMenu(track: Track): TrackMenuActions = TrackMenuActions(
        onPlayNow = {
            ensureNotificationPermission()
            playback.playNow(track, ::streamUrl, ::coverUrl)
        },
        onPlayNext = {
            ensureNotificationPermission()
            playback.playNext(track, ::streamUrl, ::coverUrl)
        },
        onPlayLast = {
            ensureNotificationPermission()
            playback.playLast(track, ::streamUrl, ::coverUrl)
        },
    )

    BackHandler(enabled = showQueue || showPlayer || detailStack.isNotEmpty()) {
        when {
            showQueue -> showQueue = false
            showPlayer -> showPlayer = false
            detailStack.isNotEmpty() -> detailStack = detailStack.dropLast(1)
        }
    }

    if (showQueue) {
        QueueScreen(
            session = session,
            playback = playback,
            onBack = { showQueue = false },
            onTrackMenu = ::trackMenu,
        )
        return
    }
    if (showPlayer) {
        FullPlayerScreen(
            session = session,
            playback = playback,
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
                Column(modifier = Modifier.weight(1f)) {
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
                // Logout = account deletion from this device (spec 9.8).
                // Server/account management panel is a later phase.
                TextButton(
                    onClick = {
                        playback.stop()
                        accountStore.clear()
                        account = null
                        detailStack = emptyList()
                    },
                ) {
                    Text("로그아웃")
                }
            }
        },
        bottomBar = {
            Column {
                MiniPlayer(
                    session = session,
                    playback = playback,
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
                            // TODO(phase 4): proper icons; text labels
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
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onPlayTracks = ::playTracks,
                    onTrackMenu = ::trackMenu,
                )
                is Detail.ArtistDetail -> ArtistDetailScreen(
                    session = session,
                    artist = detail.artist,
                    onBack = { detailStack = detailStack.dropLast(1) },
                    onAlbumClick = { album ->
                        detailStack = detailStack + Detail.AlbumDetail(album)
                    },
                )
                null -> when (tab) {
                    Tab.HOME -> HomeScreen(
                        session = session,
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                    )
                    Tab.SEARCH -> SearchScreen(
                        session = session,
                        currentTrackId = playback.currentTrack?.id,
                        onArtistClick = { artist ->
                            detailStack = listOf(Detail.ArtistDetail(artist))
                        },
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                        onPlayTracks = ::playTracks,
                        onTrackMenu = ::trackMenu,
                    )
                    Tab.LIBRARY -> LibraryScreen(
                        session = session,
                        onArtistClick = { artist ->
                            detailStack = listOf(Detail.ArtistDetail(artist))
                        },
                        onAlbumClick = { album ->
                            detailStack = listOf(Detail.AlbumDetail(album))
                        },
                    )
                    Tab.PLAYLISTS -> EmptyTabScreen(
                        title = "플레이리스트",
                        message = "플레이리스트는 다음 단계에서 연결됩니다.",
                    )
                    Tab.DOWNLOADS -> EmptyTabScreen(
                        title = "다운로드",
                        message = "다운로드는 다음 단계에서 연결됩니다.",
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
                coverUrl = session.coverUrl(track.coverArtId),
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
