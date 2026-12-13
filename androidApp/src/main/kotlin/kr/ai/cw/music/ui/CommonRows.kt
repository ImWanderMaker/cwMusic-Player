package kr.ai.cw.music.ui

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
    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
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
                album.songCount?.let { "${it}곡" },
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
                    text = "앨범 ${count}개",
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
            Text(
                text = "⬇",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        if (onToggleStar != null) {
            Text(
                text = if (track.starred) "♥" else "♡",
                style = MaterialTheme.typography.titleMedium,
                color = if (track.starred) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier
                    .clickable(onClick = onToggleStar)
                    .padding(8.dp),
            )
        }
        if (menuActions != null) {
            var expanded by remember { mutableStateOf(false) }
            Box {
                Text(
                    text = "⋮",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clickable { expanded = true }
                        .padding(8.dp),
                )
                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                ) {
                    DropdownMenuItem(
                        text = { Text("지금 재생") },
                        onClick = {
                            expanded = false
                            menuActions.onPlayNow()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("다음에 재생") },
                        onClick = {
                            expanded = false
                            menuActions.onPlayNext()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text("마지막에 재생") },
                        onClick = {
                            expanded = false
                            menuActions.onPlayLast()
                        },
                    )
                    menuActions.onAddToPlaylist?.let { addToPlaylist ->
                        DropdownMenuItem(
                            text = { Text("플레이리스트에 추가") },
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
                                        "다운로드 삭제"
                                    } else {
                                        "다운로드"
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
                            text = { Text("플레이리스트에서 제거") },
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
