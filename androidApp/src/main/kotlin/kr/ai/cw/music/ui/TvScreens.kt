package kr.ai.cw.music.ui

import androidx.compose.foundation.layout.aspectRatio

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.offset
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kr.ai.cw.music.R
import kr.ai.cw.music.playback.PlaybackController
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.AlbumListType
import kr.ai.cw.music.shared.model.Lyrics
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult

/**
 * Android TV (spec UI-15): left vertical navigation, large
 * cover/text, orange focus ring, remote (D-pad) operation with
 * plain Compose focusable surfaces (no TV library dependency).
 * Playback screen: rotating circular cover on the left, synced
 * lyrics on the right; plain/no lyrics shows track info instead
 * (TV-only rule). Direct login reuses the phone login screen;
 * QR approval and phone remote need Connect (excluded).
 * Screensaver moves art/info between positions while idle.
 */
private enum class TvSection(@StringRes val labelRes: Int) {
    HOME(R.string.tv_section_home),
    ALBUMS(R.string.tv_section_albums),
    NOW_PLAYING(R.string.tv_section_now_playing),
}

@Composable
fun TvScreen(
    session: Session,
    playback: PlaybackController,
    offlineMode: Boolean,
    screensaverEnabled: Boolean = true,
    screensaverMinutes: Int = 10,
    downloadedTracks: List<Track>,
    onPlayTracks: (List<Track>, Int) -> Unit,
) {
    var section by remember { mutableStateOf(TvSection.HOME) }
    var openAlbum by remember { mutableStateOf<Album?>(null) }
    val firstFocus = remember { FocusRequester() }
    // Screensaver idle tracking (spec UI-15/9.11).
    var idleResetKey by remember { mutableIntStateOf(0) }
    var screensaverActive by remember { mutableStateOf(false) }
    LaunchedEffect(
        screensaverEnabled, screensaverMinutes, idleResetKey,
    ) {
        screensaverActive = false
        if (screensaverEnabled) {
            delay(screensaverMinutes.coerceIn(1, 60) * 60_000L)
            screensaverActive = true
        }
    }
    if (screensaverActive) {
        TvScreensaver(
            session = session,
            playback = playback,
            onExit = {
                screensaverActive = false
                idleResetKey++
            },
        )
        return
    }

    LaunchedEffect(Unit) {
        try {
            firstFocus.requestFocus()
        } catch (e: Exception) {
            // Focus lands on the first focusable instead.
        }
    }
    BackHandler(enabled = openAlbum != null) { openAlbum = null }

    Row(
        modifier = Modifier
            .fillMaxSize()
            .onKeyEvent {
                // Any remote interaction resets the idle timer.
                idleResetKey++
                false
            },
    ) {
        // Left vertical navigation (spec UI-15).
        Column(
            modifier = Modifier
                .width(220.dp)
                .fillMaxHeight()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(bottom = 16.dp),
            )
            TvSection.entries.forEachIndexed { index, item ->
                TvNavItem(
                    label = stringResource(item.labelRes),
                    selected = section == item && openAlbum == null,
                    modifier = if (index == 0) {
                        Modifier.focusRequester(firstFocus)
                    } else {
                        Modifier
                    },
                    onClick = {
                        section = item
                        openAlbum = null
                    },
                )
            }
            if (offlineMode) {
                Text(
                    text = stringResource(R.string.tv_offline),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = 16.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(24.dp),
        ) {
            val album = openAlbum
            when {
                album != null -> TvAlbumDetail(
                    session = session,
                    album = album,
                    currentTrackId = playback.currentTrack?.id,
                    onPlayTracks = { tracks, index ->
                        onPlayTracks(tracks, index)
                        section = TvSection.NOW_PLAYING
                        openAlbum = null
                    },
                )
                section == TvSection.NOW_PLAYING -> TvNowPlaying(
                    session = session,
                    playback = playback,
                    offlineMode = offlineMode,
                )
                offlineMode -> TvTrackList(
                    title = stringResource(R.string.tv_downloaded_tracks_title),
                    tracks = downloadedTracks,
                    currentTrackId = playback.currentTrack?.id,
                    onPlayTracks = { tracks, index ->
                        onPlayTracks(tracks, index)
                        section = TvSection.NOW_PLAYING
                    },
                )
                else -> TvAlbumGrid(
                    session = session,
                    alphabetical = section == TvSection.ALBUMS,
                    onAlbumClick = { openAlbum = it },
                )
            }
        }
    }
}

@Composable
private fun TvNavItem(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .onFocusChanged { focused = it.isFocused }
            .border(
                width = if (focused) 3.dp else 0.dp,
                color = MaterialTheme.colorScheme.primary,
                shape = MaterialTheme.shapes.medium,
            ),
        shape = MaterialTheme.shapes.medium,
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
        )
    }
}

