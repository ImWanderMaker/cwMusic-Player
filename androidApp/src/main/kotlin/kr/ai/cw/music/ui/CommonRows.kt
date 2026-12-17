package kr.ai.cw.music.ui

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.RowScope
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.draw.rotate
import kotlinx.coroutines.launch
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.runtime.withFrameNanos

import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape

import kr.ai.cw.music.R
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.zIndex
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Track


/**
 * Lifted look for the row being drag-reordered (playlist /
 * queue): the row rises above its neighbours with a shadow,
 * slight scale-up, highlighted background and accent border,
 * animated so pressing the ≡ handle gives immediate feedback.
 */
@Composable
fun Modifier.dragLifted(lifted: Boolean): Modifier {
    val scale by animateFloatAsState(
        targetValue = if (lifted) 1.02f else 1f,
        label = "dragLiftScale",
    )
    val elevation by animateDpAsState(
        targetValue = if (lifted) 16.dp else 0.dp,
        label = "dragLiftElevation",
    )
    val background by animateColorAsState(
        targetValue = if (lifted) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            Color.Transparent
        },
        label = "dragLiftBackground",
    )
    val shape = RoundedCornerShape(12.dp)
    return this
        .zIndex(if (lifted) 10f else 0f)
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .shadow(elevation, shape)
        .background(background, shape)
        .then(
            if (lifted) {
                Modifier.border(
                    1.dp,
                    MaterialTheme.colorScheme.primary,
                    shape,
                )
            } else {
                Modifier
            },
        )
}


/** Track pointer deltas in list pixels. Both lists have a single leading hint.
 * Use the crossed neighbour's measured height, not the last composed row.
 */
class ReorderDragState {
    var draggingIndex by mutableStateOf<Int?>(null)
        private set
    var residualPx by mutableFloatStateOf(0f)
        private set
    var autoScrollDir by mutableIntStateOf(0)
        private set
    private var speed = 0f
    private var lastFingerTotal = 0f
    private var heldSize = 0f
    private var moved = false
    val isDragging get() = draggingIndex != null
    val hasMoved get() = moved

    fun start(index: Int, list: LazyListState) {
        end()
        heldSize = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index + 1 }
            ?.size?.toFloat() ?: return
        draggingIndex = index
    }

    fun end() {
        draggingIndex = null
        residualPx = 0f
        lastFingerTotal = 0f
        moved = false
        speed = 0f
        autoScrollDir = 0
    }

    fun onDrag(
        fingerTotal: Float, pointerRelativeY: Float, listHeightPx: Float,
        itemCount: Int, list: LazyListState, move: (Int, Int) -> Unit,
    ) {
        if (!isDragging) return
        val dy = fingerTotal - lastFingerTotal
        lastFingerTotal = fingerTotal
        if (dy != 0f) moved = true
        applyDelta(dy, itemCount, list, move)
        val current = draggingIndex ?: return
        val edge = minOf(heldSize * .85f, listHeightPx * .24f)
        if (edge <= 0f) return
        val proximity = when {
            pointerRelativeY < edge && current > 0 && dy <= 0f ->
                (pointerRelativeY - edge) / edge
            pointerRelativeY > listHeightPx - edge && current < itemCount - 1 && dy >= 0f ->
                (pointerRelativeY - listHeightPx + edge) / edge
            else -> 0f
        }.coerceIn(-1f, 1f)
        speed = proximity * kotlin.math.abs(proximity) * heldSize * 8f
        autoScrollDir = if (speed == 0f) 0 else speed.compareTo(0f)
    }

    private fun applyDelta(
        dy: Float, count: Int, list: LazyListState, move: (Int, Int) -> Unit,
    ) {
        val from = draggingIndex ?: return
        if (from !in 0 until count || heldSize <= 0f) return
        var offset = residualPx + dy
        val dir = if (offset > 0f) 1 else -1
        var target = from
        val rows = list.layoutInfo.visibleItemsInfo
        while (target + dir in 0 until count) {
            val next = rows.firstOrNull { it.index == target + dir + 1 } ?: break
            if (!crossedRow(offset, next.size)) break
            offset -= dir * next.size
            target += dir
        }
        if (target != from) {
            move(from, target)
            draggingIndex = target
        }
        if (target == 0) offset = offset.coerceAtLeast(-heldSize * .25f)
        if (target == count - 1) offset = offset.coerceAtMost(heldSize * .25f)
        residualPx = offset
    }

    suspend fun scrollAtEdge(list: LazyListState, count: () -> Int, move: (Int, Int) -> Unit) {
        if (!isDragging || autoScrollDir == 0) return
        var last = withFrameNanos { it }
        while (isDragging && autoScrollDir != 0) {
            val now = withFrameNanos { it }
            val seconds = ((now - last) / 1_000_000_000f).coerceAtMost(.04f)
            last = now
            val index = draggingIndex ?: break
            if (index + autoScrollDir !in 0 until count()) break
            val distance = list.scrollBy(speed * seconds)
            if (distance == 0f) break
            applyDelta(distance, count(), list, move)
        }
    }
}

