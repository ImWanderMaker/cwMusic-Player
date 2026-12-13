package kr.ai.cw.music.ui

import kr.ai.cw.music.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.AlbumDetail
import kr.ai.cw.music.shared.model.AlbumListType
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.ArtistDetail
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.SearchResults
import kr.ai.cw.music.data.HomeSection
import kr.ai.cw.music.data.HomeSectionConfig
import kr.ai.cw.music.data.defaultHomeSections
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeClient
import kr.ai.cw.music.shared.navidrome.NavidromeResult

/** Logged-in session passed to library screens. */
class Session(
    val server: MusicServer,
    val credentials: Credentials,
    val client: NavidromeClient,
) {
    /** Token-bearing cover URL for the image loader; never logged. */
    fun coverUrl(coverArtId: String?, sizePx: Int = 300): String? =
        coverArtId?.let { client.coverArtUrl(server, credentials, it, sizePx) }
}

private sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Ready<T>(val value: T) : LoadState<T>
    data class Failed(val message: String) : LoadState<Nothing>
}

/**
 * Home sections (spec section 5 / UI-02): visible sections in the
 * configured order (settings category 10, phase 8). Only visible
 * sections are fetched; one failing section does not hide the
 * others. Pull-to-refresh is a later phase.
 */
/** Restored-track card data for the home top (spec UI-03). */
class ContinueListening(
    val track: Track,
    val positionMs: Long,
    val durationMs: Long,
    val sourceName: String,
    val coverUrl: String?,
    val onPlay: () -> Unit,
)

