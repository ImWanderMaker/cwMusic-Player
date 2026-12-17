package kr.ai.cw.music.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kr.ai.cw.music.R
import kr.ai.cw.music.data.LibraryPrefs
import kr.ai.cw.music.data.jumpLabelFor
import kr.ai.cw.music.data.titleSortKey
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.Track

/** Sort keys shared by library screens (spec section 7). */
object SortKeys {
    const val SERVER = "server"
    const val TITLE = "title"
    const val NAME = "name"
    const val ARTIST = "artist"
    const val RELEASE = "release"
    const val ADDED = "added"
    const val PLAY_COUNT = "playCount"
    const val RATING = "rating"
    const val CREATED = "created"
    const val CHANGED = "changed"
    const val SONG_COUNT = "songCount"
}

@Composable
fun sortLabel(key: String): String = stringResource(
    when (key) {
        SortKeys.TITLE -> R.string.sort_title
        SortKeys.NAME -> R.string.sort_name
        SortKeys.ARTIST -> R.string.sort_artist
        SortKeys.RELEASE -> R.string.sort_release
        SortKeys.ADDED -> R.string.sort_added
        SortKeys.PLAY_COUNT -> R.string.sort_play_count
        SortKeys.RATING -> R.string.sort_rating
        SortKeys.CREATED -> R.string.sort_created
        SortKeys.CHANGED -> R.string.sort_changed
        SortKeys.SONG_COUNT -> R.string.sort_song_count
        else -> R.string.sort_server_order
    },
)

/**
 * Sort / direction / grid / downloaded-only controls (spec
 * section 7). The caller persists [pref] per screen.
 */