// A small dead band prevents the same two rows swapping repeatedly near the midpoint.
internal fun crossedRow(distance: Float, neighbourHeight: Int): Boolean =
    neighbourHeight > 0 && kotlin.math.abs(distance) >= neighbourHeight * .56f

/**
 * Reports handle press/release immediately (before the drag
 * touch slop), without consuming events, so the row can lift
 * as soon as the ≡ handle is touched. Runs alongside the
 * vertical-drag detector on the same handle.
 */
@Composable
fun Modifier.dragHandlePress(
    onPressedChange: (Boolean) -> Unit,
): Modifier {
    val current by rememberUpdatedState(onPressedChange)
    return this.pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val down = awaitPointerEvent().changes
                    .firstOrNull { it.changedToDown() }
                if (down == null) continue
                current(true)
                try {
                    var event = awaitPointerEvent()
                    while (event.changes.any { it.pressed }) {
                        event = awaitPointerEvent()
                    }
                } finally {
                    current(false)
                }
            }
        }
    }
}

fun formatDuration(durationSeconds: Long?): String {
    if (durationSeconds == null || durationSeconds < 0L) return ""
    val minutes = durationSeconds / 60
    val seconds = durationSeconds % 60
    return "%d:%02d".format(minutes, seconds)
}

fun formatPosition(positionMs: Long): String =
    formatDuration((positionMs.coerceAtLeast(0L)) / 1000L).ifEmpty { "0:00" }

@Composable
fun LoadingBox() {
    val loadingLabel = stringResource(R.string.common_loading)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .semantics { contentDescription = loadingLabel },
        contentAlignment = Alignment.Center,
    ) {
        CircularProgressIndicator()
    }
}

