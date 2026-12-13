package kr.ai.cw.music.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem

import kr.ai.cw.music.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import kr.ai.cw.music.data.DownloadedTrack
import kr.ai.cw.music.shared.model.Track

fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000L -> "%.1f KB".format(bytes / 1_000.0)
    else -> "$bytes B"
}

private enum class DownloadTab { COMPLETED, IN_PROGRESS, WAITING, FAILED }
private enum class DownloadSort { TITLE, ARTIST, ALBUM, DATE, SIZE }
private enum class DownloadGroup { ALL, ALBUM, ARTIST }

/**
 * Download management (spec 4.2): completed / in-progress /
 * waiting / failed tabs, progress with speed and remaining
 * bytes, failure reasons, pause/resume/cancel/retry, individual
 * and multi/all delete, completed search + sort (title/artist/
 * album/saved date/size) and grouping (all/album/artist),
 * file size/path and storage usage. Playlist grouping is not
 * offered: download registrations do not carry playlist
 * membership, and inventing it would mislabel tracks.
 */
@Composable
fun DownloadsScreen(
    session: Session,
    downloads: DownloadManager,
    offlineMode: Boolean,
    currentTrackId: String?,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
    onRetryDownload: (Track) -> Unit = {},
    onRescanDownloads: () -> Unit = {},
) {
    var tab by remember { mutableStateOf(DownloadTab.COMPLETED) }
    var sort by remember { mutableStateOf(DownloadSort.DATE) }
    var group by remember { mutableStateOf(DownloadGroup.ALL) }
    var query by remember { mutableStateOf("") }
    var selectionMode by remember { mutableStateOf(false) }
    var selectedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var confirmDeleteAll by remember { mutableStateOf(false) }
    var verifyMessage by remember { mutableStateOf<String?>(null) }
    val verifiedTemplate = stringResource(R.string.downloads_verified)

    val completedAll = downloads.downloadsFor(session.server)
    val prefix = downloads.serverKey(session.server) + ":"
    val activeStates = downloads.states.filterKeys {
        it.startsWith(prefix)
    }
    val inProgress = activeStates.filterValues {
        it is DownloadState.Downloading || it is DownloadState.Paused
    }
    val waiting = activeStates.filterValues {
        it is DownloadState.Queued ||
            it is DownloadState.WaitingNetwork
    }
    val failed = activeStates.filterValues {
        it is DownloadState.Failed
    }

    val needle = query.trim().lowercase()
    val completed = completedAll
        .filter { entry ->
            needle.isEmpty() ||
                entry.track.title.lowercase().contains(needle) ||
                entry.track.artist?.lowercase()
                    ?.contains(needle) == true ||
                entry.track.album?.lowercase()
                    ?.contains(needle) == true
        }
        .sortedWith(
            when (sort) {
                DownloadSort.TITLE ->
                    compareBy { it.track.title.lowercase() }
                DownloadSort.ARTIST -> compareBy {
                    (it.track.artist ?: "").lowercase()
                }
                DownloadSort.ALBUM -> compareBy {
                    (it.track.album ?: "").lowercase()
                }
                DownloadSort.DATE ->
                    compareByDescending { it.downloadedAtMs }
                DownloadSort.SIZE ->
                    compareByDescending { it.sizeBytes }
            },
        )

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.downloads_delete_all)) },
            text = {
                Text(
                    stringResource(
                        R.string.downloads_delete_all_confirm,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteAll = false
                        downloads.deleteAll(session.server)
                    },
                ) { Text(stringResource(R.string.common_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        var manage by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.downloads_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.downloads_summary, completedAll.size,
                        formatBytes(completedAll.sumOf { it.sizeBytes })) + " · " +
                        stringResource(R.string.downloads_free_short, formatBytes(downloads.freeSpaceBytes().coerceAtLeast(0L))),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                DeckButton(Mark.More, stringResource(R.string.downloads_actions)) { manage = true }
                DropdownMenu(expanded = manage, onDismissRequest = { manage = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.downloads_pause_all)) },
                        onClick = { manage = false; downloads.pauseAll(session.server) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.downloads_resume_all)) },
                        onClick = { manage = false; downloads.resumeAll(session.server) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.downloads_verify_button)) },
                        onClick = {
                            manage = false
                            val removed = downloads.verifyExternalDeletions()
                            onRescanDownloads()
                            verifyMessage = verifiedTemplate.format(removed)
                        })
                    if (completedAll.isNotEmpty()) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.downloads_delete_all),
                            color = MaterialTheme.colorScheme.error) },
                            onClick = { manage = false; confirmDeleteAll = true })
                    }
                }
            }
        }
        if (offlineMode) {
            Text(
                text = stringResource(R.string.downloads_offline_note),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 8.dp),
        ) {
            DownloadTabButton(
                label = stringResource(
                    R.string.downloads_tab_completed,
                ) + " (${completedAll.size})",
                selected = tab == DownloadTab.COMPLETED,
            ) { tab = DownloadTab.COMPLETED }
            DownloadTabButton(
                label = stringResource(
                    R.string.downloads_tab_in_progress,
                ) + " (${inProgress.size})",
                selected = tab == DownloadTab.IN_PROGRESS,
            ) { tab = DownloadTab.IN_PROGRESS }
            DownloadTabButton(
                label = stringResource(
                    R.string.downloads_tab_waiting,
                ) + " (${waiting.size})",
                selected = tab == DownloadTab.WAITING,
            ) { tab = DownloadTab.WAITING }
            DownloadTabButton(
                label = stringResource(
                    R.string.downloads_tab_failed,
                ) + " (${failed.size})",
                selected = tab == DownloadTab.FAILED,
            ) { tab = DownloadTab.FAILED }
        }

        verifyMessage?.let { message ->
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }

        when (tab) {
            DownloadTab.COMPLETED -> {
                val sorts = listOf(
                    DownloadSort.TITLE to R.string.downloads_sort_title,
                    DownloadSort.ARTIST to R.string.downloads_sort_artist,
                    DownloadSort.ALBUM to R.string.downloads_sort_album,
                    DownloadSort.DATE to R.string.downloads_sort_date,
                    DownloadSort.SIZE to R.string.downloads_sort_size,
                )
                val groups = listOf(
                    DownloadGroup.ALL to R.string.downloads_group_all,
                    DownloadGroup.ALBUM to R.string.downloads_group_album,
                    DownloadGroup.ARTIST to R.string.downloads_group_artist,
                )
                Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = query, onValueChange = { query = it },
                        placeholder = { Text(stringResource(R.string.downloads_search_short), maxLines = 1) },
                        leadingIcon = { Glyph(Mark.Search, size = 19.dp) },
                        singleLine = true, modifier = Modifier.weight(1f),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                    )
                    if (!selectionMode) {
                        DownloadChoice(Mark.Sort, R.string.common_sort, sorts, sort, DownloadSort.DATE) { sort = it }
                        DownloadChoice(Mark.Group, R.string.downloads_group_by, groups, group, DownloadGroup.ALL) { group = it }
                    }
                    TextButton(onClick = {
                        selectionMode = !selectionMode
                        if (!selectionMode) selectedIds = emptySet()
                    }) {
                        Text(stringResource(if (selectionMode) R.string.common_cancel else R.string.common_select))
                    }
                }
                if (selectionMode && selectedIds.isNotEmpty()) {
                    TextButton(
                        onClick = {
                            downloads.deleteMany(
                                session.server, selectedIds,
                            )
                            selectedIds = emptySet()
                            selectionMode = false
                        },
                    ) {
                        Text(
                            stringResource(
                                R.string.downloads_delete_selected,
                            ) + " (${selectedIds.size})",
                        )
                    }
                }

                if (completed.isEmpty()) {
                    MessageBox(
                        stringResource(
                            if (completedAll.isEmpty()) {
                                R.string.downloads_empty
                            } else {
                                R.string.downloads_empty_tab
                            },
                        ),
                    )
                } else {
                    CompletedList(
                        entries = completed,
                        group = group,
                        session = session,
                        offlineMode = offlineMode,
                        currentTrackId = currentTrackId,
                        selectionMode = selectionMode,
                        selectedIds = selectedIds,
                        onToggleSelect = { id ->
                            selectedIds = if (id in selectedIds) {
                                selectedIds - id
                            } else {
                                selectedIds + id
                            }
                        },
                        onPlayTracks = onPlayTracks,
                        onTrackMenu = onTrackMenu,
                    )
                }
            }
            DownloadTab.IN_PROGRESS -> StateList(
                states = inProgress,
                emptyText = stringResource(R.string.downloads_empty_tab),
                actions = { trackId, state ->
                    if (state is DownloadState.Paused) {
                        TextButton(
                            onClick = {
                                downloads.resume(session.server, trackId)
                            },
                        ) {
                            Text(
                                stringResource(R.string.downloads_resume),
                            )
                        }
                    } else {
                        TextButton(
                            onClick = {
                                downloads.pause(session.server, trackId)
                            },
                        ) {
                            Text(
                                stringResource(R.string.downloads_pause),
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            downloads.cancel(session.server, trackId)
                        },
                    ) { Text(stringResource(R.string.downloads_cancel)) }
                },
            )
            DownloadTab.WAITING -> StateList(
                states = waiting,
                emptyText = stringResource(R.string.downloads_empty_tab),
                actions = { trackId, _ ->
                    TextButton(
                        onClick = {
                            downloads.pause(session.server, trackId)
                        },
                    ) { Text(stringResource(R.string.downloads_pause)) }
                    TextButton(
                        onClick = {
                            downloads.cancel(session.server, trackId)
                        },
                    ) { Text(stringResource(R.string.downloads_cancel)) }
                },
            )
            DownloadTab.FAILED -> StateList(
                states = failed,
                emptyText = stringResource(R.string.downloads_empty_tab),
                actions = { trackId, state ->
                    TextButton(
                        onClick = { onRetryDownload(state.track) },
                    ) { Text(stringResource(R.string.downloads_retry)) }
                    TextButton(
                        onClick = {
                            downloads.clearFailure(session.server, trackId)
                        },
                    ) { Text(stringResource(R.string.common_close)) }
                },
            )
        }
    }
}

