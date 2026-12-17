package kr.ai.cw.music.ui


import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape

import androidx.compose.foundation.layout.width

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kr.ai.cw.music.R
import kr.ai.cw.music.data.HomeSection
import kr.ai.cw.music.data.HomeSectionConfig
import kr.ai.cw.music.data.LibraryPrefs
import kr.ai.cw.music.data.defaultHomeSections
import kr.ai.cw.music.data.matchesSearchQuery
import kr.ai.cw.music.data.LibrarySyncStore
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.lazy.rememberLazyListState as rememberHomeListState
import kr.ai.cw.music.data.queryNeedsLocalFilter
import kr.ai.cw.music.shared.model.Album
import kr.ai.cw.music.shared.model.AlbumDetail
import kr.ai.cw.music.shared.model.AlbumListType
import kr.ai.cw.music.shared.model.Artist
import kr.ai.cw.music.shared.model.ArtistDetail
import kr.ai.cw.music.shared.model.ArtistInfo
import kr.ai.cw.music.shared.model.Credentials
import kr.ai.cw.music.shared.model.Genre
import kr.ai.cw.music.shared.model.MusicServer
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.SearchResults
import kr.ai.cw.music.shared.model.Starred
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeClient
import kr.ai.cw.music.shared.navidrome.NavidromeResult

/** Logged-in session passed to library screens. */
class Session(
    val server: MusicServer,
    val credentials: Credentials,
    val client: NavidromeClient,
) {
    var favoritesRevision by mutableIntStateOf(0)

    /** Token-bearing cover URL for the image loader; never logged. */
    fun coverUrl(coverArtId: String?, sizePx: Int = 300): String? =
        coverArtId?.let { client.coverArtUrl(server, credentials, it, sizePx) }

    /** Account scope for local preferences (no password material). */
    val scope: String
        get() = server.baseUrl.trimEnd('/').lowercase() +
            "|" + credentials.username
}

/**
 * Cross-screen track actions owned by the app root (downloads,
 * playlist picker, queue insertion, shuffle play, messages).
 */
class TrackListActions(
    val onDownloadTracks: (List<Track>) -> Unit,
    val onAddToPlaylistTracks: (List<Track>) -> Unit,
    val onFavoriteTracks: (List<Track>) -> Unit,
    val onPlayNextTracks: (List<Track>) -> Unit,
    val onPlayLastTracks: (List<Track>) -> Unit,
    val onShufflePlay: (List<Track>) -> Unit,
    val onShare: (ShareRequest) -> Unit,
    val onMessage: (String) -> Unit,
    val onNotice: (String) -> Unit,
)

private sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Ready<T>(val value: T) : LoadState<T>
    data class Failed(val message: String) : LoadState<Nothing>
}

/** Restored-track card data for the home top (spec UI-03). */
class ContinueListening(
    val track: Track,
    val positionMs: Long,
    val durationMs: Long,
    val sourceName: String,
    val coverUrl: String?,
    val onPlay: () -> Unit,
)

/**
 * Home (spec section 7 / UI-02): configured album sections in
 * order, then my playlists and genres, with pull-to-refresh
 * and per-section "view all" (full paged album list). The
 * refresh button re-queries every section (which also
 * reshuffles the random section).
 */
