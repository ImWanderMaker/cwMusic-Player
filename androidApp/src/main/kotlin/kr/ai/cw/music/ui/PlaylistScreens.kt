package kr.ai.cw.music.ui

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kr.ai.cw.music.R
import kr.ai.cw.music.data.LibraryPrefs
import kr.ai.cw.music.data.matchesSearchQuery
import kr.ai.cw.music.data.titleSortKey
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.PlaylistDetail
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult

private enum class PlaylistTab(
    @androidx.annotation.StringRes val titleRes: Int,
) {
    ALL(R.string.playlists_tab_all),
    MINE(R.string.playlists_tab_mine),
    PUBLIC(R.string.playlists_tab_public),
}

/** Duplicates a playlist including description/public (spec 7). */
private suspend fun duplicatePlaylist(
    session: Session,
    playlist: Playlist,
    copyName: String,
): NavidromeResult<PlaylistDetail> {
    val detail = session.client.getPlaylist(
        session.server, session.credentials, playlist.id,
    )
    if (detail is NavidromeResult.Failure) return detail
    val source = (detail as NavidromeResult.Success).value
    val created = session.client.createPlaylist(
        session.server, session.credentials, copyName,
        songIds = source.tracks.map { it.id },
    )
    if (created is NavidromeResult.Failure) return created
    val newPlaylist = (created as NavidromeResult.Success).value.playlist
    // Carry description and visibility over to the copy.
    session.client.updatePlaylist(
        session.server, session.credentials, newPlaylist.id,
        comment = source.playlist.comment ?: "",
        public = source.playlist.public,
    )
    return session.client.getPlaylist(
        session.server, session.credentials, newPlaylist.id,
    )
}

/**
 * Playlist tab (spec section 7 / UI-09): 전체·내·공개 tabs,
 * search, sorting, list/grid, pinning (device-local), create,
 * edit name/description/public, duplicate, share, cover
 * upload/delete through the Navidrome native API, delete.
 * Every mutation is followed by a server re-query.
 */
