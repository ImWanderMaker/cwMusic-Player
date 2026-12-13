package kr.ai.cw.music.ui

import kr.ai.cw.music.R
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Track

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
            .size(size)
            .background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label.trim().take(1).ifEmpty { "♪" },
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.primary,
        )
        if (coverUrl != null) {
            AsyncImage(
                model = coverUrl,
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
            .padding(horizontal = 16.dp, vertical = 8.dp),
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
 * Track overflow menu actions (spec 3.2 / UI-11 subset).
 * [onAddToPlaylist] / [onToggleDownload] null hides the item
 * (e.g. offline mode blocks playlist edits, spec 4.3).
 */
class TrackMenuActions(
    val onPlayNow: () -> Unit,
    val onPlayNext: () -> Unit,
    val onPlayLast: () -> Unit,
    val onAddToPlaylist: (() -> Unit)? = null,
    val isDownloaded: Boolean = false,
    val onToggleDownload: (() -> Unit)? = null,
    val onRemoveFromPlaylist: (() -> Unit)? = null,
)

/**
 * Track row (spec UI-05 shape: title + duration, artist · album).
 * [onToggleStar] null hides the heart; [menuActions] null hides ⋮.
 * Downloaded tracks show a ⬇ marker (spec 4.1).
 * TODO(phase 5): full UI-11 bottom panel (rating, artist/album
 * jump, share, details).
 */
@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    coverUrl: String? = null,
    onClick: () -> Unit,
    onToggleStar: (() -> Unit)? = null,
    menuActions: TrackMenuActions? = null,
    isDownloaded: Boolean = false,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(coverUrl = coverUrl, label = track.album ?: track.title)
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall,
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
            val subtitle = listOfNotNull(track.artist, track.album).joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (isDownloaded) {
            val downloadedLabel = stringResource(R.string.a11y_downloaded)
            Text(
                text = "⬇",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .padding(horizontal = 4.dp)
                    .semantics { contentDescription = downloadedLabel },
            )
        }
        if (onToggleStar != null) {
            val favoriteLabel = stringResource(
                if (track.starred) {
                    R.string.a11y_favorite_remove
                } else {
                    R.string.a11y_favorite_add
                },
            )
            Text(
                text = if (track.starred) "♥" else "♡",
                style = MaterialTheme.typography.titleMedium,
                color = if (track.starred) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClick = onToggleStar)
                    .semantics {
                        contentDescription = favoriteLabel
                    }
                    .padding(8.dp),
            )
        }
        if (menuActions != null) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                val menuLabel = stringResource(R.string.a11y_track_menu)
                Text(
                    text = "⋮",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                        .clickable { expanded = true }
                        .semantics { contentDescription = menuLabel }
                        .padding(8.dp),
                )
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_play_now)) },
                        onClick = {
                            expanded = false
                            menuActions.onPlayNow()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_play_next)) },
                        onClick = {
                            expanded = false
                            menuActions.onPlayNext()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.menu_play_last)) },
                        onClick = {
                            expanded = false
                            menuActions.onPlayLast()
                        },
                    )
                    menuActions.onAddToPlaylist?.let { addToPlaylist ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_add_to_playlist)) },
                            onClick = {
                                expanded = false
                                addToPlaylist()
                            },
                        )
                    }
                    menuActions.onToggleDownload?.let { toggleDownload ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    if (menuActions.isDownloaded) {
                                        stringResource(R.string.menu_delete_download)
                                    } else {
                                        stringResource(R.string.menu_download)
                                    },
                                )
                            },
                            onClick = {
                                expanded = false
                                toggleDownload()
                            },
                        )
                    }
                    menuActions.onRemoveFromPlaylist?.let { remove ->
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.menu_remove_from_playlist)) },
                            onClick = {
                                expanded = false
                                remove()
                            },
                        )
                    }
                }
            }
        }
    }
}
