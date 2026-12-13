package kr.ai.cw.music.ui

import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.sizeIn
import kr.ai.cw.music.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kr.ai.cw.music.shared.model.Playlist
import kr.ai.cw.music.shared.model.PlaylistDetail
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult

/**
 * Playlist tab (spec section 7 / UI-09): list, create, rename,
 * delete. Cover is the server cover, or a 4-cover collage of
 * distinct album covers when the server has none (phase 10).
 * Tabs (전체/내/공개), sorting, search, pinning and cover upload
 * are later phases.
 * Every mutation is followed by a server re-query (spec section 7).
 */
@Composable
fun PlaylistsScreen(
    session: Session,
    refreshKey: Int,
    onPlaylistClick: (Playlist) -> Unit,
) {
    var playlists by remember(session) { mutableStateOf<List<Playlist>?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    var showCreate by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Playlist?>(null) }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(session, reload, refreshKey) {
        when (val result = session.client.getPlaylists(session.server, session.credentials)) {
            is NavidromeResult.Success -> {
                playlists = result.value
                error = null
            }
            is NavidromeResult.Failure -> error = result.message
        }
    }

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
            Button(onClick = { showCreate = true }) { Text(stringResource(R.string.playlists_new)) }
        }
        error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        val current = playlists
        when {
            current == null && error == null -> LoadingBox()
            current.isNullOrEmpty() -> MessageBox(stringResource(R.string.playlists_empty))
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(current, key = { it.id }) { playlist ->
                    PlaylistRow(
                        session = session,
                        playlist = playlist,
                        onClick = { onPlaylistClick(playlist) },
                        onRename = { renameTarget = playlist },
                        onDelete = { deleteTarget = playlist },
                    )
                }
            }
        }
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
    renameTarget?.let { playlist ->
        NameDialog(
            title = stringResource(R.string.playlists_rename),
            initial = playlist.name,
            confirmLabel = stringResource(R.string.common_save),
            onDismiss = { renameTarget = null },
            onConfirm = { name ->
                renameTarget = null
                scope.launch {
                    val result = session.client.updatePlaylist(
                        session.server, session.credentials, playlist.id, name = name,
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
            text = { Text(stringResource(R.string.playlists_delete_confirm, playlist.name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            val result = session.client.deletePlaylist(
                                session.server, session.credentials, playlist.id,
                            )
                            when (result) {
                                is NavidromeResult.Success -> reload++
                                is NavidromeResult.Failure -> error = result.message
                            }
                        }
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.common_cancel)) }
            },
        )
    }
}

@Composable
private fun PlaylistRow(
    session: Session,
    playlist: Playlist,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    // Collage source (spec UI-09): only fetched when the server
    // has no cover for this playlist, once per playlist version.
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
                text = playlist.name,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val subtitle = listOfNotNull(
                playlist.owner,
                playlist.songCount?.let { stringResource(R.string.common_song_count, it) },
                playlist.durationSeconds?.let { formatDuration(it) },
                if (playlist.public) stringResource(R.string.playlists_public) else stringResource(R.string.playlists_private),
            ).joinToString(" · ")
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        var expanded by remember { mutableStateOf(false) }
        Box {
            val menuLabel = stringResource(R.string.a11y_playlist_menu)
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
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.playlists_rename)) },
                    onClick = {
                        expanded = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.common_delete)) },
                    onClick = {
                        expanded = false
                        onDelete()
                    },
                )
            }
        }
    }
}

/**
 * Playlist detail (spec UI-06 subset): tracks in server order, play
 * all, download all, remove a track by its position. Drag reorder,
 * comment/public editing and duplication are later phases.
 */
