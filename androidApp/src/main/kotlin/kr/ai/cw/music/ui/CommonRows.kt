package kr.ai.cw.music.ui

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
import kotlin.math.roundToInt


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


/**
 * Shared drag-reorder state for playlist and queue.
 *
 * Model: total offset = finger travel + auto-scroll
 * compensation, measured from the index where the drag
 * started. The dragged row is placed at the nearest whole
 * row (list order is swapped to match) and [residualPx]
 * carries the sub-row remainder as a translation, so the
 * row follows the finger continuously. Callers must apply
 * animateItem() only to non-dragged rows: animating the
 * dragged row's placement fights the residual translation
 * and makes its content swim.
 *
 * Anti-windup: the total is clamped to the reachable range
 * and any excess is folded back into the compensation, so
 * pushing past the first/last row (or auto-scrolling into
 * the boundary) never accumulates hidden offset that would
 * pin the row on the next drag. Auto-scroll only runs
 * while the finger is at an edge, moving toward that edge,
 * and the row can still move further that way; grabbing a
 * row near the top and dragging down therefore never
 * scrolls the list under a stationary row.
 */
class ReorderDragState {
    var draggingIndex by mutableStateOf<Int?>(null)
        private set
    var residualPx by mutableFloatStateOf(0f)
        private set
    var autoScrollDir by mutableIntStateOf(0)
        private set

    private var startIndex: Int? = null
    private var scrollCompensation = 0f
    private var lastFingerTotal = 0f
    private var lastDelta = 0f

    val isDragging: Boolean get() = draggingIndex != null
    val hasMoved: Boolean
        get() = lastFingerTotal != 0f || scrollCompensation != 0f

    /** Full reset, then begin dragging [index]. */
    fun start(index: Int) {
        end()
        draggingIndex = index
        startIndex = index
    }

    /** Clear every piece of drag state. */
    fun end() {
        draggingIndex = null
        startIndex = null
        residualPx = 0f
        autoScrollDir = 0
        scrollCompensation = 0f
        lastFingerTotal = 0f
        lastDelta = 0f
    }

    fun onDrag(
        fingerTotal: Float,
        pointerRelativeY: Float,
        listHeightPx: Float,
        itemCount: Int,
        rowHeightPx: Float,
        move: (from: Int, to: Int) -> Unit,
    ) {
        if (!isDragging) return
        lastDelta = fingerTotal - lastFingerTotal
        lastFingerTotal = fingerTotal
        apply(itemCount, rowHeightPx, move)
        updateAutoScroll(pointerRelativeY, listHeightPx, itemCount)
    }

    fun onAutoScrollConsumed(
        consumed: Float,
        itemCount: Int,
        rowHeightPx: Float,
        move: (from: Int, to: Int) -> Unit,
    ) {
        if (!isDragging || consumed == 0f) return
        scrollCompensation += consumed
        apply(itemCount, rowHeightPx, move)
        val current = draggingIndex ?: return
        if ((autoScrollDir < 0 && current <= 0) ||
            (autoScrollDir > 0 && current >= itemCount - 1)
        ) {
            autoScrollDir = 0
        }
    }

    private fun apply(
        itemCount: Int,
        rowHeightPx: Float,
        move: (from: Int, to: Int) -> Unit,
    ) {
        val start = startIndex ?: return
        val current = draggingIndex ?: return
        if (itemCount <= 0 || rowHeightPx <= 0f) return
        val minTotal = -start * rowHeightPx
        val maxTotal = (itemCount - 1 - start) * rowHeightPx
        val raw = lastFingerTotal + scrollCompensation
        val total = raw.coerceIn(
            minTotal - rowHeightPx * 0.45f,
            maxTotal + rowHeightPx * 0.45f,
        )
        if (total != raw) {
            // Fold the clamped excess back so reversing
            // direction responds immediately.
            scrollCompensation += total - raw
        }
        val target = (start + (total / rowHeightPx).roundToInt())
            .coerceIn(0, itemCount - 1)
        if (target != current) {
            move(current, target)
            draggingIndex = target
        }
        residualPx = total - (target - start) * rowHeightPx
    }