@Composable
fun HomeScreen(
    session: Session,
    sections: List<HomeSectionConfig> = defaultHomeSections(),
    continueListening: ContinueListening? = null,
    onAlbumClick: (Album) -> Unit,
) {
    val visibleSections = sections.filter { it.visible }.map { it.section }
    val homeLoadFailed = stringResource(R.string.home_load_failed)
    var state by remember(session, visibleSections) {
        mutableStateOf<LoadState<Map<HomeSection, List<Album>>>>(LoadState.Loading)
    }

    LaunchedEffect(session, visibleSections) {
        if (visibleSections.isEmpty()) {
            state = LoadState.Ready(emptyMap())
            return@LaunchedEffect
        }
        state = LoadState.Loading
        state = try {
            coroutineScope {
                val deferred = visibleSections.map { section ->
                    section to async {
                        session.client.getAlbumList(
                            session.server, session.credentials,
                            section.albumListType, size = 20,
                        )
                    }
                }
                val results = deferred.map { (section, job) ->
                    section to job.await()
                }
                val failure = results
                    .map { it.second }
                    .filterIsInstance<NavidromeResult.Failure>()
                    .firstOrNull()
                if (failure != null &&
                    results.all { it.second is NavidromeResult.Failure }
                ) {
                    LoadState.Failed(failure.message)
                } else {
                    LoadState.Ready(
                        results.associate { (section, result) ->
                            section to
                                ((result as? NavidromeResult.Success)?.value
                                    ?: emptyList())
                        },
                    )
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            LoadState.Failed(homeLoadFailed)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        continueListening?.let { card ->
            ContinueListeningCard(card)
        }
        Box(modifier = Modifier.weight(1f)) {
            HomeSectionsContent(
                session = session,
                visibleSections = visibleSections,
                state = state,
                onAlbumClick = onAlbumClick,
            )
        }
    }
}

@Composable
private fun ContinueListeningCard(card: ContinueListening) {
    val playLabel = stringResource(R.string.a11y_play)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(
            text = stringResource(R.string.home_continue_listening),
            style = MaterialTheme.typography.titleMedium,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        ) {
            CoverImage(
                coverUrl = card.coverUrl,
                label = card.track.album ?: card.track.title,
                size = 64.dp,
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 12.dp),
            ) {
                Text(
                    text = card.track.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                val subtitle = listOfNotNull(
                    card.track.artist,
                    card.sourceName,
                ).joinToString(" · ")
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                )
                Text(
                    text = formatPosition(card.positionMs) + " / " +
                        formatPosition(card.durationMs),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = card.onPlay) {
                Text(text = "▶ " + playLabel)
            }
        }
        val fraction = if (card.durationMs > 0L) {
            (card.positionMs.toFloat() / card.durationMs.toFloat())
                .coerceIn(0f, 1f)
        } else {
            0f
        }
        androidx.compose.material3.LinearProgressIndicator(
            progress = { fraction },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        )
    }
}

@Composable
private fun HomeSectionsContent(
    session: Session,
    visibleSections: List<HomeSection>,
    state: LoadState<Map<HomeSection, List<Album>>>,
    onAlbumClick: (Album) -> Unit,
) {
    when (val current = state) {
        is LoadState.Loading -> LoadingBox()
        is LoadState.Failed -> MessageBox(current.message)
        is LoadState.Ready -> {
            val data = current.value
            if (visibleSections.isEmpty()) {
                MessageBox(stringResource(R.string.home_no_sections))
            } else if (data.values.all { it.isEmpty() }) {
                MessageBox(stringResource(R.string.home_no_albums))
            } else {
                val sectionTitles = visibleSections.associateWith {
                    stringResource(it.titleRes)
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    visibleSections.forEach { section ->
                        homeSection(
                            session,
                            sectionTitles.getValue(section),
                            data[section].orEmpty(),
                            onAlbumClick,
                        )
                    }
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.homeSection(
    session: Session,
    title: String,
    albums: List<Album>,
    onAlbumClick: (Album) -> Unit,
) {
    if (albums.isEmpty()) return
    item(key = "title-$title") { SectionTitle(title) }
    items(albums, key = { "$title-${it.id}" }) { album ->
        AlbumRow(album = album, coverUrl = session.coverUrl(album.coverArtId), onClick = { onAlbumClick(album) })
    }
}

/**
 * Library tab (spec section 7, phase 2 subset): artists and albums.
 * The full nine categories, sorting and local index are later phases.
 */
@Composable
fun LibraryScreen(
    session: Session,
    onArtistClick: (Artist) -> Unit,
    onAlbumClick: (Album) -> Unit,
) {
    var showArtists by remember { mutableStateOf(true) }
    var artistsState by remember(session) {
        mutableStateOf<LoadState<List<Artist>>>(LoadState.Loading)
    }
    var albumsState by remember(session) {
        mutableStateOf<LoadState<List<Album>>>(LoadState.Loading)
    }

    LaunchedEffect(session) {
        artistsState = when (val result = session.client.getArtists(session.server, session.credentials)) {
            is NavidromeResult.Success -> LoadState.Ready(result.value)
            is NavidromeResult.Failure -> LoadState.Failed(result.message)
        }
    }
    LaunchedEffect(session) {
        // TODO(phase 4): paging / local library index; first page only.
        albumsState = when (
            val result = session.client.getAlbumList(
                session.server, session.credentials,
                AlbumListType.ALPHABETICAL_BY_NAME, size = 200,
            )
        ) {
            is NavidromeResult.Success -> LoadState.Ready(result.value)
            is NavidromeResult.Failure -> LoadState.Failed(result.message)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        androidx.compose.foundation.layout.Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (showArtists) {
                Button(onClick = { showArtists = true }) { Text(stringResource(R.string.library_artists)) }
                TextButton(onClick = { showArtists = false }) { Text(stringResource(R.string.library_albums)) }
            } else {
                TextButton(onClick = { showArtists = true }) { Text(stringResource(R.string.library_artists)) }
                Button(onClick = { showArtists = false }) { Text(stringResource(R.string.library_albums)) }
            }
        }
        if (showArtists) {
            when (val current = artistsState) {
                is LoadState.Loading -> LoadingBox()
                is LoadState.Failed -> MessageBox(current.message)
                is LoadState.Ready -> {
                    if (current.value.isEmpty()) {
                        MessageBox(stringResource(R.string.library_no_artists))
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(current.value, key = { it.id }) { artist ->
                                ArtistRow(artist = artist, coverUrl = session.coverUrl(artist.coverArtId), onClick = { onArtistClick(artist) })
                            }
                        }
                    }
                }
            }
        } else {
            when (val current = albumsState) {
                is LoadState.Loading -> LoadingBox()
                is LoadState.Failed -> MessageBox(current.message)
                is LoadState.Ready -> {
                    if (current.value.isEmpty()) {
                        MessageBox(stringResource(R.string.library_no_albums))
                    } else {
                        LazyColumn(modifier = Modifier.fillMaxSize()) {
                            items(current.value, key = { it.id }) { album ->
                                AlbumRow(album = album, coverUrl = session.coverUrl(album.coverArtId), onClick = { onAlbumClick(album) })
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Integrated search (spec UI-10, phase 2 subset): 300 ms debounce,
 * stale responses discarded by effect cancellation. Recent searches
 * and filters are later phases.
 */
@Composable
fun SearchScreen(
    session: Session,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean = { false },
    onArtistClick: (Artist) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    var query by remember { mutableStateOf("") }
    var state by remember { mutableStateOf<LoadState<SearchResults>?>(null) }

    LaunchedEffect(session, query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            state = null
            return@LaunchedEffect
        }
        delay(300L)
        state = LoadState.Loading
        state = when (
            val result = session.client.search(session.server, session.credentials, trimmed)
        ) {
            is NavidromeResult.Success -> LoadState.Ready(result.value)
            is NavidromeResult.Failure -> LoadState.Failed(result.message)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.search_label)) },
            placeholder = { Text(stringResource(R.string.search_placeholder)) },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
        )
        when (val current = state) {
            null -> MessageBox(stringResource(R.string.search_empty_query))
            is LoadState.Loading -> LoadingBox()
            is LoadState.Failed -> MessageBox(current.message)
            is LoadState.Ready -> {
                val results = current.value
                if (results.artists.isEmpty() && results.albums.isEmpty() &&
                    results.tracks.isEmpty()
                ) {
                    MessageBox(stringResource(R.string.search_no_results))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        if (results.artists.isNotEmpty()) {
                            item(key = "search-artists") { SectionTitle(stringResource(R.string.library_artists)) }
                            items(results.artists, key = { "artist-${it.id}" }) { artist ->
                                ArtistRow(artist = artist, coverUrl = session.coverUrl(artist.coverArtId), onClick = { onArtistClick(artist) })
                            }
                        }
                        if (results.albums.isNotEmpty()) {
                            item(key = "search-albums") { SectionTitle(stringResource(R.string.library_albums)) }
                            items(results.albums, key = { "album-${it.id}" }) { album ->
                                AlbumRow(album = album, coverUrl = session.coverUrl(album.coverArtId), onClick = { onAlbumClick(album) })
                            }
                        }
                        if (results.tracks.isNotEmpty()) {
                            item(key = "search-tracks") { SectionTitle(stringResource(R.string.search_tracks)) }
                            itemsIndexed(results.tracks, key = { _, track -> "track-${track.id}" }) { index, track ->
                                TrackRow(
                                    track = track,
                                    isCurrent = track.id == currentTrackId,
                                    coverUrl = session.coverUrl(track.coverArtId),
                                    onClick = { onPlayTracks(results.tracks, index) },
                                    menuActions = onTrackMenu(track),
                                    isDownloaded = isDownloaded(track),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun AlbumDetailScreen(
    session: Session,
    album: Album,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean = { false },
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
    onDownloadAll: (List<Track>) -> Unit = {},
) {
    var state by remember(session, album.id) {
        mutableStateOf<LoadState<AlbumDetail>>(LoadState.Loading)
    }
    val scope = rememberCoroutineScope()

    LaunchedEffect(session, album.id) {
        state = when (
            val result = session.client.getAlbum(session.server, session.credentials, album.id)
        ) {
            is NavidromeResult.Success -> LoadState.Ready(result.value)
            is NavidromeResult.Failure -> LoadState.Failed(result.message)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(R.string.common_back))
        }
        when (val current = state) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Failed -> MessageBox(current.message)
            is LoadState.Ready -> {
                val detail = current.value
                SectionTitle(detail.album.name)
                detail.album.artist?.let { artist ->
                    Text(
                        text = artist,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Button(
                        onClick = { onPlayTracks(detail.tracks, 0) },
                        enabled = detail.tracks.isNotEmpty(),
                    ) { Text(stringResource(R.string.common_play_all)) }
                    TextButton(
                        onClick = { onDownloadAll(detail.tracks) },
                        enabled = detail.tracks.isNotEmpty(),
                    ) { Text(stringResource(R.string.album_download)) }
                }
                if (detail.tracks.isEmpty()) {
                    MessageBox(stringResource(R.string.common_no_tracks))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(detail.tracks, key = { _, track -> track.id }) { index, track ->
                            TrackRow(
                                track = track,
                                isCurrent = track.id == currentTrackId,
                                coverUrl = session.coverUrl(track.coverArtId),
                                onClick = { onPlayTracks(detail.tracks, index) },
                                menuActions = onTrackMenu(track),
                                isDownloaded = isDownloaded(track),
                                onToggleStar = {
                                    scope.launch {
                                        val target = !track.starred
                                        val result = session.client.setTrackStarred(
                                            session.server, session.credentials,
                                            track.id, target,
                                        )
                                        if (result is NavidromeResult.Success) {
                                            val updated = detail.tracks.map {
                                                if (it.id == track.id) {
                                                    it.copy(starred = target)
                                                } else {
                                                    it
                                                }
                                            }
                                            state = LoadState.Ready(detail.copy(tracks = updated))
                                        }
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ArtistDetailScreen(
    session: Session,
    artist: Artist,
    onBack: () -> Unit,
    onAlbumClick: (Album) -> Unit,
) {
    var state by remember(session, artist.id) {
        mutableStateOf<LoadState<ArtistDetail>>(LoadState.Loading)
    }

    LaunchedEffect(session, artist.id) {
        state = when (
            val result = session.client.getArtist(session.server, session.credentials, artist.id)
        ) {
            is NavidromeResult.Success -> LoadState.Ready(result.value)
            is NavidromeResult.Failure -> LoadState.Failed(result.message)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(R.string.common_back))
        }
        when (val current = state) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Failed -> MessageBox(current.message)
            is LoadState.Ready -> {
                SectionTitle(current.value.artist.name)
                if (current.value.albums.isEmpty()) {
                    MessageBox(stringResource(R.string.library_no_albums))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(current.value.albums, key = { it.id }) { album ->
                            AlbumRow(album = album, coverUrl = session.coverUrl(album.coverArtId), onClick = { onAlbumClick(album) })
                        }
                    }
                }
            }
        }
    }
}

/** Generic empty state (kept for later tabs). */
@Composable
fun EmptyTabScreen(title: String, message: String) {
    Column(modifier = Modifier.fillMaxSize()) {
        SectionTitle(title)
        MessageBox(message)
    }
}