@Composable
private fun TvAlbumGrid(
    session: Session,
    alphabetical: Boolean,
    onAlbumClick: (Album) -> Unit,
) {
    var albums by remember(session, alphabetical) {
        mutableStateOf<List<Album>?>(null)
    }
    var failed by remember(session, alphabetical) { mutableStateOf(false) }

    LaunchedEffect(session, alphabetical) {
        albums = null
        failed = false
        albums = try {
            if (alphabetical) {
                when (
                    val result = session.client.getAlbumList(
                        session.server, session.credentials,
                        AlbumListType.ALPHABETICAL_BY_NAME, size = 100,
                    )
                ) {
                    is NavidromeResult.Success -> result.value
                    is NavidromeResult.Failure -> {
                        failed = true
                        emptyList()
                    }
                }
            } else {
                coroutineScope {
                    val newest = async {
                        session.client.getAlbumList(
                            session.server, session.credentials,
                            AlbumListType.NEWEST, size = 30,
                        )
                    }
                    val recent = async {
                        session.client.getAlbumList(
                            session.server, session.credentials,
                            AlbumListType.RECENT, size = 30,
                        )
                    }
                    val results = listOf(newest.await(), recent.await())
                    val merged = results.flatMap { result ->
                        (result as? NavidromeResult.Success)?.value
                            ?: emptyList()
                    }.distinctBy { it.id }
                    if (merged.isEmpty() &&
                        results.all { it is NavidromeResult.Failure }
                    ) {
                        failed = true
                    }
                    merged
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            failed = true
            emptyList()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = stringResource(
                if (alphabetical) {
                    R.string.tv_section_albums
                } else {
                    R.string.tv_recent_albums_title
                },
            ),
            style = MaterialTheme.typography.headlineMedium,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        val current = albums
        when {
            current == null -> LoadingBox()
            failed -> MessageBox(stringResource(R.string.tv_albums_load_failed))
            current.isEmpty() -> MessageBox(stringResource(R.string.home_no_albums))
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = 190.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(current, key = { it.id }) { album ->
                    TvAlbumCard(
                        album = album,
                        coverUrl = session.coverUrl(album.coverArtId, sizePx = 400),
                        onClick = { onAlbumClick(album) },
                    )
                }
            }
        }
    }
}

@Composable
private fun TvAlbumCard(album: Album, coverUrl: String?, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        onClick = onClick,
        modifier = Modifier
            .onFocusChanged { focused = it.isFocused }
            .border(
                width = if (focused) 3.dp else 0.dp,
                color = MaterialTheme.colorScheme.primary,
                shape = MaterialTheme.shapes.medium,
            ),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            CoverImage(
                coverUrl = coverUrl,
                label = album.name,
                size = 160.dp,
            )
            Text(
                text = album.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 10.dp),
            )
            album.artist?.let { artist ->
                Text(
                    text = artist,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun TvAlbumDetail(
    session: Session,
    album: Album,
    currentTrackId: String?,
    onPlayTracks: (List<Track>, Int) -> Unit,
) {
    var tracks by remember(session, album.id) {
        mutableStateOf<List<Track>?>(null)
    }
    var failed by remember(session, album.id) { mutableStateOf(false) }

    LaunchedEffect(session, album.id) {
        tracks = null
        failed = false
        when (
            val result = session.client.getAlbum(
                session.server, session.credentials, album.id,
            )
        ) {
            is NavidromeResult.Success -> tracks = result.value.tracks
            is NavidromeResult.Failure -> {
                failed = true
                tracks = emptyList()
            }
        }
    }

    val current = tracks
    when {
        current == null -> LoadingBox()
        failed -> MessageBox(stringResource(R.string.tv_albums_load_failed))
        else -> TvTrackList(
            title = album.name,
            tracks = current,
            currentTrackId = currentTrackId,
            onPlayTracks = onPlayTracks,
        )
    }
}

@Composable
private fun TvTrackList(
    title: String,
    tracks: List<Track>,
    currentTrackId: String?,
    onPlayTracks: (List<Track>, Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        if (tracks.isEmpty()) {
            MessageBox(stringResource(R.string.tv_no_tracks))
            return
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(tracks, key = { index, track -> "$index-${track.id}" }) { index, track ->
                var focused by remember { mutableStateOf(false) }
                Surface(
                    onClick = { onPlayTracks(tracks, index) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .onFocusChanged { focused = it.isFocused }
                        .border(
                            width = if (focused) 3.dp else 0.dp,
                            color = MaterialTheme.colorScheme.primary,
                            shape = MaterialTheme.shapes.medium,
                        ),
                    shape = MaterialTheme.shapes.medium,
                    color = if (track.id == currentTrackId) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                ) {
                    Row(
                        modifier = Modifier.padding(
                            horizontal = 16.dp,
                            vertical = 12.dp,
                        ),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = track.trackNumber?.toString() ?: "",
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.width(48.dp),
                        )
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            track.artist?.let { artist ->
                                Text(
                                    text = artist,
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme
                                        .colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Text(
                            text = formatDuration(track.durationSeconds),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}

/**
 * TV playback screen (spec UI-15): rotating circular cover left,
 * synced lyrics right; plain or missing lyrics show track info.
 * Previous lyrics/info never carry over to the next track because
 * state is keyed by track id.
 */
@Composable
private fun TvNowPlaying(
    session: Session,
    playback: PlaybackController,
    offlineMode: Boolean,
) {
    val track = playback.currentTrack
    if (track == null) {
        MessageBox(stringResource(R.string.tv_no_track_playing))
        return
    }

    LaunchedEffect(track.id, playback.isPlaying) {
        while (true) {
            playback.refreshPosition()
            delay(500L)
        }
    }

    // LP rotation: one revolution per 10 s while playing.
    var angle by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(playback.isPlaying) {
        while (playback.isPlaying) {
            delay(50L)
            angle = (angle + 1.8f) % 360f
        }
    }

    var lyrics by remember(track.id) { mutableStateOf<Lyrics?>(null) }
    var lyricsLoaded by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(track.id, offlineMode) {
        lyrics = null
        lyricsLoaded = false
        if (!offlineMode) {
            val result = session.client.getLyrics(
                session.server, session.credentials, track,
            )
            if (result is NavidromeResult.Success) {
                lyrics = result.value
            }
        }
        lyricsLoaded = true
    }

    Row(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Box(Modifier.width(380.dp).aspectRatio(1f), contentAlignment = Alignment.Center) {
                VinylSurface(Modifier.fillMaxSize())
                CoverImage(
                    coverUrl = if (offlineMode) {
                        null
                    } else {
                        session.coverUrl(track.coverArtId, sizePx = 800)
                    },
                    label = track.album ?: track.title,
                    size = 0.dp,
                    modifier = Modifier.fillMaxSize(.44f).clip(CircleShape).graphicsLayer { rotationZ = angle },
                )
                Box(Modifier.fillMaxSize(.032f).background(androidx.compose.ui.graphics.Color.Black, CircleShape))
            }
            Text(
                text = track.title,
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 24.dp),
            )
            val subtitle = listOfNotNull(track.artist, track.album)
                .joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 6.dp),
                )
            }
            Row(
                modifier = Modifier.padding(top = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                DeckButton(Mark.Previous, stringResource(R.string.a11y_previous)) { playback.previous() }
                DeckButton(if (playback.isPlaying) Mark.Pause else Mark.Play,
                    stringResource(if (playback.isPlaying) R.string.a11y_pause else R.string.a11y_play),
                    big = true) { playback.togglePlayPause() }
                DeckButton(Mark.Next, stringResource(R.string.a11y_next)) { playback.next() }
            }
            Text(
                text = stringResource(
                    R.string.tv_position,
                    formatPosition(playback.positionMs),
                    formatPosition(playback.durationMs),
                ),
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight()
                .padding(start = 32.dp),
            contentAlignment = Alignment.Center,
        ) {
            val current = lyrics
            when {
                !lyricsLoaded -> LoadingBox()
                current != null && current.synced && current.lines.isNotEmpty() ->
                    TvSyncedLyrics(
                        lyrics = current,
                        positionMs = playback.positionMs,
                    )
                // TV rule: plain/no lyrics -> track info (spec UI-15).
                else -> Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = track.title,
                        style = MaterialTheme.typography.headlineSmall,
                        textAlign = TextAlign.Center,
                    )
                    track.artist?.let { artist ->
                        Text(
                            text = artist,
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                    track.album?.let { album ->
                        Text(
                            text = album,
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                    }
                    track.suffix?.let { suffix ->
                        val bitRate = track.bitRateKbps
                        Text(
                            text = if (bitRate != null) {
                                stringResource(
                                    R.string.tv_format_bitrate,
                                    suffix.uppercase(),
                                    bitRate,
                                )
                            } else {
                                suffix.uppercase()
                            },
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvSyncedLyrics(lyrics: Lyrics, positionMs: Long) {
    val listState = rememberLazyListState()
    val currentIndex = lyrics.lines.indexOfLast { line ->
        (line.startMs ?: Long.MAX_VALUE) <= positionMs
    }
    LaunchedEffect(currentIndex) {
        if (currentIndex > 0) {
            listState.animateScrollToItem(
                (currentIndex - 2).coerceAtLeast(0),
            )
        }
    }
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(lyrics.lines) { index, line ->
            val isCurrent = index == currentIndex
            Text(
                text = line.text.ifEmpty { " " },
                style = if (isCurrent) {
                    MaterialTheme.typography.headlineSmall
                } else {
                    MaterialTheme.typography.titleLarge
                },
                fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                color = if (isCurrent) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
            )
        }
    }
}

/**
 * TV screensaver (spec UI-15): album art + track info whose
 * position changes every 30 seconds to avoid burn-in; music
 * keeps playing and any remote key exits.
 */
@Composable
private fun TvScreensaver(
    session: Session,
    playback: PlaybackController,
    onExit: () -> Unit,
) {
    var positionIndex by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            positionIndex = (positionIndex + 1) % 4
        }
    }
    val alignments = listOf(
        Alignment.TopStart,
        Alignment.TopEnd,
        Alignment.BottomStart,
        Alignment.BottomEnd,
    )
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .onKeyEvent {
                onExit()
                true
            }
            .padding(48.dp),
        contentAlignment = alignments[positionIndex],
    ) {
        val track = playback.currentTrack
        Column {
            Text(
                text = stringResource(R.string.tv_screensaver_title),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (track != null) {
                CoverImage(
                    coverUrl = session.coverUrl(
                        track.coverArtId, sizePx = 600,
                    ),
                    label = track.album ?: track.title,
                    size = 220.dp,
                )
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 16.dp),
                )
                track.artist?.let { artist ->
                    Text(
                        text = artist,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            } else {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.headlineLarge,
                )
            }
        }
    }
}
