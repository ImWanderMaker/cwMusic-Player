package kr.ai.cw.music.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kr.ai.cw.music.data.DownloadManager
import kr.ai.cw.music.data.DownloadState
import kr.ai.cw.music.shared.model.Track

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000L -> "%.1f KB".format(bytes / 1_000.0)
    else -> "$bytes B"
}

/**
 * Download tab (spec 4.2, phase 4 subset): completed list with
 * delete/play, in-progress and failed entries with progress.
 * Completed/in-progress/waiting/failed tabs, sorting, search,
 * pause/resume and storage usage are later phases.
 */
@Composable
fun DownloadsScreen(
    session: Session,
    downloads: DownloadManager,
    offlineMode: Boolean,
    currentTrackId: String?,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    val completed = downloads.downloadsFor(session.server)
    val activeStates = downloads.states.filterKeys { key ->
        key.startsWith(downloads.serverKey(session.server) + ":")
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SectionTitle("다운로드")
        if (offlineMode) {
            Text(
                text = "오프라인 모드: 다운로드한 곡만 표시·재생합니다.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (completed.isNotEmpty()) {
            Text(
                text = "${completed.size}곡 · ${formatBytes(completed.sumOf { it.sizeBytes })}",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (completed.isEmpty() && activeStates.isEmpty()) {
            MessageBox("다운로드한 곡이 없습니다. 곡 메뉴에서 다운로드할 수 있습니다.")
            return
        }
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            if (activeStates.isNotEmpty()) {
                item(key = "active-title") { SectionTitle("진행 중") }
                items(activeStates.entries.toList(), key = { it.key }) { (key, state) ->
                    val trackId = key.substringAfter(':')
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 8.dp),
                    ) {
                        Text(
                            text = when (state) {
                                is DownloadState.Queued -> "대기 중"
                                is DownloadState.Downloading -> "다운로드 중"
                                is DownloadState.Failed -> "실패"
                            },
                            style = MaterialTheme.typography.titleSmall,
                        )
                        when (state) {
                            is DownloadState.Queued ->
                                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            is DownloadState.Downloading -> {
                                val fraction = state.fraction
                                if (fraction != null) {
                                    LinearProgressIndicator(
                                        progress = { fraction },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Text(
                                        text = "${(fraction * 100).toInt()}%",
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                } else {
                                    LinearProgressIndicator(
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            }
                            is DownloadState.Failed -> {
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                                TextButton(
                                    onClick = {
                                        downloads.clearFailure(session.server, trackId)
                                    },
                                ) { Text("닫기") }
                            }
                        }
                    }
                }
            }
            if (completed.isNotEmpty()) {
                item(key = "done-title") { SectionTitle("완료") }
                itemsIndexed(
                    completed,
                    key = { _, entry -> entry.track.id },
                ) { index, entry ->
                    TrackRow(
                        track = entry.track,
                        isCurrent = entry.track.id == currentTrackId,
                        // Offline: no network cover fetch (spec 4.3).
                        coverUrl = if (offlineMode) {
                            null
                        } else {
                            session.coverUrl(entry.track.coverArtId)
                        },
                        onClick = {
                            onPlayTracks(completed.map { it.track }, index)
                        },
                        isDownloaded = true,
                        menuActions = onTrackMenu(entry.track),
                    )
                }
            }
        }
    }
}

/**
 * Offline library (spec 4.3): only downloaded tracks, no network
 * calls, no cover fetch, playlist/favorite editing blocked.
 * [searchable] adds a local filter for the search tab.
 */
@Composable
fun OfflineLibraryScreen(
    session: Session,
    downloads: DownloadManager,
    title: String,
    searchable: Boolean,
    currentTrackId: String?,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    var query by remember { mutableStateOf("") }
    val all = downloads.downloadsFor(session.server).map { it.track }
    val tracks = if (searchable && query.isNotBlank()) {
        val needle = query.trim().lowercase()
        all.filter { track ->
            track.title.lowercase().contains(needle) ||
                (track.artist?.lowercase()?.contains(needle) == true) ||
                (track.album?.lowercase()?.contains(needle) == true)
        }
    } else {
        all
    }

    Column(modifier = Modifier.fillMaxSize()) {
        SectionTitle(title)
        Text(
            text = "오프라인 모드: 다운로드한 곡만 표시합니다.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (searchable) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text("다운로드한 곡에서 검색") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            )
        }
        if (tracks.isEmpty()) {
            MessageBox("다운로드한 곡이 없습니다.")
        } else {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                itemsIndexed(tracks, key = { _, track -> track.id }) { index, track ->
                    TrackRow(
                        track = track,
                        isCurrent = track.id == currentTrackId,
                        coverUrl = null,
                        onClick = { onPlayTracks(tracks, index) },
                        isDownloaded = true,
                        menuActions = onTrackMenu(track),
                    )
                }
            }
        }
    }
}

/**
 * Minimal settings skeleton (spec 9.1, phase 4 subset): offline mode
 * toggle, account/logout, version. The 17 categories with search and
 * per-category reset are later phases.
 */
@Composable
fun SettingsScreen(
    session: Session,
    offlineMode: Boolean,
    onOfflineModeChange: (Boolean) -> Unit,
    onLogout: () -> Unit,
    onBack: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack) { Text("← 뒤로") }
            Text(text = "설정", style = MaterialTheme.typography.titleMedium)
        }
        SectionTitle("오프라인")
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = "오프라인 모드", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "서버 통신을 중단하고 다운로드한 곡만 표시·재생합니다. 재실행 후에도 유지됩니다.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = offlineMode, onCheckedChange = onOfflineModeChange)
        }
        SectionTitle("서버 및 계정")
        Text(
            text = "${session.server.name} · ${session.credentials.username}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        TextButton(
            onClick = onLogout,
            modifier = Modifier.padding(horizontal = 8.dp),
        ) { Text("로그아웃") }
        SectionTitle("앱 정보")
        Text(
            text = "cwMusic Player 0.1.0",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
    }
}