@Composable
private fun <T> DownloadChoice(
    mark: Mark,
    title: Int,
    choices: List<Pair<T, Int>>,
    current: T,
    initial: T,
    select: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        val selected = stringResource(choices.first { it.first == current }.second)
        DeckButton(mark, stringResource(title) + ", " + selected, active = current != initial) {
            expanded = true
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            choices.forEach { (value, label) ->
                DropdownMenuItem(text = {
                    Text(stringResource(label), color = if (value == current)
                        MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
                }, onClick = {
                    expanded = false
                    select(value)
                })
            }
        }
    }
}

@Composable
private fun DownloadTabButton(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    TextButton(onClick = onClick) {
        Text(
            text = label,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
    }
}

@Composable
private fun CompletedList(
    entries: List<DownloadedTrack>,
    group: DownloadGroup,
    session: Session,
    offlineMode: Boolean,
    currentTrackId: String?,
    selectionMode: Boolean,
    selectedIds: Set<String>,
    onToggleSelect: (String) -> Unit,
    onPlayTracks: (List<Track>, Int) -> Unit,
    onTrackMenu: (Track) -> TrackMenuActions,
) {
    val grouped: List<Pair<String?, List<DownloadedTrack>>> =
        when (group) {
            DownloadGroup.ALL -> listOf(null to entries)
            DownloadGroup.ALBUM -> entries
                .groupBy { it.track.album ?: "" }
                .entries.sortedBy { it.key.lowercase() }
                .map { it.key.ifEmpty { null } to it.value }
            DownloadGroup.ARTIST -> entries
                .groupBy { it.track.artist ?: "" }
                .entries.sortedBy { it.key.lowercase() }
                .map { it.key.ifEmpty { null } to it.value }
        }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        grouped.forEach { (header, groupEntries) ->
            if (header != null) {
                item(key = "group-$header") {
                    SectionTitle(header)
                }
            }
            itemsIndexed(
                groupEntries,
                key = { _, entry -> entry.track.id },
            ) { _, entry ->
                Column {
                    TrackRow(
                        track = entry.track,
                        isCurrent = entry.track.id == currentTrackId,
                        coverUrl = if (offlineMode) {
                            null
                        } else {
                            session.coverUrl(entry.track.coverArtId)
                        },
                        onClick = {
                            val flat = entries.map { it.track }
                            val index = flat.indexOfFirst {
                                it.id == entry.track.id
                            }.coerceAtLeast(0)
                            onPlayTracks(flat, index)
                        },
                        isDownloaded = true,
                        menuActions = onTrackMenu(entry.track),
                        selectionMode = selectionMode,
                        selected = entry.track.id in selectedIds,
                        onToggleSelect = {
                            onToggleSelect(entry.track.id)
                        },
                    )
                    Text(
                        text = formatBytes(entry.sizeBytes) +
                            (entry.relativePath?.let { path ->
                                " · " + stringResource(
                                    R.string.downloads_path_label,
                                    path + "/" + entry.fileName,
                                )
                            } ?: ""),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 72.dp, end = 12.dp, bottom = 4.dp)
                            .horizontalScroll(rememberScrollState()),
                    )
                }
            }
        }
    }
}