@Composable
fun PlaylistsScreen(
    session: Session,
    prefs: LibraryPrefs,
    refreshKey: Int,
    actions: TrackListActions,
    onPlaylistClick: (Playlist) -> Unit,
    onPlayPlaylist: (Playlist, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var playlists by remember(session) {
        mutableStateOf<List<Playlist>?>(null)
    }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    var editTarget by remember { mutableStateOf<Playlist?>(null) }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var coverDeleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var coverTarget by remember { mutableStateOf<Playlist?>(null) }
    var tab by remember { mutableStateOf(PlaylistTab.ALL) }
    var query by remember { mutableStateOf("") }
    var pinned by remember(session) {
        mutableStateOf(prefs.pinnedPlaylistIds(session.scope))
    }
    var pref by remember(session) {
        mutableStateOf(
            prefs.viewPref(session.scope, "playlists", SortKeys.NAME),
        )
    }
    val scope = rememberCoroutineScope()
    val playlistListState = rememberLazyListState()
    val playlistCollapsed =
        playlistListState.firstVisibleItemIndex > 0 ||
            playlistListState.firstVisibleItemScrollOffset > 120
    val coverUpdated = stringResource(R.string.playlists_cover_updated)
    val coverUnconfirmed =
        stringResource(R.string.playlists_cover_unconfirmed)
    val coverDeleted = stringResource(R.string.playlists_cover_deleted)
    val coverTooLarge = stringResource(R.string.playlists_cover_too_large)

    LaunchedEffect(session, reload, refreshKey) {
        when (
            val result = session.client.getPlaylists(
                session.server, session.credentials,
            )
        ) {
            is NavidromeResult.Success -> {
                playlists = result.value
                error = null
            }
            is NavidromeResult.Failure -> error = result.message
        }
    }

    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        val target = coverTarget
        coverTarget = null
        if (uri == null || target == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)
                        ?.use { it.readBytes() }
                } catch (e: Exception) {
                    null
                }
            }
            if (bytes == null) {
                error = coverUnconfirmed
                return@launch
            }
            if (bytes.size > 10 * 1024 * 1024) {
                error = coverTooLarge
                return@launch
            }
            var fileName = "cover.jpg"
            try {
                context.contentResolver.query(
                    uri, null, null, null, null,
                )?.use { cursor ->
                    val index = cursor.getColumnIndex(
                        OpenableColumns.DISPLAY_NAME,
                    )
                    if (index >= 0 && cursor.moveToFirst()) {
                        cursor.getString(index)?.let { fileName = it }
                    }
                }
            } catch (e: Exception) {
                // Keep the default file name.
            }
            val mime = context.contentResolver.getType(uri)
                ?: "image/jpeg"
            val result = session.client.uploadPlaylistImage(
                session.server, session.credentials, target.id,
                imageBytes = bytes,
                fileName = fileName,
                contentType = mime,
            )
            when (result) {
                is NavidromeResult.Failure -> error = result.message
                is NavidromeResult.Success -> {
                    // Verify on the server before claiming success.
                    val check = session.client.getPlaylist(
                        session.server, session.credentials, target.id,
                    )
                    val verified = (check as? NavidromeResult.Success)
                        ?.value?.playlist?.coverArtId != null
                    actions.onMessage(
                        if (verified) coverUpdated else coverUnconfirmed,
                    )
                    reload++
                }
            }
        }
    }

    val username = session.credentials.username
    val displayed = remember(playlists, tab, query, pref, pinned) {
        val all = playlists.orEmpty()
        val tabbed = when (tab) {
            PlaylistTab.ALL -> all
            PlaylistTab.MINE -> all.filter { it.owner == username }
            PlaylistTab.PUBLIC -> all.filter {
                it.public && it.owner != username
            }
        }
        val searched = if (query.isBlank()) {
            tabbed
        } else {
            tabbed.filter { playlist ->
                matchesSearchQuery(
                    query,
                    listOfNotNull(playlist.name, playlist.owner)
                        .joinToString(" "),
                )
            }
        }
        val sorted = when (pref.sort) {
            SortKeys.CREATED -> searched.sortedBy { it.created ?: "" }
            SortKeys.CHANGED -> searched.sortedBy { it.changed ?: "" }
            SortKeys.SONG_COUNT -> searched.sortedByDescending {
                it.songCount ?: -1
            }
            else -> searched.sortedBy { titleSortKey(it.name) }
        }
        val directed = if (pref.ascending) sorted else sorted.reversed()
        // Pinned playlists stay on top (spec UI-09).
        directed.sortedByDescending { it.id in pinned }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.playlists_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { showCreate = true }) {
                    Text(stringResource(R.string.playlists_new))
                }
            }
            Row(
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 8.dp),
            ) {
                PlaylistTab.entries.forEach { entry ->
                    if (tab == entry) {
                        Button(onClick = { tab = entry }) {
                            Text(stringResource(entry.titleRes))
                        }
                    } else {
                        TextButton(onClick = { tab = entry }) {
                            Text(stringResource(entry.titleRes))
                        }
                    }
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = {
                    Text(stringResource(R.string.playlists_search_label))
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp),
            )
            SortControls(
                options = listOf(
                    SortKeys.NAME, SortKeys.CREATED,
                    SortKeys.CHANGED, SortKeys.SONG_COUNT,
                ),
                pref = pref,
                onPrefChange = { updated ->
                    pref = updated
                    prefs.saveViewPref(session.scope, "playlists", updated)
                },
                showGrid = true,
            )
            error?.let { message ->
                Text(
                    text = message,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(
                        horizontal = 16.dp, vertical = 4.dp,
                    ),
                )
            }
            val current = playlists
            when {
                current == null && error == null -> LoadingBox()
                displayed.isEmpty() -> MessageBox(
                    stringResource(R.string.playlists_empty),
                )
                pref.grid -> LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 150.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    gridItems(displayed, key = { it.id }) { playlist ->
                        PlaylistGridCell(
                            session = session,
                            playlist = playlist,
                            pinned = playlist.id in pinned,
                            onClick = { onPlaylistClick(playlist) },
                            menu = playlistMenuCallbacks(
                                playlist = playlist,
                                pinned = playlist.id in pinned,
                                onPlay = {
                                    onPlayPlaylist(playlist, false)
                                },
                                onTogglePin = {
                                    pinned = prefs.togglePinnedPlaylist(
                                        session.scope, playlist.id,
                                    )
                                },
                                onEdit = { editTarget = playlist },
                                onDuplicate = {
                                    scope.launch {
                                        val copyName = context.getString(
                                            R.string.playlists_copy_suffix,
                                            playlist.name,
                                        )
                                        val result = duplicatePlaylist(
                                            session, playlist, copyName,
                                        )
                                        when (result) {
                                            is NavidromeResult.Success -> {
                                                actions.onMessage(
                                                    context.getString(
                                                        R.string
                                                            .playlists_duplicated,
                                                        result.value
                                                            .playlist.name,
                                                    ),
                                                )
                                                reload++
                                            }
                                            is NavidromeResult.Failure ->
                                                error = result.message
                                        }
                                    }
                                },
                                onShare = {
                                    scope.launch {
                                        val detail =
                                            session.client.getPlaylist(
                                                session.server,
                                                session.credentials,
                                                playlist.id,
                                            )
                                        val fallback = (detail as?
                                            NavidromeResult.Success)
                                            ?.value?.tracks
                                            ?.map { it.id }
                                            ?: emptyList()
                                        actions.onShare(
                                            ShareRequest(
                                                ids = listOf(playlist.id),
                                                label = playlist.name,
                                                fallbackIds = fallback,
                                            ),
                                        )
                                    }
                                },
                                onCoverChange = {
                                    coverTarget = playlist
                                    coverPicker.launch("image/*")
                                },
                                onCoverDelete = {
                                    coverDeleteTarget = playlist
                                },
                                onDelete = { deleteTarget = playlist },
                            ),
                        )
                    }
                }
                else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                    items(displayed, key = { it.id }) { playlist ->
                        PlaylistRow(
                            session = session,
                            playlist = playlist,
                            pinned = playlist.id in pinned,
                            onClick = { onPlaylistClick(playlist) },
                            menu = playlistMenuCallbacks(
                                playlist = playlist,
                                pinned = playlist.id in pinned,
                                onPlay = {
                                    onPlayPlaylist(playlist, false)
                                },
                                onTogglePin = {
                                    pinned = prefs.togglePinnedPlaylist(
                                        session.scope, playlist.id,
                                    )
                                },
                                onEdit = { editTarget = playlist },
                                onDuplicate = {
                                    scope.launch {
                                        val copyName = context.getString(
                                            R.string.playlists_copy_suffix,
                                            playlist.name,
                                        )
                                        val result = duplicatePlaylist(
                                            session, playlist, copyName,
                                        )
                                        when (result) {
                                            is NavidromeResult.Success -> {
                                                actions.onMessage(
                                                    context.getString(
                                                        R.string
                                                            .playlists_duplicated,
                                                        result.value
                                                            .playlist.name,
                                                    ),
                                                )
                                                reload++
                                            }
                                            is NavidromeResult.Failure ->
                                                error = result.message
                                        }
                                    }
                                },
                                onShare = {
                                    scope.launch {
                                        val detail =
                                            session.client.getPlaylist(
                                                session.server,
                                                session.credentials,
                                                playlist.id,
                                            )
                                        val fallback = (detail as?
                                            NavidromeResult.Success)
                                            ?.value?.tracks
                                            ?.map { it.id }
                                            ?: emptyList()
                                        actions.onShare(
                                            ShareRequest(
                                                ids = listOf(playlist.id),
                                                label = playlist.name,
                                                fallbackIds = fallback,
                                            ),
                                        )
                                    }
                                },
                                onCoverChange = {
                                    coverTarget = playlist
                                    coverPicker.launch("image/*")
                                },
                                onCoverDelete = {
                                    coverDeleteTarget = playlist
                                },
                                onDelete = { deleteTarget = playlist },
                            ),
                        )
                    }
                }
            }
        }
        Button(
            onClick = { showCreate = true },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(16.dp),
        ) { Text("+") }
    }

    if (showCreate) {
        NameDialog(
            title = stringResource(R.string.playlists_new_title),
            initial = "",
            confirmLabel = stringResource(R.string.playlists_create),
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                showCreate = false
                scope.launch {
                    val result = session.client.createPlaylist(
                        session.server, session.credentials, name,
                    )
                    when (result) {
                        is NavidromeResult.Success -> reload++
                        is NavidromeResult.Failure -> error = result.message
                    }
                }
            },
        )
    }
    editTarget?.let { playlist ->
        PlaylistEditDialog(
            playlist = playlist,
            onDismiss = { editTarget = null },
            onSave = { name, comment, public ->
                editTarget = null
                scope.launch {
                    val result = session.client.updatePlaylist(
                        session.server, session.credentials, playlist.id,
                        name = name, comment = comment, public = public,
                    )
                    when (result) {
                        is NavidromeResult.Success -> reload++
                        is NavidromeResult.Failure -> error = result.message
                    }
                }
            },
        )
    }
    deleteTarget?.let { playlist ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.playlists_delete_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.playlists_delete_confirm, playlist.name,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            val result = session.client.deletePlaylist(
                                session.server, session.credentials,
                                playlist.id,
                            )
                            when (result) {
                                is NavidromeResult.Success -> reload++
                                is NavidromeResult.Failure ->
                                    error = result.message
                            }
                        }
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
    coverDeleteTarget?.let { playlist ->
        AlertDialog(
            onDismissRequest = { coverDeleteTarget = null },
            title = {
                Text(stringResource(R.string.playlists_cover_delete))
            },
            text = {
                Text(
                    stringResource(
                        R.string.playlists_cover_delete_confirm,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        coverDeleteTarget = null
                        scope.launch {
                            val result =
                                session.client.deletePlaylistImage(
                                    session.server, session.credentials,
                                    playlist.id,
                                )
                            when (result) {
                                is NavidromeResult.Success -> {
                                    actions.onMessage(coverDeleted)
                                    reload++
                                }
                                is NavidromeResult.Failure ->
                                    error = result.message
                            }
                        }
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { coverDeleteTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

private class PlaylistMenuCallbacks(
    val pinned: Boolean,
    val readOnly: Boolean,
    val onPlay: () -> Unit,
    val onTogglePin: () -> Unit,
    val onEdit: () -> Unit,
    val onDuplicate: () -> Unit,
    val onShare: () -> Unit,
    val onCoverChange: () -> Unit,
    val onCoverDelete: () -> Unit,
    val onDelete: () -> Unit,
)

private fun playlistMenuCallbacks(
    playlist: Playlist,
    pinned: Boolean,
    onPlay: () -> Unit,
    onTogglePin: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onShare: () -> Unit,
    onCoverChange: () -> Unit,
    onCoverDelete: () -> Unit,
    onDelete: () -> Unit,
): PlaylistMenuCallbacks = PlaylistMenuCallbacks(
    pinned = pinned,
    readOnly = playlist.readOnly,
    onPlay = onPlay,
    onTogglePin = onTogglePin,
    onEdit = onEdit,
    onDuplicate = onDuplicate,
    onShare = onShare,
    onCoverChange = onCoverChange,
    onCoverDelete = onCoverDelete,
    onDelete = onDelete,
)

@Composable
private fun PlaylistMenuButton(menu: PlaylistMenuCallbacks) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val menuLabel = stringResource(R.string.a11y_playlist_menu)
        Text(
            text = "⋮",
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clickable { expanded = true }
                .semantics { contentDescription = menuLabel }
                .padding(12.dp),
        )
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_play)) },
                onClick = { expanded = false; menu.onPlay() },
            )
            DropdownMenuItem(
                text = {
                    Text(
                        stringResource(
                            if (menu.pinned) {
                                R.string.playlists_unpin
                            } else {
                                R.string.playlists_pin
                            },
                        ),
                    )
                },
                onClick = { expanded = false; menu.onTogglePin() },
            )
            if (!menu.readOnly) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.common_edit)) },
                    onClick = { expanded = false; menu.onEdit() },
                )
            }
            DropdownMenuItem(
                text = {
                    Text(stringResource(R.string.playlists_duplicate))
                },
                onClick = { expanded = false; menu.onDuplicate() },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.common_share)) },
                onClick = { expanded = false; menu.onShare() },
            )
            if (!menu.readOnly) {
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                R.string.playlists_cover_change,
                            ),
                        )
                    },
                    onClick = { expanded = false; menu.onCoverChange() },
                )
                DropdownMenuItem(
                    text = {
                        Text(
                            stringResource(
                                R.string.playlists_cover_delete,
                            ),
                        )
                    },
                    onClick = { expanded = false; menu.onCoverDelete() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.common_delete)) },
                    onClick = { expanded = false; menu.onDelete() },
                )
            }
        }
    }
}