@Composable
fun SortControls(
    options: List<String>,
    pref: LibraryPrefs.ViewPref,
    onPrefChange: (LibraryPrefs.ViewPref) -> Unit,
    showGrid: Boolean = false,
    showDownloadedOnly: Boolean = false,
    extra: (@Composable () -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    ScrollableActions(8.dp, 2.dp) {
        Box {
            TextButton(onClick = { expanded = true }) {
                Text(
                    stringResource(R.string.common_sort) + ": " +
                        sortLabel(pref.sort),
                )
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
            ) {
                options.forEach { key ->
                    DropdownMenuItem(
                        text = { Text(sortLabel(key)) },
                        onClick = {
                            expanded = false
                            onPrefChange(pref.copy(sort = key))
                        },
                    )
                }
            }
        }
        TextButton(
            onClick = {
                onPrefChange(pref.copy(ascending = !pref.ascending))
            },
        ) {
            Text(
                stringResource(
                    if (pref.ascending) {
                        R.string.common_ascending
                    } else {
                        R.string.common_descending
                    },
                ) + if (pref.ascending) " ↑" else " ↓",
            )
        }
        if (showGrid) {
            TextButton(
                onClick = { onPrefChange(pref.copy(grid = !pref.grid)) },
            ) {
                Text(
                    stringResource(
                        if (pref.grid) {
                            R.string.common_list
                        } else {
                            R.string.common_grid
                        },
                    ),
                )
            }
        }
        if (showDownloadedOnly) {
            TextButton(
                onClick = {
                    onPrefChange(
                        pref.copy(
                            downloadedOnly = !pref.downloadedOnly,
                        ),
                    )
                },
            ) {
                Text(
                    (if (pref.downloadedOnly) "☑ " else "☐ ") +
                        stringResource(R.string.common_downloaded_only),
                )
            }
        }
        extra?.invoke()
    }
}

/** Initial/alphabet jump bar (spec section 7). */
@Composable
private fun JumpBar(
    labels: List<Pair<String, Int>>,
    onJump: (Int) -> Unit,
) {
    if (labels.size < 2) return
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 2.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        labels.forEach { (label, index) ->
            val jumpLabel = stringResource(R.string.a11y_jump, label)
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clickable { onJump(index) }
                    .semantics { contentDescription = jumpLabel }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

private fun jumpLabels(titles: List<String>): List<Pair<String, Int>> {
    val seen = mutableSetOf<String>()
    val result = mutableListOf<Pair<String, Int>>()
    titles.forEachIndexed { index, title ->
        val label = jumpLabelFor(title)
        if (seen.add(label)) result += label to index
    }
    return result
}

fun sortTracks(
    tracks: List<Track>,
    pref: LibraryPrefs.ViewPref,
): List<Track> = sortTrackEntries(tracks, pref) { it }

// Keep the original occurrence even when the same song appears more than once.
internal fun playlistEntries(
    tracks: List<Track>,
    pref: LibraryPrefs.ViewPref,
    isDownloaded: (Track) -> Boolean,
): List<IndexedValue<Track>> {
    val entries = tracks.withIndex().filter { !pref.downloadedOnly || isDownloaded(it.value) }
    return sortTrackEntries(entries, pref) { it.value }
}

private fun <T> sortTrackEntries(
    tracks: List<T>, pref: LibraryPrefs.ViewPref, track: (T) -> Track,
): List<T> {
    val sorted = when (pref.sort) {
        SortKeys.TITLE -> tracks.sortedBy { titleSortKey(track(it).title) }
        SortKeys.ARTIST -> tracks.sortedWith(
            compareBy<T> { titleSortKey(track(it).artist ?: "") }
                .thenBy { titleSortKey(track(it).title) },
        )
        SortKeys.RELEASE -> tracks.sortedWith(
            compareBy<T> { track(it).year ?: Int.MAX_VALUE }
                .thenBy { titleSortKey(track(it).title) },
        )
        SortKeys.ADDED -> tracks.sortedBy { track(it).created ?: "" }
        SortKeys.PLAY_COUNT -> tracks.sortedByDescending {
            track(it).playCount ?: -1
        }
        SortKeys.RATING -> tracks.sortedByDescending { track(it).rating ?: 0 }
        else -> tracks
    }
    return if (pref.ascending || pref.sort == SortKeys.SERVER) {
        sorted
    } else {
        sorted.reversed()
    }
}

fun sortAlbums(
    albums: List<Album>,
    pref: LibraryPrefs.ViewPref,
): List<Album> {
    val sorted = when (pref.sort) {
        SortKeys.NAME, SortKeys.TITLE ->
            albums.sortedBy { titleSortKey(it.name) }
        SortKeys.ARTIST -> albums.sortedWith(
            compareBy<Album> {
                titleSortKey(it.albumArtist ?: it.artist ?: "")
            }.thenBy { titleSortKey(it.name) },
        )
        SortKeys.RELEASE -> albums.sortedWith(
            compareBy<Album> { it.year ?: Int.MAX_VALUE }
                .thenBy { titleSortKey(it.name) },
        )
        SortKeys.ADDED -> albums.sortedBy { it.created ?: "" }
        SortKeys.PLAY_COUNT -> albums.sortedByDescending {
            it.playCount ?: -1
        }
        SortKeys.RATING -> albums.sortedByDescending { it.rating ?: 0 }
        else -> albums
    }
    return if (pref.ascending || pref.sort == SortKeys.SERVER) {
        sorted
    } else {
        sorted.reversed()
    }
}

fun sortArtists(
    artists: List<Artist>,
    pref: LibraryPrefs.ViewPref,
): List<Artist> {
    val sorted = when (pref.sort) {
        SortKeys.SONG_COUNT -> artists.sortedByDescending {
            it.albumCount ?: -1
        }
        else -> artists.sortedBy { titleSortKey(it.name) }
    }
    return if (pref.ascending) sorted else sorted.reversed()
}

/**
 * Track list with sorting, jump bar and multi-select (spec
 * section 7). Playback always uses the displayed (filtered and
 * sorted) order, per spec 3.2.
 */
@Composable
fun TrackListView(
    session: Session,
    tracks: List<Track>,
    pref: LibraryPrefs.ViewPref,
    onPrefChange: (LibraryPrefs.ViewPref) -> Unit,
    sortOptions: List<String> = listOf(
        SortKeys.TITLE, SortKeys.ARTIST, SortKeys.RELEASE,
        SortKeys.ADDED, SortKeys.PLAY_COUNT, SortKeys.RATING,
    ),
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean = { false },
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
    onDownloadTracks: ((List<Track>) -> Unit)? = null,
    onAddToPlaylistTracks: ((List<Track>) -> Unit)? = null,
    onFavoriteTracks: ((List<Track>) -> Unit)? = null,
    onPlayNextTracks: ((List<Track>) -> Unit)? = null,
    onPlayLastTracks: ((List<Track>) -> Unit)? = null,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val displayed = remember(tracks, pref, isDownloaded) {
        val filtered = if (pref.downloadedOnly) {
            tracks.filter { isDownloaded(it) }
        } else {
            tracks
        }
        sortTracks(filtered, pref)
    }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val selectedTracks = displayed.filter { it.id in selectedIds }

    Column(modifier = Modifier.fillMaxSize()) {
        header?.invoke()
        SortControls(
            options = sortOptions,
            pref = pref,
            onPrefChange = onPrefChange,
            showDownloadedOnly = true,
            extra = {
                TextButton(
                    onClick = {
                        selectionMode = !selectionMode
                        if (!selectionMode) selectedIds = emptySet()
                    },
                ) { Text(stringResource(R.string.common_select)) }
            },
        )
        if (selectionMode) {
            MultiSelectBar(
                selectedCount = selectedTracks.size,
                allSelected = displayed.isNotEmpty() &&
                    selectedIds.containsAll(displayed.map { it.id }),
                onToggleAll = {
                    selectedIds = if (
                        selectedIds.containsAll(displayed.map { it.id })
                    ) {
                        emptySet()
                    } else {
                        displayed.map { it.id }.toSet()
                    }
                },
                onDownload = onDownloadTracks?.let { action ->
                    { action(selectedTracks) }
                },
                onAddToPlaylist = onAddToPlaylistTracks?.let { action ->
                    { action(selectedTracks) }
                },
                onFavorite = onFavoriteTracks?.let { action ->
                    { action(selectedTracks) }
                },
                onPlayNext = onPlayNextTracks?.let { action ->
                    { action(selectedTracks) }
                },
                onPlayLast = onPlayLastTracks?.let { action ->
                    { action(selectedTracks) }
                },
                onDone = {
                    selectionMode = false
                    selectedIds = emptySet()
                },
            )
        }
        if (displayed.isEmpty()) {
            MessageBox(stringResource(R.string.common_no_tracks))
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                ) {
                    itemsIndexed(
                        displayed,
                        key = { index, track -> "$index-${track.id}" },
                    ) { index, track ->
                        TrackRow(
                            track = track,
                            isCurrent = track.id == currentTrackId,
                            coverUrl = session.coverUrl(track.coverArtId),
                            onClick = { onPlayTracks(displayed, index) },
                            menuActions = onTrackMenu(track).copy(
                                onSelect = {
                                    selectionMode = true
                                    selectedIds = selectedIds + track.id
                                },
                            ),
                            isDownloaded = isDownloaded(track),
                            selectionMode = selectionMode,
                            selected = track.id in selectedIds,
                            onToggleSelect = {
                                selectedIds = if (track.id in selectedIds) {
                                    selectedIds - track.id
                                } else {
                                    selectedIds + track.id
                                }
                            },
                        )
                    }
                    if (footer != null) {
                        item(key = "footer") { footer() }
                    }
                }
                if (pref.sort == SortKeys.TITLE) {
                    JumpBar(
                        labels = jumpLabels(displayed.map { it.title }),
                        onJump = { index ->
                            scope.launch {
                                listState.animateScrollToItem(index)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Album list/grid with sorting and jump bar (spec section 7). */
@Composable
fun AlbumListView(
    session: Session,
    albums: List<Album>,
    pref: LibraryPrefs.ViewPref,
    onPrefChange: (LibraryPrefs.ViewPref) -> Unit,
    sortOptions: List<String> = listOf(
        SortKeys.NAME, SortKeys.ARTIST, SortKeys.RELEASE,
        SortKeys.ADDED, SortKeys.PLAY_COUNT, SortKeys.RATING,
    ),
    onAlbumClick: (Album) -> Unit,
    header: (@Composable () -> Unit)? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    val displayed = remember(albums, pref) { sortAlbums(albums, pref) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    if (pref.grid) {
        AlbumPrefetch(session, displayed, 300, gridState) {
            val items = gridState.layoutInfo.visibleItemsInfo
            Triple(items.firstOrNull()?.index ?: -1, items.lastOrNull()?.index ?: -1, !gridState.lastScrolledBackward)
        }
    } else {
        AlbumPrefetch(session, displayed, 300, listState) {
            val items = listState.layoutInfo.visibleItemsInfo
            Triple(items.firstOrNull()?.index ?: -1, items.lastOrNull()?.index ?: -1, !listState.lastScrolledBackward)
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        header?.invoke()
        SortControls(
            options = sortOptions,
            pref = pref,
            onPrefChange = onPrefChange,
            showGrid = true,
        )
        if (displayed.isEmpty()) {
            MessageBox(stringResource(R.string.library_no_albums))
        } else if (pref.grid) {
            Row(modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    state = gridState,
                    modifier = Modifier.weight(1f),
                ) {
                    items(displayed, key = { it.id }) { album ->
                        AlbumGridCell(
                            album = album,
                            coverUrl = session.coverUrl(album.coverArtId),
                            onClick = { onAlbumClick(album) },
                        )
                    }
                }
                if (pref.sort == SortKeys.NAME ||
                    pref.sort == SortKeys.TITLE
                ) {
                    JumpBar(
                        labels = jumpLabels(displayed.map { it.name }),
                        onJump = { index ->
                            scope.launch {
                                gridState.animateScrollToItem(index)
                            }
                        },
                    )
                }
            }
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                ) {
                    itemsIndexed(displayed, key = { _, a -> a.id }) {
                        _, album ->
                        AlbumRow(
                            album = album,
                            coverUrl = session.coverUrl(album.coverArtId),
                            onClick = { onAlbumClick(album) },
                        )
                    }
                    if (footer != null) {
                        item(key = "footer") { footer() }
                    }
                }
                if (pref.sort == SortKeys.NAME ||
                    pref.sort == SortKeys.TITLE
                ) {
                    JumpBar(
                        labels = jumpLabels(displayed.map { it.name }),
                        onJump = { index ->
                            scope.launch {
                                listState.animateScrollToItem(index)
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Artist list/grid with sorting and jump bar (spec section 7). */
@Composable
fun ArtistListView(
    session: Session,
    artists: List<Artist>,
    pref: LibraryPrefs.ViewPref,
    onPrefChange: (LibraryPrefs.ViewPref) -> Unit,
    onArtistClick: (Artist) -> Unit,
    header: (@Composable () -> Unit)? = null,
) {
    val displayed = remember(artists, pref) { sortArtists(artists, pref) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    Column(modifier = Modifier.fillMaxSize()) {
        header?.invoke()
        SortControls(
            options = listOf(SortKeys.NAME, SortKeys.SONG_COUNT),
            pref = pref,
            onPrefChange = onPrefChange,
            showGrid = true,
        )
        if (displayed.isEmpty()) {
            MessageBox(stringResource(R.string.library_no_artists))
        } else if (pref.grid) {
            Row(modifier = Modifier.fillMaxSize()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 140.dp),
                    state = gridState,
                    modifier = Modifier.weight(1f),
                ) {
                    items(displayed, key = { it.id }) { artist ->
                        ArtistGridCell(
                            artist = artist,
                            coverUrl = session.coverUrl(artist.coverArtId),
                            onClick = { onArtistClick(artist) },
                        )
                    }
                }
                JumpBar(
                    labels = jumpLabels(displayed.map { it.name }),
                    onJump = { index ->
                        scope.launch { gridState.animateScrollToItem(index) }
                    },
                )
            }
        } else {
            Row(modifier = Modifier.fillMaxSize()) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                ) {
                    itemsIndexed(displayed, key = { _, a -> a.id }) {
                        _, artist ->
                        ArtistRow(
                            artist = artist,
                            coverUrl = session.coverUrl(artist.coverArtId),
                            onClick = { onArtistClick(artist) },
                        )
                    }
                }
                JumpBar(
                    labels = jumpLabels(displayed.map { it.name }),
                    onJump = { index ->
                        scope.launch { listState.animateScrollToItem(index) }
                    },
                )
            }
        }
    }
}
