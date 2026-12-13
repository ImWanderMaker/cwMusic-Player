package kr.ai.cw.music.ui

import kr.ai.cw.music.R
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.ai.cw.music.data.ExternalLyricsStore
import kr.ai.cw.music.playback.PlaybackController
import kr.ai.cw.music.playback.RepeatMode
import kr.ai.cw.music.playback.ShuffleMode
import kr.ai.cw.music.shared.model.Lyrics
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult

/**
 * Full player (spec UI-01, phase 3 subset): large cover, title/artist,
 * seek bar, previous/play-pause/next, shuffle/repeat toggles,
 * favorite, queue entry.
 *
 * Lyrics toggle (spec UI-02/9.9): server synced lyrics highlight
 * the current line and auto-scroll; plain lyrics scroll manually.
 * External lyrics search is opt-in and excluded for now (TODO).
 * TODO(phase 6): rotating LP (10 s/revolution with accel/decel),
 * device switch, actual-quality display, download button, volume.
 * Cover is static for now.
 */
@Composable
fun FullPlayerScreen(
    session: Session,
    playback: PlaybackController,
    offlineMode: Boolean = false,
    externalLyricsChoice: Boolean? = false,
    onExternalLyricsChoiceChange: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val track = playback.currentTrack
    val scope = rememberCoroutineScope()
    var showLyrics by remember { mutableStateOf(false) }

    LaunchedEffect(track?.id, playback.isPlaying) {
        while (true) {
            playback.refreshPosition()
            delay(500L)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.player_close)) }
        }
        if (track == null) {
            MessageBox(stringResource(R.string.player_no_track))
            return
        }

        if (showLyrics) {
            LyricsPanel(
                session = session,
                track = track,
                playback = playback,
                offlineMode = offlineMode,
                externalLyricsChoice = externalLyricsChoice,
                onExternalLyricsChoiceChange = onExternalLyricsChoiceChange,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(300.dp)
                    .padding(vertical = 24.dp),
            )
        } else {
            CoverImage(
                coverUrl = if (offlineMode) {
                    null
                } else {
                    session.coverUrl(track.coverArtId, sizePx = 800)
                },
                label = track.album ?: track.title,
                size = 300.dp,
                modifier = Modifier.padding(vertical = 24.dp),
            )
        }
        Text(
            text = track.title,
            style = MaterialTheme.typography.titleLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        val subtitle = listOfNotNull(track.artist, track.album).joinToString(" · ")
        if (subtitle.isNotEmpty()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = 4.dp),
            )
        }

        // Seek bar: local scrub value while dragging, seek on release.
        var scrubFraction by remember(track.id) { mutableStateOf<Float?>(null) }
        val duration = playback.durationMs
        val fraction = scrubFraction ?: if (duration > 0L) {
            (playback.positionMs.toFloat() / duration.toFloat()).coerceIn(0f, 1f)
        } else {
            0f
        }
        val seekLabel = stringResource(R.string.a11y_seek)
        Slider(
            value = fraction,
            onValueChange = { scrubFraction = it },
            onValueChangeFinished = {
                val target = scrubFraction
                scrubFraction = null
                if (target != null && duration > 0L) {
                    playback.seekTo((target * duration).toLong())
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 24.dp)
                .semantics { contentDescription = seekLabel },
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatPosition(
                    scrubFraction?.let { (it * duration).toLong() }
                        ?: playback.positionMs,
                ),
                style = MaterialTheme.typography.bodySmall,
            )
            Text(
                text = formatPosition(duration),
                style = MaterialTheme.typography.bodySmall,
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = { playback.toggleShuffle() }) {
                Text(
                    text = stringResource(
                        if (playback.shuffleMode == ShuffleMode.SMART) {
                            R.string.player_shuffle_smart
                        } else {
                            R.string.player_shuffle
                        },
                    ),
                    color = if (playback.shuffleEnabled) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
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
                Text(
                    text = if (playback.isPlaying) "❚❚" else "▶",
                    style = MaterialTheme.typography.headlineMedium,
                )
            }
            TextButton(
                onClick = { playback.next() },
                modifier = Modifier.semantics {
                    contentDescription = nextLabel
                },
            ) { Text("⏭") }
            TextButton(onClick = { playback.cycleRepeat() }) {
                Text(
                    text = when (playback.repeatMode) {
                        RepeatMode.OFF -> stringResource(R.string.player_repeat)
                        RepeatMode.ALL -> stringResource(R.string.player_repeat_all)
                        RepeatMode.ONE -> stringResource(R.string.player_repeat_one)
                    },
                    color = if (playback.repeatMode == RepeatMode.OFF) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                )
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            TextButton(
                // Favorite editing is blocked offline (spec 4.3).
                enabled = !offlineMode,
                onClick = {
                    val target = !track.starred
                    scope.launch {
                        val result = session.client.setTrackStarred(
                            session.server, session.credentials, track.id, target,
                        )
                        if (result is NavidromeResult.Success) {
                            playback.updateTrackStarred(track.id, target)
                        }
                    }
                },
            ) {
                Text(
                    text = (if (track.starred) "♥ " else "♡ ") +
                        stringResource(R.string.player_favorite),
                    color = if (track.starred) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            TextButton(onClick = { showLyrics = !showLyrics }) {
                Text(
                    text = stringResource(R.string.player_lyrics),
                    color = if (showLyrics) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
            TextButton(onClick = onOpenQueue) { Text(stringResource(R.string.player_queue)) }
        }

        PlaybackExtrasRow(playback = playback)
    }
}

/**
 * Sleep timer, playback speed and A-B repeat (spec section 3,
 * phase 8), operated from the full player.
 */
@Composable
private fun PlaybackExtrasRow(playback: PlaybackController) {
    var showSleepDialog by remember { mutableStateOf(false) }
    var showSpeedDialog by remember { mutableStateOf(false) }

    if (showSleepDialog) {
        AlertDialog(
            onDismissRequest = { showSleepDialog = false },
            title = { Text(stringResource(R.string.player_sleep_timer)) },
            text = {
                Column {
                    listOf(5, 10, 15, 30, 45, 60).forEach { minutes ->
                        TextButton(
                            onClick = {
                                playback.setSleepTimer(minutes, false)
                                showSleepDialog = false
                            },
                        ) { Text(stringResource(R.string.player_sleep_after_minutes, minutes)) }
                    }
                    TextButton(
                        onClick = {
                            playback.setSleepTimer(null, true)
                            showSleepDialog = false
                        },
                    ) { Text(stringResource(R.string.player_sleep_at_track_end)) }
                    TextButton(
                        onClick = {
                            playback.cancelSleepTimer()
                            showSleepDialog = false
                        },
                    ) { Text(stringResource(R.string.common_off)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSleepDialog = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
        )
    }
    if (showSpeedDialog) {
        AlertDialog(
            onDismissRequest = { showSpeedDialog = false },
            title = { Text(stringResource(R.string.player_speed)) },
            text = {
                Column {
                    listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)
                        .forEach { speed ->
                            TextButton(
                                onClick = {
                                    playback.applyPlaybackSpeed(speed)
                                    showSpeedDialog = false
                                },
                            ) {
                                Text(
                                    text = formatSpeed(speed) +
                                        if (playback.playbackSpeed == speed) {
                                            " ✓"
                                        } else {
                                            ""
                                        },
                                )
                            }
                        }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSpeedDialog = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
        )
    }

    val sleepActive = playback.sleepAtTrackEnd ||
        playback.sleepTimerEndsAtMs > System.currentTimeMillis()
    val sleepLabel = when {
        playback.sleepAtTrackEnd ->
            stringResource(R.string.player_sleep_track_end_label)
        playback.sleepTimerEndsAtMs > System.currentTimeMillis() -> {
            val remainMin = (
                (playback.sleepTimerEndsAtMs - System.currentTimeMillis() +
                    59_999L) / 60_000L
                ).coerceAtLeast(1L)
            stringResource(
                R.string.player_sleep_minutes_label,
                remainMin.toInt(),
            )
        }
        else -> stringResource(R.string.player_sleep_label)
    }
    val abLabel = when {
        playback.abStartMs != null && playback.abEndMs != null ->
            "A-B ${formatPosition(playback.abStartMs ?: 0L)}-" +
                formatPosition(playback.abEndMs ?: 0L)
        playback.abStartMs != null ->
            stringResource(
                R.string.player_ab_set_b,
                formatPosition(playback.abStartMs ?: 0L),
            )
        else -> stringResource(R.string.player_ab_repeat)
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        TextButton(onClick = { showSleepDialog = true }) {
            Text(
                text = sleepLabel,
                color = if (sleepActive) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        TextButton(onClick = { showSpeedDialog = true }) {
            Text(
                text = stringResource(
                    R.string.player_speed_label,
                    formatSpeed(playback.playbackSpeed),
                ),
                color = if (playback.playbackSpeed != 1f) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
        TextButton(onClick = { playback.cycleAbRepeat() }) {
            Text(
                text = abLabel,
                color = if (playback.abStartMs != null) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

private fun formatSpeed(speed: Float): String =
    if (speed == speed.toInt().toFloat()) {
        "${speed.toInt()}x"
    } else {
        "${speed}x"
    }


/**
 * Lyrics panel (spec UI-02/9.9). Priority (spec 9.9): server
 * synced, external synced, server plain, external plain.
 * Embedded lyrics are not extracted yet (TODO), so those steps
 * are skipped. External lyrics are opt-in: the first visit asks,
 * the choice is remembered, and while off (or offline, or hidden
 * for this track) no external request is made and cached results
 * are not shown. Provider failure falls back silently.
 */
@Composable
private fun LyricsPanel(
    session: Session,
    track: Track,
    playback: PlaybackController,
    offlineMode: Boolean,
    externalLyricsChoice: Boolean?,
    onExternalLyricsChoiceChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val externalStore = remember { ExternalLyricsStore(context) }
    var lyrics by remember(track.id) { mutableStateOf<Lyrics?>(null) }
    var sourceLabel by remember(track.id) { mutableStateOf<String?>(null) }
    var isExternalSource by remember(track.id) { mutableStateOf(false) }
    val serverSourceLabel = stringResource(R.string.lyrics_source_server)
    val externalSourceLabel =
        stringResource(R.string.lyrics_source_external)
    var loaded by remember(track.id) { mutableStateOf(false) }
    var failed by remember(track.id) { mutableStateOf(false) }
    var reloadKey by remember(track.id) { mutableStateOf(0) }
    var forceRefresh by remember(track.id) { mutableStateOf(false) }

    LaunchedEffect(track.id, offlineMode, externalLyricsChoice, reloadKey) {
        loaded = false
        failed = false
        lyrics = null
        sourceLabel = null
        if (offlineMode) {
            loaded = true
            return@LaunchedEffect
        }
        val serverResult = session.client.getLyrics(
            session.server, session.credentials, track,
        )
        val serverLyrics = (serverResult as? NavidromeResult.Success)?.value
        if (serverLyrics != null && serverLyrics.synced) {
            lyrics = serverLyrics
            sourceLabel = serverSourceLabel
            isExternalSource = false
            loaded = true
            return@LaunchedEffect
        }
        var externalLyrics: Lyrics? = null
        if (externalLyricsChoice == true) {
            externalLyrics = externalStore.fetch(
                track,
                forceRefresh = forceRefresh,
            )
            forceRefresh = false
        }
        when {
            externalLyrics != null && externalLyrics.synced -> {
                lyrics = externalLyrics
                sourceLabel = externalSourceLabel
                isExternalSource = true
            }
            serverLyrics != null -> {
                lyrics = serverLyrics
                sourceLabel = serverSourceLabel
            isExternalSource = false
            }
            externalLyrics != null -> {
                lyrics = externalLyrics
                sourceLabel = externalSourceLabel
                isExternalSource = true
            }
            serverResult is NavidromeResult.Failure &&
                externalLyricsChoice != true -> failed = true
        }
        loaded = true
    }

    Column(modifier = modifier) {
        val current = lyrics
        when {
            !loaded -> Box(modifier = Modifier.weight(1f)) {
                MessageBox(stringResource(R.string.lyrics_loading))
            }
            offlineMode -> Box(modifier = Modifier.weight(1f)) {
                MessageBox(
                    stringResource(R.string.lyrics_offline),
                )
            }
            failed -> Box(modifier = Modifier.weight(1f)) {
                MessageBox(stringResource(R.string.lyrics_load_failed))
            }
            current == null || current.lines.isEmpty() ->
                Box(modifier = Modifier.weight(1f)) {
                    MessageBox(stringResource(R.string.lyrics_none))
                }
            else -> {
                val listState = rememberLazyListState()
                val currentIndex = if (current.synced) {
                    current.lines.indexOfLast { line ->
                        (line.startMs ?: Long.MAX_VALUE) <= playback.positionMs
                    }
                } else {
                    -1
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
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    itemsIndexed(current.lines) { index, line ->
                        val isCurrent = index == currentIndex
                        Text(
                            text = line.text.ifEmpty { " " },
                            style = if (isCurrent) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.bodyMedium
                            },
                            fontWeight = if (isCurrent) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                            color = when {
                                isCurrent -> MaterialTheme.colorScheme.primary
                                current.synced ->
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                else -> MaterialTheme.colorScheme.onSurface
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = line.startMs != null) {
                                    line.startMs?.let { playback.seekTo(it) }
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (!offlineMode && externalLyricsChoice == null) {
            // First lyrics visit (spec 9.9): ask before any
            // external request; the choice is remembered.
            Text(
text = stringResource(R.string.lyrics_external_ask),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
            ) {
                TextButton(
                    onClick = { onExternalLyricsChoiceChange(true) },
                ) { Text(stringResource(R.string.lyrics_external_enable)) }
                TextButton(
                    onClick = { onExternalLyricsChoiceChange(false) },
                ) { Text(stringResource(R.string.common_off)) }
            }
        } else if (sourceLabel != null) {
            val label = sourceLabel!!
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.lyrics_source_label, label),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isExternalSource) {
                    TextButton(
                        onClick = {
                            forceRefresh = true
                            reloadKey++
                        },
                    ) { Text(stringResource(R.string.lyrics_search_again)) }
                    TextButton(
                        onClick = {
                            // Wrong result (spec 9.9): hide external
                            // lyrics for this track from now on.
                            externalStore.block(track)
                            reloadKey++
                        },
                    ) { Text(stringResource(R.string.lyrics_hide_wrong)) }
                }
            }
        }
    }
}

/**
 * Queue screen (spec 3.2 / UI-07, phase 10): current queue in
 * order, already-played tracks dimmed, current track highlighted,
 * auto-selected tracks (추천곡) marked, auto-selection switch,
 * remove / move up-down / clear-all editing. Drag reorder,
 * swipe removal and multi-select are later phases; up/down
 * buttons are the conservative editing affordance for now.
 */
@Composable
fun QueueScreen(
    session: Session,
    playback: PlaybackController,
    offlineMode: Boolean = false,
    autoSelectEnabled: Boolean = true,
    onAutoSelectChange: (Boolean) -> Unit = {},
    onBack: () -> Unit,
    onTrackMenu: (kr.ai.cw.music.shared.model.Track) -> TrackMenuActions,
) {
    var showClearConfirm by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text(stringResource(R.string.common_back)) }
            Text(
                text = stringResource(R.string.queue_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (playback.queue.isNotEmpty()) {
                TextButton(onClick = { showClearConfirm = true }) {
                    Text(stringResource(R.string.queue_clear))
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.queue_auto_select),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            androidx.compose.material3.Switch(
                checked = autoSelectEnabled,
                onCheckedChange = onAutoSelectChange,
            )
        }
        if (playback.queue.isEmpty()) {
            MessageBox(stringResource(R.string.queue_empty))
        } else {
            val recommendedLabel = stringResource(R.string.queue_recommended)
            val removeLabel = stringResource(R.string.a11y_queue_remove)
            val moveUpLabel = stringResource(R.string.a11y_move_up)
            val moveDownLabel = stringResource(R.string.a11y_move_down)
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(
                    playback.queue,
                    key = { index, track -> "$index-${track.id}" },
                ) { index, track ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .then(
                                    if (index < playback.currentIndex) {
                                        Modifier.graphicsLayer(alpha = 0.45f)
                                    } else {
                                        Modifier
                                    },
                                ),
                        ) {
                            TrackRow(
                                track = track,
                                isCurrent = index == playback.currentIndex,
                                coverUrl = if (offlineMode) {
                                    null
                                } else {
                                    session.coverUrl(track.coverArtId)
                                },
                                onClick = { playback.jumpTo(index) },
                                menuActions = onTrackMenu(track),
                            )
                            if (track.id in playback.autoSelectedIds) {
                                Text(
                                    text = recommendedLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(
                                        start = 76.dp,
                                        bottom = 4.dp,
                                    ),
                                )
                            }
                        }
                        QueueEditButton(
                            text = "↑",
                            label = moveUpLabel,
                            enabled = index > 0,
                        ) { playback.moveInQueue(index, -1) }
                        QueueEditButton(
                            text = "↓",
                            label = moveDownLabel,
                            enabled = index < playback.queue.lastIndex,
                        ) { playback.moveInQueue(index, 1) }
                        QueueEditButton(
                            text = "✕",
                            label = removeLabel,
                            enabled = true,
                        ) { playback.removeFromQueue(index) }
                    }
                }
            }
        }
    }
    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { Text(stringResource(R.string.queue_clear)) },
            text = { Text(stringResource(R.string.queue_clear_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showClearConfirm = false
                        playback.clearQueue()
                    },
                ) { Text(stringResource(R.string.queue_clear)) }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

@Composable
private fun QueueEditButton(
    text: String,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        Text(text = text)
    }
}