@Composable
private fun PlaylistRow(
    session: Session,
    playlist: Playlist,
    pinned: Boolean,
    onClick: () -> Unit,
    menu: PlaylistMenuCallbacks,
) {
    var collageUrls by remember(session, playlist.id, playlist.changed) {
        mutableStateOf<List<String?>>(emptyList())
    }
    LaunchedEffect(session, playlist.id, playlist.changed) {
        if (playlist.coverArtId == null && collageUrls.isEmpty()) {
            val result = session.client.getPlaylist(
                session.server, session.credentials, playlist.id,
            )
            if (result is NavidromeResult.Success) {
                collageUrls = collageCoverArtIds(result.value.tracks)
                    .map { session.coverUrl(it, sizePx = 150) }
            }
        }
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlaylistCoverImage(
            serverCoverUrl = session.coverUrl(playlist.coverArtId),
            collageCoverUrls = collageUrls,
            label = playlist.name,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = 12.dp),
        ) {
            Text(
                text = (if (pinned) "📌 " else "") + playlist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(
                playlist.owner,
                playlist.songCount?.let {
                    stringResource(R.string.common_song_count, it)
                },
                playlist.durationSeconds?.let { formatDuration(it) },
                stringResource(
                    if (playlist.public) {
                        R.string.playlists_public
                    } else {
                        R.string.playlists_private
                    },
                ),
                if (playlist.readOnly) {
                    stringResource(R.string.playlists_readonly)
                } else {
                    null
                },
            ).joinToString(" · ")
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        PlaylistMenuButton(menu)
    }
}

@Composable
private fun PlaylistGridCell(
    session: Session,
    playlist: Playlist,
    pinned: Boolean,
    onClick: () -> Unit,
    menu: PlaylistMenuCallbacks,
) {
    var collageUrls by remember(session, playlist.id, playlist.changed) {
        mutableStateOf<List<String?>>(emptyList())
    }
    LaunchedEffect(session, playlist.id, playlist.changed) {
        if (playlist.coverArtId == null && collageUrls.isEmpty()) {
            val result = session.client.getPlaylist(
                session.server, session.credentials, playlist.id,
            )
            if (result is NavidromeResult.Success) {
                collageUrls = collageCoverArtIds(result.value.tracks)
                    .map { session.coverUrl(it, sizePx = 150) }
            }
        }
    }
    Column(
        modifier = Modifier
            .clickable(onClick = onClick)
            .padding(8.dp),
    ) {
        PlaylistCoverImage(
            serverCoverUrl = session.coverUrl(playlist.coverArtId),
            collageCoverUrls = collageUrls,
            label = playlist.name,
            size = 140.dp,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = (if (pinned) "📌 " else "") + playlist.name,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                playlist.songCount?.let { count ->
                    Text(
                        text = stringResource(
                            R.string.common_song_count, count,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            PlaylistMenuButton(menu)
        }
    }
}

/** Name / description / public editor (spec section 7). */
@Composable
fun PlaylistEditDialog(
    playlist: Playlist,
    onDismiss: () -> Unit,
    onSave: (String, String, Boolean) -> Unit,
) {
    var name by remember(playlist.id) { mutableStateOf(playlist.name) }
    var comment by remember(playlist.id) {
        mutableStateOf(playlist.comment ?: "")
    }
    var public by remember(playlist.id) {
        mutableStateOf(playlist.public)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlists_edit_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = {
                        Text(stringResource(R.string.playlists_name_label))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = comment,
                    onValueChange = { comment = it },
                    label = {
                        Text(
                            stringResource(
                                R.string.playlists_description_label,
                            ),
                        )
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.playlists_public_label,
                        ),
                        modifier = Modifier.weight(1f),
                    )
                    Switch(
                        checked = public,
                        onCheckedChange = { public = it },
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(name.trim(), comment.trim(), public)
                },
                enabled = name.isNotBlank(),
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/**
 * Playlist detail (spec UI-06 / section 7): header with cover,
 * owner, public state and description; play/shuffle/download/
 * share/edit/duplicate/cover actions; add tracks (search,
 * favorites, another playlist, album search); view sorting that
 * never changes server order; drag reorder committed to the
 * server and verified by re-query; multi-select removal.
 */
@Composable
fun PlaylistDetailScreen(
    session: Session,
    prefs: LibraryPrefs,
    playlist: Playlist,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean,
    actions: TrackListActions,
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track, Int, () -> Unit) -> TrackMenuActions,
    onDownloadAll: (List<Track>) -> Unit,
) {
    val context = LocalContext.current
    var detail by remember(session, playlist.id) {
        mutableStateOf<PlaylistDetail?>(null)
    }
    var error by remember(session, playlist.id) {
        mutableStateOf<String?>(null)
    }
    var reload by remember { mutableIntStateOf(0) }
    var showEdit by remember { mutableStateOf(false) }
    var showAddTracks by remember { mutableStateOf(false) }
    var coverDeleteConfirm by remember { mutableStateOf(false) }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIndexes by remember { mutableStateOf<Set<Int>>(emptySet()) }
    var pref by remember(session, playlist.id) {
        mutableStateOf(
            prefs.viewPref(
                session.scope, "playlist_tracks", SortKeys.SERVER,
            ),
        )
    }
    val playlistListState = rememberLazyListState()
    val playlistCollapsed =
        playlistListState.firstVisibleItemIndex > 0 ||
            playlistListState.firstVisibleItemScrollOffset > 120
    // Local order while dragging; committed on drag end.
    var dragOrder by remember(session, playlist.id) {
        mutableStateOf<List<Track>?>(null)
    }
    // Row currently pressed/dragged via its ≡ handle; lifted
    // visually (shadow/scale/highlight) while held.
    var draggingIndex by remember(session, playlist.id) {
        mutableStateOf<Int?>(null)
    }
    // Continuous multi-row drag: target is computed from the
    // index where the drag started plus the accumulated
    // offset (not from the current index, which would
    // double-count), plus edge auto-scroll compensation.
    var dragStartIndex by remember(session, playlist.id) {
        mutableStateOf<Int?>(null)
    }
    var dragScrollCompensation by remember(session, playlist.id) {
        mutableFloatStateOf(0f)
    }
    var autoScrollDir by remember(session, playlist.id) {
        mutableIntStateOf(0)
    }
    var lastDragTotal by remember(session, playlist.id) {
        mutableFloatStateOf(0f)
    }
    var dragRowHeightPx by remember(session, playlist.id) {
        mutableFloatStateOf(180f)
    }
    // Sub-row drag remainder: the dragged row follows the
    // finger between whole-row swaps (same as queue).
    var dragResidualPx by remember(session, playlist.id) {
        mutableFloatStateOf(0f)
    }
    var listRootY by remember(session, playlist.id) {
        mutableFloatStateOf(0f)
    }
    var listHeightPx by remember(session, playlist.id) {
        mutableFloatStateOf(0f)
    }
    val scope = rememberCoroutineScope()
    val coverUpdated = stringResource(R.string.playlists_cover_updated)
    val coverUnconfirmed =
        stringResource(R.string.playlists_cover_unconfirmed)
    val coverDeleted = stringResource(R.string.playlists_cover_deleted)
    val coverTooLarge = stringResource(R.string.playlists_cover_too_large)
    val reorderFailed = stringResource(R.string.playlists_reorder_failed)

    LaunchedEffect(session, playlist.id, reload) {
        when (
            val result = session.client.getPlaylist(
                session.server, session.credentials, playlist.id,
            )
        ) {
            is NavidromeResult.Success -> {
                detail = result.value
                error = null
            }
            is NavidromeResult.Failure -> error = result.message
        }
    }

    val coverPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.GetContent(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                try {
                    context.contentResolver.openInputStream(uri)
                        ?.use { it.readBytes() }
                } catch (e: Exception) {
                    null
                }
            }
            if (bytes == null) {
                error = coverUnconfirmed
                return@launch
            }
            if (bytes.size > 10 * 1024 * 1024) {
                error = coverTooLarge
                return@launch
            }
            var fileName = "cover.jpg"
            try {
                context.contentResolver.query(
                    uri, null, null, null, null,
                )?.use { cursor ->
                    val index = cursor.getColumnIndex(
                        OpenableColumns.DISPLAY_NAME,
                    )
                    if (index >= 0 && cursor.moveToFirst()) {
                        cursor.getString(index)?.let { fileName = it }
                    }
                }
            } catch (e: Exception) {
                // Keep the default file name.
            }
            val mime = context.contentResolver.getType(uri)
                ?: "image/jpeg"
            val result = session.client.uploadPlaylistImage(
                session.server, session.credentials, playlist.id,
                imageBytes = bytes,
                fileName = fileName,
                contentType = mime,
            )
            when (result) {
                is NavidromeResult.Failure -> error = result.message
                is NavidromeResult.Success -> {
                    val check = session.client.getPlaylist(
                        session.server, session.credentials, playlist.id,
                    )
                    val verified = (check as? NavidromeResult.Success)
                        ?.value?.playlist?.coverArtId != null
                    actions.onMessage(
                        if (verified) coverUpdated else coverUnconfirmed,
                    )
                    reload++
                }
            }
        }
    }

    fun commitOrder(newOrder: List<Track>) {
        scope.launch {
            val result = session.client.replacePlaylistTracks(
                session.server, session.credentials, playlist.id,
                songIds = newOrder.map { it.id },
            )
            when (result) {
                is NavidromeResult.Failure -> {
                    error = result.message
                    dragOrder = null
                    reload++
                }
                is NavidromeResult.Success -> {
                    // Verify order, length and duplicates (8.2).
                    val serverIds = result.value.tracks.map { it.id }
                    if (serverIds == newOrder.map { it.id }) {
                        detail = result.value
                    } else {
                        error = reorderFailed
                        reload++
                    }
                    dragOrder = null
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(
            onClick = onBack,
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text(stringResource(R.string.common_back)) }
        error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        val current = detail
        when {
            current == null && error == null -> LoadingBox()
            current == null -> MessageBox(
                stringResource(R.string.playlists_load_failed),
            )
            else -> {
                val serverTracks = dragOrder ?: current.tracks
                val displayed = sortTracks(serverTracks, pref)
                val selectedTracks = displayed.filterIndexed { index, _ ->
                    index in selectedIndexes
                }
                Row(
                    modifier = Modifier.padding(
                        horizontal = 16.dp, vertical = 8.dp,
                    ),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlaylistCoverImage(
                        serverCoverUrl = session.coverUrl(
                            current.playlist.coverArtId, sizePx = 300,
                        ),
                        collageCoverUrls =
                            collageCoverArtIds(current.tracks)
                                .map { session.coverUrl(it, sizePx = 150) },
                        label = current.playlist.name,
                        size = if (playlistCollapsed) 48.dp else 96.dp,
                    )
                    Column(modifier = Modifier.padding(start = 16.dp)) {
                        Text(
                            text = current.playlist.name,
                            style = if (playlistCollapsed) {
                                MaterialTheme.typography.titleMedium
                            } else {
                                MaterialTheme.typography.titleLarge
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val totalSeconds = current.tracks.sumOf {
                            it.durationSeconds ?: 0L
                        }
                        val subtitle = listOfNotNull(
                            current.playlist.owner,
                            stringResource(
                                R.string.common_song_count,
                                current.tracks.size,
                            ),
                            formatDuration(totalSeconds)
                                .takeIf { it.isNotEmpty() },
                            stringResource(
                                if (current.playlist.public) {
                                    R.string.playlists_public
                                } else {
                                    R.string.playlists_private
                                },
                            ),
                            if (current.playlist.readOnly) {
                                stringResource(R.string.playlists_readonly)
                            } else {
                                null
                            },
                        ).joinToString(" · ")
                        Text(
                            text = subtitle,
                            style = MaterialTheme.typography.bodySmall,
                        )
                        val playlistComment = current.playlist.comment
                        if (!playlistComment.isNullOrBlank() &&
                            !playlistCollapsed
                        ) {
                            Text(
                                text = playlistComment,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Button(
                        onClick = { onPlayTracks(displayed, 0) },
                        enabled = displayed.isNotEmpty(),
                    ) { Text(stringResource(R.string.common_play_all)) }
                    TextButton(
                        onClick = { actions.onShufflePlay(displayed) },
                        enabled = displayed.isNotEmpty(),
                    ) { Text(stringResource(R.string.common_shuffle_play)) }
                    TextButton(
                        onClick = { onDownloadAll(current.tracks) },
                        enabled = current.tracks.isNotEmpty(),
                    ) {
                        Text(
                            stringResource(R.string.playlists_download_all),
                        )
                    }
                    if (!current.playlist.readOnly) {
                        TextButton(onClick = { showAddTracks = true }) {
                            Text(
                                stringResource(
                                    R.string.playlists_add_tracks,
                                ),
                            )
                        }
                        TextButton(onClick = { showEdit = true }) {
                            Text(stringResource(R.string.common_edit))
                        }
                    }
                    TextButton(
                        onClick = {
                            scope.launch {
                                val copyName = context.getString(
                                    R.string.playlists_copy_suffix,
                                    current.playlist.name,
                                )
                                val result = duplicatePlaylist(
                                    session, current.playlist, copyName,
                                )
                                when (result) {
                                    is NavidromeResult.Success ->
                                        actions.onMessage(
                                            context.getString(
                                                R.string
                                                    .playlists_duplicated,
                                                result.value.playlist.name,
                                            ),
                                        )
                                    is NavidromeResult.Failure ->
                                        error = result.message
                                }
                            }
                        },
                    ) {
                        Text(stringResource(R.string.playlists_duplicate))
                    }
                    TextButton(
                        onClick = {
                            actions.onShare(
                                ShareRequest(
                                    ids = listOf(current.playlist.id),
                                    label = current.playlist.name,
                                    fallbackIds =
                                        current.tracks.map { it.id },
                                ),
                            )
                        },
                    ) { Text(stringResource(R.string.common_share)) }
                    if (!current.playlist.readOnly) {
                        TextButton(
                            onClick = { coverPicker.launch("image/*") },
                        ) {
                            Text(
                                stringResource(
                                    R.string.playlists_cover_change,
                                ),
                            )
                        }
                        TextButton(
                            onClick = { coverDeleteConfirm = true },
                        ) {
                            Text(
                                stringResource(
                                    R.string.playlists_cover_delete,
                                ),
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            selectionMode = !selectionMode
                            if (!selectionMode) {
                                selectedIndexes = emptySet()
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
                            session.scope, "playlist_tracks", updated,
                        )
                    },
                    showDownloadedOnly = true,
                )
                if (pref.sort == SortKeys.SERVER &&
                    !current.playlist.readOnly
                ) {
                    Text(
                        text = stringResource(
                            R.string.playlists_reorder_hint,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                }
                if (selectionMode) {
                    MultiSelectBar(
                        selectedCount = selectedTracks.size,
                        allSelected = displayed.isNotEmpty() &&
                            selectedIndexes.containsAll(
                                displayed.indices.toSet(),
                            ),
                        onToggleAll = {
                            selectedIndexes = if (
                                selectedIndexes.containsAll(
                                    displayed.indices.toSet(),
                                )
                            ) {
                                emptySet()
                            } else {
                                displayed.indices.toSet()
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
                        onRemove = if (current.playlist.readOnly) {
                            null
                        } else {
                            {
                                // Remove by server-order indexes.
                                val removeIds = selectedTracks
                                    .map { it.id }
                                val indexes = mutableListOf<Int>()
                                val remaining = removeIds
                                    .toMutableList()
                                current.tracks.forEachIndexed {
                                    index, track ->
                                    if (remaining.remove(track.id)) {
                                        indexes += index
                                    }
                                }
                                scope.launch {
                                    val result =
                                        session.client.updatePlaylist(
                                            session.server,
                                            session.credentials,
                                            playlist.id,
                                            songIndexesToRemove = indexes,
                                        )
                                    when (result) {
                                        is NavidromeResult.Success -> {
                                            selectionMode = false
                                            selectedIndexes = emptySet()
                                            reload++
                                        }
                                        is NavidromeResult.Failure ->
                                            error = result.message
                                    }
                                }
                            }
                        },
                        onDone = {
                            selectionMode = false
                            selectedIndexes = emptySet()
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
                    // Stable keys (id + occurrence among
                    // duplicates): a key containing the index
                    // changes on every swap, disposing the
                    // dragged row and killing the gesture
                    // after one step.
                    val stableKeys = remember(visibleTracks) {
                        val seen = mutableMapOf<String, Int>()
                        visibleTracks.map { track ->
                            val occurrence =
                                seen[track.id] ?: 0
                            seen[track.id] = occurrence + 1
                            "${track.id}#$occurrence"
                        }
                    }
                    fun applyDrag(totalDrag: Float) {
                        val start = dragStartIndex ?: return
                        val from = draggingIndex ?: return
                        val order = (dragOrder ?: current.tracks)
                            .toMutableList()
                        if (from !in order.indices) return
                        val total = totalDrag +
                            dragScrollCompensation
                        val steps = (total / dragRowHeightPx)
                            .roundToInt()
                        val to = (start + steps)
                            .coerceIn(0, order.lastIndex)
                        if (to != from) {
                            val moved = order.removeAt(from)
                            order.add(to, moved)
                            dragOrder = order
                            draggingIndex = to
                        }
                        dragResidualPx = (total -
                            (to - start) * dragRowHeightPx)
                            .coerceIn(
                                -dragRowHeightPx * 0.6f,
                                dragRowHeightPx * 0.6f,
                            )
                    }
                    // Hold near the top/bottom edge to keep
                    // scrolling (and moving) through long lists.
                    LaunchedEffect(
                        autoScrollDir,
                        draggingIndex != null,
                    ) {
                        if (autoScrollDir == 0 ||
                            draggingIndex == null
                        ) {
                            return@LaunchedEffect
                        }
                        while (true) {
                            delay(16)
                            val consumed =
                                playlistListState.scrollBy(
                                    autoScrollDir * 28f,
                                )
                            if (consumed == 0f) break
                            dragScrollCompensation += consumed
                            applyDrag(lastDragTotal)
                        }
                    }
                    LazyColumn(
                        state = playlistListState,
                        // No list scrolling under the finger
                        // while a row is held; edge
                        // auto-scroll stays programmatic.
                        userScrollEnabled = draggingIndex == null,
                        modifier = Modifier
                            .fillMaxSize()
                            .onGloballyPositioned { coordinates ->
                                listRootY =
                                    coordinates.positionInRoot().y
                                listHeightPx =
                                    coordinates.size.height.toFloat()
                            },
                    ) {
                        itemsIndexed(
                            visibleTracks,
                            key = { index, _ -> stableKeys[index] },
                        ) { index, track ->
                            val serverIndex =
                                if (pref.sort == SortKeys.SERVER &&
                                    !pref.downloadedOnly
                                ) {
                                    index
                                } else {
                                    current.tracks.indexOfFirst {
                                        it.id == track.id
                                    }
                                }
                            Row(
                                modifier = Modifier
                                    .animateItem()
                                    .fillMaxWidth()
                                    .onSizeChanged { size ->
                                        if (size.height > 0) {
                                            dragRowHeightPx =
                                                size.height.toFloat()
                                        }
                                    }
                                    .dragLifted(
                                        draggingIndex == index,
                                    )
                                    .graphicsLayer {
                                        translationY =
                                            if (draggingIndex ==
                                                index
                                            ) {
                                                dragResidualPx
                                            } else {
                                                0f
                                            }
                                    },
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                Box(modifier = Modifier.weight(1f)) {
                                    TrackRow(
                                        track = track,
                                        isCurrent =
                                            track.id == currentTrackId,
                                        coverUrl = session.coverUrl(
                                            track.coverArtId,
                                        ),
                                        onClick = {
                                            onPlayTracks(
                                                visibleTracks, index,
                                            )
                                        },
                                        isDownloaded = isDownloaded(track),
                                        selectionMode = selectionMode,
                                        selected = index in selectedIndexes,
                                        onToggleSelect = {
                                            selectedIndexes =
                                                if (index in
                                                    selectedIndexes
                                                ) {
                                                    selectedIndexes - index
                                                } else {
                                                    selectedIndexes + index
                                                }
                                        },
                                        menuActions = onTrackMenu(
                                            track, serverIndex,
                                        ) {
                                            scope.launch {
                                                val result =
                                                    session.client
                                                        .updatePlaylist(
                                                            session.server,
                                                            session
                                                                .credentials,
                                                            playlist.id,
                                                            songIndexesToRemove =
                                                                listOf(
                                                                    serverIndex,
                                                                ),
                                                        )
                                                when (result) {
                                                    is NavidromeResult
                                                        .Success ->
                                                        reload++
                                                    is NavidromeResult
                                                        .Failure ->
                                                        error =
                                                            result.message
                                                }
                                            }
                                        }.copy(
                                            onSelect = {
                                                selectionMode = true
                                                selectedIndexes =
                                                    selectedIndexes + index
                                            },
                                        ),
                                    )
                                }
                                if (pref.sort == SortKeys.SERVER &&
                                    !pref.downloadedOnly &&
                                    !selectionMode &&
                                    !current.playlist.readOnly
                                ) {
                                    DragHandle(
                                        lifted =
                                            draggingIndex == index,
                                        onPressedChange = { pressed ->
                                            if (pressed) {
                                                draggingIndex = index
                                                dragStartIndex = index
                                                dragScrollCompensation =
                                                    0f
                                                lastDragTotal = 0f
                                                dragResidualPx = 0f
                                                autoScrollDir = 0
                                            } else {
                                                autoScrollDir = 0
                                                if (lastDragTotal == 0f) {
                                                    draggingIndex = null
                                                    dragStartIndex = null
                                                }
                                            }
                                        },
                                        onDrag = { totalDrag,
                                            pointerRootY ->
                                            lastDragTotal = totalDrag
                                            val relativeY =
                                                pointerRootY - listRootY
                                            autoScrollDir = when {
                                                relativeY < 120f -> -1
                                                listHeightPx > 0f &&
                                                    relativeY >
                                                    listHeightPx - 120f ->
                                                    1
                                                else -> 0
                                            }
                                            applyDrag(totalDrag)
                                        },
                                        onDragEnd = {
                                            autoScrollDir = 0
                                            draggingIndex = null
                                            dragStartIndex = null
                                            dragScrollCompensation = 0f
                                            lastDragTotal = 0f
                                            dragResidualPx = 0f
                                            val order = dragOrder
                                            if (order != null &&
                                                order.map { it.id } !=
                                                current.tracks
                                                    .map { it.id }
                                            ) {
                                                commitOrder(order)
                                            } else {
                                                dragOrder = null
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

    if (showEdit) {
        detail?.playlist?.let { currentPlaylist ->
            PlaylistEditDialog(
                playlist = currentPlaylist,
                onDismiss = { showEdit = false },
                onSave = { name, comment, public ->
                    showEdit = false
                    scope.launch {
                        val result = session.client.updatePlaylist(
                            session.server, session.credentials,
                            playlist.id,
                            name = name, comment = comment,
                            public = public,
                        )
                        when (result) {
                            is NavidromeResult.Success -> reload++
                            is NavidromeResult.Failure ->
                                error = result.message
                        }
                    }
                },
            )
        }
    }
    if (showAddTracks) {
        AddTracksToPlaylistDialog(
            session = session,
            playlist = playlist,
            existingTrackIds = detail?.tracks?.map { it.id }
                ?: emptyList(),
            onDismiss = { showAddTracks = false },
            onDone = { message ->
                showAddTracks = false
                actions.onMessage(message)
                reload++
            },
        )
    }
    if (coverDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { coverDeleteConfirm = false },
            title = {
                Text(stringResource(R.string.playlists_cover_delete))
            },
            text = {
                Text(
                    stringResource(
                        R.string.playlists_cover_delete_confirm,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        coverDeleteConfirm = false
                        scope.launch {
                            val result =
                                session.client.deletePlaylistImage(
                                    session.server, session.credentials,
                                    playlist.id,
                                )
                            when (result) {
                                is NavidromeResult.Success -> {
                                    actions.onMessage(coverDeleted)
                                    reload++
                                }
                                is NavidromeResult.Failure ->
                                    error = result.message
                            }
                        }
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { coverDeleteConfirm = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }
}

/**
 * Drag handle for playlist reorder (spec section 7). Vertical
 * drag distance is converted to whole-row steps using the
 * measured row height; the new order is committed on release.
 */
@Composable
private fun DragHandle(
    lifted: Boolean,
    onPressedChange: (Boolean) -> Unit,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
) {
    var totalDrag by remember { mutableFloatStateOf(0f) }
    var handleRootY by remember { mutableFloatStateOf(0f) }
    var startPointerRootY by remember { mutableFloatStateOf(0f) }
    val currentOnDrag by rememberUpdatedState(onDrag)
    val currentOnDragEnd by rememberUpdatedState(onDragEnd)
    val dragLabel = stringResource(R.string.a11y_drag_handle)
    Text(
        text = "≡",
        style = MaterialTheme.typography.titleLarge,
        color = if (lifted) {
            MaterialTheme.colorScheme.primary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        modifier = Modifier
            .onGloballyPositioned { coordinates ->
                handleRootY = coordinates.positionInRoot().y
            }
            .dragHandlePress(onPressedChange)
            .pointerInput(Unit) {
                detectVerticalDragGestures(
                    onDragStart = { offset ->
                        totalDrag = 0f
                        startPointerRootY = handleRootY + offset.y
                    },
                    onDragEnd = {
                        totalDrag = 0f
                        currentOnDragEnd()
                    },
                    onDragCancel = {
                        totalDrag = 0f
                        currentOnDragEnd()
                    },
                ) { change, dragAmount ->
                    change.consume()
                    totalDrag += dragAmount
                    currentOnDrag(
                        totalDrag,
                        startPointerRootY + totalDrag,
                    )
                }
            }
            .semantics { contentDescription = dragLabel }
            .padding(horizontal = 12.dp, vertical = 12.dp),
    )
}

/**
 * Add tracks to a playlist (spec section 7): search songs, add
 * all favorites, or bulk-add another playlist / an album.
 * Duplicates need explicit confirmation.
 */
@Composable
private fun AddTracksToPlaylistDialog(
    session: Session,
    playlist: Playlist,
    existingTrackIds: List<String>,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var searchTracks by remember { mutableStateOf<List<Track>>(emptyList()) }
    var otherPlaylists by remember {
        mutableStateOf<List<Playlist>>(emptyList())
    }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingIds by remember { mutableStateOf<List<String>?>(null) }
    var duplicateCount by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(session) {
        val result = session.client.getPlaylists(
            session.server, session.credentials,
        )
        if (result is NavidromeResult.Success) {
            otherPlaylists = result.value.filter { it.id != playlist.id }
        }
    }
    LaunchedEffect(session, query) {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            searchTracks = emptyList()
            return@LaunchedEffect
        }
        kotlinx.coroutines.delay(300L)
        val result = session.client.search(
            session.server, session.credentials, trimmed,
            artistCount = 0, albumCount = 0, songCount = 30,
        )
        if (result is NavidromeResult.Success) {
            searchTracks = result.value.tracks
        }
    }

    fun addIds(ids: List<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            val result = session.client.updatePlaylist(
                session.server, session.credentials, playlist.id,
                songIdsToAdd = ids,
            )
            when (result) {
                is NavidromeResult.Success -> onDone(
                    context.getString(
                        R.string.playlists_added_count, ids.size,
                    ),
                )
                is NavidromeResult.Failure -> error = result.message
            }
        }
    }

    fun requestAdd(ids: List<String>) {
        val duplicates = ids.count { it in existingTrackIds }
        if (duplicates > 0) {
            pendingIds = ids
            duplicateCount = duplicates
        } else {
            addIds(ids)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.playlists_add_tracks)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                error?.let { message ->
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = {
                        Text(
                            stringResource(
                                R.string.playlists_search_songs,
                            ),
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                searchTracks.take(8).forEach { track ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { requestAdd(listOf(track.id)) }
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CoverImage(
                            coverUrl = session.coverUrl(track.coverArtId),
                            label = track.album ?: track.title,
                            size = 40.dp,
                        )
                        Column(modifier = Modifier.padding(start = 12.dp)) {
                            Text(
                                text = track.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            track.artist?.let { artist ->
                                Text(
                                    text = artist,
                                    style = MaterialTheme
                                        .typography.bodySmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                TextButton(
                    onClick = {
                        scope.launch {
                            val result = session.client.getStarred(
                                session.server, session.credentials,
                            )
                            when (result) {
                                is NavidromeResult.Success ->
                                    requestAdd(
                                        result.value.tracks.map { it.id },
                                    )
                                is NavidromeResult.Failure ->
                                    error = result.message
                            }
                        }
                    },
                ) {
                    Text(
                        stringResource(R.string.playlists_add_favorites),
                    )
                }
                if (otherPlaylists.isNotEmpty()) {
                    Text(
                        text = stringResource(
                            R.string.playlists_add_from_other,
                        ),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    otherPlaylists.take(8).forEach { other ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch {
                                        val result =
                                            session.client.getPlaylist(
                                                session.server,
                                                session.credentials,
                                                other.id,
                                            )
                                        when (result) {
                                            is NavidromeResult.Success ->
                                                requestAdd(
                                                    result.value.tracks
                                                        .map { it.id },
                                                )
                                            is NavidromeResult.Failure ->
                                                error = result.message
                                        }
                                    }
                                }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CoverImage(
                                coverUrl = session.coverUrl(
                                    other.coverArtId,
                                ),
                                label = other.name,
                                size = 40.dp,
                            )
                            Text(
                                text = other.name,
                                style = MaterialTheme
                                    .typography.titleSmall,
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                    }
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

    pendingIds?.let { ids ->
        AlertDialog(
            onDismissRequest = { pendingIds = null },
            title = {
                Text(stringResource(R.string.playlists_duplicate_title))
            },
            text = {
                Text(
                    stringResource(
                        R.string.playlists_duplicate_count,
                        duplicateCount,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingIds = null
                        addIds(ids.filterNot { it in existingTrackIds })
                    },
                ) {
                    Text(stringResource(R.string.playlists_add_new_only))
                }
            },
            dismissButton = {
                Row {
                    TextButton(
                        onClick = {
                            pendingIds = null
                            addIds(ids)
                        },
                    ) {
                        Text(
                            stringResource(
                                R.string.playlists_add_all_anyway,
                            ),
                        )
                    }
                    TextButton(onClick = { pendingIds = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }
}

/**
 * "플레이리스트에 추가" picker (spec section 7): one or many
 * tracks, choose a playlist or create a new one with them.
 * Duplicates need explicit confirmation; after adding, the
 * playlist is re-queried to verify the server state.
 */
@Composable
fun AddToPlaylistDialog(
    session: Session,
    tracks: List<Track>,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var playlists by remember(session) {
        mutableStateOf<List<Playlist>?>(null)
    }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var duplicateTarget by remember { mutableStateOf<Playlist?>(null) }
    var duplicateCount by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    LaunchedEffect(session) {
        when (
            val result = session.client.getPlaylists(
                session.server, session.credentials,
            )
        ) {
            is NavidromeResult.Success -> playlists = result.value
            is NavidromeResult.Failure -> error = result.message
        }
    }

    fun addTo(playlist: Playlist, ids: List<String>) {
        if (ids.isEmpty()) {
            onDone(
                context.getString(
                    R.string.playlists_added, playlist.name,
                ),
            )
            return
        }
        scope.launch {
            val result = session.client.updatePlaylist(
                session.server, session.credentials, playlist.id,
                songIdsToAdd = ids,
            )
            when (result) {
                is NavidromeResult.Failure -> error = result.message
                is NavidromeResult.Success -> {
                    val check = session.client.getPlaylist(
                        session.server, session.credentials, playlist.id,
                    )
                    val storedIds = (check as? NavidromeResult.Success)
                        ?.value?.tracks?.map { it.id }?.toSet()
                        ?: emptySet()
                    val stored = ids.all { it in storedIds }
                    onDone(
                        if (stored) {
                            context.getString(
                                R.string.playlists_added, playlist.name,
                            )
                        } else {
                            context.getString(
                                R.string.playlists_add_unconfirmed,
                            )
                        },
                    )
                }
            }
        }
    }

    fun choose(playlist: Playlist) {
        scope.launch {
            val detail = session.client.getPlaylist(
                session.server, session.credentials, playlist.id,
            )
            when (detail) {
                is NavidromeResult.Failure -> error = detail.message
                is NavidromeResult.Success -> {
                    val existing = detail.value.tracks.map { it.id }
                    val duplicates = tracks.count { it.id in existing }
                    if (duplicates > 0) {
                        duplicateTarget = playlist
                        duplicateCount = duplicates
                    } else {
                        addTo(playlist, tracks.map { it.id })
                    }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_add_to_playlist)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                error?.let { message ->
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                val current = playlists
                when {
                    current == null && error == null ->
                        Text(stringResource(R.string.common_loading))
                    current.isNullOrEmpty() ->
                        Text(stringResource(R.string.playlists_empty))
                    else -> Column {
                        current.forEach { playlist ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { choose(playlist) }
                                    .padding(vertical = 10.dp),
                                verticalAlignment =
                                    Alignment.CenterVertically,
                            ) {
                                CoverImage(
                                    coverUrl = session.coverUrl(
                                        playlist.coverArtId,
                                    ),
                                    label = playlist.name,
                                    size = 40.dp,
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
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    playlist.songCount?.let { count ->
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
                TextButton(onClick = { showCreate = true }) {
                    Text(stringResource(R.string.playlists_new_create))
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

    duplicateTarget?.let { playlist ->
        AlertDialog(
            onDismissRequest = { duplicateTarget = null },
            title = {
                Text(stringResource(R.string.playlists_duplicate_title))
            },
            text = {
                Text(
                    if (tracks.size == 1) {
                        stringResource(
                            R.string.playlists_duplicate_confirm,
                            tracks.first().title, playlist.name,
                        )
                    } else {
                        stringResource(
                            R.string.playlists_duplicate_count,
                            duplicateCount,
                        )
                    },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        duplicateTarget = null
                        if (tracks.size == 1) {
                            // Single track: confirm means add anyway.
                            addTo(playlist, tracks.map { it.id })
                            return@TextButton
                        }
                        scope.launch {
                            val detail = session.client.getPlaylist(
                                session.server, session.credentials,
                                playlist.id,
                            )
                            val existing =
                                (detail as? NavidromeResult.Success)
                                    ?.value?.tracks?.map { it.id }
                                    ?: emptyList()
                            addTo(
                                playlist,
                                tracks.map { it.id }
                                    .filterNot { it in existing },
                            )
                        }
                    },
                ) {
                    Text(
                        stringResource(
                            if (tracks.size == 1) {
                                R.string.playlists_add
                            } else {
                                R.string.playlists_add_new_only
                            },
                        ),
                    )
                }
            },
            dismissButton = {
                Row {
                    if (tracks.size > 1) {
                        TextButton(
                            onClick = {
                                duplicateTarget = null
                                addTo(playlist, tracks.map { it.id })
                            },
                        ) {
                            Text(
                                stringResource(
                                    R.string.playlists_add_all_anyway,
                                ),
                            )
                        }
                    }
                    TextButton(onClick = { duplicateTarget = null }) {
                        Text(stringResource(R.string.common_cancel))
                    }
                }
            },
        )
    }

    if (showCreate) {
        NameDialog(
            title = stringResource(R.string.playlists_new_title),
            initial = "",
            confirmLabel = stringResource(R.string.playlists_create),
            onDismiss = { showCreate = false },
            onConfirm = { name ->
                showCreate = false
                scope.launch {
                    val result = session.client.createPlaylist(
                        session.server, session.credentials, name,
                        songIds = tracks.map { it.id },
                    )
                    when (result) {
                        is NavidromeResult.Success -> onDone(
                            context.getString(
                                R.string.playlists_created_and_added,
                                result.value.playlist.name,
                            ),
                        )
                        is NavidromeResult.Failure -> error = result.message
                    }
                }
            },
        )
    }
}

@Composable
fun NameDialog(
    title: String,
    initial: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember(initial) { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = {
                    Text(stringResource(R.string.playlists_name_label))
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name.trim()) },
                enabled = name.isNotBlank(),
            ) { Text(confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}
