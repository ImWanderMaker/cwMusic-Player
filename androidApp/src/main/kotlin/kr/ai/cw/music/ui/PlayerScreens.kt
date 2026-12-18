package kr.ai.cw.music.ui

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import kotlinx.coroutines.flow.first

import androidx.compose.foundation.horizontalScroll

import androidx.compose.foundation.border

import kr.ai.cw.music.R
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import kr.ai.cw.music.data.EmbeddedLyrics
import kr.ai.cw.music.data.DownloadState
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.withFrameNanos
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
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
import androidx.compose.foundation.layout.PaddingValues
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
import kr.ai.cw.music.connect.ConnectManager
import kr.ai.cw.music.connect.ConnectStatus
import kr.ai.cw.music.connect.DevicePanelDialog

/**
 * Full player (spec UI-01): rotating LP (10s/revolution,
 * accel/decel, resume angle kept), tap to enlarge, double-tap
 * to favorite (can be disabled), device label, title/artist,
 * actual source quality, favorite/download state button, seek
 * bar, transport, volume, lyrics/queue, rating/share/details.
 * Wide windows (tablet/foldable/landscape, spec UI-14) put the
 * LP and controls side by side.
 */
@Composable
fun FullPlayerScreen(
    session: Session,
    playback: PlaybackController,
    offlineMode: Boolean = false,
    externalLyricsChoice: Boolean? = false,
    onExternalLyricsChoiceChange: (Boolean) -> Unit = {},
    onShare: (ShareRequest) -> Unit = {},
    menuFor: (Track) -> TrackMenuActions,
    isDownloaded: Boolean = false,
    downloadState: DownloadState? = null,
    onDownloadToggle: (Track) -> Unit = {},
    doubleTapFavorite: Boolean = true,
    lyricsFontScale: Float = 1f,
    onLyricsFontScaleChange: (Float) -> Unit = {},
    lyricsSyncOffsetMs: Long = 0L,
    onLyricsSyncOffsetChange: (Long) -> Unit = {},
    localLyricsUri: (Track) -> String? = { null },
    onBack: () -> Unit,
    onOpenQueue: () -> Unit,
) {
    val track = playback.currentTrack

    var showLyrics by remember { mutableStateOf(false) }
    var lyricsFullscreen by remember { mutableStateOf(false) }
    var menuOpen by remember(track?.id) { mutableStateOf(false) }
    var ratingOpen by remember(track?.id) { mutableStateOf(false) }
    var showCoverZoom by remember { mutableStateOf(false) }
    var extrasOpen by remember { mutableStateOf(false) }
    var heartBurst by remember { mutableStateOf(false) }

    LaunchedEffect(track?.id, playback.isPlaying) {
        while (true) {
            playback.refreshPosition()
            delay(500L)
        }
    }
    // Back from lyrics returns to the LP first (spec UI-19).
    BackHandler(enabled = showLyrics) {
        showLyrics = false
        lyricsFullscreen = false
    }
    BackHandler(enabled = extrasOpen) { extrasOpen = false }
    LaunchedEffect(heartBurst) {
        if (heartBurst) {
            delay(700L)
            heartBurst = false
        }
    }

    fun toggleFavorite() {
        if (track != null && !offlineMode) menuFor(track).onToggleStar?.invoke()
    }

    if (track == null) {
        Column(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(modifier = Modifier.fillMaxWidth()) {
                PlayerBackButton(onBack)
            }
            MessageBox(stringResource(R.string.player_no_track))
        }
        return
    }

    val coverUrl = session.coverUrl(track.coverArtId, sizePx = 800)

    val lpAndLyrics: @Composable (Modifier) -> Unit = { modifier ->
        Box(
            modifier = modifier.pointerInput(track.id) {
                var dragTotal = 0f
                detectHorizontalDragGestures(
                    onDragStart = { dragTotal = 0f },
                    onHorizontalDrag = { _, amount ->
                        dragTotal += amount
                    },
                    onDragEnd = {
                        // Swipe opens/closes lyrics (spec UI-02);
                        // the LP keeps rotating behind them.
                        if (kotlin.math.abs(dragTotal) > 80f) {
                            showLyrics = !showLyrics
                        }
                    },
                )
            },
            contentAlignment = Alignment.Center,
        ) {
            RotatingLp(
                coverUrl = coverUrl,
                label = track.album ?: track.title,
                isPlaying = playback.isPlaying,
                modifier = Modifier.fillMaxSize(),
                onTap = { showCoverZoom = true },
                onDoubleTap = {
                    if (doubleTapFavorite && !offlineMode) {
                        if (!track.starred) {
                            heartBurst = true
                            toggleFavorite()
                        }
                    }
                },
            )
            if (showLyrics) {
                LyricsPanel(
                    session = session,
                    track = track,
                    playback = playback,
                    offlineMode = offlineMode,
                    externalLyricsChoice = externalLyricsChoice,
                    onExternalLyricsChoiceChange =
                        onExternalLyricsChoiceChange,
                    fontScale = lyricsFontScale,
                    onFontScaleChange = onLyricsFontScaleChange,
                    syncOffsetMs = lyricsSyncOffsetMs,
                    onSyncOffsetChange = onLyricsSyncOffsetChange,
                    localUri = localLyricsUri(track),
                    fullscreen = lyricsFullscreen,
                    onToggleFullscreen = {
                        lyricsFullscreen = !lyricsFullscreen
                    },
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            MaterialTheme.colorScheme.background
                                .copy(alpha = 0.64f),
                        )
                        .padding(8.dp),
                )
            }
            if (heartBurst) {
                Glyph(Mark.Heart, color = MaterialTheme.colorScheme.primary, size = 76.dp, solid = true)
            }
        }
    }

    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier = modifier.verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // 기기 칩을 누르면 재생 기기 선택 패널이 열린다.
            var showDevices by remember { mutableStateOf(false) }
            val connectState = ConnectManager.state.value
            if (showDevices) {
                DevicePanelDialog(
                    state = connectState,
                    myDeviceId = ConnectManager.myDeviceId,
                    onSelect = { device ->
                        showDevices = false
                        ConnectManager.transfer(device.deviceId)
                    },
                    onClose = { showDevices = false },
                    onManage = { showDevices = false },
                )
            }
            Row(
                Modifier.border(1.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    .clickable(
                        enabled = connectState.status !=
                            ConnectStatus.DISABLED,
                    ) { showDevices = true }
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(Mark.Volume, color = MaterialTheme.colorScheme.primary, size = 16.dp)
                Text(
                    text = if (connectState.status ==
                        ConnectStatus.DISABLED
                    ) {
                        stringResource(R.string.widget_this_device)
                    } else {
                        connectState.devices.firstOrNull {
                            it.deviceId == connectState.outputId
                        }?.name ?: stringResource(R.string.widget_this_device)
                    },
                    modifier = Modifier.padding(start = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(track.title, style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val subtitle = listOfNotNull(track.artist, track.album)
                        .joinToString(" · ")
                    if (subtitle.isNotEmpty()) {
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                DeckButton(Mark.Heart, stringResource(R.string.player_favorite),
                    active = track.starred, enabled = !offlineMode) { toggleFavorite() }
                DownloadStateButton(
                    isDownloaded = isDownloaded, state = downloadState,
                    enabled = !offlineMode || isDownloaded, onClick = { onDownloadToggle(track) },
                )
            }
            // Actual quality of the playing source (spec 3.1):
            // decoder-confirmed codec/bitrate/sample rate, with
            // local-vs-streaming source. The selected setting is
            // never shown as a measurement; server file values
            // are only the fallback before the decoder reports.
            val actual = playback.actualFormat
            val codecLabel = actual?.mimeType?.let { mime ->
                when {
                    mime.contains("flac") -> "FLAC"
                    mime.contains("mpeg") -> "MP3"
                    mime.contains("mp4") -> "AAC"
                    mime.contains("opus") -> "Opus"
                    mime.contains("ogg") -> "Vorbis"
                    mime.contains("wav") || mime.contains("wave") -> "WAV"
                    else -> actual.codecs?.uppercase()
                        ?: mime.substringAfter('/').uppercase()
                }
            } ?: track.suffix?.uppercase()
            val qualityParts = listOfNotNull(
                codecLabel,
                (actual?.bitrateBps?.div(1000)
                    ?: track.bitRateKbps)?.let { "$it kbps" },
                (actual?.sampleRateHz ?: track.samplingRateHz)
                    ?.let { hz ->
                        if (hz >= 1000) {
                            String.format("%.1f kHz", hz / 1000.0)
                        } else {
                            "$hz Hz"
                        }
                    },
                track.bitDepth?.takeIf {
                    actual?.isLocal == true || actual == null
                }?.let { "$it bit" },
                actual?.channelCount?.let { "$it ch" },
            ).joinToString(" · ")
            if (qualityParts.isNotEmpty()) {
                Text(
                    text = stringResource(
                        if (actual?.isLocal == true || isDownloaded) {
                            R.string.player_quality_local
                        } else {
                            R.string.player_quality_stream
                        },
                        qualityParts,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
            }

            var scrubFraction by remember(track.id) {
                mutableStateOf<Float?>(null)
            }
            val duration = playback.durationMs
            val fraction = scrubFraction ?: if (duration > 0L) {
                (playback.positionMs.toFloat() / duration.toFloat())
                    .coerceIn(0f, 1f)
            } else {
                0f
            }
            val seekLabel = stringResource(R.string.a11y_seek)
            DeckSlider(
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
                    .padding(top = 2.dp)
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
                    .padding(top = 3.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (playback.shuffleMode == ShuffleMode.SMART) {
                    androidx.compose.material3.IconButton(onClick = { playback.toggleShuffle() }) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Glyph(Mark.Shuffle, stringResource(R.string.player_shuffle_smart),
                                color = MaterialTheme.colorScheme.primary, size = 20.dp)
                            Text(stringResource(R.string.shuffle_smart_short), maxLines = 1,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                } else {
                    DeckButton(Mark.Shuffle, stringResource(R.string.player_shuffle),
                        active = playback.shuffleEnabled) { playback.toggleShuffle() }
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
                DeckButton(if (playback.isPlaying) Mark.Pause else Mark.Play,
                    playPauseLabel, big = true, loading = playback.isBuffering) { playback.togglePlayPause() }
                DeckButton(Mark.Next, nextLabel) { playback.next() }
                DeckButton(Mark.Repeat, stringResource(when (playback.repeatMode) {
                    RepeatMode.OFF -> R.string.player_repeat
                    RepeatMode.ALL -> R.string.player_repeat_all
                    RepeatMode.ONE -> R.string.player_repeat_one
                }), active = playback.repeatMode != RepeatMode.OFF,
                    badge = if (playback.repeatMode == RepeatMode.ONE) "1" else null,
                ) { playback.cycleRepeat() }
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Glyph(Mark.Volume, stringResource(R.string.player_volume), size = 20.dp)
                DeckSlider(value = playback.volume, onValueChange = { playback.applyVolume(it) },
                    modifier = Modifier.weight(1f).padding(start = 12.dp))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(onClick = { showLyrics = !showLyrics }) {
                    val tint = if (showLyrics) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                    Glyph(Mark.Song, color = tint, size = 19.dp)
                    Text(stringResource(R.string.player_lyrics), Modifier.padding(start = 8.dp), color = tint)
                }
                TextButton(onClick = onOpenQueue) {
                    Glyph(Mark.Queue, color = MaterialTheme.colorScheme.onSurface, size = 20.dp)
                    Text(stringResource(R.string.player_queue), Modifier.padding(start = 8.dp),
                        color = MaterialTheme.colorScheme.onSurface)
                }
            }
        }
    }

    val extraPanel: @Composable () -> Unit = {
        ExtraControlsHandle(extrasOpen) { extrasOpen = it }
        androidx.compose.animation.AnimatedVisibility(visible = extrasOpen) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 136.dp)
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ScrollableActions(centered = true) {
                    RatingStars(
                        rating = track.rating,
                        enabled = !offlineMode,
                        onRate = { rating ->
                            menuFor(track).onRate?.invoke(rating)
                        },
                    )

                    TextButton(
                        enabled = !offlineMode,
                        onClick = {
                            extrasOpen = false
                            onShare(
                                ShareRequest(
                                    ids = listOf(track.id),
                                    label = track.title,
                                ),
                            )
                        },
                    ) { Text(stringResource(R.string.common_share)) }
                }

                PlaybackExtrasRow(playback = playback)
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        val headerSpace = if (offlineMode) 48.dp else 0.dp
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(top = headerSpace)) {
            val boxMaxWidth = maxWidth
            val boxMaxHeight = maxHeight
            val wide = boxMaxWidth >= 700.dp || boxMaxWidth > boxMaxHeight * 1.35f
            if (wide) {
                // Tablet / unfolded foldable / landscape phone
                // (spec UI-14): LP left, controls right.
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(start = if (offlineMode) 24.dp else 54.dp,
                            end = if (offlineMode) 24.dp else 54.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val lpSize = minOf(boxMaxHeight * (if (showLyrics) .95f else .88f), boxMaxWidth * .42f)
                    lpAndLyrics(Modifier.size(lpSize))
                    Column(Modifier.weight(1f).fillMaxHeight().padding(start = 24.dp)) {
                        controls(Modifier.weight(1f).fillMaxWidth())
                        extraPanel()
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 24.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    // Reserve the handle and controls first. The square record takes
                    // the remaining space instead of clipping the lyrics/queue row.
                    val focusLyrics = lyricsFullscreen && showLyrics
                    val minArt = if (focusLyrics) boxMaxHeight * .48f
                        else minOf(186.dp, boxMaxHeight * .30f)
                    val maxArt = if (showLyrics) boxMaxWidth else boxMaxWidth * .84f
                    val reserved = if (extrasOpen) 136.dp else 0.dp
                    val controlsLimit = (boxMaxHeight - minArt - 64.dp - reserved)
                        .coerceAtLeast(48.dp)
                    lpAndLyrics(
                        Modifier.weight(1f).fillMaxWidth().padding(vertical = 4.dp)
                            .wrapContentSize(Alignment.Center)
                            .widthIn(max = maxArt).aspectRatio(1f),
                    )
                    controls(Modifier.fillMaxWidth().heightIn(max = controlsLimit))
                    extraPanel()
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            PlayerBackButton(onBack)
            if (offlineMode) {
                Row(verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    val tint = MaterialTheme.colorScheme.primary
                    Glyph(Mark.Offline, color = tint, size = 18.dp)
                    Text(stringResource(R.string.settings_offline_mode_title),
                        style = MaterialTheme.typography.labelLarge, color = tint)
                }
            }
            Box {
                DeckButton(Mark.More, stringResource(R.string.a11y_track_menu)) { menuOpen = true }
                if (menuOpen || ratingOpen) {
                    val actions = menuFor(track).copy(
                        isDownloaded = isDownloaded,
                        onToggleDownload = if (offlineMode && !isDownloaded) null else {
                            { onDownloadToggle(track) }
                        },
                    )
                    TrackMenu(actions, actions.isStarred, menuOpen,
                        onDismiss = { menuOpen = false },
                        onRatingRequest = { ratingOpen = true },
                    )
                    if (ratingOpen) {
                        RatingDialog(title = track.title, rating = actions.rating ?: track.rating,
                            onDismiss = { ratingOpen = false },
                            onRate = { actions.onRate?.invoke(it) })
                    }
                }
            }
        }
    }

    if (showCoverZoom) {
        AlertDialog(
            onDismissRequest = { showCoverZoom = false },
            title = { Text(track.album ?: track.title) },
            text = {
                CoverImage(
                    coverUrl = coverUrl,
                    label = track.album ?: track.title,
                    size = 320.dp,
                )
            },
            confirmButton = {
                TextButton(onClick = { showCoverZoom = false }) {
                    Text(stringResource(R.string.player_cover_close))
                }
            },
        )
    }

}

@Composable
private fun ExtraControlsHandle(expanded: Boolean, onChange: (Boolean) -> Unit) {
    val label = stringResource(if (expanded) R.string.player_extras_close else R.string.player_extras_open)
    val tint = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier = Modifier.fillMaxWidth().height(48.dp)
            .semantics { contentDescription = label }
            .clickable(onClickLabel = label) { onChange(!expanded) }
            .pointerInput(expanded) {
                val threshold = 12.dp.toPx()
                var distance = 0f
                detectVerticalDragGestures(
                    onDragStart = { distance = 0f },
                    onVerticalDrag = { _, dy -> distance += dy },
                    onDragEnd = {
                        if (!expanded && distance < -threshold) onChange(true)
                        if (expanded && distance > threshold) onChange(false)
                    },
                )
            },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(38.dp, 4.dp).background(tint.copy(alpha = .48f), CircleShape))
        Glyph(Mark.Down, color = if (expanded) MaterialTheme.colorScheme.primary else tint,
            size = 19.dp, modifier = Modifier.graphicsLayer { rotationZ = if (expanded) 0f else 180f })
    }
}

/** LP rotation speed: one revolution per 10 seconds (UI-01). */
private const val LP_DEGREES_PER_SECOND = 36f

/**
 * Rotating LP (spec UI-01): album image in the centre rotates
 * with the disc, clockwise, 10s per revolution, accelerating on
 * play and decelerating on pause, resuming from the stopped
 * angle. The frame loop only runs while this is composed, so
 * an invisible player does not render.
 */
@Composable
private fun RotatingLp(
    coverUrl: String?,
    label: String,
    isPlaying: Boolean,
    modifier: Modifier = Modifier,
    onTap: () -> Unit,
    onDoubleTap: () -> Unit,
) {
    var angle by remember { mutableStateOf(0f) }
    var velocity by remember { mutableStateOf(0f) }
    val lpLabel = stringResource(R.string.a11y_lp_cover)
    LaunchedEffect(isPlaying) {
        var lastFrameNanos = 0L
        while (true) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val dtSec =
                        (frameNanos - lastFrameNanos) / 1_000_000_000f
                    val target = if (isPlaying) {
                        LP_DEGREES_PER_SECOND
                    } else {
                        0f
                    }
                    // ~1.5s to full speed / to a stop.
                    val accel = LP_DEGREES_PER_SECOND / 1.5f
                    velocity = when {
                        velocity < target -> minOf(
                            target, velocity + accel * dtSec,
                        )
                        velocity > target -> maxOf(
                            target, velocity - accel * dtSec,
                        )
                        else -> velocity
                    }
                    angle = (angle + velocity * dtSec) % 360f
                }
                lastFrameNanos = frameNanos
            }
            if (!isPlaying && velocity == 0f) break
        }
    }
    Box(
        modifier = modifier
            .semantics { contentDescription = lpLabel }
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onTap() },
                    onDoubleTap = { onDoubleTap() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        VinylSurface(Modifier.fillMaxSize())
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { rotationZ = angle },
            contentAlignment = Alignment.Center,
        ) {

            Box(
                modifier = Modifier
                    .fillMaxSize(0.44f)
                    .clip(CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                CoverImage(
                    coverUrl = coverUrl,
                    label = label,
                    size = 0.dp,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            Canvas(modifier = Modifier.fillMaxSize(0.037f)) {
                drawCircle(androidx.compose.ui.graphics.Color(0x66FFFFFF))
                drawCircle(androidx.compose.ui.graphics.Color(0xFF08080A), radius = size.minDimension * .42f)
            }
        }
    }
}

/**
 * Download button states (spec UI-01): not downloaded = arrow
 * with a base line, completed = white arrow in an accent
 * circle, in progress = circular progress, failed = red,
 * waiting = grey. Tap: start / delete-confirm (caller) /
 * cancel / retry / cancel-waiting.
 */
@Composable
private fun DownloadStateButton(
    isDownloaded: Boolean,
    state: DownloadState?,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val label = stringResource(
        when {
            isDownloaded -> R.string.player_download_delete
            state is DownloadState.Failed ->
                R.string.player_download_retry
            state is DownloadState.Downloading ||
                state is DownloadState.Paused ->
                R.string.player_download_cancel
            state != null -> R.string.player_download_waiting
            else -> R.string.player_download_start
        },
    )
    androidx.compose.material3.IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.semantics { contentDescription = label },
    ) {
        when {
            isDownloaded -> Box(
                modifier = Modifier
                    .size(26.dp)
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(38))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(Mark.SavedArrow, color = MaterialTheme.colorScheme.onPrimary, size = 22.dp)
            }
            state is DownloadState.Downloading -> {
                val fraction = state.fraction
                if (fraction != null) {
                    CircularProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.size(24.dp),
                    )
                } else {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
            state is DownloadState.Failed -> Glyph(Mark.Alert, color = MaterialTheme.colorScheme.error)
            state != null -> Glyph(Mark.Clock, color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> Glyph(Mark.Download)
        }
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
 * Lyrics panel (spec UI-02/9.9). Priority: server synced,
 * external synced, embedded (downloaded file tag), server
 * plain, external plain. Offline uses embedded lyrics only and
 * makes no network request (spec 4.3). External lyrics are
 * opt-in: the first visit asks, the choice is remembered, and
 * while off (or hidden for this track) no external request is
 * made and cached results are not shown. Synced lyrics
 * auto-scroll with the current line enlarged in the accent
 * color, line tap seeks, manual scrolling pauses auto-scroll
 * briefly, and font size / sync offset / full-screen are
 * adjustable (persisted by the caller).
 */
@Composable
private fun LyricsPanel(
    session: Session,
    track: Track,
    playback: PlaybackController,
    offlineMode: Boolean,
    externalLyricsChoice: Boolean?,
    onExternalLyricsChoiceChange: (Boolean) -> Unit,
    fontScale: Float = 1f,
    onFontScaleChange: (Float) -> Unit = {},
    syncOffsetMs: Long = 0L,
    onSyncOffsetChange: (Long) -> Unit = {},
    localUri: String? = null,
    fullscreen: Boolean = false,
    onToggleFullscreen: () -> Unit = {},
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
    val embeddedSourceLabel =
        stringResource(R.string.lyrics_source_embedded)
    var loaded by remember(track.id) { mutableStateOf(false) }
    var failed by remember(track.id) { mutableStateOf(false) }
    var reloadKey by remember(track.id) { mutableStateOf(0) }
    var forceRefresh by remember(track.id) { mutableStateOf(false) }

    LaunchedEffect(track.id, offlineMode, externalLyricsChoice, reloadKey) {
        loaded = false
        failed = false
        lyrics = null
        sourceLabel = null
        isExternalSource = false
        // Embedded lyrics from the downloaded file (spec 4.3).
        val embedded = if (localUri != null) {
            kotlinx.coroutines.withContext(
                kotlinx.coroutines.Dispatchers.IO,
            ) {
                EmbeddedLyrics.read(context, localUri)
            }
        } else {
            null
        }
        if (offlineMode) {
            if (embedded != null) {
                lyrics = embedded
                sourceLabel = embeddedSourceLabel
            }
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
            embedded != null -> {
                lyrics = embedded
                sourceLabel = embeddedSourceLabel
            }
            serverLyrics != null -> {
                lyrics = serverLyrics
                sourceLabel = serverSourceLabel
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
        // Font size / sync offset / full-screen (spec UI-02).
        Row(
            modifier = Modifier.align(Alignment.CenterHorizontally).padding(horizontal = if (offlineMode) 0.dp else 24.dp).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeckButton(Mark.FontLess, stringResource(R.string.lyrics_font_smaller)) {
                onFontScaleChange((fontScale - 0.1f).coerceIn(0.8f, 1.6f))
            }
            DeckButton(Mark.FontMore, stringResource(R.string.lyrics_font_bigger)) {
                onFontScaleChange((fontScale + 0.1f).coerceIn(0.8f, 1.6f))
            }
            DeckButton(Mark.Earlier, stringResource(R.string.lyrics_sync_earlier)) {
                onSyncOffsetChange((syncOffsetMs - 250L).coerceIn(-5_000L, 5_000L))
            }
            DeckButton(Mark.Later, stringResource(R.string.lyrics_sync_later)) {
                onSyncOffsetChange((syncOffsetMs + 250L).coerceIn(-5_000L, 5_000L))
            }
            DeckButton(if (fullscreen) Mark.Collapse else Mark.Expand,
                stringResource(if (fullscreen) R.string.lyrics_exit_fullscreen else R.string.lyrics_fullscreen),
                active = fullscreen, click = onToggleFullscreen)
        }
        if (syncOffsetMs != 0L) {
            Text(
                text = stringResource(
                    R.string.settings_lyrics_sync_offset_value,
                    syncOffsetMs.toInt(),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        val current = lyrics
        when {
            !loaded -> Box(modifier = Modifier.weight(1f)) {
                MessageBox(stringResource(R.string.lyrics_loading))
            }
            offlineMode && current == null ->
                Box(modifier = Modifier.weight(1f)) {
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
                // Sync offset: positive delays the highlight.
                val effectivePosition =
                    playback.positionMs - syncOffsetMs
                val currentIndex = if (current.synced) {
                    current.lines.indexOfLast { line ->
                        (line.startMs ?: Long.MAX_VALUE) <=
                            effectivePosition
                    }
                } else {
                    -1
                }
                // A programmatic scroll is not a drag. Only suspend following for a user gesture.
                val dragging by listState.interactionSource.collectIsDraggedAsState()
                var following by remember(track.id) { mutableStateOf(true) }
                var viewport by remember { mutableIntStateOf(0) }
                LaunchedEffect(dragging, track.id) {
                    if (dragging) {
                        following = false
                    } else if (!following) {
                        snapshotFlow { listState.isScrollInProgress }.first { !it }
                        delay(5_000L)
                        following = true
                    }
                }
                val padding = with(LocalDensity.current) { (viewport / 2).toDp() }
                LaunchedEffect(currentIndex, following, dragging, viewport, fontScale, current) {
                    if (!following || dragging || currentIndex < 0 || viewport == 0) return@LaunchedEffect
                    // Wait for the highlighted font and any line wrapping to be measured.
                    withFrameNanos { }
                    if (listState.layoutInfo.visibleItemsInfo.none { it.index == currentIndex }) {
                        listState.animateScrollToItem(currentIndex)
                    }
                    val layout = listState.layoutInfo
                    val row = layout.visibleItemsInfo.firstOrNull { it.index == currentIndex }
                        ?: return@LaunchedEffect
                    val target = layout.viewportStartOffset +
                        ((layout.viewportEndOffset - layout.viewportStartOffset - row.size) / 2).coerceAtLeast(0)
                    val distance = row.offset - target
                    if (distance != 0) listState.animateScrollBy(distance.toFloat())
                }
                LazyColumn(
                    state = listState,
                    contentPadding = PaddingValues(vertical = if (current.synced) padding else 0.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .onSizeChanged { viewport = it.height },
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    itemsIndexed(current.lines) { index, line ->
                        val isCurrent = index == currentIndex
                        Text(
                            text = line.text.ifEmpty { " " },
                            fontSize = (
                                if (isCurrent) 20f else 16f
                                ).times(fontScale).sp,
                            fontWeight = if (isCurrent) {
                                FontWeight.Bold
                            } else {
                                FontWeight.Normal
                            },
                            color = when {
                                isCurrent ->
                                    MaterialTheme.colorScheme.primary
                                current.synced ->
                                    MaterialTheme.colorScheme
                                        .onSurfaceVariant
                                else ->
                                    MaterialTheme.colorScheme.onSurface
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = line.startMs != null) {
                                    line.startMs?.let { start ->
                                        playback.seekTo(
                                            (start + syncOffsetMs)
                                                .coerceAtLeast(0L),
                                        )
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                        )
                    }
                }
            }
        }

        if (!offlineMode && externalLyricsChoice == null) {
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
                    modifier = Modifier.weight(1f),
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isExternalSource) {
                    DeckButton(Mark.Refresh, stringResource(R.string.lyrics_search_again)) {
                        forceRefresh = true
                        reloadKey++
                    }
                    DeckButton(Mark.Hide, stringResource(R.string.lyrics_hide_wrong)) {
                        externalStore.block(track)
                        reloadKey++
                    }
                }
            }
        }
    }
}


/**
 * Queue screen (spec 3.2 / UI-07): current queue in order,
 * already-played tracks dimmed, current track highlighted,
 * auto-selected tracks marked, auto-selection switch, drag
 * reorder (≡ handle), swipe-left removal, multi-remove,
 * clear-all and jump-to-current.
 */
@Composable
fun QueueScreen(
    session: Session,
    onNotice: (String) -> Unit,
    playback: PlaybackController,
    offlineMode: Boolean = false,
    autoSelectEnabled: Boolean = true,
    onAutoSelectChange: (Boolean) -> Unit = {},
    isDownloaded: (Track) -> Boolean = { false },
    onBack: () -> Unit,
    onTrackMenu: (kr.ai.cw.music.shared.model.Track) -> TrackMenuActions,
) {
    val context = LocalContext.current
    var undo by remember(session, playback, offlineMode) { mutableStateOf<(() -> Unit)?>(null) }
    var dragUndo by remember(session, playback, offlineMode) { mutableStateOf<(() -> Unit)?>(null) }
    fun offerUndo(action: (() -> Unit)?) {
        val expected = playback.queue.map { it.id }
        undo = action?.let { restore ->
            {
                if (playback.queue.map { it.id } == expected) restore()
                Unit
            }
        }
    }
    LaunchedEffect(undo) {
        if (undo != null) {
            delay(8000L)
            undo = null
        }
    }
    fun removeEntry(index: Int) {
        if (index !in playback.queue.indices) return
        val before = playback.captureQueue()
        playback.removeFromQueue(index)
        offerUndo(before)
        onNotice(context.getString(R.string.notice_queue_removed, 1))
    }
    var showClearConfirm by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIndexes by remember {
        mutableStateOf<Set<Int>>(emptySet())
    }
    // Shared drag-reorder state (see ReorderDragState).
    var dragOrigin by remember { mutableStateOf(-1) }
    val dragState = remember { ReorderDragState() }

    var listRootY by remember { mutableFloatStateOf(0f) }
    var listHeightPx by remember { mutableFloatStateOf(0f) }
    val queueListState = rememberLazyListState()
    val queueScope = rememberCoroutineScope()
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton(onBack)
            Text(
                text = stringResource(R.string.queue_title),
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.weight(1f),
            )
            if (playback.queue.isNotEmpty()) {
                TextButton(
                    contentPadding = PaddingValues(
                        horizontal = 6.dp, vertical = 8.dp,
                    ),
                    onClick = {
                        val target = playback.currentIndex
                        if (target >= 0) {
                            queueScope.launch {
                                queueListState.animateScrollToItem(target)
                            }
                        }
                    },
                ) {
                    Text(stringResource(R.string.queue_jump_current))
                }
                TextButton(
                    contentPadding = PaddingValues(
                        horizontal = 6.dp, vertical = 8.dp,
                    ),
                    onClick = {
                        selectionMode = !selectionMode
                        if (!selectionMode) {
                            selectedIndexes = emptySet()
                        }
                    },
                ) { Text(stringResource(R.string.common_select)) }
                TextButton(
                    contentPadding = PaddingValues(
                        horizontal = 6.dp, vertical = 8.dp,
                    ),
                    onClick = { showClearConfirm = true },
                ) {
                    Text(stringResource(R.string.queue_clear))
                }
            }
        }
        undo?.let { restore ->
            TextButton(onClick = {
                undo = null
                selectedIndexes = emptySet()
                selectionMode = false
                restore()
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.queue_undo_edit))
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
        if (selectionMode && playback.queue.isNotEmpty()) {
            MultiSelectBar(
                selectedCount = selectedIndexes.size,
                allSelected = selectedIndexes.containsAll(
                    playback.queue.indices.toSet(),
                ),
                onToggleAll = {
                    selectedIndexes = if (
                        selectedIndexes.containsAll(
                            playback.queue.indices.toSet(),
                        )
                    ) {
                        emptySet()
                    } else {
                        playback.queue.indices.toSet()
                    }
                },
                onRemove = {
                    val valid = selectedIndexes.filterTo(mutableSetOf()) { it in playback.queue.indices }
                    if (valid.isNotEmpty()) {
                        val before = playback.captureQueue()
                        playback.removeFromQueue(valid)
                        offerUndo(before)
                        onNotice(context.getString(R.string.notice_queue_removed, valid.size))
                    }
                    selectedIndexes = emptySet()
                    selectionMode = false
                },
                onDone = {
                    selectionMode = false
                    selectedIndexes = emptySet()
                },
            )
        }
        if (playback.queue.isEmpty()) {
            MessageBox(stringResource(R.string.queue_empty))
        } else {
            val recommendedLabel = stringResource(R.string.queue_recommended)
            val removeLabel = stringResource(R.string.a11y_queue_remove)
            // (key, track) pairs in one snapshot: looking the
            // key up in a separate list by index crashed when
            // auto-select appended tracks and the item provider
            // queried a new index against the previous list.
            val keyedQueue = remember(playback.queue) {
                val seen = mutableMapOf<String, Int>()
                playback.queue.map { track ->
                    val occurrence = seen[track.id] ?: 0
                    seen[track.id] = occurrence + 1
                    "${track.id}#$occurrence" to track
                }
            }
            val moveDragged: (Int, Int) -> Unit = { from, to ->
                playback.moveInQueueTo(from, to)
            }
            val currentMove by rememberUpdatedState(moveDragged)
            val currentCount by rememberUpdatedState(
                playback.queue.size,
            )
            LaunchedEffect(dragState.autoScrollDir, dragState.isDragging) {
                dragState.scrollAtEdge(queueListState, { currentCount }) { from, to -> currentMove(from, to) }
            }
            LazyColumn(
                state = queueListState,
                // While a row is held by its handle, the list
                // itself must not scroll under the finger;
                // edge auto-scroll is programmatic (scrollBy).
                userScrollEnabled = !dragState.isDragging,
                modifier = Modifier
                    .fillMaxSize()
                    .onGloballyPositioned { coordinates ->
                        listRootY = coordinates.positionInRoot().y
                        listHeightPx =
                            coordinates.size.height.toFloat()
                    },
            ) {
                // Hint inside the list: a row dragged to the
                // top renders over it instead of under a
                // fixed layer above the clipped list.
                item(key = "__reorder_hint") {
                    Text(
                        text = stringResource(
                            R.string.queue_swipe_hint,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant,
                        modifier = Modifier.padding(
                            horizontal = 16.dp,
                            vertical = 4.dp,
                        ),
                    )
                }
                itemsIndexed(
                    keyedQueue,
                    key = { _, keyed -> keyed.first },
                ) { index, keyed ->
                    val itemKey = keyed.first
                    val track = keyed.second
                    val currentIndex by rememberUpdatedState(index)
                    var swipeOffset by remember(itemKey) {
                        mutableFloatStateOf(0f)
                    }
                    val isDraggedRow =
                        dragState.draggingIndex == index
                    Row(
                        modifier = Modifier
                            // Neighbours glide aside; the
                            // dragged row must not animateItem
                            // (placement animation fights its
                            // residual translation).
                            .then(
                                if (isDraggedRow) {
                                    Modifier
                                } else {
                                    Modifier.animateItem()
                                },
                            )
                            .fillMaxWidth()
                            .graphicsLayer {
                                translationX = swipeOffset
                                translationY = if (isDraggedRow) dragState.residualPx else 0f
                            }
                            .dragLifted(isDraggedRow)
                            .then(
                                if (selectionMode) {
                                    Modifier
                                } else {
                                    Modifier.pointerInput(itemKey) {
                                        detectHorizontalDragGestures(
                                            onDragEnd = {
                                                if (swipeOffset < -220f) {
                                                    removeEntry(currentIndex)
                                                }
                                                swipeOffset = 0f
                                            },
                                            onDragCancel = {
                                                swipeOffset = 0f
                                            },
                                        ) { change, dragAmount ->
                                            // Left swipe removes
                                            // (spec UI-07).
                                            if (dragAmount < 0f ||
                                                swipeOffset < 0f
                                            ) {
                                                change.consume()
                                                swipeOffset =
                                                    (swipeOffset +
                                                        dragAmount)
                                                        .coerceIn(
                                                            -320f, 0f,
                                                        )
                                            }
                                        }
                                    }
                                },
                            ),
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
                                coverUrl = session.coverUrl(track.coverArtId),
                                onClick = { playback.jumpTo(index) },
                                menuActions = onTrackMenu(track).copy(
                                    onSelect = {
                                        selectionMode = true
                                        selectedIndexes =
                                            selectedIndexes + index
                                    },
                                ),
                                isDownloaded = isDownloaded(track),
                                selectionMode = selectionMode,
                                selected = index in selectedIndexes,
                                onToggleSelect = {
                                    selectedIndexes =
                                        if (index in selectedIndexes) {
                                            selectedIndexes - index
                                        } else {
                                            selectedIndexes + index
                                        }
                                },
                                smallTitle = true,
                            )
                            if (track.id in playback.autoSelectedIds) {
                                Text(
                                    text = recommendedLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(
                                        start = TrackTextStart,
                                        bottom = 4.dp,
                                    ),
                                )
                            }
                        }
                        DragHandle(
                            lifted = isDraggedRow,
                            onPressedChange = { pressed ->
                                if (pressed) {
                                    dragUndo = playback.captureQueue()
                                    dragOrigin = index
                                    dragState.start(index, queueListState)
                                } else if (!dragState.hasMoved) {
                                    dragState.end()
                                }
                            },
                            onDrag = { totalDrag, pointerRootY ->
                                dragState.onDrag(
                                    fingerTotal = totalDrag,
                                    pointerRelativeY =
                                        pointerRootY - listRootY,
                                    listHeightPx = listHeightPx,
                                    itemCount = playback.queue.size,
                                    list = queueListState,
                                    move = moveDragged,
                                )
                            },
                            onDragEnd = {
                                val destination = dragState.draggingIndex
                                if (dragState.hasMoved && destination != null && destination != dragOrigin) {
                                    offerUndo(dragUndo)
                                    onNotice(context.getString(R.string.notice_queue_order))
                                }
                                dragUndo = null
                                dragState.end()
                            },
                        )
                        QueueEditButton(
                            text = "✕",
                            label = removeLabel,
                            enabled = true,
                        ) { removeEntry(index) }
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
                    val before = playback.captureQueue()
                    playback.clearQueue()
                    offerUndo(before)
                        onNotice(context.getString(R.string.notice_queue_cleared))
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
    Box(
        modifier = Modifier
            .trackActionSlot()
            .clickable(enabled = enabled, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (enabled) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}