@Composable
private fun StateList(
    states: Map<String, DownloadState>,
    emptyText: String,
    actions: @Composable (String, DownloadState) -> Unit,
) {
    if (states.isEmpty()) {
        MessageBox(emptyText)
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        items(states.entries.toList(), key = { it.key }) { (key, state) ->
            val trackId = key.substringAfter(':')
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            ) {
                Text(
                    text = state.track.title,
                    style = MaterialTheme.typography.titleSmall,
                )
                state.track.artist?.let { artist ->
                    Text(
                        text = artist,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = stringResource(
                        when (state) {
                            is DownloadState.Queued ->
                                R.string.downloads_state_queued
                            is DownloadState.WaitingNetwork ->
                                R.string.downloads_state_waiting_network
                            is DownloadState.Downloading ->
                                R.string.downloads_state_downloading
                            is DownloadState.Paused ->
                                R.string.downloads_state_paused
                            is DownloadState.Failed ->
                                R.string.downloads_state_failed
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (state is DownloadState.Failed) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                when (state) {
                    is DownloadState.Queued,
                    is DownloadState.WaitingNetwork ->
                        LinearProgressIndicator(
                            modifier = Modifier.fillMaxWidth(),
                        )
                    is DownloadState.Downloading -> {
                        val fraction = state.fraction
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        Text(
                            text = if (state.totalBytes > 0L) {
                                stringResource(
                                    R.string.downloads_progress_detail,
                                    formatBytes(state.downloadedBytes),
                                    formatBytes(state.totalBytes),
                                    formatBytes(state.speedBytesPerSec),
                                ) + " · " + stringResource(
                                    R.string.downloads_remaining,
                                    formatBytes(
                                        (state.totalBytes -
                                            state.downloadedBytes)
                                            .coerceAtLeast(0L),
                                    ),
                                )
                            } else {
                                formatBytes(state.downloadedBytes)
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    is DownloadState.Paused -> {
                        val fraction = state.fraction
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                        if (state.totalBytes > 0L) {
                            Text(
                                text = stringResource(
                                    R.string.downloads_remaining,
                                    formatBytes(
                                        (state.totalBytes -
                                            state.downloadedBytes)
                                            .coerceAtLeast(0L),
                                    ),
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                    is DownloadState.Failed -> Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    actions(trackId, state)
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
            text = stringResource(R.string.downloads_offline_library_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (searchable) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.downloads_search_label)) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
            )
        }
        if (tracks.isEmpty()) {
            MessageBox(stringResource(R.string.downloads_none))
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