@Composable
fun HomeScreen(
    session: Session,
    libraryStore: LibrarySyncStore,
    syncVersion: Long,
    activeTrack: Track?,
    onSmartPlay: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
    onOpenFavorites: () -> Unit,
    sections: List<HomeSectionConfig> = defaultHomeSections(),
    continueListening: ContinueListening? = null,
    onAlbumClick: (Album) -> Unit,
    onPlaylistClick: (Playlist) -> Unit = {},
    onGenreClick: (String) -> Unit = {},
) {
    val ordered = sections.filter { it.visible }.map { it.section }
    val visibleSections = ordered.filterNot { it == HomeSection.SMART || it == HomeSection.STARRED }
    val showFavorites = HomeSection.STARRED in ordered
    var favorites by remember(session, showFavorites) { mutableStateOf<Starred?>(null) }
    var starredFailed by remember(session, showFavorites) { mutableStateOf(false) }
    val homeLoadFailed = stringResource(R.string.home_load_failed)
    var reload by remember { mutableIntStateOf(0) }
    var state by remember(session, visibleSections) {
        mutableStateOf<LoadState<Map<HomeSection, List<Album>>>>(
            LoadState.Loading,
        )
    }
    var playlists by remember(session) {
        mutableStateOf<List<Playlist>>(emptyList())
    }
    var genres by remember(session) {
        mutableStateOf<List<Genre>>(emptyList())
    }
    var viewAllSection by remember(session) {
        mutableStateOf<HomeSection?>(null)
    }
    val homeListState = rememberHomeListState()
    var pullDistance by remember { mutableStateOf(0f) }
    val pullConnection = remember(homeListState) {
        object : NestedScrollConnection {
            override fun onPreScroll(
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                val atTop = homeListState.firstVisibleItemIndex == 0 &&
                    homeListState.firstVisibleItemScrollOffset == 0
                if (atTop && available.y > 0f) {
                    pullDistance = (pullDistance + available.y)
                        .coerceAtMost(240f)
                    return Offset(0f, available.y)
                }
                if (available.y < 0f && pullDistance > 0f) {
                    pullDistance = (pullDistance + available.y)
                        .coerceAtLeast(0f)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(
                available: androidx.compose.ui.unit.Velocity,
            ): androidx.compose.ui.unit.Velocity {
                if (pullDistance > 140f) {
                    reload++
                }
                pullDistance = 0f
                return androidx.compose.ui.unit.Velocity.Zero
            }
        }
    }
    BackHandler(enabled = viewAllSection != null) {
        viewAllSection = null
    }
    val openSection = viewAllSection
    if (openSection != null) {
        HomeSectionAllScreen(
            session = session,
            section = openSection,
            onAlbumClick = onAlbumClick,
            onBack = { viewAllSection = null },
        )
        return
    }

    LaunchedEffect(session, showFavorites, reload, session.favoritesRevision) {
        if (!showFavorites) return@LaunchedEffect
        starredFailed = false
        when (val result = session.client.getStarred(session.server, session.credentials)) {
            is NavidromeResult.Success -> favorites = result.value
            is NavidromeResult.Failure -> starredFailed = true
        }
    }
    LaunchedEffect(session, visibleSections, reload) {
        if (visibleSections.isEmpty()) {
            state = LoadState.Ready(emptyMap())
        } else {
            state = LoadState.Loading
            state = try {
                coroutineScope {
                    val deferred = visibleSections.map { section ->
                        section to async {
                            session.homeAlbums(section, 20)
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
                                    ((result as? NavidromeResult.Success)
                                        ?.value ?: emptyList())
                            },
                        )
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                LoadState.Failed(homeLoadFailed)
            }
        }
        val playlistResult = session.client.getPlaylists(
            session.server, session.credentials,
        )
        if (playlistResult is NavidromeResult.Success) {
            playlists = playlistResult.value.filter {
                it.owner == session.credentials.username
            }
        }
        val genreResult = session.client.getGenres(
            session.server, session.credentials,
        )
        if (genreResult is NavidromeResult.Success) {
            genres = genreResult.value
        }
    }

    val snapshot = rememberHomeSnapshot(session, libraryStore, syncVersion, reload)
    val mix = if (HomeSection.SMART in ordered) {
        rememberSmartMix(session, snapshot, activeTrack, reload)
    } else emptyList()
    val current = state
    val data = if (current is LoadState.Ready) current.value else emptyMap()
    val sectionTitles = ordered.associateWith {
        stringResource(it.titleRes)
    }
    LazyColumn(
        state = homeListState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(pullConnection),
    ) {
        if (pullDistance > 24f) {
            item(key = "home-pull") {
                Text(
                    text = stringResource(
                        R.string.home_pull_refresh,
                    ),
                    style = MaterialTheme
                        .typography.labelMedium,
                    color = MaterialTheme
                        .colorScheme.primary,
                    modifier = Modifier.padding(
                        horizontal = 16.dp,
                        vertical = 8.dp,
                    ),
                )
            }
        }
        if (continueListening != null) {
            item(key = "resume") { ContinueListeningCard(continueListening) }
        }
        if (current is LoadState.Failed) {
            item { Text(current.message, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        } else if (current is LoadState.Loading) {
            item { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth()) }
        }
        ordered.forEach { section ->
            if (section == HomeSection.SMART) {
                item(key = "smart-play") {
                    SmartPlayShelf(session, mix, { reload++ }, onSmartPlay)
                }
                return@forEach
            }
            if (section == HomeSection.STARRED) {
                val songs = favorites?.tracks.orEmpty().distinctBy { it.id }
                val albums = favorites?.albums.orEmpty()
                item(key = "favorites-heading") {
                    Row(
                        Modifier.fillMaxWidth().clickable(onClick = onOpenFavorites)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.home_favorite_tracks), Modifier.weight(1f),
                            style = MaterialTheme.typography.titleLarge)
                        Glyph(Mark.Right, stringResource(R.string.common_view_all), size = 18.dp)
                    }
                }
                if (starredFailed) {
                    item(key = "favorites-error") {
                        TextButton(onClick = { reload++ }) {
                            Text(homeLoadFailed + " · " + stringResource(R.string.common_retry))
                        }
                    }
                } else if (favorites == null) {
                    item { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth()) }
                } else if (songs.isEmpty()) {
                    item {
                        Text(stringResource(R.string.home_favorite_hint), Modifier.padding(horizontal = 16.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                itemsIndexed(songs.take(5), key = { _, song -> "fav-song-" + song.id }) { index, song ->
                    TrackRow(
                        track = song, isCurrent = activeTrack?.id == song.id,
                        coverUrl = session.coverUrl(song.coverArtId),
                        onClick = { onSmartPlay(songs, index) },
                        menuActions = onTrackMenu(song),
                    )
                }
                if (albums.isNotEmpty()) {
                    homeSection(session, false, sectionTitles.getValue(section), albums.take(20),
                        onAlbumClick, onViewAll = { viewAllSection = section })
                }
                return@forEach
            }
            homeSection(
                session = session,
                featured = section == visibleSections.firstOrNull(),
                title = sectionTitles.getValue(section),
                albums = data[section].orEmpty(),
                onAlbumClick = onAlbumClick,
                onViewAll = {
                    viewAllSection = section
                },
            )
        }
        if (playlists.isNotEmpty()) {
            item(key = "home-playlists-title") {
                SectionTitle(
                    stringResource(
                        R.string.home_my_playlists,
                    ),
                )
            }
            items(playlists, key = { "pl-" + it.id }) {
                playlist ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            onPlaylistClick(playlist)
                        }
                        .padding(
                            horizontal = 16.dp,
                            vertical = 8.dp,
                        ),
                    verticalAlignment =
                        Alignment.CenterVertically,
                ) {
                    CoverImage(
                        coverUrl = session.coverUrl(
                            playlist.coverArtId,
                        ),
                        label = playlist.name,
                    )
                    Column(
                        modifier = Modifier
                            .padding(start = 12.dp),
                    ) {
                        Text(
                            text = playlist.name,
                            style = MaterialTheme
                                .typography.titleSmall,
                            maxLines = 1,
                            overflow =
                                TextOverflow.Ellipsis,
                        )
                        playlist.songCount?.let { count ->
                            Text(
                                text = stringResource(
                                    R.string
                                        .common_song_count,
                                    count,
                                ),
                                style = MaterialTheme
                                    .typography.bodySmall,
                            )
                        }
                    }
                }
            }
        }
        if (genres.isNotEmpty()) {
            item(key = "home-genres-title") {
                SectionTitle(
                    stringResource(R.string.home_genres),
                )
            }
            item(key = "home-genres") {
                ScrollableActions(16.dp) {
                    genres.forEach { genre ->
                        TextButton(
                            onClick = {
                                onGenreClick(genre.name)
                            },
                        ) { Text(genre.name) }
                    }
                }
            }
        }
        if (snapshot != null) {
            item(key = "server-statistics") { LibraryCards(snapshot) }
        }
    }
}

@Composable
private fun ContinueListeningCard(card: ContinueListening) {
    val playLabel = stringResource(R.string.a11y_play)
    val shape = RoundedCornerShape(16.dp)
    val accent = MaterialTheme.colorScheme.primary
    val fraction = if (card.durationMs > 0L) {
        (card.positionMs.toFloat() / card.durationMs.toFloat()).coerceIn(0f, 1f)
    } else 0f
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, shape)
            .border(1.dp, accent, shape).padding(14.dp),
    ) {
        Text(stringResource(R.string.home_continue_listening),
            style = MaterialTheme.typography.titleLarge,
            fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            CoverImage(coverUrl = card.coverUrl, label = card.track.album ?: card.track.title, size = 84.dp)
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(card.track.title, style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(listOfNotNull(card.track.artist, card.sourceName).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, overflow = TextOverflow.Ellipsis)
                    }
                    androidx.compose.material3.IconButton(onClick = card.onPlay) {
                        Box(Modifier.size(40.dp).background(accent, CircleShape), contentAlignment = Alignment.Center) {
                            Glyph(Mark.Play, playLabel, MaterialTheme.colorScheme.onPrimary)
                        }
                    }
                }
                Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(4.dp)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = .24f), CircleShape)) {
                    Box(Modifier.fillMaxWidth(fraction).height(4.dp).background(accent, CircleShape))
                }
                Text(formatPosition(card.positionMs) + " / " + formatPosition(card.durationMs),
                    Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.homeSection(
    session: Session,
    featured: Boolean,
    title: String,
    albums: List<Album>,
    onAlbumClick: (Album) -> Unit,
    onViewAll: () -> Unit = {},
) {
    if (albums.isEmpty()) return
    item(key = "title-$title") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).clickable(onClick = onViewAll),
            )
            androidx.compose.material3.IconButton(onClick = onViewAll) {
                Glyph(Mark.Right, stringResource(R.string.common_view_all), size = 18.dp)
            }
        }
    }
    item(key = "albums-$title") {
        val rowState = androidx.compose.foundation.lazy.rememberLazyListState()
        AlbumPrefetch(session, albums, 480, rowState) {
            val items = rowState.layoutInfo.visibleItemsInfo
            Triple(items.firstOrNull()?.index ?: -1, items.lastOrNull()?.index ?: -1, !rowState.lastScrolledBackward)
        }
        LazyRow(
            state = rowState,
            contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp),
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(bottom = 16.dp),
        ) {
            items(albums, key = { it.id }) { album ->
                val edge = if (featured) 150.dp else 110.dp
                Column(Modifier.width(edge).clickable { onAlbumClick(album) }) {
                    CoverImage(session.coverUrl(album.coverArtId, sizePx = 480), album.name, size = edge)
                    Text(album.name, modifier = Modifier.padding(top = 7.dp),
                        style = MaterialTheme.typography.titleSmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis)
                    album.artist?.let { artist ->
                        Text(artist, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}


private suspend fun Session.homeAlbums(
    section: HomeSection, size: Int, offset: Int = 0,
): NavidromeResult<List<Album>> {
    if (section == HomeSection.STARRED) {
        return when (val result = client.getStarred(server, credentials)) {
            is NavidromeResult.Success -> NavidromeResult.Success(
                result.value.albums.distinctBy { it.id }.drop(offset).take(size)
            )
            is NavidromeResult.Failure -> result
        }
    }
    return client.getAlbumList(server, credentials, requireNotNull(section.albumListType),
        size = size, offset = offset)
}

/**
 * Home section "view all" (spec section 7): the full paged album
 * list for one section type.
 */
@Composable
private fun HomeSectionAllScreen(
    session: Session,
    section: HomeSection,
    onAlbumClick: (Album) -> Unit,
    onBack: () -> Unit,
) {
    var albums by remember(session, section) {
        mutableStateOf<List<Album>?>(null)
    }
    var error by remember(session, section) {
        mutableStateOf<String?>(null)
    }
    var offset by remember(session, section) { mutableIntStateOf(0) }
    var exhausted by remember(session, section) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun loadMore() {
        scope.launch {
            val result = session.homeAlbums(section, if (section == HomeSection.STARRED) Int.MAX_VALUE else 100, offset)
            when (result) {
                is NavidromeResult.Success -> {
                    albums = (albums.orEmpty() + result.value)
                        .distinctBy { it.id }
                    offset += result.value.size
                    if (section == HomeSection.STARRED || result.value.size < 100) exhausted = true
                }
                is NavidromeResult.Failure -> error = result.message
            }
        }
    }
    LaunchedEffect(session, section) { loadMore() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton(onBack)
            Text(
                text = stringResource(
                    R.string.home_section_all_title,
                    stringResource(section.titleRes),
                ),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        val current = albums
        when {
            current == null && error == null -> LoadingBox()
            current.isNullOrEmpty() -> MessageBox(
                stringResource(R.string.library_no_albums),
            )
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(current, key = { it.id }) { album ->
                    AlbumRow(
                        album = album,
                        coverUrl = session.coverUrl(album.coverArtId),
                        onClick = { onAlbumClick(album) },
                    )
                }
                if (!exhausted) {
                    item(key = "home-section-more") {
                        TextButton(onClick = { loadMore() }) {
                            Text(
                                stringResource(R.string.library_load_more),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Library categories (spec section 7 / UI-04, nine entries). */
enum class LibraryCategory(
    val icon: String,
    @androidx.annotation.StringRes val titleRes: Int,
) {
    ALL_TRACKS("♪", R.string.library_all_tracks),
    ARTISTS("🎤", R.string.library_artists),
    ALBUM_ARTISTS("💿", R.string.library_album_artists),
    ALBUMS("💽", R.string.library_albums),
    GENRES("🎸", R.string.library_genres),
    YEARS("📅", R.string.library_years),
    FAVORITES("♥", R.string.library_favorites),
    RECENT("🕐", R.string.library_recent),
    RATED("★", R.string.library_rated),
}

/**
 * Library tab (spec section 7 / UI-04): the nine categories as a
 * vertical list; each opens a sub-screen with sorting, jump bar,
 * multi-select, downloaded-only and remembered view settings.
 *
 * Data comes from the local library index first (spec 9.5) when
 * a sync has stored it - so all-tracks/rated/album-artists/years
 * are no longer bounded by one server page - and is then
 * refreshed from the server per category. Without a local index
 * the server paging below is the fallback.
 */
@Composable
fun LibraryScreen(
    session: Session,
    prefs: LibraryPrefs,
    category: LibraryCategory?,
    onCategoryChange: (LibraryCategory?) -> Unit,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean,
    actions: TrackListActions,
    onArtistClick: (Artist) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    // Category state is hoisted to AppRoot so returning from
    // an album/artist detail lands back on the same category
    // list instead of resetting, and back from a category
    // returns to the library list (not home).
    BackHandler(enabled = category != null) {
        onCategoryChange(null)
    }
    val current = category
    if (current == null) {
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            item { Text(stringResource(R.string.tab_library),
                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                style = MaterialTheme.typography.headlineMedium, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold) }
            items(LibraryCategory.entries, key = { it.name }) { entry ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onCategoryChange(entry) }
                        .padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(when (entry) {
                        LibraryCategory.ALL_TRACKS -> Mark.Song
                        LibraryCategory.ARTISTS -> Mark.Artist
                        LibraryCategory.ALBUM_ARTISTS -> Mark.Artists
                        LibraryCategory.ALBUMS -> Mark.Record
                        LibraryCategory.GENRES -> Mark.Genre
                        LibraryCategory.YEARS -> Mark.Calendar
                        LibraryCategory.FAVORITES -> Mark.Heart
                        LibraryCategory.RECENT -> Mark.Clock
                        LibraryCategory.RATED -> Mark.Star
                    }, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 16.dp))
                    Text(
                        text = stringResource(entry.titleRes),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    Glyph(Mark.Right, color = MaterialTheme.colorScheme.onSurfaceVariant, size = 18.dp)
                    }
                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = .1f),
                    )
            }
        }
        return
    }
    LibraryCategoryScreen(
        session = session,
        prefs = prefs,
        category = current,
        currentTrackId = currentTrackId,
        isDownloaded = isDownloaded,
        actions = actions,
        onBack = { onCategoryChange(null) },
        onArtistClick = onArtistClick,
        onAlbumClick = onAlbumClick,
        onPlayTracks = onPlayTracks,
        onTrackMenu = onTrackMenu,
    )
}

@Composable
private fun LibraryCategoryScreen(
    session: Session,
    prefs: LibraryPrefs,
    category: LibraryCategory,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean,
    actions: TrackListActions,
    onBack: () -> Unit,
    onArtistClick: (Artist) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    var tracks by remember(session, category) {
        mutableStateOf<List<Track>?>(null)
    }
    var albums by remember(session, category) {
        mutableStateOf<List<Album>?>(null)
    }
    var artists by remember(session, category) {
        mutableStateOf<List<Artist>?>(null)
    }
    var genres by remember(session, category) {
        mutableStateOf<List<Genre>?>(null)
    }
    var starred by remember(session, category) {
        mutableStateOf<Starred?>(null)
    }
    var error by remember(session, category) {
        mutableStateOf<String?>(null)
    }
    var selectedGenre by remember(session, category) {
        mutableStateOf<String?>(null)
    }
    var selectedYear by remember(session, category) {
        mutableStateOf<Int?>(null)
    }
    var selectedAlbumArtist by remember(session, category) {
        mutableStateOf<String?>(null)
    }
    var favoriteTab by remember(session, category) {
        mutableIntStateOf(0)
    }
    var tracksOffset by remember(session, category) {
        mutableIntStateOf(0)
    }
    var albumsOffset by remember(session, category) {
        mutableIntStateOf(0)
    }
    val scope = rememberCoroutineScope()

    // Back from a genre/year/album-artist sub-list returns to
    // that category's list; registered after LibraryScreen's
    // handler so it wins while a sub-list is open.
    BackHandler(
        enabled = selectedGenre != null ||
            selectedYear != null ||
            selectedAlbumArtist != null,
    ) {
        selectedGenre = null
        selectedYear = null
        selectedAlbumArtist = null
    }

    fun viewPref(screen: String, defaultSort: String) =
        prefs.viewPref(session.scope, screen, defaultSort)

    var trackPref by remember(session, category) {
        mutableStateOf(
            viewPref("lib_tracks_" + category.name, SortKeys.TITLE),
        )
    }
    var albumPref by remember(session, category) {
        mutableStateOf(
            viewPref("lib_albums_" + category.name, SortKeys.NAME),
        )
    }
    var artistPref by remember(session, category) {
        mutableStateOf(
            viewPref("lib_artists_" + category.name, SortKeys.NAME),
        )
    }

    val libraryContext = LocalContext.current
    LaunchedEffect(session, category, if (category == LibraryCategory.FAVORITES) session.favoritesRevision else 0) {
        error = null
        // Local index first (spec 9.5): show stored data while
        // the server refresh below runs.
        var hadLocal = false
        withContext(Dispatchers.IO) {
            val store = LibrarySyncStore(libraryContext)
            if (store.hasData(session.scope)) {
                hadLocal = true
                when (category) {
                    LibraryCategory.ALL_TRACKS ->
                        tracks = store.tracks(session.scope)
                    LibraryCategory.RATED ->
                        tracks = store.ratedTracks(session.scope)
                    LibraryCategory.ARTISTS ->
                        artists = store.artists(session.scope)
                    LibraryCategory.ALBUMS,
                    LibraryCategory.ALBUM_ARTISTS,
                    LibraryCategory.YEARS ->
                        albums = store.albums(session.scope)
                    LibraryCategory.GENRES ->
                        genres = store.genres(session.scope)
                    LibraryCategory.FAVORITES -> starred = Starred(
                        artists = store.artists(session.scope)
                            .filter { it.starred },
                        albums = store.albums(session.scope)
                            .filter { it.starred },
                        tracks = store.tracks(session.scope)
                            .filter { it.starred },
                    )
                    LibraryCategory.RECENT -> Unit
                }
            }
        }
        // The synced index is complete; a single server page must
        // not shrink it back to a bounded window. Recent/favorites
        // still refresh from the server for freshness.
        if (hadLocal && category != LibraryCategory.RECENT &&
            category != LibraryCategory.FAVORITES
        ) {
            return@LaunchedEffect
        }
        when (category) {
            LibraryCategory.ALL_TRACKS, LibraryCategory.RATED -> {
                val result = session.client.search(
                    session.server, session.credentials, "",
                    artistCount = 0, albumCount = 0, songCount = 500,
                )
                when (result) {
                    is NavidromeResult.Success -> {
                        tracks = if (category == LibraryCategory.RATED) {
                            result.value.tracks.filter {
                                (it.rating ?: 0) > 0
                            }
                        } else {
                            result.value.tracks
                        }
                        tracksOffset = result.value.tracks.size
                    }
                    is NavidromeResult.Failure -> error = result.message
                }
            }
            LibraryCategory.ARTISTS -> {
                val result = session.client.getArtists(
                    session.server, session.credentials,
                )
                when (result) {
                    is NavidromeResult.Success -> artists = result.value
                    is NavidromeResult.Failure -> error = result.message
                }
            }
            LibraryCategory.ALBUMS, LibraryCategory.ALBUM_ARTISTS,
            LibraryCategory.YEARS -> {
                val result = session.client.getAlbumList(
                    session.server, session.credentials,
                    AlbumListType.ALPHABETICAL_BY_NAME, size = 500,
                )
                when (result) {
                    is NavidromeResult.Success -> {
                        albums = result.value
                        albumsOffset = result.value.size
                    }
                    is NavidromeResult.Failure -> error = result.message
                }
            }
            LibraryCategory.GENRES -> {
                val result = session.client.getGenres(
                    session.server, session.credentials,
                )
                when (result) {
                    is NavidromeResult.Success -> genres = result.value
                    is NavidromeResult.Failure -> error = result.message
                }
            }
            LibraryCategory.FAVORITES -> {
                val result = session.client.getStarred(
                    session.server, session.credentials,
                )
                when (result) {
                    is NavidromeResult.Success -> starred = result.value
                    is NavidromeResult.Failure -> error = result.message
                }
            }
            LibraryCategory.RECENT -> {
                val result = session.client.getAlbumList(
                    session.server, session.credentials,
                    AlbumListType.RECENT, size = 100,
                )
                when (result) {
                    is NavidromeResult.Success -> albums = result.value
                    is NavidromeResult.Failure -> error = result.message
                }
            }
        }
    }

    fun loadMoreTracks() {
        scope.launch {
            val result = session.client.search(
                session.server, session.credentials, "",
                artistCount = 0, albumCount = 0, songCount = 500,
                songOffset = tracksOffset,
            )
            if (result is NavidromeResult.Success) {
                val fresh = result.value.tracks
                tracksOffset += fresh.size
                val merged = (tracks.orEmpty() + fresh)
                    .distinctBy { it.id }
                tracks = if (category == LibraryCategory.RATED) {
                    merged.filter { (it.rating ?: 0) > 0 }
                } else {
                    merged
                }
            } else if (result is NavidromeResult.Failure) {
                error = result.message
            }
        }
    }

    fun loadMoreAlbums() {
        scope.launch {
            val result = session.client.getAlbumList(
                session.server, session.credentials,
                AlbumListType.ALPHABETICAL_BY_NAME,
                size = 500, offset = albumsOffset,
            )
            if (result is NavidromeResult.Success) {
                albumsOffset += result.value.size
                albums = (albums.orEmpty() + result.value)
                    .distinctBy { it.id }
            } else if (result is NavidromeResult.Failure) {
                error = result.message
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton(onBack)
            Text(
                text = stringResource(category.titleRes),
                style = MaterialTheme.typography.titleMedium,
            )
        }
        error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            when (category) {
                LibraryCategory.ALL_TRACKS, LibraryCategory.RATED -> {
                    val currentTracks = tracks
                    when {
                        currentTracks == null && error == null ->
                            LoadingBox()
                        currentTracks.isNullOrEmpty() -> MessageBox(
                            stringResource(
                                if (category == LibraryCategory.RATED) {
                                    R.string.library_no_rated
                                } else {
                                    R.string.common_no_tracks
                                },
                            ),
                        )
                        else -> TrackListView(
                            session = session,
                            tracks = currentTracks,
                            pref = trackPref,
                            onPrefChange = { updated ->
                                trackPref = updated
                                prefs.saveViewPref(
                                    session.scope,
                                    "lib_tracks_" + category.name, updated,
                                )
                            },
                            currentTrackId = currentTrackId,
                            isDownloaded = isDownloaded,
                            onPlayTracks = onPlayTracks,
                            onTrackMenu = onTrackMenu,
                            onDownloadTracks = actions.onDownloadTracks,
                            onAddToPlaylistTracks =
                                actions.onAddToPlaylistTracks,
                            onFavoriteTracks = actions.onFavoriteTracks,
                            onPlayNextTracks = actions.onPlayNextTracks,
                            onPlayLastTracks = actions.onPlayLastTracks,
                            footer = {
                                TextButton(onClick = { loadMoreTracks() }) {
                                    Text(
                                        stringResource(
                                            R.string.library_load_more,
                                        ),
                                    )
                                }
                            },
                        )
                    }
                }
                LibraryCategory.ARTISTS -> {
                    val currentArtists = artists
                    when {
                        currentArtists == null && error == null ->
                            LoadingBox()
                        currentArtists.isNullOrEmpty() -> MessageBox(
                            stringResource(R.string.library_no_artists),
                        )
                        else -> ArtistListView(
                            session = session,
                            artists = currentArtists,
                            pref = artistPref,
                            onPrefChange = { updated ->
                                artistPref = updated
                                prefs.saveViewPref(
                                    session.scope,
                                    "lib_artists_" + category.name, updated,
                                )
                            },
                            onArtistClick = onArtistClick,
                        )
                    }
                }
                LibraryCategory.ALBUMS, LibraryCategory.RECENT -> {
                    val currentAlbums = albums
                    when {
                        currentAlbums == null && error == null ->
                            LoadingBox()
                        currentAlbums.isNullOrEmpty() -> MessageBox(
                            stringResource(R.string.library_no_albums),
                        )
                        else -> AlbumListView(
                            session = session,
                            albums = currentAlbums,
                            pref = albumPref,
                            onPrefChange = { updated ->
                                albumPref = updated
                                prefs.saveViewPref(
                                    session.scope,
                                    "lib_albums_" + category.name, updated,
                                )
                            },
                            onAlbumClick = onAlbumClick,
                            footer = if (
                                category == LibraryCategory.ALBUMS
                            ) {
                                {
                                    TextButton(
                                        onClick = { loadMoreAlbums() },
                                    ) {
                                        Text(
                                            stringResource(
                                                R.string.library_load_more,
                                            ),
                                        )
                                    }
                                }
                            } else {
                                null
                            },
                        )
                    }
                }
                LibraryCategory.ALBUM_ARTISTS -> {
                    val currentAlbums = albums
                    val chosen = selectedAlbumArtist
                    when {
                        currentAlbums == null && error == null ->
                            LoadingBox()
                        chosen != null -> Column(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PlayerBackButton { selectedAlbumArtist = null }
                                Text(chosen, style = MaterialTheme.typography.titleMedium)
                            }
                            AlbumListView(
                                session = session,
                                albums = currentAlbums.orEmpty().filter {
                                    (it.albumArtist ?: it.artist) == chosen
                                },
                                pref = albumPref,
                                onPrefChange = { updated ->
                                    albumPref = updated
                                    prefs.saveViewPref(
                                        session.scope,
                                        "lib_albums_" + category.name,
                                        updated,
                                    )
                                },
                                onAlbumClick = onAlbumClick,
                            )
                        }
                        else -> {
                            val names = currentAlbums.orEmpty()
                                .mapNotNull { it.albumArtist ?: it.artist }
                                .groupingBy { it }.eachCount()
                                .entries.sortedBy { it.key.lowercase() }
                            if (names.isEmpty()) {
                                MessageBox(
                                    stringResource(
                                        R.string.library_no_artists,
                                    ),
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    items(names, key = { it.key }) { entry ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedAlbumArtist =
                                                        entry.key
                                                }
                                                .padding(
                                                    horizontal = 16.dp,
                                                    vertical = 12.dp,
                                                ),
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = entry.key,
                                                style = MaterialTheme
                                                    .typography.titleSmall,
                                                modifier =
                                                    Modifier.weight(1f),
                                            )
                                            Text(
                                                text = stringResource(
                                                    R.string
                                                        .common_album_count,
                                                    entry.value,
                                                ),
                                                style = MaterialTheme
                                                    .typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                LibraryCategory.YEARS -> {
                    val currentAlbums = albums
                    val chosen = selectedYear
                    when {
                        currentAlbums == null && error == null ->
                            LoadingBox()
                        chosen != null -> Column(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                PlayerBackButton { selectedYear = null }
                                Text(stringResource(R.string.library_year_label, chosen),
                                    style = MaterialTheme.typography.titleMedium)
                            }
                            AlbumListView(
                                session = session,
                                albums = currentAlbums.orEmpty()
                                    .filter { it.year == chosen },
                                pref = albumPref,
                                onPrefChange = { updated ->
                                    albumPref = updated
                                    prefs.saveViewPref(
                                        session.scope,
                                        "lib_albums_" + category.name,
                                        updated,
                                    )
                                },
                                onAlbumClick = onAlbumClick,
                            )
                        }
                        else -> {
                            val years = currentAlbums.orEmpty()
                                .mapNotNull { it.year }
                                .groupingBy { it }.eachCount()
                                .entries.sortedByDescending { it.key }
                            if (years.isEmpty()) {
                                MessageBox(
                                    stringResource(
                                        R.string.library_no_albums,
                                    ),
                                )
                            } else {
                                LazyColumn(
                                    modifier = Modifier.fillMaxSize(),
                                ) {
                                    items(years, key = { it.key }) { entry ->
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    selectedYear = entry.key
                                                }
                                                .padding(
                                                    horizontal = 16.dp,
                                                    vertical = 12.dp,
                                                ),
                                            verticalAlignment =
                                                Alignment.CenterVertically,
                                        ) {
                                            Text(
                                                text = stringResource(
                                                    R.string
                                                        .library_year_label,
                                                    entry.key,
                                                ),
                                                style = MaterialTheme
                                                    .typography.titleSmall,
                                                modifier =
                                                    Modifier.weight(1f),
                                            )
                                            Text(
                                                text = stringResource(
                                                    R.string
                                                        .common_album_count,
                                                    entry.value,
                                                ),
                                                style = MaterialTheme
                                                    .typography.bodySmall,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                LibraryCategory.GENRES -> {
                    val chosen = selectedGenre
                    when {
                        chosen != null -> GenreTracksContent(
                            session = session,
                            prefs = prefs,
                            genre = chosen,
                            currentTrackId = currentTrackId,
                            isDownloaded = isDownloaded,
                            actions = actions,
                            onBack = { selectedGenre = null },
                            onPlayTracks = onPlayTracks,
                            onTrackMenu = onTrackMenu,
                        )
                        genres == null && error == null -> LoadingBox()
                        genres.isNullOrEmpty() -> MessageBox(
                            stringResource(R.string.library_no_genres),
                        )
                        else -> LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                        ) {
                            items(genres.orEmpty(), key = { it.name }) {
                                genre ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selectedGenre = genre.name
                                        }
                                        .padding(
                                            horizontal = 16.dp,
                                            vertical = 12.dp,
                                        ),
                                    verticalAlignment =
                                        Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = genre.name,
                                        style = MaterialTheme
                                            .typography.titleSmall,
                                        modifier = Modifier.weight(1f),
                                    )
                                    genre.songCount?.let { count ->
                                        Text(
                                            text = stringResource(
                                                R.string.common_song_count,
                                                count,
                                            ),
                                            style = MaterialTheme
                                                .typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                LibraryCategory.FAVORITES -> {
                    val currentStarred = starred
                    when {
                        currentStarred == null && error == null ->
                            LoadingBox()
                        currentStarred == null -> MessageBox(
                            stringResource(R.string.library_no_favorites),
                        )
                        else -> Column(modifier = Modifier.fillMaxSize()) {
                            Row(
                                modifier = Modifier.padding(
                                    horizontal = 8.dp,
                                ),
                            ) {
                                listOf(
                                    R.string.search_tracks,
                                    R.string.library_albums,
                                    R.string.library_artists,
                                ).forEachIndexed { index, labelRes ->
                                    if (favoriteTab == index) {
                                        Button(
                                            onClick = { favoriteTab = index },
                                        ) {
                                            Text(stringResource(labelRes))
                                        }
                                    } else {
                                        TextButton(
                                            onClick = { favoriteTab = index },
                                        ) {
                                            Text(stringResource(labelRes))
                                        }
                                    }
                                }
                            }
                            Box(modifier = Modifier.weight(1f)) {
                                when (favoriteTab) {
                                    0 -> if (currentStarred.tracks.isEmpty()) {
                                        MessageBox(
                                            stringResource(
                                                R.string
                                                    .library_no_favorites,
                                            ),
                                        )
                                    } else {
                                        TrackListView(
                                            session = session,
                                            tracks = currentStarred.tracks,
                                            pref = trackPref,
                                            onPrefChange = { updated ->
                                                trackPref = updated
                                                prefs.saveViewPref(
                                                    session.scope,
                                                    "lib_tracks_" +
                                                        category.name,
                                                    updated,
                                                )
                                            },
                                            currentTrackId = currentTrackId,
                                            isDownloaded = isDownloaded,
                                            onPlayTracks = onPlayTracks,
                                            onTrackMenu = onTrackMenu,
                                            onDownloadTracks =
                                                actions.onDownloadTracks,
                                            onAddToPlaylistTracks =
                                                actions.onAddToPlaylistTracks,
                                            onFavoriteTracks =
                                                actions.onFavoriteTracks,
                                            onPlayNextTracks =
                                                actions.onPlayNextTracks,
                                            onPlayLastTracks =
                                                actions.onPlayLastTracks,
                                        )
                                    }
                                    1 -> AlbumListView(
                                        session = session,
                                        albums = currentStarred.albums,
                                        pref = albumPref,
                                        onPrefChange = { updated ->
                                            albumPref = updated
                                            prefs.saveViewPref(
                                                session.scope,
                                                "lib_albums_" + category.name,
                                                updated,
                                            )
                                        },
                                        onAlbumClick = onAlbumClick,
                                    )
                                    else -> ArtistListView(
                                        session = session,
                                        artists = currentStarred.artists,
                                        pref = artistPref,
                                        onPrefChange = { updated ->
                                            artistPref = updated
                                            prefs.saveViewPref(
                                                session.scope,
                                                "lib_artists_" + category.name,
                                                updated,
                                            )
                                        },
                                        onArtistClick = onArtistClick,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Tracks of one genre (`getSongsByGenre`), reused by search/home. */
@Composable
fun GenreTracksContent(
    session: Session,
    prefs: LibraryPrefs,
    genre: String,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean,
    actions: TrackListActions,
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    var tracks by remember(session, genre) {
        mutableStateOf<List<Track>?>(null)
    }
    var error by remember(session, genre) { mutableStateOf<String?>(null) }
    var pref by remember(session, genre) {
        mutableStateOf(
            prefs.viewPref(session.scope, "genre_tracks", SortKeys.TITLE),
        )
    }
    LaunchedEffect(session, genre) {
        val result = session.client.getSongsByGenre(
            session.server, session.credentials, genre, count = 500,
        )
        when (result) {
            is NavidromeResult.Success -> tracks = result.value
            is NavidromeResult.Failure -> error = result.message
        }
    }
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBackButton(onBack)
            Text(
                text = genre,
                style = MaterialTheme.typography.titleMedium,
            )
        }
        error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            val currentTracks = tracks
            when {
                currentTracks == null && error == null -> LoadingBox()
                currentTracks.isNullOrEmpty() -> MessageBox(
                    stringResource(R.string.common_no_tracks),
                )
                else -> TrackListView(
                    session = session,
                    tracks = currentTracks,
                    pref = pref,
                    onPrefChange = { updated ->
                        pref = updated
                        prefs.saveViewPref(
                            session.scope, "genre_tracks", updated,
                        )
                    },
                    currentTrackId = currentTrackId,
                    isDownloaded = isDownloaded,
                    onPlayTracks = onPlayTracks,
                    onTrackMenu = onTrackMenu,
                    onDownloadTracks = actions.onDownloadTracks,
                    onAddToPlaylistTracks = actions.onAddToPlaylistTracks,
                    onFavoriteTracks = actions.onFavoriteTracks,
                    onPlayNextTracks = actions.onPlayNextTracks,
                    onPlayLastTracks = actions.onPlayLastTracks,
                )
            }
        }
    }
}

/** Search filter tabs (spec UI-10). */
enum class SearchFilter(
    @androidx.annotation.StringRes val titleRes: Int,
) {
    ALL(R.string.search_filter_all),
    TRACKS(R.string.search_tracks),
    ARTISTS(R.string.library_artists),
    ALBUMS(R.string.library_albums),
    PLAYLISTS(R.string.search_filter_playlists),
    GENRES(R.string.search_filter_genres),
}

/**
 * Search state hoisted to the app root so leaving and returning
 * to the search tab keeps the query and results (spec UI-10).
 */
class SearchUiState {
    var query by mutableStateOf("")
    var filter by mutableStateOf(SearchFilter.ALL)
    var results by mutableStateOf<SearchResults?>(null)
    var playlists by mutableStateOf<List<Playlist>>(emptyList())
    var genres by mutableStateOf<List<Genre>>(emptyList())
    var loading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var broadCandidates by mutableStateOf<SearchResults?>(null)
}

/**
 * Integrated search (spec section 7 / UI-10): 300 ms debounce,
 * stale responses discarded by effect cancellation, filter tabs,
 * recent searches with opt-out, top result, and local 초성 /
 * spacing-insensitive matching merged over server results.
 * Lyrics search is excluded by spec.
 */
@Composable
fun SearchScreen(
    session: Session,
    prefs: LibraryPrefs,
    state: SearchUiState,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean = { false },
    actions: TrackListActions,
    onArtistClick: (Artist) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onGenreClick: (String) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    val focusRequester = remember { FocusRequester() }
    val searchContext = LocalContext.current
    val keyboard = LocalSoftwareKeyboardController.current
    val listState = rememberLazyListState()
    var recent by remember(session) {
        mutableStateOf(prefs.recentSearches(session.scope))
    }
    var recentEnabled by remember {
        mutableStateOf(prefs.recentSearchEnabled)
    }
    var recentAlbums by remember(session) {
        mutableStateOf<List<Album>>(emptyList())
    }
    var randomArtists by remember(session) {
        mutableStateOf<List<Artist>>(emptyList())
    }
    var trackPref by remember(session) {
        mutableStateOf(
            prefs.viewPref(session.scope, "search_tracks", SortKeys.TITLE),
        )
    }
    var albumPref by remember(session) {
        mutableStateOf(
            prefs.viewPref(session.scope, "search_albums", SortKeys.NAME),
        )
    }
    var artistPref by remember(session) {
        mutableStateOf(
            prefs.viewPref(session.scope, "search_artists", SortKeys.NAME),
        )
    }

    LaunchedEffect(Unit) {
        if (state.query.isEmpty()) {
            try {
                focusRequester.requestFocus()
            } catch (e: Exception) {
                // Focus is best-effort (e.g. TV without keyboard).
            }
        }
    }
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }.collect { scrolling ->
            if (scrolling) keyboard?.hide()
        }
    }
    LaunchedEffect(session) {
        val playlistResult = session.client.getPlaylists(
            session.server, session.credentials,
        )
        if (playlistResult is NavidromeResult.Success) {
            state.playlists = playlistResult.value
        }
        val genreResult = session.client.getGenres(
            session.server, session.credentials,
        )
        if (genreResult is NavidromeResult.Success) {
            state.genres = genreResult.value
        }
        val recentResult = session.client.getAlbumList(
            session.server, session.credentials,
            AlbumListType.RECENT, size = 10,
        )
        if (recentResult is NavidromeResult.Success) {
            recentAlbums = recentResult.value
        }
        val artistResult = session.client.getArtists(
            session.server, session.credentials,
        )
        if (artistResult is NavidromeResult.Success) {
            randomArtists = artistResult.value.shuffled().take(12)
        }
    }

    LaunchedEffect(session, state.query, state.filter) {
        val trimmed = state.query.trim()
        if (trimmed.isEmpty()) {
            state.results = null
            state.loading = false
            state.error = null
            return@LaunchedEffect
        }
        delay(300L)
        state.loading = true
        val (artistCount, albumCount, songCount) = when (state.filter) {
            SearchFilter.TRACKS -> Triple(0, 0, 200)
            SearchFilter.ARTISTS -> Triple(100, 0, 0)
            SearchFilter.ALBUMS -> Triple(0, 100, 0)
            else -> Triple(20, 20, 50)
        }
        val serverResult = session.client.search(
            session.server, session.credentials, trimmed,
            artistCount = artistCount,
            albumCount = albumCount,
            songCount = songCount,
        )
        when (serverResult) {
            is NavidromeResult.Failure -> {
                state.error = serverResult.message
                state.loading = false
            }
            is NavidromeResult.Success -> {
                var merged = serverResult.value
                val serverEmpty = merged.artists.isEmpty() &&
                    merged.albums.isEmpty() && merged.tracks.isEmpty()
                if (queryNeedsLocalFilter(trimmed) || serverEmpty) {
                    // 초성 / spacing variants: search the whole
                    // local library index first (spec 9.5), which
                    // removes the old bounded-candidate ceiling.
                    val local = withContext(Dispatchers.IO) {
                        val store = LibrarySyncStore(searchContext)
                        if (store.hasData(session.scope)) {
                            SearchResults(
                                artists = store.searchArtists(
                                    session.scope, trimmed,
                                ),
                                albums = store.searchAlbums(
                                    session.scope, trimmed,
                                ),
                                tracks = store.searchTracks(
                                    session.scope, trimmed,
                                ),
                            )
                        } else {
                            null
                        }
                    }
                    if (local != null) {
                        merged = SearchResults(
                            artists = (merged.artists + local.artists)
                                .distinctBy { it.id },
                            albums = (merged.albums + local.albums)
                                .distinctBy { it.id },
                            tracks = (merged.tracks + local.tracks)
                                .distinctBy { it.id },
                        )
                    }
                    // Without a local index, filter a broad
                    // candidate set locally (bounded, cached).
                    val broad = if (local != null) {
                        null
                    } else {
                        state.broadCandidates ?: run {
                        val broadResult = session.client.search(
                            session.server, session.credentials, "",
                            artistCount = 200, albumCount = 200,
                            songCount = 500,
                        )
                        (broadResult as? NavidromeResult.Success)
                            ?.value?.also { state.broadCandidates = it }
                        }
                    }
                    if (broad != null) {
                        val localTracks = broad.tracks.filter { track ->
                            matchesSearchQuery(
                                trimmed,
                                listOfNotNull(
                                    track.title, track.artist, track.album,
                                ).joinToString(" "),
                            )
                        }
                        val localAlbums = broad.albums.filter { album ->
                            matchesSearchQuery(
                                trimmed,
                                listOfNotNull(album.name, album.artist)
                                    .joinToString(" "),
                            )
                        }
                        val localArtists = broad.artists.filter { artist ->
                            matchesSearchQuery(trimmed, artist.name)
                        }
                        merged = SearchResults(
                            artists = (merged.artists + localArtists)
                                .distinctBy { it.id },
                            albums = (merged.albums + localAlbums)
                                .distinctBy { it.id },
                            tracks = (merged.tracks + localTracks)
                                .distinctBy { it.id },
                        )
                    }
                }
                state.results = merged
                state.error = null
                state.loading = false
                val hasResults = merged.tracks.isNotEmpty() ||
                    merged.albums.isNotEmpty() ||
                    merged.artists.isNotEmpty()
                if (trimmed.length >= 2 && hasResults) {
                    prefs.addRecentSearch(session.scope, trimmed)
                    recent = prefs.recentSearches(session.scope)
                }
            }
        }
    }

    val trimmedQuery = state.query.trim()
    val matchedPlaylists = remember(state.playlists, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            state.playlists.filter { playlist ->
                matchesSearchQuery(
                    trimmedQuery,
                    listOfNotNull(playlist.name, playlist.owner)
                        .joinToString(" "),
                )
            }
        }
    }
    val matchedGenres = remember(state.genres, trimmedQuery) {
        if (trimmedQuery.isEmpty()) {
            emptyList()
        } else {
            state.genres.filter {
                matchesSearchQuery(trimmedQuery, it.name)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        MusicSearchField(state.query, { state.query = it }, R.string.search_label,
            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
                .focusRequester(focusRequester), hint = R.string.search_placeholder)
        ScrollableActions(8.dp) {
            SearchFilter.entries.forEach { filter ->
                if (state.filter == filter) {
                    Button(onClick = { state.filter = filter }) {
                        Text(stringResource(filter.titleRes))
                    }
                } else {
                    TextButton(onClick = { state.filter = filter }) {
                        Text(stringResource(filter.titleRes))
                    }
                }
            }
        }
        Box(modifier = Modifier.weight(1f)) {
            when {
                trimmedQuery.isEmpty() -> SearchHomeContent(
                    session = session,
                    recent = recent,
                    recentEnabled = recentEnabled,
                    onRecentEnabledChange = { enabled ->
                        recentEnabled = enabled
                        prefs.recentSearchEnabled = enabled
                    },
                    onRecentClick = { state.query = it },
                    onRecentDelete = { query ->
                        prefs.removeRecentSearch(session.scope, query)
                        recent = prefs.recentSearches(session.scope)
                    },
                    onRecentClear = {
                        prefs.clearRecentSearches(session.scope)
                        recent = emptyList()
                    },
                    recentAlbums = recentAlbums,
                    genres = state.genres,
                    randomArtists = randomArtists,
                    onAlbumClick = onAlbumClick,
                    onArtistClick = onArtistClick,
                    onGenreClick = onGenreClick,
                )
                state.loading && state.results == null -> LoadingBox()
                state.error != null && state.results == null ->
                    MessageBox(state.error ?: "")
                else -> {
                    val results = state.results ?: SearchResults()
                    val nothing = results.artists.isEmpty() &&
                        results.albums.isEmpty() &&
                        results.tracks.isEmpty() &&
                        matchedPlaylists.isEmpty() &&
                        matchedGenres.isEmpty()
                    if (nothing) {
                        MessageBox(
                            stringResource(R.string.search_no_results),
                        )
                    } else {
                        when (state.filter) {
                            SearchFilter.ALL -> SearchAllContent(
                                session = session,
                                listState = listState,
                                results = results,
                                playlists = matchedPlaylists,
                                genres = matchedGenres,
                                currentTrackId = currentTrackId,
                                isDownloaded = isDownloaded,
                                onArtistClick = onArtistClick,
                                onAlbumClick = onAlbumClick,
                                onPlaylistClick = onPlaylistClick,
                                onGenreClick = onGenreClick,
                                onPlayTracks = onPlayTracks,
                                onTrackMenu = onTrackMenu,
                                onViewAll = { state.filter = it },
                            )
                            SearchFilter.TRACKS -> TrackListView(
                                session = session,
                                tracks = results.tracks,
                                pref = trackPref,
                                onPrefChange = { updated ->
                                    trackPref = updated
                                    prefs.saveViewPref(
                                        session.scope, "search_tracks",
                                        updated,
                                    )
                                },
                                currentTrackId = currentTrackId,
                                isDownloaded = isDownloaded,
                                onPlayTracks = onPlayTracks,
                                onTrackMenu = onTrackMenu,
                                onDownloadTracks = actions.onDownloadTracks,
                                onAddToPlaylistTracks =
                                    actions.onAddToPlaylistTracks,
                                onFavoriteTracks = actions.onFavoriteTracks,
                                onPlayNextTracks = actions.onPlayNextTracks,
                                onPlayLastTracks = actions.onPlayLastTracks,
                            )
                            SearchFilter.ARTISTS -> ArtistListView(
                                session = session,
                                artists = results.artists,
                                pref = artistPref,
                                onPrefChange = { updated ->
                                    artistPref = updated
                                    prefs.saveViewPref(
                                        session.scope, "search_artists",
                                        updated,
                                    )
                                },
                                onArtistClick = onArtistClick,
                            )
                            SearchFilter.ALBUMS -> AlbumListView(
                                session = session,
                                albums = results.albums,
                                pref = albumPref,
                                onPrefChange = { updated ->
                                    albumPref = updated
                                    prefs.saveViewPref(
                                        session.scope, "search_albums",
                                        updated,
                                    )
                                },
                                onAlbumClick = onAlbumClick,
                            )
                            SearchFilter.PLAYLISTS -> LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(matchedPlaylists, key = { it.id }) {
                                    playlist ->
                                    PlaylistSearchRow(
                                        session = session,
                                        playlist = playlist,
                                        onClick = {
                                            onPlaylistClick(playlist)
                                        },
                                    )
                                }
                            }
                            SearchFilter.GENRES -> LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxSize(),
                            ) {
                                items(matchedGenres, key = { it.name }) {
                                    genre ->
                                    GenreRow(
                                        genre = genre,
                                        onClick = {
                                            onGenreClick(genre.name)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistSearchRow(
    session: Session,
    playlist: Playlist,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverImage(
            coverUrl = session.coverUrl(playlist.coverArtId),
            label = playlist.name,
        )
        Column(modifier = Modifier.padding(start = 12.dp)) {
            Text(
                text = playlist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(
                playlist.owner,
                playlist.songCount?.let {
                    stringResource(R.string.common_song_count, it)
                },
            ).joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

@Composable
private fun GenreRow(genre: Genre, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = genre.name,
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f),
        )
        genre.songCount?.let { count ->
            Text(
                text = stringResource(R.string.common_song_count, count),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun SearchHomeContent(
    session: Session,
    recent: List<String>,
    recentEnabled: Boolean,
    onRecentEnabledChange: (Boolean) -> Unit,
    onRecentClick: (String) -> Unit,
    onRecentDelete: (String) -> Unit,
    onRecentClear: () -> Unit,
    recentAlbums: List<Album>,
    genres: List<Genre>,
    randomArtists: List<Artist>,
    onAlbumClick: (Album) -> Unit,
    onArtistClick: (Artist) -> Unit,
    onGenreClick: (String) -> Unit,
) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item(key = "recent-header") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.search_recent),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                if (recent.isNotEmpty()) {
                    TextButton(onClick = onRecentClear) {
                        Text(stringResource(R.string.search_recent_clear))
                    }
                }
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.search_recent_save),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = recentEnabled,
                    onCheckedChange = onRecentEnabledChange,
                )
            }
        }
        items(recent, key = { "recent-" + it }) { query ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onRecentClick(query) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = query,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                val deleteLabel =
                    stringResource(R.string.a11y_recent_delete)
                TextButton(onClick = { onRecentDelete(query) }) {
                    Text("✕")
                }
            }
        }
        if (recentAlbums.isNotEmpty()) {
            item(key = "recent-played-title") {
                SectionTitle(stringResource(R.string.search_recent_played))
            }
            items(recentAlbums, key = { "recent-album-" + it.id }) { album ->
                AlbumRow(
                    album = album,
                    coverUrl = session.coverUrl(album.coverArtId),
                    onClick = { onAlbumClick(album) },
                )
            }
        }
        if (genres.isNotEmpty()) {
            item(key = "search-genres-title") {
                SectionTitle(stringResource(R.string.search_genres))
            }
            item(key = "search-genres") {
                ScrollableActions(16.dp) {
                    genres.forEach { genre ->
                        TextButton(onClick = { onGenreClick(genre.name) }) {
                            Text(genre.name)
                        }
                    }
                }
            }
        }
        if (randomArtists.isNotEmpty()) {
            item(key = "random-artists-title") {
                SectionTitle(
                    stringResource(R.string.search_random_artists),
                )
            }
            items(randomArtists, key = { "random-artist-" + it.id }) {
                artist ->
                ArtistRow(
                    artist = artist,
                    coverUrl = session.coverUrl(artist.coverArtId),
                    onClick = { onArtistClick(artist) },
                )
            }
        }
    }
}

@Composable
private fun SearchAllContent(
    session: Session,
    listState: androidx.compose.foundation.lazy.LazyListState,
    results: SearchResults,
    playlists: List<Playlist>,
    genres: List<Genre>,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean,
    onArtistClick: (Artist) -> Unit,
    onAlbumClick: (Album) -> Unit,
    onPlaylistClick: (Playlist) -> Unit,
    onGenreClick: (String) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
    onViewAll: (SearchFilter) -> Unit,
) {
    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        // Top result (spec UI-10): artist first, then album, then track.
        val topArtist = results.artists.firstOrNull()
        val topAlbum = results.albums.firstOrNull()
        val topTrack = results.tracks.firstOrNull()
        if (topArtist != null || topAlbum != null || topTrack != null) {
            item(key = "top-title") {
                SectionTitle(stringResource(R.string.search_top_result))
            }
            item(key = "top-card") {
                when {
                    topArtist != null -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onArtistClick(topArtist) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverImage(
                            coverUrl = session.coverUrl(
                                topArtist.coverArtId, sizePx = 300,
                            ),
                            label = topArtist.name,
                            size = 96.dp,
                        )
                        Column(modifier = Modifier.padding(start = 16.dp)) {
                            Text(
                                text = topArtist.name,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = stringResource(
                                    R.string.library_artists,
                                ),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    topAlbum != null -> Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onAlbumClick(topAlbum) }
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverImage(
                            coverUrl = session.coverUrl(
                                topAlbum.coverArtId, sizePx = 300,
                            ),
                            label = topAlbum.name,
                            size = 96.dp,
                        )
                        Column(modifier = Modifier.padding(start = 16.dp)) {
                            Text(
                                text = topAlbum.name,
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                text = listOfNotNull(
                                    topAlbum.artist,
                                    stringResource(R.string.library_albums),
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                    topTrack != null -> TrackRow(
                        track = topTrack,
                        isCurrent = topTrack.id == currentTrackId,
                        coverUrl = session.coverUrl(topTrack.coverArtId),
                        onClick = { onPlayTracks(results.tracks, 0) },
                        menuActions = onTrackMenu(topTrack),
                        isDownloaded = isDownloaded(topTrack),
                    )
                }
            }
        }
        if (results.tracks.isNotEmpty()) {
            item(key = "tracks-title") {
                SearchSectionHeader(
                    title = stringResource(R.string.search_tracks),
                    onViewAll = { onViewAll(SearchFilter.TRACKS) },
                )
            }
            itemsIndexed(
                results.tracks.take(5),
                key = { _, track -> "track-" + track.id },
            ) { index, track ->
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
        if (results.artists.isNotEmpty()) {
            item(key = "artists-title") {
                SearchSectionHeader(
                    title = stringResource(R.string.library_artists),
                    onViewAll = { onViewAll(SearchFilter.ARTISTS) },
                )
            }
            item(key = "artists-row") {
                LazyRow(
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    items(results.artists, key = { it.id }) { artist ->
                        ArtistGridCell(
                            artist = artist,
                            coverUrl = session.coverUrl(artist.coverArtId),
                            onClick = { onArtistClick(artist) },
                        )
                    }
                }
            }
        }
        if (results.albums.isNotEmpty()) {
            item(key = "albums-title") {
                SearchSectionHeader(
                    title = stringResource(R.string.library_albums),
                    onViewAll = { onViewAll(SearchFilter.ALBUMS) },
                )
            }
            item(key = "albums-row") {
                LazyRow(
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) {
                    items(results.albums, key = { it.id }) { album ->
                        AlbumGridCell(
                            album = album,
                            coverUrl = session.coverUrl(album.coverArtId),
                            onClick = { onAlbumClick(album) },
                        )
                    }
                }
            }
        }
        if (playlists.isNotEmpty()) {
            item(key = "playlists-title") {
                SearchSectionHeader(
                    title = stringResource(R.string.search_playlists),
                    onViewAll = { onViewAll(SearchFilter.PLAYLISTS) },
                )
            }
            items(playlists.take(5), key = { "pl-" + it.id }) { playlist ->
                PlaylistSearchRow(
                    session = session,
                    playlist = playlist,
                    onClick = { onPlaylistClick(playlist) },
                )
            }
        }
        if (genres.isNotEmpty()) {
            item(key = "genres-title") {
                SearchSectionHeader(
                    title = stringResource(R.string.search_genres),
                    onViewAll = { onViewAll(SearchFilter.GENRES) },
                )
            }
            items(genres, key = { "genre-" + it.name }) { genre ->
                GenreRow(
                    genre = genre,
                    onClick = { onGenreClick(genre.name) },
                )
            }
        }
    }
}

@Composable
private fun SearchSectionHeader(title: String, onViewAll: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onViewAll) {
            Text(stringResource(R.string.common_view_all))
        }
    }
}

/**
 * Album detail (spec UI-06): cover header that collapses to a
 * small image + title while scrolling (restored at the top),
 * artist/year/genre, favorite and rating,
 * play/shuffle/download/share, disc-grouped tracks with
 * multi-select. Play/shuffle/download stay available collapsed.
 */
@Composable
fun AlbumDetailScreen(
    session: Session,
    prefs: LibraryPrefs,
    album: Album,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean = { false },
    actions: TrackListActions,
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
    onDownloadAll: (List<Track>) -> Unit = {},
) {
    var state by remember(session, album.id) {
        mutableStateOf<LoadState<AlbumDetail>>(LoadState.Loading)
    }
    var pref by remember(session, album.id) {
        mutableStateOf(
            prefs.viewPref(session.scope, "album_tracks", SortKeys.SERVER),
        )
    }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    val scope = rememberCoroutineScope()
    val favoriteContext = LocalContext.current
    val albumListState = rememberLazyListState()
    val header = rememberDetailHeader(album.id, 120.dp)
    val ratingSavedTemplate = stringResource(R.string.rating_saved, 0)
    val ratingCleared = stringResource(R.string.rating_cleared)

    LaunchedEffect(session, album.id) {
        state = when (
            val result = session.client.getAlbum(
                session.server, session.credentials, album.id,
            )
        ) {
            is NavidromeResult.Success -> LoadState.Ready(result.value)
            is NavidromeResult.Failure -> LoadState.Failed(result.message)
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PlayerBackButton(onBack)
        when (val current = state) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Failed -> MessageBox(current.message)
            is LoadState.Ready -> {
                val detail = current.value
                val displayed = sortTracks(detail.tracks, pref)
                val selectedTracks = displayed.filter {
                    it.id in selectedIds
                }
                Row(
                    modifier = Modifier.padding(
                        horizontal = 16.dp, vertical = 8.dp,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CoverImage(
                        coverUrl = session.coverUrl(
                            detail.album.coverArtId, sizePx = 600,
                        ),
                        label = detail.album.name,
                        size = header.artwork,
                    )
                    Column(modifier = Modifier.padding(start = 16.dp)) {
                        Text(
                            text = detail.album.name,
                            style = header.titleStyle(),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val subtitle = listOfNotNull(
                            detail.album.artist,
                            detail.album.year?.toString(),
                            detail.album.genre,
                        ).joinToString(" · ")
                        if (subtitle.isNotEmpty()) {
                            header.Secondary {
                                Text(subtitle, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                        val totalSeconds = remember(detail.tracks) {
                            detail.tracks.sumOf { it.durationSeconds ?: 0L }
                        }
                        Text(
                            text = stringResource(
                                R.string.common_song_count,
                                detail.tracks.size,
                            ) + " · " + formatDuration(totalSeconds),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        header.Secondary {
                        RatingStars(
                            rating = detail.album.rating,
                            onRate = { rating ->
                                scope.launch {
                                    val result =
                                        session.client.setRating(
                                            session.server,
                                            session.credentials,
                                            detail.album.id, rating,
                                        )
                                    when (result) {
                                        is NavidromeResult.Success -> {
                                            state = LoadState.Ready(
                                                detail.copy(
                                                    album = detail.album
                                                        .copy(
                                                            rating = rating
                                                                .takeIf {
                                                                    it > 0
                                                                },
                                                        ),
                                                ),
                                            )
                                            actions.onNotice(
                                                if (rating > 0) {
                                                    ratingSavedTemplate
                                                        .replaceFirst(
                                                            "0",
                                                            rating.toString(),
                                                        )
                                                } else {
                                                    ratingCleared
                                                },
                                            )
                                        }
                                        is NavidromeResult.Failure ->
                                            actions.onNotice(
                                                result.message,
                                            )
                                    }
                                }
                            },
                        )
                        }
                    }
                }
                ScrollableActions(16.dp, 4.dp) {
                    Button(
                        onClick = { onPlayTracks(displayed, 0) },
                        enabled = displayed.isNotEmpty(),
                    ) {
                        Glyph(Mark.Play, size = 18.dp)
                        Text(stringResource(R.string.common_play_all), Modifier.padding(start = 6.dp))
                    }
                    TextButton(
                        onClick = {
                            val target = !detail.album.starred
                            scope.launch {
                                val result =
                                    session.client.setAlbumStarred(
                                        session.server,
                                        session.credentials,
                                        detail.album.id, target,
                                    )
                                if (result is NavidromeResult.Success) {
                                    session.favoritesRevision++
                                    actions.onNotice(favoriteContext.getString(
                                        if (target) R.string.status_star_added else R.string.status_star_removed
                                    ))
                                    state = LoadState.Ready(
                                        detail.copy(
                                            album = detail.album.copy(
                                                starred = target,
                                            ),
                                        ),
                                    )
                                } else if (
                                    result is NavidromeResult.Failure
                                ) {
                                    actions.onNotice(result.message)
                                }
                            }
                        },
                    ) {
                        Glyph(Mark.Heart, color = if (detail.album.starred) {
                            MaterialTheme.colorScheme.primary
                        } else MaterialTheme.colorScheme.onSurface, solid = detail.album.starred)
                        Text(stringResource(R.string.library_favorites), Modifier.padding(start = 4.dp))
                    }
                    TextButton(
                        onClick = { actions.onShufflePlay(displayed) },
                        enabled = displayed.isNotEmpty(),
                    ) { Glyph(Mark.Shuffle, stringResource(R.string.common_shuffle_play)) }
                    TextButton(
                        onClick = { onDownloadAll(detail.tracks) },
                        enabled = detail.tracks.isNotEmpty(),
                    ) { Glyph(Mark.Download, stringResource(R.string.album_download)) }
                    TextButton(
                        onClick = {
                            actions.onAddToPlaylistTracks(detail.tracks)
                        },
                        enabled = detail.tracks.isNotEmpty(),
                    ) {
                        Text(
                            stringResource(
                                R.string.album_add_to_playlist,
                            ),
                        )
                    }
                    TextButton(
                        onClick = {
                            actions.onShare(
                                ShareRequest(
                                    ids = listOf(detail.album.id),
                                    label = detail.album.name,
                                    fallbackIds =
                                        detail.tracks.map { it.id },
                                ),
                            )
                        },
                    ) { Text(stringResource(R.string.common_share)) }
                    TextButton(
                        onClick = {
                            selectionMode = !selectionMode
                            if (!selectionMode) {
                                selectedIds = emptySet()
                            }
                        },
                    ) { Text(stringResource(R.string.common_select)) }
                }
                SortControls(
                    options = listOf(
                        SortKeys.SERVER, SortKeys.TITLE,
                        SortKeys.ARTIST, SortKeys.PLAY_COUNT,
                        SortKeys.RATING,
                    ),
                    pref = pref,
                    onPrefChange = { updated ->
                        pref = updated
                        prefs.saveViewPref(
                            session.scope, "album_tracks", updated,
                        )
                    },
                    showDownloadedOnly = true,
                )
                if (selectionMode) {
                    MultiSelectBar(
                        selectedCount = selectedTracks.size,
                        allSelected = displayed.isNotEmpty() &&
                            selectedIds.containsAll(
                                displayed.map { it.id },
                            ),
                        onToggleAll = {
                            selectedIds = if (
                                selectedIds.containsAll(
                                    displayed.map { it.id },
                                )
                            ) {
                                emptySet()
                            } else {
                                displayed.map { it.id }.toSet()
                            }
                        },
                        onDownload = {
                            actions.onDownloadTracks(selectedTracks)
                        },
                        onAddToPlaylist = {
                            actions.onAddToPlaylistTracks(selectedTracks)
                        },
                        onFavorite = {
                            actions.onFavoriteTracks(selectedTracks)
                        },
                        onPlayNext = {
                            actions.onPlayNextTracks(selectedTracks)
                        },
                        onPlayLast = {
                            actions.onPlayLastTracks(selectedTracks)
                        },
                        onDone = {
                            selectionMode = false
                            selectedIds = emptySet()
                        },
                    )
                }
                val visibleTracks = if (pref.downloadedOnly) {
                    displayed.filter { isDownloaded(it) }
                } else {
                    displayed
                }
                if (visibleTracks.isEmpty()) {
                    MessageBox(stringResource(R.string.common_no_tracks))
                } else {
                    val discNumbers = visibleTracks
                        .mapNotNull { it.discNumber }.distinct()
                    LazyColumn(
                        state = albumListState,
                        modifier = Modifier.fillMaxSize().nestedScroll(header),
                    ) {
                        var lastDisc: Int? = null
                        visibleTracks.forEachIndexed { index, track ->
                            if (pref.sort == SortKeys.SERVER &&
                                discNumbers.size > 1 &&
                                track.discNumber != lastDisc
                            ) {
                                lastDisc = track.discNumber
                                item(key = "disc-" + track.discNumber) {
                                    SectionTitle(
                                        stringResource(
                                            R.string.details_disc_track,
                                            track.discNumber ?: 1, 0,
                                        ).substringBefore("·").trim(),
                                    )
                                }
                            }
                            item(key = "$index-${track.id}") {
                                TrackRow(
                                    track = track,
                                    isCurrent =
                                        track.id == currentTrackId,
                                    coverUrl = session.coverUrl(
                                        track.coverArtId,
                                    ),
                                    onClick = {
                                        onPlayTracks(visibleTracks, index)
                                    },
                                    menuActions = onTrackMenu(track).copy(
                                        onSelect = {
                                            selectionMode = true
                                            selectedIds =
                                                selectedIds + track.id
                                        },
                                    ),
                                    isDownloaded = isDownloaded(track),
                                    selectionMode = selectionMode,
                                    selected = track.id in selectedIds,
                                    onToggleSelect = {
                                        selectedIds =
                                            if (track.id in selectedIds) {
                                                selectedIds - track.id
                                            } else {
                                                selectedIds + track.id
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
}

/**
 * Artist detail (spec UI-08): image/name, counts, play/shuffle,
 * favorite and rating, top 5, albums by year, singles/EPs,
 * participating albums, all tracks, similar artists, biography.
 * Empty sections are hidden; no artist bulk-download button.
 */
@Composable
fun ArtistDetailScreen(
    session: Session,
    artist: Artist,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean = { false },
    actions: TrackListActions,
    onBack: () -> Unit,
    onAlbumClick: (Album) -> Unit,
    onArtistClick: (Artist) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    var state by remember(session, artist.id) {
        mutableStateOf<LoadState<ArtistDetail>>(LoadState.Loading)
    }
    var topTracks by remember(session, artist.id) {
        mutableStateOf<List<Track>>(emptyList())
    }
    var info by remember(session, artist.id) {
        mutableStateOf<ArtistInfo?>(null)
    }
    var participating by remember(session, artist.id) {
        mutableStateOf<List<Album>>(emptyList())
    }
    var allTracks by remember(session, artist.id) {
        mutableStateOf<List<Track>?>(null)
    }
    var artistState by remember(session, artist.id) {
        mutableStateOf(artist)
    }
    val scope = rememberCoroutineScope()
    val favoriteContext = LocalContext.current

    LaunchedEffect(session, artist.id) {
        val detailResult = session.client.getArtist(
            session.server, session.credentials, artist.id,
        )
        state = when (detailResult) {
            is NavidromeResult.Success -> {
                artistState = detailResult.value.artist
                LoadState.Ready(detailResult.value)
            }
            is NavidromeResult.Failure ->
                LoadState.Failed(detailResult.message)
        }
        val topResult = session.client.getTopSongs(
            session.server, session.credentials, artist.name, count = 5,
        )
        if (topResult is NavidromeResult.Success) {
            topTracks = topResult.value
        }
        val infoResult = session.client.getArtistInfo(
            session.server, session.credentials, artist.id,
        )
        if (infoResult is NavidromeResult.Success) {
            info = infoResult.value
        }
        val searchResult = session.client.search(
            session.server, session.credentials, artist.name,
            artistCount = 0, albumCount = 50, songCount = 0,
        )
        if (searchResult is NavidromeResult.Success) {
            val ownAlbumIds = (detailResult as? NavidromeResult.Success)
                ?.value?.albums?.map { it.id }?.toSet() ?: emptySet()
            participating = searchResult.value.albums.filter { album ->
                album.id !in ownAlbumIds && album.artistId != artist.id
            }
        }
    }

    val artistContext = LocalContext.current
    fun loadAllTracks(thenPlay: Boolean, shuffle: Boolean) {
        val detail = (state as? LoadState.Ready)?.value ?: return
        scope.launch {
            // Local index first (spec 9.5): no album-count cap.
            val local = withContext(Dispatchers.IO) {
                val store = LibrarySyncStore(artistContext)
                if (store.hasData(session.scope)) {
                    store.tracks(session.scope).filter { track ->
                        track.artistId == artist.id ||
                            track.artist == artist.name ||
                            track.albumArtist == artist.name
                    }
                } else {
                    emptyList()
                }
            }
            if (local.isNotEmpty()) {
                allTracks = local
                if (thenPlay) {
                    if (shuffle) {
                        actions.onShufflePlay(local)
                    } else {
                        onPlayTracks(local, 0)
                    }
                }
                return@launch
            }
            val collected = mutableListOf<Track>()
            for (album in detail.albums) {
                val result = session.client.getAlbum(
                    session.server, session.credentials, album.id,
                )
                if (result is NavidromeResult.Success) {
                    collected += result.value.tracks
                }
            }
            allTracks = collected
            if (thenPlay && collected.isNotEmpty()) {
                if (shuffle) {
                    actions.onShufflePlay(collected)
                } else {
                    onPlayTracks(collected, 0)
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        PlayerBackButton(onBack)
        when (val current = state) {
            is LoadState.Loading -> LoadingBox()
            is LoadState.Failed -> MessageBox(current.message)
            is LoadState.Ready -> {
                val detail = current.value
                val albumsByYear = detail.albums.sortedWith(
                    compareByDescending<Album> { it.year ?: Int.MIN_VALUE }
                        .thenBy { it.name.lowercase() },
                )
                val singles = albumsByYear.filter {
                    (it.songCount ?: Int.MAX_VALUE) in 1..6
                }
                val fullAlbums = albumsByYear.filter {
                    (it.songCount ?: Int.MAX_VALUE) > 6
                }
                val mainAlbums = if (fullAlbums.isEmpty()) {
                    albumsByYear
                } else {
                    fullAlbums
                }
                val totalSongs = detail.albums.sumOf {
                    it.songCount ?: 0
                }
                LazyColumn(modifier = Modifier.fillMaxSize()) {
                    item(key = "artist-header") {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = 16.dp, vertical = 8.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverImage(
                                coverUrl = session.coverUrl(
                                    artistState.coverArtId, sizePx = 600,
                                ),
                                label = artistState.name,
                                size = 120.dp,
                            )
                            Column(
                                modifier = Modifier.padding(start = 16.dp),
                            ) {
                                Text(
                                    text = artistState.name,
                                    style = MaterialTheme
                                        .typography.titleLarge,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.artist_counts,
                                        detail.albums.size, totalSongs,
                                    ),
                                    style = MaterialTheme
                                        .typography.bodyMedium,
                                )
                                RatingStars(
                                    rating = artistState.rating,
                                    onRate = { rating ->
                                        scope.launch {
                                            val result =
                                                session.client.setRating(
                                                    session.server,
                                                    session.credentials,
                                                    artistState.id, rating,
                                                )
                                            if (result is
                                                NavidromeResult.Success
                                            ) {
                                                artistState =
                                                    artistState.copy(
                                                        rating = rating
                                                            .takeIf {
                                                                it > 0
                                                            },
                                                    )
                                                actions.onNotice(if (rating > 0) {
                                                    favoriteContext.getString(R.string.rating_saved, rating)
                                                } else {
                                                    favoriteContext.getString(R.string.rating_cleared)
                                                })
                                            } else if (result is
                                                NavidromeResult.Failure
                                            ) {
                                                actions.onNotice(
                                                    result.message,
                                                )
                                            }
                                        }
                                    },
                                )
                            }
                        }
                        ScrollableActions(16.dp, 4.dp) {
                            Button(
                                onClick = {
                                    loadAllTracks(
                                        thenPlay = true, shuffle = false,
                                    )
                                },
                                enabled = detail.albums.isNotEmpty(),
                            ) {
                                Text(
                                    stringResource(R.string.common_play_all),
                                )
                            }
                            TextButton(
                                onClick = {
                                    loadAllTracks(
                                        thenPlay = true, shuffle = true,
                                    )
                                },
                                enabled = detail.albums.isNotEmpty(),
                            ) {
                                Text(
                                    stringResource(
                                        R.string.common_shuffle_play,
                                    ),
                                )
                            }
                            TextButton(
                                onClick = {
                                    val target = !artistState.starred
                                    scope.launch {
                                        val result =
                                            session.client
                                                .setArtistStarred(
                                                    session.server,
                                                    session.credentials,
                                                    artistState.id, target,
                                                )
                                        if (result is
                                            NavidromeResult.Success
                                        ) {
                                            session.favoritesRevision++
                                            actions.onNotice(favoriteContext.getString(
                                                if (target) R.string.status_star_added else R.string.status_star_removed
                                            ))
                                            artistState =
                                                artistState.copy(
                                                    starred = target,
                                                )
                                        } else if (result is
                                            NavidromeResult.Failure
                                        ) {
                                            actions.onNotice(
                                                result.message,
                                            )
                                        }
                                    }
                                },
                            ) {
                                Text(
                                    (if (artistState.starred) {
                                        "♥ "
                                    } else {
                                        "♡ "
                                    }) + stringResource(
                                        R.string.player_favorite,
                                    ),
                                )
                            }
                        }
                    }
                    if (topTracks.isNotEmpty()) {
                        item(key = "top-title") {
                            SectionTitle(
                                stringResource(R.string.artist_top_tracks),
                            )
                        }
                        itemsIndexed(
                            topTracks,
                            key = { _, track -> "top-" + track.id },
                        ) { index, track ->
                            TrackRow(
                                track = track,
                                isCurrent = track.id == currentTrackId,
                                coverUrl = session.coverUrl(
                                    track.coverArtId,
                                ),
                                onClick = {
                                    onPlayTracks(topTracks, index)
                                },
                                menuActions = onTrackMenu(track),
                                isDownloaded = isDownloaded(track),
                            )
                        }
                    }
                    if (mainAlbums.isNotEmpty()) {
                        item(key = "albums-title") {
                            SectionTitle(
                                stringResource(R.string.library_albums),
                            )
                        }
                        items(mainAlbums, key = { "album-" + it.id }) {
                            album ->
                            AlbumRow(
                                album = album,
                                coverUrl = session.coverUrl(
                                    album.coverArtId,
                                ),
                                onClick = { onAlbumClick(album) },
                            )
                        }
                    }
                    if (singles.isNotEmpty() && fullAlbums.isNotEmpty()) {
                        item(key = "singles-title") {
                            SectionTitle(
                                stringResource(R.string.artist_singles),
                            )
                        }
                        items(singles, key = { "single-" + it.id }) {
                            album ->
                            AlbumRow(
                                album = album,
                                coverUrl = session.coverUrl(
                                    album.coverArtId,
                                ),
                                onClick = { onAlbumClick(album) },
                            )
                        }
                    }
                    if (participating.isNotEmpty()) {
                        item(key = "participating-title") {
                            SectionTitle(
                                stringResource(
                                    R.string.artist_participating,
                                ),
                            )
                        }
                        items(
                            participating,
                            key = { "part-" + it.id },
                        ) { album ->
                            AlbumRow(
                                album = album,
                                coverUrl = session.coverUrl(
                                    album.coverArtId,
                                ),
                                onClick = { onAlbumClick(album) },
                            )
                        }
                    }
                    item(key = "all-tracks-title") {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(
                                    R.string.artist_all_tracks,
                                ),
                                style = MaterialTheme
                                    .typography.titleMedium,
                                modifier = Modifier.weight(1f),
                            )
                            if (allTracks == null) {
                                TextButton(
                                    onClick = {
                                        loadAllTracks(
                                            thenPlay = false,
                                            shuffle = false,
                                        )
                                    },
                                ) {
                                    Text(
                                        stringResource(
                                            R.string.common_view_all,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                    val loadedAll = allTracks
                    if (loadedAll != null) {
                        itemsIndexed(
                            loadedAll,
                            key = { index, track ->
                                "all-$index-${track.id}"
                            },
                        ) { index, track ->
                            TrackRow(
                                track = track,
                                isCurrent = track.id == currentTrackId,
                                coverUrl = session.coverUrl(
                                    track.coverArtId,
                                ),
                                onClick = {
                                    onPlayTracks(loadedAll, index)
                                },
                                menuActions = onTrackMenu(track),
                                isDownloaded = isDownloaded(track),
                            )
                        }
                    }
                    val similar = info?.similarArtists.orEmpty()
                    if (similar.isNotEmpty()) {
                        item(key = "similar-title") {
                            SectionTitle(
                                stringResource(R.string.artist_similar),
                            )
                        }
                        items(similar, key = { "similar-" + it.id }) {
                            similarArtist ->
                            ArtistRow(
                                artist = similarArtist,
                                coverUrl = session.coverUrl(
                                    similarArtist.coverArtId,
                                ),
                                onClick = { onArtistClick(similarArtist) },
                            )
                        }
                    }
                    val biography = info?.biography
                    if (!biography.isNullOrBlank()) {
                        item(key = "about-title") {
                            SectionTitle(
                                stringResource(R.string.artist_about),
                            )
                        }
                        item(key = "about-text") {
                            Text(
                                text = biography
                                    .replace(Regex("<[^>]+>"), "")
                                    .trim(),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(
                                    horizontal = 16.dp, vertical = 8.dp,
                                ),
                            )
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