@Composable
fun MessageBox(message: String) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = message, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun SectionTitle(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

/**
 * Cover art (Coil 3). [coverUrl] carries token-auth parameters and is
 * only handed to the image loader. Null or load failure keeps the
 * placeholder box so layout stays stable.
 */
@Composable
fun CoverImage(
    coverUrl: String?,
    label: String,
    size: Dp = 48.dp,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .then(
                if (size > 0.dp) Modifier.size(size) else Modifier,
            )
            .clip(RoundedCornerShape(5.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.trim().take(1).ifEmpty { "♪" },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (coverUrl != null) {
            val offline = LocalCoverOffline.current
            val context = LocalContext.current.applicationContext
            // Salt and token change at every composition. Never use them as effect or disk keys.
            val identity = remember(coverUrl) {
                coverUrl.substringBefore('?') + "?" + coverUrl.substringAfter('?', "")
                    .split('&').filterNot { it.startsWith("s=") || it.startsWith("t=") }.joinToString("&")
            }
            var file by remember(identity) {
                mutableStateOf(kr.ai.cw.music.data.CoverCache.recentFile(coverUrl))
            }
            var broken by remember(identity) { mutableStateOf<java.io.File?>(null) }
            androidx.compose.runtime.LaunchedEffect(identity, offline, broken) {
                broken?.let { kr.ai.cw.music.data.CoverCache.discardBroken(coverUrl, it) }
                kr.ai.cw.music.data.CoverCache.load(context, coverUrl, offline) { file = it }
            }
            val local = file ?: return@Box
            val request = remember(local) {
                ImageRequest.Builder(context).data(local).build()
            }
            AsyncImage(
                model = request,
                onError = {
                    if (file == local && broken == null) {
                        file = null
                        broken = local
                    }
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

/**
 * Playlist cover (spec UI-09, phase 10): the server cover wins;
 * when the server has none, a 2x2 collage of up to four distinct
 * album covers is composed. Fewer than four distinct covers keep
 * placeholder cells so the layout stays stable.
 */
@Composable
fun PlaylistCoverImage(
    serverCoverUrl: String?,
    collageCoverUrls: List<String?>,
    label: String,
    size: Dp = 48.dp,
) {
    if (serverCoverUrl != null || collageCoverUrls.isEmpty()) {
        CoverImage(coverUrl = serverCoverUrl, label = label, size = size)
        return
    }
    val cells = (collageCoverUrls.take(4) + List(4) { null }).take(4)
    Column(modifier = Modifier.size(size)) {
        Row(modifier = Modifier.weight(1f)) {
            CoverImage(
                coverUrl = cells[0], label = label,
                size = size / 2, modifier = Modifier.weight(1f),
            )
            CoverImage(
                coverUrl = cells[1], label = label,
                size = size / 2, modifier = Modifier.weight(1f),
            )
        }
        Row(modifier = Modifier.weight(1f)) {
            CoverImage(
                coverUrl = cells[2], label = label,
                size = size / 2, modifier = Modifier.weight(1f),
            )
            CoverImage(
                coverUrl = cells[3], label = label,
                size = size / 2, modifier = Modifier.weight(1f),
            )
        }
    }
}

/** Distinct album cover ids from playlist tracks, first four. */
fun collageCoverArtIds(tracks: List<Track>): List<String?> =
    tracks
        .filter { it.coverArtId != null }
        .distinctBy { it.albumId ?: it.coverArtId }
        .take(4)
        .map { it.coverArtId }

@Composable
fun AlbumRow(album: Album, coverUrl: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(
                horizontal = 16.dp,
                vertical = 8.dp,
            ),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(coverUrl = coverUrl, label = album.name)
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                text = album.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(
                album.artist,
                album.year?.toString(),
                album.songCount?.let { stringResource(R.string.common_song_count, it) },
            ).joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
fun ArtistRow(artist: Artist, coverUrl: String?, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(coverUrl = coverUrl, label = artist.name)
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                text = artist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            artist.albumCount?.let { count ->
                Text(
                    text = stringResource(R.string.common_album_count, count),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

/**
 * Track overflow menu actions (spec UI-11). A null callback hides
 * its item (e.g. offline mode blocks playlist edits, rating and
 * sharing, spec 4.3/UI-11). [rating] is the effective user rating
 * shown in the rating dialog; [onRate] receives 0..5 (0 clears).
 */
data class TrackMenuActions(
    val onPlayNow: () -> Unit,
    val onPlayNext: () -> Unit,
    val onPlayLast: () -> Unit,
    val onAddToPlaylist: (() -> Unit)? = null,
    val isDownloaded: Boolean = false,
    val onToggleDownload: (() -> Unit)? = null,
    val onRemoveFromPlaylist: (() -> Unit)? = null,
    val isStarred: Boolean = false,
    val onToggleStar: (() -> Unit)? = null,
    val rating: Int? = null,
    val onRate: ((Int) -> Unit)? = null,
    val onShare: (() -> Unit)? = null,
    val onDetails: (() -> Unit)? = null,
    val onGoArtist: (() -> Unit)? = null,
    val onGoAlbum: (() -> Unit)? = null,
    val onRelated: (() -> Unit)? = null,
    val onSelect: (() -> Unit)? = null,
)

/** Five tappable stars (spec section 7); [rating] null/0 = none. */
@Composable
fun RatingStars(
    rating: Int?,
    enabled: Boolean = true,
    onRate: ((Int) -> Unit)? = null,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (star in 1..5) {
            val filled = (rating ?: 0) >= star
            val label = stringResource(R.string.a11y_rating, star)
            Text(
                text = if (filled) "★" else "☆",
                style = MaterialTheme.typography.titleLarge,
                color = if (filled) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .sizeIn(minWidth = 40.dp, minHeight = 48.dp)
                    .then(
                        if (enabled && onRate != null) {
                            Modifier.clickable { onRate(star) }
                        } else {
                            Modifier
                        },
                    )
                    .semantics { contentDescription = label }
                    .padding(horizontal = 2.dp, vertical = 8.dp),
            )
        }
    }
}

/** Rating picker dialog with a clear action (spec section 7). */
@Composable
fun RatingDialog(
    title: String,
    rating: Int?,
    onDismiss: () -> Unit,
    onRate: (Int) -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rating_title)) },
        text = {
            Column {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                RatingStars(rating = rating, onRate = { star ->
                    onRate(star)
                    onDismiss()
                })
                if ((rating ?: 0) > 0) {
                    TextButton(onClick = {
                        onRate(0)
                        onDismiss()
                    }) { Text(stringResource(R.string.rating_clear)) }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/**
 * Multi-select action bar (spec section 7): shown above a list
 * while selecting. Null callbacks hide their action.
 */
@Composable
fun MultiSelectBar(
    selectedCount: Int,
    allSelected: Boolean,
    onToggleAll: () -> Unit,
    onDownload: (() -> Unit)? = null,
    onAddToPlaylist: (() -> Unit)? = null,
    onFavorite: (() -> Unit)? = null,
    onPlayNext: (() -> Unit)? = null,
    onPlayLast: (() -> Unit)? = null,
    onRemove: (() -> Unit)? = null,
    onDone: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(
                    R.string.common_selected_count, selectedCount,
                ),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onToggleAll) {
                Text(
                    stringResource(
                        if (allSelected) {
                            R.string.common_deselect_all
                        } else {
                            R.string.common_select_all
                        },
                    ),
                )
            }
            TextButton(onClick = onDone) {
                Text(stringResource(R.string.multi_done))
            }
        }
        ScrollableActions() {
            val enabled = selectedCount > 0
            onDownload?.let { action ->
                TextButton(onClick = action, enabled = enabled) {
                    Text(stringResource(R.string.multi_download))
                }
            }
            onAddToPlaylist?.let { action ->
                TextButton(onClick = action, enabled = enabled) {
                    Text(stringResource(R.string.multi_add_playlist))
                }
            }
            onFavorite?.let { action ->
                TextButton(onClick = action, enabled = enabled) {
                    Text(stringResource(R.string.multi_favorite))
                }
            }
            onPlayNext?.let { action ->
                TextButton(onClick = action, enabled = enabled) {
                    Text(stringResource(R.string.multi_play_next))
                }
            }
            onPlayLast?.let { action ->
                TextButton(onClick = action, enabled = enabled) {
                    Text(stringResource(R.string.multi_play_last))
                }
            }
            onRemove?.let { action ->
                TextButton(onClick = action, enabled = enabled) {
                    Text(stringResource(R.string.playlists_remove_selected))
                }
            }
        }
    }
}

/** Grid cell for albums (spec section 7 list/grid toggle). */
@Composable
fun AlbumGridCell(album: Album, coverUrl: String?, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        CoverImage(
            coverUrl = coverUrl,
            label = album.name,
            size = 140.dp,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            text = album.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        val subtitle = listOfNotNull(
            album.artist,
            album.year?.toString(),
        ).joinToString(" · ")
        if (subtitle.isNotEmpty()) {
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** Grid cell for artists (spec section 7 list/grid toggle). */
@Composable
fun ArtistGridCell(artist: Artist, coverUrl: String?, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        CoverImage(
            coverUrl = coverUrl,
            label = artist.name,
            size = 120.dp,
        )
        Text(
            text = artist.name,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp),
        )
        artist.albumCount?.let { count ->
            Text(
                text = stringResource(R.string.common_album_count, count),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

// Shared by track lists and their trailing reorder/remove controls.
internal fun Modifier.trackActionSlot() = size(width = 32.dp, height = 48.dp)
internal val TrackTextStart = 60.dp // leading inset + cover + gap

/**
 * Track row (spec UI-05 shape: title + duration, artist · album).
 * Long-press opens the same UI-11 menu as ⋮. In selection mode a
 * checkbox replaces the heart/menu and tapping toggles selection.
 * Downloaded tracks show a ⬇ marker (spec 4.1).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    coverUrl: String? = null,
    onClick: () -> Unit,
    onToggleStar: (() -> Unit)? = null,
    menuActions: TrackMenuActions? = null,
    isDownloaded: Boolean = false,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    smallTitle: Boolean = false,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showRating by remember { mutableStateOf(false) }
    val starred = menuActions?.isStarred ?: track.starred
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(
                onClick = {
                    if (selectionMode) {
                        onToggleSelect?.invoke()
                    } else {
                        onClick()
                    }
                },
                onLongClick = {
                    if (!selectionMode && menuActions != null) {
                        menuExpanded = true
                    }
                },
            )
            .padding(start = 8.dp, top = 7.dp, bottom = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (selectionMode) {
            val selectLabel = stringResource(
                if (selected) R.string.a11y_selected else R.string.a11y_select,
            )
            Text(
                text = if (selected) "☑" else "☐",
                style = MaterialTheme.typography.titleLarge,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .padding(end = 12.dp)
                    .semantics { contentDescription = selectLabel },
            )
        }
        CoverImage(
            coverUrl = coverUrl,
            label = track.album ?: track.title,
            size = 44.dp,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 8.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = if (smallTitle) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
                    color = if (isCurrent) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                val duration = formatDuration(track.durationSeconds)
                if (duration.isNotEmpty()) {
                    Text(
                        text = "  $duration",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            val subtitle = listOfNotNull(track.artist, track.album)
                .joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val rating = menuActions?.rating ?: track.rating
            if ((rating ?: 0) > 0) {
                Text(
                    text = "★".repeat(rating ?: 0),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }

        if (!selectionMode && (onToggleStar != null ||
                menuActions?.onToggleStar != null)
        ) {
            val favoriteLabel = stringResource(
                if (starred) {
                    R.string.a11y_favorite_remove
                } else {
                    R.string.a11y_favorite_add
                },
            )
            Box(
                modifier = Modifier.trackActionSlot().clickable {
                    val action = onToggleStar ?: menuActions?.onToggleStar
                    action?.invoke()
                },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    mark = Mark.Heart, label = favoriteLabel, solid = starred,
                    color = if (starred) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val saved = isDownloaded || menuActions?.isDownloaded == true
        val toggle = menuActions?.onToggleDownload
        if (saved || (!selectionMode && toggle != null)) {
            val action = if (!selectionMode) toggle else null
            val label = stringResource(when {
                saved && action != null -> R.string.player_download_delete
                saved -> R.string.a11y_downloaded
                else -> R.string.player_download_start
            })
            Box(Modifier.then(if (action != null) Modifier.clickable(onClick = action) else Modifier)
                .trackActionSlot(), contentAlignment = Alignment.Center) {
                if (saved) {
                    Box(Modifier.size(24.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(38)),
                        contentAlignment = Alignment.Center) {
                        Glyph(Mark.SavedArrow, label, MaterialTheme.colorScheme.onPrimary, 20.dp)
                    }
                } else Glyph(Mark.Download, label, size = 20.dp)
            }
        }
        if (!selectionMode && menuActions != null) {
            Box {
                Box(
                    Modifier.trackActionSlot().clickable { menuExpanded = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(Mark.More, stringResource(R.string.a11y_track_menu), MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TrackMenu(
                    actions = menuActions,
                    starred = starred,
                    expanded = menuExpanded,
                    onDismiss = { menuExpanded = false },
                    onRatingRequest = { showRating = true },
                )
            }
        }
    }
    if (showRating && menuActions?.onRate != null) {
        RatingDialog(
            title = track.title,
            rating = menuActions.rating ?: track.rating,
            onDismiss = { showRating = false },
            onRate = { rating -> menuActions.onRate.invoke(rating) },
        )
    }
}

@Composable
internal fun TrackMenu(
    actions: TrackMenuActions,
    starred: Boolean,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRatingRequest: () -> Unit,

) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_play_now)) },
            onClick = { onDismiss(); actions.onPlayNow() },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_play_next)) },
            onClick = { onDismiss(); actions.onPlayNext() },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.menu_play_last)) },
            onClick = { onDismiss(); actions.onPlayLast() },
        )
        actions.onAddToPlaylist?.let { action ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_add_to_playlist)) },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onToggleStar?.let { action ->
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (starred) {
                                R.string.menu_favorite_remove
                            } else {
                                R.string.menu_favorite_add
                            },
                        ),
                    )
                },
                onClick = {
                    onDismiss()

                    action()
                },
            )
        }
        if (actions.onRate != null) {
            DropdownMenuItem(
                text = {
                    val rating = actions.rating ?: 0
                    Text(
                        stringResource(R.string.menu_rating) +
                            if (rating > 0) {
                                "  " + "★".repeat(rating)
                            } else {
                                ""
                            },
                    )
                },
                onClick = { onDismiss(); onRatingRequest() },
            )
        }
        actions.onToggleDownload?.let { action ->
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (actions.isDownloaded) {
                                R.string.menu_delete_download
                            } else {
                                R.string.menu_download
                            },
                        ),
                    )
                },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onGoArtist?.let { action ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_go_artist)) },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onGoAlbum?.let { action ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_go_album)) },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onRelated?.let { action ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_related)) },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onShare?.let { action ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_share)) },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onDetails?.let { action ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_details)) },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onSelect?.let { action ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.menu_select)) },
                onClick = { onDismiss(); action() },
            )
        }
        actions.onRemoveFromPlaylist?.let { action ->
            DropdownMenuItem(
                text = {
                    Text(stringResource(R.string.menu_remove_from_playlist))
                },
                onClick = { onDismiss(); action() },
            )
        }
    }
}

/** Keep a visible, tappable cue at each edge with more actions. */
@Composable
internal fun ScrollableActions(
    horizontal: androidx.compose.ui.unit.Dp = 0.dp,
    vertical: androidx.compose.ui.unit.Dp = 0.dp,
    centered: Boolean = false,
    content: @Composable RowScope.() -> Unit,
) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(scroll)
                .padding(horizontal = horizontal, vertical = vertical),
            horizontalArrangement = if (centered) {
                androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)
            } else androidx.compose.foundation.layout.Arrangement.Start,
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
        val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current ==
            androidx.compose.ui.unit.LayoutDirection.Rtl
        for (forward in listOf(false, true)) {
            if (if (forward) !scroll.canScrollForward else !scroll.canScrollBackward) continue
            val label = stringResource(if (forward) R.string.actions_next else R.string.actions_previous)
            Box(
                Modifier.align(if (forward) Alignment.CenterEnd else Alignment.CenterStart)
                    .size(42.dp, 48.dp)
                    .background(MaterialTheme.colorScheme.surface,
                        androidx.compose.foundation.shape.CircleShape)
                    .clickable(onClickLabel = label) {
                        scope.launch {
                            val page = scroll.viewportSize * .65f
                            scroll.animateScrollBy(if (forward) page else -page)
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(Mark.Right, label, MaterialTheme.colorScheme.primary, 22.dp,
                    modifier = Modifier.rotate(if (forward == rtl) 180f else 0f))
            }
        }
    }
}
