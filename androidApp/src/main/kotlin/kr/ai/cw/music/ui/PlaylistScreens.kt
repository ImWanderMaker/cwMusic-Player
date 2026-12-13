package kr.ai.cw.music.ui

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
 * Playlist tab (spec section 7 / UI-09, phase 4 subset): list, create,
 * rename, delete. Cover is the server cover or first-track cover
 * placeholder; the 4-cover collage, tabs (전체/내/공개), sorting,
 * search, pinning and cover upload are later phases.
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
                text = "플레이리스트",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = { showCreate = true }) { Text("+ 새 플레이리스트") }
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
            current.isNullOrEmpty() -> MessageBox("플레이리스트가 없습니다.")
            else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(current, key = { it.id }) { playlist ->
                    PlaylistRow(
                        playlist = playlist,
                        coverUrl = session.coverUrl(playlist.coverArtId),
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
            title = "새 플레이리스트",
            initial = "",
            confirmLabel = "만들기",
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
            title = "이름 변경",
            initial = playlist.name,
            confirmLabel = "저장",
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
            title = { Text("플레이리스트 삭제") },
            text = { Text("'${playlist.name}'을(를) 삭제할까요? 곡 파일은 지워지지 않습니다.") },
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
                ) { Text("삭제") }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) { Text("취소") }
            },
        )
    }
}

@Composable
private fun PlaylistRow(
    playlist: Playlist,
    coverUrl: String?,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // TODO(phase 5): 4-cover collage when the server has no cover
        // (spec UI-09); server cover / placeholder for now.
        CoverImage(coverUrl = coverUrl, label = playlist.name)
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
                playlist.songCount?.let { "${it}곡" },
                playlist.durationSeconds?.let { formatDuration(it) },
                if (playlist.public) "공개" else "개인",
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
            Text(
                text = "⋮",
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clickable { expanded = true }
                    .padding(8.dp),
            )
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                DropdownMenuItem(
                    text = { Text("이름 변경") },
                    onClick = {
                        expanded = false
                        onRename()
                    },
                )
                DropdownMenuItem(
                    text = { Text("삭제") },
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
            Text("← 뒤로")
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
            current == null -> MessageBox("플레이리스트를 불러오지 못했습니다.")
            else -> {
                SectionTitle(current.playlist.name)
                val subtitle = listOfNotNull(
                    current.playlist.owner,
                    "${current.tracks.size}곡",
                    if (current.playlist.public) "공개" else "개인",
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
                    ) { Text("전체 재생") }
                    TextButton(
                        onClick = { onDownloadAll(current.tracks) },
                        enabled = current.tracks.isNotEmpty(),
                    ) { Text("전체 다운로드") }
                }
                if (current.tracks.isEmpty()) {
                    MessageBox("곡이 없습니다.")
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
                            "'${playlist.name}'에 추가했습니다."
                        } else {
                            "추가 결과를 서버에서 확인하지 못했습니다."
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
        title = { Text("플레이리스트에 추가") },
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
                    current == null && error == null -> Text("불러오는 중…")
                    current.isNullOrEmpty() -> Text("플레이리스트가 없습니다.")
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
                                            text = "${count}곡",
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                TextButton(onClick = { showCreate = true }) {
                    Text("+ 새 플레이리스트 만들기")
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("취소") }
        },
    )

    duplicateTarget?.let { playlist ->
        AlertDialog(
            onDismissRequest = { duplicateTarget = null },
            title = { Text("이미 들어 있는 곡") },
            text = {
                Text("'${track.title}'은(는) '${playlist.name}'에 이미 있습니다. 그래도 추가할까요?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        duplicateTarget = null
                        addTo(playlist)
                    },
                ) { Text("추가") }
            },
            dismissButton = {
                TextButton(onClick = { duplicateTarget = null }) { Text("취소") }
            },
        )
    }

    if (showCreate) {
        NameDialog(
            title = "새 플레이리스트",
            initial = "",
            confirmLabel = "만들기",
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
                            onDone("'${result.value.playlist.name}'을(를) 만들고 곡을 추가했습니다.")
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
                label = { Text("이름") },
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
            TextButton(onClick = onDismiss) { Text("취소") }
        },
    )
}
