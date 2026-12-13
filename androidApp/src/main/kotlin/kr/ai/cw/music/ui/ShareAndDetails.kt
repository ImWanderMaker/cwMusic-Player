package kr.ai.cw.music.ui

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
import kr.ai.cw.music.R
import kr.ai.cw.music.shared.model.Share
import kr.ai.cw.music.shared.model.Track
import kr.ai.cw.music.shared.navidrome.NavidromeResult

/**
 * What a share dialog targets (spec UI-11): [ids] are sent to
 * `createShare` first (song, album or playlist id). When the
 * server rejects a playlist id itself, [fallbackIds] (its current
 * tracks) can be shared as a fixed list, but only after the
 * explicit notice in the dialog (Player 8.2).
 */
class ShareRequest(
    val ids: List<String>,
    val label: String,
    val fallbackIds: List<String> = emptyList(),
)

private val EXPIRY_DAY_OPTIONS = listOf<Int?>(null, 1, 7, 30, 90)

/**
 * Share-link creation and management (spec UI-11): description,
 * expiry presets, existing links with copy / send / edit /
 * delete. Never calls the share API in offline mode.
 */
@Composable
fun ShareDialog(
    session: Session,
    request: ShareRequest,
    offlineMode: Boolean,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var description by remember { mutableStateOf("") }
    var expiryDays by remember { mutableStateOf<Int?>(null) }
    var shares by remember { mutableStateOf<List<Share>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var created by remember { mutableStateOf<Share?>(null) }
    var showFixedNotice by remember { mutableStateOf(false) }
    var deleteTarget by remember { mutableStateOf<Share?>(null) }
    var editTarget by remember { mutableStateOf<Share?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val copiedMessage = stringResource(R.string.share_copied)
    val createdMessage = stringResource(R.string.share_created)

    LaunchedEffect(session, reload, offlineMode) {
        if (offlineMode) return@LaunchedEffect
        when (
            val result = session.client.getShares(
                session.server, session.credentials,
            )
        ) {
            is NavidromeResult.Success -> shares = result.value
            is NavidromeResult.Failure -> error = result.message
        }
    }

    fun copyLink(url: String) {
        clipboard.setText(AnnotatedString(url))
        onMessage(copiedMessage)
    }

    fun sendLink(url: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, url)
        }
        context.startActivity(
            Intent.createChooser(intent, request.label),
        )
    }

    fun create(ids: List<String>) {
        scope.launch {
            val expiresMs = expiryDays?.let { days ->
                System.currentTimeMillis() + days * 86_400_000L
            }
            val result = session.client.createShare(
                session.server, session.credentials, ids,
                description = description.trim().ifEmpty { null },
                expiresMs = expiresMs,
            )
            when (result) {
                is NavidromeResult.Success -> {
                    created = result.value.firstOrNull()
                    error = null
                    showFixedNotice = false
                    reload++
                    onMessage(createdMessage)
                }
                is NavidromeResult.Failure -> {
                    // Playlist-id sharing unsupported: offer the
                    // fixed track list, with the required notice.
                    if (request.fallbackIds.isNotEmpty() &&
                        ids == request.ids
                    ) {
                        showFixedNotice = true
                    }
                    error = result.message
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = request.label,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (offlineMode) {
                    Text(
                        text = stringResource(R.string.share_offline),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                } else {
                    OutlinedTextField(
                        value = description,
                        onValueChange = { description = it },
                        label = {
                            Text(stringResource(R.string.share_description))
                        },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp),
                    )
                    Text(
                        text = stringResource(R.string.share_expiry),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(
                            rememberScrollState(),
                        ),
                    ) {
                        EXPIRY_DAY_OPTIONS.forEach { days ->
                            val label = if (days == null) {
                                stringResource(R.string.share_expiry_none)
                            } else {
                                stringResource(
                                    R.string.share_expiry_days, days,
                                )
                            }
                            if (expiryDays == days) {
                                Button(
                                    onClick = { expiryDays = days },
                                    modifier = Modifier.padding(end = 4.dp),
                                ) { Text(label) }
                            } else {
                                TextButton(
                                    onClick = { expiryDays = days },
                                ) { Text(label) }
                            }
                        }
                    }
                    error?.let { message ->
                        Text(
                            text = message,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                    }
                    if (showFixedNotice) {
                        Text(
                            text = stringResource(
                                R.string.share_fixed_notice,
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 12.dp),
                        )
                        Button(
                            onClick = { create(request.fallbackIds) },
                            modifier = Modifier.padding(top = 8.dp),
                        ) {
                            Text(stringResource(R.string.share_fixed_create))
                        }
                    }
                    Button(
                        onClick = { create(request.ids) },
                        modifier = Modifier.padding(top = 12.dp),
                    ) { Text(stringResource(R.string.share_create)) }
                    created?.let { share ->
                        ShareRow(
                            share = share,
                            onCopy = { copyLink(share.url) },
                            onSend = { sendLink(share.url) },
                            onEdit = { editTarget = share },
                            onDelete = { deleteTarget = share },
                        )
                    }
                    Text(
                        text = stringResource(R.string.share_existing),
                        style = MaterialTheme.typography.labelLarge,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    val current = shares
                    when {
                        current == null && error == null ->
                            Text(stringResource(R.string.common_loading))
                        current.isNullOrEmpty() ->
                            Text(stringResource(R.string.share_none_existing))
                        else -> current.forEach { share ->
                            ShareRow(
                                share = share,
                                onCopy = { copyLink(share.url) },
                                onSend = { sendLink(share.url) },
                                onEdit = { editTarget = share },
                                onDelete = { deleteTarget = share },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        },
    )

    deleteTarget?.let { share ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.share_delete_title)) },
            text = { Text(stringResource(R.string.share_delete_confirm)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleteTarget = null
                        scope.launch {
                            val result = session.client.deleteShare(
                                session.server, session.credentials, share.id,
                            )
                            when (result) {
                                is NavidromeResult.Success -> {
                                    if (created?.id == share.id) {
                                        created = null
                                    }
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
                TextButton(onClick = { deleteTarget = null }) {
                    Text(stringResource(R.string.common_cancel))
                }
            },
        )
    }

    editTarget?.let { share ->
        ShareEditDialog(
            share = share,
            onDismiss = { editTarget = null },
            onSave = { newDescription, newExpiryDays, keepExpiry ->
                editTarget = null
                scope.launch {
                    val expiresMs = when {
                        keepExpiry -> share.expiresMs
                        newExpiryDays == null -> null
                        else -> System.currentTimeMillis() +
                            newExpiryDays * 86_400_000L
                    }
                    val result = session.client.updateShare(
                        session.server, session.credentials, share.id,
                        description = newDescription,
                        expiresMs = expiresMs,
                    )
                    when (result) {
                        is NavidromeResult.Success -> reload++
                        is NavidromeResult.Failure -> error = result.message
                    }
                }
            },
        )
    }
}

@Composable
private fun ShareRow(
    share: Share,
    onCopy: () -> Unit,
    onSend: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    Column(modifier = Modifier.padding(vertical = 8.dp)) {
        val shareDescription = share.description
        if (!shareDescription.isNullOrBlank()) {
            Text(
                text = shareDescription,
                style = MaterialTheme.typography.titleSmall,
            )
        }
        Text(
            text = share.url,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        val expiryText = share.expiresMs?.let { expires ->
            stringResource(
                R.string.share_expires_at,
                DateFormat.getDateTimeInstance().format(Date(expires)),
            )
        } ?: stringResource(R.string.share_no_expiry)
        val visits = share.visitCount?.let {
            " · " + stringResource(R.string.share_visits, it)
        } ?: ""
        Text(
            text = expiryText + visits,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row {
            TextButton(onClick = onCopy) {
                Text(stringResource(R.string.share_copy))
            }
            TextButton(onClick = onSend) {
                Text(stringResource(R.string.common_share))
            }
            TextButton(onClick = onEdit) {
                Text(stringResource(R.string.common_edit))
            }
            TextButton(onClick = onDelete) {
                Text(stringResource(R.string.common_delete))
            }
        }
    }
}

@Composable
private fun ShareEditDialog(
    share: Share,
    onDismiss: () -> Unit,
    onSave: (String, Int?, Boolean) -> Unit,
) {
    var description by remember(share.id) {
        mutableStateOf(share.description ?: "")
    }
    // -1 = keep current expiry, 0 = no expiry, else days from now.
    var expiryChoice by remember(share.id) { mutableIntStateOf(-1) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.share_edit)) },
        text = {
            Column {
                OutlinedTextField(
                    value = description,
                    onValueChange = { description = it },
                    label = {
                        Text(stringResource(R.string.share_description))
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.share_expiry),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.padding(top = 12.dp),
                )
                Row {
                    val keepLabel = share.expiresMs?.let { expires ->
                        DateFormat.getDateInstance()
                            .format(Date(expires))
                    } ?: stringResource(R.string.share_expiry_none)
                    if (expiryChoice == -1) {
                        Button(onClick = { expiryChoice = -1 }) {
                            Text(keepLabel)
                        }
                    } else {
                        TextButton(onClick = { expiryChoice = -1 }) {
                            Text(keepLabel)
                        }
                    }
                    if (expiryChoice == 0) {
                        Button(onClick = { expiryChoice = 0 }) {
                            Text(stringResource(R.string.share_expiry_none))
                        }
                    } else {
                        TextButton(onClick = { expiryChoice = 0 }) {
                            Text(stringResource(R.string.share_expiry_none))
                        }
                    }
                }
                Row {
                    listOf(1, 7, 30, 90).forEach { days ->
                        if (expiryChoice == days) {
                            Button(onClick = { expiryChoice = days }) {
                                Text(
                                    stringResource(
                                        R.string.share_expiry_days, days,
                                    ),
                                )
                            }
                        } else {
                            TextButton(onClick = { expiryChoice = days }) {
                                Text(
                                    stringResource(
                                        R.string.share_expiry_days, days,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(
                        description.trim(),
                        expiryChoice.takeIf { it > 0 },
                        expiryChoice == -1,
                    )
                },
            ) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_cancel))
            }
        },
    )
}

/** Human-readable byte size; never invents a value for null. */
fun formatBytes(bytes: Long?): String? {
    if (bytes == null || bytes < 0L) return null
    val units = listOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    return if (unit == 0) {
        bytes.toString() + " B"
    } else {
        String.format("%.1f %s", value, units[unit])
    }
}

/**
 * Track details (spec UI-11 / 3.1): server-reported codec,
 * bitrate, sample rate, bit depth, channels, file size and
 * library facts. Missing values show as unknown, never as a
 * setting value or 0. A fresh `getSong` fills fields the list
 * response may have omitted; offline it uses the local copy.
 */
@Composable
fun TrackDetailsDialog(
    session: Session,
    track: Track,
    offlineMode: Boolean,
    downloadedSizeBytes: Long? = null,
    onDismiss: () -> Unit,
) {
    var detail by remember(track.id) { mutableStateOf(track) }
    var loadFailed by remember(track.id) { mutableStateOf(false) }
    LaunchedEffect(session, track.id, offlineMode) {
        if (offlineMode) return@LaunchedEffect
        when (
            val result = session.client.getSong(
                session.server, session.credentials, track.id,
            )
        ) {
            is NavidromeResult.Success -> detail = result.value
            is NavidromeResult.Failure -> loadFailed = true
        }
    }
    val unknown = stringResource(R.string.details_unknown)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.details_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = detail.title,
                    style = MaterialTheme.typography.titleMedium,
                )
                if (loadFailed) {
                    Text(
                        text = stringResource(R.string.details_load_failed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                DetailLine(
                    stringResource(R.string.details_artist),
                    detail.artist ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_album),
                    detail.album ?: unknown,
                )
                detail.albumArtist?.let { value ->
                    DetailLine(
                        stringResource(R.string.details_album_artist),
                        value,
                    )
                }
                DetailLine(
                    stringResource(R.string.details_genre),
                    detail.genre ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_year),
                    detail.year?.toString() ?: unknown,
                )
                val discNumber = detail.discNumber
                val trackNumber = detail.trackNumber
                val trackLabel = when {
                    discNumber != null && trackNumber != null ->
                        stringResource(
                            R.string.details_disc_track,
                            discNumber, trackNumber,
                        )
                    trackNumber != null -> stringResource(
                        R.string.details_track_number, trackNumber,
                    )
                    else -> unknown
                }
                DetailLine(
                    stringResource(R.string.details_track), trackLabel,
                )
                DetailLine(
                    stringResource(R.string.details_duration),
                    formatDuration(detail.durationSeconds)
                        .ifEmpty { unknown },
                )
                DetailLine(
                    stringResource(R.string.details_codec),
                    detail.suffix?.uppercase() ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_content_type),
                    detail.contentType ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_bitrate),
                    detail.bitRateKbps?.let {
                        stringResource(R.string.details_bitrate_value, it)
                    } ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_sample_rate),
                    detail.samplingRateHz?.let { hz ->
                        if (hz >= 1000) {
                            String.format("%.1f kHz", hz / 1000.0)
                        } else {
                            hz.toString() + " Hz"
                        }
                    } ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_bit_depth),
                    detail.bitDepth?.let {
                        stringResource(R.string.details_bit_depth_value, it)
                    } ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_channels),
                    detail.channelCount?.let {
                        stringResource(R.string.details_channels_value, it)
                    } ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_file_size),
                    formatBytes(detail.sizeBytes) ?: unknown,
                )
                downloadedSizeBytes?.let { size ->
                    DetailLine(
                        stringResource(R.string.details_downloaded_size),
                        formatBytes(size) ?: unknown,
                    )
                }
                DetailLine(
                    stringResource(R.string.details_play_count),
                    detail.playCount?.let {
                        stringResource(
                            R.string.details_play_count_value, it,
                        )
                    } ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_rating),
                    detail.rating?.takeIf { it > 0 }
                        ?.let { "★".repeat(it) } ?: unknown,
                )
                DetailLine(
                    stringResource(R.string.details_favorite),
                    if (detail.starred) "♥" else "♡",
                )
                detail.composer?.let { value ->
                    DetailLine(
                        stringResource(R.string.details_composer), value,
                    )
                }
                detail.bpm?.let { value ->
                    DetailLine(
                        stringResource(R.string.details_bpm),
                        value.toString(),
                    )
                }
                detail.created?.let { value ->
                    DetailLine(
                        stringResource(R.string.details_created),
                        value.substringBefore('T'),
                    )
                }
                detail.played?.let { value ->
                    DetailLine(
                        stringResource(R.string.details_played),
                        value.substringBefore('T'),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.common_close))
            }
        },
    )
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        verticalAlignment = Alignment.Top,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1.4f),
        )
    }
}