@Composable
fun PlaylistDetailScreen(
    session: Session,
    playlist: Playlist,
    currentTrackId: String?,
    isDownloaded: (Track) -> Boolean,
    onBack: () -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track, Int, () -> Unit) -> TrackMenuActions,
    onDownloadAll: (List<Track>) -> Unit,
) {
    var detail by remember(session, playlist.id) {
        mutableStateOf<PlaylistDetail?>(null)
    }
    var error by remember(session, playlist.id) { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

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

    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(onClick = onBack, modifier = Modifier.padding(horizontal = 8.dp)) {
            Text(stringResource(R.string.common_back))
        }
        error?.let { message ->
            Text(
                text = message,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        val current = detail
        when {
            current == null && error == null -> LoadingBox()
            current == null -> MessageBox(stringResource(R.string.playlists_load_failed))
            else -> {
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
                        collageCoverUrls = collageCoverArtIds(current.tracks)
                            .map { session.coverUrl(it, sizePx = 150) },
                        label = current.playlist.name,
                        size = 96.dp,
                    )
                    Text(
                        text = current.playlist.name,
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(start = 16.dp),
                    )
                }
                val subtitle = listOfNotNull(
                    current.playlist.owner,
                    stringResource(R.string.common_song_count, current.tracks.size),
                    if (current.playlist.public) stringResource(R.string.playlists_public) else stringResource(R.string.playlists_private),
                ).joinToString(" · ")
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
                Row(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    Button(
                        onClick = { onPlayTracks(current.tracks, 0) },
                        enabled = current.tracks.isNotEmpty(),
                    ) { Text(stringResource(R.string.common_play_all)) }
                    TextButton(
                        onClick = { onDownloadAll(current.tracks) },
                        enabled = current.tracks.isNotEmpty(),
                    ) { Text(stringResource(R.string.playlists_download_all)) }
                }
                if (current.tracks.isEmpty()) {
                    MessageBox(stringResource(R.string.common_no_tracks))
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        itemsIndexed(
                            current.tracks,
                            key = { index, track -> "$index-${track.id}" },
                        ) { index, track ->
                            TrackRow(
                                track = track,
                                isCurrent = track.id == currentTrackId,
                                coverUrl = session.coverUrl(track.coverArtId),
                                onClick = { onPlayTracks(current.tracks, index) },
                                isDownloaded = isDownloaded(track),
                                menuActions = onTrackMenu(track, index) {
                                    scope.launch {
                                        val result = session.client.updatePlaylist(
                                            session.server, session.credentials,
                                            playlist.id,
                                            songIndexesToRemove = listOf(index),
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
                }
            }
        }
    }
}

/**
 * "플레이리스트에 추가" picker (spec section 7): choose a playlist or
 * create a new one with the track. Duplicate entries need explicit
 * confirmation before adding (spec section 7). After adding, the
 * playlist is re-queried to verify the server state.
 */
@Composable
fun AddToPlaylistDialog(
    session: Session,
    track: Track,
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var playlists by remember(session) { mutableStateOf<List<Playlist>?>(null) }
    var error by remember(session) { mutableStateOf<String?>(null) }
    var duplicateTarget by remember { mutableStateOf<Playlist?>(null) }
    var showCreate by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val context = androidx.compose.ui.platform.LocalContext.current

    LaunchedEffect(session) {
        when (val result = session.client.getPlaylists(session.server, session.credentials)) {
            is NavidromeResult.Success -> playlists = result.value
            is NavidromeResult.Failure -> error = result.message
        }
    }

    fun addTo(playlist: Playlist) {
        scope.launch {
            val result = session.client.updatePlaylist(
                session.server, session.credentials, playlist.id,
                songIdsToAdd = listOf(track.id),
            )
            when (result) {
                is NavidromeResult.Failure -> error = result.message
                is NavidromeResult.Success -> {
                    // Re-query to confirm the server actually stored it.
                    val check = session.client.getPlaylist(
                        session.server, session.credentials, playlist.id,
                    )
                    val stored = (check as? NavidromeResult.Success)
                        ?.value?.tracks?.any { it.id == track.id } == true
                    onDone(
                        if (stored) {
                            context.getString(
                                R.string.playlists_added,
                                playlist.name,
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
                    if (detail.value.tracks.any { it.id == track.id }) {
                        duplicateTarget = playlist
                    } else {
                        addTo(playlist)
                    }
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.menu_add_to_playlist)) },
        text = {
            Column {
                error?.let { message ->
                    Text(
                        text = message,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                val current = playlists
                when {
                    current == null && error == null -> Text(stringResource(R.string.common_loading))
                    current.isNullOrEmpty() -> Text(stringResource(R.string.playlists_empty))
                    // Plain Column: LazyColumn inside a dialog can get
                    // unbounded height constraints.
                    else -> Column {
                        current.forEach { playlist ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { choose(playlist) }
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CoverImage(
                                    coverUrl = session.coverUrl(playlist.coverArtId),
                                    label = playlist.name,
                                    size = 40.dp,
                                )
                                Column(modifier = Modifier.padding(start = 12.dp)) {
                                    Text(
                                        text = playlist.name,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    playlist.songCount?.let { count ->
                                        Text(
                                            text = stringResource(R.string.common_song_count, count),
                                            style = MaterialTheme.typography.bodySmall,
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
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )

    duplicateTarget?.let { playlist ->
        AlertDialog(
            onDismissRequest = { duplicateTarget = null },
            title = { Text(stringResource(R.string.playlists_duplicate_title)) },
            text = {
                Text(stringResource(R.string.playlists_duplicate_confirm, track.title, playlist.name))
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        duplicateTarget = null
                        addTo(playlist)
                    },
                ) { Text(stringResource(R.string.playlists_add)) }
            },
            dismissButton = {
                TextButton(onClick = { duplicateTarget = null }) { Text(stringResource(R.string.common_cancel)) }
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
                        songIds = listOf(track.id),
                    )
                    when (result) {
                        is NavidromeResult.Success ->
                            onDone(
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
                label = { Text(stringResource(R.string.playlists_name_label)) },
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
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