    private fun updateAutoScroll(
        pointerRelativeY: Float,
        listHeightPx: Float,
        itemCount: Int,
    ) {
        val current = draggingIndex ?: run {
            autoScrollDir = 0
            return
        }
        val edgePx = 96f
        autoScrollDir = when {
            pointerRelativeY < edgePx &&
                current > 0 && lastDelta <= 0f -> -1
            listHeightPx > 0f &&
                pointerRelativeY > listHeightPx - edgePx &&
                current < itemCount - 1 && lastDelta >= 0f -> 1
            else -> 0
        }
    }
}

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
            // Cover URLs carry a fresh auth salt/token on every
            // generation, so the raw URL changes on each recomposition
            // (e.g. the mini player refreshing position twice a
            // second) and Coil would reload + flicker. Key the
            // request by the URL with auth params stripped and keep
            // the first request instance for that key.
            val stableKey = remember(coverUrl) {
                coverUrl.substringBefore('?') + "?" +
                    coverUrl.substringAfter('?', "")
                        .split('&')
                        .filter {
                            val name = it.substringBefore('=')
                            name != "t" && name != "s"
                        }
                        .joinToString("&")
            }
            val context = LocalContext.current
            val request = remember(stableKey) {
                ImageRequest.Builder(context)
                    .data(coverUrl)
                    .memoryCacheKey(stableKey)
                    .diskCacheKey(stableKey)
                    .build()
            }
            AsyncImage(
                model = request,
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
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
        ) {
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
    // Compact rows (queue) shrink padding and icon targets so
    // the title column keeps real width next to extra row
    // buttons (drag handle / remove).
    compact: Boolean = false,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var showRating by remember { mutableStateOf(false) }
    // Local heart state so the row reacts immediately; the owning
    // screen still persists to the server and reports failures.
    var starred by remember(track.id, track.starred, menuActions?.isStarred) {
        mutableStateOf(menuActions?.isStarred ?: track.starred)
    }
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
            .padding(horizontal = 12.dp, vertical = 7.dp),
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
            size = if (compact) 44.dp else 48.dp,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = if (compact) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium,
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
            Glyph(
                mark = Mark.Heart, solid = starred,
                color = if (starred) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .clickable {
                        starred = !starred
                        val action = onToggleStar
                            ?: menuActions?.onToggleStar
                        action?.invoke()
                    }
                    .semantics { contentDescription = favoriteLabel }
                    .padding(if (compact) 9.dp else 13.dp),
            )
        }
        val saved = isDownloaded || menuActions?.isDownloaded == true
        val toggle = menuActions?.onToggleDownload
        if (saved || (!compact && !selectionMode && toggle != null)) {
            val action = if (!selectionMode && !compact) toggle else null
            val label = stringResource(when {
                saved && action != null -> R.string.player_download_delete
                saved -> R.string.a11y_downloaded
                else -> R.string.player_download_start
            })
            Box(Modifier.then(if (action != null) Modifier.clickable(onClick = action) else Modifier)
                .size(if (action != null) 48.dp else 26.dp), contentAlignment = Alignment.Center) {
                if (saved) {
                    Box(Modifier.size(24.dp).background(MaterialTheme.colorScheme.primary, CircleShape),
                        contentAlignment = Alignment.Center) {
                        Glyph(Mark.Download, label, MaterialTheme.colorScheme.onPrimary, 16.dp)
                    }
                } else Glyph(Mark.Download, label, size = 20.dp)
            }
        }
        if (!selectionMode && menuActions != null) {
            Box {
                val menuLabel = stringResource(R.string.a11y_track_menu)
                Glyph(
                    mark = Mark.More,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable { menuExpanded = true }
                        .semantics { contentDescription = menuLabel }
                        .padding(if (compact) 9.dp else 12.dp),
                )
                TrackMenu(
                    actions = menuActions,
                    starred = starred,
                    expanded = menuExpanded,
                    onDismiss = { menuExpanded = false },
                    onRatingRequest = { showRating = true },
                    onStarToggled = { starred = !starred },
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
private fun TrackMenu(
    actions: TrackMenuActions,
    starred: Boolean,
    expanded: Boolean,
    onDismiss: () -> Unit,
    onRatingRequest: () -> Unit,
    onStarToggled: () -> Unit,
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
                    onStarToggled()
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
